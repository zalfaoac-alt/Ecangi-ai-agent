package org.ecangi.agent.voice.live

internal object VoiceProfile {
    enum class Language { LEBANESE, MSA }
    fun voice(index: Int): String? = when (index) {
        0 -> "Sulafat"
        1 -> "Vindemiatrix"
        3 -> "Charon"
        else -> null
    }
    fun bufferMs(index: Int): Int = when (index) {
        1 -> 500
        2 -> 1000
        3 -> 1500
        4 -> 2000
        5 -> 3000
        else -> 0
    }
    // 24 kHz, mono, 16-bit PCM: 48 bytes per millisecond.
    // Requested capacity, not guaranteed prebuffer time.
    fun playbackBytes(ms: Int, minimum: Int): Int {
        require(ms in setOf(500, 1000, 1500, 2000, 3000))
        require(minimum > 0)
        val bytes = maxOf(ms * 48, minimum)
        return bytes + bytes % 2
    }
    fun instruction(language: Language, voice: String?): String {
        val base = "أنت الواجهة الصوتية لـEagle. انقل طلبات المستخدم إلى نواة Eagle وانطق نتائجها. لا تدّع تنفيذ أعمال أو امتلاك صلاحيات دون نتيجة موثقة."
        val dialect = when (language) {
            Language.LEBANESE -> "احكِ باللهجة اللبنانية المحكية العادية والطبيعية، بلا تقليد منطقة معيّنة أو مبالغة أو خلط بلهجات أخرى. جاوب باختصار ووضوح."
            Language.MSA -> "أجب بالعربية الفصحى فقط، بإيجاز."
        }
        val style = when (voice) {
            "Sulafat", "Vindemiatrix" -> "استخدمي نبرة أنثوية ناضجة وهادئة ودافئة وناعمة، كصوت امرأة في منتصف العمر، بإيقاع طبيعي ومريح من دون تصنّع أو همس مبالغ فيه."
            "Charon" -> "استخدم نبرة هادئة وواضحة وطبيعية، بإيقاع مريح ومن دون مبالغة."
            else -> ""
        }
        return listOf(base, dialect, style).filter { it.isNotBlank() }.joinToString(" ")
    }
}
