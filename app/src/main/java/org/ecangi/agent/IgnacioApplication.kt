package org.ecangi.agent

import android.app.Application
import org.ecangi.agent.iaaa.deepmemory.VaultInstaller

/** Process start: the unified memory vault is ready before any screen, worker or receiver touches memory. */
class IgnacioApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        org.ecangi.agent.iaaa.screen.ScreenPolicy.attach(this)
        org.ecangi.agent.cleanv2.components.FormatChoice.load(this)
        VaultInstaller.install(this)
        org.ecangi.agent.cleanv2.ChatLeftovers.resume(this)
        org.ecangi.agent.cleanv2.Retention.resume(this)
        org.ecangi.agent.iaaa.governance.StrictLocal.install(this)
        org.ecangi.agent.iaaa.governance.Reidentification.install(this)
        org.ecangi.agent.iaaa.spend.GeminiMeter.install(this)
        org.ecangi.agent.iaaa.deepmemory.BackupWorker.schedule(this)
        org.ecangi.agent.iaaa.diag.Diagnostics.attachRecorder(this)
        org.ecangi.agent.iaaa.provider.DynamicProviderQuotaWorker.schedule(this)
        org.ecangi.agent.iaaa.notice.NoticeCare.install(this)
    }
}
