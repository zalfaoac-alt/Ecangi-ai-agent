package org.ecangi.agent
import org.junit.Assert.*
import org.junit.Test
class ApiKeyFormatBoundaryTest {
 @Test fun groqBoundaryAndPrefix() {
  assertFalse(ApiKeyFormat.isValid("groq","gsk_"+"x".repeat(8)))
  assertTrue(ApiKeyFormat.isValid("groq","gsk_"+"x".repeat(9)))
  assertFalse(ApiKeyFormat.isValid("groq","sk_"+"x".repeat(20)))
 }
 @Test fun geminiBoundary() {
  assertFalse(ApiKeyFormat.isValid("gemini","AIza"+"x".repeat(25)))
  assertTrue(ApiKeyFormat.isValid("gemini","AIza"+"x".repeat(26)))
 }
 @Test fun deepseekAndOpenrouterPrefixes() {
  assertTrue(ApiKeyFormat.isValid("deepseek","sk-"+"x".repeat(10)))
  assertFalse(ApiKeyFormat.isValid("deepseek","gsk_"+"x".repeat(20)))
  assertTrue(ApiKeyFormat.isValid("openrouter","sk-or-"+"x".repeat(7)))
  assertFalse(ApiKeyFormat.isValid("openrouter","sk-"+"x".repeat(20)))
 }
 @Test fun cloudflareBoundary() {
  assertFalse(ApiKeyFormat.isValid("cloudflare","x".repeat(19)))
  assertTrue(ApiKeyFormat.isValid("cloudflare","x".repeat(20)))
 }
 @Test fun whitespaceAndLengthAreRejected() {
  val valid="gsk_"+"x".repeat(20)
  assertFalse(ApiKeyFormat.isValid("groq"," $valid"))
  assertFalse(ApiKeyFormat.isValid("groq","$valid "))
  assertFalse(ApiKeyFormat.isValid("groq","gsk_abc defghijkl"))
  assertFalse(ApiKeyFormat.isValid("groq","gsk_abc\ndefghijkl"))
  assertFalse(ApiKeyFormat.isValid("groq","gsk_"+"x".repeat(4093)))
 }
 @Test fun providerNamesAreCaseInsensitive() {
  val key="gsk_"+"x".repeat(20)
  assertTrue(ApiKeyFormat.isValid("GROQ",key))
  assertTrue(ApiKeyFormat.isValid("Groq",key))
  assertFalse(ApiKeyFormat.isValid("unknown",key))
 }
}