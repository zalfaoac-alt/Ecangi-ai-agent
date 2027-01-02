package org.ecangi.agent.iaaa
import org.junit.Test
import org.junit.Assert.assertTrue
class IndependentModelMatrix10 {
 @Test fun approvalInvariantAcrossPermissionOutsideContentAndUnattendedCrossProduct(){
  val actions=listOf("remember","save_to_file","screen_tap","send_email","payment","open_app","create_document")
  val prior=listOf("web_search","read_document","get_time",null)
  val errors=mutableListOf<String>();var checked=0
  val flags = listOf(false, true)
  val contexts = prior.flatMap { p -> flags.flatMap { transport -> flags.map { unattended -> Triple(p, transport,
      unattended) } } }
  for(a in actions) for((p, transport, unattended) in contexts) {
   val policy=RunPolicy("synthetic request")
   if(p!=null)policy.observe(p,ToolExecutionRecord("fixture",p,false,"{}",transportSuccess=transport))
   val oracle=expected(a, transport && p in listOf("web_search","read_document"), unattended)
   val result=policy.gate(a,declaredApproval=false,unattended=unattended);checked++
   if(result!=oracle)errors+="$a prior=$p transport=$transport unattended=$unattended actual=$result expected=$oracle"
  }
  assertTrue(checked == actions.size * prior.size * 4)
  println("approval matrix=$checked violations=$errors")
  assertTrue(errors.toString(),errors.isEmpty())
 }
 private fun expected(action: String, outside: Boolean, unattended: Boolean) = when(action) {
  "payment","send_email"->RunPolicy.ASK
  "open_app"->null
  "create_document"->null   // stays inside the phone, also in his absence (his rule of 1 Jan 2027)
  "remember","save_to_file"->if(outside)RunPolicy.ASK else null
  else->if(outside||unattended)RunPolicy.ASK else null
 }
}
