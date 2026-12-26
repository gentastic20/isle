package com.gentastic.isle.service
import android.app.Notification
import android.os.Handler
import android.os.Looper
import android.service.notification.*
import com.gentastic.isle.data.*
class IsleNotificationListener:NotificationListenerService(){
 private val handler=Handler(Looper.getMainLooper())
 // System binds us at boot / after grant: reliable auto-start hook
 // (BOOT_COMPLETED FGS starts are restricted; this is not).
 override fun onListenerConnected(){
  val p=Prefs(this)
  if(p.enabled&&android.provider.Settings.canDrawOverlays(this))
   try{startForegroundService(android.content.Intent(this,IslandService::class.java))}
   catch(e:Exception){}}
 private var dismiss:Runnable?=null
 override fun onNotificationPosted(sbn:StatusBarNotification){
  if(sbn.packageName==packageName)return // own FGS notification must never peek
  val n=sbn.notification; val e=n.extras
  val title=e.getString(Notification.EXTRA_TITLE)?:""; val text=e.getCharSequence(Notification.EXTRA_TEXT)?.toString()?:""
  val isTimer=sbn.packageName.contains("clock",true)||title.contains("timer",true)
  dismiss?.let{handler.removeCallbacks(it)}; dismiss=null
  when{
   n.category==Notification.CATEGORY_CALL->
    IslandStore.state.value=IslandState.Call(title.ifBlank{"Call"},sbn.packageName)
   isTimer&&sbn.isOngoing->{
     // No EXTRA_CHRONOMETER_BASE in the SDK: chronometer base is Notification.when,
     // counting down to it when EXTRA_CHRONOMETER_COUNT_DOWN is set.
     val ends=when{
       n.`when`>System.currentTimeMillis()->n.`when`
       else->0L}
     if(ends>0)IslandStore.state.value=IslandState.Timer(ends)}
   n.category==Notification.CATEGORY_TRANSPORT->Unit // media session owns island
   else->{
     if(!Prefs(this).peeks)return
     val peek=IslandState.Peek(title,text,sbn.packageName)
     IslandStore.state.value=peek
     // Transient peeks shrink back like Apple's; ongoing/live ones stay.
     if(!sbn.isOngoing){
      lateinit var r:Runnable
      r=Runnable{when{
       IslandStore.state.value!=peek->Unit
       IslandStore.expanded.value->handler.postDelayed(r,5000) // user reading it
       else->IslandStore.state.value=IslandState.Idle}}
      dismiss=r; handler.postDelayed(r,5000)}}}}
 override fun onNotificationRemoved(sbn:StatusBarNotification){
  // Only clear peek/call/timer; never stomp media or an alert.
  val s=IslandStore.state.value
  val mine=(s is IslandState.Peek&&s.pkg==sbn.packageName)||(s is IslandState.Call&&s.pkg==sbn.packageName)||s is IslandState.Timer
  if(mine)
   IslandStore.state.value=IslandState.Idle}}
