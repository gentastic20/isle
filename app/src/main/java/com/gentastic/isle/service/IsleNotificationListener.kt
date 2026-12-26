package com.gentastic.isle.service
import android.app.Notification
import android.app.NotificationManager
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
 *
 * "Not working right" fixes (Gen v0.7/v0.8):
 *  - Silent/low-importance and DND-filtered notifications never peek
 *    (ranking importance + interruption filter), like a heads-up would.
 *  - Ongoing / foreground-service notifications never peek: they are a
 *    Live Activity or nothing. Previously every sticky service notif
 *    (VPN, sync, ...) bannered on every update.
 *  - Update re-posts deduped by sbn.key + content signature: same
 *    content never re-peeks, changed content updates the showing peek
 *    in place without extending its deadline, and a key that just
 *    peeked is suppressed for 10s (progress/download spam).
 *  - The connect scan restores call/timer/live activities but never
 *    peeks the backlog of old notifications.
 *  - Removal is source-matched: removing any notification from a
 *    package no longer kills that package's call/live/timer activity;
 *    only removing the exact notification that created it does.
 *  - Call elapsed survives notification updates; timer end does not
 *    drift on re-post; paused timers (Resume action) freeze instead
 *    of counting down to zero.
 *  - Actions matched by semantic action as well as label (icon-only /
 *    localised answer buttons), and reply actions needing RemoteInput
 *    text are not offered as dead buttons.
 *  - System noise (overlay warning, screenshot, USB, ...) never peeks.
 */
class IsleNotificationListener:NotificationListenerService(){
 private val handler=Handler(Looper.getMainLooper())
 private var dismiss:Runnable?=null
 /** activity key -> sbn.key that created it (source-matched removal). */
 private val sources=mutableMapOf<String,String>()
 /** sbn.key -> (content signature, last peek ms), capped. */
 private val peekSeen=LinkedHashMap<String,Pair<String,Long>>()

 // Samsung's timer notification posts ONCE (chronometer ticks in
 // SystemUI, no re-posts), so a single missed post -- listener not
 // yet bound, process restarted, grant toggled -- hid the timer
 // forever (Gen S24: status chip counting, island showing music).
 // Rescan what's actually live every 20s; handle(initial=true)
 // never peeks, and identical activities are no-ops in the store.
 private val rescan=object:Runnable{override fun run(){
  // No FGS notification anymore (Gen), so this rescan is also
  // the watchdog: if an OEM killer took the plain started
  // service while the listener (system-bound) survived, revive
  // the island within 20s. startIfNeeded no-ops while running,
  // and a user-disabled island is never revived.
  val p=Prefs(this@IsleNotificationListener)
  if(p.enabled&&android.provider.Settings.canDrawOverlays(
   this@IsleNotificationListener))
   IslandService.startIfNeeded(this@IsleNotificationListener)
  scanActive();handler.postDelayed(this,20_000)}}
 private fun scanActive(){
  val act=try{activeNotifications}catch(e:Exception){null}?:return
  act.forEach{handle(it,initial=true)}
  // Prune activities whose notification vanished without a removal
  // callback reaching us (same missed-event class as above).
  val keys=act.map{it.key}.toSet()
  for(key in sources.keys.toList()){
   if(sources[key] !in keys){sources.remove(key)
    IslandStore.removeActivity(key)}}}

 override fun onListenerConnected(){
  // Timer/call/live started before we connected (or before an app
  // update restarted us) never re-posts: scan what's already live.
  // Activities only -- peeking the whole backlog is wrong.
  scanActive()
  handler.removeCallbacks(rescan);handler.postDelayed(rescan,20_000)
  val p=Prefs(this)
  if(p.enabled&&android.provider.Settings.canDrawOverlays(this))
   IslandService.start(this)}
 override fun onListenerDisconnected(){
  handler.removeCallbacks(rescan)
  // Listener died: activities sourced from notifications are stale.
  sources.clear();peekSeen.clear()
  IslandStore.removeActivityClass(IslandState.Call::class.java)
  IslandStore.removeActivityClass(IslandState.Timer::class.java)
  IslandStore.removeActivityClass(IslandState.Live::class.java)
  val t=IslandStore.currentTransient()
  if(t is IslandState.Peek)IslandStore.dismissTransient(t)}

 private fun isNoise(sbn:StatusBarNotification,n:Notification,
  title:String,text:String):Boolean{
  val p=sbn.packageName
  if(p=="android"||p.startsWith("com.android.systemui")||
   p=="com.samsung.android.app.smartcapture"||p.contains("screenshot",true))return true
  if(n.category==Notification.CATEGORY_SYSTEM)return true
  val blob="$title $text"
  return listOf("displaying over other apps","Screenshot saved","USB debugging",
   "Charging connected device","Tap here to see your screenshot")
   .any{blob.contains(it,true)}}

 override fun onNotificationPosted(sbn:StatusBarNotification)=handle(sbn)

 private fun handle(sbn:StatusBarNotification,initial:Boolean=false){
  if(sbn.packageName==packageName)return
  val n=sbn.notification;val e=n.extras
  fun extra(k:String)=e.getCharSequence(k)?.toString()?.trim().orEmpty()
  var title=extra(Notification.EXTRA_TITLE)
   .ifBlank{extra(Notification.EXTRA_CONVERSATION_TITLE)}
   .ifBlank{extra(Notification.EXTRA_TITLE_BIG)}
  var text=extra(Notification.EXTRA_BIG_TEXT).ifBlank{extra(Notification.EXTRA_TEXT)}
  if(text.isBlank()){ // MessagingStyle: last message wins.
   try{val msgs=e.getParcelableArray(Notification.EXTRA_MESSAGES)
    val last=msgs?.lastOrNull() as? android.os.Bundle
    text=last?.getCharSequence("text")?.toString()?.trim().orEmpty()}
   catch(ex:Exception){}}
  if(text.isBlank()){ // InboxStyle: last line wins.
   try{text=e.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
    ?.lastOrNull()?.toString()?.trim().orEmpty()}catch(ex:Exception){}}
  val sub=extra(Notification.EXTRA_SUB_TEXT)
  if(text.isBlank())text=sub
  // Android 16 Live Update / Samsung Now Bar chip text ("14:56"):
  // for Samsung Clock this is often the ONLY countdown anywhere in
  // the extras -- title/text can be blank custom-RemoteViews.
  val shortCrit=extra("android.shortCriticalText")

  class Act(val label:String,val pi:android.app.PendingIntent,
   val semantic:Int,val needsInput:Boolean)
  val acts=(n.actions?:emptyArray()).mapNotNull{a->
   val pi=a.actionIntent?:return@mapNotNull null
   Act(a.title?.toString()?.trim().orEmpty(),pi,
    try{a.semanticAction}catch(ex:Exception){0},
    try{!a.remoteInputs.isNullOrEmpty()}catch(ex:Exception){false})}
  fun act(semantic:Int=-1,vararg words:String)=acts.firstOrNull{a->
   (semantic>=0&&a.semantic==semantic)||
   words.any{a.label.contains(it,true)}}?.pi
  val answer=act(Notification.Action.SEMANTIC_ACTION_CALL,"answer","accept")
  val decline=act(-1,"decline","reject","hang","end call","dismiss call")

  val isClock=sbn.packageName.contains("clock",true)||
   sbn.packageName.contains("timer",true)
  val chronometer=e.getBoolean("android.chronometerCountDown",false)||
   e.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER,false)
  // Promoted Live Update (Android 16 / One UI Now Bar): request
  // extra, or the system-set FLAG_PROMOTED_ONGOING (API 36 const,
  // inlined int -- safe to compare on older runtimes).
  val promoted=e.getBoolean("android.requestPromotedOngoing",false)||
   n.flags and Notification.FLAG_PROMOTED_ONGOING!=0
  val timeLike=Regex("""^\d{1,2}:\d{2}(:\d{2})?$""")
  val blob="$title $text $sub $shortCrit"
  // Samsung Clock's timer notification is custom-RemoteViews/Now-Bar:
  // chronometer extras, category, ongoing flag and actions are NOT
  // guaranteed, and it may arrive as a group summary or with the
  // system category -- both used to drop it BEFORE this check ever
  // ran (Gen S24: chip counting down, island on music). Any clock
  // notification with a timer signal that isn't a stopwatch or a
  // ringing/missed/upcoming alarm is a timer.
  val alarmOnly=(blob.contains("alarm",true)&&
   !blob.contains("timer",true)&&!chronometer&&
   !timeLike.matches(shortCrit))||
   blob.contains("missed",true)||blob.contains("upcoming",true)||
   act(-1,"snooze")!=null
  val isTimer=((isClock&&(sbn.isOngoing||promoted||chronometer||
   n.category==Notification.CATEGORY_ALARM||
   act(-1,"pause","resume","cancel")!=null||
   blob.contains("timer",true)||timeLike.matches(text)||
   timeLike.matches(title)||timeLike.matches(shortCrit)||
   e.containsKey(Notification.EXTRA_PROGRESS)))||
   (title.contains("timer",true)&&(chronometer||promoted)))&&
   !blob.contains("stopwatch",true)&&!alarmOnly
  val isCall=n.category==Notification.CATEGORY_CALL||
   (n.fullScreenIntent!=null&&(answer!=null||decline!=null))
  // Group summaries and system noise never peek -- but a timer/call
  // wearing either disguise (Samsung) must not be dropped here.
  if(!isTimer&&!isCall){
   if(n.flags and Notification.FLAG_GROUP_SUMMARY!=0)return
   if(isNoise(sbn,n,title,text))return}

  when{
   isCall->{
    val incoming=answer!=null
    val prev=IslandStore.activity("call:${sbn.packageName}") as? IslandState.Call
    // Elapsed must survive the ongoing-call notification's updates,
    // and start when incoming flips to ongoing -- not on every post.
    val started=when{
     incoming->0L
     prev!=null&&!prev.incoming&&prev.startedAtMs>0->prev.startedAtMs
     else->System.currentTimeMillis()}
    sources["call:${sbn.packageName}"]=sbn.key
    IslandStore.setActivity(IslandState.Call(
     title.ifBlank{appLabel(sbn.packageName).ifBlank{"Call"}},
     sbn.packageName,incoming,answer,decline,started))}
   isTimer->{
    val resume=act(-1,"resume")
    val paused=resume!=null
    // shortCrit first: Samsung's chip countdown is authoritative,
    // title/text may hold a wall-clock "ends at 1:22" instead.
    val (ends,exact)=timerEndMs(n,shortCrit,"$title $text $sub")
    // A timer is ALWAYS a Timer, even when Samsung hides the end
    // in RemoteViews and every extra is bare (Gen S24: expanded
    // island was a generic Live card -- app icon, "Timer",
    // "Timer running", huge empty black, no countdown, no
    // controls, because the fallback discarded the actions).
    // endsAtMs=0 = end unknowable: compact/expanded still render
    // the clock glyph, label and Pause/Cancel/Open Clock, and a
    // later post that reveals the end upgrades in place.
    if(sources["live:${sbn.packageName}"]==sbn.key){
     sources.remove("live:${sbn.packageName}")
     IslandStore.removeActivity("live:${sbn.packageName}")}
    val prev=IslandStore.activity("timer") as? IslandState.Timer
    val sameSource=sources["timer"]==sbn.key
    // Re-posts/rescans recompute ends from mm:ss text frozen at
    // post time; that text-derived end drifts later every scan,
    // so it may never push a known end later for the same
    // notification (countdown would reset instead of ticking).
    // Exact sources (chronometer base / epoch extra) may move it
    // -- that is a real extension. Unknown never erases known.
    val stable=when{
     ends<=0L->if(sameSource)prev?.endsAtMs?:0L else 0L
     prev!=null&&!prev.paused&&!paused&&sameSource&&
      prev.endsAtMs>System.currentTimeMillis()&&
      (kotlin.math.abs(prev.endsAtMs-ends)<2500||
       (!exact&&ends>prev.endsAtMs))->prev.endsAtMs
     else->ends}
    sources["timer"]=sbn.key
    IslandStore.setActivity(IslandState.Timer(stable,
     if(title.isBlank()||timeLike.matches(title))"Timer" else title,
     sbn.packageName,resume?:act(-1,"pause"),
     act(Notification.Action.SEMANTIC_ACTION_DELETE,
      "cancel","stop","delete","dismiss"),
     n.contentIntent,paused,
     if(paused)(stable-System.currentTimeMillis()).coerceAtLeast(0)
     else 0))}
   n.category==Notification.CATEGORY_TRANSPORT->Unit // media session owns it
   sbn.isOngoing||n.flags and Notification.FLAG_FOREGROUND_SERVICE!=0->{
    // Live Activity or nothing -- ongoing never peeks.
    val prog=e.getInt(Notification.EXTRA_PROGRESS,-1)
    val max=e.getInt(Notification.EXTRA_PROGRESS_MAX,0)
    val indeterminate=e.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE,false)
    val liveCat=n.category in listOf(Notification.CATEGORY_NAVIGATION,
     Notification.CATEGORY_PROGRESS,Notification.CATEGORY_ALARM)||
     n.category=="stopwatch"||n.category=="workout"
    val livePkg=listOf("maps","navigation","delivery","ride","uber","lyft",
     "doordash","swiggy","zomato","recorder","voice","stopwatch")
     .any{sbn.packageName.contains(it,true)}
    if(liveCat||livePkg||(max>0&&prog>0&&!indeterminate)||chronometer){
     sources["live:${sbn.packageName}"]=sbn.key
     IslandStore.setActivity(IslandState.Live(
      title=title.ifBlank{appLabel(sbn.packageName).ifBlank{"Live"}},
      text=text,pkg=sbn.packageName,
      progress=if(!indeterminate&&max>0&&prog>0)
       (prog*100L/max).toInt().coerceIn(1,100) else -1,
      openIntent=n.contentIntent,key="live:${sbn.packageName}"))}}
   else->{
    if(initial||!Prefs(this).peeks)return
    if(title.isBlank()&&text.isBlank())return
    // Silent / low-importance / DND-filtered: no heads-up, no peek.
    try{val ranking=Ranking();val map=currentRanking
     if(map!=null&&map.getRanking(sbn.key,ranking)){
      if(ranking.importance<NotificationManager.IMPORTANCE_DEFAULT)return
      if(!ranking.matchesInterruptionFilter())return}}
    catch(ex:Exception){}
    // Never peek over a call or Search (Apple: call wins).
    val cur=IslandStore.state.value
    if(cur is IslandState.Call||cur is IslandState.Search)return
    val sig="$title|$text"
    val now=System.currentTimeMillis()
    val seen=peekSeen[sbn.key]
    val showing=(IslandStore.currentTransient() as? IslandState.Peek)
     ?.takeIf{it.key=="peek:${sbn.key}"}
    if(seen!=null&&seen.first==sig)return // identical update re-post
    if(showing==null&&seen!=null&&now-seen.second<10_000)return // update spam
    peekSeen[sbn.key]=sig to (if(showing!=null)seen?.second?:now else now)
    if(peekSeen.size>64)peekSeen.remove(peekSeen.keys.first())
    val peek=IslandState.Peek(
     title=title.ifBlank{appLabel(sbn.packageName)},text=text,
     pkg=sbn.packageName,openIntent=n.contentIntent,
     // No dead buttons: reply actions needing typed input excluded.
     actions=acts.filter{!it.needsInput&&it.label.isNotBlank()}
      .take(2).map{it.label to it.pi},
     key="peek:${sbn.key}")
    IslandStore.showTransient(peek)
    if(showing==null){ // fresh peek gets a deadline; updates keep it
     dismiss?.let{handler.removeCallbacks(it)}
     lateinit var r:Runnable
     r=Runnable{when{
      (IslandStore.currentTransient() as? IslandState.Peek)?.key!=peek.key->Unit
      IslandStore.expanded.value->handler.postDelayed(r,4000)
      else->IslandStore.dismissTransient(
       IslandStore.currentTransient())}}
     dismiss=r;handler.postDelayed(r,5000)}}}}

 private fun appLabel(pkg:String):String=try{
  val ai=packageManager.getApplicationInfo(pkg,0)
  packageManager.getApplicationLabel(ai).toString()}catch(e:Exception){""}

 /** Timer end + whether it is EXACT (chronometer/epoch) or
  * text-derived (mm:ss frozen at post time). Samsung Clock posts
  * bare extras -- title "Timer", no text, no shortCriticalText --
  * and keeps the countdown in its custom RemoteViews, so scavenge
  * in order: Notification.when (epoch target, or elapsed-realtime
  * chronometer base), Long extras (epoch, or elapsed base under a
  * chronometer/end/target key), RemoteViews chronometer base via
  * reflection, then mm:ss in ANY string extra or RemoteViews text.
  * Never fabricate: no signal -> 0, UI renders label+controls. */
 private fun timerEndMs(n:Notification,title:String,text:String):Pair<Long,Boolean>{
  val now=System.currentTimeMillis()
  val elapsed=android.os.SystemClock.elapsedRealtime()
  fun epoch(v:Long)=v>now&&v-now<24*3600_000L
  fun base(v:Long)=v>elapsed&&v-elapsed<24*3600_000L&&v<now
  if(epoch(n.`when`))return n.`when` to true
  if(base(n.`when`))return (now+(n.`when`-elapsed)) to true
  try{for(k in n.extras.keySet()){val v=n.extras.get(k)
   if(v is Long){
    if(epoch(v))return v to true
    if(base(v)&&listOf("chronometer","base","end","target","trigger")
      .any{k.contains(it,true)})
     return (now+(v-elapsed)) to true}}}catch(e:Exception){}
  // RemoteViews scavenger: chronometer base (exact) + texts.
  val rvTexts=mutableListOf<String>()
  for(rv in listOf(n.contentView,n.bigContentView,n.headsUpContentView)){
   if(rv==null)continue
   try{
    val f=rv.javaClass.getDeclaredField("mActions");f.isAccessible=true
    val actions=f.get(rv) as? List<*>?:continue
    for(a in actions){if(a==null)continue
     var cls:Class<*>?=a.javaClass
     while(cls!=null&&cls!=Any::class.java){
      for(field in cls.declaredFields){
       try{field.isAccessible=true;val v=field.get(a)
        if(v is CharSequence&&v.isNotBlank())rvTexts.add(v.toString())
        if(v is Long&&a.javaClass.simpleName.contains("Chronometer",true)&&
         base(v))return (now+(v-elapsed)) to true
       }catch(e:Exception){}}
      cls=cls.superclass}}
   }catch(e:Exception){}}
  val strings=mutableListOf("$title $text")
  try{for(k in n.extras.keySet()){
   (n.extras.get(k) as? CharSequence)?.let{strings.add(it.toString())}}}
  catch(e:Exception){}
  strings.addAll(rvTexts)
  val m=Regex("""(?:(\d+):)?(\d{1,2}):(\d{2})""")
  for(str in strings){
   val hit=m.find(str)?:continue
   // Wall-clock "ends at 1:46 PM" is not a countdown.
   val around=str.substring(maxOf(0,hit.range.first-4),
    minOf(str.length,hit.range.last+4))
   if(around.contains("AM",true)||around.contains("PM",true)||
    around.contains("at ",true))continue
   val h=hit.groupValues[1].toLongOrNull()?:0
   val mm=hit.groupValues[2].toLong();val ss=hit.groupValues[3].toLong()
   if(mm>59||ss>59)continue
   val total=(h*3600+mm*60+ss)*1000
   if(total in 1000..24*3600_000L)return (now+total) to false}
  return 0L to false}

 override fun onNotificationRemoved(sbn:StatusBarNotification){
  peekSeen.remove(sbn.key) // a re-post after removal is a new peek
  // Source-matched: only the creating notification removes its activity.
  for(key in listOf("call:${sbn.packageName}","live:${sbn.packageName}","timer")){
   if(sources[key]==sbn.key){sources.remove(key)
    IslandStore.removeActivity(key)}}
  val t=IslandStore.currentTransient()
  if(t is IslandState.Peek&&t.key=="peek:${sbn.key}"){
   dismiss?.let{handler.removeCallbacks(it)}
   IslandStore.dismissTransient(t)}}}
