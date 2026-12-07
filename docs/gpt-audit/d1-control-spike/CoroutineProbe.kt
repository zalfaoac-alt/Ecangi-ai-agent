package eagle.d1.spike

import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicBoolean

fun main() = runBlocking {
    // A cancelled lazy coroutine can complete without running its body/finally.
    val owner = TurnOwner()
    val token = checkNotNull(owner.reserve())
    var body = false
    var finallyRan = false
    val completion = AtomicBoolean(false)
    val job = launch(start = CoroutineStart.LAZY) {
        try { body = true } finally { finallyRan = true }
    }
    job.invokeOnCompletion { completion.set(true) }
    check(owner.bind(token) { job.cancel() })
    owner.stop()
    check(!job.start())
    job.join()
    check(!body && !finallyRan && completion.get())
    check(owner.phase == TurnOwner.Phase.STOPPING)
    check(owner.finish(token)) // completion acknowledgement on the owner thread
    check(owner.phase == TurnOwner.Phase.IDLE)
    println("PASS cancelled-before-start: body and finally did not run; completion acknowledgement released owner")

    // A provider that returns after cancellation cannot publish a result.
    val next = checkNotNull(owner.reserve())
    val entered = CompletableDeferred<Unit>()
    var returnedLate = false
    var published = false
    val work = launch(start = CoroutineStart.LAZY) {
        try {
            entered.complete(Unit)
            try { awaitCancellation() } catch (_: CancellationException) { returnedLate = true }
            if (owner.canPublish(next)) { coroutineContext.ensureActive(); published = true }
        } finally { owner.finish(next) }
    }
    check(owner.bind(next) { work.cancel() })
    check(work.start())
    entered.await()
    owner.stop()
    work.join()
    check(returnedLate && !published && owner.phase == TurnOwner.Phase.IDLE)
    println("PASS provider returning after cancellation: no publication; owner released")
    println("2/2 passed (local coroutine runtime, not Android)")
}
