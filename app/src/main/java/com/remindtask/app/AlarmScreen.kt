package com.remindtask.app

import android.app.*
import android.content.*
import android.os.*
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.widget.*
import java.text.SimpleDateFormat
import java.util.*

object AlarmDiagnostics {
 fun record(c:Context,e:Throwable){android.util.Log.e("RemindTaskAlarm","Falha no alarme",e);c.getSharedPreferences("alarm_diagnostics",0).edit().putString("error",android.util.Log.getStackTraceString(e)).apply()}
}
class AlarmScreen:Activity(){
 private var alarmId=-1
 private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
 override fun onCreate(b:Bundle?){super.onCreate(b);open(intent)}
 override fun onNewIntent(i:Intent){super.onNewIntent(i);setIntent(i);open(i)}
 private fun open(i:Intent){
  alarmId=i.getIntExtra("id",-1)
  try {
   if(Build.VERSION.SDK_INT>=27){setShowWhenLocked(true);setTurnScreenOn(true)}else window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
   window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_FULLSCREEN)
   window.statusBarColor=Color.BLACK;window.navigationBarColor=Color.BLACK
   val t=Store.find(this,alarmId)?:run{finish();return}
   val panel=LinearLayout(this);panel.orientation=LinearLayout.VERTICAL;panel.gravity=Gravity.CENTER_HORIZONTAL;panel.setPadding(dp(24),dp(36),dp(24),dp(24));panel.setBackgroundColor(Color.rgb(8,13,22))
   val scroll=ScrollView(this);scroll.isFillViewport=true;scroll.addView(panel);setContentView(scroll)
   fun label(value:String,size:Float,color:Int=Color.WHITE,bold:Boolean=false){val v=TextView(this);v.text=value;v.textSize=size;v.gravity=Gravity.CENTER;v.setTextColor(color);if(bold)v.setTypeface(Typeface.DEFAULT,Typeface.BOLD);v.setPadding(0,dp(8),0,dp(8));panel.addView(v,LinearLayout.LayoutParams(-1,-2))}
   fun button(value:String,color:Int,action:()->Unit):Button{val v=Button(this);v.text=value;v.isAllCaps=false;v.textSize=18f;v.setTextColor(Color.WHITE);val bg=GradientDrawable();bg.setColor(color);bg.cornerRadius=dp(32).toFloat();v.background=bg;v.minHeight=dp(64);v.setOnClickListener{try{action()}catch(e:Exception){AlarmDiagnostics.record(this,e);Toast.makeText(this,"Falha: ${e.message}",Toast.LENGTH_LONG).show()}};return v}
   fun space(){panel.addView(Space(this),LinearLayout.LayoutParams(1,dp(20),1f))}
   val muted=Color.rgb(148,163,184)
   label("REMINDTASK",15f,muted,true);space();label("Chegou a hora!",19f,muted);label(t.optString("title","Lembrete"),30f,Color.WHITE,true);label(SimpleDateFormat("HH:mm",Locale.getDefault()).format(Date()),56f,Color.WHITE,true);label(SimpleDateFormat("EEEE, dd/MM/yyyy",Locale("pt","BR")).format(Date()),17f,muted)
   panel.addView(button("CONCLUIR",Color.rgb(21,128,61)){AlarmActions.finish(this,alarmId,0);finish()},LinearLayout.LayoutParams(-1,dp(64)).apply{topMargin=dp(20)})
   space();label("◉",72f,Color.rgb(96,165,250));space()
   val row=LinearLayout(this);row.orientation=LinearLayout.HORIZONTAL
   row.addView(button("VER",Color.rgb(51,65,85)){AlertDialog.Builder(this).setTitle(t.optString("title")).setMessage(t.optString("description", "Sem descrição").ifBlank{"Sem descrição"}).setPositiveButton("Voltar",null).show()},LinearLayout.LayoutParams(0,dp(64),1f).apply{marginEnd=dp(8)})
   row.addView(button("ADIAR",Color.rgb(37,99,235)){val mins=intArrayOf(1,5,10,15,30,60);AlertDialog.Builder(this).setTitle("Adiar alarme").setItems(mins.map{"$it minutos"}.toTypedArray()){_,n->AlarmActions.finish(this,alarmId,mins[n]);finish()}.show()},LinearLayout.LayoutParams(0,dp(64),1f));panel.addView(row);label("Alarme em andamento",14f,muted)
  }catch(e:Exception){AlarmDiagnostics.record(this,e);val p=LinearLayout(this);p.orientation=1;val v=TextView(this);v.text="Falha na tela do alarme: ${e.message}";p.addView(v);val stop=Button(this);stop.text="Concluir";stop.setOnClickListener{AlarmActions.finish(this,alarmId,0);finish()};p.addView(stop);setContentView(p)}
 }
 @Deprecated("Deprecated in Android") override fun onBackPressed(){}
}
