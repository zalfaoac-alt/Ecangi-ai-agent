import org.ecangi.agent.cleanv2.StopController
fun main() {
    val controller = StopController()
    var newJobCancelled = false
    controller.register("tts") { controller.register("listen") { newJobCancelled = true } }
    controller.stopAll()
    println("Reentrant registration cancelled on first Stop: $newJobCancelled")
    check(!newJobCancelled)
    controller.stopAll()
    check(newJobCancelled)
    println("Reentrant registration survives first Stop and is cancelled on second Stop")
    val other = StopController()
    var latestCancelled = false
    other.register("chat") { }
    other.register("chat") { latestCancelled = true }
    other.remove("chat") // models cleanup from the earlier registration
    other.stopAll()
    println("Name-only stale cleanup leaves latest registration cancelled: $latestCancelled")
    check(!latestCancelled)
}
