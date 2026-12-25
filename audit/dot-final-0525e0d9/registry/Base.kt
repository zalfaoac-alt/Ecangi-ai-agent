package synthetic
import org.ecangi.agent.iaaa.*
import org.ecangi.agent.iaaa.modules.*
import org.json.JSONObject
open class StubModule(override val id:String):AgentModule {override val name=id;override val description=id;override val risk=ModuleRisk.LOW;override val androidPermissions=emptyList<String>();override val tools=emptyList<NativeTool>();override val toolPermissions=emptyMap<String,ToolPermission>();override fun start(){};override fun stop(){} }
fun fakeTool(n:String)=object:NativeTool{override val definition=ToolDefinition(n,n,JSONObject());override suspend fun execute(arguments:JSONObject)="ok" }
