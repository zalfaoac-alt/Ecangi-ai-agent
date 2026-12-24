package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.ToolLimitEnding

/** What the screen says when the owner's own Stop ended a request: neutral, in the language he wrote in. */
object StopNotice {
    fun forStop(serviceStopped: Boolean, prompt: String): String = when (ToolLimitEnding.languageOf(prompt)) {
        "ar" -> if (serviceStopped) "الخدمة موقوفة. فعّلها ثم أعد المحاولة." else "تم إيقاف الطلب."
        "fr" -> if (serviceStopped) "Le service est arrêté. Activez-le puis réessayez." else "Demande arrêtée."
        else -> if (serviceStopped) "The service is stopped. Turn it on, then try again." else "Request stopped."
    }
}
