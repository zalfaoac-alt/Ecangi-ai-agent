package org.ecangi.agent.iaaa.execution
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.io.File
class IndependentCancelRound03 {
    @org.junit.Before fun installSyntheticKey(){org.ecangi.agent.iaaa.deepmemory.DeviceKey.override={javax.crypto.spec.SecretKeySpec(ByteArray(32){7},"AES")}}
    @org.junit.After fun releaseSyntheticKey(){org.ecangi.agent.iaaa.deepmemory.DeviceKey.override=null}
    private val now=10000L
    private fun store():Pair<File,ExecutionStore> { val f=File(Files.createTempDirectory("r03")
        .toFile(),"tasks.json");return f to ExecutionStore(f){now} }
    private fun ready(s:ExecutionStore, goalId:String=""):ExecutionStore.Task {
        val step=ExecutionStore.Step("s","Synthetic memory operation","remember","{}", "")
        val t=s.create("synthetic","owner fixture",listOf(step),goalId=goalId)
        s.apply(t.id,TaskMachine.Event.NEEDS_APPROVAL)
        assertTrue(TaskRunner.approve(s,t.id,now))
        return s.get(t.id)!!
    }
    @Test fun cancelAfterDurableDispatchClaimBeforeActualInvocationMustFenceEffect() = runBlocking {
        val (f,s)=store(); val t=ready(s); var checks=0; var fakeEffects=0; var seenClaim=false
        val outcome=TaskRunner.advance(s,t.id,"worker",TaskRunner.Env(true,false,now,stopNow={
            checks++
            if(checks==3){
                seenClaim=File(f.path+".dispatch").isFile
                assertEquals(TaskMachine.State.RUNNING,s.get(t.id)!!.state)
                s.apply(t.id,TaskMachine.Event.CANCEL,"synthetic owner cancel")
            }
            false
        })) { _,_-> fakeEffects++; true to """{"status":"saved","id":"synthetic"}""" }
        val actual=ExecutionStore(f){now}.get(t.id)!!
        println("claim persisted=$seenClaim cancellation before invocation; fake effects=$fakeEffects " +
            "outcome=$outcome state=${actual.state}")
        assertTrue(seenClaim)
        assertEquals("Owner cancelled before actual executor invocation",0,fakeEffects)
    }
    @Test fun cancelMidEffectMustPreserveUnknownOutcomeAcrossReopen() = runBlocking {
        val (f,s)=store(); val t=ready(s);var fakeEffects=0
        val ex=runCatching {
            TaskRunner.advance(s,t.id,"w",TaskRunner.Env(true,false,now)){_,_->
                fakeEffects++
                s.apply(t.id,TaskMachine.Event.CANCEL,"synthetic owner cancel while executor active")
                throw kotlinx.coroutines.CancellationException("synthetic interrupted after boundary")
            }
        }
        assertTrue(ex.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        val actual=ExecutionStore(f){now}.get(t.id)!!
        println("mid-effect cancellation fakeEffects=$fakeEffects " +
            "state=${actual.state} current=${actual.current?.state}")
        assertEquals(1,fakeEffects)
        assertEquals("Uncertain effect must survive owner cancellation and " +
            "reopen",TaskMachine.State.OUTCOME_UNKNOWN,actual.state)
    }
    @Test fun cancellationAfterPossibleEffectCannotEraseUncertaintyAndAllowReplan() = runBlocking {
        val (f,s)=store(); val t=ready(s,"goal-synthetic")
        val result=TaskRunner.advance(s,t.id,"w",TaskRunner.Env(true,false,now)){_,_->
            s.apply(t.id,TaskMachine.Event.CANCEL,"synthetic owner cancel while effect unknown")
            false to "TIMEOUT"
        }
        val reopened=ExecutionStore(f){now};val actual=reopened.get(t.id)!!
        val replacement=reopened.replacePlan(
            listOf(ExecutionStore.Spec("new",listOf(t.current!!),TaskOrder.NORMAL,emptyList())),
            "synthetic owner fixture","goal-synthetic",2,null){true}
        println("timeout after cancellation result=$result " +
            "state=${actual.state} step=${actual.current?.state} replacementAccepted=${replacement!=null}")
        assertTrue("Need durable uncertainty, or refuse replacement until independently " +
            "resolved",actual.state==TaskMachine.State.OUTCOME_UNKNOWN && replacement==null)
    }
    @Test fun controlPauseDuringEffectPreservesUnknownAndReadOnlyCancelIsTerminal() = runBlocking {
        val (f,s)=store();val t=ready(s)
        TaskRunner.advance(s,t.id,"w",TaskRunner.Env(true,false,now)){_,_->
            s.apply(t.id,TaskMachine.Event.PAUSE,"synthetic pause")
            false to "TIMEOUT"
        }
        assertEquals(TaskMachine.State.OUTCOME_UNKNOWN,ExecutionStore(f){now}.get(t.id)!!.state)
        val before=ready(s); s.apply(before.id,TaskMachine.Event.CANCEL,"synthetic predispatch cancel")
        var invoked=0;TaskRunner.advance(s,before.id,"w",TaskRunner.Env(true,false,now)){_,_->invoked++; true to "x"}
        assertEquals(0,invoked)
    }

    @Test fun repeatedCancelCannotClearUncertaintyAndNativeLeaseMustBeRevoked() = runBlocking {
        val (f,s)=store(); val t=ready(s,"goal-revoked"); var effects=0
        val result=runCatching {
            TaskRunner.advance(s,t.id,"w",TaskRunner.Env(true,false,now)){_,_->
                s.apply(t.id,TaskMachine.Event.CANCEL,"synthetic cancel before native boundary")
                org.ecangi.agent.iaaa.modules.WorkLease.require()
                effects++; true to """{"status":"saved","id":"synthetic"}"""
            }
        }
        assertTrue(result.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertEquals(0,effects)
        val reopened=ExecutionStore(f){now}
        assertEquals(TaskMachine.State.OUTCOME_UNKNOWN,reopened.apply(t.id,TaskMachine.Event.CANCEL)?.state)
        assertEquals(ExecutionStore.StepState.OUTCOME_UNKNOWN,reopened.get(t.id)!!.current!!.state)
        assertNull(reopened.replacePlan(
            listOf(ExecutionStore.Spec("new",listOf(t.current!!),TaskOrder.NORMAL,emptyList())),
            "synthetic owner fixture","goal-revoked",2,null){true})
    }
}
