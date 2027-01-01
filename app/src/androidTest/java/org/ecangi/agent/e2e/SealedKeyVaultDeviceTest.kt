package org.ecangi.agent.e2e

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.AndroidKeyVault
import org.ecangi.agent.PhoneKey
import org.ecangi.agent.SealedKeyVault
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore

/** The phone's real key store, with a file and a key of the test's own. The app's credentials are not touched. */
@RunWith(AndroidJUnit4::class)
class SealedKeyVaultDeviceTest {
    private val app: Context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val alias = "eagle-vault-device-test"
    private val name = "eagle_vault_device_test"
    private val phone = AndroidKeyVault(app, alias)
    private val file = File(File(app.applicationInfo.dataDir, "shared_prefs"), "$name.xml")
    private val aside = File(app.noBackupFilesDir, AndroidKeyVault.ASIDE)
    private fun keys() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun copies() = aside.listFiles { one -> one.name.startsWith(name) }.orEmpty()

    @After fun clean() {
        app.deleteSharedPreferences(name)
        keys().deleteEntry(alias)
        copies().forEach { it.delete() }
    }

    private fun sealOne(): ByteArray {
        val open = checkNotNull(SealedKeyVault(phone, name).writing(mayReplace = true))
        assertTrue(open.edit().putString("deepseek_key", "dummy-deep").commit())
        val sealed = file.readBytes()
        assertTrue("sealed on disk", "dummy-deep" !in sealed.decodeToString())
        return sealed
    }

    @Test fun aHealthyPhoneOpensItAgain() {
        sealOne()
        assertEquals(PhoneKey.PRESENT, phone.key())
        assertTrue(phone.keyWorks())
        assertEquals("dummy-deep", SealedKeyVault(phone, name).reading()?.getString("deepseek_key", ""))
    }

    @Test fun aLostPhoneKeyDeletesNothingAndANewEntrySetsTheOldFileAside() {
        val sealed = sealOne()
        keys().deleteEntry(alias)
        assertEquals("proven, with a working key store", PhoneKey.GONE, phone.key())
        val vault = SealedKeyVault(phone, name)
        assertNull(vault.reading())
        assertArrayEquals("reading changed nothing", sealed, file.readBytes())
        assertEquals("nor made a new key", PhoneKey.GONE, phone.key())
        val fresh = checkNotNull(vault.writing(mayReplace = true))
        assertArrayEquals("the old file is kept", sealed, copies().single().readBytes())
        assertTrue(fresh.edit().putString("deepseek_key", "dummy-new").commit())
        assertEquals("dummy-new", SealedKeyVault(phone, name).reading()?.getString("deepseek_key", ""))
    }

    @Test fun aFileSealedWithAnotherKeyIsReplacedOnlyByANewEntry() {
        val sealed = sealOne()
        keys().deleteEntry(alias)
        assertNotNull("another key under the same name", phone.open("$name-other"))
        app.deleteSharedPreferences("$name-other")
        val vault = SealedKeyVault(phone, name)
        assertNull(vault.reading())
        assertNull(vault.writing(mayReplace = false))
        assertArrayEquals(sealed, file.readBytes())
        assertNotNull(vault.writing(mayReplace = true))
        assertArrayEquals(sealed, copies().single().readBytes())
    }
}
