package android.util
object Log {fun e(tag:String,msg:String,e:Throwable?=null)=0}
object Base64 {const val NO_WRAP=2;fun decode(s:String,i:Int)=java.util.Base64.getDecoder().decode(s)}
