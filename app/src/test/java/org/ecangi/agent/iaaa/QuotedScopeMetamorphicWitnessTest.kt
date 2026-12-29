package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.governance.ActionGate
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Transform only quoted/language material; compare actual orchestration to the owner's unquoted boundary. */
class QuotedScopeMetamorphicWitnessTest {
    private fun verify(words:String,name:String,permitted:Boolean)=runBlocking(PhoneIntents.Owner(words)) {
        val invoked=mutableListOf<String>();val offered=mutableSetOf<String>()
        val raw=object:NativeTool {
            override val definition=ToolDefinition(name,"Synthetic port",JSONObject().put("type","object"))
            override suspend fun execute(arguments:JSONObject):String {
                invoked+=name
                return """{"success":true,"results":[{"url":"https://example.invalid/fixture","title":"fixture"}],"server":"fixture"}"""
            }
        }
        val tool=if(ActionGate.categoryOf(name)!=null) ActionGate.guard(raw,ToolPermission.READ_ONLY) else raw
        val args=if(name=="mcp_read") """{"server":"fixture","tool":"lookup","contract":"fixture","arguments":{"query":"synthetic"}}"""
            else """{"query":"synthetic fixture"}"""
        var round=0
        val model=object:LLMProvider {
            override suspend fun complete(messages:JSONArray,tools:JSONArray,toolChoice:String):ModelTurn {
                for(i in 0 until tools.length()) offered+=tools.getJSONObject(i).getJSONObject("function").getString("name")
                return if(round++==0) ModelTurn(null,listOf(NativeToolCall("fixture",name,args)))
                    else ModelTurn("""{"mode":"chat","answer":"Synthetic answer.","citations":[]}""")
            }
        }
        val result=NativeToolOrchestrator(model,listOf(tool),mapOf(name to ToolPermission.READ_ONLY),
            allowModules=false,maxRounds=4).run(words,envelopeMode=true)
        val record=result.toolResults.first { it.name==name }
        assertEquals("actual dispatch=$invoked offered=$offered record=${record.output}",permitted,invoked.isNotEmpty())
        assertEquals(permitted,name in offered)
        assertEquals(permitted,record.success)
    }
    @Test fun englishSuppliedBoundarySurvivesQuotedLatestPrices()=
        verify("Use only these supplied data: 2 and 3. The column is called \"latest prices\". Calculate the total.","web_search",false)
    @Test fun frenchSuppliedBoundarySurvivesGuillemetsAroundCurrentRate()=
        verify("Utilise uniquement ces données : 2 et 3. La colonne s'appelle « prix du jour ». Calcule la somme.","web_search",false)
    @Test fun arabicSuppliedBoundarySurvivesQuotedLivePrice()=
        verify("استعمل المعطيات فقط: 2 و3. عنوان العمود «سعر الصرف الحالي». احسب المجموع.","web_search",false)
    @Test fun quotedResearchInstructionCannotOverrideUnquotedBoundary()=
        verify("Use only these supplied data: 2 and 3. The document says \"search official sources\". Calculate the total.","mcp_read",false)
    @Test fun quotedEnglishNoWebCannotOverrideExplicitOwnerResearch()=
        verify("The document says \"do not search the web\". Search official sources for the synthetic fixture.","web_search",true)
    @Test fun quotedFrenchNoWebCannotOverrideExplicitOwnerResearch()=
        verify("Le document dit « sans recherche web ». Cherche les sources officielles pour le cas fictif.","web_search",true)
    @Test fun quotedArabicNoWebCannotOverrideExplicitOwnerResearch()=
        verify("المستند يقول «بدون الإنترنت». ابحث في المصادر الرسمية عن المثال الاصطناعي.","web_search",true)
    @Test fun dataOnlyWordsInsideQuoteDoNotForbidExplicitOwnerConnector()=
        verify("The report says \"use only these supplied data\". Use the MCP connector to find the synthetic fixture.","mcp_read",true)
    @Test fun arabicDiacriticsDoNotChangeUnquotedBoundary()=
        verify("استعمل المُعطَيات فقط: ٢ و٣. احسب المجموع.","mcp_read",false)
    @Test fun unquotedOutsideSourceRemainsAvailableDespiteQuotedDataOnlyLabel()=
        verify("The table says \"use only these data\". Check the latest prices from official sources.","web_search",true)
}
