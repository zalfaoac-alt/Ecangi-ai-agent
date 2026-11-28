package org.ecangi.agent.cleanv2

import android.content.Context
import android.os.Build
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.SpeechRecognizer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.ecangi.agent.cleanv2.VoiceReadinessReport.*

/** Queries declared capabilities without starting the recognizer or requesting a download. Main thread. */
internal object VoiceSttCapabilities {
    data class Packs(val installed: Set<String>, val supported: Set<String>, val pending: Set<String>) {
        private fun contains(tags: Set<String>, tag: String) =
            tags.any { it.replace('_', '-').equals(tag, ignoreCase = true) }

        fun rows(tag: String): List<Row> {
            val pack = when {
                contains(installed, tag) -> Finding.INSTALLED
                contains(pending, tag) -> Finding.PENDING_DOWNLOAD
                contains(supported, tag) -> Finding.DOWNLOADABLE
                else -> Finding.NOT_LISTED
            }
            val listed = pack != Finding.NOT_LISTED
            return listOf(
                Row(Check.STT_LANGUAGE, if (listed) Status.PASS else Status.INCONCLUSIVE, Evidence.ANDROID,
                    if (listed) Finding.AVAILABLE else Finding.NOT_LISTED, tag),
                Row(Check.STT_PACK, when (pack) {
                    Finding.INSTALLED -> Status.PASS
                    Finding.PENDING_DOWNLOAD, Finding.DOWNLOADABLE -> Status.FAIL
                    else -> Status.INCONCLUSIVE
                }, Evidence.ANDROID, pack, tag, advice = when (pack) {
                    Finding.PENDING_DOWNLOAD -> Advice.WAIT_DOWNLOAD
                    Finding.DOWNLOADABLE -> Advice.DOWNLOAD
                    else -> null
                })
            )
        }
    }

    data class Query(val packs: Packs? = null, val error: Int? = null, val timedOut: Boolean = false) {
        fun rows(tag: String): List<Row> {
            if (packs != null) return packs.rows(tag)
            val unsupported = error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED
            val missing = error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
            val finding = when {
                timedOut -> Finding.TIMEOUT
                missing -> Finding.ABSENT
                unsupported -> Finding.ABSENT
                else -> Finding.UNKNOWN
            }
            return listOf(
                Row(Check.STT_LANGUAGE, if (unsupported) Status.UNSUPPORTED else Status.INCONCLUSIVE, Evidence.ANDROID,
                    finding, tag, code = error, advice = Advice.CHOOSE_LANGUAGE.takeIf { unsupported }),
                Row(Check.STT_PACK, when {
                    unsupported -> Status.UNSUPPORTED
                    missing -> Status.FAIL
                    else -> Status.INCONCLUSIVE
                }, Evidence.ANDROID, finding, tag, code = error, advice = Advice.DOWNLOAD.takeIf { missing })
            )
        }
    }

    suspend fun query(context: Context, tag: String): Query {
        if (Build.VERSION.SDK_INT < 33) return Query()
        val recognizer = LocalRecognition.create(context) ?: return Query(error = ContinuousRecognizer.LOCAL_UNAVAILABLE)
        val result = CompletableDeferred<Query>()
        return try {
            recognizer.checkRecognitionSupport(LocalRecognition.request(tag), context.mainExecutor, object : RecognitionSupportCallback {
                override fun onSupportResult(s: RecognitionSupport) {
                    result.complete(Query(Packs(s.installedOnDeviceLanguages.toSet(), s.supportedOnDeviceLanguages.toSet(),
                        s.pendingOnDeviceLanguages.toSet())))
                }

                override fun onError(error: Int) { result.complete(Query(error = error)) }
            })
            withTimeoutOrNull(2_500) { result.await() } ?: Query(timedOut = true)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            Query(error = SpeechRecognizer.ERROR_CLIENT)
        } finally {
            runCatching { recognizer.destroy() }
        }
    }
}
