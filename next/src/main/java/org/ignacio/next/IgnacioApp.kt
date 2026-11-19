package org.ignacio.next

import android.app.Application
import org.ignacio.next.core.AgentEngine
import org.ignacio.next.core.EncryptedRepository
import org.ignacio.next.device.DeviceActions

class IgnacioApp : Application() {
    val repository: EncryptedRepository by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        EncryptedRepository(applicationContext)
    }
    val engine: AgentEngine by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        AgentEngine(applicationContext, repository,
            device = DeviceActions(applicationContext))
    }
}
