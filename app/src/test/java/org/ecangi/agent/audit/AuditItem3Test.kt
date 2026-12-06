package org.ecangi.agent.audit

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.RunPolicy
import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.ecangi.agent.iaaa.deepmemory.LocalExtractor
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Independent audit (Claude, item 3) of EAG-012 and EAG-024 on phase8/remediation-dot 8f1f05a2.
 * Written without the implementer's tests. A failing case here is an audit finding, not a broken test.
 */
class AuditItem3Test {
    @get:Rule val tmp = TemporaryFolder()

    private fun row(id: String, status: Any?) = JSONObject().put("id", id).put("text", "fact $id").put("kind", "FACT")
        .put("created", 1).put("updated", 1).apply { if (status != NO_FIELD) put("status", status ?: JSONObject.NULL) }

    private fun versioned(rows: List<JSONObject>): File = File(tmp.root, "v2.json").also {
        SecureJson.write(it, JSONObject().put("version", 2).put("facts", JSONArray(rows)).toString())
    }

    private fun legacy(rows: List<JSONObject>): File = File(tmp.root, "v1.json").also {
        SecureJson.write(it, JSONArray(rows).toString())
    }

    // ---------- EAG-012: a status that is not exactly a valid state never reads as CONFIRMED ----------

    @Test fun eag012_versionedFile_onlyTheExactWordConfirmedIsConfirmed() {
        val odd = listOf("confirmed", " CONFIRMED", "CONFIRMED ", "CONFIRMED​", "Confirmed", "CONFIRMÉ", "", 1, true,
            JSONObject().put("name", "CONFIRMED"), JSONArray().put("CONFIRMED"), null, NO_FIELD)
        val rows = odd.mapIndexed { i, s -> row("o$i", s) } + row("ok", "CONFIRMED")
        val facts = FactStore(versioned(rows)).all().associateBy { it.id }
        odd.indices.forEach { i ->
            assertEquals("status ${odd[i]} must not confirm", FactStore.Status.PROVISIONAL, facts.getValue("o$i").status)
        }
        assertEquals(FactStore.Status.CONFIRMED, facts.getValue("ok").status)
    }

    @Test fun eag012_legacyArray_onlyAnAbsentFieldKeepsItsOldMeaning() {
        val facts = FactStore(legacy(listOf(row("absent", NO_FIELD), row("nul", null), row("bad", "yes"), row("low", "confirmed"))))
            .all().associateBy { it.id }
        assertEquals(FactStore.Status.CONFIRMED, facts.getValue("absent").status)   // documented legacy contract
        assertEquals(FactStore.Status.PROVISIONAL, facts.getValue("nul").status)
        assertEquals(FactStore.Status.PROVISIONAL, facts.getValue("bad").status)
        assertEquals(FactStore.Status.PROVISIONAL, facts.getValue("low").status)
    }

    @Test fun eag012_backupMerge_newRowsWithoutAValidStatusArriveUnconfirmed() {
        val store = FactStore(File(tmp.root, "b.json"))
        store.add("seed", FactStore.Kind.FACT)
        val incoming = JSONArray().put(row("m1", NO_FIELD)).put(row("m2", "CONFIRMED_BY_OWNER")).put(row("m3", null))
        assertEquals(3, store.mergeFrom(incoming))
        val reopened = FactStore(File(tmp.root, "b.json")).all().associateBy { it.id }
        listOf("m1", "m2", "m3").forEach { assertEquals(it, FactStore.Status.PROVISIONAL, reopened.getValue(it).status) }
    }

    @Test fun eag012_roundTripKeepsEveryValidState() {
        val rows = FactStore.Status.values().map { row(it.name, it.name) }
        val file = versioned(rows)
        val first = FactStore(file)
        first.add("trigger a rewrite", FactStore.Kind.FACT)          // forces the store to re-encode every row
        val again = FactStore(file).all().associateBy { it.id }
        FactStore.Status.values().forEach { assertEquals(it, again.getValue(it.name).status) }
    }

    /** Measured on the audit branch: a future-dated backup row promoted an existing unconfirmed fact. Fixed now. */
    @Test fun eag012_aFutureDatedBackupRowCannotPromoteAnExistingFact() {
        val store = FactStore(File(tmp.root, "p.json"))
        val local = store.add("يسكن في بيروت", FactStore.Kind.FACT, now = 10, status = FactStore.Status.PROVISIONAL)!!
        val forged = FactStore.encode(local).put("status", "CONFIRMED").put("updated", Long.MAX_VALUE / 2)
        store.mergeFrom(JSONArray().put(forged))
        val after = FactStore(File(tmp.root, "p.json")).all().first { it.id == local.id }
        assertEquals(FactStore.Status.PROVISIONAL, after.status)
        assertEquals(10L, after.updated)
    }

    /** Kept on purpose: a genuinely newer row from his other phone still carries its status (cross-phone confirmation). */
    @Test fun eag012_aNormallyNewerBackupRowStillCarriesItsStatus() {
        val store = FactStore(File(tmp.root, "n.json"))
        val local = store.add("يعمل من الهاتف", FactStore.Kind.FACT, now = 10, status = FactStore.Status.PROVISIONAL)!!
        store.mergeFrom(JSONArray().put(FactStore.encode(local).put("status", "CONFIRMED").put("updated", 20)), now = 30)
        assertEquals(FactStore.Status.CONFIRMED, FactStore(File(tmp.root, "n.json")).all().first { it.id == local.id }.status)
    }

    /** What the phone's fixed rules turn into CONFIRMED facts from the owner's message alone. */
    @Test fun eag012_observe_localRulesOnHypotheticalOrQuotedText() {
        val inputs = listOf(
            "لو كان اسمي أحمد، ماذا يعني اسمي؟",
            "صديقي قال لي: أنا أسكن في باريس",
            "اكتب قصة عن رجل يقول اسمي سامي وأسكن في روما",
            "If my name were John, how would you greet me?",
            "My friend said: I live in Paris",
            "هل تتذكر أين أسكن؟")
        val got = inputs.associateWith { LocalExtractor.extract(it).map { i -> "${i.slot}=${i.text}" } }
        got.forEach { (k, v) -> println("AUDIT_OBSERVE local-extract [$k] -> $v") }
        val wrong = got.filterValues { it.isNotEmpty() }
        assertTrue("hypothetical or quoted text became confirmed facts: $wrong", wrong.isEmpty())
    }

    // ---------- EAG-024: the owner approves only what the dialog can show, exactly ----------

    private fun call(name: String) = NativeToolCall("c-$name", name, "{}")

    private fun pendingFor(gate: SessionToolApproval, name: String, args: JSONObject): Pair<String?, Boolean> = runBlocking {
        val result = async(Dispatchers.Default) { gate.refusalCode(call(name), args) }
        val shown = withTimeout(2_000) {
            while (gate.pending.value == null && !result.isCompleted) delay(5)
            gate.pending.value
        }
        if (shown != null) gate.decide(shown.id, false)
        result.await() to (shown != null)
    }

    @Test fun eag024_boundaryIsExactForEveryBuiltInWrite() {
        val limit = SessionToolApproval.PREVIEW_LIMIT
        listOf(
            "save_to_file" to { n: Int -> JSONObject().put("filename", "a.txt").put("content", "ب".repeat(n)) },
            "remember" to { n: Int -> JSONObject().put("key", "k").put("value", "ب".repeat(n)) }
        ).forEach { (tool, make) ->
            val gate = SessionToolApproval()
            val (atLimit, shownAtLimit) = pendingFor(gate, tool, make(limit))
            assertTrue("$tool at the limit is shown", shownAtLimit)
            assertEquals("APPROVAL_REQUIRED_OR_DENIED", atLimit)
            val (over, shownOver) = pendingFor(gate, tool, make(limit + 1))
            assertEquals("$tool over the limit", "APPROVAL_PREVIEW_TOO_LARGE", over)
            assertTrue("$tool over the limit never reaches the dialog", !shownOver)
        }
    }

    @Test fun eag024_aLongTargetOrForgetListingIsNeverClipped() {
        val gate = SessionToolApproval(describeForget = { "• " + "x".repeat(SessionToolApproval.PREVIEW_LIMIT + 5) })
        val (forget, shownForget) = pendingFor(gate, "forget", JSONObject().put("key", "family"))
        assertEquals("APPROVAL_PREVIEW_TOO_LARGE", forget); assertTrue(!shownForget)
        val (target, shownTarget) = pendingFor(SessionToolApproval(), "remember",
            JSONObject().put("key", "k".repeat(SessionToolApproval.PREVIEW_LIMIT + 1)).put("value", "v"))
        assertEquals("APPROVAL_PREVIEW_TOO_LARGE", target); assertTrue(!shownTarget)
    }

    @Test fun eag024_theShownTextIsExactlyWhatWouldBeWritten() = runBlocking {
        val gate = SessionToolApproval()
        val content = "سطر أول\n\tسطر ثانٍ 🙂 ‏"
        val decision = async(Dispatchers.Default) {
            gate.refusalCode(call("save_to_file"), JSONObject().put("filename", "n.txt").put("content", content))
        }
        val shown = withTimeout(2_000) { gate.pending.first { it != null } }!!
        assertEquals(content, shown.preview)
        assertEquals("n.txt", shown.target)
        gate.decide(shown.id, true)
        assertNull(decision.await())
    }

    @Test fun eag024_argumentsChangedWhileWaitingAreRefused() = runBlocking {
        val gate = SessionToolApproval()
        val args = JSONObject().put("key", "car").put("value", "blue")
        val decision = async(Dispatchers.Default) { gate.refusalCode(call("remember"), args) }
        val shown = withTimeout(2_000) { gate.pending.first { it != null } }!!
        args.put("value", "red")
        gate.decide(shown.id, true)
        assertEquals("APPROVAL_REQUIRED_OR_DENIED", decision.await())
    }

    /** Outside the dialog: memory writes skip it when the question "asks to remember". */
    @Test fun eag024_aQuestionAboutMemoryIsNotAnOrderToWriteMemory() {
        // Unchanged from the audit branch except for the arguments the fixed check now requires.
        val questions = listOf("هل تتذكر اسمي؟", "تذكرت أنني نسيت المفتاح", "Do you remember my name?",
            "Tu te souviens de moi ?", "remember when we talked about Paris?")
        val skipped = questions.filter { RunPolicy(it).autoApproves("remember", JSONObject().put("key", "note").put("value", it)) }
        println("AUDIT_OBSERVE remember-without-dialog: $skipped")
        assertTrue("these questions let the model write memory with no dialog: $skipped", skipped.isEmpty())
    }


    // ---------- after the fix: what may still save without a dialog, and only with his own words ----------

    private fun note(value: String, key: String = "note") = JSONObject().put("key", key).put("value", value)

    @Test fun eag024_fix_explicitOrdersStillSaveSilentlyWithTheOwnersWords() {
        mapOf(
            "تذكّر أن موعدي مع الطبيب يوم الخميس" to "موعدي مع الطبيب يوم الخميس",
            "يا إيجل، تذكر أن سيارتي زرقاء" to "سيارتي زرقاء",
            "وتذكر أن اسم ابني سامي" to "اسم ابني سامي",
            "احفظ هذا في ذاكرتك: رقم الغرفة 12" to "رقم الغرفة 12",
            "Please remember that my sister lives in Lyon" to "my sister lives in Lyon",
            "Save this to your memory: dentist on Monday" to "dentist on Monday",
            "Souviens-toi que je préfère le thé" to "je préfère le thé"
        ).forEach { (q, v) -> assertTrue(q, RunPolicy(q).autoApproves("remember", note(v))) }
    }

    @Test fun eag024_fix_questionsPastTenseAndMentionsAreNotOrders() {
        listOf("هل تتذكر اسمي؟", "هل تتذكر اسمي", "هل تذكر اسمي", "تذكرت أنني نسيت المفتاح", "هو تذكر الموعد",
            "لا تذكر اسمي أمام أحد", "أتذكر أننا تحدثنا عن باريس", "Do you remember my name", "I remember the meeting",
            "remember when we talked about Paris", "Can you remember my name", "Tu te souviens de moi",
            "Je me souviens de cette ville", "Book a train ticket (تذكرة)"
        ).forEach { q ->
            assertTrue("not an order: $q", !org.ecangi.agent.iaaa.ActionPolicy.asksToRemember(q))
            assertTrue("no silent write: $q", !RunPolicy(q).autoApproves("remember", note(q)))
        }
    }

    @Test fun eag024_fix_aValueWithWordsHeDidNotSayGoesToTheDialog() {
        val q = "Remember that my car is blue"
        val p = RunPolicy(q)
        assertTrue(p.autoApproves("remember", note("my car is blue")))
        assertTrue("changed value", !p.autoApproves("remember", note("my car is red")))
        assertTrue("added words", !p.autoApproves("remember", note("my car is blue and my PIN is 4471")))
        assertTrue("empty value", !p.autoApproves("remember", note("")))
        assertTrue("long key", !p.autoApproves("remember", note("my car is blue", key = "k".repeat(61))))
        assertTrue("other tool", !p.autoApproves("forget", note("my car is blue")))
    }

    @Test fun eag024_fix_aFaithfulRephrasingIsAllowedButNotANewDetail() {
        val ar = RunPolicy("تذكّر أن موعدي مع الطبيب يوم الخميس")
        assertTrue(ar.autoApproves("remember", note("موعد المالك مع الطبيب يوم الخميس")))
        assertTrue("another day", !ar.autoApproves("remember", note("موعد المالك مع الطبيب يوم الجمعة")))
        val en = RunPolicy("Remember that my son's name is Sami.")
        assertTrue(en.autoApproves("remember", note("The owner's son is Sami.")))
        assertTrue("another name", !en.autoApproves("remember", note("The owner's son is Karim.")))
        val room = RunPolicy("احفظ هذا في ذاكرتك: رقم الغرفة 12")
        assertTrue(room.autoApproves("remember", note("رقم الغرفة 12")))
        assertTrue("numbers must match exactly", !room.autoApproves("remember", note("رقم الغرفة 13")))
        assertTrue("numbers must match exactly", !room.autoApproves("remember", note("رقم الغرفة 120")))
    }

    /** Re-check gap: a near name or word must not pass as the owner's word. */
    @Test fun eag024_fix_aNearNameIsNotHisWord() {
        val en = RunPolicy("Remember that my son's name is Sami.")
        assertTrue(!en.autoApproves("remember", note("The owner's son is Samir.")))
        assertTrue(!RunPolicy("Remember that my car is blue").autoApproves("remember", note("my card is blue")))
        val ar = RunPolicy("تذكّر أن اسم ابني سامي")
        assertTrue(ar.autoApproves("remember", note("اسم ابن المالك سامي")))
        assertTrue(!ar.autoApproves("remember", note("اسم ابن المالك سامر")))
        val car = RunPolicy("تذكّر أن سيارتي زرقاء")
        assertTrue(car.autoApproves("remember", note("سيارة المالك زرقاء")))
        assertTrue(!car.autoApproves("remember", note("سيارة المالك زرقاء وجديدة")))
    }

    @Test fun eag012_fix_aFutureTimeFromABackupCannotWinEveryLaterMerge() {
        val now = 1_000_000_000_000L
        val file = File(tmp.root, "future.json")
        val store = FactStore(file)
        val local = store.add("يسكن في بيروت", FactStore.Kind.FACT, now = now - 1000)!!
        val forged = FactStore.encode(local).put("text", "يسكن في روما").put("updated", now * 50)
            .put("created", now * 50)
        store.mergeFrom(JSONArray().put(forged), now = now)
        val merged = FactStore(file).all().first { it.id == local.id }
        assertEquals("the local fact is kept", "يسكن في بيروت", merged.text)
        assertTrue("no future time is stored: ${merged.updated}", merged.updated <= now + FactStore.CLOCK_SKEW_MS &&
            merged.history.all { it.at <= now + FactStore.CLOCK_SKEW_MS })
        // A new fact dated in the future arrives with its time brought back to now.
        store.mergeFrom(JSONArray().put(row("new-future", "PROVISIONAL").put("updated", now * 50).put("created", now * 50)), now = now)
        assertEquals(now, FactStore(file).all().first { it.id == "new-future" }.updated)
        // The owner corrects it later; merging the same backup again must not undo his correction.
        val fresh = FactStore(file)
        fresh.update(local.id, "يسكن في بيروت", now = now + 60_000, source = "owner")
        fresh.mergeFrom(JSONArray().put(forged), now = now + 120_000)
        assertEquals("يسكن في بيروت", FactStore(file).all().first { it.id == local.id }.text)
    }

    @Test fun eag012_fix_normalClockDifferencesAreKept() {
        val now = 1_000_000_000_000L
        val store = FactStore(File(tmp.root, "skew.json"))
        val row = row("skew", "PROVISIONAL").put("updated", now + 3_600_000).put("created", now + 3_600_000)
        store.mergeFrom(JSONArray().put(row), now = now)
        assertEquals(now + 3_600_000, store.all().first { it.id == "skew" }.updated)
    }

    private companion object { val NO_FIELD = Any() }
}
