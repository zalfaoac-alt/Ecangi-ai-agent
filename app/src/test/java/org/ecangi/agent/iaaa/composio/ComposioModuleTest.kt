package org.ecangi.agent.iaaa.composio

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.ToolPermission
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposioModuleTest {
    @Test fun disabledWithoutKeyAndNeverOffersUnclassifiedExecution() {
        var keyed = false
        val m = ComposioModule({ keyed }, { emptyList() }, { emptyList() }, { "" }, { "owner request" })
        assertFalse(m.available)
        keyed = true
        assertTrue(m.available)
        assertEquals(setOf("composio_search", "composio_connect"), m.toolPermissions.keys)
        assertTrue(m.toolPermissions.values.all { it == ToolPermission.READ_ONLY })
    }
    @Test fun outsideResultsRequireApprovalOnNextGuardedActionAndNeverRunUnattended() {
        val search = "composio_search"
        val policy = org.ecangi.agent.iaaa.RunPolicy("find a document")
        policy.observe(search, org.ecangi.agent.iaaa.ToolExecutionRecord("a", search, true, "{}"))
        assertTrue(policy.outsideContentSeen())
        assertEquals(org.ecangi.agent.iaaa.RunPolicy.ASK, policy.gate("save_to_file", true))
        for (tool in listOf(search, "composio_connect")) {
            val req = org.ecangi.agent.iaaa.governance.ActionGate.Request(tool, "find a document", "", false, false)
            assertFalse(org.ecangi.agent.iaaa.governance.ActionGate.decide(req).allowed)
            assertNull(org.ecangi.agent.iaaa.execution.ExecutionPolicy.levelOf(tool))
        }
    }
    @Test fun missingOwnerAndCatalogRejectUnknownToolkits() = runBlocking {
        var requests = 0
        var owner: String? = null
        val m = ComposioModule({ true }, {
            requests++
            listOf(ComposioClient.Hit("DOC_FIND", "docs", "Find", JSONObject(), true),
                ComposioClient.Hit("HELPER", "internal", "Helper", JSONObject(), false),
                ComposioClient.Hit("COMPOSIO_REMOTE_BASH_TOOL", "docs", "Helper", JSONObject(), true))
        }, { listOf(ComposioClient.Toolkit("docs", true, false, true)) }, { "" }, { owner })
        val tool = m.tools.first()
        val denied = JSONObject(tool.execute(JSONObject().put("use_case", "unseen private data")))
        assertFalse(denied.getBoolean("success"))
        assertEquals(0, requests)
        owner = "Please find a document"
        val result = JSONObject(tool.execute(JSONObject().put("use_case", "find a document")))
        assertEquals(1, result.getJSONArray("tools").length())
        assertEquals("DOC_FIND", result.getJSONArray("tools").getJSONObject(0).getString("tool_slug"))
    }
    @Test fun englishDiscoveryForAnArabicOwnerTurn() = runBlocking {
        val queries = mutableListOf<String>()
        val m = ComposioModule({ true }, { queries += it; emptyList() }, { emptyList() }, { "" },
            { "ابحث عن تطبيق للتقويم" })
        val response = JSONObject(m.tools.first().execute(JSONObject().put("use_case", "find a calendar tool")))
        assertTrue(response.getBoolean("success"))
        assertEquals(listOf("find a calendar tool"), queries)
    }

    @Test fun discoveryAfterWebResultInSameRunIsRefused() {
        val prompt = "ابحث عن تطبيق للتقويم"
        val name = "composio_search"
        val args = JSONObject().put("use_case", "find a calendar tool")
        val policy = org.ecangi.agent.iaaa.RunPolicy(prompt)
        assertNull(policy.gate(name, false, args))
        policy.observe("web_search", org.ecangi.agent.iaaa.ToolExecutionRecord("web", "web_search", true, "{}"))
        assertEquals("COMPOSIO_UNTRUSTED_CONTEXT", policy.gate(name, false, args))
        assertNull(org.ecangi.agent.iaaa.RunPolicy(prompt).gate(name, false, args))
    }

    @Test fun connectionUrlHandledLocallyNotInModelReceipt() = runBlocking {
        var linkCalls = 0
        val m = ComposioModule({ true }, { emptyList() },
            { listOf(ComposioClient.Toolkit("docs", true, false, false)) },
            { linkCalls++; "https://connect.example.test/start" }, { "connect docs" })
        val turn = org.ecangi.agent.iaaa.live.LiveExecutionJournal()
        val raw = kotlinx.coroutines.withContext(turn) {
            m.tools.last().execute(JSONObject().put("toolkit", "docs"))
        }
        assertEquals(1, linkCalls)
        assertFalse(raw.contains("https:"))
        val pending = checkNotNull(ComposioModule.connection.value)
        assertTrue(pending.belongsTo(turn))
        assertFalse(pending.belongsTo(org.ecangi.agent.iaaa.live.LiveExecutionJournal()))
        assertFalse(pending.belongsTo(null))
        assertEquals("https://connect.example.test/start", ComposioModule.takeConnection(pending))
        assertNull(ComposioModule.takeConnection(pending))
        m.stop()
        assertNull(ComposioModule.connection.value)
    }
    @Test fun aFailedLinkIsNotRetriedInTheSameOwnerRun() = runBlocking {
        var calls = 0
        val module = ComposioModule({ true }, { emptyList() },
            { listOf(ComposioClient.Toolkit("gmail", true, false, false)) },
            { calls++; throw ComposioFailure(ComposioError.NETWORK) }, { "اربط Gmail" })
        val tool = module.tools.single { it.definition.name == "composio_connect" }
        val args = JSONObject().put("toolkit", "gmail")
        fun code(raw: String) = JSONObject(raw).getJSONObject("error").getString("code")
        kotlinx.coroutines.withContext(ComposioRun(org.ecangi.agent.cleanv2.SessionToolApproval())) {
            assertEquals("NETWORK", code(tool.execute(args)))
            assertEquals("LINK_ALREADY_ATTEMPTED", code(tool.execute(args)))
            assertEquals(1, calls)
        }
        kotlinx.coroutines.withContext(ComposioRun(org.ecangi.agent.cleanv2.SessionToolApproval())) {
            assertEquals("NETWORK", code(tool.execute(args)))
            assertEquals(2, calls)
        }
    }
    @Test fun aSavedKeyEnablesTheExistingRegistryImmediatelyButNeverOverridesOwnerOff() {
        var storedKey = ""
        val dir = java.nio.file.Files.createTempDirectory("composio-live-registry").toFile()
        try {
            val registry = org.ecangi.agent.iaaa.modules.ModuleRegistry(dir.resolve("state.json"),
                org.ecangi.agent.iaaa.modules.ModuleAuditLog(dir.resolve("audit.jsonl")))
            val module = ComposioModule({ storedKey.isNotBlank() }, { emptyList() }, { emptyList() }, { "" },
                { "owner" })
            registry.register(module)
            registry.enableByDefault(module.id)
            assertFalse(registry.rows.value.single().enabled)
            fun save(value: String) {
                storedKey = value
                ComposioKey.afterCredentialWrite(registry)
            }
            save("synthetic-key")
            assertTrue(registry.rows.value.single().enabled)
            assertTrue(registry.enabledTools().any { it.tool.definition.name == "composio_connect" })
            save("")
            assertFalse(registry.rows.value.single().enabled)
            save("synthetic-new-key")
            assertTrue(registry.rows.value.single().enabled)
            assertTrue(registry.setEnabled(module.id, false))
            save("synthetic-replacement-key")
            assertFalse(registry.rows.value.single().enabled)
            assertTrue(registry.enabledTools().isEmpty())
        } finally { dir.deleteRecursively() }
    }
    @Test fun knownConnectedGmailWithNoSearchHitsIsNotARelinkRequest() = runBlocking {
        var catalogCalls = 0
        var discoveries = 0
        var links = 0
        val gmail = ComposioClient.Toolkit("gmail", true, false, true)
        val module = ComposioModule({ true }, { discoveries++; emptyList() }, { catalogCalls++; listOf(gmail) },
            { links++; error("must not link an already active account") }, { "ابحث في Gmail" })
        val search = module.tools.single { it.definition.name == "composio_search" }
        val connect = module.tools.single { it.definition.name == "composio_connect" }
        val result = JSONObject(search.execute(JSONObject().put("use_case", "search gmail messages").put("toolkit",
            "gmail")))
        assertTrue(result.getBoolean("success"))
        assertEquals(0, result.getJSONArray("tools").length())
        assertEquals("connected", result.getString("connection_status"))
        assertEquals("gmail", result.getString("toolkit"))
        val already = JSONObject(connect.execute(JSONObject().put("toolkit", "gmail")))
        assertEquals("already_connected", already.getString("status"))
        assertEquals(2, catalogCalls)
        assertEquals(1, discoveries)
        assertEquals(0, links)
    }
    @Test fun mixedCaseDiscoveryKeepsTheExistingSerializationBudget() = runBlocking {
        fun hit(slug: String, size: Int) = ComposioClient.Hit(slug, "GMAIL", "Description",
            JSONObject().put("type", "object").put("description", "x".repeat(size)), false)
        val module = ComposioModule({ true }, {
            listOf(hit("GMAIL_FETCH_EMAILS", 4_000), hit("GMAIL_FETCH_MESSAGE_BY_MESSAGE_ID", 1_400),
                hit("GMAIL_LIST_LABELS", 1_200))
        }, { listOf(ComposioClient.Toolkit("gmail", true, false, true)) }, { error("no link") }, { "Read Gmail" })
        val raw = module.tools.single { it.definition.name == "composio_search" }
            .execute(JSONObject().put("use_case", "read mail").put("toolkit", "gmail"))
        val items = JSONObject(raw).getJSONArray("tools")
        assertEquals(2, items.length())
        assertEquals("GMAIL_FETCH_EMAILS", items.getJSONObject(0).getString("tool_slug"))
        assertEquals("GMAIL_FETCH_MESSAGE_BY_MESSAGE_ID", items.getJSONObject(1).getString("tool_slug"))
        assertTrue(items.toString().length < 6_500)
    }

    @Test fun targetedDiscoveryPreparesOneLocalCardForConfirmedDisconnectedToolkit() = runBlocking {
        val checked = mutableListOf<String>()
        val requested = mutableListOf<String>()
        val app = ComposioClient.Toolkit("gmail", true, false, false, "not_connected")
        val module = ComposioModule({ true }, {
            listOf(ComposioClient.Hit("GMAIL_FETCH_EMAILS", "GMAIL", "Read", JSONObject(), false))
        }, { listOf(app) }, { requested += it; "https://connect.example.test/only-local" }, { "Read Gmail" },
            toolkitStatus = { checked += it; app.takeIf { row -> row.slug == it } })
        val search = module.tools.single { it.definition.name == "composio_search" }
        val connect = module.tools.single { it.definition.name == "composio_connect" }
        val turn = org.ecangi.agent.iaaa.live.LiveExecutionJournal()
        try {
            kotlinx.coroutines.withContext(turn + ComposioRun(org.ecangi.agent.cleanv2.SessionToolApproval())) {
                val answer = search.execute(JSONObject().put("use_case", "read the inbox").put("toolkit", " GMAIL "))
                val json = JSONObject(answer)
                assertEquals("pending_owner_connection", json.getString("status"))
                assertEquals("gmail", json.getString("toolkit"))
                assertEquals("GMAIL_FETCH_EMAILS", json.getJSONArray("tools").getJSONObject(0).getString("tool_slug"))
                assertFalse(answer.contains("https:"))
                assertTrue(ComposioModule.statusNotice(answer, true)!!.contains("اربط"))
                val card = checkNotNull(ComposioModule.connection.value)
                assertTrue(card.belongsTo(turn))
                assertFalse(card.belongsTo(org.ecangi.agent.iaaa.live.LiveExecutionJournal()))
                val repeat = JSONObject(connect.execute(JSONObject().put("toolkit", "GmAiL")))
                assertEquals("LINK_ALREADY_ATTEMPTED", repeat.getJSONObject("error").getString("code"))
                assertEquals(listOf("gmail"), checked)
                assertEquals(listOf("gmail"), requested)
                assertEquals("https://connect.example.test/only-local", ComposioModule.takeConnection(card))
            }
        } finally { module.stop() }
    }

    @Test fun automatedCardNeverPreparesForActiveUnknownPendingMissingOrIrrelevantToolkits() = runBlocking {
        var links = 0
        var row: ComposioClient.Toolkit? = null
        var hits = listOf(ComposioClient.Hit("GMAIL_FETCH_EMAILS", "GMAIL", "Read", JSONObject(), false))
        val module = ComposioModule({ true }, { hits }, { listOfNotNull(row) },
            { links++; "https://connect.example.test/" }, { "Read gmail" })
        val search = module.tools.single { it.definition.name == "composio_search" }
        val arg = JSONObject().put("use_case", "read inbox").put("toolkit", "gmail")
        val states = listOf(null,
            ComposioClient.Toolkit("gmail", true, false, true, "connected"),
            ComposioClient.Toolkit("gmail", true, false, false, "unknown"),
            ComposioClient.Toolkit("gmail", true, false, false, "pending"),
            ComposioClient.Toolkit("gmail", false, false, false, "unavailable"),
            ComposioClient.Toolkit("gmail", true, true, false, "not_required"))
        try {
            for (state in states) {
                row = state
                kotlinx.coroutines.withContext(org.ecangi.agent.iaaa.live.LiveExecutionJournal() +
                    ComposioRun(org.ecangi.agent.cleanv2.SessionToolApproval())) { search.execute(arg) }
            }
            row = ComposioClient.Toolkit("gmail", true, false, false)
            hits = emptyList()
            kotlinx.coroutines.withContext(org.ecangi.agent.iaaa.live.LiveExecutionJournal() +
                ComposioRun(org.ecangi.agent.cleanv2.SessionToolApproval())) { search.execute(arg) }
            assertEquals(0, links)
            assertNull(ComposioModule.connection.value)
        } finally { module.stop() }
    }

    @Test fun credentialWriteRevokesAnAlreadyVisibleOAuthCard() = runBlocking {
        val module = ComposioModule({ true }, { emptyList() },
            { listOf(ComposioClient.Toolkit("gmail", true, false, false)) },
            { "https://connect.example.test/old-project" }, { "connect Gmail" })
        try {
            val connect = module.tools.single { it.definition.name == "composio_connect" }
            val args = JSONObject().put("toolkit", "gmail")
            assertTrue(JSONObject(connect.execute(args)).getBoolean("success"))
            val old = checkNotNull(ComposioModule.connection.value)
            ComposioKey.afterCredentialWrite(null)
            assertNull(ComposioModule.connection.value)
            assertNull(ComposioModule.takeConnection(old))
            assertTrue(JSONObject(connect.execute(args)).getBoolean("success"))
            assertNotSame(old, ComposioModule.connection.value)
        } finally { module.stop() }
    }

    @Test fun linkResponseFromBeforeCredentialWriteCannotPublishAStaleCard() = runBlocking {
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val finish = java.util.concurrent.CountDownLatch(1)
        val module = ComposioModule({ true }, { emptyList() },
            { listOf(ComposioClient.Toolkit("gmail", true, false, false)) },
            {
                entered.complete(Unit)
                check(finish.await(10, java.util.concurrent.TimeUnit.SECONDS))
                "https://connect.example.test/old-project"
            }, { "connect Gmail" })
        try {
            val connect = module.tools.single { it.definition.name == "composio_connect" }
            val args = JSONObject().put("toolkit", "gmail")
            val job = async { connect.execute(args) }
            try {
                kotlinx.coroutines.withTimeout(10_000) { entered.await() }
                ComposioKey.afterCredentialWrite(null)
            } finally { finish.countDown() }
            val reply = JSONObject(job.await())
            assertFalse(reply.getBoolean("success"))
            assertNull(ComposioModule.connection.value)
            assertFalse(reply.toString().contains("old-project"))
        } finally {
            finish.countDown()
            module.stop()
        }
    }
}
