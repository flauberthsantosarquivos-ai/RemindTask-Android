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
 fun schedule(c:Context,t:JSONObject):Boolean { val m=c.getSystemService(AlarmManager::class.java); val at=t.getLong("at"); if(t.optBoolean("done")||at<=System.currentTimeMillis())return false; if(Build.VERSION.SDK_INT>=31&&!m.canScheduleExactAlarms())return false; return try {m.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,pending(c,t.getInt("id")));true}catch(e:SecurityException){false} }
 fun cancel(c:Context,id:Int){c.getSystemService(AlarmManager::class.java).cancel(pending(c,id));c.getSystemService(NotificationManager::class.java).cancel(id)}
 fun channel(c:Context){val n=NotificationChannel("alarms","Alarmes de tarefas",NotificationManager.IMPORTANCE_HIGH);n.enableVibration(true);n.setSound(Settings.System.DEFAULT_ALARM_ALERT_URI,android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ALARM).build());c.getSystemService(NotificationManager::class.java).createNotificationChannel(n)}
}
class AlarmReceiver:BroadcastReceiver(){override fun onReceive(c:Context,i:Intent){val id=i.getIntExtra("id",-1);val t=Store.find(c,id)?:return;if(t.optBoolean("done"))return
 when(i.action){"done"->{t.put("done",true);Store.update(c,t);Alarms.cancel(c,id);return};"snooze"->{t.put("at",System.currentTimeMillis()+300000);Store.update(c,t);Alarms.cancel(c,id);Alarms.schedule(c,t);return}}
 Alarms.channel(c)
 fun action(s:String)=PendingIntent.getBroadcast(c,id,Intent(c,AlarmReceiver::class.java).setAction(s).putExtra("id",id),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
 val open=PendingIntent.getActivity(c,id,Intent(c,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
 val n=Notification.Builder(c,"alarms").setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle("RemindTask").setContentText(t.getString("title")).setCategory(Notification.CATEGORY_ALARM).setContentIntent(open).setAutoCancel(true).addAction(Notification.Action.Builder(null,"Concluir",action("done")).build()).addAction(Notification.Action.Builder(null,"Adiar 5 min",action("snooze")).build()).build()
 try{c.getSystemService(NotificationManager::class.java).notify(id,n)}catch(_:SecurityException){}
}}
class BootReceiver:BroadcastReceiver(){override fun onReceive(c:Context,i:Intent){val a=Store.read(c);for(j in 0 until a.length())Alarms.schedule(c,a.getJSONObject(j))}}
class MainActivity:Activity(){
 private lateinit var root:LinearLayout
 private val fmt=SimpleDateFormat("dd/MM/yyyy HH:mm",Locale("pt","BR"))
 override fun onCreate(b:Bundle?){super.onCreate(b);Alarms.channel(this);if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),1);render()}
 override fun onResume(){super.onResume();val a=Store.read(this);for(i in 0 until a.length())Alarms.schedule(this,a.getJSONObject(i));render()}
 private fun button(label:String,run:()->Unit)=Button(this).apply{text=label;setOnClickListener{run()}}
 private fun render(){root=LinearLayout(this).apply{orientation=1;setPadding(24,48,24,24);setBackgroundColor(Color.rgb(245,247,250))};val scroll=ScrollView(this);scroll.addView(root);setContentView(scroll)
 root.addView(TextView(this).apply{text="RemindTask";textSize=30f;setTextColor(Color.rgb(37,99,235))});root.addView(TextView(this).apply{text="Planeje. Organize. Lembre.";textSize=16f});root.addView(button("+ Nova tarefa"){edit(null)})
 if(Build.VERSION.SDK_INT>=31&&!getSystemService(AlarmManager::class.java).canScheduleExactAlarms())root.addView(button("Permitir alarmes exatos"){startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:$packageName")))})
 val a=Store.read(this);val items=(0 until a.length()).map{a.getJSONObject(it)}.sortedBy{it.getLong("at")};if(items.isEmpty())root.addView(TextView(this).apply{text="Nenhuma tarefa cadastrada."})
 for(t in items){val id=t.getInt("id");val row=LinearLayout(this).apply{orientation=1;setPadding(12,16,12,16);setBackgroundColor(Color.WHITE)};row.addView(CheckBox(this).apply{text=t.getString("title");textSize=18f;isChecked=t.optBoolean("done");setOnCheckedChangeListener{_,v->t.put("done",v);Store.update(this@MainActivity,t);Alarms.cancel(this@MainActivity,id);if(!v)Alarms.schedule(this@MainActivity,t);render()}});row.addView(TextView(this).apply{text=fmt.format(Date(t.getLong("at")))});val actions=LinearLayout(this);actions.addView(button("Editar"){edit(t)});actions.addView(button("Excluir"){AlertDialog.Builder(this).setMessage("Excluir esta tarefa?").setNegativeButton("Cancelar",null).setPositiveButton("Excluir"){_,_->Store.remove(this,id);render()}.show()});row.addView(actions);root.addView(row);root.addView(Space(this).apply{minimumHeight=12})}}
 private fun edit(old:JSONObject?){val cal=Calendar.getInstance().apply{timeInMillis=old?.getLong("at")?: (System.currentTimeMillis()+60000);set(Calendar.SECOND,0);set(Calendar.MILLISECOND,0)};val panel=LinearLayout(this).apply{orientation=1;setPadding(24,12,24,12)};val title=EditText(this).apply{hint="Nome da tarefa";setText(old?.optString("title")?:"")};panel.addView(title);val date=button(fmt.format(cal.time)){};date.setOnClickListener{DatePickerDialog(this,{_,y,m,d->cal.set(y,m,d);TimePickerDialog(this,{_,h,min->cal.set(Calendar.HOUR_OF_DAY,h);cal.set(Calendar.MINUTE,min);date.text=fmt.format(cal.time)},cal.get(Calendar.HOUR_OF_DAY),cal.get(Calendar.MINUTE),true).show()},cal.get(Calendar.YEAR),cal.get(Calendar.MONTH),cal.get(Calendar.DAY_OF_MONTH)).show()};panel.addView(date)
 val dialog=AlertDialog.Builder(this).setTitle(if(old==null)"Nova tarefa" else "Editar tarefa").setView(panel).setNegativeButton("Cancelar",null).setPositiveButton("Salvar",null).create();dialog.setOnShowListener{dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{if(title.text.isBlank()){title.error="Informe a tarefa";return@setOnClickListener};if(cal.timeInMillis<=System.currentTimeMillis()){Toast.makeText(this,"Escolha um horário futuro",Toast.LENGTH_LONG).show();return@setOnClickListener};val id=old?.getInt("id")?:getSharedPreferences("tasks",0).let{p->val next=p.getInt("next",1);p.edit().putInt("next",next+1).commit();next};val t=JSONObject().put("id",id).put("title",title.text.toString()).put("at",cal.timeInMillis).put("done",false);Alarms.cancel(this,id);Store.update(this,t);val ok=Alarms.schedule(this,t);Toast.makeText(this,if(ok)"Tarefa salva" else "Salva; permita alarmes exatos",Toast.LENGTH_LONG).show();dialog.dismiss();render()}};dialog.show()}
}
