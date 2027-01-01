package org.ecangi.agent.iaaa.research

import androidx.work.ListenableWorker.Result
import org.junit.Assert.assertEquals
import org.junit.Test

/** What Android's scheduler is told after each run. */
class BackgroundResearchAndroidWorkTest {
    @Test fun onlyAnInterruptedResearchIsRunAgainByAndroid() {
        assertEquals(Result.retry(), BackgroundResearchAndroidWork.resultOf(BackgroundResearchWork.Outcome.INTERRUPTED))
        assertEquals(Result.failure(), BackgroundResearchAndroidWork.resultOf(BackgroundResearchWork.Outcome.PAUSED))
        listOf(BackgroundResearchWork.Outcome.FINISHED, BackgroundResearchWork.Outcome.SKIPPED).forEach {
            assertEquals(Result.success(), BackgroundResearchAndroidWork.resultOf(it))
        }
    }
}
