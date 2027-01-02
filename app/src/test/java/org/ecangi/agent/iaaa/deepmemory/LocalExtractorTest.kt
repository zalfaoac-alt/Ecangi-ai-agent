package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Benchmark of the on-phone extractor (Arabic, Lebanese, English, French). Each case lists the facts that must be
 * found (by a word that must appear); the second list holds messages from which nothing may be extracted.
 * Precision and recall are printed and must stay at 100 % on this set (any rule change is measured against it).
 */
class LocalExtractorTest {
    private val found = listOf(
        "اسمي خليل" to "خليل", "إسمي هو رامي حداد" to "رامي حداد", "my name is John" to "John",
        "je m'appelle Marie" to "Marie",
        "أنا ساكن بزوق مصبح" to "زوق مصبح", "بسكن بجونيه من سنتين" to "جونيه", "أسكن في بيروت" to "بيروت",
        "I live in Dubai" to "Dubai",
        "j'habite à Paris" to "Paris", "بشتغل بشركة شحن" to "شركة شحن", "أعمل في مستودع أدوية" to "مستودع أدوية",
        "I work at Aramex" to "Aramex", "je travaille chez Renault" to "Renault", "أنا مهندس مدني" to "مهندس مدني",
        "I am an accountant" to "accountant", "مرتي اسمها ريما" to "ريما", "ابني اسمه كريم" to "كريم",
        "my daughter's name is Lea" to "Lea", "ma fille s'appelle Chloé" to "Chloé",
        "بحب القهوة بلا سكر" to "القهوة بلا سكر",
        "ما بحب الأكل الحار" to "الأكل الحار", "I love hiking" to "hiking", "je déteste le bruit" to "le bruit",
        "تذكر إنو موعد السفارة يوم الخميس" to "موعد السفارة",
        "remember that my passport expires in March" to "passport expires")
    private val nothing = listOf("شو الطقس اليوم؟", "وين ساكن رئيس الوزراء؟", "لو كنت ساكن بباريس شو بعمل",
        "if I live in Canada what changes",
        "كلمة السر: abc12345", "where do you work?", "ترجم: I live in London")

    @Test fun benchmark() {
        var hits = 0; var wrong = 0
        found.forEach { (msg, word) -> if (LocalExtractor.extract(msg).any {
            it.text.contains(word) }) hits++ else println("MISSED: $msg") }
        nothing.forEach { msg -> if (LocalExtractor.extract(msg).isNotEmpty()) { wrong++;
            println("FALSE: $msg -> ${LocalExtractor.extract(msg)}") } }
        val recall = hits.toDouble() / found.size; val precision = 1.0 - wrong.toDouble() / nothing.size
        println("LocalExtractor benchmark: " +
            "recall=${"%.2f".format(recall)} (${hits}/${found.size}), clean=${"%.2f".format(precision)}")
        assertEquals(1.0, recall, 0.0); assertEquals(1.0, precision, 0.0)
    }

    @Test fun slotsMakeANewValueACorrection() {
        assertEquals("residence", LocalExtractor.extract("أنا ساكن بزوق مصبح").single().slot)
        assertEquals("family:ابني", LocalExtractor.extract("ابني اسمه كريم").single().slot)
        assertNull(LocalExtractor.extract("بحب القهوة").single().slot)
    }

    /** Ordinary chat lines that once produced false facts (independent review) — must give nothing now. */
    @Test fun everydayLinesGiveNoFalseFacts() {
        listOf("اعمل بحث عن أسعار الذهب", "خيي ساكن بفرنسا", "انا عايش عادي الحمدلله", "غيّر اسمي بالتطبيق لـ أبو علي",
            "بحب اعرف شو صار", "my wife is Lebanese", "I work in the morning usually", "بكره ساكن", "انا عم اشتغل كتير")
            .forEach { assertTrue(it, LocalExtractor.extract(it).isEmpty()) }
        assertEquals("المهنة: مهندس", LocalExtractor.extract("أنا مهندس وبحب السفر").single().text)
    }
}
