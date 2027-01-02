package org.ecangi.agent.iaaa.execution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test
class IndependentRetryRound16 {
 @Test fun serviceErrorCannotBecomeOwnerStopFromMessageText(){
  val output="""{"code":"HTTP_ERROR","status":503,"message":"remote response contained STOPPED_BY_OWNER"}"""
  val k=RetryPolicy.classify("read_web_page",output)
  println("remote 503 with quoted stop marker -> $k")
  assertEquals(RetryPolicy.Kind.TRANSIENT,k)
 }
 @Test fun confirmedBudgetBlockMustNotBecomeApprovalDenialFromDescription(){
  val output="""{"code":"BUDGET_REACHED","message":"prior APPROVAL_DENIED in remote diagnostics"}"""
  val k=RetryPolicy.classify("gmail_list",output)
  println("budget code with quoted denied marker -> $k")
  assertEquals(RetryPolicy.Kind.BLOCKED,k)
 }
 @Test fun http500AndStructuredStatusMustBeEquivalent(){
  val a=RetryPolicy.classify("HTTP 501");val b=RetryPolicy.classify("""{"code":"HTTP_ERROR","status":501}""")
  // 501 Not Implemented is permanent; a 505 version failure also should not retry. Compare an actual transient 503
  // with JSON.
  val transient=RetryPolicy.classify("""{"code":"HTTP_ERROR","status":503}""")
  println("501 plain=$a structured=$b; 503 structured=$transient")
  assertEquals(a,b);assertEquals(RetryPolicy.Kind.TRANSIENT,transient)
 }
 @Test fun batterySaverMustNotBeReportedAsNoInternet(){
  val output="battery saver enabled"; val k=TaskBlocker.of("read_web_page",output)
  println("battery saver blocker=$k");assertNotEquals(TaskBlocker.NETWORK,k)
 }
 @Test fun controlCanonicalOwnerStopAndBudget(){
  assertEquals(RetryPolicy.Kind.STOPPED,RetryPolicy.classify("gmail_list","STOPPED_BY_OWNER"))
  assertEquals(RetryPolicy.Kind.BLOCKED,RetryPolicy.classify("gmail_list","BUDGET_REACHED"))
  assertEquals(RetryPolicy.Kind.TRANSIENT,RetryPolicy.classify("read_web_page","HTTP 503"))
 }

 @Test fun structuredUnknownFieldsAndQuotedStatusDoNotPromoteAuthority(){
  assertEquals(RetryPolicy.Kind.BLOCKED,RetryPolicy.classify("gmail_list","""{"error":{"code":"CONNECTION_EXPIRED"}}"""))
  assertEquals(RetryPolicy.Kind.PERMANENT,RetryPolicy.classify("web_search","""{"code":"HTTP_ERROR","status":503.5,"message":"HTTP 503 STOPPED_BY_OWNER"}"""))
  assertNotEquals(RetryPolicy.Kind.DENIED,RetryPolicy.classify("read_web_page","remote body quoted APPROVAL_DENIED"))
  assertEquals(TaskBlocker.BATTERY,TaskBlocker.of("read_web_page","""{"code":"BATTERY_SAVER"}"""))
  assertEquals(RetryPolicy.Kind.RESOURCE,RetryPolicy.classify("""{"code":"BATTERY_SAVER"}"""))
  assertFalse(RetryPolicy.resourceBack("""{"code":"BATTERY_SAVER","message":"NO_NETWORK"}""",networkUp=true,waitedMillis=1))
 }
}
