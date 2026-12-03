package com.remindtask.app

import android.app.*
import android.content.*
import android.media.*
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.widget.*
import org.json.JSONObject

object AlarmPreferences {
 const val TEST_ID = -2147483000
 fun prefs(c:Context)=c.getSharedPreferences("alarm_settings",0)
 fun sound(c:Context):Uri=Uri.parse(prefs(c).getString("sound",Settings.System.DEFAULT_ALARM_ALERT_URI.toString()) ?: Settings.System.DEFAULT_ALARM_ALERT_URI.toString())
 fun delay(c:Context)=prefs(c).getInt("delay",5)
}
class AlarmSettings:Activity(){
 private var preview:Ringtone?=null
 private lateinit var panel:LinearLayout
 private val p by lazy{AlarmPreferences.prefs(this)}
 override fun onCreate(b:Bundle?){super.onCreate(b);render()}
 override fun onResume(){super.onResume();render()}
 override fun onPause(){preview?.stop();super.onPause()}
 private fun render(){
  panel=LinearLayout(this).apply{orientation=1;setPadding(32,48,32,32)}
  setContentView(ScrollView(this).apply{addView(panel)})
  fun label(s:String){panel.addView(TextView(this).apply{text=s;textSize=17f;setPadding(0,16,0,16)})}
  fun button(s:String,action:()->Unit){panel.addView(Button(this).apply{text=s;isAllCaps=false;setOnClickListener{action()}})}
  label("Configurações do alarme")
  val nm=getSystemService(NotificationManager::class.java)
  val full=Build.VERSION.SDK_INT<34 || nm.canUseFullScreenIntent()
  val exact=Build.VERSION.SDK_INT<31 || getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
  label("Tela cheia: "+if(full) "autorizada" else "não autorizada")
  label("Alarmes exatos: "+if(exact) "autorizados" else "não autorizados")
  label("Notificações: "+if(nm.areNotificationsEnabled()) "autorizadas" else "desativadas")
  val channel=nm.getNotificationChannel("alarm_screen_v6")
  if(channel!=null)label("Canal de alarme: importância ${channel.importance} (4 = alta)")
  if(!full && Build.VERSION.SDK_INT>=34)button("Autorizar tela cheia"){startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,Uri.parse("package:$packageName")))}
  if(!exact && Build.VERSION.SDK_INT>=31)button("Autorizar alarmes exatos"){startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:$packageName")))}
  button("Configurar notificações"){startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName))}
  val title=try{RingtoneManager.getRingtone(this,AlarmPreferences.sound(this))?.getTitle(this)}catch(e:Exception){null}
  label("Som: ${title ?: "Padrão do celular"}")
  button("Escolher toque"){startActivityForResult(Intent(RingtoneManager.ACTION_RINGTONE_PICKER).putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE,RingtoneManager.TYPE_ALARM).putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT,false).putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT,true).putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI,AlarmPreferences.sound(this)),10)}
  button("Ouvir toque"){preview?.stop();preview=RingtoneManager.getRingtone(this,AlarmPreferences.sound(this));preview?.audioAttributes=AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build();preview?.play()}
  button("Parar prévia"){preview?.stop()}
  label("Volume relativo ao volume de alarmes do celular")
  panel.addView(SeekBar(this).apply{max=100;progress=p.getInt("volume",80);setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{override fun onProgressChanged(s:SeekBar?,v:Int,user:Boolean){if(user)p.edit().putInt("volume",v).apply()};override fun onStartTrackingTouch(s:SeekBar?){};override fun onStopTrackingTouch(s:SeekBar?){} })})
  panel.addView(CheckBox(this).apply{text="Vibrar";isChecked=p.getBoolean("vibrate",true);setOnCheckedChangeListener{_,v->p.edit().putBoolean("vibrate",v).apply()}})
  button("Adiamento padrão: ${AlarmPreferences.delay(this)} min"){val mins=intArrayOf(1,5,10,15,30,60);AlertDialog.Builder(this).setItems(mins.map{"$it minutos"}.toTypedArray()){_,n->p.edit().putInt("delay",mins[n]).apply();render()}.show()}
  fun test(seconds:Int){val t=JSONObject().put("id",AlarmPreferences.TEST_ID).put("title","Teste de alarme").put("alarm",true).put("done",false).put("at",System.currentTimeMillis()+seconds*1000L);Store.update(this,t);if(seconds==0){startForegroundService(Intent(this,AlarmSoundService::class.java).putExtra("id",AlarmPreferences.TEST_ID));startActivity(Intent(this,AlarmScreen::class.java).putExtra("id",AlarmPreferences.TEST_ID))}else{val ok=Alarms.schedule(this,t);Toast.makeText(this,if(ok) "Bloqueie a tela agora: teste em $seconds segundos" else "Não foi possível agendar",Toast.LENGTH_LONG).show()}}
  button("Testar tela agora"){test(0)}
  button("Testar com tela bloqueada em 30 segundos"){test(30)}
  button("Ver diagnóstico de erros"){val error=getSharedPreferences("alarm_diagnostics",0).getString("error","Nenhum erro registrado");AlertDialog.Builder(this).setTitle("Diagnóstico").setMessage(error).setPositiveButton("OK",null).show()}
  button("Voltar"){finish()}
 }
 @Deprecated("Android legacy picker") override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){super.onActivityResult(requestCode,resultCode,data);if(requestCode==10&&resultCode==RESULT_OK){@Suppress("DEPRECATION") val uri=data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI);if(uri!=null)p.edit().putString("sound",uri.toString()).apply();render()}}
}
