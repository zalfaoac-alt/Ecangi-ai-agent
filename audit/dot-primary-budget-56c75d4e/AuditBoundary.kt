package org.ecangi.agent.iaaa.selfcheck
class AuditPaidCalls {
  fun beforeDispatch(provider:String):Any=error("not an audit request")
  fun afterDispatch(permit:Any,actual:Long?){}
}
object TraceRuntime {class TransportEvidence{fun finish(actual:Long?,error:String?){}}}
