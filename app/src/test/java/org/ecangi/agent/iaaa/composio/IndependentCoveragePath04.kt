package org.ecangi.agent.iaaa.composio
import java.io.InputStream
import java.io.IOException
import org.junit.Test
import org.junit.Assert.assertTrue
import org.junit.Assert.assertArrayEquals
class IndependentCoveragePath04 {
 @Test fun nonProgressingAttachmentInputCannotSpinIndefinitely(){
  var reads=0
  val input=object:InputStream(){
   override fun read()=-1
   override fun read(b:ByteArray,off:Int,len:Int):Int{
    if(++reads>1000)throw IOException("synthetic cutoff to prevent hanging test")
    return 0
   }
  }
  val failure=runCatching{GmailAttachmentFiles.bounded(input,100)}.exceptionOrNull()
  println("zero-byte iterations=$reads failure=${failure?.javaClass?.simpleName}")
  assertTrue("Must stop a non-progressing stream promptly",reads<=16&&failure!=null)
 }
 @Test fun ordinaryStreamReturnsEveryByte(){
  val bytes=byteArrayOf(1,3,7)
  assertArrayEquals(bytes,GmailAttachmentFiles.bounded(bytes.inputStream(),3))
 }
}
