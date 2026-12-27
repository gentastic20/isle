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
 private val privacy=PrivacyMonitor(this)
 private var dismiss:Runnable?=null
 /** activity key -> sbn.key that created it (source-matched removal). */
 private val pruneMisses=mutableMapOf<String,Int>()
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
  // Same missed-event class for media: session callback raced, or
  // notification access was granted after MediaRepo started.
  MediaRepo.refreshActive()
  scanActive();handler.postDelayed(this,20_000)}}
 private fun scanActive(){
  val act=try{activeNotifications}catch(e:Exception){null}?:return
  act.forEach{handle(it,initial=true)}
  // Prune activities whose notification vanished without a removal
  // callback reaching us (same missed-event class as above).
  val keys=act.map{it.key}.toSet()
  // Two consecutive scans must miss a source before pruning:
  // one transient/incomplete snapshot (listener rebind) was
  // vanishing live activities at random.
  for(key in sources.keys.toList()){
   if(sources[key] !in keys){
    val misses=(pruneMisses[key]?:0)+1
    if(misses>=2){pruneMisses.remove(key);sources.remove(key)
     IslandStore.removeActivity(key)}
    else pruneMisses[key]=misses}
   else pruneMisses.remove(key)}}

 override fun onListenerConnected(){
  privacy.start()
  // Timer/call/live started before we connected (or before an app
  // update restarted us) never re-posts: scan what's already live.
  // Activities only -- peeking the whole backlog is wrong.
  scanActive()
  handler.removeCallbacks(rescan);handler.postDelayed(rescan,20_000)
  val p=Prefs(this)
  if(p.enabled&&android.provider.Settings.canDrawOverlays(this))
   IslandService.start(this)}
 override fun onListenerDisconnected(){
  privacy.stop()
  handler.removeCallbacks(rescan)
  // Listener rebinds are routine on some OEM builds: keep
  // live activities and let the reconnect scan prune what
  // actually ended. Instant removal here read as the island
  // randomly disappearing.
  peekSeen.clear()}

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
  // Samsung / Android 16 ongoing-activity (Now Bar / Live Update)
  // private extras: android.ongoingActivityNoti.* -- primaryInfo
  // often holds the chip countdown ("14:56") and
  // chronometerRemoteViewTag marks a RemoteViews chronometer.
  // Values may be nested in a Bundle, so walk one level of bundles.
  fun ongoingExtra(name:String):String{
   extra(name).takeIf{it.isNotBlank()}?.let{return it}
   try{for(k in e.keySet()){
    val b=e.get(k) as? android.os.Bundle?:continue
    b.getCharSequence(name)?.toString()?.trim()
     ?.takeIf{it.isNotBlank()}?.let{return it}}}catch(ex:Exception){}
   return ""}
  val primaryInfo=ongoingExtra("android.ongoingActivityNoti.primaryInfo")
   .ifBlank{ongoingExtra("android.ongoingActivityNoti.nowbarPrimaryInfo")}
  // Samsung Clock puts the label in nowbarPrimaryInfo ("Timer")
  // and the status/countdown text in secondaryInfo -- reading
  // only primaryInfo missed the one string that can carry the
  // remaining time. chronometerRemoteViewTag likewise marks a
  // RemoteViews chronometer whose base timerEndMs scavenges.
  val secondaryInfo=ongoingExtra("android.ongoingActivityNoti.secondaryInfo")
   .ifBlank{ongoingExtra("android.ongoingActivityNoti.nowbarSecondaryInfo")}
   .ifBlank{ongoingExtra("android.ongoingActivityNoti.nowbarSecondaryInfo")}
  val hasOngoingExtras=try{e.keySet().any{
   it.contains("ongoingActivity",true)}}catch(ex:Exception){false}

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
  val blob="$title $text $sub $shortCrit $primaryInfo $secondaryInfo"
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
   hasOngoingExtras||
   n.category==Notification.CATEGORY_ALARM||
   act(-1,"pause","resume","cancel")!=null||
   blob.contains("timer",true)||timeLike.matches(text)||
   timeLike.matches(title)||timeLike.matches(shortCrit)||
   timeLike.matches(primaryInfo)||timeLike.matches(secondaryInfo)||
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
    // Chip/primaryInfo first: when the status chip shows a time,
    // the island must show that countdown, never a bare "Timer".
    val (ends,exact)=timerEndMs(n,
     listOf(shortCrit,secondaryInfo,primaryInfo,title,text,sub))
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
    val nowMs=System.currentTimeMillis()
    val stable=when{
     // Unknown never erases a KNOWN FUTURE end for the same
     // notification -- but a known end already in the past is
     // stale/fabricated, not knowledge: keeping it froze the
     // island on a fake red "0:00". Past end + unknown = unknown.
     // Unknown never erases a known future end, even from a
     // DIFFERENT notification key: Samsung Clock posts more
     // than one clock notification (Now Bar + summary), and
     // the bare second post used to overwrite the scavenged
     // countdown with a bare "Timer" (compact truncating to
     // "Tim" beside the lens).
     ends<=0L->if(prev!=null&&!prev.paused&&
      prev.endsAtMs>nowMs)prev.endsAtMs else 0L
     ends<=nowMs->0L
     prev!=null&&!prev.paused&&!paused&&sameSource&&
      prev.endsAtMs>nowMs&&
      (kotlin.math.abs(prev.endsAtMs-ends)<2500||
       (!exact&&ends>prev.endsAtMs))->prev.endsAtMs
     else->ends}
    // Paused remaining: parsed snapshot wins; if this post hides
    // it, keep the previous paused remaining instead of dropping
    // to a bare label. Running end likewise never regresses to
    // unknown for the same notification (stable, above).
    val remaining=when{
     !paused->0L
     ends>0L->(ends-System.currentTimeMillis()).coerceAtLeast(0)
     sameSource&&prev?.paused==true->prev.remainingMs
     else->0L}
    sources["timer"]=sbn.key
    IslandStore.setActivity(IslandState.Timer(
     // Paused with unknown remaining: endsAtMs=0 (unknown), never
     // a stale/stable end the UI/lockscreen could format as 0:00.
     when{paused&&remaining>0->nowMs+remaining
      paused->0L
      else->stable},
     timerLabel(title,text,primaryInfo.ifBlank{secondaryInfo},timeLike),
     sbn.packageName,resume?:act(-1,"pause"),
     act(Notification.Action.SEMANTIC_ACTION_DELETE,
      "cancel","stop","delete","dismiss"),
     n.contentIntent,paused,remaining))}
   n.category==Notification.CATEGORY_TRANSPORT->{
    // Media session owns the state, but the notification often
    // carries the cover art the session metadata lacks: hand the
    // large icon to MediaRepo as its art fallback, and re-query
    // the session (its callback may have raced this post).
    val bmp=(try{e.getParcelable(Notification.EXTRA_LARGE_ICON)
     as? android.graphics.Bitmap}catch(ex:Exception){null})
     ?:try{n.getLargeIcon()?.loadDrawable(this)?.let{d->
      val b=android.graphics.Bitmap.createBitmap(
       d.intrinsicWidth.coerceIn(1,512),d.intrinsicHeight.coerceIn(1,512),
       android.graphics.Bitmap.Config.ARGB_8888)
      val cv=android.graphics.Canvas(b)
      d.setBounds(0,0,b.width,b.height);d.draw(cv);b}}
     catch(ex:Exception){null}
    MediaRepo.noteNotificationArt(sbn.packageName,title,bmp)
    MediaRepo.refreshActive()}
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
     val pct=if(!indeterminate&&max>0&&prog>=0)
      (prog*100L/max).toInt().coerceIn(0,100) else -1
     val isNav=n.category==Notification.CATEGORY_NAVIGATION||
      sbn.packageName=="com.google.android.apps.maps"
     if(isNav){
      // Google Maps navigation notification, field by field:
      //  title="100 m · Turn left toward X" (or "Head north",
      //        "Starting navigation…") -- heading/manoeuvre
      //  text=null; subText="Arrive 7:53 pm" -- ETA
      //  shortCriticalText="100 m" -- distance to next turn
      //  progress/max=metres travelled / route metres, so the
      //        percent is ROUTE progress (~1% at trip start),
      //        never an ETA. Compact showed that "1%", or
      //        truncated "Arriv…" when progress was 0.
      // Decompose once here: compact gets etaText/heading,
      // expanded gets etaLabel + routeProgress bar, and the
      // generic progress field stays -1 so no renderer can
      // mistake route percent for the compact value.
      val distRe=Regex(
       """^\s*([0-9]+(?:[.,][0-9]+)?\s*(?:m|km|ft|mi|yd))\s*[·•\-–]\s*(.+)$""")
      val titleParts=distRe.find(title)
      val distance=shortCrit.takeIf{
       it.matches(Regex("""[0-9]+(?:[.,][0-9]+)?\s*(m|km|ft|mi|yd)"""))}
       ?:titleParts?.groupValues?.get(1)?.trim().orEmpty()
      val heading=(titleParts?.groupValues?.get(2)?.trim()
       ?:title).ifBlank{appLabel(sbn.packageName).ifBlank{"Navigation"}}
      // ETA: subText first ("Arrive 7:53 pm"), else an
      // arrive/ETA phrase in text/title. etaText strips the
      // prefix so the compact slot shows "7:53 pm" whole.
      val etaRaw=listOf(sub,text,title).firstOrNull{
       it.contains("arriv",true)||it.contains("eta",true)}.orEmpty()
      val etaLabel=etaRaw.trim()
      val etaText=etaLabel.replace(
       Regex("""(?i)^.*?\b(?:arrive|arriving|eta)\b[:\s]*"""),"")
       .trim().ifBlank{etaLabel}
      // Remaining route distance only for Maps, where progress
      // units are metres; other nav apps may use percent/feet,
      // and inventing a distance from those would be fabrication.
      val remaining=if(sbn.packageName=="com.google.android.apps.maps"&&
       !indeterminate&&max>prog&&prog>=0){
       val metres=max-prog
       val imperial=distance.endsWith("ft")||distance.endsWith("mi")||
        distance.endsWith("yd")
       when{
        imperial->{
         val miles=metres/1609.344
         if(miles>=0.1)String.format("%.1f mi",miles)
         else "${(metres*3.28084).toInt()} ft"}
        metres>=1000->String.format("%.1f km",metres/1000.0)
        else->"$metres m"}}else ""
      IslandStore.setActivity(IslandState.Live(
       title=heading,
       // text carries the slot-sized ETA (existing compact
       // renderer shows text when progress<0); expanded detail
       // is etaLabel/remainingText/headingText below.
       text=etaText.ifBlank{distance},
       pkg=sbn.packageName,progress=-1,
       openIntent=n.contentIntent,key="live:${sbn.packageName}",
       etaText=etaText,etaLabel=etaLabel,headingText=heading,
       distanceText=distance,remainingText=remaining,
       routeProgress=pct,subText=sub))
     }else IslandStore.setActivity(IslandState.Live(
      title=title.ifBlank{appLabel(sbn.packageName).ifBlank{"Live"}},
      text=text,pkg=sbn.packageName,
      progress=if(pct>0)pct else -1,
      openIntent=n.contentIntent,key="live:${sbn.packageName}",
      subText=sub))}}
   else->{
    if(initial||!Prefs(this).peeks)return
    if(title.isBlank()&&text.isBlank())return
    // Silent / low-importance / DND-filtered: no heads-up, no peek.
    try{val ranking=Ranking();val map=currentRanking
     if(map!=null&&map.getRanking(sbn.key,ranking)){
      if(ranking.importance<NotificationManager.IMPORTANCE_DEFAULT)return
      if(!ranking.matchesInterruptionFilter())return}}
    catch(ex:Exception){}
    // Never peek over a call or the (deprecated) Search state.
    val cur=IslandStore.state.value
    if(cur is IslandState.Call)return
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

 /** Label for a timer: real title, else the non-time part of
  * primaryInfo/text ("Pasta - 14:56" -> "Pasta"), else "Timer".
  * The countdown itself rides endsAtMs/remainingMs, so a known
  * chip time never renders as a bare label. */
 private fun timerLabel(title:String,text:String,primaryInfo:String,
  timeLike:Regex):String{
  if(title.isNotBlank()&&!timeLike.matches(title))return title
  for(src in listOf(primaryInfo,text)){
   val cleaned=src.replace(Regex("[0-9]{1,3}:[0-9]{2}(:[0-9]{2})?"),"")
    .replace(Regex("(?i)[0-9]+ *(h|hr|hours?|m|min|minutes?|s|sec|seconds?)"),"")
    .trim(' ','-','|',':')
   if(cleaned.length in 2..40&&
    !cleaned.contains("timer running",true)&&
    !cleaned.contains("remaining",true))return cleaned}
  return "Timer"}

 /** Timer end + whether it is EXACT (chronometer base / epoch
  * extra, may move on re-post) or a snapshot (mm:ss text or
  * remaining-ms frozen at post time, may never push a known end
  * later -- see stable logic in handle()).
  * Samsung Clock posts bare standard extras and keeps the
  * countdown in private ongoing-activity extras and/or custom
  * RemoteViews, so scavenge in order:
  *  1. Long/Int extras, ongoing-activity keys first: epoch end,
  *     elapsed-realtime chronometer base, epoch-seconds.
  *  2. Notification.when (epoch target or chronometer base) and
  *     the chronometer/show-chronometer extras via (1).
  *  3. Remaining/duration snapshot extras.
  *  4. RemoteViews chronometer base via reflection (content,
  *     big, heads-up, and any RemoteViews hiding in extras --
  *     e.g. under an ongoingActivityNoti key).
  *  5. Countdown text: shortCriticalText / primaryInfo first,
  *     then title/text, then any string extra, then RemoteViews
  *     text. Colon (14:56, 1:04:56, 90:00) and unit (14m 56s)
  *     forms; wall-clock "ends at 1:46 PM" is rejected.
  * Never fabricate: no signal -> 0, UI renders label+controls. */
 private fun timerEndMs(n:Notification,
  priorityTexts:List<String>):Pair<Long,Boolean>{
  val now=System.currentTimeMillis()
  val elapsed=android.os.SystemClock.elapsedRealtime()
  val dayMs=24*3600_000L
  fun epoch(v:Long)=v>now&&v-now<dayMs
  fun elapsedBase(v:Long)=v>elapsed&&v-elapsed<dayMs
  fun score(key:String):Int{
   val k=key.lowercase()
   return when{
    "ongoingactivity" in k||"primaryinfo" in k||
     "shortcritical" in k||"nowbar" in k->0
    "chronometer" in k->1
    "end" in k||"target" in k||"trigger" in k||
     "remaining" in k||"countdown" in k->2
    else->5}}
  val strings=mutableListOf<Pair<Int,String>>()
  priorityTexts.forEachIndexed{i,t->
   if(t.isNotBlank())strings.add((-10+i) to t)}
  val longs=mutableListOf<Triple<Int,String,Long>>()
  val rvs=mutableListOf<android.widget.RemoteViews>()
  fun walk(b:android.os.Bundle,prefix:String,depth:Int){
   if(depth>3)return
   for(k in try{b.keySet()}catch(e:Exception){emptySet()}){
    val v=try{b.get(k)}catch(e:Exception){null}?:continue
    val key=prefix+k
    when(v){
     is CharSequence->if(v.isNotBlank()){
      strings.add(score(key) to v.toString())
      // Epoch/base values sometimes ride as numeric strings.
      v.toString().trim().toLongOrNull()?.let{
       longs.add(Triple(score(key),key,it))}}
     is Long->longs.add(Triple(score(key),key,v))
     is Int->longs.add(Triple(score(key),key+"#int",v.toLong()))
     is android.os.Bundle->walk(v,"$key.",depth+1)
     is android.widget.RemoteViews->rvs.add(v)
     is Array<*>->for(item in v)when(item){
      is android.os.Bundle->walk(item,"$key.",depth+1)
      is CharSequence->if(item.isNotBlank())
       strings.add(score(key) to item.toString())
      else->Unit}
     else->Unit}}}
  try{walk(n.extras,"",0)}catch(e:Exception){}
  listOf(n.contentView,n.bigContentView,n.headsUpContentView)
   .filterNotNull().forEach{rvs.add(it)}
  // NEVER fabricate an end from an arbitrary extra: Samsung
  // bundles carry style/count/index ints and unrelated epochs
  // (ongoingActivityNoti.style=1 read as "1s remaining" froze
  // the island on 0:00). A numeric end is trusted ONLY under a
  // key that names an end/base/chronometer, and never under a
  // start/created/posted key (that epoch is in the past or is
  // some other event entirely).
  val baseHints=listOf("chronometer","base","endtime","end_time",
   "target","trigger","deadline","finish","expir")
  val rejectHints=listOf("start","created","posted","style",
   "index","progress")
  for((_,key,v) in longs.sortedBy{it.first}){
   val lk=key.lowercase()
   if(rejectHints.any{it in lk})continue
   val hinted=baseHints.any{it in lk}||
    ("ongoingactivity" in lk&&v>1_000_000_000L)
   if(!hinted)continue
   if(epoch(v))return v to true
   if(key.endsWith("#int")&&epoch(v*1000))return (v*1000) to true
   if(elapsedBase(v))return (now+(v-elapsed)) to true}
  // Notification.when is the chronometer base ONLY when a
  // chronometer is actually declared (showChronometer /
  // countDown / Samsung chronometerRemoteViewTag); otherwise
  // it is a post/schedule time and trusting a future one
  // fabricates a countdown.
  val chronDeclared=try{
   n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER,false)||
   n.extras.getBoolean("android.chronometerCountDown",false)||
   n.extras.keySet().any{it.contains("chronometer",true)}}
   catch(e:Exception){false}
  if(chronDeclared){
   if(epoch(n.`when`))return n.`when` to true
   if(elapsedBase(n.`when`))return (now+(n.`when`-elapsed)) to true}
  for((_,key,v) in longs.sortedBy{it.first}){
   val lk=key.lowercase()
   // Explicit remaining/duration keys ONLY. An int under a
   // generic ongoing-activity key is style/count metadata
   // (style=1 -> fake 1s -> 0:00), never a duration.
   if(rejectHints.any{it in lk})continue
   if(listOf("remaining","duration","countdown","timeleft",
     "time_left","leftms","left_ms","remain")
     .none{it in lk})continue
   val ms=if(key.endsWith("#int")){
    // Int snapshot is seconds, and only under a key that says
    // so or names the remaining time itself.
    if(v in 1..86_400)v*1000 else continue}else v
   if(ms in 1000..dayMs)return (now+ms) to false}
  // RemoteViews INFLATE scavenger (the reflection path below
  // is dead on modern target SDKs -- non-SDK reflection is
  // blocked): some OEM clock notifications carry the countdown
  // only as a Chronometer inside a RemoteViews, rendered by
  // SystemUI into its chip. Inflating with our context and
  // reading the public base/isCountDown is the supported way
  // to recover that end. Texts are harvested too.
  for(rv in rvs.distinct()){
   try{
    val root=rv.apply(this@IsleNotificationListener,
     android.widget.FrameLayout(this@IsleNotificationListener))
    val stack=mutableListOf<android.view.View>(root)
    while(stack.isNotEmpty()){
     val v=stack.removeAt(stack.lastIndex)
     if(v is android.widget.Chronometer){
      val base=v.base
      if(v.isCountDown&&elapsedBase(base))
       return (now+(base-elapsed)) to true
      if(epoch(base))return base to true}
     if(v is android.widget.TextView){
      val t=v.text?.toString()?.trim().orEmpty()
      if(t.isNotBlank())strings.add(3 to t)}
     if(v is android.view.ViewGroup)
      for(i in 0 until v.childCount)stack.add(v.getChildAt(i))}
   }catch(e:Exception){}}
  // RemoteViews scavenger: chronometer base (exact) + texts.
  for(rv in rvs.distinct()){
   val actions=try{
    var cls:Class<*>?=rv.javaClass;var found:List<*>?=null
    while(cls!=null&&found==null){
     found=try{val f=cls.getDeclaredField("mActions")
      f.isAccessible=true;f.get(rv) as? List<*>}
      catch(e:Exception){null}
     cls=cls.superclass}
    found}catch(e:Exception){null}?:continue
   for(a in actions){
    if(a==null)continue
    val isChron=a.javaClass.simpleName.contains("Chronometer",true)
    var method="";var countDown:Boolean?=null
    val longFields=mutableListOf<Pair<String,Long>>()
    var cls:Class<*>?=a.javaClass
    while(cls!=null&&cls!=Any::class.java){
     for(field in cls.declaredFields){
      try{field.isAccessible=true;val v=field.get(a)
       when{
        v is CharSequence&&field.name=="methodName"->
         method=v.toString()
        v is CharSequence&&(field.name=="text"||
         field.name=="value")&&v.isNotBlank()->
         strings.add(3 to v.toString())
        v is Long->longFields.add(field.name to v)
        v is Boolean&&field.name.contains("countdown",true)->
         countDown=v
        else->Unit}
      }catch(e:Exception){}}
     cls=cls.superclass}
    val baseLike=isChron||method.contains("setBase",true)||
     method.contains("setChronometer",true)
    if(baseLike)for((fname,v) in longFields){
     if(fname!="base"&&fname!="value"&&!isChron)continue
     // A count-up chronometer base in the past is elapsed time,
     // not an end; elapsedBase() already rejects it.
     if(countDown==false&&v<=elapsed)continue
     if(epoch(v))return v to true
     if(elapsedBase(v))return (now+(v-elapsed)) to true}}}
  val colon=Regex("(?:([0-9]+):)?([0-9]{1,3}):([0-9]{2})")
  val unit=Regex("(?i)([0-9]+) *(hours?|hrs?|h|minutes?|mins?|m|seconds?|secs?|s)(?![a-z])")
  for((score,str) in strings.sortedBy{it.first}){
   // Countdown text is trusted from priority/now-bar/
   // chronometer/end keys (score<=2: shortCriticalText,
   // secondaryInfo, primaryInfo, title/text/sub). A random
   // string extra only counts if the WHOLE string is a
   // countdown -- an embedded "1:30" in some other field is
   // not a timer end, and guessing one fabricates 0:00s.
   val whole=str.trim()
   if(score>2&&!whole.matches(Regex("[0-9]{1,3}:[0-9]{2}(:[0-9]{2})?"))&&
    !whole.matches(Regex("(?i)[0-9]+[hms]( +[0-9]+[hms])*")))continue
   for(hit in colon.findAll(str)){
    val around=str.substring(maxOf(0,hit.range.first-6),
     minOf(str.length,hit.range.last+5))
    // Wall-clock "ends at 1:46 PM" is not a countdown.
    if(around.contains("AM",true)||around.contains("PM",true)||
     around.contains("at ",true)||around.contains("ends",true))continue
    val h=hit.groupValues[1].toLongOrNull()?:0
    val mm=hit.groupValues[2].toLong()
    val ss=hit.groupValues[3].toLong()
    if(ss>59||(hit.groupValues[1].isNotEmpty()&&mm>59))continue
    val total=(h*3600+mm*60+ss)*1000
    if(total in 1000..dayMs)return (now+total) to false}
   val parts=unit.findAll(str).toList()
   if(parts.isNotEmpty()){
    val longUnit=parts.any{it.groupValues[2].length>1}
    val bare=str.trim().matches(
     Regex("(?i)[0-9]+[hms]( +[0-9]+[hms])*"))
    if(longUnit||parts.size>=2||bare){
     var total=0L
     for(part in parts){
      val v=part.groupValues[1].toLongOrNull()?:continue
      total+=v*when(part.groupValues[2].lowercase()[0]){
       'h'->3600_000L;'m'->60_000L;else->1000L}}
     if(total in 1000..dayMs)return (now+total) to false}}}
  return 0L to false}
 override fun onNotificationRemoved(sbn:StatusBarNotification){
  peekSeen.remove(sbn.key) // a re-post after removal is a new peek
  // Source-matched removal with a grace period: Samsung (and
  // media apps) remove+repost the same ongoing notification
  // on updates; instant removal made the island randomly
  // vanish and pop back. If the same source re-posts within
  // the grace window, sources[key] is set again and the
  // pending removal no-ops.
  for(key in listOf("call:${sbn.packageName}","live:${sbn.packageName}","timer")){
   if(sources[key]==sbn.key){
    sources.remove(key)
    android.os.Handler(android.os.Looper.getMainLooper())
     .postDelayed({
      if(sources[key]==null)IslandStore.removeActivity(key)},1800)}}
  val t=IslandStore.currentTransient()
  if(t is IslandState.Peek&&t.key=="peek:${sbn.key}"){
   dismiss?.let{handler.removeCallbacks(it)}
   IslandStore.dismissTransient(t)}}}

/** Privacy-indicator detection for IslandStore.privacy, hosted by
 * the notification listener because it is the system-bound,
 * always-alive component. Event-driven only, no polling, and no
 * new dangerous permissions:
 *  - AppOpsManager.startWatchingActive for camera / record-audio /
 *    fine+coarse location ops (best-effort: some builds restrict
 *    watching other apps' ops, hence the fallbacks below; own
 *    package is excluded so Isle's own assistant mic stays dark).
 *  - CameraManager availability: a camera another app holds is
 *    unavailable. (Also fires if the sensor-privacy toggle blocks
 *    the camera -- a false dot there is the known cost.)
 *  - AudioManager recording callback: any active recording config
 *    not owned by Isle (owner read reflectively, best-effort).
 *  - GnssStatus started/stopped, only if fine-location permission
 *    is ALREADY held -- it is not declared/requested for this.
 * SensorPrivacyManager is deliberately unused: it reports the
 * privacy-toggle state, not in-use, and its listener needs a
 * privileged permission. */
private class PrivacyMonitor(private val ctx:android.content.Context){
 private val handler=Handler(Looper.getMainLooper())
 private var started=false
 private val appOpsActive=mutableSetOf<String>()
 private val camerasUnavailable=mutableSetOf<String>()
 private var micRecording=false
 private var gnssActive=false
 private fun publish(){
  fun op(prefix:String)=appOpsActive.any{it.startsWith(prefix)}
  IslandStore.setPrivacy(
   camera=op(android.app.AppOpsManager.OPSTR_CAMERA)||
    camerasUnavailable.isNotEmpty(),
   mic=op(android.app.AppOpsManager.OPSTR_RECORD_AUDIO)||micRecording,
   location=op(android.app.AppOpsManager.OPSTR_FINE_LOCATION)||
    op(android.app.AppOpsManager.OPSTR_COARSE_LOCATION)||gnssActive)}
 private val appOpsListener=
  android.app.AppOpsManager.OnOpActiveChangedListener{op,uid,pkg,active->
   if(pkg!=ctx.packageName){
    val k="$op|$uid|$pkg"
    if(active)appOpsActive.add(k) else appOpsActive.remove(k)
    publish()}}
 private val cameraCallback=
  object:android.hardware.camera2.CameraManager.AvailabilityCallback(){
   override fun onCameraAvailable(id:String){
    camerasUnavailable.remove(id);publish()}
   override fun onCameraUnavailable(id:String){
    camerasUnavailable.add(id);publish()}}
 private val recordingCallback=
  object:android.media.AudioManager.AudioRecordingCallback(){
   override fun onRecordingConfigChanged(
    configs:MutableList<android.media.AudioRecordingConfiguration>){
    micRecording=configs.any{!isOwn(it)};publish()}
   private fun isOwn(c:android.media.AudioRecordingConfiguration):Boolean{
    // Client package/uid are not public API on all builds.
    try{val m=c.javaClass.getMethod("getClientPackageName")
     if(m.invoke(c)==ctx.packageName)return true}catch(e:Exception){}
    try{val m=c.javaClass.getMethod("getClientUid")
     if((m.invoke(c) as? Int)==android.os.Process.myUid())return true}
    catch(e:Exception){}
    return false}}
 private val gnssCallback=object:android.location.GnssStatus.Callback(){
  override fun onStarted(){gnssActive=true;publish()}
  override fun onStopped(){gnssActive=false;publish()}}
 fun start(){
  if(started)return;started=true
  try{ctx.getSystemService(android.app.AppOpsManager::class.java)
   ?.startWatchingActive(arrayOf(
    android.app.AppOpsManager.OPSTR_CAMERA,
    android.app.AppOpsManager.OPSTR_RECORD_AUDIO,
    android.app.AppOpsManager.OPSTR_FINE_LOCATION,
    android.app.AppOpsManager.OPSTR_COARSE_LOCATION),
    ctx.mainExecutor,appOpsListener)}catch(e:Exception){}
  try{ctx.getSystemService(
   android.hardware.camera2.CameraManager::class.java)
   ?.registerAvailabilityCallback(ctx.mainExecutor,cameraCallback)}
  catch(e:Exception){}
  try{ctx.getSystemService(android.media.AudioManager::class.java)
   ?.registerAudioRecordingCallback(recordingCallback,handler)}
  catch(e:Exception){}
  if(ctx.checkSelfPermission(
   "android.permission.ACCESS_FINE_LOCATION")==
   android.content.pm.PackageManager.PERMISSION_GRANTED)
   try{ctx.getSystemService(android.location.LocationManager::class.java)
    ?.registerGnssStatusCallback(ctx.mainExecutor,gnssCallback)}
   catch(e:Exception){}}
 fun stop(){
  if(!started)return;started=false
  try{ctx.getSystemService(android.app.AppOpsManager::class.java)
   ?.stopWatchingActive(appOpsListener)}catch(e:Exception){}
  try{ctx.getSystemService(
   android.hardware.camera2.CameraManager::class.java)
   ?.unregisterAvailabilityCallback(cameraCallback)}catch(e:Exception){}
  try{ctx.getSystemService(android.media.AudioManager::class.java)
   ?.unregisterAudioRecordingCallback(recordingCallback)}catch(e:Exception){}
  try{ctx.getSystemService(android.location.LocationManager::class.java)
   ?.unregisterGnssStatusCallback(gnssCallback)}catch(e:Exception){}
  appOpsActive.clear();camerasUnavailable.clear()
  micRecording=false;gnssActive=false
  IslandStore.setPrivacy(PrivacyState())}}
