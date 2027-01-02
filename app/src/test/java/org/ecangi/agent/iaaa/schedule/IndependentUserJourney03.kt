package org.ecangi.agent.iaaa.schedule
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
class IndependentUserJourney03 {
 @Test fun changingTomorrowReminderCannotRewriteYesterdaysMissedDescription(){
   val t=LocalDateTime.parse("2027-02-03T09:00")
   val before=ScheduleStore.Entry(
       "synthetic",false,t.toString(),"old reminder description",repeat="FREQ=DAILY",anchor=t.toString())
   val missed=ReminderDelivery.settled(before,"NOTIFICATIONS_DISABLED",t)
   val moved=ReminderRequest.moved(missed,t.plusDays(2),"replacement description")
   assertEquals("replacement description",moved.text)
   assertTrue(moved.missed)
   println("miss description expected=old reminder description actual=${moved.missedView().text}")
   assertEquals("old reminder description",moved.missedView().text)
 }
 @Test fun unmodifiedMissStillShowsItsOwnDescription(){
   val t=LocalDateTime.parse("2027-02-03T09:00")
   val e=ScheduleStore.Entry("synthetic",false,t.toString(),"unchanged")
   assertEquals("unchanged",ReminderDelivery.settled(e,"NOTIFICATIONS_DISABLED",t).missedView().text)
 }

 @Test fun historicalPrivateWordsDoNotEscapeInModelListOrUnmaskedBackup(){
    val t=LocalDateTime.parse("2027-02-03T09:00")
    val fake="synthetic-secret-fixture-12345"
    val e=ScheduleStore.Entry("abcdef12",false,t.toString(),"api_key=$fake")
        .recordMiss(t.toString(),"api_key=$fake","not_shown")
    val portable=ScheduleStore.portable(e)
    assertFalse(portable.toString().contains(fake))
    assertTrue(portable.has("missedText") && portable.has("missedResult"))
    val model=ScheduleStore.modelRow(e,100)
    assertFalse(model.has("missedText")); assertFalse(model.has("missedResult"))
    assertFalse(model.toString().contains(fake))
    assertEquals("abcdef12",model.getString("id"))
 }
}
