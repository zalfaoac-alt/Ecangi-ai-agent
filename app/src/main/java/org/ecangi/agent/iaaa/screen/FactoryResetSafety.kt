package org.ecangi.agent.iaaa.screen

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import org.ecangi.agent.iaaa.screen.FactoryResetSafety.Inspection

/** Android identifiers only: never classify a page from its prose, localized labels, or model arguments. */
internal object FactoryResetSafety {
    // AOSP Settings manifest and its MainClear / MainClearConfirm implementations.
    private val settingsComponents = setOf(
        "Settings\$FactoryResetActivity", "Settings\$FactoryResetConfirmActivity",
        "MainClear", "MainClearConfirm", "MasterClear", "MasterClearConfirm"
    )
    private val settingsResourceIds = setOf(
        "main_clear_scrollview", "main_clear_container", "main_clear_confirm",
        "initiate_master_clear", "execute_master_clear", "master_clear_confirm"
    )
    private val destructiveActions = setOf(
        "android.intent.action.FACTORY_RESET", "android.intent.action.MASTER_CLEAR",
        "com.android.settings.action.FACTORY_RESET"
    )

    fun resetComponent(settingsPackage: String, component: String?): Boolean =
        component?.substringAfterLast('.') in settingsComponents &&
            (component?.startsWith("$settingsPackage.") == true || component?.startsWith('.') == true)

    fun resetMarker(settingsPackage: String, resourceId: String?): Boolean =
        resourceId?.startsWith("$settingsPackage:id/") == true && resourceId.substringAfter('/') in settingsResourceIds

    // Modern Settings uses a generic setup design layout for final erasure. Its identity cannot be inferred
    // from the localized subtitle, so an unclassified Settings wizard is left to the owner.
    fun unclassifiedWizard(settingsPackage: String, resourceId: String?): Boolean =
        resourceId == "$settingsPackage:id/setup_wizard_layout"

    fun directLaunch(
        action: String?, targetPackage: String?, component: String?, fragment: String?, trustedSettingsPackage: String?
    ): Boolean = action in destructiveActions || (targetPackage != null && targetPackage == trustedSettingsPackage &&
        (resetComponent(targetPackage, component) || resetComponent(targetPackage, fragment)))

    /** False if the guarded action has no coherent active window or a Settings tree cannot be checked. */
    fun screenAllowed(activePackage: String?, trustedSettingsPackage: String?, inspection: Inspection): Boolean =
        !activePackage.isNullOrBlank() && inspection != Inspection.PROTECTED &&
            (activePackage != trustedSettingsPackage || inspection == Inspection.ORDINARY)

    enum class Inspection { ORDINARY, PROTECTED, UNCERTAIN }
}

/** Observe OS-supplied Settings metadata locally; never expose a protected tree to the planner. */
internal object AndroidResetSurface {
    @Suppress("DEPRECATION")
    fun settingsPackage(context: Context): String = runCatching {
        context.packageManager.resolveActivity(Intent(Settings.ACTION_SETTINGS), PackageManager.MATCH_SYSTEM_ONLY)
            ?.activityInfo?.packageName?.takeUnless { it == "android" }
    }.getOrNull() ?: "com.android.settings"

    fun isDestructiveLaunch(context: Context, intent: Intent): Boolean {
        val resolved = runCatching { intent.resolveActivity(context.packageManager) }.getOrNull()
        val target = intent.component ?: resolved
        return FactoryResetSafety.directLaunch(intent.action, target?.packageName, target?.className,
            intent.getStringExtra(":settings:show_fragment"), settingsPackage(context))
    }

    @Suppress("DEPRECATION")
    fun inspect(root: AccessibilityNodeInfo, settings: String, activity: String?): Inspection {
        if (FactoryResetSafety.resetComponent(settings, activity)) return Inspection.PROTECTED
        val nodes = ArrayDeque<AccessibilityNodeInfo>()
        var visited = 0
        var uncertain = false
        nodes.add(AccessibilityNodeInfo.obtain(root))
        try {
            while (nodes.isNotEmpty()) {
                val node = nodes.removeLast()
                try {
                    if (node.windowId != root.windowId || node.packageName?.toString() != settings) continue
                    if (FactoryResetSafety.resetComponent(settings, node.className?.toString()) ||
                        FactoryResetSafety.resetMarker(settings, node.viewIdResourceName)) return Inspection.PROTECTED
                    uncertain = uncertain || FactoryResetSafety.unclassifiedWizard(settings, node.viewIdResourceName)
                    if (++visited + nodes.size + node.childCount > 2_000) return Inspection.UNCERTAIN
                    for (i in 0 until node.childCount) node.getChild(i)?.let(nodes::add) ?: run { uncertain = true }
                } finally { node.recycle() }
            }
            return if (uncertain) Inspection.UNCERTAIN else Inspection.ORDINARY
        } catch (_: RuntimeException) {
            return Inspection.UNCERTAIN
        } finally { nodes.forEach(AccessibilityNodeInfo::recycle) }
    }
}
