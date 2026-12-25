package org.ecangi.agent.iaaa.modules
import org.junit.Test
import org.junit.Assert.*
import java.io.File
import java.nio.file.Files
import android.content.Context
import org.ecangi.agent.iaaa.screen.ScreenModule
class StopAllRecoveryTest {
 @Test fun lossOfStateFileMustNotResurrectModulesAfterOwnerStopAll(){
   val folder=Files.createTempDirectory("stop-all-recovery").toFile();val state=File(folder,"states.json");val audit=File(folder,"audit.jsonl")
   val r=ModuleRegistry(state,ModuleAuditLog(audit));r.register(ScreenModule(Context()));r.enableByDefault(ScreenModule.ID)
   assertTrue(r.isEnabled(ScreenModule.ID));assertTrue(r.stopAll());assertFalse(r.isEnabled(ScreenModule.ID));assertTrue(state.delete())
   val reopened=ModuleRegistry(state,ModuleAuditLog(audit));reopened.register(ScreenModule(Context()));reopened.enableByDefault(ScreenModule.ID)
   assertFalse("Owner's Stop All is present in surviving audit log but screen authority was revived after loss of state file",reopened.isEnabled(ScreenModule.ID))
 }
}
