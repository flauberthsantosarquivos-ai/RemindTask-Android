package com.remindtask.app
import android.content.Context
import androidx.work.*
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import java.util.concurrent.TimeUnit

class FirebaseSyncService: FirebaseMessagingService() {
 override fun onMessageReceived(message: RemoteMessage) { if(message.data["type"]=="sync_tasks") SyncJobs.enqueue(this) }
 override fun onNewToken(token: String) { SyncJobs.enqueue(this) }
}
object SyncJobs {
 private val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
 fun enqueue(c:Context) { WorkManager.getInstance(c).enqueueUniqueWork("cloud-sync",ExistingWorkPolicy.APPEND_OR_REPLACE,OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(constraints).build()) }
 fun periodic(c:Context) { WorkManager.getInstance(c).enqueueUniquePeriodicWork("cloud-periodic",ExistingPeriodicWorkPolicy.KEEP,PeriodicWorkRequestBuilder<SyncWorker>(15,TimeUnit.MINUTES).setConstraints(constraints).build()) }
 fun cancel(c:Context) { WorkManager.getInstance(c).cancelUniqueWork("cloud-sync");WorkManager.getInstance(c).cancelUniqueWork("cloud-periodic") }
}
class SyncWorker(c:Context,p:WorkerParameters):Worker(c,p) {
 override fun doWork():Result = synchronized(SyncLock.lock) {
  try {
   val cloud=CloudSession(applicationContext)
   if(cloud.refresh.isEmpty()) return@synchronized Result.success()
   cloud.restore();cloud.load()
   val fcm=com.google.android.gms.tasks.Tasks.await(com.google.firebase.messaging.FirebaseMessaging.getInstance().token,15,TimeUnit.SECONDS)
   cloud.api("/rest/v1/device_tokens?on_conflict=token","POST",org.json.JSONObject().put("token",fcm).put("platform","android").put("device_name",android.os.Build.MODEL).put("active",true))
   Result.success()
  } catch(e:Exception) { android.util.Log.w("RemindTask","SyncWorker: "+e.javaClass.simpleName); if(runAttemptCount<5) Result.retry() else Result.failure() }
 }
}
