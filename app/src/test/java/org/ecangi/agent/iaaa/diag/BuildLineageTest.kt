package org.ecangi.agent.iaaa.diag

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ChatGPT R7.3: a fix is verified only on a build of the approved line whose history contains where it was seen. */
class BuildLineageTest {
    private val line = BuildLineage.parse(
        "ref=refs/heads/phase8/work\nccccccccccccdddd\nbbbbbbbbbbbb\naaaaaaaaaaaa\n")!!

    @Test fun descendantOfTheApprovedLineVerifies() =
        assertTrue(line.descendsFrom("v@cccccccccccc#9", listOf("v@aaaaaaaaaaaa#3", "v@bbbbbbbbbbbb#5")))

    @Test fun aHigherRunNumberAloneProvesNothing() {
        assertFalse(line.descendsFrom("v@eeeeeeeeeeee#99", listOf("v@aaaaaaaaaaaa#3")))   // not in this APK's history
        // seen on a build outside the line
        assertFalse(line.descendsFrom("v@cccccccccccc#99", listOf("v@ffffffffffff#3")))
    }

    @Test fun downgradeSameBuildSideBranchAndUnknownNeverVerify() {
        val older = BuildLineage.parse("ref=refs/heads/phase8/work\naaaaaaaaaaaa\n")!!
        assertFalse(older.descendsFrom("v@aaaaaaaaaaaa#3", listOf("v@bbbbbbbbbbbb#5")))  // downgrade
        assertFalse(line.descendsFrom("v@bbbbbbbbbbbb#5", listOf("v@bbbbbbbbbbbb#5")))   // same build
        val side = BuildLineage.parse("ref=refs/heads/phase8-claude/x\ncccccccccccc\naaaaaaaaaaaa\n")!!
        assertFalse(side.descendsFrom("v@cccccccccccc#9", listOf("v@aaaaaaaaaaaa#3")))    // not the approved line
        assertFalse(line.descendsFrom("minimal@local#0", listOf("v@aaaaaaaaaaaa#3")))     // local build
        assertFalse(line.descendsFrom("v@cccccccccccc#9", listOf("old-build-without-sha"))) // origin unknown
        assertNull(BuildLineage.parse("no lineage here"))
    }

    @Test fun aBuildOfTheLinesUsedTodayIsTrusted() {
        assertTrue(BuildLineage.parse("ref=refs/heads/main\naaaaaaaaaaaa\n")!!.trusted)
        assertTrue(BuildLineage.parse("ref=refs/heads/eagle-final-premerge\naaaaaaaaaaaa\n")!!.trusted)
        assertFalse(BuildLineage.parse("ref=refs/heads/eagle-one-candidate\naaaaaaaaaaaa\n")!!.trusted)
    }
}
