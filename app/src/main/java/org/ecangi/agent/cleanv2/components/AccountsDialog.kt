package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.offMain
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.ecangi.agent.iaaa.composio.AccountList
import org.ecangi.agent.iaaa.composio.AccountRules
import org.ecangi.agent.iaaa.composio.AccountRulesText
import org.ecangi.agent.iaaa.composio.ComposioAccounts
import org.ecangi.agent.iaaa.composio.ComposioFailure
import org.ecangi.agent.iaaa.composio.ComposioKey
import org.ecangi.agent.iaaa.governance.StrictLocal

/**
 * The owner's say over every linked account: his own name for it, work or personal, and whether Eagle may use it at
 * all. Changes apply to the next use. An account is ended here only by his own press, confirmed once.
 */
@Composable
internal fun accountsDialog(language: String, onClose: () -> Unit) {
    var rules by remember { mutableStateOf(AccountRules.all()) }
    var unsaved by remember { mutableStateOf(false) }
    var live by remember { mutableStateOf<List<ComposioAccounts.Row>?>(null) }
    var notice by remember { mutableStateOf("") }
    var round by remember { mutableIntStateOf(0) }
    val context = LocalContext.current.applicationContext
    LaunchedEffect(round) {
        // In the strict local mode nothing is asked of an outside service just to show a list.
        live = if (StrictLocal.on()) null else offMain {
            try { ComposioKey(context).linked() } catch (_: ComposioFailure) { null }
        }
        rules = AccountRules.all()
    }
    val entries = AccountList.entries(rules, live)
    var directory by remember { mutableStateOf(false) }
    if (directory) appDirectory(live) { directory = false; round++ }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(AccountsText.title(language)) },
        confirmButton = { TextButton(onClick = onClose) { Text(AccountsText.close(language)) } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("accounts-dialog")) {
                if (unsaved) Text(AccountsText.notSaved(language), color = MaterialTheme.colorScheme.error, modifier =
                    Modifier.announced())
                if (notice.isNotEmpty()) Text(notice, Modifier.announced())
                TextButton(onClick = { directory = true }, modifier = Modifier.testTag("accounts-add")) {
                    Text(org.ecangi.agent.cleanv2.tr("أضف تطبيقاً"))
                }
                if (entries.isEmpty()) Text(AccountsText.empty(language))
                if (AccountRulesText.twoRoutes(rules)) Text(AccountsText.twoRoutes(language),
                    style = MaterialTheme.typography.bodySmall)
                entries.forEach { entry ->
                    key(entry.id) {
                        if (entry.id in rules) accountRow(language, entry.id, entry.rule) { change ->
                            unsaved = !AccountRules.update(entry.id, change)
                            rules = AccountRules.all()
                        } else Text(displayAccount(entry.id, entry.rule.label) + "  ·  " + entry.rule.toolkit,
                            style = MaterialTheme.typography.bodySmall)
                        accountLink(entry) { said -> notice = said; rules = AccountRules.all(); round++ }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                }
            }
        }
    )
}

@Composable
private fun accountRow(
    language: String,
    id: String,
    rule: AccountRules.Rule,
    change: ((AccountRules.Rule) -> AccountRules.Rule) -> Unit
) {
    Text(displayAccount(id, rule.label) + "  ·  " + rule.toolkit, style = MaterialTheme.typography.bodySmall)
    OutlinedTextField(
        value = rule.alias, onValueChange = { text -> change { it.copy(alias = text) } },
        label = { Text(AccountsText.nameHint(language)) }, singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("account-name-$id"))
    TextButton(onClick = { change { it.copy(kind = AccountsText.other(it.kind)) } },
        modifier = Modifier.testTag("account-kind-$id")) { Text(AccountsText.kind(language, rule.kind)) }
    androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Switch(checked = !rule.excluded, onCheckedChange = { on -> change { it.copy(excluded = !on) } },
            modifier = Modifier.testTag("account-use-$id").named(
                accountUseLabel(displayAccount(id, rule.label), AccountsText.excluded(language, rule.excluded))))
        Text(AccountsText.excluded(language, rule.excluded), Modifier.padding(start = 8.dp))
    }
}

private fun displayAccount(id: String, label: String): String {
    val safe = org.ecangi.agent.iaaa.composio.ComposioOffers.accountLabel(label, id)
    return if (safe == id) org.ecangi.agent.cleanv2.tr("هوية الحساب غير مثبتة (%s)", id) else safe
}

/** The access switch must identify the account, not only its enabled/disabled wording. */
internal fun accountUseLabel(account: String, state: String) = "$account · $state"
