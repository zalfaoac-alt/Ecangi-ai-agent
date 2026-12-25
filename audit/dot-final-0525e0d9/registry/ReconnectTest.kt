package org.ecangi.agent.iaaa.screen
import android.content.Context
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.personal.*
import org.junit.Test
import org.junit.Assert.*
import android.app.Notification
import android.app.Extras
import android.service.notification.StatusBarNotification
class ReconnectTest {
 @Test fun screenOffChoiceMustSurviveAnAccessibilityServiceReconnect(){
  val applicationContext=Context();val r=ModuleRegistry.forApp(applicationContext)
  assertTrue(r.setEnabled(ScreenModule.ID,false));assertFalse(r.isEnabled(ScreenModule.ID));assertTrue(ScreenPolicy.moduleOff.get())
  // Exact production line from onServiceConnected, called without a new owner action.
  runCatching { ModuleRegistry.forApp(applicationContext).setEnabled(ScreenModule.ID, true, confirmed = true) }
  assertFalse("Service lifecycle cannot reverse the owner's explicit module-off choice",r.isEnabled(ScreenModule.ID))
 }
 @Test fun disablingPersonalModuleMustPreventCapturingNotificationsUntilReenabled(){
  val r=ModuleRegistry.forApp(Context());val listener=EagleNotificationListener();listener.onListenerConnected();EagleNotificationListener.clear()
  assertTrue(r.setEnabled(PersonalModule.ID,false));assertFalse(r.isEnabled(PersonalModule.ID))
  listener.onNotificationPosted(StatusBarNotification("com.example.notes",Notification(extras=Extras(mapOf("title" to "Private note", "text" to "Synthetic confidential notification"))),1L,"synthetic"))
  assertEquals("A notification that arrives while the module is disabled must not be retained",0,EagleNotificationListener.recent(10).length())
 }
}
