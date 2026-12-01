package org.ecangi.agent.cleanv2

/**
 * The Stop button stops the running request and confirms it at once, on the click, so the owner is never left
 * waiting for a coroutine to report back. The stopped answer is never shown afterwards (the job is cancelled).
 */
internal fun stopChat(controller: StopController, wasBusy: Boolean, showError: (String) -> Unit) {
    controller.stopAll()
    if (wasBusy) showError("تم إيقاف الطلب")
}
