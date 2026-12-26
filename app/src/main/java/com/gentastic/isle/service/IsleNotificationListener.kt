package com.gentastic.isle.service
import android.app.Notification
import android.os.Handler
import android.os.Looper
import android.service.notification.*
import com.gentastic.isle.data.*

/**
 * Notification -> island, Apple rules:
 *  - Call / Timer / ongoing Live Activity = persistent activity (queue).
 *  - Ordinary notification = transient banner peek, previous activity returns.
 *  - contentIntent + actions are kept: tap opens app, call answer/decline,
 *    timer pause/cancel, peek action buttons.
 *  - System noise (overlay warning, screenshot, USB, ...) never peeks:
 *    that was the full-width rainbow banner in Gen's screenshots.
 */
class IsleNotificationListener:NotificationListenerService(){
 private val handler=Handler(Looper.getMainLooper())
 override fun onListenerConnected(){
  // Timer/call/live started before we connected (or before an app
  // update restarted us) never re-posts: scan what's already live.
  try{activeNotifications?.forEach{handle(it)}}catch(e:Exception){}
  val p=Prefs(this)
  if(p.enabled&&android.provider.Settings.canDrawOverlays(this))
   try{startForegroundService(android.content.Intent(this,IslandService::class.java))}
   catch(e:Exception){}}
 private var dismiss:Runnable?=null
 private fun isNoise(sbn:StatusBarNotification,title:String,text:String):Boolean{
  val p=sbn.packageName
  if(p=="android"||p.startsWith("com.android.systemui")||
   p=="com.samsung.android.app.smartcapture"||p.contains("screenshot",true))return true
  val blob="$title $text"
  return listOf("displaying over other apps","Screenshot saved","USB debugging",
   "Charging connected device","Tap here to see your screenshot")
   .any{blob.contains(it,true)}}
 override fun onNotificationPosted(sbn:StatusBarNotification)=handle(sbn)
 private fun handle(sbn:StatusBarNotification){
  if(sbn.packageName==packageName)return
  val n=sbn.notification;val e=n.extras
  val title=(e.getCharSequence(Notification.EXTRA_TITLE)?.toString()?: "").trim()
  val text=(e.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
   ?:e.getCharSequence(Notification.EXTRA_TEXT)?.toString()?: "").trim()
  if(n.flags and Notification.FLAG_GROUP_SUMMARY!=0)return
  if(isNoise(sbn,title,text))return
  val acts=(n.actions?:emptyArray()).mapNotNull{a->
   val label=a.title?.toString()?.trim().orEmpty()
   if(label.isBlank()||a.actionIntent==null)null else label to a.actionIntent}
  fun act(vararg words:String)=acts.firstOrNull{(l,_)->
   words.any{l.contains(it,true)}}?.second
  val isClock=sbn.packageName.contains("clock",true)||
   sbn.packageName.contains("timer",true)
  val sub=(e.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?:"").trim()
  val countdown=e.getBoolean("android.chronometerCountDown",false)||
   e.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER,false)
  val isTimer=isClock&&(countdown||n.category==Notification.CATEGORY_ALARM||
   act("pause")!=null||title.contains("timer",true)||text.contains("timer",true)||
   Regex("""^\d{1,2}:\d{2}(:\d{2})?$""").matches(text)||
   Regex("""^\d{1,2}:\d{2}(:\d{2})?$""").matches(title))||
   title.contains("timer",true)&&countdown
  when{
   n.category==Notification.CATEGORY_CALL->{
    val incoming=act("answer","accept")!=null
    IslandStore.setActivity(IslandState.Call(title.ifBlank{"Call"},sbn.packageName,
     incoming,act("answer","accept"),act("decline","reject","hang","end"),
     if(incoming)0 else System.currentTimeMillis()))}
   isTimer->{
    val ends=timerEndMs(n,title,"$text $sub")
    if(ends>System.currentTimeMillis())
     IslandStore.setActivity(IslandState.Timer(ends,
      title.ifBlank{"Timer"},sbn.packageName,
      act("pause"),act("cancel","stop","delete","dismiss"),n.contentIntent))}
   n.category==Notification.CATEGORY_TRANSPORT->Unit // media session owns it
   sbn.isOngoing&&(n.category==Notification.CATEGORY_NAVIGATION||
    n.category==Notification.CATEGORY_PROGRESS||
    n.category==Notification.CATEGORY_SERVICE||
    n.category==Notification.CATEGORY_ALARM||
    n.flags and Notification.FLAG_ONGOING_EVENT!=0&&title.isNotBlank())->{
    // Live Activity: nav / delivery / ride / sports / recording / download.
    // Only well-known ongoing categories, else every sticky notif lives here.
    if(n.category in listOf(Notification.CATEGORY_NAVIGATION,
      Notification.CATEGORY_PROGRESS,Notification.CATEGORY_ALARM)||
     listOf("maps","navigation","delivery","ride","uber","lyft","doordash",
      "swiggy","zomato","recorder","voice").any{sbn.packageName.contains(it,true)}){
     val prog=e.getInt(Notification.EXTRA_PROGRESS,-1)
     val max=e.getInt(Notification.EXTRA_PROGRESS_MAX,0)
     IslandStore.setActivity(IslandState.Live(title=title.ifBlank{"Live"},
      text=text,pkg=sbn.packageName,
      progress=if(max>0&&prog>=0)prog*100/max else -1,
      openIntent=n.contentIntent,key="live:${sbn.packageName}"))}}
   else->{
    if(!Prefs(this).peeks||title.isBlank()&&text.isBlank())return
    // Never peek over a call or Search (Apple: call wins).
    val cur=IslandStore.state.value
    if(cur is IslandState.Call||cur is IslandState.Search)return
    val peek=IslandState.Peek(title=title,text=text,pkg=sbn.packageName,
     openIntent=n.contentIntent,actions=acts.take(2),key="peek:${sbn.key}")
    IslandStore.showTransient(peek)
    dismiss?.let{handler.removeCallbacks(it)}
    lateinit var r:Runnable
    r=Runnable{when{
     IslandStore.currentTransient()!=peek->Unit
     IslandStore.expanded.value->handler.postDelayed(r,4000)
     else->IslandStore.dismissTransient(peek)}}
    dismiss=r;handler.postDelayed(r,5000)}}}
 /** Chronometer base is Notification.when (counting down to it when
  * EXTRA_CHRONOMETER_COUNT_DOWN); Samsung/Google clock also put mm:ss
  * in text. Never fabricate a time. */
 private fun timerEndMs(n:Notification,title:String,text:String):Long{
  val now=System.currentTimeMillis()
  if(n.`when`>now&&n.`when`-now<24*3600_000L)return n.`when`
  val m=Regex("""(?:(\d+):)?(\d{1,2}):(\d{2})""").find("$title $text")
  if(m!=null){val h=m.groupValues[1].toLongOrNull()?:0
   val mm=m.groupValues[2].toLong();val ss=m.groupValues[3].toLong()
   val total=(h*3600+mm*60+ss)*1000
   if(total in 1000..24*3600_000L)return now+total}
  return 0L}
 override fun onNotificationRemoved(sbn:StatusBarNotification){
  IslandStore.removeActivity("call:${sbn.packageName}")
  IslandStore.removeActivity("live:${sbn.packageName}")
  if(sbn.packageName.contains("clock",true))IslandStore.removeActivity("timer")
  val t=IslandStore.currentTransient()
  if(t is IslandState.Peek&&t.key=="peek:${sbn.key}")IslandStore.dismissTransient(t)}}
