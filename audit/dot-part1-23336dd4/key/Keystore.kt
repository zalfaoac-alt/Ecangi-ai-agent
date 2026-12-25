package android.security.keystore
import java.security.spec.AlgorithmParameterSpec
class KeyGenParameterSpec:AlgorithmParameterSpec{
 class Builder(val name:String,val purpose:Int){
  fun setBlockModes(vararg modes:String)=this
  fun setEncryptionPaddings(vararg paddings:String)=this
  fun build()=KeyGenParameterSpec()
 }
}
object KeyProperties{const val KEY_ALGORITHM_AES="AES";const val PURPOSE_ENCRYPT=1;const val BLOCK_MODE_GCM="GCM";const val ENCRYPTION_PADDING_NONE="NoPadding"}
