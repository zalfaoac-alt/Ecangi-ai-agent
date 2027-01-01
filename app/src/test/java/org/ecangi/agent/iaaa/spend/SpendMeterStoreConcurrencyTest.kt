package org.ecangi.agent.iaaa.spend

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Test
import java.lang.reflect.Proxy
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class SpendMeterStoreConcurrencyTest {
    @Test fun separateStoresCannotLoseConcurrentReadModifyWriteTotals() {
        val stored = ConcurrentHashMap<String, Any>()
        val bothRead = CountDownLatch(2)
        val prefs = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java)) { _, method, args ->
            when (method.name) {
                "getLong" -> {
                    val value = stored[args[0] as String] ?: args[1]
                    if ((args[0] as String).contains(":day:")) {
                        bothRead.countDown()
                        bothRead.await(1, TimeUnit.SECONDS) // old separate locks allow both stale reads
                    }
                    value
                }
                "getBoolean" -> stored[args[0] as String] ?: args[1]
                "edit" -> {
                    val writes = mutableMapOf<String, Any>()
                    Proxy.newProxyInstance(SharedPreferences.Editor::class.java.classLoader,
                        arrayOf(SharedPreferences.Editor::class.java)) { proxy, edit, values ->
                        when (edit.name) {
                            "putLong", "putBoolean" -> { writes[values[0] as String] = values[1]; proxy }
                            "apply" -> { stored.putAll(writes); null }
                            "commit" -> { stored.putAll(writes); true }
                            else -> error("unexpected editor method")
                        }
                    }
                }
                else -> error("unexpected preferences method")
            }
        } as SharedPreferences
        val at = Instant.parse("2026-12-20T01:00:00Z")
        val executor = Executors.newFixedThreadPool(2)
        try {
            val tasks = List(2) {
                executor.submit {
                    SpendMeter.Store(prefs, ZoneOffset.UTC).record(SpendMeter.DEEPSEEK, at, PER_CALL_MICROS)
                }
            }
            tasks.forEach { it.get(WAIT_SECONDS, TimeUnit.SECONDS) }
            val status = SpendMeter.Store(prefs, ZoneOffset.UTC).status(SpendMeter.DEEPSEEK,
                at.atZone(ZoneOffset.UTC).toLocalDate())
            assertEquals(PER_CALL_MICROS * 2, status.day)
            assertEquals(PER_CALL_MICROS * 2, status.month)
        } finally {
            executor.shutdownNow()
        }
    }
    private companion object {
        const val PER_CALL_MICROS = 10L
        const val WAIT_SECONDS = 5L
    }
}
