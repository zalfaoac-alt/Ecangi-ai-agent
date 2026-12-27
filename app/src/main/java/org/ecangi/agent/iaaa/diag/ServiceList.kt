package org.ecangi.agent.iaaa.diag

import android.content.Context
import java.io.File
import java.net.URI
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.composio.DirectGmailAccount
import org.ecangi.agent.iaaa.mcp.McpStore
import org.ecangi.agent.iaaa.provider.BackupModel

/** The services he set up, each with what is known of it. A service never used yet is listed as exactly that. */
internal object ServiceList {
    fun read(context: Context): List<ServiceState> = join(chosen(context), ServiceWatch.log(context).all())

    /** What he set up first; then what was used before and is no longer set up is left out. */
    fun join(chosen: List<Service>, known: List<ServiceState>): List<ServiceState> =
        chosen.distinct().map { service -> known.firstOrNull { it.service == service } ?: ServiceState(service) }

    private fun chosen(context: Context): List<Service> = buildList {
        if (hasKey(context, "deepseek")) add(Service(Service.Kind.DEEPSEEK))
        if (hasKey(context, "gemini")) add(Service(Service.Kind.GEMINI))
        if (hasKey(context, "exa")) add(Service(Service.Kind.EXA))
        if (hasKey(context, "tavily")) add(Service(Service.Kind.TAVILY))
        BackupModel.Store(context).read()?.let { add(Service(Service.Kind.MODEL, it.name)) }
        if (hasKey(context, "composio")) add(Service(Service.Kind.COMPOSIO))
        if (DirectGmailAccount.Store(context).read() != null) add(ServiceWatch.MAILBOX)
        McpStore.at(File(context.noBackupFilesDir, "mcp_servers.json")).all()
            .mapNotNull { runCatching { URI(it.url).host }.getOrNull() }.forEach { add(Service(Service.Kind.MCP, it)) }
    }

    private fun hasKey(context: Context, name: String) =
        runCatching { GroqKeyStore(context, name).read().isNotBlank() }.getOrDefault(false)

    fun line(s: ServiceState): String = "${s.service.label}: " + when {
        ServiceRules.failing(s) -> "NOT WORKING, ${s.failures} failures in a row, ${s.fault?.reason}"
        s.failures > 0 -> "last request failed, ${s.fault?.reason}"
        s.worked > 0 -> "WORKING when last used"
        else -> "set up, not used since this record began"
    } + if (s.worked > 0) " (last worked ${Stamp.full(s.worked)})" else ""
}
