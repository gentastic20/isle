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
 /** User-orderable activity type for the priority list.
  * Transients/idle report their own name and never rank. */
 val category:String get()=key
 data object Idle:IslandState{
  override val key:String="Idle"
  override val priority:Int=0}
 data class Media(val title:String,val artist:String,val playing:Boolean,val art:Bitmap?=null,
  val pkg:String="",val positionMs:Long=0,val durationMs:Long=0):IslandState{
  override val key:String="media"
  override val priority:Int=60
  override val category:String="media"}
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
  val subText:String="",
  /** Notification actions (stop/pause/...) for stack swipe-end
   * and expanded controls; empty when the app offers none. */
  val actions:List<PeekAction> = emptyList(),
  /** Ongoing-activity start (epoch ms, 0 unknown) for elapsed. */
  val startedAtMs:Long=0):IslandState{
  override val category:String get()=
   if(priority>=80)"timer" else "live"}
 /** Transient system indicator (charging, silent, bluetooth,
  * wifi, airplane, do-not-disturb, battery, flashlight...).
  * [kind] is the stable machine name the renderer and the
  * per-indicator preference toggles key off; [label] is the
  * human text. Older call sites pass no kind and render by
  * label exactly as before. */
 data class Alert(val label:String,val value:String="",val icon:String="",
  val kind:String=""):IslandState{
  override val key:String="Alert"
  override val priority:Int get()=if(kind=="flashlight")70 else 0
  override val category:String get()=
   if(kind=="flashlight")"flashlight" else "alert"}
 data class Call(val name:String,val pkg:String="",val incoming:Boolean=true,
  val answer:PendingIntent?=null,val decline:PendingIntent?=null,
  val startedAtMs:Long=0,val avatarPath:String="",
  val openIntent:PendingIntent?=null,
  val speakerAction:PendingIntent?=null):IslandState{
  override val key:String="call:$pkg"
  override val priority:Int=100
  override val category:String="call"}
 // endsAtMs=0: end unknowable (Samsung RemoteViews timer, bare
 // extras) -- still a Timer with label+controls, never a generic
 // Live card. A later post revealing the end upgrades in place.
 data class Timer(val endsAtMs:Long,val label:String="Timer",val pkg:String="",
  val pauseAction:PendingIntent?=null,val cancelAction:PendingIntent?=null,
  val openIntent:PendingIntent?=null,val paused:Boolean=false,
  val remainingMs:Long=0):IslandState{
  override val key:String="timer"
  override val priority:Int=80
  override val category:String="timer"}
  data class Stopwatch(val elapsedMs:Long=0,val label:String="Stopwatch",val pkg:String="",
    val pauseAction:PendingIntent?=null,val cancelAction:PendingIntent?=null,
    val openIntent:PendingIntent?=null,val paused:Boolean=false):IslandState{
    override val key:String="stopwatch"
    override val priority:Int=75
    override val category:String="stopwatch"}
 /** Screen recording indicator only: countdown 3..1, then 0 = recording.
  * Isle never captures the screen; detection is notification based. */
 data class Recording(val countdown:Int=0,
  /** Epoch ms the recording started; 0 = unknown (elapsed
   * then counts from first sight, preserved across re-posts
   * by the store merge). */
  val startedAtMs:Long=0,
  /** Voice recorder (mic) vs screen recording. Same category,
   * different key so both can stack. */
  val voice:Boolean=false,
  val pkg:String="",
  val stopAction:PendingIntent?=null,
  val pauseAction:PendingIntent?=null,
  val openIntent:PendingIntent?=null):IslandState{
  override val key:String get()=
   if(voice)"voice-recording" else "recording"
  override val priority:Int=85
  override val category:String="recording"}
 /** Lockscreen padlock state: closed on lock, open during unlock. */
 data class Locked(val open:Boolean=false):IslandState{
  override val key:String="locked"
  override val priority:Int=95
  override val category:String="locked"}
 /** Biometric authentication, reference presentation: the
  * shell grows to a rounded square, the glyph scans inside
  * corner brackets, then morphs through blur to a check.
  * Fingerprint uses the identical shell/brackets/check with
  * fingerprint ridges in place of the face. */
 data class Biometric(val kind:Kind,val phase:Phase=Phase.Scanning):IslandState{
  enum class Kind{Face,Fingerprint}
  enum class Phase{Scanning,Success,Failed}
  override val key:String="biometric"
  override val priority:Int=96
  override val category:String="biometric"}
 /** Timer picker ruler in the expanded island. */
 data class TimerPicker(val seconds:Int=300):IslandState{
  override val key:String="timerpicker"
  override val priority:Int=0}
 /** Timer finished / alarm ringing: auto-expanded focus state.
  * Takes the island over everything except an incoming call,
  * stays expanded until stopped/snoozed/dismissed at the source,
  * and never collapses on an outside tap. */
 data class Ringing(val label:String="Timer",val pkg:String="",
  val stopAction:PendingIntent?=null,
  val snoozeAction:PendingIntent?=null,
  val openIntent:PendingIntent?=null,
  val alarm:Boolean=false,
  val timeText:String=""):IslandState{
  override val key:String="ringing"
  override val priority:Int=98
  override val category:String="timer"}
 /** Start/restart greeting: grows from the camera, says
  * hello in the Isle font, blurs out to normal size. */
 data object Hello:IslandState{
  override val key:String="hello"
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
 * plain on/off torch). Kept in the store so the island and any
 * settings surface read one truth, updated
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
  padPx:Int,centreOffsetPx:Int=0):Rects{
  val centreX=if(centreOffsetPx>0)centreOffsetPx else frameWidthPx/2
  val shellLeft=centreX-(shellWPx+1)/2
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

/** User priority order over activity types. Default is the
 * reference order: a call first, then recording, timer,
 * flashlight, media, other live activities. The settings list
 * reorders these; the store ranks by position, with the
 * built-in priority only breaking ties inside one type (so a
 * timer-fallback live activity still ranks as a timer). */
object PriorityOrder{
 val DEFAULT=listOf("call","recording","timer","flashlight",
  "media","live")
 val LABELS=mapOf("call" to "Calls","recording" to "Recording",
  "timer" to "Timers","flashlight" to "Flashlight",
  "media" to "Media","live" to "Live Activities")
 /** Parse a stored order, dropping unknowns/duplicates and
  * appending anything missing in default position, so a
  * corrupt or older stored value can never lose a type. */
 fun parse(stored:String?):List<String>{
  val seen=mutableListOf<String>()
  stored?.split(",")?.forEach{val k=it.trim().lowercase()
   if(k in DEFAULT&&k !in seen)seen.add(k)}
  DEFAULT.forEach{if(it !in seen)seen.add(it)}
  return seen}
 fun serialize(order:List<String>)=parse(order.joinToString(","))
  .joinToString(",")
 fun isDefault(order:List<String>)=parse(order.joinToString(","))==DEFAULT
 /** Higher wins. Position dominates; built-in priority is a
  * small tiebreak inside the type. */
 fun score(order:List<String>,s:IslandState):Int{
  // Lockscreen padlock is not user-orderable: it owns the
  // pill while it exists, above every activity type.
  if(s.category=="locked")return 100_000+s.priority
  val idx=order.indexOf(s.category)
  val rank=if(idx<0)order.size else idx
  return (order.size-rank)*1000+s.priority}}

object IslandStore{
 /** Package currently in the foreground (usage-stats poll in
  * IslandService; null = unknown/no access). An activity whose
  * own app is on screen is suppressed -- media playing inside
  * the player app, a timer inside Clock, navigation inside
  * Maps: the app itself is the interface, the island would be
  * a duplicate. It returns the moment the user leaves for
  * home/recents/another app. Incoming calls always show. */
 val foregroundPkg=MutableStateFlow<String?>(null)
 /** Debug demo/screenshot hook is driving the island: the
  * in-app preview mirrors the live state (incl. idle/minimal)
  * instead of cycling unrelated demo scenes over the shot. */
 val demoMirror=MutableStateFlow(false)
 /** Calibration screen open: shell paints red with a white
  * rim so placement against the camera is unmistakable
  * (behaviour studied from Arusaky/Dynamic-Island-). */
 val calibrating=MutableStateFlow(false)
 /** Expanded media currently shows a lyric line: shell height
  * follows it so a blank intro never leaves an empty band. */
 val lyricVisible=MutableStateFlow(false)
 @Volatile var accessibilityConnected=false
 private var lastAccessibilityMs=0L
 private var pendingFg:String?=null
 private var pendingFgSet=false
 // Null under unit tests (no Looper): settle applies inline.
 private val fgHandler:android.os.Handler?=try{
  android.os.Handler(android.os.Looper.getMainLooper())}
  catch(e:Exception){null}
 private fun applyRecentFocus(pkg:String?){
  if(!recentFocusEnabled||pkg.isNullOrBlank())return
  val match=activities.lastOrNull{pkgOf(it)==pkg && !isDormant(it)} ?: return
  // Never steal primary from a higher-ranked live activity:
  // opening the player beside a screen recording flipped
  // primary recording<->media on every app switch, bubble
  // swapping art/red-dot with it (Gen video 2027-01-02).
  if(activities.any{it.key!=match.key&&!isDormant(it)&&
   score(it)>score(match)})return
  focusKey=match.key;focusUntilMs=Long.MAX_VALUE;focusPinned=false}
 private val applyPendingFg=Runnable{
  synchronized(this@IslandStore){
   if(!pendingFgSet)return@Runnable
   val pkg=pendingFg;pendingFgSet=false;pendingFg=null
   if(foregroundPkg.value!=pkg){
    foregroundPkg.value=pkg;applyRecentFocus(pkg);recompute()}}}
 /** One writer, arbitrated (ForegroundArbiter): accessibility
  * is authoritative while connected, usage is fallback/heal,
  * and every accepted change settles before suppression
  * reacts, so one app switch is exactly one morph. */
 @Synchronized fun setForegroundPkg(pkg:String?,
  source:ForegroundArbiter.Source=
   ForegroundArbiter.Source.USAGE){
  val now=System.currentTimeMillis()
  if(source==ForegroundArbiter.Source.ACCESSIBILITY)
   lastAccessibilityMs=now
  val d=ForegroundArbiter.decide(source,pkg,foregroundPkg.value,
   accessibilityConnected,lastAccessibilityMs,now,
   activities.map{pkgOf(it)}.filter{it.isNotBlank()}.toSet())
  if(!d.accept)return
  fgHandler?.removeCallbacks(applyPendingFg)
  if(d.settleMs<=0L||fgHandler==null){pendingFgSet=false
   if(foregroundPkg.value!=pkg){
    foregroundPkg.value=pkg;applyRecentFocus(pkg);recompute()};return}
  pendingFg=pkg;pendingFgSet=true
  fgHandler?.postDelayed(applyPendingFg,d.settleMs)}
 private fun pkgOf(s:IslandState):String=when(s){
  is IslandState.Media->s.pkg;is IslandState.Live->s.pkg
  is IslandState.Timer->s.pkg;is IslandState.Call->s.pkg
  is IslandState.Recording->s.pkg;is IslandState.Peek->s.pkg
  is IslandState.Ringing->s.pkg;else->""}
 private fun suppressed(s:IslandState):Boolean{
  val fg=foregroundPkg.value?:return false
  if(fg.isBlank()||pkgOf(s)!=fg)return false
  // Incoming call is the one thing that must break through
  // its own app; everything else waits until the app leaves.
  return !(s is IslandState.Call&&s.incoming)&&
   s !is IslandState.Ringing}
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
 /** Whole-shell presence for restart/stop: 1 = present,
  * 0 = dissolved into the cutout. The service animates this
  * down before tearing the overlay down and back up after
  * rebuilding, so a restart visibly disappears and regrows
  * instead of vanishing/reappearing in one frame. */
 val shellPresence=MutableStateFlow(1f)
 // Presentation tier remembered per activity while it is
 // suppressed (its own app in front) or covered by a transient,
 // so returning resumes the exact tier in one morph instead of
 // snapping back compact -- a core jumping complaint.
 private val savedTier=mutableMapOf<String,Pair<Boolean,Boolean>>()
 /** Pull-down on expanded: stack of every active card. */
 val stackShown=MutableStateFlow(false)
 /** Every visible activity, priority order, for the stack. */
 val allActivities=MutableStateFlow<List<IslandState>>(emptyList())
 private val activities=mutableListOf<IslandState>()
 private var transient:IslandState?=null
 /** Peeks waiting behind a banner/expanded card, oldest first.
  * A peek must never render across an expanded card or fight
  * the banner already showing; it queues and promotes when
  * the current transient dismisses. Capped, stale ones drop. */
 private val transientQueue=mutableListOf<IslandState>()
 /** Activities the user ended from the stack. Their ongoing
  * notifications re-post on every rescan, so ending must
  * suppress re-posts until the source notification actually
  * goes away (removeActivity from the listener clears it) or
  * a genuinely new instance arrives with different content. */
 private val dismissed=mutableMapOf<String,String>()
 /** Current user priority order; loaded from prefs by the
  * service/activity and applied live on change. */
 @Volatile private var currentOrder: List<String> = PriorityOrder.DEFAULT
 fun priorityOrder(): List<String> = currentOrder
 @Synchronized fun setPriorityOrder(order:List<String>){
  val parsed=PriorityOrder.parse(order.joinToString(","))
  if(parsed==currentOrder)return
  currentOrder=parsed;recompute()}
 private fun score(s:IslandState)=PriorityOrder.score(currentOrder,s)
 private var focusKey:String?=null
 private var focusUntilMs=0L
 /** Bubble-tap focus is pinned: an explicit tap on the detached
  * bubble must switch to THAT activity even when it is the
  * lower-priority one (paused media beside a running timer) --
  * plain focus only breaks priority ties, so the tap used to do
  * nothing visible. A call still preempts a pinned focus. */
 private var focusPinned=false
 @Volatile var recentFocusEnabled:Boolean=true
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
  val topScore=vis.maxOfOrNull{score(it)}?:0
  // A newly arrived higher-ranked activity clears a pinned
  // focus in setActivity, so here focus simply wins while it
  // lasts; ranking itself is the user priority order.
  val sorted=vis.sortedWith(compareByDescending<IslandState>{
   if(it.key==focusKey&&(focusPinned||score(it)>=topScore))
    Int.MAX_VALUE else score(it)})
  primary.value=vis.maxByOrNull{score(it)}
  allActivities.value=sorted
  val shownTransient=transient?.takeIf{!suppressed(it)}
  val nextState=shownTransient?:sorted.firstOrNull()?:IslandState.Idle
  // Tier preservation: remember the outgoing activity's tier
  // and restore the incoming activity's remembered tier. A
  // genuinely new activity has no memory and starts compact
  // (music must never auto-pop expanded on first arrival);
  // the same activity hidden/shown by foreground suppression,
  // or covered/uncovered by a transient, resumes exactly
  // where it was, in one continuous morph.
  val prevKey=state.value.key
  if(nextState.key!=prevKey){
   if(prevKey!="Idle"&&prevKey!="hello")
    savedTier[prevKey]=expanded.value to minimal.value
   if(!stackShown.value){
    val saved=savedTier[nextState.key]
    expanded.value=saved?.first?:false
    minimal.value=saved?.second?:false}}
  // Ringing always takes focus expanded, whatever tier the
  // activity it replaced was in.
  if(nextState is IslandState.Ringing){
   expanded.value=true;minimal.value=false;stackShown.value=false}
  state.value=nextState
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
 /** Merge a re-post with what is already known: a transient
  * blank/generic media post (session race, foreground switch)
  * must never overwrite a good title/artist/artwork/duration
  * for the same package, and a recording re-post keeps the
  * original start so elapsed never resets. */
 private fun merged(prev:IslandState?,s:IslandState):IslandState{
  if(s is IslandState.Media&&prev is IslandState.Media&&
   (s.pkg.isBlank()||prev.pkg.isBlank()||s.pkg==prev.pkg)){
   fun generic(t:String)=t.isBlank()||
    t.equals("Now Playing",true)||t.equals("Unknown",true)||
    t.equals("Unknown title",true)
   val sameTrack=!generic(s.title)&&
    (s.title==prev.title||generic(prev.title))
   return s.copy(
    title=if(generic(s.title)&&!generic(prev.title))prev.title else s.title,
    artist=if(s.artist.isBlank()&&(sameTrack||generic(s.title)))
     prev.artist else s.artist,
    art=s.art?:if(sameTrack||generic(s.title))prev.art else null,
    pkg=s.pkg.ifBlank{prev.pkg},
    durationMs=if(s.durationMs>0)s.durationMs
     else if(sameTrack||generic(s.title))prev.durationMs else 0L)}
  if(s is IslandState.Recording&&prev is IslandState.Recording&&
   s.voice==prev.voice){
   val started=when{
    prev.startedAtMs>0&&s.startedAtMs>0->
     minOf(prev.startedAtMs,s.startedAtMs)
    prev.startedAtMs>0->prev.startedAtMs
    s.startedAtMs>0->s.startedAtMs
    else->System.currentTimeMillis()}
   return s.copy(startedAtMs=started,
    stopAction=s.stopAction?:prev.stopAction,
    pauseAction=s.pauseAction?:prev.pauseAction,
    openIntent=s.openIntent?:prev.openIntent,
    pkg=s.pkg.ifBlank{prev.pkg})}
  if(s is IslandState.Recording&&s.startedAtMs<=0&&s.countdown<=0)
   return s.copy(startedAtMs=System.currentTimeMillis())
  return s}
 private fun normalized(s:IslandState):IslandState{
  if(s !is IslandState.Timer)return s
  val now=System.currentTimeMillis()
  return when{
   s.paused&&s.remainingMs<=0L->
    if(s.endsAtMs==0L)s else s.copy(endsAtMs=0L,remainingMs=0L)
   !s.paused&&s.endsAtMs in 1..now->s.copy(endsAtMs=0L)
   else->s}}
 private fun signature(s:IslandState):String=when(s){
  is IslandState.Media->"media|${s.pkg}|${s.title}|${s.artist}"
  is IslandState.Live->"live|${s.pkg}|${s.title}"
  is IslandState.Timer->"timer|${s.pkg}|${s.label}"
  is IslandState.Recording->"rec|${s.voice}|${s.pkg}"
  is IslandState.Call->"call|${s.pkg}|${s.name}"
  else->s.key}
 @Synchronized fun setActivity(raw:IslandState){
  val prev0=activities.firstOrNull{it.key==raw.key}
  val s=normalized(merged(prev0,raw))
  // Ended from the stack: identical re-posts stay ended. A
  // different signature is a new instance and shows again.
  val dismissedSig=dismissed[s.key]
  if(dismissedSig!=null){
   if(dismissedSig==signature(s))return
   dismissed.remove(s.key)}
  val prev=prev0
  if(prev==null&&(s is IslandState.Timer||s is IslandState.Recording||
   s is IslandState.Call)&&transient is IslandState.Peek){
   val peek=transient as IslandState.Peek
   if(transientQueue.none{it.key==peek.key})transientQueue.add(0,peek)
   transient=null}
  // A genuinely new activity ranked above the focused one
  // takes the island (timer starting over swiped-to media);
  // updates to known activities never steal a swipe focus.
  if(prev==null&&focusKey!=null){
   val focused=activities.firstOrNull{it.key==focusKey}
   if(focused!=null&&score(s)>score(focused)){
    focusKey=null;focusPinned=false}}
  if(prev==s)return
  // Coalesce ~1/s data ticks: position-only media and
  // startedAt-only live reposts update the stored copy
  // silently; UI interpolates locally. Seek/track/publish.
  if(prev is IslandState.Media&&s is IslandState.Media&&
   s.copy(positionMs=prev.positionMs)==prev&&
   kotlin.math.abs(s.positionMs-prev.positionMs)<2500L){
   val i=activities.indexOfFirst{it.key==s.key}
   if(i>=0)activities[i]=s;return}
  if(prev is IslandState.Live&&s is IslandState.Live&&
   s.copy(startedAtMs=prev.startedAtMs)==prev)return
  // Wake a retired activity when something actually happens:
  // playback resumes, timer unpauses, or a NEW track is loaded
  // while paused (skip in the app). A mere paused refresh
  // (seek/position/metadata re-post) stays empty, like iPhone.
  if(!isDormant(s)||(s is IslandState.Media&&prev is IslandState.Media&&
   (s.title!=prev.title||s.artist!=prev.artist)))retired.remove(s.key)
  val idx=activities.indexOfFirst{it.key==s.key}
  if(idx>=0)activities[idx]=s else activities.add(s);recompute()}
 @Synchronized fun removeActivity(key:String){
  retired.remove(key);dismissed.remove(key);savedTier.remove(key)
  if(activities.removeAll{it.key==key}){if(focusKey==key){focusKey=null;focusPinned=false};recompute()}}
 @Synchronized fun removeActivityClass(cls:Class<*>){
  val gone=activities.filter{cls.isInstance(it)}
  gone.forEach{retired.remove(it.key)}
  if(focusKey!=null&&gone.any{it.key==focusKey}){focusKey=null;focusPinned=false}
  if(activities.removeAll{cls.isInstance(it)})recompute()}
 /** End/dismiss an activity from the stack swipe. The caller
  * fires any platform stop/cancel intent first; here the
  * activity leaves and identical re-posts are suppressed
  * until its source notification goes away. */
 @Synchronized fun endActivity(key:String){
  val a=activities.firstOrNull{it.key==key}?:return
  dismissed[key]=signature(a);retired.remove(key)
  activities.removeAll{it.key==key}
  if(focusKey==key){focusKey=null;focusPinned=false}
  if(allActivities.value.size<=1)stackShown.value=false
  recompute()}
 @Synchronized fun isDismissed(key:String)=key in dismissed
 /** Outside tap: collapse an EXPANDED island only. Collapsed /
  * compact / peek / banner outside taps change nothing here --
  * the tap passes through to the app below (service window
  * flags), it must not dismiss or switch anything. */
 @Synchronized fun collapseExpanded():Boolean{
  // A ringing timer/alarm never collapses on an outside tap;
  // it leaves only by Stop/Snooze or at the source app.
  if(state.value is IslandState.Ringing)return false
  if(transient is IslandState.TimerPicker){dismissTransient();return true}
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
 /** Peek/alert/hello. A peek queues behind an expanded
  * card, the stack, or a banner already showing instead of
  * rendering across it; alerts preempt a
  * peek (which re-queues at the front). Previous activity
  * returns after the queue drains. */
 @Synchronized fun showTransient(s:IslandState){
  val cur=transient
  if(s is IslandState.Peek&&cur?.key!=s.key&&
   (cur!=null||expanded.value||stackShown.value||
    state.value is IslandState.Ringing)){
   if(transientQueue.none{it.key==s.key}){
    transientQueue.add(s)
    while(transientQueue.size>3)transientQueue.removeAt(0)}
   return}
  if(cur is IslandState.Peek&&s !is IslandState.Peek&&
   cur.key!=s.key&&transientQueue.none{it.key==cur.key})
   transientQueue.add(0,cur)
  // recompute saves outgoing tier before restoring transient's
  transient=s;recompute()}
 @Synchronized fun isQueuedTransient(key:String)=
  transientQueue.any{it.key==key}
 @Synchronized fun dropQueuedTransient(key:String){
  transientQueue.removeAll{it.key==key}}
 @Synchronized fun dismissTransient(ifState:IslandState?=null){
  if(ifState!=null&&transient!=ifState){
   // Dismissing a queued peek just drops it from the queue.
   transientQueue.removeAll{it.key==ifState.key};return}
  transient=if(transientQueue.isEmpty())null
   else transientQueue.removeAt(0)
  recompute()}
 @Synchronized fun currentTransient()=transient
 /** Swipe across / tap minimal bubble: bring THE BUBBLE activity
  * forward -- i.e. the current secondary, exactly what the user
  * tapped -- not a fresh priority sort (which could pick a third
  * activity that was never in the bubble). Focus then PERSISTS
  * until the user switches back or the activity ends: the old
  * 30s expiry flipped the island back on its own (a pop). A
  * strictly higher-priority activity still wins over focus in
  * recompute(), so a timer arriving over focused media shows. */
 /** Swipe across the compact island: cycle to the next (or
  * previous) activity in the user priority order, wrapping.
  * Pinned, so a lower-ranked target really comes forward;
  * a new higher-ranked arrival still preempts (setActivity). */
 @Synchronized fun focusNext(direction:Int=1){
  if(state.value is IslandState.Ringing)return
  val ordered=visible().sortedByDescending{score(it)}
  if(ordered.size<2)return
  val curKey=state.value.key
  val idx=ordered.indexOfFirst{it.key==curKey}
  val target=ordered[(idx+direction).mod(ordered.size)]
  if(target.key==curKey)return
  focusKey=target.key;focusUntilMs=Long.MAX_VALUE;focusPinned=true
  expanded.value=false;minimal.value=false;stackShown.value=false;recompute()}
 /** Bring a named activity forward (bubble tap with a known key). */
 @Synchronized fun focusActivity(key:String){
  if(activities.none{it.key==key}||state.value.key==key)return
  focusKey=key;focusUntilMs=Long.MAX_VALUE;focusPinned=true
  expanded.value=false;minimal.value=false;stackShown.value=false;recompute()}
 @Synchronized fun clearFocus(){focusKey=null;focusPinned=false;recompute()}}

/** Pure classifier for system biometric surfaces. Android
 * gives no API for another app's biometric prompt or for
 * which modality unlocked the keyguard, so detection is
 * best-effort from accessibility window events of the
 * system UI only: package + class + keyword matching.
 * Nothing is logged or stored; credential text is never
 * read beyond these fixed keywords. */
object BiometricDetect{
 enum class Signal{Face,Fingerprint,Generic,Error,Cancelled,None}
 fun classify(pkg:String,cls:String,text:String):Signal{
  val p=pkg.lowercase();val c=cls.lowercase();val t=text.lowercase()
  val system=p=="com.android.systemui"||p.contains("samsung")&&
   (p.contains("biometric")||p.contains("systemui")||p.contains("keyguard"))
  if(!system)return Signal.None
  if(t.contains("cancel"))return Signal.Cancelled
  if(t.contains("not recognized")||t.contains("not recognised")||
   t.contains("try again")||t.contains("couldn't verify")||
   t.contains("could not verify")||t.contains("no match"))
   return Signal.Error
  val bio=c.contains("biometric")||c.contains("keyguard")||
   t.contains("fingerprint")||t.contains("face recognition")||
   t.contains("face unlock")||t.contains("verify it's you")||
   t.contains("verify its you")||t.contains("use fingerprint")||
   t.contains("use face")
  if(!bio)return Signal.None
  return when{
   t.contains("fingerprint")||c.contains("fingerprint")->
    Signal.Fingerprint
   t.contains("face")||c.contains("face")->Signal.Face
   else->Signal.Generic}}}
object BiometricSession{
 private val handler=android.os.Handler(android.os.Looper.getMainLooper())
 private var kind:IslandState.Biometric.Kind?=null
 private var startedMs=0L;private var suppressSuccess=false
 private var timeout:Runnable?=null
 @Synchronized fun scanning(k:IslandState.Biometric.Kind){
  val now=System.currentTimeMillis()
  if(kind==k&&now-startedMs<15000&&
   IslandStore.currentTransient() is IslandState.Biometric)return
  kind=k;startedMs=now;suppressSuccess=false
  IslandStore.showTransient(IslandState.Biometric(k))
  timeout?.let{handler.removeCallbacks(it)}
  val r=Runnable{synchronized(this){
   if(kind==k){kind=null;IslandStore.dismissTransient(
    IslandStore.currentTransient())}}}
  timeout=r;handler.postDelayed(r,15000)}
 @Synchronized fun error(){
  val k=kind?:return;suppressSuccess=true
  IslandStore.showTransient(IslandState.Biometric(k,
   IslandState.Biometric.Phase.Failed))
  handler.postDelayed({synchronized(this){
   if(kind==k)IslandStore.showTransient(
    IslandState.Biometric(k))}},650)}
 @Synchronized fun cancelled(){
  suppressSuccess=true;kind=null
  IslandStore.dismissTransient(IslandStore.currentTransient())}
 /** Prompt/keyguard finished. Success only when a scan was
  * actually seen and no error/cancel preceded it. */
 @Synchronized fun finished():Boolean{
  val k=kind?:return false;kind=null
  timeout?.let{handler.removeCallbacks(it)}
  if(suppressSuccess||System.currentTimeMillis()-startedMs<250){
   IslandStore.dismissTransient(IslandStore.currentTransient())
   return false}
  val ok=IslandState.Biometric(k,IslandState.Biometric.Phase.Success)
  IslandStore.showTransient(ok)
  handler.postDelayed({IslandStore.dismissTransient(ok)},800)
  return true}
 @Synchronized fun active()=kind!=null}
