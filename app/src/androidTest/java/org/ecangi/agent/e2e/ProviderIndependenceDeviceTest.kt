package org.ecangi.agent.e2e

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.composio.ComposioFailure
import org.ecangi.agent.iaaa.composio.DirectGmailAccount
import org.ecangi.agent.iaaa.composio.DirectMailbox
import org.ecangi.agent.iaaa.composio.GmailImapMailbox
import org.ecangi.agent.iaaa.composio.MailMessageJson
import org.ecangi.agent.iaaa.composio.MailText
import org.ecangi.agent.iaaa.composio.OutgoingMail
import org.ecangi.agent.iaaa.provider.BackupModel
import org.ecangi.agent.iaaa.provider.BackupRoute
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.util.Properties
import javax.mail.Session
import javax.mail.internet.MimeMessage

/** What only real Android can prove: the packaged mail library, the encrypted key store and the saved settings. */
@RunWith(AndroidJUnit4::class)
class ProviderIndependenceDeviceTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val account = checkNotNull(DirectGmailAccount.of("owner@example.com", "abcdefghijklmnop"))

    @After fun clean() {
        BackupModel.Store(context).remove()
        val direct = DirectGmailAccount.Store(context)
        if (direct.read()?.id == account.id) assertTrue(direct.removeIf(account.id))
    }

    @Test fun anArabicMailWithAFileIsWrittenAndReadOnAndroid() {
        val session = Session.getInstance(Properties())
        val file = DirectMailbox.File("تقرير.pdf", "application/pdf", byteArrayOf(1, 2, 3))
        OutgoingMail.handlers()
        val built = OutgoingMail.build(session, account.address, DirectMailbox.Outgoing(
            DirectMailbox.People(listOf("a@example.com"), emptyList(), emptyList()),
            "موضوع", "نص", null, file), null)
        val wire = ByteArrayOutputStream().apply { built.writeTo(this) }.toByteArray()
        val read = MimeMessage(session, wire.inputStream())
        assertEquals("نص", MailText.of(read)?.trim())
        var bytes = ByteArray(0)
        MailMessageJson.walk(read) { part, _ -> if (part.fileName != null) bytes = part.inputStream.readBytes() }
        assertArrayEquals(file.bytes, bytes)
    }

    /** A made-up account: Google refuses it or is unreachable. Either way the library runs and fails cleanly. */
    @Test fun theMailLibraryConnectsAndReportsFailureCleanly() {
        assertThrows(ComposioFailure::class.java) { GmailImapMailbox(account).check() }
    }

    @Test fun theBackupModelIsUsedOnlyAfterItsExam() {
        val store = BackupModel.Store(context)
        val model = checkNotNull(BackupModel.of("One", "https://a.example/v1", "m", "0", "0"))
        store.save(model, "synthetic-key")
        assertNull(BackupRoute.of(context))
        store.update { it.copy(passed = it.fingerprint("synthetic-key")) }
        assertNotNull(BackupRoute.of(context))
        assertEquals("deepseek", ModelProviderFactory.primaryId(context))
        store.update { it.copy(shareAll = true, first = true) }
        assertTrue(ModelProviderFactory.primaryId(context).startsWith("backup:a.example/m#"))
        store.remove()
        assertEquals("deepseek", ModelProviderFactory.primaryId(context))
        assertNull(BackupRoute.of(context))
    }

    @Test fun theMailLoginIsStoredAndRemoved() {
        val store = DirectGmailAccount.Store(context)
        store.save(account)
        assertEquals(account.identity, store.read()?.identity)
        val different = checkNotNull(DirectGmailAccount.of("other@example.com", "abcdefghijklmnop"))
        assertFalse(store.removeIf(different.id))
        assertEquals(account.identity, store.read()?.identity)
        assertTrue(store.removeIf(account.id))
        assertNull(store.read())
    }
}
