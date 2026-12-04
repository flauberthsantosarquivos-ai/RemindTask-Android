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

class AlarmSoundService:Service(){
 private val players=mutableMapOf<Int,android.media.MediaPlayer>()
 private val active=linkedSetOf<Int>()
 private val vibrator by lazy{getSystemService(Context.VIBRATOR_SERVICE) as Vibrator}
 override fun onBind(i:Intent?) : IBinder?=null
 companion object {
  fun notice(c:Context,id:Int,t:JSONObject,quiet:Boolean):Notification{
   val channel=if(quiet)"alarm_screen_v6" else "alarms"
   val nm=c.getSystemService(NotificationManager::class.java)
   if(quiet){val ch=NotificationChannel(channel,"Alarmes em andamento",NotificationManager.IMPORTANCE_HIGH);ch.setSound(null,null);ch.enableVibration(false);ch.lockscreenVisibility=Notification.VISIBILITY_PUBLIC;nm.createNotificationChannel(ch)}
   val open=PendingIntent.getActivity(c,id,Intent(c,AlarmScreen::class.java).putExtra("id",id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
   fun action(a:String)=PendingIntent.getBroadcast(c,id,Intent(c,AlarmReceiver::class.java).setAction(a).putExtra("id",id),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
   return Notification.Builder(c,channel).setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle("RemindTask • Alarme").setContentText(t.optString("title")).setCategory(Notification.CATEGORY_ALARM).setVisibility(Notification.VISIBILITY_PUBLIC).setOngoing(true).setAutoCancel(false).setOnlyAlertOnce(true).setContentIntent(open).setFullScreenIntent(open,true).addAction(Notification.Action.Builder(null,"Concluir",action("done")).build()).addAction(Notification.Action.Builder(null,"Adiar ${AlarmPreferences.delay(c)} min",action("snooze")).build()).build()
  }
 }
 override fun onStartCommand(i:Intent?,flags:Int,startId:Int):Int{
  val id=i?.getIntExtra("id",-1)?:-1
  if(i?.action=="stop"){
   players.remove(id)?.release();active.remove(id)
   if(active.isEmpty()){vibrator.cancel();stopForeground(STOP_FOREGROUND_REMOVE);stopSelf()}else{val next=active.last();Store.find(this,next)?.let{startForeground(next,notice(this,next,it,true))}}
   return START_NOT_STICKY
  }
  val t=Store.find(this,id)?:run{stopSelf();return START_NOT_STICKY}
  active.add(id);startForeground(id,notice(this,id,t,true))
  // Com a tela desbloqueada, reutiliza a atividade original do despertador.
  val power=getSystemService(PowerManager::class.java)
  val lock=getSystemService(KeyguardManager::class.java)
  if(power.isInteractive && !lock.isKeyguardLocked && Settings.canDrawOverlays(this)){
   try{startActivity(Intent(this,AlarmScreen::class.java).putExtra("id",id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))}catch(e:Exception){AlarmDiagnostics.record(this,e)}
  }
  if(!players.containsKey(id))try{val p=android.media.MediaPlayer();p.setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ALARM).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build());try{p.setDataSource(this,AlarmPreferences.sound(this));p.prepare()}catch(e:Exception){p.reset();p.setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ALARM).build());p.setDataSource(this,Settings.System.DEFAULT_ALARM_ALERT_URI);p.prepare()};p.isLooping=true;val volume=AlarmPreferences.prefs(this).getInt("volume",80)/100f;p.setVolume(volume,volume);p.start();players[id]=p}catch(e:Exception){AlarmDiagnostics.record(this,e)}
  if(AlarmPreferences.prefs(this).getBoolean("vibrate",true))vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0,500,500),0))
  return START_NOT_STICKY
 }
 override fun onDestroy(){vibrator.cancel();players.values.forEach{it.release()};players.clear();super.onDestroy()}
}
