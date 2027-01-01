package org.ecangi.agent.iaaa.progress

/** His changes to a task of several steps, for the step that starts next. */
internal object StepOrders {
    fun changed(prompt: String, orders: List<WorkLog.Order>): String {
        val words = orders.filter { it.wish == WorkLog.Wish.CHANGE && it.words.isNotBlank() }.map { it.words }
        return if (words.isEmpty()) prompt else prompt +
            "\n(While the task ran, the owner added or changed this; it comes first: " + words.joinToString("; ") + ")"
    }
}
