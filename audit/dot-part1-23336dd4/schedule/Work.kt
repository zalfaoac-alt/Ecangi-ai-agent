package androidx.work
import android.content.Context
class Data(private val m:Map<String,Any?> = emptyMap()){fun getString(k:String)=m[k] as? String}
fun workDataOf(vararg p:Pair<String,Any?>)=Data(p.toMap())
class WorkerParameters(val input:Data=Data())
abstract class CoroutineWorker(val applicationContext:Context,p:WorkerParameters){val inputData=p.input;class Result{companion object{fun success()=Result();fun failure(d:Data=Data())=Result();fun retry()=Result()}};abstract suspend fun doWork():Result}
enum class ExistingWorkPolicy{KEEP};enum class OutOfQuotaPolicy{RUN_AS_NON_EXPEDITED_WORK_REQUEST};class OneTimeWorkRequestBuilder<T>{fun setInputData(d:Data)=this;fun addTag(t:String)=this;fun setExpedited(p:OutOfQuotaPolicy)=this;fun build()=Any()}
class WorkManager{companion object{fun getInstance(c:Context)=WorkManager()};fun cancelAllWorkByTag(s:String){};fun cancelUniqueWork(s:String){};fun enqueueUniqueWork(n:String,p:ExistingWorkPolicy,r:Any){}}
