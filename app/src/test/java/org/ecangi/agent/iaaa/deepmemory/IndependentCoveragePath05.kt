package org.ecangi.agent.iaaa.deepmemory
import org.junit.Test
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
class IndependentCoveragePath05 {
 @Test fun malformedVolumeCannotBeCountedAsARecoveryCopyAwayFromPhone(){
  val authority="com.android.externalstorage.documents"
  for(id in listOf("","primary","home",":folder","missing-volume-delimiter")){
   val result=BackupDistance.away(authority,id)
   println("synthetic volume id='$id' certified-away=$result")
   assertFalse("No identifiable removable volume",result)
  }
 }
 @Test fun validKnownInternalAndRemovableVolumesRemainDistinct(){
  val authority="com.android.externalstorage.documents"
  assertFalse(BackupDistance.away(authority,"primary:folder"))
  assertFalse(BackupDistance.away(authority,"home:folder"))
  assertTrue(BackupDistance.away(authority,"ABCD-1234:folder"))
 }
}
