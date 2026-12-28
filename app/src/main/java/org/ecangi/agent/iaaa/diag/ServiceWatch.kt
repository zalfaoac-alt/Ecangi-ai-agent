package org.ecangi.agent.iaaa.diag

import android.content.Context
import okhttp3.Interceptor
import okhttp3.Response
import okhttp3.Request
import org.ecangi.agent.GroqKeyStore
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
    @Volatile private var credentialStart: (Service, Request) -> ((ServiceCredentialCheck.Status, ServiceCredentialCheck.Basis) -> Unit)? = { _, _ -> null }

    fun log(context: Context): ServiceLog {
        DeviceKey.init(context)
        return ServiceLog(File(File(context.filesDir, "diag"), ServiceLog.NAME))
    }

    fun install(context: Context) {
        val app = context.applicationContext
        note = { service, fault -> runCatching { log(app).note(service, fault, System.currentTimeMillis()) } }
        online = { BackupMind.online(app) }
        credentialStart = { service, request -> observeCredential({ GroqKeyStore(app, it) }, service, request) }
    }

    /** Capture the exact key revision used by this first-party request; late results cannot certify another key. */
    internal fun observeCredential(storeFor: (String) -> GroqKeyStore, service: Service, request: Request):
        ((ServiceCredentialCheck.Status, ServiceCredentialCheck.Basis) -> Unit)? = runCatching {
        val provider = ServiceCredentialCheck.providerFor(request.url.host)
        val expected = service.kind.name.lowercase(java.util.Locale.ROOT)
        if (provider == null || provider != expected || !request.url.isHttps) null else {
            val store = storeFor(provider)
            val snapshot = store.credentialSnapshot()
            val sent = when (provider) {
                "gemini" -> request.header("x-goog-api-key")
                "exa", "composio" -> request.header("x-api-key")
                else -> request.header("Authorization")?.takeIf { it.startsWith("Bearer ") }?.removePrefix("Bearer ")
            }
            if (snapshot == null || sent != snapshot.key) null else {
                { status: ServiceCredentialCheck.Status, basis: ServiceCredentialCheck.Basis ->
                    runCatching { store.recordValidation(snapshot, ServiceCredentialCheck.Evidence(
                        status, System.currentTimeMillis(), basis)) }
                    Unit
                }
            }
        }
    }.getOrNull()

    /** Watches every request of one client; [service] may depend on the address. */
    fun on(service: (host: String) -> Service) = Interceptor { chain ->
        val who = service(chain.request().url.host)
        val observed = credentialStart(who, chain.request())
        val from = System.nanoTime()
        val response: Response = try {
            chain.proceed(chain.request())
        } catch (e: IOException) {
            val call = chain.call()
            val appRefusal = e.javaClass.name.startsWith("org.ecangi")
            val deferred = !appRefusal && call.isCanceled() && e !is SocketTimeoutException &&
                ServiceWatchDeadline.defer(call, who)
            val limit = call.timeout().timeoutNanos()
            val late = e is SocketTimeoutException || limit > 0 && System.nanoTime() - from >= limit
            // Stop also ends a request: that is his choice, not a failure of the service.
            // Eagle's own guards refuse a request before it leaves, with errors of their own.
            when {
                appRefusal || deferred -> Unit
                late -> failed(who, Fault.TIMEOUT)
                !chain.call().isCanceled() -> failed(who, Fault.UNREACHABLE)
            }
            if (!e.javaClass.name.startsWith("org.ecangi") && !chain.call().isCanceled())
                observed?.invoke(ServiceCredentialCheck.Status.NETWORK, ServiceCredentialCheck.Basis.REQUEST_HTTP)
            throw e
        }
        val sent = chain.request().url
        val received = response.request.url
        val provider = ServiceCredentialCheck.providerFor(sent.host)
        val knownSearch = sent.isHttps && provider in setOf("exa", "tavily") && sent.encodedPath == "/search"
        val sameRoute = received.host == sent.host && received.isHttps && received.encodedPath == sent.encodedPath
        // Even without a saved credential, a known search operation may only heal a service incident with a usable
        // response.
        val structured = if (knownSearch && sameRoute && response.isSuccessful) runCatching {
            response.peekBody(250_001).bytes().takeIf { it.size <= 250_000 }?.let { bytes ->
                ServiceCredentialCheck.verifiedSearch(provider, received.encodedPath, response.code, bytes.toString(Charsets.UTF_8))
            }
        }.getOrNull() else null
        if (observed != null && received.host == sent.host && received.isHttps) {
            observed.invoke(if (structured == true) ServiceCredentialCheck.Status.AUTHORIZED else ServiceCredentialCheck.fromHttp(response.code),
                if (structured == true) ServiceCredentialCheck.Basis.STRUCTURED_RESPONSE else ServiceCredentialCheck.Basis.REQUEST_HTTP)
        }
        val fault = Fault.of(response.code)
        if (fault != null) note(who, fault)
        else if (response.isSuccessful && !knownSearch) note(who, null)
        else if (structured != null) note(who, if (structured) null else Fault.SERVER)
        response
    }

    fun on(kind: Service.Kind) = on { Service(kind) }

    /** Keyless search must not be assigned to a saved credential. */
    val search = Interceptor { chain ->
        when (ServiceCredentialCheck.providerFor(chain.request().url.host)) {
            "exa" -> on(Service.Kind.EXA).intercept(chain)
            "tavily" -> on(Service.Kind.TAVILY).intercept(chain)
            else -> chain.proceed(chain.request())
        }
    }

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

    internal fun deadlineExpired(service: Service) = failed(service, Fault.TIMEOUT)

    private fun failed(service: Service, fault: Fault) { if (online()) note(service, fault) }

    val MAILBOX = Service(Service.Kind.GMAIL)
}
