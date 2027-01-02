package org.ecangi.agent.iaaa.cite
import org.junit.Test
import org.junit.Assert.assertTrue
class IndependentRepresentation13 {
 @Test fun ambiguousWireEnvelopeCannotProduceAVerifiedParsedAnswer(){
  val bad=listOf("""{"mode":"invalid","mode":"chat","answer":"synthetic","citations":[]}""",
   """{"mode":"chat","answer":"refused","answer":"done","citations":[]}""",
   """{'mode':'chat','answer':'done','citations':[]}""","""{"mode":"chat","answer":"done","citations":[],}""",
   """{"mode":"chat","answer":"done","citations":[]/*comment*/}""")
  val accepted=bad.filter{AnswerEnvelopeParser.parse(it) is AnswerEnvelopeParser.Parsed.Ok}
  println("envelope runtime="+org.json.JSONObject::class.java.protectionDomain?.codeSource?.location?.path+" " +
      "malformed accepted=$accepted")
  assertTrue(accepted.toString(),accepted.isEmpty())
 }
 @Test fun validEnvelopeStillParses(){assertTrue(AnswerEnvelopeParser.parse("""{"mode":"chat","answer":"synthetic","citations":[]}""") is AnswerEnvelopeParser.Parsed.Ok)}
}
