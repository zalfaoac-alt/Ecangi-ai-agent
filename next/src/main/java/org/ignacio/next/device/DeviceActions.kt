package org.ignacio.next.device

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.ignacio.next.core.IntentRouter

sealed interface AppResolution {
    data class Found(val packageName: String, val title: String) : AppResolution
    data class Ambiguous(val labels: List<String>) : AppResolution
    data class Missing(val requested: String) : AppResolution
}

object SensitiveAction {
    private val critical = Regex(
        "(?i)\\b(send|submit|pay|purchase|delete|erase|remove|publish|" +
            "sign|confirm|transfer|checkout|install|uninstall|share)\\b|" +
            "إرسال|ارسل|أرسل|ادفع|شراء|اشتر|احذف|حذف|امسح|وقّع|انشر|حوّل|تأكيد")
    fun needsConfirmation(action: String, target: String, pkg: String): Boolean =
        action == "type" || critical.containsMatchIn(target) ||
        Regex("(?i)(bank|wallet|payment|authenticator|password|settings|installer)")
            .containsMatchIn(pkg)
}

class DeviceActions(private val context: Context) {
    fun resolveApp(name: String): AppResolution {
        val cleaned = name.replace(
            Regex("(?i)\\s+(?:on my phone|على هاتفي|في هاتفي|عندي)$"), "")
        val wanted = IntentRouter.normalizeAppName(cleaned)
        if (wanted.isBlank()) return AppResolution.Missing(name)
        val manager = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = manager.queryIntentActivities(launcher, PackageManager.MATCH_ALL)
            .mapNotNull {
                val pkg = it.activityInfo?.packageName ?: return@mapNotNull null
                val label = it.loadLabel(manager)?.toString().orEmpty()
                Triple(pkg, label, IntentRouter.normalizeAppName(label))
            }.distinctBy { it.first }
        val exact = apps.filter { it.third == wanted ||
            IntentRouter.normalizeAppName(it.first) == wanted }
        val candidates = if (exact.isNotEmpty()) exact else apps.filter {
            it.third.contains(wanted) || (it.third.length >= 4 && wanted.contains(it.third))
        }
        return when (candidates.size) {
            0 -> AppResolution.Missing(name)
            1 -> AppResolution.Found(candidates.first().first, candidates.first().second)
            else -> AppResolution.Ambiguous(candidates.take(8).map {
                "${it.second}: ${it.first}"
            })
        }
    }

    suspend fun launch(name: String): UiReceipt = withContext(Dispatchers.Main) {
        when (val app = resolveApp(name)) {
            is AppResolution.Missing -> UiReceipt("NOT_EXECUTED",
                "No installed launchable application: ${app.requested}")
            is AppResolution.Ambiguous -> UiReceipt("NOT_EXECUTED",
                "More than one app matches; specify which: ${app.labels.joinToString("; ")}")
            is AppResolution.Found -> {
                val intent = context.packageManager.getLaunchIntentForPackage(app.packageName)
                    ?: return@withContext UiReceipt("NOT_EXECUTED",
                        "No launch intent", app.packageName)
                try {
                    context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    delay(600)
                    val observed = DeviceAccessService.foregroundPackage()
                    val verified = observed == app.packageName
                    UiReceipt(if (verified) "VERIFIED" else "EXECUTED_UNVERIFIED",
                        if (verified) "App opened and verified: ${app.title}" else
                            "Launch intent sent, but foreground app could not be verified. " +
                            "Observed: ${observed.ifBlank { "unknown" }}", app.packageName)
                } catch (e: Exception) {
                    UiReceipt("NOT_EXECUTED", "Launch failed: ${e.javaClass.simpleName}",
                        app.packageName)
                }
            }
        }
    }

    fun inspect(): UiReceipt = DeviceAccessService.instance()?.inspect()
        ?: UiReceipt("NOT_EXECUTED",
            "Enable Ignacio Next phone access in Android Accessibility settings.")
    suspend fun tap(label: String, pkg: String): UiReceipt = withContext(Dispatchers.Main) {
        DeviceAccessService.instance()?.tap(label, pkg)
            ?: UiReceipt("NOT_EXECUTED", "Accessibility service is disconnected")
    }
    suspend fun type(value: String, pkg: String): UiReceipt = withContext(Dispatchers.Main) {
        DeviceAccessService.instance()?.type(value, pkg)
            ?: UiReceipt("NOT_EXECUTED", "Accessibility service is disconnected")
    }
    suspend fun scroll(pkg: String): UiReceipt = withContext(Dispatchers.Main) {
        DeviceAccessService.instance()?.scroll(pkg)
            ?: UiReceipt("NOT_EXECUTED", "Accessibility service is disconnected")
    }
}
