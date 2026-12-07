package org.ecangi.agent.cleanv2

import android.os.Looper
import android.util.Log

/** D1 diagnostics branch only: experiment arm and causal log. Never merged. */
object D1Arm {
    @Volatile var mainCollector: Boolean = false
    fun log(event: String) = Log.i("EagleExp", "$event thread=${Thread.currentThread().name} main=${Looper.myLooper() == Looper.getMainLooper()} arm=${if (mainCollector) "main" else "control"}")
}
