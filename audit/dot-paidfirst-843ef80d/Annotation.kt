package androidx.annotation
annotation class VisibleForTesting(val otherwise:Int=PRIVATE) { companion object { const val PRIVATE=2 } }
annotation class StringRes
