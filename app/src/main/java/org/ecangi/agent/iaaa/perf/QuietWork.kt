package org.ecangi.agent.iaaa.perf

import androidx.work.Constraints
import androidx.work.NetworkType

/**
 * Work he did not ask for at a certain hour waits while the battery is low; what needs the network also waits for one
 * (with Data Saver on, Android itself holds it until Wi-Fi). Reminders, his own tasks and the memory copy do not wait.
 */
internal object QuietWork {
    fun local(): Constraints = Constraints.Builder().setRequiresBatteryNotLow(true).build()

    fun online(): Constraints = Constraints.Builder().setRequiresBatteryNotLow(true)
        .setRequiredNetworkType(NetworkType.CONNECTED).build()
}
