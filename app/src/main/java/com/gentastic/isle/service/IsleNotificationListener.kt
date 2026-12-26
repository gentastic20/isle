package com.gentastic.isle.service
import android.app.Notification
import android.service.notification.*
import com.gentastic.isle.data.*
class IsleNotificationListener:NotificationListenerService(){
 override fun onNotificationPosted(sbn:StatusBarNotification){
  val n=sbn.notification; val e=n.extras
  val title=e.getString(Notification.EXTRA_TITLE)?:""; val text=e.getCharSequence(Notification.EXTRA_TEXT)?.toString()?:""
  IslandStore.state.value=when{
   n.category==Notification.CATEGORY_CALL->IslandState.Call(title.ifBlank{"Call"})
   n.category==Notification.CATEGORY_TRANSPORT||sbn.isOngoing->IslandState.Peek(title,text)
   else->IslandState.Peek(title,text)}}
 override fun onNotificationRemoved(sbn:StatusBarNotification){IslandStore.state.value=IslandState.Idle}}
