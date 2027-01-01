package org.ecangi.agent.iaaa.deepmemory
import javax.crypto.SecretKey
import org.junit.Test
import org.junit.Assert.assertTrue
class AuditDotHeldCloudInterruptionTest {
 private class Saved:RecoveryKeyring.Saved{
  private var raw:String?=null
  override fun read()=raw
  override fun write(text:String)=true.also{raw=text}
  override fun earlier():Pair<ByteArray,ByteArray>?=null
 }
 private fun memory(n:Int)=
  "{\"format\":\"eagle-memory\",\"version\":1,\"exported\":$n,\"facts\":[],\"summaries\":{},\"sessions\":[]}"
 private class Cloud(var id:ByteArray,override var held:Set<String>):MemoryBackupSlots.Place{
  val files=Array<ByteArray?>(2){null}
  var fail=false
  override val keepsDays=false
  override fun names()=MemoryBackupSlots.names(id).toSet()
  private fun index(n:String)=MemoryBackupSlots.names(id).indexOf(n)
  override fun read(n:String)=files[index(n)]
  override fun write(n:String,b:ByteArray){
   files[index(n)]=if(fail)b.copyOf(15) else b.copyOf()
   if(fail)error("interrupted after truncating")
  }
  override fun delete(n:String)=Unit
 }
 @Test fun interruptedRefreshMustSpareLastCurrentCredentialBackupWhenOldCopyHeld(){
  val device=KeyWrap.newKey()
  val old=RecoveryKeyring(Saved()){device}
  val code=RecoveryCode.create();val other=RecoveryCode.create()
  old.set(Credential.PASSPHRASE,"old-test-secret".toCharArray())
  old.set(Credential.CODE_ONE,code.toCharArray());old.set(Credential.CODE_TWO,other.toCharArray())
  val before=checkNotNull(old.state())
  val oldBytes=BackupEnvelope.seal(before.key,before.header,memory(1).toByteArray())
  val d2=KeyWrap.newKey();val restored=RecoveryKeyring(Saved()){d2}
  assertTrue(restored.adopt(BackupEnvelope.open(code.toCharArray(),oldBytes),1))
  assertTrue(restored.set(Credential.PASSPHRASE,"new-test-secret".toCharArray()))
  val ring=checkNotNull(restored.state());assertTrue(ring.waiting.isNotEmpty())
  val cloud=Cloud(ring.header.id,ring.held)
  cloud.files[0]=oldBytes
  val current=BackupEnvelope.seal(ring.key,ring.header,memory(2).toByteArray())
  assertTrue(MemoryBackupSlots.save(ring.key,ring.header,current,cloud,ring.earlier))
  assertTrue(cloud.files.any{
   it!=null && runCatching{BackupEnvelope.open("new-test-secret".toCharArray(),it)}.isSuccess})
  val future=BackupEnvelope.seal(ring.key,ring.header,memory(3).toByteArray())
  cloud.fail=true
  assertTrue(runCatching{MemoryBackupSlots.save(ring.key,ring.header,future,cloud,ring.earlier)}.isFailure)
  assertTrue("last backup accessible to new credential was destroyed by interrupted refresh",
   cloud.files.any{it!=null&&runCatching{BackupEnvelope.open("new-test-secret".toCharArray(),it)}.isSuccess})
 }
}
