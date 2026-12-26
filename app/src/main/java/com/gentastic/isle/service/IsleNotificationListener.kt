package com.gentastic.isle.service
import android.app.Notification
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
     // No EXTRA_CHRONOMETER_BASE in the SDK: chronometer base is Notification.when,
     // counting down to it when EXTRA_CHRONOMETER_COUNT_DOWN is set.
     val ends=when{
       n.`when`>System.currentTimeMillis()->n.`when`
       else->System.currentTimeMillis()+15*60*1000}
     IslandState.Timer(ends)}
   else->IslandState.Peek(title,text,sbn.packageName)}}
 override fun onNotificationRemoved(sbn:StatusBarNotification){
  if(IslandStore.state.value !is IslandState.Media)IslandStore.state.value=IslandState.Idle}}
