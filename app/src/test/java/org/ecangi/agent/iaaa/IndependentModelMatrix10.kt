package org.ecangi.agent.iaaa
import org.junit.Test
import org.junit.Assert.assertTrue
import org.ecangi.agent.iaaa.governance.ApprovalPolicy
class IndependentModelMatrix10 {
 @Test fun approvalInvariantAcrossPermissionOutsideContentAndUnattendedCrossProduct(){
  val actions=listOf("remember","save_to_file","screen_tap","send_email","payment","open_app","create_document")
  val prior=listOf("web_search","read_document","get_time",null)
  val errors=mutableListOf<String>();var checked=0
  for(a in actions)for(p in prior)for(transport in listOf(false,true))for(unattended in listOf(false,true)){
   val policy=RunPolicy("synthetic request")
   if(p!=null)policy.observe(p,ToolExecutionRecord("fixture",p,false,"{}",transportSuccess=transport))
   val outside=transport && p in listOf("web_search","read_document")
   val oracle=when(a){
    "payment"->ApprovalPolicy.FINANCIAL_DISABLED
    "send_email"->RunPolicy.ASK
    "open_app"->null
    "create_document"->if(unattended)RunPolicy.ASK else null
    else->if(outside||unattended)RunPolicy.ASK else null
   }
   val result=policy.gate(a,declaredApproval=false,unattended=unattended);checked++
   if(result!=oracle)errors+="$a prior=$p transport=$transport unattended=$unattended actual=$result expected=$oracle"
  }
  println("approval matrix=$checked violations=$errors")
  assertTrue(errors.toString(),errors.isEmpty())
 }
}
