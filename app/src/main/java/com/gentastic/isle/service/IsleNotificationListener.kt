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
 // Lazy + applicationContext: a Service property initializer runs
 // before attachBaseContext, so touching SharedPreferences through
 // `this` here crashed listener creation (v0.17.0 screenshots CI).
 private val privacy by lazy{PrivacyMonitor(applicationContext)}
 private var dismiss:Runnable?=null
 /** activity key -> sbn.key that created it (source-matched removal). */
 private val pruneMisses=mutableMapOf<String,Int>()
 private val sources=mutableMapOf<String,String>()
 /** Identity (package + normalised label) of the timer
  * currently in the store, for TimerEndPolicy: alternate
  * posts of one timer share an identity even though their
  * notification keys differ. */
 private var timerIdentity:String?=null
 /** Last fresh-post snapshot remaining for paused detection:
  * (identity, remainingMs, atMs). A running timer's fresh
  * posts count down; identical remaining across fresh posts
  * well apart means the countdown is frozen, i.e. paused,
  * even when no Resume action is offered. Rescans never
  * feed this -- their text is frozen at the original post
  * by construction and would false-positive every timer. */
 private var lastFreshSnapshot:Triple<String,Long,Long>?=null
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
  if(p.enabled&&(android.provider.Settings.canDrawOverlays(
    this@IsleNotificationListener)||
   IsleAccessibilityService.connected))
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
     if(key=="timer"){timerIdentity=null;lastFreshSnapshot=null}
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
  privacy.ensureGnss()
  val p=Prefs(this)
  if(p.enabled&&(android.provider.Settings.canDrawOverlays(this)||
   IsleAccessibilityService.connected))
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
  // Screen recording indicator (never capture): Samsung capture /
  // system recorder ongoing notification with stop/pause/record
  // signal. Screenshot toolbar from same package has no such
  // ongoing stop action, so it does not false-positive.
  val recPkg=sbn.packageName=="com.samsung.android.app.smartcapture"||
   sbn.packageName.startsWith("com.android.systemui")
  val recSignal=blob.contains("record",true)||
   acts.any{it.label.contains("stop",true)||it.label.contains("pause",true)}
  if(recPkg&&sbn.isOngoing&&recSignal){
   if(Prefs(applicationContext).indRecording){
    sources["recording"]=sbn.key
    // Preserve the first-seen start: Samsung reposts this
    // notification and postTime refreshes, which reset the
    // elapsed clock to a few seconds mid-recording.
    val prevRec=IslandStore.allActivities.value
     .filterIsInstance<IslandState.Recording>()
     .firstOrNull{!it.voice}
    IslandStore.setActivity(IslandState.Recording(0,
     startedAtMs=prevRec?.startedAtMs?.takeIf{it>0}
      ?:if(sbn.postTime>0)sbn.postTime
      else System.currentTimeMillis(),
     pkg=sbn.packageName,
     stopAction=act(-1,"stop","done","finish","end")
      ?:acts.firstOrNull{!it.label.contains("pause",true)}?.pi,
     pauseAction=act(-1,"pause"),
     openIntent=n.contentIntent))}
   return}
  // Voice recorder: ongoing mic recording from a recorder app
  // is a Recording activity (elapsed + stop), not a generic
  // Live card with a truncated label.
  val voicePkg=sbn.packageName.contains("voicenote",true)||
   sbn.packageName.contains("voice.recorder",true)||
   sbn.packageName.contains("soundrecorder",true)||
   sbn.packageName.contains("audio.recorder",true)
  val voiceSignal=voicePkg||(blob.contains("voice recording",true)||
   (blob.contains("recording",true)&&
    act(-1,"stop","pause")!=null&&
    sbn.packageName.contains("record",true)))
  if(sbn.isOngoing&&voiceSignal&&!isClock){
   sources["voice-recording"]=sbn.key
   val elapsedMatch=Regex("(\\d{1,2}):(\\d{2})(?::(\\d{2}))?")
    .find("$title $text $shortCrit")
   val elapsedMs=elapsedMatch?.let{m->
    val a=m.groupValues[1].toLong();val b=m.groupValues[2].toLong()
    val c=m.groupValues[3].toLongOrNull()
    (if(c!=null)a*3600+b*60+c else a*60+b)*1000L}?:0L
   IslandStore.setActivity(IslandState.Recording(0,
    startedAtMs=System.currentTimeMillis()-elapsedMs,
    voice=true,pkg=sbn.packageName,
    stopAction=act(-1,"stop","save","finish"),
    pauseAction=act(-1,"pause"),
    openIntent=n.contentIntent))
   return}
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
  val isStopwatch=isClock&&(blob.contains("stopwatch",true)||n.category=="stopwatch")
  val isTimer=((isClock&&(sbn.isOngoing||promoted||chronometer||
   hasOngoingExtras||
   n.category==Notification.CATEGORY_ALARM||
   act(-1,"pause","resume","cancel")!=null||
   blob.contains("timer",true)||timeLike.matches(text)||
   timeLike.matches(title)||timeLike.matches(shortCrit)||
   timeLike.matches(primaryInfo)||timeLike.matches(secondaryInfo)||
   e.containsKey(Notification.EXTRA_PROGRESS)))||
   (title.contains("timer",true)&&(chronometer||promoted)))&&
   !isStopwatch&&!alarmOnly
  // Ringing timer/alarm: category alarm, a full-screen intent
  // from a clock app, snooze/stop actions, or finished wording.
  // This is the auto-expanded focus state, not a timer counting
  // down and not a generic live card. Upcoming/missed alarms
  // are explicitly not ringing.
  val snoozeAct=act(-1,"snooze","repeat")
  val stopAct=act(Notification.Action.SEMANTIC_ACTION_DELETE,
   "stop","dismiss","turn off","cancel")
  val ringingWording=blob.contains("timer finished",true)||
   blob.contains("time's up",true)||blob.contains("times up",true)||
   (blob.contains("alarm",true)&&
    !blob.contains("upcoming",true)&&!blob.contains("missed",true)&&
    (snoozeAct!=null||stopAct!=null||
     n.category==Notification.CATEGORY_ALARM||
     n.fullScreenIntent!=null))
  val isRinging=n.category!=Notification.CATEGORY_CALL&&
   (n.category==Notification.CATEGORY_ALARM&&
     (snoozeAct!=null||stopAct!=null||n.fullScreenIntent!=null||
      ringingWording)||
    (isClock&&(snoozeAct!=null||ringingWording)&&
     (sbn.isOngoing||n.fullScreenIntent!=null||
      n.category==Notification.CATEGORY_ALARM)))
  val isCall=n.category==Notification.CATEGORY_CALL||
   (n.fullScreenIntent!=null&&(answer!=null||decline!=null))
  // Group summaries and system noise never peek -- but a timer/call
  // wearing either disguise (Samsung) must not be dropped here.
  if(!isTimer&&!isCall&&!isRinging){
   if(n.flags and Notification.FLAG_GROUP_SUMMARY!=0)return
   if(isNoise(sbn,n,title,text))return}

  when{
   isStopwatch->{
    val t=Regex("(\\d{1,2}:\\d{2}(?::\\d{2})?)").find(text)?.value
     ?:Regex("(\\d{1,2}:\\d{2}(?::\\d{2})?)").find(title)?.value.orEmpty()
    val elapsed=Regex("(\\d{1,2}):(\\d{2})(?::(\\d{2}))?").find(t)?.let{m->val a=m.groupValues[1].toLong();val b=m.groupValues[2].toLong();val c=m.groupValues[3].toLongOrNull();(if(c!=null)a*3600+b*60+c else a*60+b)*1000L}?:0L
    val prev=IslandStore.activity("live:${sbn.packageName}") as? IslandState.Live
    val swPaused0=act(-1,"resume","start")!=null&&act(-1,"pause")==null
    val startMs=if(swPaused0)System.currentTimeMillis()-elapsed
     else prev?.takeIf{it.startedAtMs>0&&it.subText.equals("Stopwatch",true)&&!it.paused}?.startedAtMs?:(System.currentTimeMillis()-elapsed)
    sources["live:${sbn.packageName}"]=sbn.key
    // Paused = a Resume/Start action is offered (running
    // offers Pause); actions ride along so the expanded
    // pause/reset/play/X controls fire the real Clock actions.
    val swPaused=act(-1,"resume","start")!=null&&
     act(-1,"pause")==null
    IslandStore.setActivity(IslandState.Live(
     title=title.ifBlank{"Stopwatch"},text=t.ifBlank{text.ifBlank{"Running"}},
     pkg=sbn.packageName,progress=-1,openIntent=n.contentIntent,
     paused=swPaused,
     key="live:${sbn.packageName}",subText="Stopwatch",startedAtMs=startMs,
     actions=acts.filter{!it.needsInput&&it.label.isNotBlank()}
      .map{it.label to it.pi}))
   }
   isCall->{
    val incoming=answer!=null
    val prev=IslandStore.activity("call:${sbn.packageName}") as? IslandState.Call
    // Elapsed must survive the ongoing-call notification's updates,
    // and start when incoming flips to ongoing -- not on every post.
    val started=when{
     incoming->0L
     prev!=null&&!prev.incoming&&prev.startedAtMs>0->prev.startedAtMs
     else->System.currentTimeMillis()}
    val avatarPath=saveCallAvatar(n,sbn.packageName).ifBlank{prev?.avatarPath.orEmpty()}
    sources["call:${sbn.packageName}"]=sbn.key
    IslandStore.setActivity(IslandState.Call(
     title.ifBlank{appLabel(sbn.packageName).ifBlank{"Call"}},
     sbn.packageName,incoming,answer,decline,started,avatarPath,
     openIntent=n.contentIntent,
     speakerAction=act(-1,"speaker")))}
   isRinging->{
    sources["ringing"]=sbn.key
    // The countdown activity it replaces must not linger under
    // the ringing focus or resurface after dismissal.
    if(sources["timer"]!=null&&sources["timer"]!=sbn.key){
     sources.remove("timer");timerIdentity=null
     IslandStore.removeActivity("timer")}
    val alarm=blob.contains("alarm",true)&&
     !blob.contains("timer",true)
    IslandStore.setActivity(IslandState.Ringing(
     label=title.ifBlank{if(alarm)"Alarm" else "Timer"},
     pkg=sbn.packageName,stopAction=stopAct,
     snoozeAction=snoozeAct,openIntent=n.contentIntent,
     alarm=alarm,
     timeText=listOf(shortCrit,title,text)
      .firstOrNull{timeLike.matches(it.trim())}?.trim()
      .orEmpty()))}
   isTimer->{
    val resume=act(-1,"resume")
    val pauseAct=act(-1,"pause")
    val label=timerLabel(title,text,
     primaryInfo.ifBlank{secondaryInfo},timeLike)
    val identity=TimerEndPolicy.identity(sbn.packageName,label)
    // Paused detection, strongest signal first: a Resume
    // action; explicit paused wording with no Pause action
    // offered (a running timer offers Pause, a paused one
    // does not); a frozen snapshot across fresh posts. The
    // wording check requires the absence of Pause so a label
    // like "Paused workout timer" on a running timer cannot
    // freeze the island.
    val pausedWording=pauseAct==null&&resume==null&&
     listOf(title,text,sub,primaryInfo,secondaryInfo)
      .any{Regex("(?i)\\bpaused\\b").containsMatchIn(it)}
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
    val nowMs=System.currentTimeMillis()
    // Frozen-snapshot paused detection (fresh posts only, see
    // lastFreshSnapshot): same identity, same snapshot
    // remaining, at least 10s apart, and no Pause action --
    // a running countdown cannot legitimately do that.
    val snapshotRemaining=if(!exact&&ends>nowMs)ends-nowMs else 0L
    val frozen=pauseAct==null&&resume==null&&!initial&&
     snapshotRemaining>0L&&lastFreshSnapshot?.let{
      it.first==identity&&
      kotlin.math.abs(it.second-snapshotRemaining)<=1000L&&
      nowMs-it.third>=10_000L}==true
    if(!initial&&snapshotRemaining>0L)
     lastFreshSnapshot=Triple(identity,snapshotRemaining,nowMs)
    val paused=resume!=null||pausedWording||frozen
    // End resolution is source-independent (TimerEndPolicy):
    // alternate posts and rescans re-parse countdown text
    // frozen at post time, and that snapshot may never push
    // a known end later whichever notification it came from.
    // Exact ends are validated there before they may move a
    // known end, and unknown never erases a known future end
    // (the bare second clock post used to overwrite the
    // scavenged countdown with a bare label).
    // Alternate posts of one timer do not always carry the
    // same label (one says the timer's name, another just
    // "Timer"): when either side is generic and the package
    // matches, it is the same timer, not a new identity
    // whose snapshot may push the end later.
    val effectiveIdentity=
     if(prev!=null&&prev.pkg==sbn.packageName&&timerIdentity!=null&&
      (label.equals("Timer",true)||
       prev.label.equals("Timer",true)))timerIdentity!!
     else identity
    val resolved=TimerEndPolicy.resolve(
     prevEndsAtMs=prev?.endsAtMs?:0L,
     prevPaused=prev?.paused==true,
     prevRemainingMs=prev?.remainingMs?:0L,
     prevIdentity=if(prev!=null)timerIdentity else null,
     identity=effectiveIdentity,newEndsAtMs=ends,exact=exact,
     paused=paused,freshPost=!initial,nowMs=nowMs)
    timerIdentity=effectiveIdentity
    sources["timer"]=sbn.key
    IslandStore.setActivity(IslandState.Timer(
     // Paused with unknown remaining: endsAtMs=0 (unknown),
     // never a stale end the UI/lockscreen could format as
     // a fabricated 0:00. TimerEndPolicy already returns 0
     // there; this keeps the invariant local and obvious.
     if(paused&&resolved.remainingMs<=0L)0L
     else resolved.endsAtMs,
     label,sbn.packageName,resume?:pauseAct,
     act(Notification.Action.SEMANTIC_ACTION_DELETE,
      "cancel","stop","delete","dismiss"),
     n.contentIntent,paused,resolved.remainingMs))}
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
      //  title="100 m Â· Turn left toward X" (or "Head north",
      //        "Starting navigationâ€¦") -- heading/manoeuvre
      //  text=null; subText="Arrive 7:53 pm" -- ETA
      //  shortCriticalText="100 m" -- distance to next turn
      //  progress/max=metres travelled / route metres, so the
      //        percent is ROUTE progress (~1% at trip start),
      //        never an ETA. Compact showed that "1%", or
      //        truncated "Arrivâ€¦" when progress was 0.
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
      val summary=Regex("(?i)^(\\d+\\s*min)\\s*[·•-]\\s*(\\d+(?:[.,]\\d+)?\\s*(?:km|mi|m))\\b.*").find(title)
      val instr=listOf(text,sub,title).firstOrNull{Regex("(?i)\\b(head|turn|continue|merge|exit|keep|bear|roundabout)\\b").containsMatchIn(it)&&!it.contains("ETA",true)}
      val heading=(instr?:titleParts?.groupValues?.get(2)?.trim()
       ?:if(summary!=null)"Directions" else title).ifBlank{"Directions"}
      // ETA: subText first ("Arrive 7:53 pm"), else an
      // arrive/ETA phrase in text/title. etaText strips the
      // prefix so the compact slot shows "7:53 pm" whole.
      val etaRaw=listOf(sub,text,title).firstOrNull{
       it.contains("arriv",true)||it.contains("eta",true)}.orEmpty()
      val etaLabel=etaRaw.trim()
      // Slot token only: a summary like "11 min \u00b7 4.6 km \u00b7
      // 12:23 AM ETA" must never become the compact text.
      val etaText=Regex("""(?i)(\d{1,2}:\d{2}\s*(?:am|pm))""")
       .find(etaLabel)?.groupValues?.get(1)?.trim()
       ?:Regex("""(?i)(\d+\s*min)""").find(etaLabel)
        ?.groupValues?.get(1)?.trim().orEmpty()
      // Remaining route distance only for Maps, where progress
      // units are metres; other nav apps may use percent/feet,
      // and inventing a distance from those would be fabrication.
      val remaining=summary?.groupValues?.get(2)?.trim()?:if(sbn.packageName=="com.google.android.apps.maps"&&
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
       etaText=etaText,etaLabel=if(etaText.contains(':'))"Arrive $etaText" else etaText,headingText=heading,
       distanceText=distance,remainingText=remaining,
       routeProgress=pct,subText=sub))
     }else IslandStore.setActivity(IslandState.Live(
      title=title.ifBlank{appLabel(sbn.packageName).ifBlank{"Live"}},
      text=text,pkg=sbn.packageName,
      progress=if(pct>0)pct else -1,
      openIntent=n.contentIntent,key="live:${sbn.packageName}",
      subText=sub,
      actions=acts.filter{!it.needsInput&&it.label.isNotBlank()}
       .take(3).map{it.label to it.pi},
      startedAtMs=if(sbn.postTime>0)sbn.postTime else 0L))}}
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
     val queuedAt=System.currentTimeMillis()
     r=Runnable{when{
      IslandStore.isQueuedTransient(peek.key)->
       if(System.currentTimeMillis()-queuedAt>20_000)
        IslandStore.dropQueuedTransient(peek.key)
       else handler.postDelayed(r,1500)
      (IslandStore.currentTransient() as? IslandState.Peek)?.key!=peek.key->Unit
      IslandStore.expanded.value->handler.postDelayed(r,4000)
      else->IslandStore.dismissTransient(
       IslandStore.currentTransient())}}
     dismiss=r;handler.postDelayed(r,5000)}}}}

 private fun saveCallAvatar(n:Notification,pkg:String):String{
  try{
   val icon = n.getLargeIcon() ?: return ""
   val d = icon.loadDrawable(this) ?: return ""
   val size = 128
   val bmp = android.graphics.Bitmap.createBitmap(size,size,android.graphics.Bitmap.Config.ARGB_8888)
   val c = android.graphics.Canvas(bmp)
   d.setBounds(0,0,size,size); d.draw(c)
   val f = java.io.File(cacheDir,"call_avatar_.png")
   java.io.FileOutputStream(f).use{ bmp.compress(android.graphics.Bitmap.CompressFormat.PNG,90,it) }
   bmp.recycle()
   return f.absolutePath
  }catch(e:Exception){ return "" }
 }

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
  for(key in listOf("call:${sbn.packageName}","live:${sbn.packageName}","timer","recording","voice-recording","ringing")){
   if(sources[key]==sbn.key){
    sources.remove(key)
    android.os.Handler(android.os.Looper.getMainLooper())
     .postDelayed({
      if(sources[key]==null){
       if(key=="timer"){timerIdentity=null;lastFreshSnapshot=null}
       IslandStore.removeActivity(key)}},
       // Ringing clears fast after dismissal (<=300ms rule).
       if(key=="ringing")120L
       else if(key=="timer"||key=="recording"||
        key=="voice-recording")300L else 600L)}}
  val t=IslandStore.currentTransient()
  if(t is IslandState.Peek&&t.key=="peek:${sbn.key}"){
   dismiss?.let{handler.removeCallbacks(it)}
   IslandStore.dismissTransient(t)}}}

/** Privacy-indicator detection for IslandStore.privacy, hosted by
 * the notification listener because it is the system-bound,
 * always-alive component. No new dangerous permissions:
 *  - AppOpsManager.startWatchingActive for camera / record-audio /
 *    fine+coarse location ops (best-effort: some builds restrict
 *    watching other apps' ops, hence the fallbacks below; own
 *    package is excluded so Isle's own mic stays dark).
 *  - CameraManager availability: a camera another app holds is
 *    unavailable. (Also fires if the sensor-privacy toggle blocks
 *    the camera -- a false dot there is the known cost.)
 *  - AudioManager recording callback: any active recording config
 *    not owned by Isle (owner read reflectively, best-effort).
 *  - GnssStatus started/stopped, only if fine-location permission
 *    is ALREADY held -- it is not declared/requested for this.
 * SensorPrivacyManager is deliberately unused: it reports the
 * privacy-toggle state, not in-use, and its listener needs a
 * privileged permission.
 *
 * Latch defence: every signal is timestamped and cross-checked
 * on a slow recheck while anything is lit, because a missed
 * "stopped" callback used to latch the mic dot on forever.
 *  - Mic is authoritative from the active recording
 *    configurations list, re-read on each recheck; an app-ops
 *    mic entry with no matching recording config expires.
 *  - Camera availability is re-registered periodically while
 *    a camera reads unavailable; registration replays the
 *    current unavailable set, so a camera that freed without
 *    a callback clears after one cycle (the old value is held
 *    through the replay grace window, so no flicker).
 *  - App-ops camera/location entries expire when their
 *    corroborating signal (camera unavailable / GNSS active)
 *    is absent and the entry is old; a genuinely long camera
 *    or navigation session keeps its corroboration.
 *  - GNSS has a heartbeat: satellite-status callbacks arrive
 *    about once a second while it runs, so silence expires it.
 * Emission respects the per-indicator preferences: a disabled
 * indicator is never published, and toggling one off clears
 * its dot immediately via the preference listener. */
private class PrivacyMonitor(private val ctx:android.content.Context){
 private val handler=Handler(Looper.getMainLooper())
 // Created in start(), never in the constructor: the owning
 // service may not have a base context yet at construction time.
 private lateinit var prefs:Prefs
 private var prefListener:
  android.content.SharedPreferences.OnSharedPreferenceChangeListener?=null
 private var started=false
 // key -> first-seen ms. Timestamps drive the expiry rules.
 private val appOpsActive=mutableMapOf<String,Long>()
 private val camerasUnavailable=mutableMapOf<String,Long>()
 private var micRecording=false
 private var gnssActive=false
 private var gnssHeartbeatMs=0L
 private var lastCameraReregisterMs=0L
 // Cameras held across an availability replay grace window,
 // so the published dot never flickers while re-registering.
 private var cameraReplayHold:Set<String> =emptySet()
 private fun publish(){
  fun op(prefix:String)=appOpsActive.keys.any{it.startsWith(prefix)}
  IslandStore.setPrivacy(
   camera=prefs.indCamera&&(op(android.app.AppOpsManager.OPSTR_CAMERA)||
    camerasUnavailable.isNotEmpty()||cameraReplayHold.isNotEmpty()),
   mic=prefs.indMic&&(op(android.app.AppOpsManager.OPSTR_RECORD_AUDIO)||
    micRecording),
   location=prefs.indLocation&&
    (op(android.app.AppOpsManager.OPSTR_FINE_LOCATION)||
    op(android.app.AppOpsManager.OPSTR_COARSE_LOCATION)||gnssActive||(IslandStore.primary.value as? IslandState.Live)?.let{it.headingText.isNotBlank()||it.etaLabel.isNotBlank()}==true))
  scheduleRecheck()}
 private val recheck=object:Runnable{override fun run(){
  if(!started)return
  val now=System.currentTimeMillis()
  // Mic: the recording-config list is authoritative.
  refreshMic()
  val micOps=appOpsActive.keys.filter{
   it.startsWith(android.app.AppOpsManager.OPSTR_RECORD_AUDIO)}
  if(!micRecording)micOps.forEach{key->
   // No live recording behind this op entry: it latched.
   if(now-(appOpsActive[key]?:now)>15_000L)appOpsActive.remove(key)}
  // Camera app-ops without an unavailable camera expire; a
  // real camera session holds the device unavailable.
  if(camerasUnavailable.isEmpty()){
   val camOps=appOpsActive.keys.filter{
    it.startsWith(android.app.AppOpsManager.OPSTR_CAMERA)}
   camOps.forEach{key->
    if(now-(appOpsActive[key]?:now)>30_000L)appOpsActive.remove(key)}}
  // Location app-ops without GNSS expire slowly: network
  // location has no GNSS heartbeat, so the window is long,
  // but a one-off fix must not dot the island all day.
  if(!gnssActive){
   val locOps=appOpsActive.keys.filter{
    it.startsWith(android.app.AppOpsManager.OPSTR_FINE_LOCATION)||
    it.startsWith(android.app.AppOpsManager.OPSTR_COARSE_LOCATION)}
   locOps.forEach{key->
    if(now-(appOpsActive[key]?:now)>900_000L)appOpsActive.remove(key)}}
  // GNSS heartbeat silence means it stopped without telling us.
  if(gnssActive&&now-gnssHeartbeatMs>20_000L)gnssActive=false
  // Camera availability replay: re-registering replays the
  // currently-unavailable set. Hold the published value
  // through a grace window, then accept whatever replayed.
  if(camerasUnavailable.isNotEmpty()&&
   now-lastCameraReregisterMs>45_000L){
   lastCameraReregisterMs=now
   val held=camerasUnavailable.toMap()
   cameraReplayHold=held.keys
   try{val cam=ctx.getSystemService(
     android.hardware.camera2.CameraManager::class.java)
    cam?.unregisterAvailabilityCallback(cameraCallback)
    camerasUnavailable.clear()
    cam?.registerAvailabilityCallback(ctx.mainExecutor,cameraCallback)
    handler.postDelayed({
     cameraReplayHold=emptySet()
     if(started&&camerasUnavailable.isEmpty()&&
      held.isNotEmpty()){
      // Nothing replayed: every held camera freed silently.
      // The clear stands; publish the corrected state.
      publish()}
     else if(started){
      // Still held (replayed, possibly a subset): keep the
      // replayed set with its original timestamps.
      held.forEach{(id,at)->
       if(camerasUnavailable.containsKey(id))
        camerasUnavailable[id]=at}
      publish()}},1500)
   }catch(e:Exception){
    cameraReplayHold=emptySet()
    camerasUnavailable.putAll(held)}}
  publish()}}
 private fun scheduleRecheck(){
  handler.removeCallbacks(recheck)
  if(started&&(appOpsActive.isNotEmpty()||
   camerasUnavailable.isNotEmpty()||cameraReplayHold.isNotEmpty()||micRecording||gnssActive))
   handler.postDelayed(recheck,10_000L)}
 private fun refreshMic(){
  try{val am=ctx.getSystemService(
    android.media.AudioManager::class.java)
   micRecording=am?.activeRecordingConfigurations
    ?.any{!isOwnRecording(it)}==true}catch(e:Exception){}}
 private fun isOwnRecording(
  c:android.media.AudioRecordingConfiguration):Boolean{
  // Client package/uid are not public API on all builds.
  try{val m=c.javaClass.getMethod("getClientPackageName")
   if(m.invoke(c)==ctx.packageName)return true}catch(e:Exception){}
  try{val m=c.javaClass.getMethod("getClientUid")
   if((m.invoke(c) as? Int)==android.os.Process.myUid())return true}
  catch(e:Exception){}
  return false}
 private val appOpsListener=
  android.app.AppOpsManager.OnOpActiveChangedListener{op,uid,pkg,active->
   if(pkg!=ctx.packageName){
    val k="$op|$uid|$pkg"
    if(active)appOpsActive.putIfAbsent(k,System.currentTimeMillis())
    else appOpsActive.remove(k)
    publish()}}
 private val cameraCallback=
  object:android.hardware.camera2.CameraManager.AvailabilityCallback(){
   override fun onCameraAvailable(id:String){
    camerasUnavailable.remove(id);publish()}
   override fun onCameraUnavailable(id:String){
    camerasUnavailable.putIfAbsent(id,System.currentTimeMillis())
    publish()}}
 private val recordingCallback=
  object:android.media.AudioManager.AudioRecordingCallback(){
   override fun onRecordingConfigChanged(
    configs:MutableList<android.media.AudioRecordingConfiguration>){
    micRecording=configs.any{!isOwnRecording(it)};publish()}}
 private val gnssCallback=object:android.location.GnssStatus.Callback(){
  override fun onStarted(){
   gnssActive=true;gnssHeartbeatMs=System.currentTimeMillis();publish()}
  override fun onStopped(){gnssActive=false;publish()}
  override fun onSatelliteStatusChanged(
   status:android.location.GnssStatus){
   gnssHeartbeatMs=System.currentTimeMillis()
   if(!gnssActive){gnssActive=true;publish()}}}
 fun start(){
  if(started)return;started=true
  if(!::prefs.isInitialized)prefs=Prefs(ctx)
  // Toggling an indicator off clears its dot at once, and
  // toggling it back on republishes the live state.
  prefListener=prefs.listen{k->
   if(k==null||k=="indMic"||k=="indCamera"||k=="indLocation")
    publish()}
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
  refreshMic();ensureGnss();publish()}
 private var gnssRegistered=false
 fun ensureGnss(){
  if(gnssRegistered)return
  if(ctx.checkSelfPermission("android.permission.ACCESS_FINE_LOCATION")==android.content.pm.PackageManager.PERMISSION_GRANTED||ctx.checkSelfPermission("android.permission.ACCESS_COARSE_LOCATION")==android.content.pm.PackageManager.PERMISSION_GRANTED)
   try{ctx.getSystemService(android.location.LocationManager::class.java)?.registerGnssStatusCallback(ctx.mainExecutor,gnssCallback);gnssRegistered=true}catch(e:Exception){}}
 fun stop(){
  if(!started)return;started=false
  handler.removeCallbacks(recheck)
  prefListener?.let{prefs.unlisten(it)};prefListener=null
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
