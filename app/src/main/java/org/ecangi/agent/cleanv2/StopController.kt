package org.ecangi.agent.cleanv2

/** Main-thread registry for operations belonging to the current conversation. */
class StopController {
    private val jobs = linkedMapOf<String, () -> Unit>()
    fun register(name: String, cancel: () -> Unit) { jobs[name] = cancel }
    fun remove(name: String) { jobs.remove(name) }
    fun stop() = stopAll()
    fun stopAll() {
        val pending = jobs.values.toList()
        jobs.clear()
        pending.forEach { runCatching { it() } }
    }
}
