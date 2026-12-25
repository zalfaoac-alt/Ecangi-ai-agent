package android.app
class Notification(val flags:Int=0,val extras:Extras=Extras()) { companion object { const val FLAG_ONGOING_EVENT=2;const val FLAG_GROUP_SUMMARY=512;const val EXTRA_TITLE="title";const val EXTRA_TEXT="text" } }
class Extras(private val m:Map<String,String> = emptyMap()){fun getCharSequence(s:String):CharSequence?=m[s]}
