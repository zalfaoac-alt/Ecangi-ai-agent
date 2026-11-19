package org.ignacio.next.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-256 GCM encryption with non-exportable Android Keystore key.
 * Writes are atomic and verified by decrypting the newly written payload.
 * Decryption failure is fatal: NEVER overwrite undecryptable existing data.
 */
class EncryptedRepository(context: Context) {
    private val atomicFile = AtomicFile(File(context.filesDir, "ignacio-next-state.enc"))
    private val alias = "ignacio-next-aes-v1"
    private val stateFlow = MutableStateFlow(load())
    val changes: StateFlow<Snapshot> = stateFlow

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val old = store.getKey(alias, null) as? SecretKey
        if (old != null) return old
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build())
        return generator.generateKey()
    }

    private fun decrypt(envelope: ByteArray): Snapshot {
        require(envelope.size >= 12 + 16 + 1) { "Invalid encrypted repository envelope" }
        val nonce = envelope.copyOfRange(0, 12)
        val payload = envelope.copyOfRange(12, envelope.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, nonce))
        val decoded = cipher.doFinal(payload)
        return Snapshot.from(JSONObject(String(decoded, Charsets.UTF_8)))
    }

    @Synchronized private fun load(): Snapshot {
        if (!atomicFile.baseFile.exists()) return Snapshot.DEFAULT
        return try { decrypt(atomicFile.readFully()) }
        catch (error: Exception) {
            throw IllegalStateException(
                "Encrypted history cannot be read. Existing data was preserved. " +
                "Do not reinstall or clear storage; inspect Keystore/key integrity.", error)
        }
    }

    /**
     * Android Keystore keys with randomized encryption required must create
     * their own IV. Passing a caller-supplied IV to ENCRYPT_MODE causes a
     * runtime InvalidAlgorithmParameterException on actual Android devices.
     * Keep the same [12-byte IV | GCM ciphertext + tag] envelope on disk.
     */
    private fun encrypt(snapshot: Snapshot): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val nonce = cipher.iv
        check(nonce != null && nonce.size == 12) {
            "Android Keystore returned an invalid AES-GCM IV"
        }
        val ciphertext = cipher.doFinal(snapshot.json().toString().toByteArray(Charsets.UTF_8))
        return nonce + ciphertext
    }

    @Synchronized fun snapshot(): Snapshot = stateFlow.value

    @Synchronized fun change(update: (Snapshot) -> Snapshot): Snapshot {
        val next = update(stateFlow.value)
        val cipherText = encrypt(next)
        // Verify in-memory before touching the only persistent version.
        check(decrypt(cipherText) == next) { "Encrypted write self-check failed" }
        val stream = atomicFile.startWrite()
        try {
            stream.write(cipherText)
            stream.fd.sync()
            atomicFile.finishWrite(stream)
        } catch (e: Exception) {
            atomicFile.failWrite(stream)
            throw e
        }
        stateFlow.value = next
        return next
    }

    fun createConversation(title: String = "New conversation"): Conversation {
        val newChat = Conversation.new(title)
        change { it.copy(conversations = listOf(newChat) + it.conversations) }
        return newChat
    }

    fun renameConversation(id: String, title: String) {
        val clean = title.trim().take(80)
        require(clean.isNotEmpty()) { "Title must not be empty" }
        change { state ->
            require(state.conversations.any { it.id == id }) { "Conversation not found" }
            state.copy(conversations = state.conversations.map { if (it.id == id)
                it.copy(title = clean, updated = System.currentTimeMillis()) else it })
        }
    }

    fun append(chatId: String, message: Message) {
        change { state ->
            require(state.conversations.any { it.id == chatId }) { "Conversation not found" }
            state.copy(conversations = state.conversations.map { chat ->
                if (chat.id != chatId) chat else {
                    val title = if (chat.title == "New conversation" &&
                        message.role == "user" && chat.messages.isEmpty())
                        message.text.take(62).trim() else chat.title
                    chat.copy(title = title, updated = System.currentTimeMillis(),
                        messages = chat.messages + message)
                }
            })
        }
    }

    fun putTask(task: StoredTask) {
        change { it.copy(tasks = listOf(task) + it.tasks.filterNot { old -> old.id == task.id }) }
    }

    fun updateTask(id: String, state: TaskStatus, detail: String) {
        change { snap ->
            snap.copy(tasks = snap.tasks.map {
                if (it.id == id) it.copy(state = state, detail = detail.take(1200),
                    updated = System.currentTimeMillis()) else it
            })
        }
    }

    fun addApproval(request: ApprovalRequest) {
        change { it.copy(approvals = listOf(request) + it.approvals) }
    }

    /**
     * Atomic one-time claim: two approval clicks cannot execute the same action twice.
     * The request is removed durably BEFORE dispatch to Android.
     */
    @Synchronized fun consumeApproval(id: String): ApprovalRequest? {
        val request = stateFlow.value.approvals.firstOrNull { it.id == id }
            ?: return null
        change { snap ->
            snap.copy(approvals = snap.approvals.filterNot { it.id == id })
        }
        return request
    }

    fun saveConfig(config: UserConfig) {
        change { it.copy(config = config) }
    }
}
