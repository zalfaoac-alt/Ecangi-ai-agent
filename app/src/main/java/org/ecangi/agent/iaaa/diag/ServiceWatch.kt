package org.ecangi.agent.iaaa.diag

import android.content.Context
import okhttp3.Interceptor
import okhttp3.Response
import org.ecangi.agent.iaaa.composio.ComposioError
import org.ecangi.agent.iaaa.composio.ComposioFailure
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.provider.BackupMind
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException

/**
 * Learns the health of the services from the requests Eagle makes anyway. It sends nothing of its own, so it costs
 * nothing, and it says when each service was last seen working instead of claiming to know how it is now.
 */
internal object ServiceWatch {
    /** Where a result is written; set at the start of the app. */
    @Volatile var note: (Service, Fault?) -> Unit = { _, _ -> }
    /** Whether the phone itself is online: without a network no service is to blame. */
    @Volatile var online: () -> Boolean = { true }

    fun log(context: Context): ServiceLog {
        DeviceKey.init(context)
        return ServiceLog(File(File(context.filesDir, "diag"), ServiceLog.NAME))
    }

    fun install(context: Context) {
        val app = context.applicationContext
        note = { service, fault -> runCatching { log(app).note(service, fault, System.currentTimeMillis()) } }
        online = { BackupMind.online(app) }
    }

    /** Watches every request of one client; [service] may depend on the address. */
    fun on(service: (host: String) -> Service) = Interceptor { chain ->
        val who = service(chain.request().url.host)
        val from = System.nanoTime()
        val response: Response = try {
            chain.proceed(chain.request())
        } catch (e: IOException) {
            val limit = chain.call().timeout().timeoutNanos()
            val late = e is SocketTimeoutException || limit > 0 && System.nanoTime() - from >= limit
            // Stop also ends a request: that is his choice, not a failure of the service.
            // Eagle's own guards refuse a request before it leaves, with errors of their own.
            when {
                e.javaClass.name.startsWith("org.ecangi") -> Unit
                late -> failed(who, Fault.TIMEOUT)
                !chain.call().isCanceled() -> failed(who, Fault.UNREACHABLE)
            }
            throw e
        }
        val fault = Fault.of(response.code)
        if (fault != null || response.isSuccessful) note(who, fault)
        response
    }

    fun on(kind: Service.Kind) = on { Service(kind) }

    val composio = on(Service.Kind.COMPOSIO)
    fun model(name: String) = on { Service(Service.Kind.MODEL, name) }

    /** The same for his mailbox, which is not reached over HTTP. */
    fun <T> mailbox(work: () -> T): T = try {
        work().also { note(MAILBOX, null) }
    } catch (e: ComposioFailure) {
        when (e.code) {
            ComposioError.AUTH -> note(MAILBOX, Fault.KEY_REFUSED)
            ComposioError.NETWORK -> failed(MAILBOX, if (e.timedOut) Fault.TIMEOUT else Fault.UNREACHABLE)
            ComposioError.RATE_LIMIT -> note(MAILBOX, Fault.LIMIT)
            // The mailbox answered; an ended link belongs to Composio, not to it.
            ComposioError.NOT_FOUND, ComposioError.PROVIDER, ComposioError.CONNECTION_EXPIRED,
            ComposioError.CONNECTION_REVOKED -> Unit
        }
        throw e
    }

    private fun failed(service: Service, fault: Fault) { if (online()) note(service, fault) }

    val MAILBOX = Service(Service.Kind.GMAIL)
}
