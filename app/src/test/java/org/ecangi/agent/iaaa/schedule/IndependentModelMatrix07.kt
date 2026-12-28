package org.ecangi.agent.iaaa.schedule
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Test
import org.junit.Assert.assertTrue
class IndependentModelMatrix07 {
 @Test fun crossProductOfDailyAlarmOccasionsRequiresRealScheduledOrRetryTime(){
  val now=LocalDateTime.parse("2026-12-28T09:00")
  val tasks=listOf(false,true).flatMap{enabled->listOf("", "2026-12-28T08:15").map{retry->
   ScheduleStore.Entry("synthetic",true,"08:00","fixture",enabled=enabled,days="1",retryAt=retry)
  }}
  val tokens=listOf("","invalid","2026-12-27T08:00","2026-12-28T07:59","2026-12-28T08:00","2026-12-28T08:01","2026-12-28T08:15","2026-12-29T08:00")
  val errors=mutableListOf<String>()
  for(t in tasks)for(token in tokens){
   val oracle=t.enabled && (token=="2026-12-28T08:00" || token.isNotBlank() && token==t.retryAt)
   val actual=Occasions.rings(t,token,now.atZone(ZoneId.of("UTC")))
   if(actual!=oracle)errors+="enabled=${t.enabled} retry=${t.retryAt} token=$token actual=$actual expected=$oracle"
  }
  println("daily matrix cases=${tasks.size*tokens.size} violations=$errors")
  assertTrue(errors.toString(),errors.isEmpty())
  val known=ScheduleStore.Entry("planned",true,"08:00","fixture",plannedFor="2026-12-29T08:00")
  assertTrue(!Occasions.rings(known,"2026-12-28T08:00",now.atZone(ZoneId.of("UTC"))))
  assertTrue(!Occasions.rings(known.copy(plannedFor="invalid"),"2026-12-28T08:00",now.atZone(ZoneId.of("UTC"))))
 }
}
