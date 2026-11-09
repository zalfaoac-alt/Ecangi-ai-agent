# Keep Room schema entities and their fields stable across releases.
-keep class org.ecangi.agent.*Entity { *; }
# Retrofit service interfaces rely on runtime method annotations.
-keep interface org.ecangi.agent.GroqService { *; }
-keepattributes Signature,*Annotation*
-dontwarn com.gemalto.jp2.JP2Decoder
