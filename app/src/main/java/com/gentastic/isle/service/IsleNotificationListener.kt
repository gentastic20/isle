package com.gentastic.isle.service
import android.app.Notification
import android.os.SystemClock
import android.service.notification.*
import com.gentastic.isle.data.*
class IsleNotificationListener:NotificationListenerService(){
 override fun onNotificationPosted(sbn:StatusBarNotification){
  val n=sbn.notification; val e=n.extras
  val title=e.getString(Notification.EXTRA_TITLE)?:""; val text=e.getCharSequence(Notification.EXTRA_TEXT)?.toString()?:""
  val isTimer=sbn.packageName.contains("clock",true)||title.contains("timer",true)
  IslandStore.state.value=when{
   n.category==Notification.CATEGORY_CALL->IslandState.Call(title.ifBlank{"Call"},sbn.packageName)
   isTimer&&sbn.isOngoing->{
     val chrono=e.getLong(Notification.EXTRA_CHRONOMETER_BASE,0L)
     val countDown=e.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN,false)
     val ends=when{
       chrono>0&&countDown->System.currentTimeMillis()+(chrono-SystemClock.elapsedRealtime())
       n.`when`>System.currentTimeMillis()->n.`when`
       else->System.currentTimeMillis()+15*60*1000}
     IslandState.Timer(ends)}
   else->IslandState.Peek(title,text,sbn.packageName)}}
 override fun onNotificationRemoved(sbn:StatusBarNotification){
  if(IslandStore.state.value !is IslandState.Media)IslandStore.state.value=IslandState.Idle}}
