package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.promises.CommitmentFixtures.NOW
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.TODAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.chat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitmentReaderTest {
    private fun found(thread: SourceThread, side: String, party: String, quote: String, certainty: String = "clear") =
        CommitmentReader.records(thread, """{"commitments":[{"sourceId":"${thread.texts.first().id}","side":"$side",
            "party":"$party","quote":"$quote","certainty":"$certainty"}]}""", NOW)

    @Test fun aChatNoteInAnyOfHisLanguagesBecomesARecordWithItsExactWords() {
        mapOf(
            "وعدت سامر أرسل له العرض بكرا." to "سامر", "I promised Karim the plan tomorrow." to "Karim",
            "J'ai promis à Leila d'envoyer le devis demain." to "Leila", "wa3adet Rami eb3atlo l malaf bokra." to "Rami"
        ).forEach { (sentence, person) ->
            val record = found(chat(sentence), "OWED_BY_OWNER", person, sentence).single()
            assertEquals(person, record.counterpartyName)
            assertEquals("", record.counterpartyAddress)
            assertEquals(sentence, record.evidenceQuote)
            assertEquals(TODAY.plusDays(1), record.due)
            assertEquals(CommitmentStage.ACTIVE, record.track?.stage)
            assertEquals(CommitmentGrounding.PROBABLE, record.track?.grounding)
        }
    }

    @Test fun inventedWordsPeopleOrSourcesAreDropped() {
        val thread = chat("I promised Karim the plan.")
        assertTrue(found(thread, "OWED_BY_OWNER", "Karim", "I promised Karim the money.").isEmpty())
        assertTrue(found(thread, "OWED_BY_OWNER", "Nadim", "I promised Karim the plan.").isEmpty())
        assertTrue(found(thread, "SOMEONE", "Karim", "I promised Karim the plan.").isEmpty())
        assertTrue(CommitmentReader.records(thread, """{"commitments":[{"sourceId":"other"}]}""", NOW).isEmpty())
    }

    @Test fun doubtQuestionsAndQuotedSpeechStayProposals() {
        listOf("Did I promise Karim the plan?" to "clear", "I promised Karim the plan." to "unclear",
            "Karim wrote “I will pay.” to me." to "clear").forEach { (sentence, certainty) ->
            val record = found(chat(sentence), "OWED_BY_OWNER", "Karim", sentence, certainty).single()
            assertTrue(sentence, record.needsReview)
            assertEquals(CommitmentStage.PROPOSED, record.track?.stage)
        }
    }

    @Test fun aFileAloneNeverProvesWhoAgreed() {
        val file = SourceThread(CommitmentChannel.FILE, "f".repeat(64), CommitmentFiles.ACCOUNT, "contract.pdf",
            "content://docs/1", listOf(SourceText("passage-1", NOW, null, "The supplier Orion delivers the units.")))
        val record = found(file, "OWED_TO_OWNER", "Orion", "The supplier Orion delivers the units.").single()
        assertTrue(record.needsReview)
        assertEquals("contract.pdf", record.track?.origin?.label)
        assertEquals("content://docs/1", record.track?.origin?.uri)
    }

    @Test fun inATwoSidedConversationTheOneWhoMustActMustBeTheOneWhoSpoke() {
        fun business(mine: Boolean) = SourceThread(CommitmentChannel.WHATSAPP, "w".repeat(64),
            CommitmentReader.digest("wa"), "WhatsApp Business", "",
            listOf(SourceText("wa-000001", NOW, mine, "I will bring the boxes.")), "+96170000000")
        assertFalse(found(business(false), "OWED_TO_OWNER", "x", "I will bring the boxes.").single().needsReview)
        assertTrue(found(business(true), "OWED_TO_OWNER", "x", "I will bring the boxes.").single().needsReview)
    }

    @Test fun privateNumbersNeverReachTheModelAndPreferencesDo() {
        val prompt = CommitmentReader.prompt(chat("Card 4111 1111 1111 1111 for Karim."), "- short answers")
        assertFalse("4111 1111 1111 1111" in prompt)
        assertTrue("- short answers" in prompt)
        assertFalse("PREFERENCES" in CommitmentReader.prompt(chat("Hello Karim."), ""))
    }
}
