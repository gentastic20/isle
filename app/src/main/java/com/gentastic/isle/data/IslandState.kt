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
 /** Transient system indicator (charging, silent, bluetooth,
  * wifi, airplane, do-not-disturb, battery, flashlight...).
  * [kind] is the stable machine name the renderer and the
  * per-indicator preference toggles key off; [label] is the
  * human text. Older call sites pass no kind and render by
  * label exactly as before. */
 data class Alert(val label:String,val value:String="",val icon:String="",
  val kind:String=""):IslandState{
  override val key:String="Alert"
  override val priority:Int get()=if(kind=="flashlight")70 else 0}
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
 /** Screen recording indicator only: countdown 3..1, then 0 = recording.
  * Isle never captures the screen; detection is notification based. */
 data class Recording(val countdown:Int=0):IslandState{
  override val key:String="recording"
  override val priority:Int=85}
 /** Lockscreen padlock state: closed on lock, open during unlock. */
 data class Locked(val open:Boolean=false):IslandState{
  override val key:String="locked"
  override val priority:Int=95}
 /** Timer picker ruler in the expanded island. */
 data class TimerPicker(val seconds:Int=300):IslandState{
  override val key:String="timerpicker"
  override val priority:Int=0}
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

/** Flashlight state: on/off plus the strength level where the
 * hardware exposes one (level 1..maxLevel; maxLevel 1 means a
 * plain on/off torch). Kept in the store so the island, the
 * assistant and any settings surface read one truth, updated
 * from the platform torch callback as well as our own toggles. */
data class TorchInfo(val on:Boolean=false,val level:Int=0,
 val maxLevel:Int=1)

/** Timer end resolution across re-posts and alternate sources.
 *
 * One physical timer can arrive through several notifications
 * (a promoted chip post, a summary post, a rescan of either),
 * and the countdown text in a post is a snapshot frozen at
 * post time: re-parsing it later computes an end that has
 * drifted later by exactly the time since the post. Treating
 * each notification key as a new source let alternate posts
 * push the end later on every rescan, so the countdown reset
 * instead of ticking. The rules here are source-independent:
 *
 *  - Identity is package + normalised label, not the
 *    notification key, so alternate posts of one timer are
 *    recognised as the same timer.
 *  - A snapshot end (countdown text / remaining-ms frozen at
 *    post time) NEVER moves a known future end later, from
 *    any source. It may move it earlier (a fresher, shorter
 *    remaining) or establish an end where none was known.
 *  - An exact end (chronometer base / epoch extra) is
 *    validated before it may move a known end: it must be in
 *    the future and within a day, and a later exact end is
 *    accepted only for the same identity (a real extension
 *    re-posts under the same package and label; an unrelated
 *    epoch scavenged from another post must not stretch the
 *    countdown). An exact end within tolerance of the known
 *    end snaps to the known end so the display never jitters.
 *  - Unknown never erases a known future end; a known end in
 *    the past is stale, not knowledge, and is dropped.
 *  - Paused remaining is frozen by definition: a rescan may
 *    not inflate it from a stale alternate snapshot; only a
 *    fresh post (a real user action such as adding a minute
 *    while paused) may raise it. */
object TimerEndPolicy{
 data class Result(val endsAtMs:Long,val remainingMs:Long)
 /** Stable identity for one physical timer across posts. */
 fun identity(pkg:String,label:String):String=
  pkg.lowercase()+"|"+label.lowercase()
   .replace(Regex("[0-9]{1,3}:[0-9]{2}(:[0-9]{2})?"),"")
   .replace(Regex("\\s+")," ").trim()
   .ifBlank{"timer"}
 fun resolve(prevEndsAtMs:Long,prevPaused:Boolean,
  prevRemainingMs:Long,prevIdentity:String?,
  identity:String,newEndsAtMs:Long,exact:Boolean,
  paused:Boolean,freshPost:Boolean,nowMs:Long):Result{
  val sameTimer=prevIdentity!=null&&prevIdentity==identity
  val knownFuture=prevEndsAtMs>nowMs
  if(paused){
   val parsed=if(newEndsAtMs>nowMs)newEndsAtMs-nowMs else 0L
   val remaining=when{
    parsed<=0L->if(sameTimer&&prevPaused)prevRemainingMs else 0L
    sameTimer&&prevPaused&&prevRemainingMs>0L->
     when{
      // Rounding between posts: keep the established value.
      kotlin.math.abs(parsed-prevRemainingMs)<=1500L->
       prevRemainingMs
      // A stale alternate snapshot reads larger; a rescan
      // must not inflate a frozen remaining.
      parsed>prevRemainingMs&&!freshPost->prevRemainingMs
      else->parsed}
    else->parsed}
   return Result(
    if(remaining>0L)nowMs+remaining else 0L,remaining)}
  val ends=when{
   newEndsAtMs<=0L->
    if(sameTimer&&!prevPaused&&knownFuture)prevEndsAtMs else 0L
   // A past end is a misparse, never a countdown.
   newEndsAtMs<=nowMs->
    if(sameTimer&&!prevPaused&&knownFuture)prevEndsAtMs else 0L
   // Implausibly far: not this timer's end.
   newEndsAtMs-nowMs>24*3600_000L->
    if(sameTimer&&!prevPaused&&knownFuture)prevEndsAtMs else 0L
   !sameTimer||prevPaused||!knownFuture->newEndsAtMs
   kotlin.math.abs(newEndsAtMs-prevEndsAtMs)<2500L->prevEndsAtMs
   // The core rule: snapshots never push a known end later,
   // whichever notification they were re-parsed from.
   !exact&&newEndsAtMs>prevEndsAtMs->prevEndsAtMs
   // Exact ends may move the end either way for the same
   // timer (extension, correction); validation above has
   // already rejected past/absurd values.
   else->newEndsAtMs}
  return Result(ends,0L)}}

/** Touch-gate geometry for the overlay window, in window
 * pixels. The visual shell springs between presentation sizes
 * while the window frame changes in one step, so a gate rect
 * taken from the target preset alone disagrees with the shell
 * on screen for the whole morph: taps on the still-large
 * shell read as pad, and taps on transparent pad where the
 * shell will grow read as island. The gate therefore unions
 * the start and target rects for the morph duration, then
 * settles to the target alone. Shell, detached bubble and
 * privacy circle each get a rect; anything outside all three
 * is pad. There is deliberately no empty-rect fallback: an
 * unset gate means nothing is island yet, never that the
 * whole window is. */
object TouchGate{
 data class RectPx(val left:Int,val top:Int,
  val right:Int,val bottom:Int){
  fun contains(x:Int,y:Int)=x in left until right&&
   y in top until bottom
  fun union(o:RectPx)=RectPx(minOf(left,o.left),
   minOf(top,o.top),maxOf(right,o.right),
   maxOf(bottom,o.bottom))
  fun inflated(pad:Int)=RectPx(left-pad,top-pad,
   right+pad,bottom+pad)}
 data class Rects(val shell:RectPx,val bubble:RectPx?,
  val privacy:RectPx?){
  fun contains(x:Int,y:Int)=shell.contains(x,y)||
   bubble?.contains(x,y)==true||privacy?.contains(x,y)==true
  fun union(o:Rects)=Rects(shell.union(o.shell),
   when{bubble==null->o.bubble;o.bubble==null->bubble
    else->bubble.union(o.bubble)},
   when{privacy==null->o.privacy;o.privacy==null->privacy
    else->privacy.union(o.privacy)})}
 /** Rects for one presentation inside a window [frameWidthPx]
  * wide. The shell is centre-pinned horizontally at every
  * size, and compact/idle/minimal shells are centre-pinned
  * vertically on the pill-height band (a short idle shell
  * sits on the lens centre, not on the band top); tall cards
  * pin to the band top. The bubble sits on the band top at
  * pill height, travelling out from the shell edge, so its
  * rect spans from the shell edge to its settled slot. The
  * privacy circle centre follows the same offset arithmetic
  * as the renderer. All sizes are pre-converted pixels. */
 fun rects(frameWidthPx:Int,shellWPx:Int,shellHPx:Int,
  pillHPx:Int,topPx:Int,bubbleWPx:Int?,bubbleGapPx:Int,
  bubbleHitPadPx:Int,privacyOutside:Boolean,
  privacyCirclePx:Int,privacyOffsetPx:Int,
  padPx:Int):Rects{
  val centreX=frameWidthPx/2
  val shellLeft=centreX-shellWPx/2
  val shellTop=topPx+if(shellHPx<=pillHPx+4)
   (pillHPx-shellHPx)/2 else 0
  val shell=RectPx(shellLeft,shellTop,
   shellLeft+shellWPx,shellTop+shellHPx).inflated(padPx)
  val bubble=bubbleWPx?.let{bw->
   val settledLeft=shellLeft+shellWPx+bubbleGapPx
   // Travel span: from inside the shell edge (where the
   // droplet buds) to the settled slot, hit pad included.
   RectPx(shellLeft+shellWPx-bw/2,topPx,
    settledLeft+bw,topPx+pillHPx).inflated(bubbleHitPadPx)}
  val privacy=if(privacyOutside){
   val cx=shellLeft+shellWPx+privacyOffsetPx
   val cy=topPx+pillHPx/2
   RectPx(cx-privacyCirclePx/2,cy-privacyCirclePx/2,
    cx+privacyCirclePx/2,cy+privacyCirclePx/2)
    .inflated(padPx)}else null
  return Rects(shell,bubble,privacy)}}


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
  primary:IslandState?):Boolean=locked&&!dismissed}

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
 /** Live flashlight state; see [TorchInfo]. */
 val torch=MutableStateFlow(TorchInfo())
 fun setTorch(info:TorchInfo){torch.value=info}
 /** What the island shows right now (transient ?: primary activity ?: Idle). */
 val state=MutableStateFlow<IslandState>(IslandState.Idle)
 /** Second activity, shown as Apple's detached minimal bubble. */
 val secondary=MutableStateFlow<IslandState?>(null)
 /** Highest-priority activity (transients never overwrite it). */
 val primary=MutableStateFlow<IslandState?>(null)
 val expanded=MutableStateFlow(false)
 val minimal=MutableStateFlow(false)
 /** Pull-down on expanded: stack of every active card. */
 val stackShown=MutableStateFlow(false)
 /** Every visible activity, priority order, for the stack. */
 val allActivities=MutableStateFlow<List<IslandState>>(emptyList())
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
  allActivities.value=sorted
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
  if(stackShown.value){stackShown.value=false;return true}
  if(!expanded.value)return false
  expanded.value=false;return true}
 @Synchronized fun showStack(){if(allActivities.value.isNotEmpty())stackShown.value=true}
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
  expanded.value=false;minimal.value=false;stackShown.value=false;recompute()}
 /** Bring a named activity forward (bubble tap with a known key). */
 @Synchronized fun focusActivity(key:String){
  if(activities.none{it.key==key}||state.value.key==key)return
  focusKey=key;focusUntilMs=Long.MAX_VALUE;focusPinned=true
  expanded.value=false;minimal.value=false;stackShown.value=false;recompute()}
 @Synchronized fun clearFocus(){focusKey=null;focusPinned=false;recompute()}}
