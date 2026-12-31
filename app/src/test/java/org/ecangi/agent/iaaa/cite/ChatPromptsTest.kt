package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatPromptsTest {
    @Test fun systemPromptCarriesRulesCapabilitiesAndFormat() {
        val p = ChatPrompts.system("CAPS-LINE", "2026-11-23", "Asia/Beirut")
        assertTrue(p.contains("Today's date is 2026-11-23. Device timezone: Asia/Beirut."))
        assertTrue(p.contains("CAPS-LINE"))
        assertTrue(p.contains("Never search for small talk."))
        assertTrue(p.contains("in the language of the user's latest message"))
        assertTrue(p.contains("{\"mode\":\"chat\",\"answer\":\"...\",\"citations\":[],\"claimed_actions\":[],\"apps\":[],\"current\":false,\"language\":\"ar-msa\"}"))
        assertTrue(p.contains("language is required"))
        assertTrue(p.contains("current is required"))
        assertTrue(p.contains("apps is required"))
        assertTrue(p.contains("How to do something in a named product"))
        assertTrue(p.contains("claimed_actions is required"))
        assertTrue(p.contains("sourceIds from earlier messages are not valid in this request."))
        assertFalse(p.contains("MUST be ONLY a JSON array"))
        assertTrue(p.contains("You are Eagle"))
        assertTrue(p.contains("When the user calls you by this name"))
        assertTrue(p.contains("Follow exactly any format the user asks for"))
        assertTrue(p.contains("GitHub pipe table"))
        assertTrue(p.contains("put the marker inside the cell"))
        assertTrue(p.contains("cite all of them, for example [1][2]"))
        assertTrue(p.contains("state the year of every figure"))
        assertTrue(p.contains("Always research factual requests"))
        assertTrue(p.contains("Research again when a question is repeated or corrected"))
        assertTrue(p.contains("never invent a past conversation"))
        assertTrue(p.contains("one verbatim supporting quote per figure"))
        assertTrue(p.contains("Each factual table cell must have its own citation marker"))
        assertTrue(p.contains("Do not end with a question or offer"))
        assertTrue(p.contains("Never ask permission to research"))
        assertTrue(p.contains("call remember in the same turn with a short key and the exact fact"))
        assertTrue(p.contains("without a successful remember result"))
        assertTrue(p.contains("call recall first"))
    }

    @Test fun promptRequiresCurrentTurnWorkAndFreshEvidence() {
        val p = ChatPrompts.system("CAPS", "2026-11-25", "Asia/Beirut")
        assertTrue(p.contains("Complete the requested work in the current turn"))
        assertTrue(p.contains("Never defer unfinished work to a future request"))
        assertTrue(p.contains("in the next request"))
        assertTrue(p.contains("لاحقاً"))
        assertTrue(p.contains("dans la prochaine"))
        assertTrue(p.contains("report the verified partial results and the actual limitation now"))
        assertTrue(p.contains("call web_search and read_web_page again in the current turn"))
        assertTrue(p.contains("Re-read historical source pages before citing them"))
        assertTrue(p.contains("use only sourceIds and verbatim quotes obtained in the current request"))
    }

    @Test fun backgroundResearchExceptionRequiresNativeReceiptNotACompletedReportClaim() {
        val p = ChatPrompts.system("CAPS", "2026-11-25", "Asia/Beirut")
        assertTrue(p.contains("call think_deeply with research=true"))
        assertTrue(p.contains("The sole exception is a durable background research task confirmed by a native scheduling receipt, never a model promise."))
        assertTrue(p.contains("A scheduling receipt does not establish a completed report."))
    }

    @Test fun eachQuoteHasItsOwnCitationNumber() {
        val p = ChatPrompts.system("CAPS", "2026-11-25", "Asia/Beirut")
        assertTrue(p.contains("Give each quote its own citation number, even when several quotes come from the same page: [1], [2], [3]... Never reuse a number for a different quote. Quotes stay in the page's original language, copied exactly, never translated."))
    }

    @Test fun quotesRequireFullContextAndFortyCharacters() {
        val p = ChatPrompts.system("CAPS", "2026-11-25", "Asia/Beirut")
        assertTrue(p.contains("Each quote must be the full sentence or table row that contains the figure and says what it measures (at least 40 characters), copied exactly. Never quote a number alone."))
        assertFalse(p.contains("at least 20 characters"))
    }

    @Test fun clarificationIsARealQuestionAndTranslationsAreIntroduced() {
        val p = ChatPrompts.system("CAPS", "2026-11-26", "Asia/Beirut")
        assertTrue(p.contains("ending with a question mark ('?' or the Arabic '؟')"))
        assertTrue(p.contains("do not search: reply with one short question"))
        assertTrue(p.contains("For a translation request, introduce the translation"))
        assertTrue(p.contains("Answer from attached content only"))
    }

    @Test fun officialSourcesComeFirst() {
        val p = ChatPrompts.system("CAPS", "2026-11-26", "Asia/Beirut")
        assertTrue(p.contains("Prefer official and primary sources"))
    }

    /** Owner phone test Dec 10 2026: ids, status blocks and copied app lines must not come from the model. */
    @Test fun ownerGetsShortPlainRepliesWithoutIdsOrCopiedStatusLines() {
        val p = ChatPrompts.system("CAPS", "2026-12-10", "Asia/Beirut")
        assertTrue(p.contains("Never show internal identifiers"))
        assertTrue(p.contains("never claim an action unless you called its tool in THIS reply"))
        assertTrue(p.contains("exact clock time from the tool result"))
        assertTrue(p.contains("never mention its size, bytes, folder or storage location"))
        assertTrue(p.contains("call think_deeply once, first"))
        assertTrue(p.contains("call connect_dots with their names first"))
        assertTrue(p.contains("he is your only user"))
        assertTrue(p.contains("call learn_lesson with the rule"))
        assertTrue(p.contains("call think_deeply with research true"))
        assertTrue(p.contains("no saving dates, record names, quotes of his words"))
        assertTrue(p.contains("Records marked unconfirmed or model inference are not his words"))
    }
    @Test fun ownerAppsUseComposioBeforeDeclaringThemUnavailable() {
        val prompt = ChatPrompts.system("composio_search, composio_connect", "2026-12-11", "Asia/Beirut")
        assertTrue(prompt.contains("Gmail, Google Calendar, Google Drive"))
        assertTrue(prompt.contains("call composio_search or composio_connect before saying"))
        assertTrue(prompt.contains("never retry composio_connect for the same toolkit in this turn"))
        assertTrue(prompt.contains("do not include sensitive data"))
    }
    @Test fun confidenceIsRequestedAsMetadataNotAsConfirmationOrEvidence() {
        val p = ChatPrompts.system("CAPS", "2026-12-13", "UTC")
        for (claim in ClaimType.entries) assertTrue(p.contains(claim.wire))
        assertTrue(p.contains("never substitutes for evidence, a tool receipt, or approval"))
        assertTrue(ChatPrompts.formatRetry("bad_mode").contains("\"confidence\""))
        assertTrue(ChatPrompts.truncatedRetry().contains("\"confidence\""))
    }

    /** COM-11, COM-12, COM-17, SRC-11, SRC-14. What a real model does with these rules is not shown here. */
    @Test fun termsContradictionsOriginAndAuthorsRightsHaveTheirOwnRules() {
        val p = ChatPrompts.system("CAPS", "2026-12-26", "Asia/Beirut")
        assertTrue(p.contains("Use the correct professional term"))
        assertTrue(p.contains("explain it in a few plain words the first time it appears"))
        assertTrue(p.contains("disagrees with something he said earlier in this conversation"))
        assertTrue(p.contains("Do not reproduce or translate whole articles"))
        assertTrue(p.contains("never present his private information as a published fact"))
    }
}
