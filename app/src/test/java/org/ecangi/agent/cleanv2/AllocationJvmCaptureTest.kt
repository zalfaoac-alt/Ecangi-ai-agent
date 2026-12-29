package org.ecangi.agent.cleanv2

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.io.File

/** Diagnostic-only: record the actual Gradle test worker JVM arguments in runner-local data.
 * Never print argument values (may contain environment-specific settings). No production code. */
class AllocationJvmCaptureTest {
    @Test fun recordActualWorkerArgumentsForPairedDiagnostic() {
        val target = File(requireNotNull(System.getenv("RUNNER_TEMP")), "allocation-worker.json")
        val bean = Class.forName("java.lang.management.ManagementFactory").getMethod("getRuntimeMXBean").invoke(null)
        val args = Class.forName("java.lang.management.RuntimeMXBean").getMethod("getInputArguments").invoke(bean) as List<*>
        target.writeText(JSONObject().put("args", JSONArray(args)).put("java", File(System.getProperty("java.home"), "bin/java").path)
            .put("cwd", System.getProperty("user.dir")).toString())
        check(target.isFile && target.length() > 0)
    }
}
