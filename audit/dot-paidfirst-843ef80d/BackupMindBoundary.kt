package org.ecangi.agent.iaaa.provider
class BackupMind(val model:BackupModel) {
 fun provider(c:android.content.Context):org.ecangi.agent.iaaa.LLMProvider=error("factory not used")
 companion object{fun online(context:android.content.Context)=true;fun of(c:android.content.Context):BackupMind?=null}
}
internal class FreeProviderPolicy(c:android.content.Context){val mode=ProviderMode.AUTO}
