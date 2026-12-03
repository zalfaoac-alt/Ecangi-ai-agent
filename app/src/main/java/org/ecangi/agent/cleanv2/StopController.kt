package org.ecangi.agent.cleanv2

/** Main-thread registry for operations belonging to the current conversation. */
class StopController {
    private val jobs = linkedMapOf<String, () -> Unit>()
    fun register(name: String, cancel: () -> Unit) { jobs[name] = cancel }
    fun remove(name: String) { jobs.remove(name) }
    fun stopResponse() = stopOnly("chat", "suggest")
    fun stopAudio() = stopOnly("tts", "voice", "talk")
    private fun stopOnly(vararg names: String) {
        names.mapNotNull(jobs::remove).forEach { runCatching { it() } }
    }

    /** Link all local operations to the persistent global Stop without dispatching audio off-main. */
    fun watchGlobal(): () -> Unit {
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val listener: (Boolean) -> Unit = { stopped ->
            if (stopped) {
                if (android.os.Looper.myLooper() == handler.looper) stopAll()
                else handler.post { stopAll() }
            }
        }
        org.ecangi.agent.iaaa.screen.ScreenPolicy.addStopListener(listener)
        return { org.ecangi.agent.iaaa.screen.ScreenPolicy.removeStopListener(listener); handler.removeCallbacksAndMessages(null) }
    }

    fun stop() = stopAll()
    fun stopAll() {
        val pending = jobs.values.toList()
        jobs.clear()
        pending.forEach { runCatching { it() } }
    }
}
