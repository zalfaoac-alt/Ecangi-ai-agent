package org.ecangi.agent.cleanv2
import org.ecangi.agent.iaaa.*
object ChatTurn{var calls=0;suspend fun run(c:android.content.Context,m:Any,a:ToolAuthorization,p:String,v:List<Any>,t:String):String{calls++;return "synthetic"};data class Message(val content:String);data class Reply(val message:Message);fun reply(r:String,s:AnswerSourceFlow,e:(String)->String,question:String)=Reply(Message(r))}
