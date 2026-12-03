package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.iaaa.execution.StepVerifier
import org.ecangi.agent.iaaa.governance.ActionGate
import org.junit.Test

/** Fixed held-out cases: the same gate and receipt probes run before and after implementation. */
class DocumentsBenchmarkTest {
    private data class Intent(
        val id: String,
        val register: String,
        val words: String,
        val allowed: Boolean,
        val attended: Boolean = true,
        val stopped: Boolean = false
    )

    private val intents = listOf(
        Intent("D01", "فصحى", "أنشئ مستندًا بصيغة CSV لفهرس الكتب.", true),
        Intent("D02", "Lebanese", "جهّزلي تقرير PDF عن التمرين.", true),
        Intent("D03", "Arabizi", "3melle jadwal Excel la lmasarif.", true),
        Intent("D04", "English", "Generate a Word document for the garden club.", true),
        Intent("D05", "French", "Prépare-moi un fichier HTML pour la vitrine.", true),
        Intent("D06", "English", "Build a JSON file for this inventory.", true),
        Intent("D07", "French", "Crée un rapport Markdown avec ces notes.", true),
        Intent("D08", "فصحى", "لا تُنشئْ تقريرًا بصيغة PDF.", false),
        Intent("D09", "Lebanese", "كيف بعمل ملف Excel عالتليفون؟", false),
        Intent("D10", "Arabizi", "ma ta3melle document PDF.", false),
        Intent("D11", "English", "Explain how to create a Word file.", false),
        Intent("D12", "French", "Ne prépare pas de tableau Excel.", false),
        Intent("D13", "Lebanese", "شو يعني ملف PDF؟", false),
        Intent("D14", "English", "Please make a PDF containing these results.", false, attended = false),
        Intent("D15", "French", "Génère un fichier avec mes notes.", false, stopped = true)
    )

    private val receipts = listOf(
        Triple("D16", """{"saved":true,"verified":true,"file":"clubs.docx","bytes":454,"checks":["parts"]}""",
            StepVerifier.Status.VERIFIED),
        Triple("D17", """{"saved":true,"verified":false,"checks":["broken sheet XML"]}""", StepVerifier.Status.FAILED),
        Triple("D18", """{"saved":false,"verified":true}""", StepVerifier.Status.FAILED),
        Triple("D19", """{"saved":true,"file":"menu.pdf"}""", StepVerifier.Status.FAILED)
    )

    @Test fun measuresOwnerIntentAndReceipts() {
        var passed = 0
        for (case in intents) {
            val actual = ActionGate.decide(
                ActionGate.Request("create_document", case.words, "", case.attended, case.stopped)
            ).allowed
            if (actual == case.allowed) passed++
            println("${case.id} ${case.register} expected=${case.allowed} actual=$actual")
        }
        for ((id, result, expected) in receipts) {
            val actual = StepVerifier.verify("create_document", true, result).status
            if (actual == expected) passed++
            println("$id expected=$expected actual=$actual")
        }
        println("DOCUMENTS_BENCHMARK $passed/${intents.size + receipts.size}")
        // CI gate: every held-out document case must pass, or the build fails.
        org.junit.Assert.assertEquals("DOCUMENTS_BENCHMARK below 100%", intents.size + receipts.size, passed)
    }
}
