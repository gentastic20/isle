package com.gentastic.isle.data
import android.app.PendingIntent
import android.graphics.Bitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.roundToInt

/**
 * Apple presentation model (HIG Live Activities):
 *  - Compact: one Live Activity, leading+trailing slots either side of camera.
 *  - Minimal: several activities; primary attached, next as detached bubble.
 *  - Expanded: touch-and-hold (or alert); 371x84-160pt, radius 44, black opaque.
 *  - Transient alerts (peek/charging/lock/...) preempt, then the previous
 *    activity returns -- never stomped/lost.
 * Priority: Call > Timer > Media > Live (nav/delivery/recording/...).
 */
typealias PeekAction = Pair<String, PendingIntent>

sealed interface IslandState{
 val key:String
 val priority:Int
 data object Idle:IslandState{
  override val key:String="Idle"
  override val priority:Int=0}
 data class Media(val title:String,val artist:String,val playing:Boolean,val art:Bitmap?=null,
  val pkg:String="",val positionMs:Long=0,val durationMs:Long=0):IslandState{
  override val key:String="media"
  override val priority:Int=60}
 data class Peek(val title:String,val text:String,val pkg:String="",
  val openIntent:PendingIntent?=null,
  val actions:List<PeekAction> = emptyList(),
  override val key:String="peek"):IslandState{
  override val priority:Int=0}
 /** Ongoing Live Activity from another app: navigation, delivery, ride,
  * sports, recording, download... (ongoing notification, not media/timer/call). */
 data class Live(val title:String,val text:String,val pkg:String="",
  val progress:Int=-1,val openIntent:PendingIntent?=null,
  // Paused timer fallback (end unknowable): dormant like a
  // paused Timer, retires to empty after 10s.
  val paused:Boolean=false,
  override val key:String="live",
  // Timer fallback (end time unknowable, e.g. Samsung RemoteViews)
  // passes 80 so it still beats Media like a real Timer would --
  // at the default 40 it was invisible behind music (Gen S24).
  override val priority:Int=40,
  // Navigation decomposition (Google Maps ongoing notification:
  // title="100 m · Turn left toward X", text=null,
  // subText="Arrive 7:53 pm", shortCriticalText="100 m",
  // progress/progressMax=metres travelled/route metres).
  // Compact must show heading/ETA, NEVER route progress: at trip
  // start progress is ~1%, which read as a bogus "1%" ETA, and
  // the raw subText truncated to "Arriv…" in the trailing slot.
  // So for navigation progress stays -1 and the route percent
  // rides routeProgress (expanded bar only); etaText is the
  // slot-sized ETA with the "Arrive" prefix already stripped.
  /** Slot-sized ETA, e.g. "7:53 pm" (no "Arrive" prefix). */
  val etaText:String="",
  /** Full ETA line, e.g. "Arrive 7:53 pm". */
  val etaLabel:String="",
  /** Manoeuvre/heading, e.g. "Turn left toward MG Road". */
  val headingText:String="",
  /** Distance to the next manoeuvre, e.g. "100 m". */
  val distanceText:String="",
  /** Route distance remaining, e.g. "4.2 km" (Maps metres only). */
  val remainingText:String="",
  /** Navigation route percent 0..100, -1 unknown. Expanded bar
   * only -- never a compact-slot value. */
  val routeProgress:Int=-1,
  /** Raw EXTRA_SUB_TEXT, kept for expanded/detail rendering. */
  val subText:String=""):IslandState
 data class Alert(val label:String,val value:String="",val icon:String=""):IslandState{
  override val key:String="Alert"
  override val priority:Int=0}
 data class Call(val name:String,val pkg:String="",val incoming:Boolean=true,
  val answer:PendingIntent?=null,val decline:PendingIntent?=null,
  val startedAtMs:Long=0):IslandState{
  override val key:String="call:$pkg"
  override val priority:Int=100}
 // endsAtMs=0: end unknowable (Samsung RemoteViews timer, bare
 // extras) -- still a Timer with label+controls, never a generic
 // Live card. A later post revealing the end upgrades in place.
 data class Timer(val endsAtMs:Long,val label:String="Timer",val pkg:String="",
  val pauseAction:PendingIntent?=null,val cancelAction:PendingIntent?=null,
  val openIntent:PendingIntent?=null,val paused:Boolean=false,
  val remainingMs:Long=0):IslandState{
  override val key:String="timer"
  override val priority:Int=80}
 /** Assistant session: phase listening|thinking|speaking|error,
  * live transcript, spoken answer, mic level 0..1 for the wave. */
 data class Assistant(val phase:String="listening",val transcript:String="",
  val response:String="",val level:Float=0.3f):IslandState{
  override val key:String="Assistant"
  override val priority:Int=0}
}

/** Privacy indicators: another app is using camera / mic /
 * location right now. Rendered as dots beside the pill by the
 * UI slice; detection lives in IsleNotificationListener
 * (app-ops active watch + camera/mic/GNSS callbacks). */
data class PrivacyState(val camera:Boolean=false,
 val mic:Boolean=false,val location:Boolean=false)

/** Pure window-frame arithmetic for the centre-anchored island.
 *
 * The shell centre is the window centre, so a frame is fully
 * described by its centre, width and height. Widths are forced
 * even and the centre is rounded once: x is then an exact
 * integer and x + width / 2 is the same centre at every tier
 * width. With odd widths the rounded x alternated by half a
 * pixel between tiers, which read as a sideways step when a
 * presentation opened or closed. Callers must write x, y,
 * width and height into the layout params before the single
 * relayout call, so the window manager never presents a frame
 * with a new width at the old x (or the reverse). */
object IslandWindowGeometry{
 data class Frame(val x:Int,val y:Int,val width:Int,val height:Int){
  val centreX:Int get()=x+width/2}
 /** Smallest even width at least [widthPx] (at least 2). */
 fun evenWidth(widthPx:Int):Int=
  maxOf(2,if(widthPx%2==0)widthPx else widthPx+1)
 /** Frame centred on [centreXPx]; no clamping to the display,
  * so a near-full-width window keeps its centre instead of
  * being pushed inside the display edge. */
 fun frame(centreXPx:Float,yPx:Int,widthPx:Int,heightPx:Int):Frame{
  val w=evenWidth(widthPx)
  return Frame(centreXPx.roundToInt()-w/2,yPx,w,maxOf(1,heightPx))}
 /** Frame for an activity window, which the platform may clamp
  * to the display: width capped to the display and x kept
  * inside it, centre preserved whenever that fits. */
 fun clampedFrame(centreXPx:Float,yPx:Int,widthPx:Int,heightPx:Int,
  displayWidthPx:Int):Frame{
  val w=minOf(evenWidth(widthPx),evenWidth(displayWidthPx))
  val x=(centreXPx.roundToInt()-w/2)
   .coerceIn(0,maxOf(0,displayWidthPx-w))
  return Frame(x,yPx,w,maxOf(1,heightPx))}
 /** Frame to present immediately on a tier change: grow to the
  * target at once (the shell springs inside, never clipped),
  * but never shrink yet -- the closing morph needs the room
  * until it settles. Centre and top always follow the target,
  * so growth and the later shrink share one centre. */
 fun immediate(current:Frame?,target:Frame):Frame{
  if(current==null)return target
  val w=evenWidth(maxOf(current.width,target.width))
  return Frame(target.centreX-w/2,target.y,w,
   maxOf(current.height,target.height))}
 fun needsShrink(current:Frame,target:Frame):Boolean=
  current.width>target.width||current.height>target.height}

/** Countdown display arithmetic. The displayed second is the
 * floor of the remaining time, matching the system chronometer:
 * 5.9s remaining reads 0:05, not the 0:06 a ceiling produced,
 * which made the island run a second behind the clock app.
 * Ticks are scheduled on the end-time second boundary (the
 * instant the remaining time crosses a whole second), never on
 * a fixed one-second delay from composition, so the display
 * changes in step with the chronometer instead of drifting. */
object TimerDisplay{
 fun floorSeconds(remainingMs:Long):Long=
  if(remainingMs<=0L)0L else remainingMs/1000L
 fun remainingMs(endsAtMs:Long,nowMs:Long):Long=
  maxOf(0L,endsAtMs-nowMs)
 /** Delay until the floored display next changes: the remaining
  * time modulo one second, plus one millisecond so the tick
  * lands just past the boundary, when the floor has actually
  * dropped. Always in 1..1000 while time remains. */
 fun nextTickDelayMs(endsAtMs:Long,nowMs:Long):Long{
  val remaining=endsAtMs-nowMs
  if(remaining<=0L)return 0L
  return remaining%1000L+1L}
 fun format(remainingMs:Long):String{
  val s=floorSeconds(remainingMs)
  return if(s>=3600L)"${s/3600}:${(s%3600/60).toString().padStart(2,'0')}:"+
   (s%60).toString().padStart(2,'0')
  else "${s/60}:${(s%60).toString().padStart(2,'0')}"}}

/** When the lockscreen pill may exist at all: only while locked,
 * only for a real live activity, and never after the user has
 * dismissed it for this lock session. Idle, transient alerts
 * and peeks leave the normal lockscreen completely alone. */
object LockPillPolicy{
 fun isLiveActivity(s:IslandState?):Boolean=
  s is IslandState.Media||s is IslandState.Timer||
  s is IslandState.Live||s is IslandState.Call
 fun shouldShow(locked:Boolean,dismissed:Boolean,
  primary:IslandState?):Boolean=
  locked&&!dismissed&&isLiveActivity(primary)}

/** Compact timer tap routing. A tap opens the clock app; a hold
 * expands (handled by the pill gestures). The pill opens the
 * timer's own intent or package when it has one, so the service
 * fallback only fires when neither route exists -- otherwise a
 * timer with no launchable package swallowed the tap. */
object TimerTapPolicy{
 fun shouldOpenClockFallback(compact:Boolean,hasOpenIntent:Boolean,
  packageLaunchable:Boolean):Boolean=
  compact&&!hasOpenIntent&&!packageLaunchable}

object IslandStore{
 /** Package currently in the foreground (usage-stats poll in
  * IslandService; null = unknown/no access). An activity whose
  * own app is on screen is suppressed -- media playing inside
  * the player app, a timer inside Clock, navigation inside
  * Maps: the app itself is the interface, the island would be
  * a duplicate. It returns the moment the user leaves for
  * home/recents/another app. Incoming calls always show. */
 val foregroundPkg=MutableStateFlow<String?>(null)
 @Synchronized fun setForegroundPkg(pkg:String?){
  if(foregroundPkg.value==pkg)return
  foregroundPkg.value=pkg;recompute()}
 private fun pkgOf(s:IslandState):String=when(s){
  is IslandState.Media->s.pkg;is IslandState.Live->s.pkg
  is IslandState.Timer->s.pkg;is IslandState.Call->s.pkg
  is IslandState.Peek->s.pkg;else->""}
 private fun suppressed(s:IslandState):Boolean{
  val fg=foregroundPkg.value?:return false
  if(fg.isBlank()||pkgOf(s)!=fg)return false
  // Incoming call is the one thing that must break through
  // its own app; everything else waits until the app leaves.
  return !(s is IslandState.Call&&s.incoming)}
 /** Live privacy-indicator state; see [PrivacyState]. */
 val privacy=MutableStateFlow(PrivacyState())
 fun setPrivacy(state:PrivacyState){privacy.value=state}
 fun setPrivacy(camera:Boolean,mic:Boolean,location:Boolean){
  privacy.value=PrivacyState(camera,mic,location)}
 /** What the island shows right now (transient ?: primary activity ?: Idle). */
 val state=MutableStateFlow<IslandState>(IslandState.Idle)
 /** Second activity, shown as Apple's detached minimal bubble. */
 val secondary=MutableStateFlow<IslandState?>(null)
 /** Highest-priority activity (transients never overwrite it). */
 val primary=MutableStateFlow<IslandState?>(null)
 val expanded=MutableStateFlow(false)
 val minimal=MutableStateFlow(false)
 private val activities=mutableListOf<IslandState>()
 private var transient:IslandState?=null
 private var focusKey:String?=null
 private var focusUntilMs=0L
 /** Bubble-tap focus is pinned: an explicit tap on the detached
  * bubble must switch to THAT activity even when it is the
  * lower-priority one (paused media beside a running timer) --
  * plain focus only breaks priority ties, so the tap used to do
  * nothing visible. A call still preempts a pinned focus. */
 private var focusPinned=false
 /** Dormant activities the island has finished with (Gen: music
  * not playing, no timer, nothing for ~10s -> island EMPTY,
  * exactly like iPhone). Paused media/timer used to shrink to a
  * minimal bubble and then linger there forever; now after 10s
  * dormant (IslandPill timing) they retire: shell morphs back
  * to the empty idle capsule, bubble gone, lock Live Update
  * gone (primary excludes them). The activity itself is kept,
  * so resuming playback / unpausing the timer wakes the island
  * instantly, and a peek over it returns to empty, not to a
  * stale paused pill. */
 private val retired=mutableSetOf<String>()
 private fun isDormant(s:IslandState)=
  (s is IslandState.Media&&!s.playing)||
  (s is IslandState.Timer&&s.paused)||
  // Paused timer fallback, or a Live Activity at 100% (download
  // done, delivery arrived, route complete): finished, empties too.
  (s is IslandState.Live&&(s.paused||s.progress>=100||
   s.routeProgress>=100))
 /** Activities the island may show: everything except retired
  * dormant ones. A retired activity that turns active again
  * (playing / timer resumed) is visible by definition. */
 private fun visible()=activities.filter{
  (it.key !in retired||!isDormant(it))&&!suppressed(it)}

 @Synchronized private fun recompute(){
  // Focus (swipe-across) is temporary: it used to pin media at
  // priority 1000 forever, so a later timer never reached the
  // island (Gen v0.7). Expire it, and a strictly higher-priority
  // activity always wins over focus.
  if(System.currentTimeMillis()>focusUntilMs){focusKey=null;focusPinned=false}
  val vis=visible()
  val topPriority=vis.maxOfOrNull{it.priority}?:0
  // A call (priority 100) always preempts even a pinned bubble
  // focus; the pinned activity returns as secondary meanwhile.
  val callPreempts=vis.any{it.key!=focusKey&&it.priority>=100}
  val sorted=vis.sortedWith(compareByDescending<IslandState>{
   if(it.key==focusKey&&!callPreempts&&
    (focusPinned||it.priority>=topPriority))1000 else it.priority})
  primary.value=vis.maxByOrNull{it.priority}
  val shownTransient=transient?.takeIf{!suppressed(it)}
  state.value=shownTransient?:sorted.firstOrNull()?:IslandState.Idle
  secondary.value=if(shownTransient==null)sorted.getOrNull(1) else sorted.firstOrNull()}
 /** Back-swipe dismissed the lock pill for THIS lock session:
  * the normal lockscreen (clock/widgets/Now Bar, no pill) must
  * stay until the next lock. IslandService must not relaunch
  * LockPillActivity -- directly or via the Live Update's
  * full-screen intent -- while this is set. Reset on screen-off
  * (new lock session) and on unlock handback. */
 @Volatile var lockPillDismissed=false
 @Synchronized fun activity(key:String)=activities.firstOrNull{it.key==key}
 /** Never let a fabricated/stale timer end reach the UI: a
  * running end at/before now, or a paused timer with no known
  * remaining, is UNKNOWN (endsAtMs=0), not a red "0:00" frozen
  * on the island (Gen S24 Samsung extras). A real end is always
  * in the future at post time; anything else was misparsed. */
 private fun normalized(s:IslandState):IslandState{
  if(s !is IslandState.Timer)return s
  val now=System.currentTimeMillis()
  return when{
   s.paused&&s.remainingMs<=0L->
    if(s.endsAtMs==0L)s else s.copy(endsAtMs=0L,remainingMs=0L)
   !s.paused&&s.endsAtMs in 1..now->s.copy(endsAtMs=0L)
   else->s}}
 @Synchronized fun setActivity(raw:IslandState){
  val s=normalized(raw)
  val prev=activities.firstOrNull{it.key==s.key}
  // Identical re-post (nav/live updates fire ~1/s): no recompose churn.
  if(prev==s)return
  // Wake a retired activity when something actually happens:
  // playback resumes, timer unpauses, or a NEW track is loaded
  // while paused (skip in the app). A mere paused refresh
  // (seek/position/metadata re-post) stays empty, like iPhone.
  if(!isDormant(s)||(s is IslandState.Media&&prev is IslandState.Media&&
   (s.title!=prev.title||s.artist!=prev.artist)))retired.remove(s.key)
  activities.removeAll{it.key==s.key};activities.add(s);recompute()}
 @Synchronized fun removeActivity(key:String){
  retired.remove(key)
  if(activities.removeAll{it.key==key}){if(focusKey==key){focusKey=null;focusPinned=false};recompute()}}
 @Synchronized fun removeActivityClass(cls:Class<*>){
  val gone=activities.filter{cls.isInstance(it)}
  gone.forEach{retired.remove(it.key)}
  if(focusKey!=null&&gone.any{it.key==focusKey}){focusKey=null;focusPinned=false}
  if(activities.removeAll{cls.isInstance(it)})recompute()}
 /** Outside tap: collapse an EXPANDED island only. Collapsed /
  * compact / peek / banner outside taps change nothing here --
  * the tap passes through to the app below (service window
  * flags), it must not dismiss or switch anything. */
 @Synchronized fun collapseExpanded():Boolean{
  if(!expanded.value)return false
  expanded.value=false;return true}
 /** 10s of nothing: retire every dormant activity so the island
  * goes empty (or drops just the stale secondary bubble while a
  * real activity keeps running). Expanded/minimal reset only
  * when the shown activity actually changes -- retiring a
  * paused secondary must not collapse expanded playing media. */
 @Synchronized fun retireDormant(){
  val before=state.value.key
  if(!activities.filter{isDormant(it)}.any{retired.add(it.key)})return
  if(focusKey!=null&&focusKey in retired){focusKey=null;focusPinned=false}
  recompute()
  if(state.value.key!=before){expanded.value=false;minimal.value=false}}
 @Synchronized fun hasActivity(key:String)=activities.any{it.key==key}
 /** Peek/alert/Search/Assistant: preempts, previous activity returns after. */
 @Synchronized fun showTransient(s:IslandState){transient=s;expanded.value=false;recompute()}
 @Synchronized fun dismissTransient(ifState:IslandState?=null){
  if(ifState==null||transient==ifState){transient=null;expanded.value=false;recompute()}}
 @Synchronized fun currentTransient()=transient
 /** Swipe across / tap minimal bubble: bring THE BUBBLE activity
  * forward -- i.e. the current secondary, exactly what the user
  * tapped -- not a fresh priority sort (which could pick a third
  * activity that was never in the bubble). Focus then PERSISTS
  * until the user switches back or the activity ends: the old
  * 30s expiry flipped the island back on its own (a pop). A
  * strictly higher-priority activity still wins over focus in
  * recompute(), so a timer arriving over focused media shows. */
 @Synchronized fun focusNext(){
  val target=secondary.value?:return
  if(target.key==state.value.key)return
  focusKey=target.key;focusUntilMs=Long.MAX_VALUE;focusPinned=false
  expanded.value=false;minimal.value=false;recompute()}
 /** Bring a named activity forward (bubble tap with a known key). */
 @Synchronized fun focusActivity(key:String){
  if(activities.none{it.key==key}||state.value.key==key)return
  focusKey=key;focusUntilMs=Long.MAX_VALUE;focusPinned=true
  expanded.value=false;minimal.value=false;recompute()}
 @Synchronized fun clearFocus(){focusKey=null;focusPinned=false;recompute()}}
