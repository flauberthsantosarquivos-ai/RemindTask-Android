package com.remindtask.app
import android.app.AlarmManager
import android.content.Context
import org.json.*

object SyncLock { val lock = Any() }
class CloudSession(private val c: Context) {
 private val url="https://hvmrawoywqtugmsnxoxo.supabase.co"
 private val key="sb_publishable_VbkdUjJ4ga5Nvu4Sh-cOUQ__H22tIyE"
 private val prefs by lazy{c.getSharedPreferences("cloud",0)}
 var token = prefs.getString("access", "") ?: ""
 var refresh = prefs.getString("refresh", "") ?: ""
 fun request(path:String,method:String="GET",body:JSONObject?=null,auth:Boolean=true):String {val c=java.net.URL(url+path).openConnection() as java.net.HttpURLConnection;try{c.requestMethod=method;c.connectTimeout=15000;c.readTimeout=15000;c.setRequestProperty("apikey",key);c.setRequestProperty("Content-Type","application/json");c.setRequestProperty("Prefer",if((path.startsWith("/rest/v1/device_tokens")||path.startsWith("/rest/v1/task_occurrences")) && method=="POST") "resolution=merge-duplicates,return=minimal" else "return=representation");if(auth)c.setRequestProperty("Authorization","Bearer $token");if(body!=null){c.doOutput=true;c.outputStream.use{it.write(body.toString().toByteArray())}};val code=c.responseCode;val out=(if(code in 200..299)c.inputStream else c.errorStream)?.bufferedReader()?.use{it.readText()}?:"";if(code !in 200..299)throw java.io.IOException("HTTP $code: $out");return out}finally{c.disconnect()}}
 fun session(j:JSONObject){token=j.getString("access_token");refresh=j.getString("refresh_token");prefs.edit().putString("refresh",refresh).putString("access",token).commit()}
 fun api(path:String,method:String="GET",body:JSONObject?=null):String{try{return request(path,method,body)}catch(e:java.io.IOException){if(!e.message.orEmpty().startsWith("HTTP 401")||refresh.isEmpty())throw e;session(JSONObject(request("/auth/v1/token?grant_type=refresh_token","POST",JSONObject().put("refresh_token",refresh),false)));return request(path,method,body)}}
 fun restore() { if(token.isEmpty() && refresh.isNotEmpty()) session(JSONObject(request("/auth/v1/token?grant_type=refresh_token","POST",JSONObject().put("refresh_token",refresh),false))) }
 fun writeOccurrence(body:JSONObject){api("/rest/v1/task_occurrences?on_conflict=task_id,occurrence_date","POST",body)}
 fun load(): JSONArray {
  val queued=c.getSharedPreferences("pending_occurrences",0)
  for((k,v) in queued.all){writeOccurrence(JSONObject(v as String));queued.edit().remove(k).commit()}

  val pending=c.getSharedPreferences("pending_done",0)
  for(cloud in pending.all.keys){api("/rest/v1/tasks?id=eq."+cloud,"PATCH",JSONObject().put("completed",true).put("completed_at",java.time.Instant.now().toString()));pending.edit().remove(cloud).commit()}
  val a=JSONArray(api("/rest/v1/tasks?select=*&order=task_date.asc,task_time.asc"))
  val states=mutableMapOf<String,JSONObject>();var offset=0
  while(true){val batch=JSONArray(api("/rest/v1/task_occurrences?select=*&order=id.asc&limit=500&offset=$offset"));for(i in 0 until batch.length()){val o=batch.getJSONObject(i);states.getOrPut(o.getString("task_id")){JSONObject()}.put(o.getString("occurrence_date"),o)};if(batch.length()<500)break;offset+=500}
  for(i in 0 until a.length()){val t=a.getJSONObject(i);t.put("occurrences",states[t.getString("id")]?:JSONObject())}
  val old=Store.read(c)
  val previous=(0 until old.length()).map{old.getJSONObject(it)}.associateBy{it.getInt("id")};val test=previous[AlarmPreferences.TEST_ID]
  val cache=JSONArray()
  val now=System.currentTimeMillis()
  val fields=listOf("task_date","task_time","recurrence","recurrence_days","alarm_enabled","completed")
  for(i in 0 until a.length()){
   val t=a.getJSONObject(i)
   val id=t.getString("id").hashCode()
   val prior=previous[id]
   val copy=JSONObject(t.toString())
   copy.put("cloud_id",t.getString("id"))
   copy.put("id",id)
   copy.put("done",!Occurrences.recurring(t)&&t.optBoolean("completed"))
   copy.put("alarm",t.optBoolean("alarm_enabled"))
   val unchanged=prior!=null && fields.all{prior.optString(it)==t.optString(it)}
   val priorAt=prior?.optLong("at",-1)?:-1L
   val priorDay=prior?.optString("occurrence_date")?.takeIf{it.isNotBlank()}?:if(priorAt>0)Occurrences.date(priorAt) else ""
   val keep=unchanged&&priorAt>now&&!Occurrences.blocked(t,priorDay)
   val at=if(keep)priorAt else Dates.next(t,now)
   copy.put("occurrence_date",if(keep)priorDay else if(at>0)Occurrences.date(at) else "")
   copy.put("at",at)
   cache.put(copy)
  }
  if(test!=null)cache.put(test)
  val ids=(0 until cache.length()).map{cache.getJSONObject(it).getInt("id")}.toSet()
  previous.keys.filter{it !in ids}.forEach{Alarms.cancel(c,it)}
  Store.save(c,cache)
  for(i in 0 until cache.length()){
   val t=cache.getJSONObject(i)
   val id=t.getInt("id")
   val prior=previous[id]
   if(!t.optBoolean("alarm")||t.optBoolean("done")){
    Alarms.cancel(c,id)
   }else if(t.optLong("at")>now){
    val scheduled=if(prior!=null && prior.optBoolean("scheduled") && prior.optInt("schedule_version")==6 && prior.optLong("at")==t.optLong("at") && fields.all{prior.optString(it)==t.optString(it)}) true else Alarms.schedule(c,t)
    t.put("scheduled",scheduled);t.put("schedule_version",6)
   }else{
    if(prior==null || prior.optLong("at",-1)!=t.optLong("at",-1)) c.getSystemService(AlarmManager::class.java).cancel(Alarms.pending(c,id))
    t.put("scheduled",false)
   }
  }
  Store.save(c,cache)
  return a
 }
}
