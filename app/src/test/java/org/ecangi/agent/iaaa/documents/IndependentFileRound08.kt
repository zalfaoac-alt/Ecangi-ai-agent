package org.ecangi.agent.iaaa.documents
import org.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.io.File
class IndependentFileRound08 {
 private fun edits(s:String)=DocumentChange.parse(JSONArray(s))
 @Test fun fractionalPartCannotSelectAnIntegerDocumentSection() {
   val source=DocumentSource("docx","fiction",JSONObject("""{"blocks":[{"type":"paragraph","text":"first"},{"type":"paragraph","text":"second"}]}"""))
   val result=runCatching { DocumentEdit.apply(source,edits("""[{"op":"delete_part","part":1.9}]""")) }
   println("fractional part accepted=${result.isSuccess} resultingBlocks=${result.getOrNull()?.content?.getJSONArray("blocks")}")
   assertTrue("A fractional index must be rejected before edit",result.isFailure)
 }
 @Test fun generatedWorkbookCanonicalNamesMustMatchStoredEditableNames() {
   val raw=JSONObject("""{"sheets":[{"name":"Jan","rows":[[10]]},{"name":"Jan","rows":[[20]]}]}""")
   val canonical=SheetRequest.sheets(raw){j->DocumentTable(emptyList(),(0 until j.getJSONArray("rows").length())
       .map{r-> val row=j.getJSONArray("rows").getJSONArray(r);(0 until row.length()).map{row.get(it)}})}
   assertEquals(listOf("Jan","Sheet2"),canonical.map{it.name})
   val source=DocumentSource("xlsx","fiction",raw)
   val result=runCatching { DocumentEdit.apply(source,edits("""[{"op":"set_cell","sheet":"Sheet2","cell":"A1","value":99}]""")) }
   println("published canonical names=${canonical.map{it.name}} editable raw names=Jan,Jan edit Sheet2 accepted=${result.isSuccess}")
   assertTrue("A legitimate named published sheet must be editable using its published name",result.isSuccess)
 }
 @Test fun staleSourceCannotBeDisplayedAsCurrentPublishedFile(){
   val root=Files.createTempDirectory("r08").toFile()
   val files=DocumentFiles(root,{_,_,_->error("not exercised")},{0})
   val r=files.save("Synthetic","md",{}){f->f.writeText("old source");listOf("fixture")}
   val leaf=r.file.substringAfterLast('/')
   DocumentSource.save(files.authored(),leaf,DocumentSource("md","Synthetic",JSONObject("""{"blocks":[{"type":"paragraph","text":"old source"}]}""")))
   val path=File(files.authored(),leaf)
   path.writeText("externally changed synthetic file bytes")
   val out=runCatching{DocumentChanges(files).open("created/$leaf")}
   println("published bytes=${path.readText()} editor opens=${out.getOrNull()?.optJSONArray("parts")}")
   assertTrue("Stale sidecar must be detected or actual current bytes shown",out.isFailure || out.getOrNull()
       ?.toString()?.contains("externally changed")==true)
 }
 @Test fun controlOriginalValidPartAndUniqueSheetRemainUsable() {
   val source=DocumentSource("md","fiction",JSONObject("""{"blocks":[{"type":"paragraph","text":"first"},{"type":"paragraph","text":"second"}]}"""))
   assertEquals(1,DocumentEdit.apply(source,edits("""[{"op":"delete_part","part":1}]""")).content.getJSONArray("blocks").length())
   val table=DocumentSource("xlsx","fiction",JSONObject("""{"sheets":[{"name":"Jan","rows":[[10]]},{"name":"Feb","rows":[[20]]}]}"""))
   val edited=DocumentEdit.apply(table,edits("""[{"op":"set_cell","sheet":"Feb","cell":"A1","value":99}]"""))
   assertEquals(99,edited.content.getJSONArray("sheets").getJSONObject(1).getJSONArray("rows").getJSONArray(0).getInt(
       0))
 }

 @Test fun typedSelectorsAndBoundSourceControls(){
   for (bad in listOf("""[{"op":"delete_part","part":"1"}]""",
       """[{"op":"replace_text","find":"x","with":"y","all":"true"}]"""))
       assertTrue(runCatching { edits(bad) }.isFailure)
   val dir=Files.createTempDirectory("r08-proof").toFile()
   val leaf="source.md"; val actual=File(dir,leaf); actual.writeText("first")
   val src=DocumentSource("md","source",JSONObject("""{"blocks":[{"type":"paragraph","text":"first"}]}"""))
   val hash=org.ecangi.agent.iaaa.FileWriteProof.digest(actual.readBytes())
   DocumentSource.save(dir,leaf,src,hash)
   assertEquals(hash,DocumentSource.proven(dir,leaf)?.publishedSha256)
   actual.writeText("other") // same byte count
   assertTrue(runCatching { DocumentSource.proven(dir,leaf) }.isFailure)
   assertTrue(runCatching { DocumentSource.save(dir,leaf,src,hash) }.isFailure)
   assertEquals(hash,DocumentSource.read(dir,leaf)?.publishedSha256)
   DocumentSource.save(dir,"legacy.md",src)
   File(dir,"legacy.md").writeText("first")
   assertNull(DocumentSource.proven(dir,"legacy.md"))
 }
}
