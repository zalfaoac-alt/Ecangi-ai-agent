package org.ecangi.agent.iaaa.deepmemory
import java.io.File
import java.nio.file.Files
import org.junit.Test
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.After
class IndependentCommitRound18 {
 private val key=javax.crypto.spec.SecretKeySpec(ByteArray(32){71},"AES")
 @Before fun setup(){DeviceKey.override={key};SecureJson.vault=null;SecureJson.setAside=null;SecureJson.recovered=null}
 @After fun reset(){DeviceKey.override=null;SecureJson.setAside=null;SecureJson.recovered=null}
 private fun file()=File(Files.createTempDirectory("r18").toFile(),"schedules.json")
 @Test fun refusedCommitCannotModifyPreviousSnapshot(){
  val f=file();SecureJson.write(f,"[1]");SecureJson.write(f,"[2]")
  val prev=File(f.path+".prev");val old=prev.readBytes();val primary=f.readBytes()
  assertFalse(SecureJson.writeWhen(f,"[3]",CommitGate{false}))
  assertArrayEquals(primary,f.readBytes())
  println("refused: previous before=[1] after=${SecureJson.decode(prev.readBytes())}")
  assertArrayEquals("refused commit must preserve separate prior snapshot",old,prev.readBytes())
 }
 @Test fun refusedCommitCannotMoveDamagedPrimary(){
  val f=file();SecureJson.write(f,"[1]");SecureJson.write(f,"[2]")
  val broken=f.readBytes().copyOf(20);f.writeBytes(broken)
  assertFalse(SecureJson.writeWhen(f,"[3]",CommitGate{false}))
  println("refused damaged primary exists=${f.exists()} files=${f.parentFile.list()?.toList()}")
  assertTrue("gate refused but main path moved",f.exists())
  assertArrayEquals(broken,f.readBytes())
 }
 @Test fun previousWriteFailureMustNotSilentlyCommitNewPrimary(){
  val f=file();SecureJson.write(f,"[1]");val prev=File(f.path+".prev");assertTrue(prev.mkdir());File(prev,"blocked")
      .writeText("synthetic")
  val result=runCatching{SecureJson.write(f,"[2]")}
  println("prev is blocked directory, " +
      "success=${result.isSuccess} new=${SecureJson.text(f)} notified=${SecureJson.setAside}")
  assertTrue("Failed previous generation must be explicit or deny commit",result.isFailure||SecureJson.setAside!=null)
 }
 @Test fun controlNormalCommitAndRejectedFirstWrite(){
  val f=file();assertFalse(SecureJson.writeWhen(f,"[0]",CommitGate{false}));assertFalse(f.exists())
  SecureJson.write(f,"[1]");SecureJson.write(f,"[2]")
  assertEquals("[2]",SecureJson.text(f));assertEquals("[1]",SecureJson.text(File(f.path+".prev")))
 }
}
