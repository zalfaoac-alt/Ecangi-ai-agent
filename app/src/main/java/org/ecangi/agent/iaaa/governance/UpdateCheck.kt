package org.ecangi.agent.iaaa.governance

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import org.ecangi.agent.iaaa.diag.BuildLineage
import org.ecangi.agent.iaaa.diag.Incident
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipFile

/**
 * SEC-22: is this update file really Eagle's, whole, and newer than what is installed? The phone itself refuses another
 * signature over an installed app, but only at the last step and with no reason; a first installation has no such guard.
 * Eagle never installs anything: it reads the file, answers, and forgets it.
 */
object UpdateCheck {
    enum class Verdict { NEWER, SAME, OLDER, UNKNOWN_LINE, OTHER_APP, OTHER_SIGNER, UNREADABLE }

    /** What identifies an app file: its name, who signed it (certificate fingerprints), and the history it was built from. */
    data class Seal(val app: String, val signers: Set<String>, val version: Long, val lineage: BuildLineage?)

    /** Order matters: nothing the file says about its age is worth reading before its signature is Eagle's. */
    fun judge(mine: Seal, file: Seal?): Verdict = when {
        file == null || file.signers.isEmpty() -> Verdict.UNREADABLE
        file.app != mine.app -> Verdict.OTHER_APP
        mine.signers.isEmpty() || !file.signers.containsAll(mine.signers) -> Verdict.OTHER_SIGNER
        file.version > mine.version -> Verdict.NEWER
        file.version < mine.version -> Verdict.OLDER
        else -> byHistory(mine.lineage?.shas.orEmpty(), file.lineage?.shas.orEmpty())
    }

    /** The same version number on both: the history each was built from decides. */
    private fun byHistory(here: Set<String>, there: Set<String>): Verdict = when {
        here.isEmpty() || there.isEmpty() -> Verdict.UNKNOWN_LINE
        here.first() == there.first() -> Verdict.SAME
        here.first() in there -> Verdict.NEWER
        there.first() in here -> Verdict.OLDER
        else -> Verdict.UNKNOWN_LINE
    }

    /** What changed under Eagle since it last started; null when it is the same version or a proper update. */
    fun changed(before: Seal, now: Seal): Incident? = when (judge(before, now)) {
        Verdict.OTHER_SIGNER, Verdict.OTHER_APP, Verdict.UNREADABLE -> incident("signature-changed", Incident.Severity.P1,
            "Eagle's signature changed since the last start", "the same signature after every update")
        Verdict.OLDER -> incident("older-version", Incident.Severity.P2,
            "An older Eagle was installed over a newer one", "each version is newer than the one before")
        else -> null
    }

    /** The installed Eagle, from the phone's own record. */
    fun installed(c: Context): Seal {
        val info = c.packageManager.getPackageInfo(c.packageName, flags())
        return Seal(info.packageName, signers(info), version(info), BuildLineage.load(c))
    }

    /** The file he picked, copied to a private place, read, and deleted again whatever happens. */
    fun file(c: Context, uri: Uri): Verdict {
        val copy = File.createTempFile("update", ".apk", c.cacheDir)
        return try {
            val input = c.contentResolver.openInputStream(uri) ?: throw IOException("no file")
            input.use { from -> copy.outputStream().use { limited(from, it, MAX_BYTES) } }
            judge(installed(c), read(c, copy))
        } finally {
            copy.delete()
        }
    }

    /** null when the phone cannot open it as an app or its signature does not match its contents. */
    internal fun read(c: Context, apk: File): Seal? {
        val info = c.packageManager.getPackageArchiveInfo(apk.path, flags()) ?: return null
        val signed = signers(info)
        return if (signed.isEmpty()) null else Seal(info.packageName, signed, version(info), lineage(apk))
    }

    internal fun lineage(apk: File): BuildLineage? = try {
        ZipFile(apk).use { zip ->
            val entry = zip.getEntry("assets/" + BuildLineage.ASSET) ?: return null
            BuildLineage.parse(zip.getInputStream(entry).use { it.readNBytesUpTo(MAX_LINEAGE) }.toString(Charsets.UTF_8))
        }
    } catch (_: IOException) { null }

    internal fun limited(from: InputStream, to: java.io.OutputStream, limit: Long) {
        val buffer = ByteArray(PIECE)
        var total = 0L
        while (true) {
            val n = from.read(buffer)
            if (n < 0) return
            total += n
            if (total > limit) throw IOException("larger than an Eagle file can be")
            to.write(buffer, 0, n)
        }
    }

    internal fun print(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** At each start: compares Eagle with what it was, then remembers what it is now. */
    fun atStart(c: Context): Incident? {
        val kept = c.getSharedPreferences("eagle_update", Context.MODE_PRIVATE)
        val now = installed(c)
        val signers = kept.getStringSet("signers", null)
        val found = signers?.let { changed(Seal(now.app, it.toSet(), kept.getLong("version", 0),
            BuildLineage.parse(kept.getString("lineage", null).orEmpty())), now) }
        kept.edit().putStringSet("signers", now.signers).putLong("version", now.version)
            .putString("lineage", now.lineage?.let { l -> (listOf("ref=" + l.ref) + l.shas).joinToString("\n") }).apply()
        return found
    }

    private const val MAX_BYTES = 400L * 1024 * 1024
    private const val PIECE = 64 * 1024
    private const val MAX_LINEAGE = PIECE
}

private fun InputStream.readNBytesUpTo(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    UpdateCheck.limited(this, out, limit.toLong())
    return out.toByteArray()
}

@Suppress("DEPRECATION")
private fun flags() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES

@Suppress("DEPRECATION")
private fun version(info: PackageInfo) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()

@Suppress("DEPRECATION")
private fun signers(info: PackageInfo): Set<String> {
    val found = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.signingInfo?.let {
        if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory ?: it.apkContentsSigners
    } else info.signatures
    return found.orEmpty().map { UpdateCheck.print(it.toByteArray()) }.toSet()
}

private fun incident(rule: String, severity: Incident.Severity, title: String, expected: String) =
    Incident(Incident.fingerprint("update", rule), "update", rule, severity, title, expected, title, emptyList(), Incident.Cause.CONFIRMED)
