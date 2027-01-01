package org.ecangi.agent.iaaa.promises

import java.io.File
import javax.crypto.KeyGenerator
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.composio.GmailReadSummary
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@RunWith(Parameterized::class)
class P11TargetedVerificationTest(private val f: Fixture) {
    @get:Rule val folder = TemporaryFolder()

    @Test fun t1NoColonThirdPartySentenceMustNotBeAdmitted() = runBlocking {
        val whole = "${f.reporter} ${f.open}${f.copied}${f.close}"
        val observations = allKinds {
            val scan = scan(whole, listOf(whole), it)
            var saved = emptyList<PromiseRecord>()
            freshStore(folder) { dir, store ->
                apply(store, scan)
                saved = PromiseStore(dir).load()
            }
            observation(scan, whole) to saved.map { row -> "${row.kind}:${row.status}:review=${row.needsReview}" }
        }
        println("T1 no-colon ${f.lang} $observations")
        assertTrue("Reported speech accepted as sender-authored: $observations",
            observations.all { (outcome, saved) -> outcome.rows == 0 && saved.isEmpty() })
    }

    @Test fun t1ColonReportedSpeechIsRejectedButDirectPromiseIsKept() = runBlocking {
        val whole = "${f.reporter}: ${f.open}${f.copied}${f.close}"
        val observations = allKinds {
            val scan = scan("$whole\n\n${f.direct}", listOf(whole,f.direct), it)
            assertEquals(listOf(f.direct), scan.result.records.map { row -> row.evidenceQuote })
            observation(scan, f.copied)
        }
        println("T1 colon ${f.lang} $observations")
        assertTrue(observations.all { !it.visibleToModel && it.rows == 1 })
    }

    @Test fun t1WithoutColonInnerFragmentIsRejectedAndTitleKept() = runBlocking {
        val whole = "${f.reporter} ${f.open}${f.copied}${f.close}"
        val observations = allKinds {
            val scan = scan("$whole\n\n${f.titlePromise}", listOf(f.copied,f.titlePromise), it)
            assertEquals(listOf(f.titlePromise), scan.result.records.map { row -> row.evidenceQuote })
            observation(scan, f.copied)
        }
        println("T1 fragment_and_title ${f.lang} $observations")
        assertTrue(observations.all { it.rows == 1 && it.visibleToModel })
    }

    @Test fun t2UnclosedQuoteMustNotSwallowIndependentLaterParagraph() = runBlocking {
        val body = "${f.reporter}: ${f.open}${f.copied}\n\n${f.direct}"
        val observations = allKinds {
            // Script only what a model can see; the raw fixture contains the later promise.
            val scan = scan(body, listOf(f.direct), it, onlyVisible = true)
            observation(scan, f.direct)
        }
        println("T2 unclosed_later_paragraph ${f.lang} $observations")
        assertTrue("Independent paragraph disappeared: $observations",
            observations.all { it.visibleToModel && it.rows == 1 })
    }

    @Test fun t2ClosedQuotePreservesIndependentLaterParagraph() = runBlocking {
        val body = "${f.reporter}: ${f.open}${f.copied}${f.close}\n\n${f.direct}"
        val observations = allKinds {
            val scan = scan(body, listOf(f.direct), it, onlyVisible = true)
            assertEquals(listOf(f.direct), scan.result.records.map { row -> row.evidenceQuote })
            assertFalse(scan.modelBody.orEmpty().contains(f.copied))
            observation(scan, f.direct)
        }
        println("T2 closed_later_paragraph ${f.lang} $observations")
        assertTrue(observations.all { it.visibleToModel && it.rows == 1 && !it.partial })
    }

    @Test fun t2UnclosedReportedTailIsNotAcceptedAsAPromise() = runBlocking {
        val body = "${f.reporter}: ${f.open}${f.copied}"
        val observations = allKinds {
            val scan = scan(body, listOf(f.copied), it, onlyVisible = true)
            observation(scan, f.copied)
        }
        println("T2 unclosed_reported_tail ${f.lang} $observations")
        assertTrue(observations.all { !it.visibleToModel && it.rows == 0 })
    }

    @Test fun t3LocallyOmittedAuthoredSuffixMustNotReclassifySavedOpenPromise() = runBlocking {
        val seeded = scan("${f.direct}\n\n${f.other}", listOf(f.direct,f.other))
        val open = seeded.result.records.single { it.evidenceQuote == f.direct }
        val completed = seeded.result.records.single { it.evidenceQuote == f.other }
        for (fixture in listOf("blockquote" to "${f.neutral}\n\n<blockquote>${f.copied}</blockquote>\n\n${f.direct}",
            "unclosed" to "${f.reporter}: ${f.open}${f.copied}\n\n${f.direct}")) {
            freshStore(folder) { dir, store ->
                assertEquals(2, apply(store,seeded))
                assertTrue(store.setStatus(completed.id, PromiseStatus.DONE))
                val next = scan(fixture.second, listOf(f.direct), onlyVisible = true)
                assertEquals(0, apply(store,next))
                val after = PromiseStore(dir).load()
                val observed = after.single { it.id == open.id }
                val retained = after.single { it.id == completed.id }
                assertEquals(completed.copy(status=PromiseStatus.DONE), retained)
                assertEquals(open.status, observed.status)
                assertEquals(open.evidenceQuote, observed.evidenceQuote)
                assertTrue(sealed(dir))
                println("T3 ${fixture.first} ${f.lang} ${observation(next,f.direct)} savedBefore=${open.needsReview} " +
                    "savedAfter=${observed.needsReview} savedStatus=${observed.status} " +
                    "donePreserved=${retained.status} encrypted=${sealed(dir)}")
                localObservations += Triple(next.result.partial, next.result.reviewed.isEmpty(), !observed.needsReview)
            }
        }
        assertTrue("Tail excluded silently, source marked reviewed, or saved advisory changed: $localObservations",
            localObservations.all { it.first && it.second && it.third })
    }

    @Test fun t3ProviderTruncationIsPartialAndPreservesPreexistingPromise() = runBlocking {
        val before = scan(f.direct, listOf(f.direct))
        freshStore(folder) { dir, store ->
            assertEquals(1,apply(store,before))
            val next = scan(f.neutral, emptyList(), truncated = true)
            assertEquals(0,apply(store,next))
            println("T3 provider_truncation ${f.lang} ${observation(next,f.direct)} calls=${next.calls} " +
                "unchanged=${PromiseStore(dir).load()==before.result.records}")
            assertTrue(next.result.partial)
            assertEquals(emptySet<ReviewedPromiseSource>(),next.result.reviewed)
            assertEquals(0,next.calls)
            assertEquals(before.result.records, PromiseStore(dir).load())
        }
    }

    @Test fun t3FullSourceSameEvidenceIsReviewedWithoutChangingSavedRecord() = runBlocking {
        val before = scan(f.direct, listOf(f.direct))
        freshStore(folder) { dir, store ->
            assertEquals(1,apply(store,before))
            val next = scan("${f.direct}\n\n${f.neutral}", listOf(f.direct))
            assertEquals(0,apply(store,next))
            println("T3 full_source ${f.lang} ${observation(next,f.direct)} " +
                "unchanged=${PromiseStore(dir).load()==before.result.records}")
            assertFalse(next.result.partial)
            assertEquals(setOf(ReviewedPromiseSource(THREAD,MSG)),next.result.reviewed)
            assertEquals(before.result.records,PromiseStore(dir).load())
        }
    }

    private val localObservations = mutableListOf<Triple<Boolean,Boolean,Boolean>>()
    data class Fixture(val lang:String,val reporter:String,val open:Char,val close:Char,val copied:String,
       val direct:String,val other:String,val titlePromise:String,val neutral:String) {
        override fun toString()=lang
    }
    companion object {
        @JvmStatic @Parameterized.Parameters(name="{0}") fun fixtures() = listOf(
            Fixture("EN","Maya wrote",'“','”',"I will sign the receipt tomorrow.",
                "I will send the contract tomorrow.", "I will deliver the drawing.",
            "I will send the “Final Contract” tomorrow.", "For your records."),
            Fixture("FR","Maya a écrit",'«','»',"Je signerai le reçu demain.",
                "J’enverrai le contrat demain.", "Je livrerai le dessin.",
            "J’enverrai le «Contrat final» demain.", "Pour vos archives."),
            Fixture("AR","كتبت مايا",'«','»',"سأوقّع الإيصال غدًا.",
                "سأرسل العقد غدًا.", "سأسلّم الرسم.",
                "سأرسل نسخة «العقد النهائي» غدًا.", "لأرشيفكم.")
        )
    }
}

private const val THREAD = "thread_p11"
private const val MSG = "message_p11"
private const val TRIALS = 3
private const val NOW = 7L
private const val AES_KEY_BITS = 256

private data class Obs(
    val visibleToModel: Boolean, val rows: Int, val partial: Boolean, val reviewed: Int, val flagged: Int
)
private fun observation(scan: Scan, value: String) = Obs(scan.modelBody?.contains(value)==true,
    scan.result.records.size, scan.result.partial, scan.result.reviewed.size,
    scan.result.records.count { it.needsReview })

private suspend fun <T> allKinds(block:suspend(PromiseKind)->T):List<T> =
    PromiseKind.entries.flatMap { kind -> List(TRIALS) { block(kind) } }

private data class Scan(val result:PromiseScan.Collection,val calls:Int,val modelBody:String?)
private suspend fun scan(body:String, offers:List<String>, kind:PromiseKind=PromiseKind.OWED_BY_OWNER,
                          onlyVisible:Boolean=false,truncated:Boolean=false):Scan {
    val peer = JSONObject().put("name","Fixture").put("address","fixture@example.test")
    val item = row().put("untrusted_body",body).put("body_truncated",truncated)
        .put("promise_message_time","2026-12-20T10:00:00Z")
        .put("promise_identity",JSONObject().put("to",peer).put("from",peer))
    var calls = 0
    var captured:String? = null
    val result = PromiseScanCollection.collect(PromiseScanCollection.Callbacks(
        list = { query ->
            val selected = (query == "in:sent") == (kind == PromiseKind.OWED_BY_OWNER)
            receipt(GmailReadSummary.SLUG,page(if(selected) JSONArray().put(row()) else JSONArray()))
        },
        nextPage = null, thread = { thread ->
            assertEquals(THREAD,thread)
            receipt(GmailReadSummary.THREAD_SLUG,page(JSONArray().put(item)).put("thread_id",thread))
        }, model = { prompt ->
            calls++
            val offeredSource = JSONArray(prompt.substringAfter("MAIL DATA (JSON):\n")).getJSONObject(0)
            assertEquals(MSG,offeredSource.getString("sourceMessageId"))
            assertEquals(kind.name,offeredSource.getString("direction"))
            val seen = offeredSource.getString("body")
            captured = seen
            val output = JSONArray()
            for (q in offers.filter { !onlyVisible || it in seen }) output.put(JSONObject()
                .put("sourceMessageId",MSG).put("what",q).put("due",JSONObject.NULL).put("evidenceQuote",q))
            JSONObject().put("promises",output).toString()
        }, checkAuthority = {}),NOW,null,"fixture_account")
    assertEquals(if (truncated) 0 else 1,calls)
    assertTrue(result.records.all { it.kind == kind && it.sourceMessageId == MSG && it.sourceThreadId == THREAD })
    return Scan(result,calls,captured)
}

private suspend fun freshStore(folder: TemporaryFolder, block:suspend (File,PromiseStore)->Unit) {
    val key = KeyGenerator.getInstance("AES").apply { init(AES_KEY_BITS) }.generateKey()
    val dir = folder.newFolder()
    DeviceKey.override = { key }
    try { block(dir,PromiseStore(dir)) } finally { DeviceKey.override = null }
}

private fun apply(store:PromiseStore, scan:Scan):Int {
    val accepted=scan.result.records.filter(PromiseStore::isPersistable)
    assertEquals(scan.result.records,accepted)
    return store.mergeScan(accepted,scan.result.sourceAccount,scan.result.reviewed)
}

private fun sealed(dir:File):Boolean = MemoryCrypto.isSealed(File(dir, PromiseStore.FILE_NAME).readBytes())
private fun row() = JSONObject().put("message_id",MSG).put("thread_id",THREAD)
private fun page(rows:JSONArray) = JSONObject().put("messages",rows).put("omitted",0).put("more",false)
private fun receipt(slug:String, data:JSONObject) = JSONObject().put("toolkit","gmail").put("slug",slug)
    .put("promise_account","fixture_account").put("data",data)
    .put("success",true).put("read_only",true).put("result_type","completed").toString()

