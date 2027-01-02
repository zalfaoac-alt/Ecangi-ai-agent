package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.progress.WorkLog
import org.ecangi.agent.iaaa.research.ResearchBackgroundHandoff
import org.ecangi.agent.iaaa.research.ResearchScheduleReceipt
import org.ecangi.agent.iaaa.research.ResearchTaskReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** A research asked for in a chat ends in that chat, once. */
class ResearchReportsTest {
    private val id = "123e4567-e89b-12d3-a456-426614174000"
    private val asked = listOf(ChatMessage("user", "Research jobs", 1), ChatMessage("assistant", "Scheduled", 2,
        research = id))
    private val chat = ChatSession("chat", "Jobs", asked, 2)
    private val other = ChatSession("other", "Other", listOf(ChatMessage("user", "Hello", 5)), 5)
    private fun task(report: ResearchTaskReport? = ResearchTaskReport("The report", "proof", true)) =
        BackgroundTaskStore.Task(id, BackgroundTaskStore.State.COMPLETED, emptyList(), report = report)

    @Test fun theReportIsWrittenUnderTheReplyThatAnnouncedItAndOnlyOnce() {
        val next = ResearchReports.into(listOf(other, chat), listOf(task()), 10)
        val message = next.first { it.id == "chat" }.messages.last()
        assertEquals("The report", message.content)
        assertEquals("proof", message.verification)
        assertEquals("assistant", message.role)
        assertEquals(other, next.first { it.id == "other" })
        assertSame(next, ResearchReports.into(next, listOf(task()), 20))
    }

    @Test fun anUnfinishedResearchOrADeletedChatChangesNothing() {
        val sessions = listOf(chat)
        assertSame(sessions, ResearchReports.into(sessions, listOf(task(report = null)), 10))
        assertSame(sessions, ResearchReports.into(sessions, emptyList(), 10))
        val gone = listOf(other)
        assertSame(gone, ResearchReports.into(gone, listOf(task()), 10))
    }

    @Test fun theLinkSurvivesSavingAndComesOnlyFromAConfirmedSchedule() {
        assertEquals(listOf(chat), ChatHistoryManager.deserialize(ChatHistoryManager.serialize(listOf(chat))))
        fun records(scheduled: Boolean) =
            ResearchBackgroundHandoff.respond("Research jobs", ResearchScheduleReceipt(id, scheduled)).toolResults
        assertEquals(id, ResearchReports.started(records(true)))
        assertNull(ResearchReports.started(records(false)))
    }

    private fun said(at: Long, text: String = "Two of five done") = mapOf(id to WorkLog.Said(at, text))

    @Test fun whereTheWorkHasGotToIsOneMessageInItsChatRenewedAndThenReplacedByTheReport() {
        val first = ResearchReports.told(listOf(other, chat), said(20))
        assertEquals("Two of five done", first.first { it.id == "chat" }.messages.last().content)
        assertEquals(other, first.first { it.id == "other" })
        assertSame("the same word is not written twice", first, ResearchReports.told(first, said(20)))
        val second = ResearchReports.told(first, said(30, "Four of five done")).first { it.id == "chat" }
        assertEquals(listOf("Four of five done"), second.messages.filter { it.progress != null }.map { it.content })
        assertEquals(listOf(second), ChatHistoryManager.deserialize(ChatHistoryManager.serialize(listOf(second))))
        val ended = ResearchReports.into(listOf(second), listOf(task()), 40).single()
        assertEquals(asked + ended.messages.last(), ended.messages)
        assertEquals("The report", ended.messages.last().content)
        assertEquals(listOf(ended), ResearchReports.told(listOf(ended), said(50)))
    }

    @Test fun wordOfRunningWorkHidesNoAnswerAndIsNotAnsweredAgain() {
        val talk = listOf(ChatMessage("user", "And lunch?", 3), ChatMessage("assistant", "At one", 4),
            ChatMessage("assistant", "Two of five done", 5, progress = id))
        assertEquals(talk, AnswerVersions.shown(talk, emptyMap()))
        assertNull(SendPlan.regenerate(talk))
    }
}
