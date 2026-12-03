package com.remindtask.app

import android.app.*
import android.content.*
import android.os.*
import android.provider.Settings
import android.net.Uri
import android.graphics.Color
import android.widget.*
import org.json.*
import java.text.SimpleDateFormat
import java.util.*

object Store {
 fun read(c: Context): JSONArray = JSONArray(c.getSharedPreferences("tasks",0).getString("data","[]") ?: "[]")
 fun save(c: Context,a:JSONArray) { c.getSharedPreferences("tasks",0).edit().putString("data",a.toString()).commit() }
 fun find(c:Context,id:Int):JSONObject? { val a=read(c); return (0 until a.length()).map{a.getJSONObject(it)}.firstOrNull{it.getInt("id")==id} }
 fun update(c:Context,t:JSONObject) { val a=read(c); for(i in 0 until a.length()) if(a.getJSONObject(i).getInt("id")==t.getInt("id")){a.put(i,t);save(c,a);return};a.put(t);save(c,a) }
 fun remove(c:Context,id:Int){val a=read(c);val b=JSONArray();for(i in 0 until a.length())if(a.getJSONObject(i).getInt("id")!=id)b.put(a.getJSONObject(i));save(c,b);Alarms.cancel(c,id)}
}
object Alarms {
 fun pending(c:Context,id:Int)=PendingIntent.getBroadcast(c,id,Intent(c,AlarmReceiver::class.java).putExtra("id",id),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
 fun schedule(c:Context,t:JSONObject):Boolean { val m=c.getSystemService(AlarmManager::class.java); val at=t.getLong("at"); if(!t.optBoolean("alarm",true)||t.optBoolean("done")||at<=System.currentTimeMillis())return false; if(Build.VERSION.SDK_INT>=31&&!m.canScheduleExactAlarms())return false; return try {m.setAlarmClock(AlarmManager.AlarmClockInfo(at,PendingIntent.getActivity(c,t.getInt("id"),Intent(c,MainActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)),pending(c,t.getInt("id")));true}catch(e:SecurityException){false} }
 fun cancel(c:Context,id:Int){c.getSystemService(AlarmManager::class.java).cancel(pending(c,id));c.getSystemService(NotificationManager::class.java).cancel(id)}
 fun channel(c:Context){val n=NotificationChannel("alarms","Alarmes de tarefas",NotificationManager.IMPORTANCE_HIGH);n.enableVibration(true);n.setSound(Settings.System.DEFAULT_ALARM_ALERT_URI,android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ALARM).build());c.getSystemService(NotificationManager::class.java).createNotificationChannel(n)}
}
object AlarmActions {
 fun finish(c:Context,id:Int,minutes:Int){
  val t=Store.find(c,id)?:return
  if(minutes>0){t.put("at",System.currentTimeMillis()+minutes*60000L);t.put("scheduled",Alarms.schedule(c,t));Store.update(c,t)}
  else {
   t.put("done",true);t.put("completed",true);t.put("scheduled",false);Store.update(c,t);Alarms.cancel(c,id)
   val cloud=t.optString("cloud_id","")
   if(cloud.isNotEmpty())c.getSharedPreferences("pending_done",0).edit().putBoolean(cloud,true).commit()
  }
  c.getSystemService(NotificationManager::class.java).cancel(id)
  c.startService(Intent(c,AlarmSoundService::class.java).setAction("stop").putExtra("id",id))
 }
}
class AlarmReceiver:BroadcastReceiver(){override fun onReceive(c:Context,i:Intent){
 val id=i.getIntExtra("id",-1);val t=Store.find(c,id)?:return
 when(i.action){"done"->{AlarmActions.finish(c,id,0);return};"snooze"->{AlarmActions.finish(c,id,5);return}}
 if(t.optBoolean("done")||!t.optBoolean("alarm",true))return
 try{c.startForegroundService(Intent(c,AlarmSoundService::class.java).putExtra("id",id))}catch(e:Exception){
  Alarms.channel(c);c.getSystemService(NotificationManager::class.java).notify(id,AlarmSoundService.notice(c,id,t,false))
 }
}}
class AlarmSoundService:Service(){
 private val players=mutableMapOf<Int,android.media.MediaPlayer>()
 private val active=linkedSetOf<Int>()
 override fun onBind(i:Intent?) : IBinder?=null
 companion object {
  fun notice(c:Context,id:Int,t:JSONObject,quiet:Boolean):Notification{
   val channel=if(quiet)"alarm_screen_v4" else "alarms"
   val nm=c.getSystemService(NotificationManager::class.java)
   if(quiet){val ch=NotificationChannel(channel,"Alarmes em andamento",NotificationManager.IMPORTANCE_HIGH);ch.setSound(Settings.System.DEFAULT_ALARM_ALERT_URI,android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ALARM).build());ch.enableVibration(true);ch.lockscreenVisibility=Notification.VISIBILITY_PUBLIC;nm.createNotificationChannel(ch)}
   val open=PendingIntent.getActivity(c,id,Intent(c,AlarmScreen::class.java).putExtra("id",id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
   fun action(a:String)=PendingIntent.getBroadcast(c,id,Intent(c,AlarmReceiver::class.java).setAction(a).putExtra("id",id),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
   return Notification.Builder(c,channel).setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle("RemindTask • Alarme").setContentText(t.optString("title")).setCategory(Notification.CATEGORY_ALARM).setVisibility(Notification.VISIBILITY_PUBLIC).setOngoing(true).setAutoCancel(false).setOnlyAlertOnce(true).setContentIntent(open).setFullScreenIntent(open,true).addAction(Notification.Action.Builder(null,"Concluir",action("done")).build()).addAction(Notification.Action.Builder(null,"Adiar 5 min",action("snooze")).build()).build()
  }
 }
 override fun onStartCommand(i:Intent?,flags:Int,startId:Int):Int{
  val id=i?.getIntExtra("id",-1)?:-1
  if(i?.action=="stop"){
   players.remove(id)?.release();active.remove(id)
   if(active.isEmpty()){stopForeground(STOP_FOREGROUND_REMOVE);stopSelf()}else{val next=active.last();Store.find(this,next)?.let{startForeground(next,notice(this,next,it,true))}}
   return START_NOT_STICKY
  }
  val t=Store.find(this,id)?:run{stopSelf();return START_NOT_STICKY}
  active.add(id);startForeground(id,notice(this,id,t,true))
  val nm=getSystemService(NotificationManager::class.java)
  if(Build.VERSION.SDK_INT<34 || nm.canUseFullScreenIntent()){
   try{startActivity(Intent(this,AlarmScreen::class.java).putExtra("id",id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))}catch(_:Exception){}
  }
  if(!players.containsKey(id))try{val p=android.media.MediaPlayer();p.setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ALARM).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build());p.setDataSource(this,Settings.System.DEFAULT_ALARM_ALERT_URI);p.isLooping=true;p.prepare();p.start();players[id]=p}catch(_:Exception){}
  return START_NOT_STICKY
 }
 override fun onDestroy(){players.values.forEach{it.release()};players.clear();super.onDestroy()}
}
class AlarmScreen:Activity(){
 private var alarmId=-1
 override fun onCreate(b:Bundle?){super.onCreate(b);if(Build.VERSION.SDK_INT>=27){setShowWhenLocked(true);setTurnScreenOn(true)}else{window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)};window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);window.decorView.systemUiVisibility=5894;show(intent)}
 override fun onNewIntent(i:Intent){super.onNewIntent(i);setIntent(i);show(i)}
 private fun show(i:Intent){alarmId=i.getIntExtra("id",-1);val t=Store.find(this,alarmId)?:run{finish();return};val panel=LinearLayout(this).apply{orientation=1;gravity=android.view.Gravity.CENTER;setPadding(40,40,40,40);setBackgroundColor(Color.rgb(16,24,39))};setContentView(panel)
 fun label(v:String,size:Float){panel.addView(TextView(this).apply{text=v;textSize=size;setTextColor(Color.WHITE);gravity=android.view.Gravity.CENTER;setPadding(0,20,0,20)})}
 fun button(v:String,color:Int,action:()->Unit){panel.addView(Button(this).apply{text=v;isAllCaps=false;textSize=18f;setTextColor(Color.WHITE);setBackgroundTintList(android.content.res.ColorStateList.valueOf(color));setOnClickListener{action()}},LinearLayout.LayoutParams(-1,-2).apply{topMargin=18})}
 label("RemindTask • Alarme",20f);label(SimpleDateFormat("HH:mm",Locale.getDefault()).format(Date()),48f);label(t.optString("title"),26f);label("Está na hora de realizar sua tarefa",16f)
 button("Concluir tarefa",Color.rgb(21,128,61)){AlarmActions.finish(this,alarmId,0);startActivity(Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP));finish()}
 button("Adiar 5 minutos",Color.rgb(37,99,235)){AlarmActions.finish(this,alarmId,5);finish()}
 button("Escolher outro tempo",Color.rgb(51,65,85)){val mins=intArrayOf(1,5,10,15,30,60);AlertDialog.Builder(this).setTitle("Adiar alarme").setItems(mins.map{"$it minutos"}.toTypedArray()){_,n->AlarmActions.finish(this,alarmId,mins[n]);finish()}.show()}
 }
 @Deprecated("Deprecated in Android") override fun onBackPressed(){}
}
class BootReceiver:BroadcastReceiver(){override fun onReceive(c:Context,i:Intent){val a=Store.read(c);for(j in 0 until a.length())Alarms.schedule(c,a.getJSONObject(j))}}
object Dates {
 fun next(t:JSONObject, after:Long):Long {
  val d=t.optString("task_date","");val time=t.optString("task_time","");if(d.length!=10||time.length<5)return -1
  val start=try{java.time.LocalDate.parse(d)}catch(e:Exception){return -1};val clock=try{java.time.LocalTime.parse(time.take(5))}catch(e:Exception){return -1};val zone=java.time.ZoneId.systemDefault();val today=java.time.Instant.ofEpochMilli(after).atZone(zone).toLocalDate();var day=if(start.isAfter(today))start else today
  val rec=t.optString("recurrence","none");val days=t.optJSONArray("recurrence_days")?:JSONArray()
  for(i in 0..370){val dow=day.dayOfWeek.value%7;val match=when(rec){"daily"->true;"weekly","custom"->if(days.length()==0)day.dayOfWeek==start.dayOfWeek else (0 until days.length()).any{days.optInt(it,-1)==dow};"monthly"->day.dayOfMonth==start.dayOfMonth.coerceAtMost(day.lengthOfMonth());else->day==start};val at=day.atTime(clock).atZone(zone).toInstant().toEpochMilli();if(match&&at>after)return at;if(rec=="none")return -1;day=day.plusDays(1)};return -1
 }
}
class MainActivity:Activity(){
 private val url="https://hvmrawoywqtugmsnxoxo.supabase.co"
 private val key="sb_publishable_VbkdUjJ4ga5Nvu4Sh-cOUQ__H22tIyE"
 private val prefs by lazy{getSharedPreferences("cloud",0)}
 private var token="";private var refresh="";private var rows=JSONArray();private var busy=false;private var filter=0
 private lateinit var root:LinearLayout;private lateinit var status:TextView
 private val handler=Handler(Looper.getMainLooper());private val timer=object:Runnable{override fun run(){if(token.isNotEmpty()&&!busy)sync();handler.postDelayed(this,30000)}}
 private val blue=Color.rgb(37,99,235);private val ink=Color.rgb(24,39,60)
 private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
 private fun text(s:String,size:Float=16f)=TextView(this).apply{text=s;textSize=size;setTextColor(ink);setPadding(0,dp(4),0,dp(4))}
 private fun btn(s:String,action:()->Unit)=Button(this).apply{text=s;isAllCaps=false;setTextColor(blue);setOnClickListener{action()}}
 private fun field(h:String,v:String="")=EditText(this).apply{hint=h;setText(v);textSize=16f;setSingleLine(true)}
 private fun base(){root=LinearLayout(this).apply{orientation=1;setPadding(dp(20),dp(40),dp(20),dp(24));setBackgroundColor(Color.rgb(245,247,252))};setContentView(ScrollView(this).apply{addView(root)});root.addView(text("RemindTask",30f).apply{setTextColor(blue);setTypeface(null,1)});status=text("",13f);root.addView(status)}
 private fun request(path:String,method:String="GET",body:JSONObject?=null,auth:Boolean=true):String {val c=java.net.URL(url+path).openConnection() as java.net.HttpURLConnection;try{c.requestMethod=method;c.connectTimeout=15000;c.readTimeout=15000;c.setRequestProperty("apikey",key);c.setRequestProperty("Content-Type","application/json");c.setRequestProperty("Prefer","return=representation");if(auth)c.setRequestProperty("Authorization","Bearer $token");if(body!=null){c.doOutput=true;c.outputStream.use{it.write(body.toString().toByteArray())}};val code=c.responseCode;val out=(if(code in 200..299)c.inputStream else c.errorStream)?.bufferedReader()?.use{it.readText()}?:"";if(code !in 200..299)throw java.io.IOException("HTTP $code: $out");return out}finally{c.disconnect()}}
 private fun session(j:JSONObject){token=j.getString("access_token");refresh=j.getString("refresh_token");prefs.edit().putString("refresh",refresh).apply()}
 private fun api(path:String,method:String="GET",body:JSONObject?=null):String{try{return request(path,method,body)}catch(e:java.io.IOException){if(!e.message.orEmpty().startsWith("HTTP 401")||refresh.isEmpty())throw e;session(JSONObject(request("/auth/v1/token?grant_type=refresh_token","POST",JSONObject().put("refresh_token",refresh),false)));return request(path,method,body)}}
 private fun work(job:()->Unit,ok:()->Unit={render()}){if(busy)return;busy=true;status.text="Sincronizando…";Thread{try{job();runOnUiThread{busy=false;ok()}}catch(e:Exception){runOnUiThread{busy=false;status.text="Falha: ${e.message}";Toast.makeText(this,"Não foi possível sincronizar",Toast.LENGTH_LONG).show()}}}.start()}
 override fun onCreate(b:Bundle?){super.onCreate(b);Alarms.channel(this);login();refresh=prefs.getString("refresh","")?:"";if(refresh.isNotEmpty())work({session(JSONObject(request("/auth/v1/token?grant_type=refresh_token","POST",JSONObject().put("refresh_token",refresh),false)));load()});if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),1)}
 override fun onResume(){super.onResume();handler.removeCallbacks(timer);handler.postDelayed(timer,1000)}
 override fun onPause(){handler.removeCallbacks(timer);super.onPause()}
 private fun login(){base();root.addView(text("Sua agenda, em qualquer dispositivo",18f));val email=field("E-mail");val pass=field("Senha").apply{inputType=129};root.addView(email);root.addView(pass);root.addView(btn("Entrar"){val e=email.text.toString().trim();val p=pass.text.toString();work({session(JSONObject(request("/auth/v1/token?grant_type=password","POST",JSONObject().put("email",e).put("password",p),false)));load()})})}
 private fun load(){
  val pending=getSharedPreferences("pending_done",0)
  for(cloud in pending.all.keys){api("/rest/v1/tasks?id=eq."+cloud,"PATCH",JSONObject().put("completed",true).put("completed_at",java.time.Instant.now().toString()));pending.edit().remove(cloud).commit()}
  val a=JSONArray(api("/rest/v1/tasks?select=*&order=task_date.asc,task_time.asc"))
  val old=Store.read(this)
  val previous=(0 until old.length()).map{old.getJSONObject(it)}.associateBy{it.getInt("id")}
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
   copy.put("done",t.optBoolean("completed"))
   copy.put("alarm",t.optBoolean("alarm_enabled"))
   val unchanged=prior!=null && fields.all{prior.optString(it)==t.optString(it)}
   val at=if(unchanged && prior!=null && prior.optLong("at",-1)>0) prior.optLong("at") else Dates.next(t,now)
   copy.put("at",at)
   cache.put(copy)
  }
  val ids=(0 until cache.length()).map{cache.getJSONObject(it).getInt("id")}.toSet()
  previous.keys.filter{it !in ids}.forEach{Alarms.cancel(this,it)}
  Store.save(this,cache)
  for(i in 0 until cache.length()){
   val t=cache.getJSONObject(i)
   val id=t.getInt("id")
   val prior=previous[id]
   if(!t.optBoolean("alarm")||t.optBoolean("done")){
    Alarms.cancel(this,id)
   }else if(t.optLong("at")>now){
    val scheduled=if(prior!=null && prior.optBoolean("scheduled") && prior.optLong("at")==t.optLong("at") && fields.all{prior.optString(it)==t.optString(it)}) true else Alarms.schedule(this,t)
    t.put("scheduled",scheduled)
   }else{
    if(prior==null || prior.optLong("at",-1)!=t.optLong("at",-1)) getSystemService(AlarmManager::class.java).cancel(Alarms.pending(this,id))
    t.put("scheduled",false)
   }
  }
  Store.save(this,cache)
  rows=a
 }

 private fun sync(){work({load()})}
 private fun mutate(t:JSONObject?,body:JSONObject?,method:String){work({api("/rest/v1/tasks"+(if(t==null)"" else "?id=eq."+t.getString("id")),method,body);load()})}
 private fun render(){if(token.isEmpty()){login();return};base();status.text="Conectado • ${rows.length()} tarefas";root.addView(btn("+ Nova tarefa"){edit(null)});val tools=LinearLayout(this);tools.addView(btn("Sincronizar"){sync()});tools.addView(btn("Sair"){if(!busy){val a=Store.read(this);for(i in 0 until a.length())Alarms.cancel(this,a.getJSONObject(i).getInt("id"));Store.save(this,JSONArray());prefs.edit().clear().apply();token="";refresh="";rows=JSONArray();login()}});root.addView(tools);if(Build.VERSION.SDK_INT>=31&&!getSystemService(AlarmManager::class.java).canScheduleExactAlarms())root.addView(btn("Permitir alarmes exatos"){startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:$packageName")))});if(Build.VERSION.SDK_INT>=34&&!getSystemService(NotificationManager::class.java).canUseFullScreenIntent())root.addView(btn("Permitir alarmes em tela cheia"){startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,Uri.parse("package:$packageName")))});val tabs=Spinner(this);tabs.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,listOf("Todas as tarefas","Hoje","Próximos 7 dias","Este mês"));tabs.setSelection(filter);root.addView(tabs);tabs.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener{override fun onNothingSelected(p:android.widget.AdapterView<*>?){};override fun onItemSelected(p:android.widget.AdapterView<*>?,v:android.view.View?,pos:Int,id:Long){if(filter!=pos){filter=pos;render()}}};val today=java.time.LocalDate.now();for(i in 0 until rows.length()){val t=rows.getJSONObject(i);val d=try{java.time.LocalDate.parse(t.optString("task_date"))}catch(e:Exception){null};val show=when(filter){1->d==today;2->d!=null&&!d.isBefore(today)&&d.isBefore(today.plusDays(7));3->d!=null&&d.month==today.month&&d.year==today.year;else->true};if(!show)continue;val card=LinearLayout(this).apply{orientation=1;setPadding(dp(14),dp(10),dp(14),dp(10));background=android.graphics.drawable.GradientDrawable().apply{setColor(Color.WHITE);cornerRadius=dp(14).toFloat()}};card.addView(CheckBox(this).apply{text=t.optString("title");textSize=18f;isChecked=t.optBoolean("completed");setOnClickListener{mutate(t,JSONObject().put("completed",isChecked).put("completed_at",if(isChecked)java.time.Instant.now().toString() else JSONObject.NULL),"PATCH")}});card.addView(text((d?.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"))?:"Sem data")+"  •  "+t.optString("task_time","").take(5)+"  •  "+t.optString("priority"),14f));if(!t.isNull("description"))card.addView(text(t.optString("description"),14f));card.addView(text("Recorrência: "+t.optString("recurrence","none"),13f));val local=Store.find(this,t.getString("id").hashCode());val nextAt=local?.optLong("at",-1)?:-1L;val alarmStatus=when{!t.optBoolean("alarm_enabled")->"Alarme desativado";t.optBoolean("completed")->"Tarefa concluída";t.isNull("task_date")||t.isNull("task_time")->"Alarme ativo: falta data ou horário";nextAt<=System.currentTimeMillis()->"Alarme ativo: sem horário futuro";local?.optBoolean("scheduled")==true->"Alarme agendado: "+SimpleDateFormat("dd/MM/yyyy HH:mm",Locale.getDefault()).format(Date(nextAt));else->"Alarme ativo: não agendado (verifique permissões)"};card.addView(text(alarmStatus,13f));val actions=LinearLayout(this);actions.addView(btn("Editar"){edit(t)});actions.addView(btn("Excluir"){AlertDialog.Builder(this).setMessage("Excluir esta tarefa?").setNegativeButton("Cancelar",null).setPositiveButton("Excluir"){_,_->mutate(t,null,"DELETE")}.show()});card.addView(actions);root.addView(card);root.addView(Space(this).apply{minimumHeight=dp(10)})}}
 private fun edit(old:JSONObject?){if(busy)return;val panel=LinearLayout(this).apply{orientation=1;setPadding(dp(20),dp(8),dp(20),dp(8))};val title=field("Título",old?.optString("title")?:"");val desc=field("Descrição",old?.optString("description","")?:"");panel.addView(title);panel.addView(desc);var date=try{java.time.LocalDate.parse(old?.optString("task_date"))}catch(e:Exception){java.time.LocalDate.now()};var time=try{java.time.LocalTime.parse(old?.optString("task_time"))}catch(e:Exception){java.time.LocalTime.now().plusMinutes(5)};val db=btn("Data: $date"){};db.setOnClickListener{DatePickerDialog(this,{_,y,m,d->date=java.time.LocalDate.of(y,m+1,d);db.text="Data: "+date.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"))},date.year,date.monthValue-1,date.dayOfMonth).show()};panel.addView(db);val tb=btn("Horário: ${time.toString().take(5)}"){};tb.setOnClickListener{TimePickerDialog(this,{_,h,m->time=java.time.LocalTime.of(h,m);tb.text="Horário: $time"},time.hour,time.minute,true).show()};panel.addView(tb);fun spinner(label:String,labels:List<String>,selected:Int):Spinner{panel.addView(text(label,14f));return Spinner(this).apply{adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,labels);setSelection(selected.coerceAtLeast(0));panel.addView(this)}};val codes=listOf("none","daily","weekly","monthly");val rec=spinner("Recorrência",listOf("Não repetir","Diária","Semanal / dias escolhidos","Mensal"),codes.indexOf(old?.optString("recurrence")));val checks=listOf("Dom","Seg","Ter","Qua","Qui","Sex","Sáb").mapIndexed{i,n->CheckBox(this).apply{text=n;val a=old?.optJSONArray("recurrence_days");isChecked=a!=null&&(0 until a.length()).any{a.optInt(it)==i};panel.addView(this)}};rec.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener{override fun onNothingSelected(p:android.widget.AdapterView<*>?){};override fun onItemSelected(p:android.widget.AdapterView<*>?,v:android.view.View?,pos:Int,id:Long){checks.forEach{it.visibility=if(pos==2)android.view.View.VISIBLE else android.view.View.GONE}}};val priorities=listOf("low","normal","high");val pr=spinner("Prioridade",listOf("Baixa","Normal","Alta"),priorities.indexOf(old?.optString("priority")?:"normal"));val areas=listOf("personal","work");val ar=spinner("Área",listOf("Pessoal","Profissional"),areas.indexOf(old?.optString("area_type")?:"personal"));val alarm=CheckBox(this).apply{text="Ativar alarme sonoro";isChecked=old?.optBoolean("alarm_enabled")?:true};panel.addView(alarm);val dialog=AlertDialog.Builder(this).setTitle(if(old==null)"Nova tarefa" else "Editar tarefa").setView(ScrollView(this).apply{addView(panel)}).setNegativeButton("Cancelar",null).setPositiveButton("Salvar",null).create();dialog.setOnShowListener{dialog.getButton(-1).setOnClickListener{if(title.text.isBlank()){title.error="Informe o título";return@setOnClickListener};val days=JSONArray();checks.forEachIndexed{i,c->if(c.isChecked)days.put(i)};if(rec.selectedItemPosition==2&&days.length()==0)days.put(date.dayOfWeek.value%7);val body=JSONObject().put("title",title.text.toString()).put("description",desc.text.toString()).put("task_date",date.toString()).put("task_time",time.toString().take(5)+":00").put("recurrence",codes[rec.selectedItemPosition]).put("recurrence_days",if(rec.selectedItemPosition==2)days else JSONArray()).put("priority",priorities[pr.selectedItemPosition]).put("area_type",areas[ar.selectedItemPosition]).put("alarm_enabled",alarm.isChecked);dialog.dismiss();mutate(old,body,if(old==null)"POST" else "PATCH")}};dialog.show()}
}
