package org.ecangi.agent.iaaa

/**
 * A tool returning a string is not proof that it is side-effect-free.
 * Unknown tools cannot silently become READ_ONLY when registered in a new build.
 * For approval-required tools, existing authorization paths still control execution.
 */
object ToolPolicy {
    private val readOnly = setOf(
        "arithmetic", "current_datetime", "web_search", "read_web_page",
        "fetch_raw_public_page", "research_public_web", "search_and_index_public_web",
        "index_public_web_url", "read_saved_file", "recall_approved_facts",
        "list_authorized_folder", "plan_authorized_folder_organization",
        "inspect_media_storage", "inspect_authorized_folder_storage",
        "inspect_screen_assistance_readiness", "scan_exact_duplicate_photos",
        "check_local_encryption", "inspect_semantic_memory",
        "gmail_search", "gmail_read_message", "gmail_list_labels",
        "resolve_installed_app"
    )

    fun permissionFor(name: String): ToolPermission =
        if (name in readOnly) ToolPermission.READ_ONLY
        else ToolPermission.APPROVAL_REQUIRED
}
