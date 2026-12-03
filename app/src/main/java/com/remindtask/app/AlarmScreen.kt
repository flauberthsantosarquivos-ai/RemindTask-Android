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

class AlarmScreen:Activity(){
 private var alarmId=-1
 override fun onCreate(b:Bundle?){super.onCreate(b);if(Build.VERSION.SDK_INT>=27){setShowWhenLocked(true);setTurnScreenOn(true)}else{window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)};window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);if(Build.VERSION.SDK_INT>=30){window.insetsController?.hide(android.view.WindowInsets.Type.systemBars());window.insetsController?.systemBarsBehavior=android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE}else{window.decorView.systemUiVisibility=5894};show(intent)}
 override fun onNewIntent(i:Intent){super.onNewIntent(i);setIntent(i);show(i)}
 private fun show(i:Intent){alarmId=i.getIntExtra("id",-1);val t=Store.find(this,alarmId)?:run{finish();return};val panel=LinearLayout(this).apply{orientation=1;gravity=android.view.Gravity.CENTER;setPadding(40,40,40,40);setBackgroundColor(Color.rgb(16,24,39))};setContentView(panel)
 fun label(v:String,size:Float){panel.addView(TextView(this).apply{text=v;textSize=size;setTextColor(Color.WHITE);gravity=android.view.Gravity.CENTER;setPadding(0,20,0,20)})}
 fun button(v:String,color:Int,action:()->Unit){panel.addView(Button(this).apply{text=v;isAllCaps=false;textSize=18f;setTextColor(Color.WHITE);background=android.graphics.drawable.GradientDrawable().apply{setColor(color);cornerRadius=24f};minimumHeight=64*resources.displayMetrics.density.toInt();setOnClickListener{action()}},LinearLayout.LayoutParams(-1,-2).apply{topMargin=18})}
 label("REMINDTASK",18f);label("⏰",44f);label(SimpleDateFormat("HH:mm",Locale.getDefault()).format(Date()),48f);label(SimpleDateFormat("EEEE, dd/MM/yyyy",Locale("pt","BR")).format(Date()),16f);label(t.optString("title"),26f);label("Está na hora de realizar sua tarefa",16f)
 button("Concluir tarefa",Color.rgb(21,128,61)){AlarmActions.finish(this,alarmId,0);startActivity(Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP));finish()}
 button("Adiar ${AlarmPreferences.delay(this)} minutos",Color.rgb(37,99,235)){AlarmActions.finish(this,alarmId,AlarmPreferences.delay(this));finish()}
 button("Escolher outro tempo",Color.rgb(51,65,85)){val mins=intArrayOf(1,5,10,15,30,60);AlertDialog.Builder(this).setTitle("Adiar alarme").setItems(mins.map{"$it minutos"}.toTypedArray()){_,n->AlarmActions.finish(this,alarmId,mins[n]);finish()}.show()}
 }
 @Deprecated("Deprecated in Android") override fun onBackPressed(){}
}
