package org.ecangi.agent.iaaa.cite
import org.ecangi.agent.iaaa.Formats
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test
class IndependentLocaleRound10 {
 private fun envelope(answer:String)= (AnswerEnvelopeParser.parse(JSONObject().put("mode","chat")
     .put("answer",answer).put("citations",JSONArray()).toString()) as AnswerEnvelopeParser.Parsed.Ok).envelope.answer
 @Test fun citationNormalizationMustNotRewriteExecutableCode(){
   val code="values = [1, 2]"
   val answer="example:\n```python\n$code\n```"
   val parsed=envelope(answer)
   println("code original=$code parsed=${parsed.lines()[2]}")
   assertEquals(answer,parsed)
 }
 @Test fun digitNormalizationMustNotRewriteCodeLiteralsOrAddressIdentity(){
   val answer="العدد ٤٧، الرابط https://example.invalid/object/٤٧\n```python\nmarker = \"٤٧\"\n```"
   val expected=answer.replaceFirst("العدد ٤٧","العدد 47")
   val parsed=envelope(answer)
   println("normalized prose and literal paths: ${parsed.replace("\n"," | ")}")
   assertEquals("Prose can normalize, literal URL/code cannot",expected,parsed)
 }
 @Test fun uriSchemeCaseMustNotChangeDisplayedOrCopiedAddress(){
   val style=Formats.Style(Formats.Clock.TWENTY_FOUR,Formats.Dates.DAY_FIRST,Formats.Numbers.COMMA)
   val lower="https://example.invalid/a?number=1.25"
   val upper="HTTPS://example.invalid/a?number=1.25"
   assertEquals(lower,Formats.show(lower,style))
   val changed=Formats.show(upper,style)
   println("upper-case valid URI original=$upper formatted=$changed")
   assertEquals(upper,changed)
 }
 @Test fun codeAndQuoteControlsHoldWhenNotMutated(){
   val prose="العدد ٤٧"
   assertEquals("العدد 47",envelope(prose))
   val answer="قيمة `x = 1.5` و 9:05 PM"
   val style=Formats.Style(Formats.Clock.TWENTY_FOUR,Formats.Dates.AS_IS,Formats.Numbers.COMMA)
   assertEquals("قيمة `x = 1.5` و 21:05",Formats.show(answer,style))
   assertEquals("رقمه +961 70 123 456",NumberDirection.bare(NumberDirection.keep("رقمه +961 70 123 456")))
 }
}
