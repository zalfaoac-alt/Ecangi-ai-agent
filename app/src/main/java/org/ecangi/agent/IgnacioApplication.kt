package org.ecangi.agent

import android.app.Application
import androidx.work.Configuration
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import org.ecangi.agent.iaaa.deepmemory.VaultInstaller
import org.ecangi.agent.iaaa.diag.WorkFailures
import org.ecangi.agent.iaaa.perf.PaceWatch

/** Process start: the unified memory vault is ready before any screen, worker or receiver touches memory. */
class IgnacioApplication : Application(), Configuration.Provider {
    override val workManagerConfiguration: Configuration get() = WorkFailures.configuration(this)

    override fun onCreate() {
        super.onCreate()
        org.ecangi.agent.iaaa.ScratchCopies.clear(cacheDir)   // before anything can make a new copy
        PaceWatch.install(this)
        PDFBoxResourceLoader.init(this)
        org.ecangi.agent.iaaa.screen.ScreenPolicy.attach(this)
        org.ecangi.agent.cleanv2.components.FormatChoice.load(this)
        org.ecangi.agent.iaaa.BackgroundTaskStop.follow(this)
        VaultInstaller.install(this)
        org.ecangi.agent.cleanv2.ChatLeftovers.resume(this)
        org.ecangi.agent.cleanv2.Retention.resume(this)
        org.ecangi.agent.iaaa.governance.StrictLocal.install(this)
        org.ecangi.agent.iaaa.governance.Reidentification.install(this)
        org.ecangi.agent.iaaa.spend.GeminiMeter.install(this)
        org.ecangi.agent.iaaa.diag.Diagnostics.attachRecorder(this)
        org.ecangi.agent.iaaa.diag.ServiceWatch.install(this)
        org.ecangi.agent.iaaa.actions.ActionLog.install(this)
        org.ecangi.agent.iaaa.notice.NoticeCare.install(this)
        AfterStart.run(this)
    }
}
