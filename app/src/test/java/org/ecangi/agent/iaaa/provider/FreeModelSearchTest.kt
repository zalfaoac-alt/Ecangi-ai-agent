package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FreeModelSearchTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var world: ProviderWorld
    private val phone get() = world.phone

    @Before fun start() { world = ProviderWorld(folder.root) }
    @After fun stop() = world.close()

    private fun row(id: String, price: String = "0", tools: Boolean = true) = """{"id":"$id",
        "supported_parameters":[${if (tools) "\"tools\"" else ""}],
        "pricing":{"prompt":"$price","completion":"$price"}}"""

    @Test fun theFreeListMarksWhatKeepsNothingAndOneTapFindsAModelThatPasses() = runBlocking {
        world.catalog = """{"data":[${listOf(row("a/stores:free"), row("b/gone:free"), row("c/good:free"),
            row("d/paid", "0.1"), row("e/no-tools:free", tools = false),
            row("f/costs:free", "0.1")).joinToString(",")}]}"""
        world.keepNothing = """{"data":[{"model_id":"b/gone","pricing":{"prompt":"0","completion":"0"}},
            {"model_id":"c/good:free","pricing":{"prompt":"0","completion":"0"}},
            {"model_id":"a/stores","pricing":{"prompt":"0.2","completion":"0.2"}}]}"""
        val address = checkNotNull(FreeProviderSlot.OPEN_ROUTER.endpoint())
        val list = ProviderCatalog().discoverFree(address, "key-slot")
        assertEquals(listOf("b/gone:free" to true, "c/good:free" to true, "a/stores:free" to false),
            list.map { it.id to it.keepsNothing })
        world.chat = { if ("b/gone" in it.body) MockResponse().setResponseCode(404) else null }
        val drafts = list.filter { it.keepsNothing != false }.map { checkNotNull(FreeProviderProfile.draft(
            FreeProviderSlot.OPEN_ROUTER, "", it.id, "key-slot", confirmedFreePlan = true)) }
        val tried = ArrayList<String>()
        val found = FreeModelSearch.firstThatPasses(phone, drafts) { tried += it.model.model }
        assertEquals(ModelExam.Result.PASSED to "c/good:free", found.result to found.profile?.model?.model)
        assertEquals(listOf("b/gone:free", "c/good:free"), tried)
        world.chat = { MockResponse().setResponseCode(401) }
        assertEquals("a wrong key ends the search", ModelExam.Result.BAD_KEY,
            FreeModelSearch.firstThatPasses(phone, drafts) { tried += "again" }.result)
        assertEquals(3, tried.size)
        world.keepNothing = null
        assertTrue(ProviderCatalog().discoverFree(address, "key-slot").all { it.keepsNothing == null })
    }
}
