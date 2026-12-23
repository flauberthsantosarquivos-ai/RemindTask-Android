package com.remindtask.app

import android.app.*
import android.content.*
import android.os.*
import android.provider.Settings
import android.net.Uri
import android.graphics.Color
import android.widget.*
import org.json.*
import com.google.firebase.messaging.FirebaseMessaging
import com.google.android.gms.tasks.Tasks
import java.util.concurrent.TimeUnit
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
 fun finish(c:Context,id:Int,minutes:Int): Unit = synchronized(SyncLock.lock){
  val t=Store.find(c,id)?:return
  if(id==AlarmPreferences.TEST_ID && minutes<=0){Store.remove(c,id);c.startService(Intent(c,AlarmSoundService::class.java).setAction("stop").putExtra("id",id));return}
  if(minutes>0){if(!t.has("occurrence_date"))t.put("occurrence_date",Occurrences.date(t.optLong("at")));t.put("at",System.currentTimeMillis()+minutes*60000L);t.put("scheduled",Alarms.schedule(c,t));Store.update(c,t)}
  else if(Occurrences.recurring(t)) {
   val cloud=t.optString("cloud_id");val day=t.optString("occurrence_date",Occurrences.date(t.optLong("at")))
   val payload=Occurrences.payload(cloud,day,true)
   c.getSharedPreferences("pending_occurrences",0).edit().putString("$cloud/$day",payload.toString()).commit()
   val states=t.optJSONObject("occurrences")?:JSONObject();states.put(day,payload);t.put("occurrences",states)
   Alarms.cancel(c,id);val next=Dates.next(t,System.currentTimeMillis());t.put("at",next).put("occurrence_date",if(next>0)Occurrences.date(next) else "").put("done",false);t.put("scheduled",Alarms.schedule(c,t));Store.update(c,t);SyncJobs.enqueue(c)
  } else {
   t.put("done",true);t.put("completed",true);t.put("scheduled",false);Store.update(c,t);Alarms.cancel(c,id)
   val cloud=t.optString("cloud_id","")
   if(cloud.isNotEmpty())c.getSharedPreferences("pending_done",0).edit().putBoolean(cloud,true).commit();SyncJobs.enqueue(c)
  }
  c.getSystemService(NotificationManager::class.java).cancel(id)
  c.startService(Intent(c,AlarmSoundService::class.java).setAction("stop").putExtra("id",id))
 }
}
class AlarmReceiver:BroadcastReceiver(){override fun onReceive(c:Context,i:Intent){
 val id=i.getIntExtra("id",-1);val t=Store.find(c,id)?:return
 when(i.action){"done"->{AlarmActions.finish(c,id,0);return};"snooze"->{AlarmActions.finish(c,id,AlarmPreferences.delay(c));return}}
 if(t.optBoolean("done")||!t.optBoolean("alarm",true))return
 try{c.startForegroundService(Intent(c,AlarmSoundService::class.java).putExtra("id",id))}catch(e:Exception){
  Alarms.channel(c);c.getSystemService(NotificationManager::class.java).notify(id,AlarmSoundService.notice(c,id,t,false))
 }
}}
class BootReceiver:BroadcastReceiver(){override fun onReceive(c:Context,i:Intent){val a=Store.read(c);for(j in 0 until a.length())Alarms.schedule(c,a.getJSONObject(j));SyncJobs.enqueue(c)}}
object Occurrences {
 fun recurring(t:JSONObject)=t.optString("recurrence") in listOf("daily","weekly","custom","monthly")
 fun date(at:Long)=java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
 fun state(t:JSONObject,d:String)=t.optJSONObject("occurrences")?.optJSONObject(d)
 fun done(t:JSONObject,d:String)=if(recurring(t)) state(t,d)?.optBoolean("completed")==true else t.optBoolean("completed")
 fun excluded(t:JSONObject,d:String)=state(t,d)?.optBoolean("excluded")==true
 fun blocked(t:JSONObject,d:String)=done(t,d)||excluded(t,d)
 fun payload(id:String,d:String,done:Boolean,excluded:Boolean=false)=JSONObject().put("task_id",id).put("occurrence_date",d).put("completed",done).put("excluded",excluded).put("completed_at",if(done)java.time.Instant.now().toString() else JSONObject.NULL)
}
object Dates {
 fun next(t:JSONObject, after:Long):Long {
  val d=t.optString("task_date","");val time=t.optString("task_time","");if(d.length!=10||time.length<5)return -1
  val start=try{java.time.LocalDate.parse(d)}catch(e:Exception){return -1};val clock=try{java.time.LocalTime.parse(time.take(5))}catch(e:Exception){return -1};val zone=java.time.ZoneId.systemDefault();val today=java.time.Instant.ofEpochMilli(after).atZone(zone).toLocalDate();var day=if(start.isAfter(today))start else today
  val rec=t.optString("recurrence","none");val days=t.optJSONArray("recurrence_days")?:JSONArray()
  for(i in 0..370){val dow=day.dayOfWeek.value%7;val match=when(rec){"daily"->true;"weekly","custom"->if(days.length()==0)day.dayOfWeek==start.dayOfWeek else (0 until days.length()).any{days.optInt(it,-1)==dow};"monthly"->day.dayOfMonth==start.dayOfMonth.coerceAtMost(day.lengthOfMonth());else->day==start};val at=day.atTime(clock).atZone(zone).toInstant().toEpochMilli();if(match&&at>after&&!Occurrences.blocked(t,day.toString()))return at;if(rec=="none")return -1;day=day.plusDays(1)};return -1
 }
}
class MainActivity:Activity(){
 private val prefs by lazy{getSharedPreferences("cloud",0)}
 private lateinit var cloud:CloudSession 
 private val token get()=cloud.token
 private var pushStatus="Aguardando registro";private var registeredPushToken="";private var rows=JSONArray();private var busy=false;private var filter=0
 private lateinit var root:LinearLayout;private lateinit var status:TextView
 private val handler=Handler(Looper.getMainLooper());private val timer=object:Runnable{override fun run(){if(token.isNotEmpty()&&!busy)sync();handler.postDelayed(this,30000)}}
 private val appearance by lazy { getSharedPreferences("appearance",0) }
 private val profile get()=appearance.getInt("profile",0)
 private val dark get()=when(appearance.getInt("theme",0)){1->true;2->(resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK)==android.content.res.Configuration.UI_MODE_NIGHT_YES;3->false;else->profile==4}
 private val blue get()=appearance.getInt("accent",if(profile==1)0xff795548.toInt() else if(profile==2)0xff047857.toInt() else if(profile==4)0xff475569.toInt() else 0xff2563eb.toInt())
 private val ink get()=if(dark)0xfff1f5f9.toInt() else 0xff18273c.toInt()
 private val surface get()=if(dark)0xff263449.toInt() else if(profile==1)0xfffffaf0.toInt() else Color.WHITE
 private val canvasColor get()=if(dark)0xff101827.toInt() else if(profile==1)0xfff7efdc.toInt() else 0xfff5f7fc.toInt()
 private val cardColor get()=if(profile==2||profile==3||profile==5) (surface and 0x00ffffff) or ((appearance.getInt("opacity",95)*255/100) shl 24) else surface
 private val detailed get()=appearance.getBoolean("detail",false)
 private val fontScale get()=when(appearance.getInt("font",1)){0->0.9f;2->1.15f;else->1f}
 private fun backdrop():android.graphics.drawable.Drawable {
  if(profile==3){val f=java.io.File(filesDir,"agenda_photo.jpg");if(f.exists()){val bitmap=android.graphics.BitmapFactory.decodeFile(f.path);if(bitmap!=null)return android.graphics.drawable.LayerDrawable(arrayOf(android.graphics.drawable.BitmapDrawable(resources,bitmap).apply{gravity=android.view.Gravity.FILL},android.graphics.drawable.ColorDrawable(Color.argb(appearance.getInt("shade",35)*255/100,0,0,0))))}}
  if(profile==1||profile==2){return object:android.graphics.drawable.Drawable(){val p=android.graphics.Paint(3);override fun draw(c:android.graphics.Canvas){val b=bounds;val w=b.width().toFloat();val h=b.height().toFloat();c.save();c.translate(b.left.toFloat(),b.top.toFloat());c.drawColor(canvasColor);if(profile==1){p.color=if(dark)0xff39465a.toInt() else 0xffd8cdb8.toInt();p.strokeWidth=dp(1).toFloat();var y=0f;while(y<h){c.drawLine(0f,y,w,y,p);y+=dp(28)};p.color=0xffc98d8d.toInt();c.drawLine(dp(25).toFloat(),0f,dp(25).toFloat(),h,p)}else{p.shader=android.graphics.LinearGradient(0f,0f,0f,h,intArrayOf(0xffb9dff2.toInt(),0xfff0e9c9.toInt(),0xff739b83.toInt()),null,android.graphics.Shader.TileMode.CLAMP);c.drawRect(0f,0f,w,h,p);p.shader=null;for(i in 0..2){p.color=intArrayOf(0xff9ab7aa.toInt(),0xff668e82.toInt(),0xff38695e.toInt())[i];val path=android.graphics.Path();path.moveTo(0f,h*(0.60f+i*0.12f));path.lineTo(w*0.28f,h*(0.30f+i*0.15f));path.lineTo(w*0.65f,h*(0.56f+i*0.10f));path.lineTo(w,h*(0.35f+i*0.15f));path.lineTo(w,h);path.lineTo(0f,h);path.close();c.drawPath(path,p)};p.color=Color.argb(if(dark)140 else 35,0,0,0);c.drawRect(0f,0f,w,h,p)};c.restore()};override fun setAlpha(a:Int){};override fun setColorFilter(f:android.graphics.ColorFilter?){};override fun getOpacity()=android.graphics.PixelFormat.TRANSLUCENT}}
  if(profile==5)return android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,if(dark)intArrayOf(0xff252044.toInt(),0xff16384a.toInt()) else intArrayOf(0xffe5d9fa.toInt(),0xffcce9f4.toInt(),0xffffe3d5.toInt()))
  return android.graphics.drawable.ColorDrawable(canvasColor)
 }
 private fun choosePhoto(){startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{addCategory(Intent.CATEGORY_OPENABLE);type="image/*"},320)}
 override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){super.onActivityResult(requestCode,resultCode,data);if(requestCode!=320||resultCode!=RESULT_OK)return;val uri=data?.data?:return;try{val options=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true};contentResolver.openInputStream(uri)?.use{android.graphics.BitmapFactory.decodeStream(it,null,options)};var sample=1;while(maxOf(options.outWidth,options.outHeight)/sample>1600)sample*=2;val bitmap=contentResolver.openInputStream(uri)?.use{android.graphics.BitmapFactory.decodeStream(it,null,android.graphics.BitmapFactory.Options().apply{inSampleSize=sample})}?:error("Imagem inválida");val tmp=java.io.File(filesDir,"agenda_photo.tmp");tmp.outputStream().use{check(bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG,90,it))};check(tmp.renameTo(java.io.File(filesDir,"agenda_photo.jpg")));appearance.edit().putInt("profile",3).apply();render()}catch(e:Exception){Toast.makeText(this,"Não foi possível abrir a foto",Toast.LENGTH_LONG).show()}}
 private fun appearanceSettings(){
  fun choice(label:String,key:String,items:Array<String>,default:Int=0,after:(Int)->Unit={}){root.addView(btn(label+": "+items[appearance.getInt(key,default).coerceIn(items.indices)]){AlertDialog.Builder(this).setTitle(label).setSingleChoiceItems(items,appearance.getInt(key,default)){d,i->appearance.edit().putInt(key,i).apply();after(i);d.dismiss();render()}.setNegativeButton("Cancelar",null).show()})}
  fun toggle(label:String,key:String,default:Boolean){root.addView(Switch(this).apply{text=label;setTextColor(ink);isChecked=appearance.getBoolean(key,default);setOnCheckedChangeListener{_,v->appearance.edit().putBoolean(key,v).apply();render()}})}
  fun range(label:String,key:String,default:Int,min:Int){root.addView(text(label,14f));root.addView(SeekBar(this).apply{max=100-min;progress=appearance.getInt(key,default)-min;setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{override fun onStartTrackingTouch(s:SeekBar){};override fun onProgressChanged(s:SeekBar,p:Int,u:Boolean){};override fun onStopTrackingTouch(s:SeekBar){appearance.edit().putInt(key,s.progress+min).apply();render()}})})}
  root.addView(heading("Aparência"));choice("Perfil visual","profile",arrayOf("Moderno","Caderno","Paisagem","Foto personalizada","Executivo","Degradê"));root.addView(btn("Escolher foto da galeria"){choosePhoto()});choice("Tema","theme",arrayOf("Padrão do perfil","Escuro","Sistema","Claro"));root.addView(btn("Cor principal"){val colors=intArrayOf(0xff2563eb.toInt(),0xff047857.toInt(),0xff7c3aed.toInt(),0xffbe185d.toInt(),0xffc2410c.toInt(),0xff475569.toInt());AlertDialog.Builder(this).setTitle("Cor principal").setItems(arrayOf("Azul","Verde","Roxo","Rosa","Laranja","Grafite","Padrão do perfil")){_,i->if(i==6)appearance.edit().remove("accent").apply() else appearance.edit().putInt("accent",colors[i]).apply();render()}.show()});choice("Visualização inicial","mode",arrayOf("Diária","Semanal","Mensal"),1){agendaMode=it};choice("Fonte","font",arrayOf("Pequena","Normal","Grande"),1);choice("Primeiro dia da semana","first",arrayOf("Segunda-feira","Domingo"));toggle("Cartões detalhados","detail",false);toggle("Mostrar resumo","summary",true);toggle("Mostrar concluídas","show_done",true);range("Opacidade dos cartões","opacity",95,80);range("Escurecimento da foto","shade",35,0);root.addView(btn("Restaurar aparência padrão"){appearance.edit().clear().apply();agendaMode=1;render()})
 }
 private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
 private fun rounded(color:Int,r:Int=16)=android.graphics.drawable.GradientDrawable().apply{setColor(color);cornerRadius=dp(r).toFloat()}
 private fun text(s:String,size:Float=16f)=TextView(this).apply{text=s;textSize=size*fontScale;setTextColor(ink);setPadding(0,dp(4),0,dp(4))}
 private fun btn(s:String,action:()->Unit)=Button(this).apply{text=s;isAllCaps=false;textSize=14f;setTextColor(blue);background=rounded(surface,12);minHeight=dp(44);setPadding(dp(12),dp(8),dp(12),dp(8));setOnClickListener{action()};layoutParams=LinearLayout.LayoutParams(-2,-2).apply{setMargins(dp(3),dp(4),dp(3),dp(4))}}
 private fun field(h:String,v:String="")=EditText(this).apply{hint=h;setText(v);textSize=16f;setSingleLine(true);setPadding(dp(12),dp(12),dp(12),dp(12));setTextColor(ink);setHintTextColor(muted);background=rounded(surface,12)}
 private fun base(){
  window.statusBarColor=canvasColor;window.navigationBarColor=canvasColor;window.decorView.systemUiVisibility=if(dark)0 else android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
  root=LinearLayout(this).apply{orientation=1;setPadding(dp(18),dp(16),dp(18),dp(24));background=backdrop()}
  val scroll=ScrollView(this).apply{isFillViewport=true;addView(root)};setContentView(scroll)
  if(Build.VERSION.SDK_INT>=35)scroll.setOnApplyWindowInsetsListener{v,i->val bars=i.getInsets(android.view.WindowInsets.Type.systemBars());v.setPadding(bars.left,bars.top,bars.right,bars.bottom);i}
  val header=LinearLayout(this).apply{gravity=android.view.Gravity.CENTER_VERTICAL};header.addView(ImageView(this).apply{setImageResource(R.drawable.ic_remindtask);layoutParams=LinearLayout.LayoutParams(dp(48),dp(48))});val brand=LinearLayout(this).apply{orientation=1;setPadding(dp(12),0,0,0)};brand.addView(text("RemindTask",26f).apply{setTypeface(null,1)});brand.addView(text("Organize seu dia",13f));header.addView(brand);root.addView(header);status=text("",12f).apply{setTextColor(ink)};root.addView(status)
 }
 private fun request(path:String,method:String="GET",body:JSONObject?=null,auth:Boolean=true)=cloud.request(path,method,body,auth)
 private fun session(j:JSONObject)=cloud.session(j)
 private fun api(path:String,method:String="GET",body:JSONObject?=null)=cloud.api(path,method,body)
 private fun work(job:()->Unit,ok:()->Unit={render()}){if(busy)return;busy=true;status.text="Sincronizando…";Thread{try{synchronized(SyncLock.lock){cloud=CloudSession(this);job()};runOnUiThread{busy=false;ok()}}catch(e:Exception){runOnUiThread{busy=false;status.text="Falha: ${e.message}";Toast.makeText(this,"Não foi possível sincronizar",Toast.LENGTH_LONG).show()}}}.start()}
 override fun onCreate(b:Bundle?){super.onCreate(b);agendaMode=appearance.getInt("mode",1);cloud=CloudSession(this);Alarms.channel(this);login();if(cloud.refresh.isNotEmpty())work({cloud.restore();load();SyncJobs.periodic(this)});if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),1)}
 override fun onResume(){super.onResume();handler.removeCallbacks(timer);handler.postDelayed(timer,1000)}
 override fun onPause(){handler.removeCallbacks(timer);super.onPause()}
 private fun login(){base();root.addView(text("Sua agenda, em qualquer dispositivo",18f));val email=field("E-mail");val pass=field("Senha").apply{inputType=129};root.addView(email);root.addView(pass);root.addView(btn("Entrar"){val e=email.text.toString().trim();val p=pass.text.toString();work({session(JSONObject(request("/auth/v1/token?grant_type=password","POST",JSONObject().put("email",e).put("password",p),false)));load();SyncJobs.periodic(this)})})}
 private fun registerDevice(){
  try {
   val fcm=Tasks.await(FirebaseMessaging.getInstance().token,15,TimeUnit.SECONDS)
   if(fcm!=registeredPushToken){
    api("/rest/v1/device_tokens?on_conflict=token","POST",JSONObject().put("token",fcm).put("platform","android").put("device_name",Build.MODEL).put("active",true).put("updated_at",java.time.Instant.now().toString()))
    registeredPushToken=fcm
   }
   pushStatus="Celular registrado no Firebase"
  } catch(e:Exception){pushStatus="Registro Firebase pendente (tente sincronizar)";android.util.Log.w("RemindTask","Registro FCM falhou: "+e.javaClass.simpleName)}
 }
 private fun logout(){
  work({
   val fcm=registeredPushToken.ifEmpty{Tasks.await(FirebaseMessaging.getInstance().token,15,TimeUnit.SECONDS)}
   val encoded=java.net.URLEncoder.encode(fcm,"UTF-8")
   api("/rest/v1/device_tokens?token=eq."+encoded,"DELETE")
   val a=Store.read(this);for(i in 0 until a.length())Alarms.cancel(this,a.getJSONObject(i).getInt("id"))
   Store.save(this,JSONArray());prefs.edit().clear().commit();getSharedPreferences("pending_done",0).edit().clear().commit();getSharedPreferences("pending_occurrences",0).edit().clear().commit();cloud=CloudSession(this);SyncJobs.cancel(this);registeredPushToken="";pushStatus="Aguardando registro";rows=JSONArray()
  },{login()})
 }
 private fun load(){ rows=cloud.load(); registerDevice() }

 private fun sync(){work({load()},{if(page==3)status.text="Conectado · ${rows.length()} tarefas · $pushStatus" else render()})}
 private fun mutate(t:JSONObject?,body:JSONObject?,method:String){work({api("/rest/v1/tasks"+(if(t==null)"" else "?id=eq."+t.getString("id")),method,body);load()})}
 private var page=0
 private var selectedDay=java.time.LocalDate.now()
 private var agendaMode=1
 private val monthly get()=agendaMode==2
 private val muted get()=if(dark)0xffcbd5e1.toInt() else 0xff64748b.toInt()
 private fun dayOf(t:JSONObject)=runCatching{java.time.LocalDate.parse(t.optString("task_date"))}.getOrNull()
 private fun occurs(t:JSONObject,d:java.time.LocalDate):Boolean {
  val start=dayOf(t)?:return false
  if(d.isBefore(start))return false
  val days=t.optJSONArray("recurrence_days")?:JSONArray()
  return when(t.optString("recurrence","none")){"daily"->true;"weekly","custom"->if(days.length()==0)d.dayOfWeek==start.dayOfWeek else (0 until days.length()).any{days.optInt(it,-1)==d.dayOfWeek.value%7};"monthly"->d.dayOfMonth==start.dayOfMonth.coerceAtMost(d.lengthOfMonth());else->d==start}
 }
 private fun heading(s:String)=text(s,18f).apply{setTypeface(null,1)}
 private fun weighted(row:LinearLayout,v:android.view.View){row.addView(v,LinearLayout.LayoutParams(0,-2,1f))}
 private fun calendar(){
  val controls=LinearLayout(this).apply{gravity=android.view.Gravity.CENTER_VERTICAL}
  controls.addView(btn("‹"){selectedDay=if(monthly)selectedDay.minusMonths(1) else if(agendaMode==0)selectedDay.minusDays(1) else selectedDay.minusWeeks(1);render()})
  weighted(controls,text(selectedDay.format(java.time.format.DateTimeFormatter.ofPattern("MMMM yyyy",Locale("pt","BR"))),16f).apply{gravity=17})
  controls.addView(btn("›"){selectedDay=if(monthly)selectedDay.plusMonths(1) else if(agendaMode==0)selectedDay.plusDays(1) else selectedDay.plusWeeks(1);render()});root.addView(controls)
  if(agendaMode==0)return
  val first=if(appearance.getInt("first",0)==1)0 else 1
  val origin=if(monthly)selectedDay.withDayOfMonth(1) else selectedDay
  val start=origin.minusDays(((origin.dayOfWeek.value-first+7)%7).toLong())
  for(w in 0 until (if(monthly)6 else 1)){val line=LinearLayout(this);for(i in 0..6){val d=start.plusDays((w*7+i).toLong());val cell=TextView(this).apply{text=listOf("DOM","SEG","TER","QUA","QUI","SEX","SÁB")[d.dayOfWeek.value%7]+"\n"+d.dayOfMonth;gravity=17;textSize=12f;setTextColor(if(d==selectedDay)Color.WHITE else if(monthly&&d.month!=selectedDay.month)muted else ink);background=rounded(if(d==selectedDay)blue else cardColor,10);setPadding(0,dp(8),0,dp(8));setOnClickListener{selectedDay=d;render()}};line.addView(cell,LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(2),dp(2),dp(2),dp(2))})};root.addView(line)}
 }
 private fun occurrenceChange(t:JSONObject,d:String,done:Boolean,excluded:Boolean=false){work({cloud.writeOccurrence(Occurrences.payload(t.getString("id"),d,done,excluded));load()})}
 private fun taskCard(t:JSONObject){
  val day=if(page==2)Store.find(this,t.getString("id").hashCode())?.optString("occurrence_date")?.takeIf{it.isNotBlank()}?:selectedDay.toString() else selectedDay.toString()
  val recurring=Occurrences.recurring(t);val valid=!recurring||runCatching{occurs(t,java.time.LocalDate.parse(day))}.getOrDefault(false)
  val done=Occurrences.done(t,day);val color=when{done->Color.rgb(22,163,74);t.optString("priority") in listOf("urgente","urgent")->Color.rgb(220,38,38);t.optString("priority") in listOf("alta","high")->Color.rgb(217,119,6);else->blue}
  val card=LinearLayout(this).apply{gravity=android.view.Gravity.CENTER_VERTICAL;background=rounded(cardColor,14);setPadding(dp(8),dp(if(detailed)14 else 6),dp(8),dp(if(detailed)14 else 6))}
  card.addView(android.view.View(this).apply{background=rounded(color,4)},LinearLayout.LayoutParams(dp(4),dp(58)))
  val check=CheckBox(this).apply{buttonTintList=android.content.res.ColorStateList.valueOf(color);isChecked=done;contentDescription="Concluir "+t.optString("title");isEnabled=valid&&!busy;setOnClickListener{val value=isChecked;isChecked=done;if(recurring)occurrenceChange(t,day,value) else mutate(t,JSONObject().put("completed",value).put("completed_at",if(value)java.time.Instant.now().toString() else JSONObject.NULL),"PATCH")}};card.addView(check)
  val body=LinearLayout(this).apply{orientation=1};body.addView(text(t.optString("title"),15f).apply{setTypeface(null,1);if(done)paintFlags=paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG});val rec=when(t.optString("recurrence")){"daily"->"Diária";"weekly"->"Semanal";"custom"->"Personalizada";"monthly"->"Mensal";else->"Única"};body.addView(text(listOf(t.optString("task_time","").take(5),rec,if(t.optBoolean("alarm_enabled"))"🔔" else "").filter{it.isNotBlank()}.joinToString(" · "),12f).apply{setTextColor(muted)});if(detailed&&t.optString("description").isNotBlank()&&!t.isNull("description"))body.addView(text(t.optString("description"),13f));if(page==2||filter==1)body.addView(text(dayOf(t)?.toString()?:"Sem data",12f));weighted(card,body)
  val menu=btn("⋮"){};menu.contentDescription="Opções da tarefa";menu.setOnClickListener{PopupMenu(this,menu).apply{getMenu().add("Editar");if(recurring&&valid)getMenu().add("Excluir somente $day");if(recurring&&t.optBoolean("completed"))getMenu().add("Reativar série antiga");getMenu().add("Excluir série / tarefa");setOnMenuItemClickListener{item->if(item.title=="Editar")edit(t) else if(item.title=="Reativar série antiga")mutate(t,JSONObject().put("completed",false).put("completed_at",JSONObject.NULL),"PATCH") else if(item.title.toString().startsWith("Excluir somente"))AlertDialog.Builder(this@MainActivity).setMessage("Excluir apenas a ocorrência de $day?").setNegativeButton("Cancelar",null).setPositiveButton("Excluir"){_,_->occurrenceChange(t,day,false,true)}.show() else AlertDialog.Builder(this@MainActivity).setMessage("Excluir esta tarefa e todas as suas recorrências?").setNegativeButton("Cancelar",null).setPositiveButton("Excluir"){_,_->mutate(t,null,"DELETE")}.show();true};show()}};card.addView(menu);root.addView(card,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})
 }
 private fun render(){
  if(token.isEmpty()){login();return}
  val oldScroll=if(::root.isInitialized&&page==3)(root.parent as? ScrollView)?.scrollY?:0 else 0
  base();status.text="Conectado · ${rows.length()} tarefas · $pushStatus"
  val scroll=root.parent as ScrollView;val frame=LinearLayout(this).apply{orientation=1;setBackgroundColor(canvasColor)};setContentView(frame);frame.addView(scroll,LinearLayout.LayoutParams(-1,0,1f));scroll.setOnApplyWindowInsetsListener(null)
  if(Build.VERSION.SDK_INT>=35)frame.setOnApplyWindowInsetsListener{v,i->val bars=i.getInsets(android.view.WindowInsets.Type.systemBars());v.setPadding(bars.left,bars.top,bars.right,bars.bottom);i}
  val all=(0 until rows.length()).map{rows.getJSONObject(it)}
  if(page<=1){
   val today=all.filter{occurs(it,java.time.LocalDate.now())&&!Occurrences.excluded(it,java.time.LocalDate.now().toString())};val done=today.count{Occurrences.done(it,java.time.LocalDate.now().toString())}
   if(page==0&&appearance.getBoolean("summary",true)){val summary=LinearLayout(this).apply{orientation=1;background=rounded(blue,16);setPadding(dp(14),dp(10),dp(14),dp(10))};summary.addView(text("Minha agenda · Hoje",16f).apply{setTextColor(Color.WHITE)});summary.addView(text("${today.size} tarefas   ·   $done concluídas   ·   ${today.size-done} pendentes",14f).apply{setTextColor(Color.WHITE)});root.addView(summary)}
   val tools=LinearLayout(this);weighted(tools,btn("Hoje"){selectedDay=java.time.LocalDate.now();filter=0;render()});weighted(tools,btn(if(filter==1)"Por data" else "Todas"){filter=if(filter==1)0 else 1;render()});root.addView(tools);val modes=LinearLayout(this);listOf("Dia","Semana","Mês").forEachIndexed{i,label->weighted(modes,btn(label){agendaMode=i;filter=0;render()}.apply{if(agendaMode==i){background=rounded(blue,12);setTextColor(Color.WHITE)}})};root.addView(modes);calendar();root.addView(heading(if(filter==1)"Todas as tarefas" else "Tarefas de "+selectedDay.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM"))));val list=all.filter{(filter==1||occurs(it,selectedDay))&&!Occurrences.excluded(it,selectedDay.toString())&&(appearance.getBoolean("show_done",true)||!Occurrences.done(it,selectedDay.toString()))};if(list.isEmpty())root.addView(text("Nenhuma tarefa nesta data",14f));list.sortedBy{it.optString("task_time")}.forEach{taskCard(it)}
  }else if(page==2){root.addView(heading("Alarmes"));root.addView(btn("Configurações do alarme"){startActivity(Intent(this,AlarmSettings::class.java))});all.filter{it.optBoolean("alarm_enabled")}.forEach{t->taskCard(t);val local=Store.find(this,t.getString("id").hashCode());val at=local?.optLong("at",-1)?:-1L;root.addView(text(if(local?.optBoolean("scheduled")==true&&at>System.currentTimeMillis())"Agendado: "+SimpleDateFormat("dd/MM HH:mm",Locale.getDefault()).format(Date(at)) else "Sem alarme futuro confirmado",12f))}}
  else{root.addView(heading("Ajustes"));appearanceSettings();root.addView(btn("Sincronizar agora"){sync()});root.addView(btn("Configurações do alarme"){startActivity(Intent(this,AlarmSettings::class.java))});if(!Settings.canDrawOverlays(this))root.addView(btn("Permitir tela cheia sobre outros aplicativos"){startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:$packageName")))});if(Build.VERSION.SDK_INT>=31&&!getSystemService(AlarmManager::class.java).canScheduleExactAlarms())root.addView(btn("Permitir alarmes exatos"){startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:$packageName")))});if(Build.VERSION.SDK_INT>=34&&!getSystemService(NotificationManager::class.java).canUseFullScreenIntent())root.addView(btn("Permitir alarmes em tela cheia"){startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,Uri.parse("package:$packageName")))});root.addView(btn("Sair"){if(!busy)logout()})}
  if(page<=1)frame.addView(btn("＋ Nova tarefa"){edit(null)}.apply{background=rounded(blue,16);setTextColor(Color.WHITE)},LinearLayout.LayoutParams(-1,dp(46)).apply{setMargins(dp(16),dp(4),dp(16),dp(4))})
  val nav=LinearLayout(this).apply{setBackgroundColor(surface);setPadding(dp(4),dp(4),dp(4),dp(4))};listOf("⌂\nInício","▦\nAgenda","◷\nAlarmes","⚙\nAjustes").forEachIndexed{i,label->weighted(nav,TextView(this).apply{text=label;gravity=17;textSize=14f;setTextColor(if(page==i)blue else muted);setPadding(0,dp(8),0,dp(8));setOnClickListener{page=i;filter=0;render()}})};frame.addView(nav);if(page==3)scroll.post{scroll.scrollTo(0,oldScroll)}
 }
 private fun edit(old:JSONObject?){if(busy)return;val panel=LinearLayout(this).apply{orientation=1;setBackgroundColor(surface);setPadding(dp(20),dp(8),dp(20),dp(8))};val title=field("Título",old?.optString("title")?:"");val desc=field("Descrição",old?.optString("description","")?:"");panel.addView(title);panel.addView(desc);var date=try{java.time.LocalDate.parse(old?.optString("task_date"))}catch(e:Exception){java.time.LocalDate.now()};var time=try{java.time.LocalTime.parse(old?.optString("task_time"))}catch(e:Exception){java.time.LocalTime.now().plusMinutes(5)};val db=btn("Data: $date"){};db.setOnClickListener{DatePickerDialog(this,{_,y,m,d->date=java.time.LocalDate.of(y,m+1,d);db.text="Data: "+date.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"))},date.year,date.monthValue-1,date.dayOfMonth).show()};panel.addView(db);val tb=btn("Horário: ${time.toString().take(5)}"){};tb.setOnClickListener{TimePickerDialog(this,{_,h,m->time=java.time.LocalTime.of(h,m);tb.text="Horário: $time"},time.hour,time.minute,true).show()};panel.addView(tb);fun spinner(label:String,labels:List<String>,selected:Int):Spinner{panel.addView(text(label,14f));return Spinner(this).apply{adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,labels);setSelection(selected.coerceAtLeast(0));panel.addView(this)}};val codes=listOf("none","daily","weekly","monthly");val rec=spinner("Recorrência",listOf("Não repetir","Diária","Semanal / dias escolhidos","Mensal"),codes.indexOf(old?.optString("recurrence")));val checks=listOf("Dom","Seg","Ter","Qua","Qui","Sex","Sáb").mapIndexed{i,n->CheckBox(this).apply{setTextColor(ink);text=n;val a=old?.optJSONArray("recurrence_days");isChecked=a!=null&&(0 until a.length()).any{a.optInt(it)==i};panel.addView(this)}};rec.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener{override fun onNothingSelected(p:android.widget.AdapterView<*>?){};override fun onItemSelected(p:android.widget.AdapterView<*>?,v:android.view.View?,pos:Int,id:Long){checks.forEach{it.visibility=if(pos==2)android.view.View.VISIBLE else android.view.View.GONE}}};val priorities=listOf("low","normal","high");val pr=spinner("Prioridade",listOf("Baixa","Normal","Alta"),priorities.indexOf(old?.optString("priority")?:"normal"));val areas=listOf("personal","work");val ar=spinner("Área",listOf("Pessoal","Profissional"),areas.indexOf(old?.optString("area_type")?:"personal"));val alarm=CheckBox(this).apply{setTextColor(ink);text="Ativar alarme sonoro";isChecked=old?.optBoolean("alarm_enabled")?:true};panel.addView(alarm);val dialog=AlertDialog.Builder(this).setTitle(if(old==null)"Nova tarefa" else "Editar tarefa").setView(ScrollView(this).apply{addView(panel)}).setNegativeButton("Cancelar",null).setPositiveButton("Salvar",null).create();dialog.setOnShowListener{dialog.getButton(-1).setOnClickListener{if(title.text.isBlank()){title.error="Informe o título";return@setOnClickListener};val days=JSONArray();checks.forEachIndexed{i,c->if(c.isChecked)days.put(i)};if(rec.selectedItemPosition==2&&days.length()==0)days.put(date.dayOfWeek.value%7);val body=JSONObject().put("title",title.text.toString()).put("description",desc.text.toString()).put("task_date",date.toString()).put("task_time",time.toString().take(5)+":00").put("recurrence",codes[rec.selectedItemPosition]).put("recurrence_days",if(rec.selectedItemPosition==2)days else JSONArray()).put("priority",priorities[pr.selectedItemPosition]).put("area_type",areas[ar.selectedItemPosition]).put("alarm_enabled",alarm.isChecked);dialog.dismiss();mutate(old,body,if(old==null)"POST" else "PATCH")}};dialog.show()}
}