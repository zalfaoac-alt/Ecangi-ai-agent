package org.ecangi.agent.iaaa.predictive

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** A tapped review notification waits here: the review opens only in the host that the app lock has unlocked. */
internal class PredictiveReviewRequest {
    var requested by mutableStateOf(false)
        private set
    var unlocked by mutableStateOf(false)
        private set
    val open: Boolean get() = requested && unlocked

    /** [saved] is the state kept by a recreated host; without one, only a review notification asks for the review. */
    fun launched(saved: Boolean?, action: String?) { requested = saved ?: asksForReview(action) }
    fun arrived(action: String?) { if (asksForReview(action)) requested = true }
    fun lockChanged(locked: Boolean) { unlocked = !locked }
    fun close() { requested = false }

    private fun asksForReview(action: String?) = action == PredictiveNotification.REVIEW_ACTION

    companion object { const val STATE_KEY = "predictive_review_requested" }
}
