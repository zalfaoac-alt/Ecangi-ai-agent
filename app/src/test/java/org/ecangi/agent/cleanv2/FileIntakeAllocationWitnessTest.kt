package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream

/** Thread allocation, not live heap: locate the eight-megabyte regression without raising the original bound. */
class FileIntakeAllocationWitnessTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun endless(size: Long) = object : InputStream() {
        private var left = size
        override fun read(): Int = if (left-- > 0) 97 else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val n = minOf(len.toLong(), left).toInt()
            b.fill(97, off, off + n)
            left -= n
            return n
        }
    }
    @Test fun allocationByPhaseDistinguishesFirstUseFromPerChunkGrowth() {
        val bean = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null)
        val allocated = Class.forName("com.sun.management.ThreadMXBean")
            .getMethod("getThreadAllocatedBytes", Long::class.java)
        val id = Thread.currentThread().id
        fun soFar() = allocated.invoke(bean, id) as Long
        val mb = 1024L * 1024
        // Fixed numeric samples only: the observer never allocates a list for each chunk.
        val sizes = longArrayOf(FileIntake.MAX_BYTES, 1024, mb, FileIntake.MAX_BYTES)
        val totals = LongArray(sizes.size)
        for (i in sizes.indices) {
            val from = endless(sizes[i])
            val target = File(tmp.root, "synthetic-$i.txt")
            var first = -1L
            var last = -1L
            var count = 0
            val before = soFar()
            val bytes = FileIntake.receive(from, target, onBytes = {
                val now = soFar()
                if (first < 0) first = now
                last = now
                count++
            })
            val after = soFar()
            totals[i] = after - before
            println("ALLOC_PHASE size=${sizes[i]} total=${totals[i]} first=${first-before} stream=${last-first} tail=${after-last} chunks=$count")
            assertEquals(sizes[i], bytes)
            assertEquals(bytes, target.length())
            assertTrue(first >= before && last >= first && after >= last)
        }
        assertTrue("Warmed 20 MB still must meet the original <4 MB allocation bound: ${totals[3]}", totals[3] < 4 * mb)
        assertTrue("Per-stream allocation must remain bounded when size grows", totals[3] - totals[1] < 4 * mb)
        assertTrue("First 20 MB must meet the same original bound: ${totals[0]}", totals[0] < 4 * mb)
    }
}
