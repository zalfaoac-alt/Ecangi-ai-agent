package org.ecangi.agent.iaaa.modules
import org.junit.Test
import org.junit.Assert.*
import java.io.File
import java.nio.file.Files
import org.ecangi.agent.iaaa.screen.ScreenModule
import android.content.Context
class RegistryDurabilityTest {
 @Test fun startupCannotCrashWhenModuleStateTemporaryFileCannotBeCreated(){
   val folder=Files.createTempDirectory("module-state-damage").toFile()
   val state=File(folder,"states.json")
   File(folder,"states.json.tmp").mkdirs()
   val r=ModuleRegistry(state,ModuleAuditLog(File(folder,"audit.jsonl")))
   // A real disk-write failure; no mocked persistence. The previous policy must fail closed, not crash initialization.
   val result=runCatching { r.register(ScreenModule(Context())) }
   assertTrue("Registry initialization threw ${result.exceptionOrNull()?.javaClass?.simpleName}", result.isSuccess)
   assertFalse(r.isEnabled(ScreenModule.ID))
 }
}
