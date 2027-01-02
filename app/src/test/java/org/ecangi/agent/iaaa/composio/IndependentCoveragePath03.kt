package org.ecangi.agent.iaaa.composio
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import java.nio.file.Files
class IndependentCoveragePath03 {
 @Test fun readAttachmentNeverCutsAUnicodeSurrogateAtCoverageLimit()=runBlocking{
   val dir=Files.createTempDirectory("synthetic-gmail-unicode").toFile()
   val prefix="A".repeat(11999)
   val text=prefix+"😀"+"tail"
   val files=GmailAttachmentFiles(dir,dir,dir,{_,_->JSONObject().put("status","ok").put("text",text)
       .toString()},{_,_,_,_->error("not a save")})
   val out=files.complete(GmailAttachmentRequest("read","fixture-message","note.txt"),"text/plain",byteArrayOf(
       9)){false}
   val shown=out.getString("untrusted_text")
   println("length=${shown.length} unpaired-high=${Character.isHighSurrogate(shown.last())} truncated=${out.getBoolean("text_truncated")}")
   assertTrue(out.getBoolean("text_truncated"));assertFalse(Character.isHighSurrogate(shown.last()));assertEquals(
       prefix,shown)
 }
}
