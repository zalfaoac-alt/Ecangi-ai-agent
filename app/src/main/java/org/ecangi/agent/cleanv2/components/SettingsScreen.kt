package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.ManageAccounts
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.PhonelinkLock
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.AppLanguage
import org.ecangi.agent.cleanv2.AppLock
import org.ecangi.agent.cleanv2.TextSize
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.QuietHours
import org.ecangi.agent.iaaa.governance.StrictLocal
import org.ecangi.agent.iaaa.screen.FloatingButtons

/** On a wide screen the lines stay as short as on a phone (UI-08). */
internal const val READABLE_WIDTH = 640

/** UI-11, UI-13: every choice about how Eagle looks and works, in one screen with six headings. */
@Composable
internal fun settingsScreen(onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("eagle-settings"), color = MaterialTheme.colorScheme.background) {
            Column {
                Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose, modifier = Modifier.testTag("eagle-settings-close")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("رجوع"))
                    }
                    Text(stringResource(R.string.drawer_settings), Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleLarge)
                }
                Box(Modifier.weight(1f).fillMaxWidth(), Alignment.TopCenter) {
                    Column(Modifier.widthIn(max = READABLE_WIDTH.dp).verticalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp).padding(bottom = 24.dp).testTag("eagle-settings-list")) {
                        SettingsPart.entries.forEach { part ->
                            Text(part.title, Modifier.padding(start = 16.dp, top = 20.dp, bottom = 4.dp).testTag(
                                part.tag)
                                .semantics { heading() }, color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.titleSmall)
                            entries(part)
                            if (part != SettingsPart.entries.last()) HorizontalDivider(Modifier.padding(top = 12.dp))
                        }
                    }
                }
            }
        }
    }
}

/** The parts of the settings, in the order he reads them; every setting of Eagle is in exactly one of them (UI-13). */
internal enum class SettingsPart(val tag: String) {
    LOOK("settings-look"), VOICE("settings-voice"), PRIVACY("settings-privacy"),
    SERVICES("settings-services"), TOOLS("settings-tools"), USE("settings-use");

    val title: String get() = when (this) {
        LOOK -> tr("المظهر واللغة")
        VOICE -> tr("الصوت والإشعارات")
        PRIVACY -> tr("الخصوصية والأمان")
        SERVICES -> tr("الخدمات والحسابات")
        TOOLS -> tr("الأدوات والوحدات")
        USE -> tr("الاستخدام والصحة")
    }
}

@Composable
private fun entries(part: SettingsPart) = when (part) {
    SettingsPart.LOOK -> look()
    SettingsPart.VOICE -> voiceAndNotices()
    SettingsPart.PRIVACY -> privacy()
    SettingsPart.SERVICES -> services()
    SettingsPart.TOOLS -> tools()
    SettingsPart.USE -> use()
}

@Composable
private fun look() {
    val context = LocalContext.current
    var language by remember { mutableStateOf(AppLanguage.current(context)) }
    settingRow(stringResource(R.string.drawer_language) + ": " + AppLanguage.label(language), Icons.Default.Language,
        "drawer-language") { AppLanguage.next(language).let { if (AppLanguage.set(context, it)) language = it } }
    themeEntry()
    settingRow(TextSize.title(language, TextSize.scale), Icons.Default.TextFields, "drawer-text-size") {
        TextSize.set(context, TextSize.next(TextSize.scale))
    }
    formatEntries()
}

@Composable
private fun voiceAndNotices() {
    val context = LocalContext.current
    voiceEntry()
    noticeEntry()
    var quiet by remember { mutableStateOf(QuietHours.preset(context)) }
    settingRow(QuietHours.title(AppLanguage.current(context), quiet), Icons.Default.NotificationsOff,
        "drawer-quiet-hours") {
        quiet = QuietHours.next(quiet); QuietHours.set(context, quiet)
    }
    var floating by remember { mutableStateOf(FloatingButtons.shown(context)) }
    settingSwitch(stringResource(R.string.drawer_floating_buttons), Icons.Default.TouchApp, "drawer-floating",
        floating) {
        floating = it; FloatingButtons.set(context, it)
    }
}

@Composable
private fun privacy() {
    val context = LocalContext.current
    dataPlacesEntry()
    var local by remember { mutableStateOf(StrictLocal.on()) }
    settingSwitch(StrictLocal.title(AppLanguage.current(context), local), Icons.Default.PhonelinkLock,
        "drawer-strict-local", local) {
        local = it; StrictLocal.set(context, it)
    }
    var locked by remember { mutableStateOf(AppLock.enabled(context)) }
    settingSwitch(tr("قفل إيجل ببصمة الهاتف"), Icons.Default.Fingerprint, "settings-lock", locked) {
        AppLock.setEnabled(context, it); locked = it
    }
    opens(tr("الذاكرة والنسخ الاحتياطي"), Icons.Default.Memory, "settings-memory") { DeepMemoryScreen(it) }
    opens(tr("مكتبة البحوث"), Icons.AutoMirrored.Filled.LibraryBooks, "settings-library") { libraryScreen(it) }
    dataControls()
    PhoneTransferControls()
}

@Composable
private fun services() {
    val language = AppLanguage.current(LocalContext.current)
    opens(tr("مفاتيح الخدمات"), Icons.Default.Key, "settings-keys") { serviceKeysDialog(it) }
    independenceEntry()
    opens(AccountsText.title(language), Icons.Default.ManageAccounts, "drawer-accounts") {
        accountsDialog(language, it) }
}

@Composable
private fun tools() {
    opens(tr("الوحدات"), Icons.Default.Widgets, "settings-modules") { ModulesScreen(it) }
    opens(tr("ما يراقبه Eagle لك"), Icons.Default.Visibility, "settings-watches") { watchScreen(onClose = it) }
    opens(tr("توقعات Eagle"), Icons.Default.Insights, "settings-forecasts") { forecastScreen(onClose = it) }
    opens(tr("الأدوات الخارجية"), Icons.Default.Build, "settings-external-tools") { McpToolsScreen(it) }
    opens(tr("اقتراحات التحسين"), Icons.Default.Lightbulb, "settings-proposals") { ProposalsScreen(it) }
}

@Composable
private fun use() {
    opens(tr("الاستخدام والمصروف"), Icons.Default.Payments, "settings-spending") { spendingDialog(it) }
    opens(tr("صحة إيجل"), Icons.Default.MonitorHeart, "settings-health") { HealthDialog(onClose = it) }
}

@Composable
private fun spendingDialog(onClose: () -> Unit) = AlertDialog(onDismissRequest = onClose,
    title = { Text(tr("الاستخدام والمصروف")) },
    text = { Column(Modifier.verticalScroll(rememberScrollState())) { UsageCard(); SpendCard() } },
    confirmButton = { TextButton(onClick = onClose) { Text(tr("إغلاق")) } })
