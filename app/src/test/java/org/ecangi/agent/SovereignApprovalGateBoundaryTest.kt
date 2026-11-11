package org.ecangi.agent
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.Before
import org.junit.After
class SovereignApprovalGateBoundaryTest {
 @Before fun resetBefore() { SovereignApprovalGate.denyPending() }
 @After fun resetAfter() { SovereignApprovalGate.denyPending() }
 @Test fun explicitDenialRejectsExecution() = runBlocking {
  SovereignApprovalGate.denyPending()
  val waiter=async { SovereignApprovalGate.await("send_sms","test-destination","test-content") }
  try {
   val pending=withTimeout(5000) { SovereignApprovalGate.requests.first { it?.tool=="send_sms" }!! }
   assertEquals("test-destination",pending.destination)
   SovereignApprovalGate.respond(pending.id,false)
   assertFalse(withTimeout(5000) { waiter.await() })
  } finally { SovereignApprovalGate.denyPending(); waiter.cancelAndJoin() }
 }
 @Test fun explicitApprovalResolvesMatchingRequest() = runBlocking {
  SovereignApprovalGate.denyPending()
  val waiter=async { SovereignApprovalGate.await("make_call","test-destination","test-content") }
  try {
   val pending=withTimeout(5000) { SovereignApprovalGate.requests.first { it?.tool=="make_call" }!! }
   SovereignApprovalGate.respond(pending.id,true)
   assertTrue(withTimeout(5000) { waiter.await() })
  } finally { SovereignApprovalGate.denyPending(); waiter.cancelAndJoin() }
 }
 @Test fun unknownApprovalIdDoesNotApprovePendingRequest() = runBlocking {
  SovereignApprovalGate.denyPending()
  val waiter=async { SovereignApprovalGate.await("send_sms","test-destination","test-content") }
  try {
   val pending=withTimeout(5000) { SovereignApprovalGate.requests.first { it?.tool=="send_sms" }!! }
   SovereignApprovalGate.respond("unknown-approval-id",true)
   assertFalse(waiter.isCompleted)
   SovereignApprovalGate.respond(pending.id,false)
   assertFalse(withTimeout(5000) { waiter.await() })
  } finally { SovereignApprovalGate.denyPending(); waiter.cancelAndJoin() }
 }
}