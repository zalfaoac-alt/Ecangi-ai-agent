package org.ecangi.agent.free

import android.content.Context

/** Owner-selected processing style. Does not alter Android permissions or approval gates. */
enum class WorkflowProfile(val label: String, val instruction: String) {
    ADMIN("Admin", "Administrative/operations: concise decisions, auditable steps, clear owners, due dates and risks."),
    TECHNICAL("Technical", "Technical/programming: precise APIs, reproducible steps, tests, error evidence and rollback."),
    RESEARCH("Research", "Deep research: compare primary sources, dates, citations, uncertainty and free alternatives.");

    companion object {
        private const val PREFS = "ignacio_workflow_profile"
        fun load(context: Context): WorkflowProfile {
            val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString("selected", ADMIN.name)
            return entries.firstOrNull { it.name == stored } ?: ADMIN
        }
        fun save(context: Context, profile: WorkflowProfile) {
            check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString("selected", profile.name).commit()) {
                "Profile was not saved"
            }
        }
    }
}
