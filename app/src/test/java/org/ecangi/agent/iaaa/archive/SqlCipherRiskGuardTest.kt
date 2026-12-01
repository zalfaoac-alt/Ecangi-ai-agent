package org.ecangi.agent.iaaa.archive

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Temporary guard while SQLCipher stays at 4.16.0 (owner's written acceptance, 1 Dec 2026).
 * CVE-2026-51936 is tied to sqlcipher_export and ATTACH. The app must never call them.
 * Remove this guard when the build moves to SQLCipher 4.19.0 (needs compileSdk 37).
 */
class SqlCipherRiskGuardTest {
    private val banned = listOf("sqlcipher_export", "ATTACH DATABASE", "ATTACH '")

    @Test fun appCodeNeverCallsTheAffectedSqlCipherFeatures() {
        val hits = File("src/main/java").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { file -> file.readLines().mapIndexed { i, line -> Triple(file.path, i + 1, line) } }
            .filter { (_, _, line) -> banned.any { line.contains(it, ignoreCase = true) } }
            .map { (path, line, _) -> "$path:$line" }
            .toList()
        assertTrue("Affected SQLCipher call found (CVE-2026-51936): $hits", hits.isEmpty())
    }
}
