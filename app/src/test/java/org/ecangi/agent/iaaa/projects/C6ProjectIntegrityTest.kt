package org.ecangi.agent.iaaa.projects

import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.spec.SecretKeySpec

/** C6-AUD-01: synthetic data only; reject destructive writes to a mixed-validity project store. */
class C6ProjectIntegrityTest {
    @get:Rule val tmp = TemporaryFolder()
    @Before fun installKey() {
        DeviceKey.override = { SecretKeySpec(ByteArray(32) { 42 }, "AES") }
    }
    @After fun resetKey() { DeviceKey.override = null }

    private fun seed(file: File, malformed: Boolean): ProjectStore.Project {
        val store = ProjectStore(file)
        val project = store.create("Synthetic project", "Synthetic objective", now = 1)
        val data = JSONArray().put(ProjectStore.encode(project))
        if (malformed) data.put(JSONObject().put("name", "Unreadable synthetic project").put("objective",
            "Must survive"))
        file.writeBytes(SecureJson.encode(data.toString()))
        return project
    }

    @Test fun malformedProjectCannotBeSilentlyDiscardedByAnUpdate() {
        val file = File(tmp.root, "projects.json")
        val project = seed(file, malformed = true)
        val original = file.readBytes()
        val mutation = runCatching { ProjectStore(file).setState(project.id, "New state", now = 2) }
        assertArrayEquals("An unreadable record must not disappear during another project's update", original,
            file.readBytes())
        assertTrue("The update must explicitly refuse rather than report success", mutation.isFailure)
    }

    @Test fun aValidProjectCollectionStillAcceptsAndPersistsUpdates() {
        val file = File(tmp.root, "projects.json")
        val project = seed(file, malformed = false)
        val store = ProjectStore(file)
        assertNotNull(store.setState(project.id, "New state", now = 2))
        val reopened = ProjectStore(file).all().single()
        assertEquals(project.id, reopened.id)
        assertEquals("New state", reopened.state)
    }
}
