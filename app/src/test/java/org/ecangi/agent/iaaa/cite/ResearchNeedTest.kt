package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Test

class ResearchNeedTest {
    @Test fun multilingualResearchAndDirectCases() {
        val cases = listOf(
            "What is the population of Lebanon?" to true,
            "Who is the current president?" to true,
            "Compare Beirut and Paris" to true,
            "When was the treaty signed?" to true,
            "What is the world record?" to true,
            "Hello!" to false,
            "Write a story about 2025" to false,
            "What is gravity?" to false,
            "Who are you?" to false,
            "كم عدد سكان لبنان؟" to true,
            "من هو الرئيس الحالي؟" to true,
            "قارن أسعار التفاح والكرز" to true,
            "مرحبا" to false,
            "ترجم هذا النص" to false,
            "ما هو الذكاء الاصطناعي؟" to false,
            "Combien coûte le produit ?" to true,
            "Quel est le président actuel ?" to true,
            "Comparez les deux pays" to true,
            "Bonjour!" to false,
            "Traduis ce texte" to false,
            "Qu'est-ce que la gravité ?" to false,
            "And Sidon?" to true
        )
        cases.forEach { (question, expected) ->
            assertEquals(question, expected, ResearchNeed.requiresResearch(question))
        }
    }
}
