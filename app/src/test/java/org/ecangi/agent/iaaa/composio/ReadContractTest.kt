package org.ecangi.agent.iaaa.composio

import org.ecangi.agent.iaaa.composio.ComposioGate.Tier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadContractTest {
    private val changes = mapOf(
        "googledrive" to listOf("GOOGLEDRIVE_DELETE_FILE", "GOOGLEDRIVE_CREATE_PERMISSION", "GOOGLEDRIVE_LIST_FILES"),
        "outlook" to listOf("OUTLOOK_BATCH_MOVE_MESSAGES", "OUTLOOK_REPLY_EMAIL"),
        "zoho_mail" to listOf("ZOHO_MAIL_MESSAGES_SEND_EMAIL", "ZOHO_MAIL_FOLDERS_UPDATE_FOLDER"),
        "gmail" to listOf("GMAIL_SEND_EMAIL"),
        "github" to listOf("GITHUB_CREATE_OR_UPDATE_FILE_CONTENTS", "GITHUB_MARK_A_THREAD_AS_READ",
            "GITHUB_RE_RUN_FAILED_JOBS_FROM_A_WORKFLOW_RUN", "GITHUB_CREATE_A_REPLY_FOR_A_REVIEW_COMMENT"))

    @Test fun aChangeLabelledAsAReadIsStillAChange() = changes.forEach { (toolkit, slugs) ->
        slugs.forEach { slug ->
            assertFalse(slug, ReadContract.holds(toolkit, slug))
            val tier = ComposioGate.effectiveTier(toolkit, slug, Tier.READ_ONLY)
            assertEquals(slug, if (toolkit == "github") Tier.HUMAN_ONLY else Tier.STRICT, tier)
            assertFalse(tier.canRemember)
        }
    }

    @Test fun knownReadsStayReadsAndTheCatalogMayStillRaiseThem() {
        listOf("googledrive" to "GOOGLEDRIVE_FIND_FILE", "googledrive" to "GOOGLEDRIVE_FIND_FOLDER",
            "googledrive" to "GOOGLEDRIVE_GET_FILE_METADATA", "outlook" to "OUTLOOK_GET_MESSAGE", "Outlook" to "OUTLOOK_LIST_MAIL_FOLDERS",
            "zoho_mail" to "ZOHO_MAIL_SEARCH_MESSAGES",
            "github" to "GITHUB_LIST_COMMITS").forEach { (toolkit, slug) ->
            assertTrue(slug, ReadContract.holds(toolkit, slug))
            assertEquals(slug, Tier.READ_ONLY, ComposioGate.effectiveTier(toolkit, slug, Tier.READ_ONLY))
            assertTrue(ComposioGate.effectiveTier(toolkit, slug, Tier.CONFIRM) != Tier.READ_ONLY)
        }
    }

    @Test fun aReadOfOneAppIsNotAReadOfAnotherAndUnknownMailAppsHaveNone() {
        assertFalse(ReadContract.holds("zoho_mail", "OUTLOOK_GET_MESSAGE"))
        ComposioGate.MAIL_TOOLKITS.minus(setOf("outlook", "zoho_mail")).forEach {
            assertEquals(it, Tier.STRICT, ComposioGate.effectiveTier(it, it.uppercase() + "_LIST_MESSAGES",
                Tier.READ_ONLY))
        }
    }
}
