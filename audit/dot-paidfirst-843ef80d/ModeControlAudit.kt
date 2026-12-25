package org.ecangi.agent.cleanv2.components
import org.junit.Test
import org.junit.Assert.*
class ModeControlAudit{
 @Test fun ownerCanTurnOffPaidEvenWhenNoFreeServiceIsCurrentlyReady(){
   assertTrue("The owner can always stop paid dispatch; unavailable free service means an honest failure, not a forced paid mode",ModeText.FREE.selectable(false))
 }
}
