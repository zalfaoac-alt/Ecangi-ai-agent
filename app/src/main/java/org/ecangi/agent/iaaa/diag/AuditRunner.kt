package org.ecangi.agent.iaaa.diag

/** A missing or failed probe must never be interpreted as evidence of health. */
object AuditRunner {
    enum class Status { PASS, FAIL, UNKNOWN, NOT_TESTED }
    enum class Domain {
        UNDERSTANDING, REASONING, PLANNING, MEMORY, RESEARCH, CALCULATIONS,
        EXECUTION, APPROVAL, VOICE, IMAGES, DOCUMENTS, UI, NETWORK, PROVIDERS,
        PERFORMANCE, RESOURCES, SECURITY, STORAGE, BACKUP, UPDATES, DIAGNOSTICS
    }
    data class Evidence(val status: Status, val detail: String)
    data class Probe(val id: String, val domain: Domain, val run: () -> Evidence)
    data class Result(val id: String, val domain: Domain, val status: Status, val detail: String, val durationMs: Long = 0)
    data class Report(val results: List<Result>) {
        val complete: Boolean get() = results.map { it.domain }.toSet() == Domain.values().toSet() &&
            results.map { it.id }.distinct().size == results.size &&
            results.none { !validId(it.id) || it.durationMs < 0 || it.detail.isBlank() || it.status == Status.UNKNOWN || it.status == Status.NOT_TESTED }
        val healthy: Boolean get() = complete && results.all { it.status == Status.PASS }
    }

    private fun validId(id: String): Boolean = id.isNotBlank() && !id.trim().startsWith("missing:", ignoreCase = true) && id == id.trim()

    fun run(probes: List<Probe>, timeoutMs: Long = 5000): Report {
        require(timeoutMs in 1..60000)
        val worker = java.util.concurrent.Executors.newSingleThreadExecutor { task -> Thread(task, "eagle-audit-probe").apply { isDaemon = true } }
        var timedOut = false
        try {
        require(probes.all { validId(it.id) })
        require(probes.map { it.id }.distinct().size == probes.size)
        val results = Domain.values().flatMap { domain ->
            val registered = probes.filter { it.domain == domain }
            if (registered.isEmpty()) listOf(Result("missing:" + domain.name, domain, Status.NOT_TESTED, "No registered probe"))
            else registered.map { probe ->
                val started = System.nanoTime()
                val evidence = try {
                    if (timedOut) Evidence(Status.NOT_TESTED, "Skipped after earlier probe timeout")
                    else {
                        val future = worker.submit(java.util.concurrent.Callable { probe.run() })
                        try { future.get(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS) }
                        catch (e: java.util.concurrent.TimeoutException) {
                            timedOut = true
                            future.cancel(true)
                            Evidence(Status.UNKNOWN, "Probe exceeded time budget")
                        } catch (e: java.util.concurrent.ExecutionException) {
                            val cause = e.cause
                            if (cause is java.util.concurrent.CancellationException) throw cause
                            if (cause is InterruptedException) throw cause
                            Evidence(Status.UNKNOWN, "Probe failed: " + (cause?.javaClass?.simpleName ?: "Unknown"))
                        } catch (e: InterruptedException) { future.cancel(true); throw e }
                    }
                } catch (e: Exception) {
                    if (e is java.util.concurrent.CancellationException || e is InterruptedException) throw e
                    Evidence(Status.UNKNOWN, "Probe failed: " + e.javaClass.simpleName)
                }
                val sanitized = Sanitize.text(evidence.detail, 500)
                val checked = if (sanitized.isBlank()) Evidence(Status.UNKNOWN, "No evidence supplied") else Evidence(evidence.status, sanitized)
                Result(probe.id, domain, checked.status, checked.detail, (System.nanoTime() - started) / 1_000_000)
            }
        }
        return Report(results)
        } finally { worker.shutdownNow() }
    }
}
