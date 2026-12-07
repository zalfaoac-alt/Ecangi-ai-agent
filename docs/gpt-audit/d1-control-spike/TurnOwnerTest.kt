package eagle.d1.spike

private fun expect(value: Boolean, detail: String) { check(value) { detail } }

fun main() {
    val tests = linkedMapOf<String, () -> Unit>(
        "single active turn" to {
            val owner = TurnOwner(); val t = checkNotNull(owner.reserve())
            expect(owner.reserve() == null, "second turn admitted")
            expect(owner.bind(t) {}, "valid bind rejected")
            expect(owner.canPublish(t), "active result rejected")
            expect(owner.finish(t), "finish failed")
            expect(owner.phase == TurnOwner.Phase.IDLE, "not idle")
        },
        "stop before bind" to {
            val owner = TurnOwner(); val t = checkNotNull(owner.reserve())
            owner.stop()
            expect(!owner.bind(t) { error("must not attach") }, "stopped reservation bound")
            expect(!owner.canPublish(t), "cancelled result permitted")
            expect(owner.reserve() == null, "overlap before cancellation acknowledged")
            owner.finish(t)
            expect(owner.reserve() != null, "did not recover")
        },
        "invalidate before cancellation callback" to {
            val owner = TurnOwner(); val t = checkNotNull(owner.reserve()); var count = 0
            owner.bind(t) {
                count++
                expect(!owner.canPublish(t), "late result allowed in callback")
                expect(owner.reserve() == null, "reentrant start allowed")
                owner.stop()
            }
            owner.stop(); owner.stop()
            expect(count == 1, "duplicate cancellation")
            expect(owner.phase == TurnOwner.Phase.STOPPING, "not stopping")
            owner.finish(t)
        },
        "stale completion cannot release new turn" to {
            val owner = TurnOwner(); val old = checkNotNull(owner.reserve()); owner.bind(old) {}; owner.finish(old)
            val next = checkNotNull(owner.reserve()); var cancelled = false; owner.bind(next) { cancelled = true }
            expect(!owner.finish(old), "old cleanup accepted")
            expect(!owner.canPublish(old) && owner.canPublish(next), "wrong identity")
            owner.stop(); expect(cancelled, "new turn lost its cancel callback")
        },
        "close invalidates before callback" to {
            val owner = TurnOwner(); val t = checkNotNull(owner.reserve()); var cancelled = 0
            owner.bind(t) { cancelled++; expect(owner.reserve() == null && !owner.canPublish(t), "closed turn revived") }
            owner.close(); owner.close(); owner.stop()
            expect(cancelled == 1 && owner.phase == TurnOwner.Phase.CLOSED, "close not terminal/idempotent")
            expect(!owner.finish(t), "closed token finished")
        },
        "close before bind" to {
            val owner = TurnOwner(); val t = checkNotNull(owner.reserve()); owner.close()
            expect(!owner.bind(t) {} && owner.reserve() == null, "closed owner accepted work")
        },
        "wrong owner token rejected" to {
            val owner = TurnOwner(); val t = checkNotNull(owner.reserve())
            val other = TurnOwner(); val foreign = checkNotNull(other.reserve())
            expect(!owner.bind(foreign) {} && !owner.finish(foreign), "foreign token accepted")
            expect(owner.bind(t) {}, "correct token rejected")
        },
        "duplicate bind cannot replace cancel handler" to {
            val owner = TurnOwner(); val t = checkNotNull(owner.reserve()); var count = 0
            expect(owner.bind(t) { count++ }, "first bind failed")
            expect(!owner.bind(t) { count += 10 }, "duplicate bind accepted")
            owner.stop(); expect(count == 1, "handler replaced")
        },
        "cancel failure stays invalidated" to {
            val owner = TurnOwner(); val t = checkNotNull(owner.reserve()); owner.bind(t) { error("synthetic cancellation failure") }
            val ex = runCatching { owner.stop() }.exceptionOrNull()
            expect(ex?.message == "synthetic cancellation failure", "failure hidden")
            expect(!owner.canPublish(t) && owner.phase == TurnOwner.Phase.STOPPING, "failure revived turn")
        },
        "failure before job bind can release reservation" to {
            val owner = TurnOwner(); val t = checkNotNull(owner.reserve())
            expect(!owner.canPublish(t), "reserved turn can publish")
            expect(owner.finish(t) && owner.reserve() != null, "reservation leaked")
        },
        "close while stopping cannot cancel twice" to {
            val owner = TurnOwner(); val t = checkNotNull(owner.reserve()); var count = 0
            owner.bind(t) { count++ }; owner.stop(); owner.close()
            expect(count == 1 && owner.phase == TurnOwner.Phase.CLOSED, "duplicate callback or reopen")
        },
        "old screen cannot publish to new owner" to {
            val old = TurnOwner(); val t = checkNotNull(old.reserve()); old.bind(t) {}; old.close()
            val next = TurnOwner(); val n = checkNotNull(next.reserve()); next.bind(n) {}
            expect(!old.canPublish(t) && !next.canPublish(t) && next.canPublish(n), "screen identity crossed")
        }
    )
    var failures = 0
    for ((name, test) in tests) {
        try { test(); println("PASS $name") }
        catch (t: Throwable) { failures++; println("FAIL $name: ${t.message}") }
    }
    println("${tests.size - failures}/${tests.size} passed")
    check(failures == 0)
}
