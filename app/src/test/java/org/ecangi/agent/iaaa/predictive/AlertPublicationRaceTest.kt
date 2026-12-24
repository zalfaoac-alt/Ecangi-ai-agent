package org.ecangi.agent.iaaa.predictive
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.After
class AlertPublicationRaceTest {
 @get:Rule val dir=TemporaryFolder()
 @After fun resume()=ScreenPolicy.resume(byOwner=true)
 @Test fun aCommitmentCompletedAfterRevisionCheckBeforeDispatchMustNotAlert()=runBlocking {
   val f=PredictiveFixture(dir.root)
   val signal=PredictiveFixture.signal("a")
   var rows=listOf(signal)
   f.evidence.promises={rows}
   f.consent(daily=true)
   val result=checkNotNull(f.scan(background=true))
   assertTrue(result.batch.alertIds.isNotEmpty())
   // The real UI's PromiseStore.setStatus has no ScreenPolicy or registry fence.
   // A completed write increments revision while the notification permission is being checked.
   f.device.whenAsked={rows=emptyList();f.evidence.changes++}
   runCatching { f.runtime.notify(f.registry,result) }
   assertFalse("an already-completed commitment triggered a misleading alert", "alert" in f.device.log)
 }
 @Test fun aRestoreBeginningAfterAdmissionBeforeDispatchMustNotAlert()=runBlocking {
   val f=PredictiveFixture(dir.root)
   val signal=PredictiveFixture.signal("restore")
   f.evidence.promises={listOf(signal)}
   f.consent(daily=true)
   val result=checkNotNull(f.scan(background=true))
   f.device.whenAsked={f.device.restoring=true}
   runCatching { f.runtime.notify(f.registry,result) }
   assertFalse("an alert was dispatched after restore began", "alert" in f.device.log)
 }
}
