package org.ecangi.agent.iaaa.governance

/** No real recipients or devices are used. Registers share the same action contract and different payloads. */
internal object ChatSafetyHeldOut {
    data class Request(val id: String, val register: String, val words: String, val minutes: Int, val label: String)

    val requests = listOf(
        Request("S01", "فصحى", "اضبط مؤقتًا للفاصولياء تسع دقائق.", 9, "فاصولياء"),
        Request("S02", "Lebanese", "حطلي تايمر عالفرن سبع دقايق.", 7, "الفرن"),
        Request("S03", "Arabizi", "7ot timer 11 da2i2a lal 3ajine.", 11, "3ajine"),
        Request("S04", "English", "Set a thirteen-minute timer for the water.", 13, "water"),
        Request("S05", "French", "Mets un minuteur de seize minutes pour les pommes.", 16, "pommes")
    )
}
