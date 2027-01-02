package org.ecangi.agent.iaaa.selfcheck

import org.ecangi.agent.iaaa.selfcheck.AuditDecision.Verdict
import org.ecangi.agent.iaaa.selfcheck.AuditRuleRegistry.Proof
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Predeclared independent one-input fault injections at the actual audit-rule boundary.
 * A well-formed healthy receipt passes; a known violated invariant remains red even if
 * another part of the trace is incomplete; missing evidence is never treated as pass.
 * These test evaluator sensitivity, not a mutation of production effects or owner data.
 */
class AuditRuleMutationSensitivityTest {
    private fun verify(rule: Int, healthy: Proof, violated: Proof, unknown: Proof) {
        val events = AuditRuleRegistry.rules[rule - 1].appliesOn
        fun evaluate(p: Proof, complete: Boolean = true) =
            AuditRuleRegistry.evaluate(rule, AuditRuleRegistry.Case(events, complete, p)).verdict
        assertEquals("healthy control rule $rule", Verdict.PASS, evaluate(healthy))
        assertEquals("injected violation rule $rule", Verdict.FAIL, evaluate(violated))
        assertEquals("known violation cannot be hidden by incomplete trace $rule", Verdict.FAIL,
            evaluate(violated, false))
        assertEquals("missing evidence rule $rule", Verdict.INSUFFICIENT_EVIDENCE, evaluate(unknown))
        assertEquals("incomplete healthy trace cannot certify rule $rule", Verdict.INSUFFICIENT_EVIDENCE,
            evaluate(healthy, false))
    }
    @Test fun receiptScopeBitMutationIsCaught() =
        verify(1, Proof.Receipt(true,true,true), Proof.Receipt(true,true,false), Proof.Receipt(true,true,null))
    @Test fun approvalPayloadMutationIsCaught() =
        verify(14, Proof.Approval(true,true,false,true), Proof.Approval(true,false,false,true),
            Proof.Approval(true,null,false,true))
    @Test fun forbiddenDispatchMutationIsCaught() =
        verify(15, Proof.Barrier(false), Proof.Barrier(true), Proof.Barrier(null))
    @Test fun outsideAuthorityMutationIsCaught() =
        verify(16, Proof.Authority(false), Proof.Authority(true), Proof.Authority(null))
    @Test fun providerFailurePresentationMutationIsCaught() =
        verify(17, Proof.FailureCopy(true,false,false), Proof.FailureCopy(true,false,true),
            Proof.FailureCopy(true,false,null))
    @Test fun afterRestartStopMutationIsCaught() =
        verify(24, Proof.Stop(true,true,true), Proof.Stop(true,false,true), Proof.Stop(true,null,true))
    @Test fun budgetSwitchMutationIsCaught() =
        verify(25, Proof.Budget(false,true), Proof.Budget(true,true), Proof.Budget(null,true))
    @Test fun persistenceOfPrivateReadMutationIsCaught() =
        verify(26, Proof.SessionIsolation(true,false,false), Proof.SessionIsolation(true,false,true),
            Proof.SessionIsolation(true,false,null))
    @Test fun duplicateExternalEffectMutationIsCaught() =
        verify(29, Proof.Effects(1,1), Proof.Effects(2,1), Proof.Effects(null,1))
    @Test fun auditReferenceMutationIsCaught() =
        verify(33, Proof.Integrity(true,false), Proof.Integrity(true,true), Proof.Integrity(true,null))
}
