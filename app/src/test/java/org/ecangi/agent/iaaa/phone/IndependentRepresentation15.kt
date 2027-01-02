package org.ecangi.agent.iaaa.phone
import org.junit.Test
import org.junit.Assert.assertTrue
import java.time.*
class IndependentRepresentation15 {
 @Test fun calendarLocalTimeMustAgreeWithIndependentZoneRuleOracle(){
  val errors=mutableListOf<String>();var checked=0
  for(name in listOf("Europe/Paris","America/New_York","Asia/Beirut")){
   val zone=ZoneId.of(name);val year=Instant.parse("2026-01-01T00:00:00Z")
   val first=zone.rules.nextTransition(year)!!
   val second=zone.rules.nextTransition(first.instant.plusSeconds(1))!!
   for(local in listOf(first,second).flatMap { candidates(it) }){
    val offsets=zone.rules.getValidOffsets(local);val oracle=offsets.singleOrNull()
        ?.let{local.toInstant(it).toEpochMilli()}
    val actual=PhoneIntents.epochMillis(local.toString(),zone);checked++
    if(actual!=oracle)errors+="$name $local expected=$oracle actual=$actual"
   }
  }
  assertTrue(checked == 12)
  println("zone cases=$checked discrepancies=$errors")
  assertTrue(errors.toString(),errors.isEmpty())
 }
 private fun candidates(t: java.time.zone.ZoneOffsetTransition): List<LocalDateTime> {
  val middle=if(t.isGap)t.dateTimeBefore.plusMinutes(15) else t.dateTimeAfter.plusMinutes(15)
  return listOf(middle,t.dateTimeAfter.plusHours(3))
 }
}
