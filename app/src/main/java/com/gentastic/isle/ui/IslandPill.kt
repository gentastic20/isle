package com.gentastic.isle.ui
import android.content.Intent
import android.graphics.Bitmap
import android.provider.AlarmClock
import android.provider.Settings
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.gentastic.isle.data.TimerDisplay
import com.gentastic.isle.data.*
import kotlinx.coroutines.*
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.cos
import kotlin.math.sin

/** Tabular figures: digits never shift layout per second,
 * without the cheap monospace font. */
private val Tabular=TextStyle(fontFeatureSettings="tnum")
/** Symmetric right-side inset (detached bubble / privacy disc)
 * applied by MorphLayer. HoleSlots reads it to keep the empty lens
 * guard centred on the physical camera even when content is
 * inset asymmetrically for a right-side indicator. */
private val LocalHoleShift=compositionLocalOf{0f}
private val LocalMediaWavePhase=compositionLocalOf<androidx.compose.runtime.State<Float>>{androidx.compose.runtime.mutableFloatStateOf(0f)}
private val LocalVoiceWavePhase=compositionLocalOf<androidx.compose.runtime.State<Float>>{androidx.compose.runtime.mutableFloatStateOf(0f)}
/** Gestures: tap = open app, touch-and-hold = expand (empty
 * island = a small left-right wiggle, no expand), swipe down or
 * from the centre outward = expand, swipe up or from a side
 * inward = collapse (expanded -> compact -> minimal, banner
 * dismiss), swipe across the whole island = switch activities.
 * Idle tap / swipe-down do nothing. The hit area is the whole
 * overlay window: the full shell plus a generous transparent
 * pad (IslandGeom), not just the part over the camera. The
 * service owns a fixed window per presentation tier; the shell
 * springs inside it, centre-anchored on the cutout. */
@Composable fun IslandPill(state:IslandState,idleMode:String="camera",holeWDp:Float=18f,
 holeHDp:Float=18f,calibScaleX:Float=1f,calibScaleY:Float=1f,maxWDp:Float=0f,calibShape:String="circle",
 anchorDp:Float=0f,centerYDp:Float=18f,screenWDp:Float=0f,
 preview:Boolean=false,previewExpanded:Boolean=false,previewMinimal:Boolean=false,
 previewTorchOn:Boolean?=null,
 // Shell centre relative to root centre (asymmetric window:
 // extras room only on the right, so the shell sits left of
 // the window centre). Every placement below adds this.
 centreOffsetDp:Float=0f,landscapeFixed:Boolean=false){
 // Start from the bare idle shell around the camera and morph
 // into whatever state is live: first start, restart and the
 // hello greeting all GROW out of the cutout instead of
 // popping in at full size.
 var displayed by remember{mutableStateOf<IslandState>(
  IslandState.Idle)}
 // Wave clocks run ONLY while their activity is live; an always-on
 // infinite transition kept the frame clock (and, via a static
 // composition local, the whole pill) recomposing every frame even
 // idle -- the multi-activity lag and idle battery drain.
 val mediaWaveAnim=remember{Animatable(0f)}
 val voiceWaveAnim=remember{Animatable(0f)}
 // Previous presentation kept only while a morph runs, so expand /
 // collapse / minimal tier changes blur-morph icon+text exactly like
 // a state change (Apple cross-blurs both ways; before, tap-expand
 // swapped content instantly inside the resizing shell).
 var previous by remember{mutableStateOf<Triple<IslandState,Boolean,Boolean>?>(null)}
 // Third (older) layer kept alive for one morph when A->B is
 // interrupted by C before B settles. Without it A popped out in
 // a single frame (Gen's "switching activities pops"). Start
 // alpha/blur are in a plain holder read in the layer phase only.
 var underPrevious by remember{mutableStateOf<Triple<IslandState,Boolean,Boolean>?>(null)}
 var underWasStack by remember{mutableStateOf(false)}
 var underActivities by remember{mutableStateOf<List<IslandState>>(emptyList())}
 var underStackCount by remember{mutableIntStateOf(0)}
 val underPresent=remember{floatArrayOf(0f,0f,0f,0f)}
 val underTrailingPad=remember{floatArrayOf(0f)}
 val prevTrailingPad=remember{floatArrayOf(0f)}
 var shownExpanded by remember{mutableStateOf(false)}
 var shownMinimal by remember{mutableStateOf(false)}
 var shownStack by remember{mutableStateOf(false)}
 var shownStackCount by remember{mutableIntStateOf(0)}
 var shownPresentation by remember{mutableStateOf("")}
 var previousWasStack by remember{mutableStateOf(false)}
 var previousActivities by remember{
  mutableStateOf<List<IslandState>>(emptyList())}
 var previousStackCount by remember{mutableIntStateOf(0)}
 val morph=remember{Animatable(1f)}
 // One phase shared by the shell size spring and the morph clock.
 val motionPhase=remember{mutableStateOf(MorphMotion.Phase.EXPAND)}
 // Drop the retained third layer once its morph has fully settled,
 // so settled frames carry no invisible content layer.
 LaunchedEffect(underPrevious){
  if(underPrevious!=null)snapshotFlow{morph.value}.collect{v->
   if(v>=0.999f){underPrevious=null;underPresent[0]=0f}}}
 // Presence (appear/disappear) envelope weight: 1 while the
 // running morph is an activity arriving/leaving, decaying to
 // 0 if interrupted into an ordinary morph, so the shell
 // dissolve below never pops on a mid-flight reversal.
 var presenceMorph by remember{mutableStateOf(false)}
 val presenceWeight=remember{Animatable(0f)}
 val shellBlurCache=remember{MorphBlurCache()}
 val expandedRaw by IslandStore.expanded.collectAsState()
 val minimalRaw by IslandStore.minimal.collectAsState()
 val secondaryRaw by IslandStore.secondary.collectAsState()
 val privacy by IslandStore.privacy.collectAsState()
 val stackShownRaw by IslandStore.stackShown.collectAsState()
 val shellPresenceRaw by IslandStore.shellPresence.collectAsState()
 val shellPresence=if(preview)1f else shellPresenceRaw
 val shellPresenceAnim=animateFloatAsState(shellPresence,
  spring(dampingRatio=MorphMotion.spring(MorphMotion.Phase.EXPAND).damping,
   stiffness=MorphMotion.spring(MorphMotion.Phase.EXPAND).stiffness),
  label="shellPresence")
 val allActivitiesRaw by IslandStore.allActivities.collectAsState()
 // Preview renders the real shell from local scene state only:
 // live store flags must not expand, split or stack it, and
 // nothing in preview writes back to the store.
 val expanded=if(preview)previewExpanded else expandedRaw
 val minimal=if(landscapeFixed)false else if(preview)previewMinimal else minimalRaw
 val secondary=if(preview||landscapeFixed)null else secondaryRaw
 val stackShown=if(preview)false else stackShownRaw
 val allActivities=if(preview)emptyList() else allActivitiesRaw
 // The stack only exists while at least two activities remain.
 // A task ending under an open stack therefore targets the
 // surviving card (or the idle shell) in the same frame,
 // instead of an empty stack-sized shell.
 val stackActive=stackShown&&allActivities.size>=2
 val stackCount=if(stackActive)allActivities.size else 0
 LaunchedEffect(stackShown,allActivities.size){
  if(!preview&&stackShown&&allActivities.size<2)
   IslandStore.stackShown.value=false}
 // Indicator / hairline preferences, read live: a slider drag or
 // toggle in settings moves the pill in the same frame, the same
 // realtime feed the calibration sliders use.
 val prefCtx=LocalContext.current
 val prefs=remember{Prefs(prefCtx.applicationContext)}
 var prefTick by remember{mutableStateOf(0)}
 DisposableEffect(prefs){val l=prefs.listen{k->
   if(k==null||k.startsWith("ind")||k=="hairline")prefTick++}
  onDispose{prefs.unlisten(l)}}
 @Suppress("UNUSED_EXPRESSION") prefTick
 val indSize=prefs.indSize.coerceIn(0.6f,1.4f)
 val hairlineDp=prefs.hairline.coerceIn(0.5f,2.0f)
 val showCamera=!preview&&privacy.camera&&prefs.indCamera
 val showMic=!preview&&privacy.mic&&prefs.indMic
 val showLocation=!preview&&!landscapeFixed&&privacy.location&&prefs.indLocation&&state !is IslandState.Locked
 // Camera/mic use the right-side indicator. Location is always
 // outside-left (never inside/right).
 val privacyActive=showCamera||showMic
 // Transient kinds the user switched off never take the shell:
 // the alert still expires on its own schedule underneath, the
 // island simply stays at its idle/compact size meanwhile.
 fun alertAllowed(a:IslandState.Alert):Boolean{
  val l=(a.kind.ifBlank{a.label}).lowercase()
  return when{
   l.contains("bluetooth")->prefs.indBluetooth
   l.contains("wi-fi")||l.contains("wifi")->prefs.indWifi
   l.contains("airplane")||l.contains("flight")->prefs.indAirplane
   l.contains("disturb")||l.contains("dnd")||l.contains("focus")->
    prefs.indDnd
   l.contains("charging")||l.contains("battery")->prefs.indBattery
   l.contains("silent")||l.contains("vibrate")||l.contains("ring")->
    prefs.indSilent
   else->true}}
 fun isFlash(s:IslandState)=s is IslandState.Alert&&
  (s.kind.equals("flashlight",true)||
   s.label.contains("flashlight",true))
 fun shownAlert(s:IslandState)=preview||
  s !is IslandState.Alert||alertAllowed(s)
 // Appear/disappear classification. Every such event funnels
 // through a state change here: idle<->compact, activity end
 // or dormant retire (-> Idle), foreground suppression
 // hide/show (activity <-> Idle/next in IslandStore), and
 // transient peek/alert/hello in/out over whatever was
 // showing. Expand/collapse, minimal tier changes and
 // compact->compact activity switches are NOT presence: they
 // keep the existing faster cross-blur, shell crisp.
 // A switched-off alert renders as the empty idle capsule, so
 // it counts as absent; absent->absent never dissolves.
 fun isAbsent(s:IslandState)=s is IslandState.Idle||
  (s is IslandState.Alert&&!alertAllowed(s))
 fun isTransient(s:IslandState)=s is IslandState.Peek||
  s is IslandState.Alert||s is IslandState.Hello
 fun isPresenceTransition(old:IslandState,new:IslandState)=when{
  isAbsent(old)&&isAbsent(new)->false
  isAbsent(old)!=isAbsent(new)->true
  old::class!=new::class&&(isTransient(old)||isTransient(new))->true
  else->false}
 // Same-class presentation changes (alert kind swapping,
 // banner shape changing) morph
 // with the same blur crossfade as a state change; plain data
 // refreshes (position, transcript, percent) do not.
 fun presentationKey(s:IslandState)=when(s){
  is IslandState.Alert->"alert:${s.kind}:${s.label}"
  is IslandState.Peek->
   "peek:${s.actions.isNotEmpty()}:${s.text.isBlank()}"
  is IslandState.Live->
   "live:${isNavLive(s)}:${s.progress>=0}:${s.text.isBlank()}"
  is IslandState.Call->"call:${s.incoming}"
  is IslandState.Recording->"rec:${s.countdown>0}:${s.voice}"
  is IslandState.Stopwatch->"stopwatch:${s.elapsedMs}"
  else->s.key}
 val presentation=presentationKey(state)
 LaunchedEffect(presenceMorph){
  val m=MorphMotion.spring(if(presenceMorph)MorphMotion.Phase.EXPAND
   else MorphMotion.Phase.COLLAPSE)
  presenceWeight.animateTo(if(presenceMorph)1f else 0f,
   spring(dampingRatio=m.damping,stiffness=m.stiffness))}
 // Shell dissolve alpha as a State for the sibling layers
 // (shadow, neck, bubble, privacy) that must fade with the
 // shell. Gated inside presenceDip: at weight 0 morph is not
 // read, so ordinary morphs never invalidate these layers.
 val presenceAlphaState=remember{derivedStateOf{
  presenceAlpha(presenceDip(presenceWeight.value,morph))}}
 // Empty-island hold wiggle: a decaying left-right spring offset
 // in dp, read only in the layer phase. Zero at rest, so idle
 // redraws stay zero.
 val wiggle=remember{Animatable(0f)}
 val wiggleScope=rememberCoroutineScope()
 var wiggleJob by remember{mutableStateOf<Job?>(null)}
 var lastTouch by remember{mutableLongStateOf(0L)}
 val hapCtx=LocalContext.current
 fun hap(k:IsleHaptics.Kind){IsleHaptics.play(hapCtx,k)}
 // Data refresh in its own effect: keying the morph effect by the
 // state object would cancel a running blur morph on any same-class
 // update (e.g. media position) and strand the previous layer.
 LaunchedEffect(state){if(displayed::class==state::class&&
  presentationKey(displayed)==presentation){displayed=state}}
 // Key the morph by the TARGET presentation, never the raw
 // expanded/minimal flags: the effect itself normalises those
 // flags (expanded=true on a non-expandable state -> false),
 // and keying by the raw flags made that write cancel the
 // effect mid-morph -- during delay(70)/animateTo -- stranding
 // morph at ~0 with previous!=null. Incoming content then sat
 // at alpha 0 forever inside a shell already sprung to the new
 // size: Gen's empty wide black pill on any task on/off/touch.
 // Normalising a flag whose target is already false does not
 // change the target, so it no longer relaunches/cancels.
 val targetExpanded=(expanded||state is IslandState.Ringing)&&
  (state is IslandState.Media||
  state is IslandState.Peek||state is IslandState.Timer||
  state is IslandState.Live||state is IslandState.Call||
  state is IslandState.Recording||isFlash(state)||
  state is IslandState.Ringing||
  state is IslandState.Stopwatch)
 val targetMinimal=minimal&&!targetExpanded&&
  (state is IslandState.Media||state is IslandState.Timer||
   state is IslandState.Stopwatch)
 LaunchedEffect(state::class,state.key,targetExpanded,targetMinimal,
  stackActive,stackCount,presentation){
  if(displayed::class==state::class&&displayed.key==state.key&&
   shownExpanded==targetExpanded&&
   shownMinimal==targetMinimal&&shownStack==stackActive&&
   shownStackCount==stackCount&&
   (shownPresentation==""||shownPresentation==presentation)){
   shownPresentation=presentation
   // Same presentation: refresh data only. Never snap morph here --
   // this branch also runs when we force expanded/minimal=false
   // mid-morph, and snapping would kill the running blur crossfade.
   displayed=state
   // Safety net: a previous layer must never strand (see keying
   // note above). If one is somehow still up in the same
   // presentation, finish its morph instead of leaving the
   // incoming layer invisible inside the resized shell.
   if(previous!=null){val m=MorphMotion.spring(motionPhase.value)
    morph.animateTo(1f,spring(dampingRatio=m.damping,stiffness=m.stiffness),
     initialVelocity=morph.velocity)
    previous=null;underPrevious=null;underPresent[0]=0f
    previousWasStack=false;presenceMorph=false}}
  else{
   val wgt0=presenceWeight.value.coerceIn(0f,1f)
   // Presence (activity arriving/leaving) drives a deeper content
   // dissolve on the SAME morph clock; the shell never dissolves
   // (alpha=1, blur=0 every frame). sin(pi*p) is symmetric, so a
   // mid-dissolve reversal is continuous.
   presenceMorph=isPresenceTransition(displayed,state)
   // A->B->C interruption: keep A alive under B for one morph so
   // it melts away from its exact last alpha/blur instead of
   // popping out in a single frame.
   if(previous!=null&&morph.value<0.99f){
    val old=MorphMotion.layer(1f-morph.value,wgt0)
    underPresent[0]=old.alpha;underPresent[1]=old.scale
    underPresent[2]=old.blurDp;underPresent[3]=old.translationYDp
    underPrevious=previous
    underWasStack=previousWasStack
    underActivities=previousActivities
    underStackCount=previousStackCount}
   else{underPrevious=null;underPresent[0]=0f}
   previous=Triple(displayed,shownExpanded,shownMinimal)
   previousWasStack=shownStack
   previousActivities=allActivities
   previousStackCount=shownStackCount
   displayed=state;shownExpanded=targetExpanded;shownMinimal=targetMinimal
   shownStack=stackActive;shownStackCount=stackCount
   shownPresentation=presentation
   if(!preview&&expanded&&!targetExpanded)
    IslandStore.expanded.value=false
   if(!preview&&minimal&&!targetMinimal)
    IslandStore.minimal.value=false
   // Interruptible, Apple-style: if a morph is mid-flight (expand
   // then instantly collapse, peek dismissed mid-blur), do NOT
   // snapTo(0) -- that popped the outgoing layer from its current
   // alpha/blur/scale to fully opaque+max-blur in one frame.
   // Starting the new morph at 1-p keeps the layer that was
   // incoming (now outgoing) at exactly the same alpha
   // (1-(1-p)=p), blur (9(1-p)) and scale (1-0.06(1-p)=0.94+0.06p)
   // it had the frame before; on a reversal the returning layer
   // likewise resumes at the alpha it had faded to. Settled
   // morph (p=1) starts at 0 as before.
   val vel=morph.velocity
   morph.snapTo((1f-morph.value).coerceIn(0f,1f))
   // iOS order of events: the SHELL spring leads. The black
   // capsule starts stretching first, only then does content
   // cross-blur -- outgoing blurring/fading away, incoming
   // resolving from scale 0.90 + blur + fade. Head start is
   // short (30ms): at 70ms + the incoming delay window, an
   // idle->activity morph sat as an empty wide black capsule
   // with nothing in it (Gen's glitch screenshot). Reversals
   // skip the delay so interruption stays 1:1 with the finger.
   // Presence runs slower and more fluid than an ordinary
   // morph: the shell+content dissolve (below) needs time to
   // melt through its midpoint and resolve, Apple-style,
   // instead of snapping between presentations. Same
   // Animatable, so a reversal still resumes at 1-p with the
   // envelope exactly continuous (sin(pi*p) is symmetric).
   val m=MorphMotion.spring(motionPhase.value)
   morph.animateTo(1f,spring(dampingRatio=m.damping,stiffness=m.stiffness),
    initialVelocity=-vel)
   previous=null
   // Settled: drop the flag so the weight decays at rest
   // (envelope is identity at p=1) instead of leaking a
   // partial dissolve into the next ordinary morph. A
   // cancelled effect never reaches here; the interrupting
   // transition sets the flag for itself.
   presenceMorph=false}}
 // Apple timing, Gen's rule: when the island is done -- music
 // not playing, no timer running, nothing happening for ~10s --
 // it goes EMPTY: shell morphs back to the bare idle capsule,
 // no compact slots, no minimal bubble left behind (paused
 // media used to sit in a detached art bubble forever). The
 // 10s runs from the pause / last touch, in every tier
 // (compact, minimal, expanded); any touch, resume, or new
 // activity resets it via the effect keys. A dormant secondary
 // (paused media beside a running timer) retires the same way
 // without touching the primary. Playing media, a running
 // timer, a call and Live Activities are "something", so they
 // stay, exactly like iPhone; expanded still shrinks to
 // compact after 5s untouched.
 fun isDormant(s:IslandState?)=
  (s as? IslandState.Media)?.playing==false||
  (s as? IslandState.Timer)?.paused==true||
  (s as? IslandState.Live)?.let{it.paused||it.progress>=100}==true
 val mediaLive=(displayed as? IslandState.Media)?.playing==true||
  (secondary as? IslandState.Media)?.playing==true
 val voiceLive=displayed is IslandState.Recording||secondary is IslandState.Recording
 LaunchedEffect(mediaLive){if(mediaLive)while(true){
  mediaWaveAnim.animateTo(6.2832f,tween(1350,easing=CubicBezierEasing(0.37f,0f,0.63f,1f)))
  mediaWaveAnim.animateTo(0f,tween(1350,easing=CubicBezierEasing(0.37f,0f,0.63f,1f)))}}
 LaunchedEffect(voiceLive){if(voiceLive)while(true){
  voiceWaveAnim.animateTo(6.2832f,tween(1150,easing=CubicBezierEasing(0.37f,0f,0.63f,1f)))
  voiceWaveAnim.animateTo(0f,tween(1150,easing=CubicBezierEasing(0.37f,0f,0.63f,1f)))}}
 val primaryDormant=isDormant(displayed)
 val dormant=primaryDormant||isDormant(secondary)
 LaunchedEffect(expanded,minimal,displayed::class,secondary?.let{it::class},
  // Track identity too: skipping to a new paused track is
  // "something happening", so its 10s starts fresh.
  (displayed as? IslandState.Media)?.title,
  (secondary as? IslandState.Media)?.title,
  (displayed as? IslandState.Media)?.playing,
  (displayed as? IslandState.Timer)?.paused,
  (displayed as? IslandState.Live)?.let{it.paused||it.progress>=100},
  (secondary as? IslandState.Media)?.playing,
  (secondary as? IslandState.Timer)?.paused,
  (secondary as? IslandState.Live)?.let{it.paused||it.progress>=100},lastTouch){
  when{
   preview->Unit
   // Expanded active primary collapses first (5s); the dormant
   // secondary then retires on the next pass.
   displayed is IslandState.Ringing->Unit // ringing never auto-collapses
   expanded&&!primaryDormant->{delay(5000);IslandStore.expanded.value=false}
   dormant->{delay(5000);IslandStore.retireDormant()}
   else->Unit}}
 val expandable=displayed is IslandState.Media||displayed is IslandState.Peek||
  displayed is IslandState.Timer||displayed is IslandState.Live||
  displayed is IslandState.Call||displayed is IslandState.Recording||displayed is IslandState.Locked||isFlash(displayed)||
  displayed is IslandState.Ringing
 // EVEN SIZES: one geometry per presentation tier, identical
 // for every activity, so switching activities never resizes
 // the pill. Compact is one size; minimal splits -- the shell
 // returns to the exact idle size around the camera and the
 // activity detaches into the round bubble beside it. Idle and
 // compact sizes come from IslandGeom (cutout plus padding),
 // shared with the service window tiers.
 val (idleWF,idleHF)=IslandGeom.idleSizeDp(idleMode,holeWDp,holeHDp,
  calibScaleX,calibScaleY,calibShape,privacyActive)
 val idleW=(idleWF*prefs.blankScale).dp
 val compactW=(IslandGeom.compactWidthDp(holeWDp,calibScaleX,if(screenWDp>0f)screenWDp else 360f)*prefs.compactScale).dp
 val compactHF=IslandGeom.pillHeightDp(holeHDp,calibScaleY)
 val pillH=compactHF.dp
 val idleH=(idleHF*prefs.blankScale).dp
 // Target geometry per presentation, shared by the shell spring
 // and BOTH morph layers: each layer renders at its own final
 // size (see MorphLayer), so content never reflows inside the
 // springing shell -- reflowing text/controls every frame was
 // the visible interaction jitter.
 // Explicit Pair(...) throughout: `expandedW to if/when{...}` does
 // not parse (a control-structure expression cannot be the right
 // operand of an infix call), which broke CI.
 val expandedW=((if(maxWDp>0f)maxWDp else if(screenWDp>0f)IslandGeom.expandedWidthDp(screenWDp) else 338f)*prefs.expandedScale).dp
 fun sizeFor(s:IslandState,exp:Boolean,min:Boolean):Pair<Dp,Dp>{
  return when(s){
   is IslandState.Idle->Pair(idleW,idleH)
   is IslandState.Media->when{
    exp->Pair(expandedW,196.dp)
    // Minimal main shell is a capsule at pill height (Apple:
    // idle-width pill + detached bubble), never the fit-camera
    // idle disc: that read as an empty black circle beside
    // the bubble (#10). Sync IslandService.presetDp.
    min->Pair(maxOf(idleW,86.dp),pillH)
    else->Pair(compactW,pillH)}
   is IslandState.Timer->when{
    // 88 = 12+12 MorphLayer pad + 64 content (label + 36sp
    // digits); 92 with top-anchored content left a black
    // empty bottom third (FRAME-BUGS #12).
    exp->Pair(expandedW,88.dp)
    min->Pair(maxOf(idleW,86.dp),pillH)
    else->Pair(compactW,pillH)}
   is IslandState.Live->when{
    // Maps compact is direction-arrow only: a narrower pill
    // that hugs the arrow and the lens, no text to truncate.
    !exp&&isNavLive(s)->Pair(
     IslandGeom.mapsCompactWidthDp(idleW.value).dp,pillH)
    !exp->Pair(compactW,pillH)
    // Expanded maps/voice are banner capsules, not tall cards.
    isNavLive(s)->Pair(expandedW,152.dp)
    // Stopwatch is a single centred row (title + elapsed +
    // glyph), not a generic text card: 112 left its lower
    // half empty (#12). Same 88 as the timer row.
    s.subText.equals("Stopwatch",true)&&s.startedAtMs>0->
     Pair(expandedW,88.dp)
    s.progress>=0->Pair(expandedW,124.dp)
    s.text.isBlank()->Pair(expandedW,92.dp)
    else->Pair(expandedW,112.dp)}
   is IslandState.Call->
    if(s.incoming||exp)Pair(expandedW,112.dp) else Pair(compactW,pillH)
   is IslandState.Hello->Pair(minOf(288.dp,expandedW),96.dp)
   is IslandState.Ringing->Pair(expandedW,112.dp)
   is IslandState.Peek->Pair(expandedW,when{
    !exp->84.dp
    s.actions.isNotEmpty()->140.dp
    s.text.isBlank()->96.dp
    else->116.dp})
   // Charging compact peek: the capsule widens to ~320 wide
   // (bolt+battery left, green percent right), holds briefly,
   // then collapses back -- never a tall banner.
   is IslandState.Alert->when{
    !preview&&!alertAllowed(s)->Pair(idleW,idleH)
    // Every small system update is a compact pill, never an
    // expanded banner: glyph left, label, status dot right.
    !isFlash(s)->Pair(IslandGeom.systemPillWidthDp(
      if(s.label=="Ring")"ring" else "silent",
      if(screenWDp>0f)screenWDp else 360f).dp,pillH)
    // Flashlight expanded: narrow tall card sized to its
    // content (percent + arc + 64dp glyph). The old
    // flashExpandedSizeDp (~168x180) left a large empty
    // grey card around a tiny detached arc (#11). Keep in
    // sync with IslandService.presetDp.
    isFlash(s)&&exp->Pair(
     minOf(expandedW.value*0.48f,164f).dp,204.dp)
    // Flashlight compact: torch glyph only beside the lens.
    isFlash(s)->Pair(maxOf(idleW+64.dp,124.dp),pillH)
    else->Pair(IslandGeom.systemPillWidthDp("silent",
      if(screenWDp>0f)screenWDp else 360f).dp,pillH)}
   // 84 = 12+12 pad + 60 row (52-54dp stop control);
    // 92 top-anchored read as a huge empty shell (#4/#12).
   is IslandState.Recording->if(exp)Pair(expandedW,84.dp)
    else Pair(compactW,pillH)
   is IslandState.Locked->Pair(maxOf(idleW,72.dp),pillH)
   is IslandState.TimerPicker->Pair(expandedW,140.dp)
   else->Pair(idleW,idleH)}}
 val (tw0,th0)=sizeFor(displayed,shownExpanded,shownMinimal)
 val tw=if(stackActive)expandedW else if(privacyActive&&!shownExpanded&&!shownMinimal)tw0+20.dp else tw0
 val th=if(stackActive)
  IslandGeom.stackHeightDp(allActivities.size).dp else th0
 val big=stackActive||shownExpanded||displayed is IslandState.TimerPicker||
  (displayed as? IslandState.Call)?.incoming==true||
  displayed is IslandState.Hello||displayed is IslandState.Peek||
  displayed is IslandState.Ringing||
  (displayed as? IslandState.Alert)?.let{
   isFlash(it)&&shownExpanded&&alertAllowed(it)}==true
 // ONE spring for width/height/radius. Switching specs when
 // `big` flips mid-flight reset velocity and read as jitter;
 // separate springs also let w/h/radius settle out of sync.
 // The window is fixed per tier (service side), so this spring
 // runs entirely inside it -- no per-frame window IPC.
 // The spec is chosen once per target size and then held for
 // the whole morph. Recomputing it on every recomposition
 // flipped an in-flight expansion onto the collapse spec the
 // moment any data tick recomposed the pill, which read as a
 // mid-morph glitch. Direction is read against the previous
 // target, held in a plain holder updated only here.
 val lastTarget=remember{mutableListOf<Dp?>(null,null)}
 // ONE phase and ONE spring for the shell size, the morph clock
 // and the presence envelope. Remembered alongside the target
 // size so an in-flight morph is never re-specified mid-flight
 // by a data tick, and shell/content settle as one body.
 val spec=remember(tw,th){
  val pw=lastTarget[0];val ph=lastTarget[1]
  lastTarget[0]=tw;lastTarget[1]=th
  val phase=MorphMotion.phase(pw?.value,ph?.value,tw.value,th.value,
   compactW.value,pillH.value)
  motionPhase.value=phase
  val m=MorphMotion.spring(phase)
  spring<Dp>(dampingRatio=m.damping,stiffness=m.stiffness)}
 // Deferred reads: keep the animation States undelegated and read
 // .value only inside layout/graphicsLayer/draw lambdas below.
 // Delegated `by` reads here subscribed this whole composable to
 // every spring frame, so each morph frame recomposed the entire
 // pill (both content layers, text, glass setup, gesture lambdas)
 // just to resize the shell. Now a morph frame is layout+draw
 // only -- zero recomposition -- which is where the jank/RAM went.
 val wState=animateDpAsState(tw,spec,label="w")
 val hState=animateDpAsState(th,spec,label="h")
 // Corner radius is derived from the current animated height
 // every frame, never sprung separately: a separate radius
 // spring reached its small target while the shell was still
 // tall and wide, squaring the corners mid-collapse.
 var pressed by remember{mutableStateOf(false)}
 val pressScale by animateFloatAsState(if(pressed&&!big)0.96f else 1f,
  spring(dampingRatio=0.55f,stiffness=380f),label="press")
 // Central exclusion zone: physical hole (calibrated) + clearance.
 // No glyph/text may render inside it -- the lens hides it (Gen's
 // S24 photos: title/countdown/label ran under the camera).
 val holeGuardDp=(maxOf(holeWDp,holeHDp)*calibScaleX).coerceIn(16f,30f)+12f
 val ctx0=LocalContext.current
 fun openApp(){val d=displayed
  val intent=when(d){is IslandState.Peek->d.openIntent
   is IslandState.Live->d.openIntent;is IslandState.Timer->d.openIntent
   is IslandState.Ringing->d.openIntent;else->null}
  val pkg=when(d){is IslandState.Media->d.pkg;is IslandState.Peek->d.pkg
   is IslandState.Live->d.pkg;is IslandState.Timer->d.pkg
   is IslandState.Call->d.pkg;is IslandState.Ringing->d.pkg;else->""}
  try{if(intent!=null)intent.send()
   else if(pkg.isNotBlank()){
    val launch=ctx0.packageManager.getLaunchIntentForPackage(pkg)
    if(launch!=null)ctx0.startActivity(
     launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}}catch(e:Exception){}
  if(d is IslandState.Peek)IslandStore.dismissTransient(d)
  IslandStore.expanded.value=false}
 // Gesture handlers. One unified pointer loop below --
 // separate detectTap+detectDrag competed and swipes died.
 // Inline lambdas, NOT ::localFun references: a reference taken
 // before its local-fun declaration captured the composition
 // values of whichever recomposition created it, so gestures
 // acted on stale state. A fresh lambda per recomposition +
 // rememberUpdatedState means the Unit-keyed pointer loop
 // always calls the latest handler; expanded/minimal are read
 // from the flows at gesture time.
 val tapH by rememberUpdatedState({
  hap(IsleHaptics.Kind.TAP);when{
  IslandStore.minimal.value->IslandStore.minimal.value=false
  isFlash(displayed)->IslandStore.expanded.value=
   !IslandStore.expanded.value
  displayed is IslandState.Alert||displayed is IslandState.Hello->
   IslandStore.dismissTransient()
  displayed is IslandState.Idle->Unit // idle tap does nothing
  displayed is IslandState.Ringing->Unit // system settings: no foreground switch
   else->openApp()}})
 val longH by rememberUpdatedState({
  hap(IsleHaptics.Kind.LONG);when{
  displayed is IslandState.Ringing->Unit // focus state: no toggle
  expandable->IslandStore.expanded.value=!IslandStore.expanded.value
  // Holding the empty island: a slight left-right spring
  // wiggle and nothing else -- no expand, no card. A nudge to
  // one side, then an under-damped spring back through centre
  // with decaying overshoot. Layer-phase offset only.
  displayed is IslandState.Idle->{
   wiggleJob?.cancel()
   wiggleJob=wiggleScope.launch{
    wiggle.animateTo(2.5f,tween(90))
    wiggle.animateTo(0f,spring(dampingRatio=0.55f,stiffness=300f))}}
  else->Unit}})
 val downH by rememberUpdatedState({
  hap(IsleHaptics.Kind.EXPAND);when{
  // Swipe down on the expanded island does nothing; on the
  // empty island it also does nothing.
  IslandStore.stackShown.value->Unit
  IslandStore.expanded.value->IslandStore.showStack()
  expandable->IslandStore.expanded.value=true
  else->Unit}})
 val upH by rememberUpdatedState({
  hap(IsleHaptics.Kind.SELECT);when{
  displayed is IslandState.Ringing->Unit
  // Swipe up collapses ONE tier: stack -> expanded card it came
  // from, expanded -> compact, compact -> switch/minimal below.
  IslandStore.stackShown.value->{IslandStore.stackShown.value=false
   IslandStore.expanded.value=true}
  IslandStore.expanded.value->IslandStore.expanded.value=false
  // Swipe up on the compact island moves to the next live
  // activity (tap-to-switch kept); with only one activity it
  // shrinks media/timer to minimal as before.
  secondary!=null&&!IslandStore.minimal.value->
   IslandStore.focusNext(1)
  !IslandStore.minimal.value&&(displayed is IslandState.Media||
   displayed is IslandState.Timer)->IslandStore.minimal.value=true
  displayed is IslandState.Peek||
   displayed is IslandState.Alert||displayed is IslandState.Hello->
   IslandStore.dismissTransient()
  else->Unit}})
 val sideH by rememberUpdatedState<(Int)->Unit>({ dir->
  hap(IsleHaptics.Kind.SELECT);when{
  displayed is IslandState.Peek||
   displayed is IslandState.Alert->IslandStore.dismissTransient()
  else->IslandStore.focusNext(dir)}})
 // Detached minimal bubble: the primary activity itself when
 // it has shrunk to minimal, else the secondary activity beside
 // a compact primary. One bubble, one size per kind (round, or
 // wider for a timer countdown). It is placed from the shell
 // centre (see root below), never in a row that could pull the
 // shell off the camera.
 val bubbleState=if(displayed is IslandState.Locked)null else if(shownMinimal)displayed else secondary?.takeIf{!big&&
  (displayed as? IslandState.Alert)?.label !in
   listOf("Charging","Silent","Vibrate","Ring","Do Not Disturb")}
 // True circle for every kind: width and height are exactly
 // the island (pill) height, never a wider oval for a
 // countdown. The detached indicator disc is the smaller
 // sibling: pill height scaled by the indicator-size pref.
 val bubbleDiameterDp=compactHF
 val indicatorDiameterDp=compactHF*indSize
 val bubbleWDp=if(bubbleState!=null)bubbleDiameterDp else null
 // Bubble enter/exit fraction on the shell spring spec: scale,
 // alpha and glyph blur all read it in the layer phase. The
 // bubble keeps its last width while shrinking out so it does
 // not snap narrower the frame the activity ends.
 // Plain holder, not snapshot state: written during
 // composition, read in the layout phase.
 val lastBubbleW=remember{floatArrayOf(37f)}
 lastBubbleW[0]=bubbleDiameterDp
 // Slightly under-damped: the overshoot past 1 is the droplet
 // snap-off recoil, the undershoot on merge pulls it into the shell.
 val bubbleMotion=MorphMotion.spring(MorphMotion.Phase.SMALL)
 val bubbleFrac=animateFloatAsState(if(bubbleState!=null)1f else 0f,
  spring(dampingRatio=bubbleMotion.damping,
   stiffness=bubbleMotion.stiffness),label="bubble")
 val bubbleBlurCache=remember{MorphBlurCache()}
 // Glyph kept through the exit merge (it used to pop out the frame
 // the activity ended, leaving an empty black bubble to shrink),
 // then dropped once the merge has settled so a retained timer
 // glyph cannot tick/redraw at idle under the alpha-0 layer.
 var lastBubble by remember{mutableStateOf<IslandState?>(null)}
 // Identity only: writing every data update here would schedule
 // a second recomposition per media/nav tick for a glyph that is
 // only ever read during the exit merge.
 SideEffect{bubbleState?.let{
  if(lastBubble?.key!=it.key||lastBubble?.javaClass!=it.javaClass)
   lastBubble=it}}
 LaunchedEffect(bubbleState,bubbleFrac.value){
  if(bubbleState==null && bubbleFrac.value<=0.02f) lastBubble=null
 }
 val bubbleGlyph=bubbleState?:lastBubble
 // Glyph blur morph when the bubble's activity swaps in place
 // (tap-switch: old primary drops into the bubble) instead of an
 // instant glyph cut. Read in the layer phase only.
 val bubbleGlyphMorph=remember{Animatable(1f)}
 // Hit gating crosses only twice per split/merge, so composition
 // never subscribes to per-frame bubble progress. A budding or
 // merged bubble is visually invisible and must not eat taps
 // meant for the shell or the status bar beside it.
 var bubbleHittable by remember{mutableStateOf(false)}
 LaunchedEffect(Unit){snapshotFlow{
  bubbleFrac.value>0.45f&&presenceAlphaState.value>0.45f
 }.collect{bubbleHittable=it}}
 var lastBubbleGlyphKey by remember{mutableStateOf<String?>(null)}
 LaunchedEffect(bubbleGlyph?.key){
  val k=bubbleGlyph?.key
  if(k!=null&&lastBubbleGlyphKey!=null&&k!=lastBubbleGlyphKey&&
   bubbleState!=null){
   val gv=bubbleGlyphMorph.velocity
   bubbleGlyphMorph.snapTo(0f)
   val m=MorphMotion.spring(MorphMotion.Phase.SMALL)
   bubbleGlyphMorph.animateTo(1f,spring(dampingRatio=m.damping,
    stiffness=m.stiffness),initialVelocity=-gv)}
  if(k!=null)lastBubbleGlyphKey=k}
 val rootCoords=remember{CoordsHolder()}
 // Shell centre pinned from window LEFT edge (expanded centre),
 // never root centre: window width varies by tier and resize
 // lag then cannot move centre. Preview centres in its stage.
 val fixedCentreDp=if(preview||maxWDp<=0f)null
  else IslandGeom.TOUCH_PAD_X_DP+maxWDp/2f
 val shellFracX=remember{floatArrayOf(0f)}
 val shellFracY=remember{floatArrayOf(0f)}
 val bubbleFracX=remember{floatArrayOf(0f)}
 val privacyFracX=remember{floatArrayOf(0f)}
 // Privacy indicator placement. Idle (and big cards, where an
 // outside circle would leave the screen): inside the shell's
 // right edge. Compact activity: just outside the right edge
 // (past the bubble when one is present) in a small black
 // circle. The offset of the indicator centre from the shell's
 // right edge springs between those anchors on the shell spec,
 // so idle -> activity carries the dot out through the edge
 // instead of popping; the black disc fades in as it leaves.
 val privacyOutside=false
 val privacyOffsetTarget=when{
  privacyOutside->(IslandGeom.rightExtraDp(bubbleWDp,false)+
   IslandGeom.SIDE_GAP_DP+indicatorDiameterDp/2f).dp
  big->(-24f).dp
  else->(-16f).dp}
 val privacyOffset=animateDpAsState(privacyOffsetTarget,spec,label="privX")
 val privacyYTarget=if(big&&privacyActive)
  (IslandGeom.TOUCH_TOP_DP+24f).dp
  else(IslandGeom.TOUCH_TOP_DP+compactHF/2f).dp
 val privacyY=animateDpAsState(privacyYTarget,spec,label="privY")
 val privacyDisc=animateFloatAsState(if(privacyOutside)1f else 0f,
  spring(dampingRatio=bubbleMotion.damping,
   stiffness=bubbleMotion.stiffness),label="privDisc")
 // Indicator presence fades/scales on toggle only; composed
 // only while visible, so an idle island with no camera/mic/
 // location in use draws nothing extra.
 var privacyShown by remember{mutableStateOf(false)}
 val privacyAnim=remember{Animatable(0f)}
 LaunchedEffect(privacyActive){
  if(privacyActive){privacyShown=true
   privacyAnim.animateTo(1f,spring(dampingRatio=bubbleMotion.damping,
    stiffness=bubbleMotion.stiffness))}
  else if(privacyShown){delay(1400)
   if(!privacyActive){val m=MorphMotion.spring(MorphMotion.Phase.COLLAPSE)
    privacyAnim.animateTo(0f,spring(dampingRatio=m.damping,
     stiffness=m.stiffness));privacyShown=false}}}
 // Location: left outside only. Waterdrop split/merge, blur-out on expand.
 var locationShown by remember{mutableStateOf(false)}
 val locationAnim=remember{Animatable(0f)}
 val locationTarget=showLocation&&!big
 LaunchedEffect(locationTarget){
  if(locationTarget){locationShown=true
   locationAnim.animateTo(1f,spring(dampingRatio=bubbleMotion.damping,
    stiffness=bubbleMotion.stiffness))}
  else if(locationShown){val m=MorphMotion.spring(MorphMotion.Phase.COLLAPSE)
   locationAnim.animateTo(0f,spring(dampingRatio=m.damping,
    stiffness=m.stiffness));locationShown=false}}
 // Root fills the overlay window and carries the gesture loop,
 // so the hit area is the full shell plus the window's
 // transparent pad (IslandGeom: 30dp sides, 22 top, 34 bottom,
 // more on the right when a bubble/privacy circle sits there)
 // -- the whole island, not just the part over the camera.
 // Children are placed from the root centre in the layout
 // phase: shell centre == root centre == window centre ==
 // cutout centre at every morph frame, whatever the window
 // width does. The old row-plus-offset layout put the shell a
 // fixed 16dp right of centre and let window/root width
 // mismatches coerce the layout and shift it sideways when an
 // activity ended.
 CompositionLocalProvider(LocalMediaWavePhase provides mediaWaveAnim.asState(), LocalVoiceWavePhase provides voiceWaveAnim.asState()){
 Box(Modifier.fillMaxSize()
  .onGloballyPositioned{rootCoords.c=it}
  .pointerInput(Unit){if(preview)return@pointerInput
   // iPhone gesture grammar, classified by WHERE the finger
   // lands relative to the shell centre, not just direction
   // (Gen S24: "Touch target not good, gestures need work. See
   // how iPhone Dynamic Island touch gestures work"):
   //  * tap (release <300ms, drift <16dp) = open the app
   //  * touch-and-hold 320ms = expand (toggle; empty = wiggle)
   //  * swipe DOWN, or from the CENTRE outward = expand
   //  * swipe UP, or from a SIDE inward = collapse
   //    (expanded -> compact -> minimal, banner dismiss)
   //  * swipe ACROSS the whole island (side to opposite side),
   //    or flick a side outward = switch activities
   // Direction lock: the first axis past the 8dp slop wins for
   // the whole touch, so a diagonal drag can't fire expand
   // then switch (or vice versa). Thresholds are lower than
   // v0.12.1 (18/30dp + 12dp slop ate real gestures) and a tap
   // tolerates 16dp of finger roll.
   // Interaction-glitch fixes, all load-bearing:
   //  * positions are ROOT coordinates: the root box is centre-
   //    anchored and resizes with the shell spring, so local
   //    coordinates of a stationary finger drift by half the
   //    width delta mid-morph -- a tap during collapse read as
   //    a horizontal swipe and switched activities.
   //  * a touch a child control consumed (play/pause, scrubber
   //    drag, call answer/decline, glass buttons,
   //    bubble) never also fires the island gesture: scrubbing
   //    used to switch activity at 30dp, tapping answer also
   //    opened the dialer, bubble tap double-fired.
   //  * one pointer id is tracked: a second finger lifting no
   //    longer ends the touch and re-fires as a fresh tap/swipe.
   //  * tap requires a real Release, not a cancellation.
   val vSwipePx=14.dp.toPx();val slop=8.dp.toPx()
   val centerZonePx=28.dp.toPx();val sideZonePx=40.dp.toPx()
   val outPx=24.dp.toPx();val inPx=20.dp.toPx()
   val inFirePx=44.dp.toPx();val acrossPx=64.dp.toPx()
   val flickPx=36.dp.toPx();val tapDriftPx=16.dp.toPx()
   awaitPointerEventScope{while(true){
    val down=awaitPointerEvent().changes.firstOrNull{it.pressed}?:continue
    val pid=down.id
    fun rootPos(ch:PointerInputChange)=
     rootCoords.c?.localToRoot(ch.position)?:ch.position
    var childHandled=down.isConsumed
    if(!childHandled)pressed=true
    lastTouch=System.currentTimeMillis()
    val startPos=rootPos(down);val startTime=down.uptimeMillis
    // Shell centre in root coords: the root fills the window
    // and the shell is centre-anchored in it, so centre x is
    // half the root width at touch-down.
    val centerX=fixedCentreDp?.dp?.toPx()?:
     ((rootCoords.c?.size?.width?:0)/2f+centreOffsetDp.dp.toPx())
    val startRel=startPos.x-centerX
    var fired=false;var longFired=false;var longCancelled=false
    var lockedAxis=0 // 1=vertical 2=horizontal
    var maxDrift=0f
    val longAt=System.currentTimeMillis()+320
    while(true){
     val ev=withTimeoutOrNull(
      if(fired||longFired||longCancelled||childHandled)Long.MAX_VALUE
      else (longAt-System.currentTimeMillis()).coerceAtLeast(1)){
      awaitPointerEvent() }
     if(ev==null){ // held still (16dp roll tolerated) -> long
      // press; moved further -> long cancelled, swipe still fires
      if(!fired&&!childHandled&&maxDrift<tapDriftPx){
       longFired=true;longH()}
      else longCancelled=true
      continue}
     val ch=ev.changes.firstOrNull{it.id==pid}?:break
     if(ch.isConsumed&&!childHandled){childHandled=true;pressed=false}
     val pos=rootPos(ch)
     val dx=pos.x-startPos.x;val dy=pos.y-startPos.y
     maxDrift=maxOf(maxDrift,abs(dx),abs(dy))
     // Long child interaction (scrubbing) counts as touching:
     // expanded must not auto-collapse mid-scrub. Throttled so
     // move events don't recompose per frame.
     if(childHandled){val now=System.currentTimeMillis()
      if(now-lastTouch>1000)lastTouch=now}
     if(lockedAxis==0&&(abs(dx)>slop||abs(dy)>slop))
      lockedAxis=if(abs(dy)>=abs(dx))1 else 2
     if(!fired&&!longFired&&!childHandled){
      when{
       lockedAxis==1&&dy>vSwipePx->{fired=true;downH()}
       lockedAxis==1&&dy<-vSwipePx->{fired=true;upH()}
       lockedAxis==2->{
        val posRel=startRel+dx
        // Swipe across the compact island = next task, in
        // priority order, whichever way the finger travels.
        // This outranks centre-out expand / side-in collapse
        // whenever another activity is waiting; with nothing
        // waiting the old grammar below still applies. In the
        // stack, card swipes are consumed by the cards.
        if(!IslandStore.expanded.value&&
         !IslandStore.stackShown.value&&
         IslandStore.secondary.value!=null&&abs(dx)>36.dp.toPx()){
         fired=true;sideH(if(dx<0)1 else -1)}
        val inward=startRel!=0f&&(dx>0)!=(startRel>0)
        if(!fired)when{
         // Across FIRST: a fast traverse can jump past the
         // side-in distance in one event; landing on the
         // opposite side is a switch, never a collapse.
         abs(startRel)>sideZonePx&&inward&&abs(dx)>acrossPx&&
          (posRel>0)!=(startRel>0)&&abs(posRel)>inPx->
           {fired=true;sideH(if(dx<0)-1 else 1)}
         // Centre outward = expand.
         abs(startRel)<=centerZonePx&&abs(dx)>outPx->
          {fired=true;downH()}
         // Side inward = collapse once clearly heading in
         // (44dp) while still on the starting side; a shorter
         // side-in collapses on release below, so a traverse
         // that crosses the centre can still become a switch.
         abs(startRel)>sideZonePx&&inward&&abs(dx)>inFirePx&&
          (posRel>0)==(startRel>0)->
          {fired=true;upH()}
         // Flick a side outward = switch activities.
         abs(startRel)>sideZonePx&&!inward&&abs(dx)>flickPx->
          {fired=true;sideH(if(dx<0)-1 else 1)}}}}}
     if(!ch.pressed){
      if(!fired&&!longFired&&!childHandled&&
       ev.type==PointerEventType.Release){
       val inward=startRel!=0f&&(dx>0)!=(startRel>0)
       when{
        // Side-in released before traverse distance: collapse.
        lockedAxis==2&&abs(startRel)>sideZonePx&&inward&&
         abs(dx)>inPx->upH()
        // Tap = open app: quick release, small drift. Finger
        // roll up to 16dp counts; the old axis-lock requirement
        // ate taps that drifted past the 12dp slop.
        ch.uptimeMillis-startTime<300&&maxDrift<tapDriftPx->tapH()}}
      break}}
    pressed=false}}},
  contentAlignment=Alignment.TopStart){
  // Drawn soft shadow behind the shell in every presentation:
  // a few expanding low-alpha rounded rects read in the draw
  // phase, so it tracks the spring with no recomposition and
  // no window-level elevation change to jump on tier swaps.
  Canvas(Modifier.fillMaxSize()){
   val ps=pressScale
   // Shadow dissolves/scales with the shell on a presence
   // morph, centre-anchored like it; a crisp full shadow
   // behind a faded shell read as a ghost capsule.
   val dip=presenceDip(presenceWeight.value,morph)
   val pScale=(1f-0.02f*dip)*
    (0.55f+0.45f*shellPresenceAnim.value.coerceIn(0f,1f))
   val sw=wState.value.toPx()*ps*pScale
   val sh=hState.value.toPx()*ps*pScale
   val compactPx=compactHF.dp.toPx()
   val top0=IslandGeom.TOUCH_TOP_DP.dp.toPx()+
    if(hState.value.toPx()<=compactPx+4.dp.toPx())
     (compactPx-hState.value.toPx())/2f else 0f
   val top=top0+(hState.value.toPx()*ps-sh)/2f
   val left=(fixedCentreDp?.dp?.toPx()?:(size.width/2f+
    centreOffsetDp.dp.toPx()))-sw/2f+
    wiggle.value.dp.toPx()
   val r=minOf(44.dp.toPx(),sh/2f)
   for(i in 3 downTo 1){val grow=i*2.2.dp.toPx()
    val expansion=((sh-compactPx)/(120.dp.toPx()-compactPx)).coerceIn(0f,1f)
    drawRoundRect(Color.Black.copy(alpha=0.02f*expansion/i),
     Offset(left-grow,top-grow*0.30f+i*0.17.dp.toPx()),
     Size(sw+grow*2f,sh+grow*0.85f),CornerRadius(r+grow,r+grow))}}
  // Flat opaque black shell in every presentation, with a very
  // thin hairline boundary. Placed by layout from the root centre;
  // wiggle/press are layer-phase transforms, so a morph or
  // wiggle frame is layout+draw only, zero recomposition.
  Box(Modifier.layout{measurable,constraints->
    val sw=wState.value.roundToPx();val sh=hState.value.roundToPx()
    // Symmetric 24dp pad around the shell inside its layer:
    // room for the presence blur to feather past the shell
    // edge instead of clipping at the layer bounds. Symmetric,
    // so the layer centre is still exactly the shell centre.
    val padPx=24.dp.roundToPx()
    val placeable=measurable.measure(
     Constraints.fixed(sw+padPx*2,sh+padPx*2))
    val rw=if(constraints.maxWidth==Constraints.Infinity)sw
     else constraints.maxWidth
    val rh=if(constraints.maxHeight==Constraints.Infinity)sh
     else constraints.maxHeight
    // Centre-pin compact/idle/minimal shells on the lens:
    // idle exact-fit height is shorter than compact, so
    // top-pinning put its centre above the camera. Big
    // cards keep the top pin.
    val compactPx=compactHF.dp.roundToPx()
    val exactTop=IslandGeom.TOUCH_TOP_DP.dp.toPx()+
     maxOf(0f,(compactPx-hState.value.toPx())/2f)
    val topPx=exactTop.toInt()
    shellFracY[0]=exactTop-topPx
    val exactLeft=(fixedCentreDp?.dp?.toPx()?:(rw/2f+
     centreOffsetDp.dp.toPx()))-wState.value.toPx()/2f-padPx
    shellFracX[0]=exactLeft-exactLeft.toInt()
    layout(rw,rh){placeable.place(
     exactLeft.toInt(),topPx-padPx)}}){
  // Presence dissolve: shell AND content (this layer wraps
  // both) blur + scale + fade through the morph midpoint and
  // resolve back -- the fruity disappear/reappear. Identity
  // at p=0 and p=1 (sin envelope), so no pop when a morph
  // starts, settles, or reverses; centre origin and no
  // translation, so the capsule never shifts sideways off
  // the cutout while it melts. Blur is the same quantized,
  // cached, null-at-rest effect the content layers use, so
  // a settled island pays no offscreen pass.
  Box(Modifier.fillMaxSize().graphicsLayer{
    // Subpixel centre: layout placement is integer px and shell
    // width parity flips as it springs, alternating centre by
    // 0.5px. Compensate fractionally in layer phase so centre
    // is exact every frame. Root width is fixed (service), so
    // size.width here is stable across tiers.
    translationX=shellFracX[0];translationY=shellFracY[0]
    // Presence envelope: appear/disappear melts through a
    // slight shrink + fade + blur at the morph midpoint and
    // resolves crisp at both ends, so no presentation ever
    // pops in or vanishes in one frame. Restart/stop drives
    // shellPresence to 0 and back for a full dissolve into
    // (and regrow out of) the cutout. Settled = identity, no
    // offscreen pass at rest.
    val pres=shellPresenceAnim.value.coerceIn(0f,1f)
    alpha=1f // flat black shell, every frame
    val sc=0.72f+0.28f*pres
    // Droplet stretch: while the bubble splits/merges the
    // shell elongates a touch toward it, then relaxes.
    scaleX=sc*(1f+0.028f*kotlin.math.sin(locationAnim.value*3.14159f));scaleY=sc*(1f-0.012f*kotlin.math.sin(locationAnim.value*3.14159f))
    transformOrigin=TransformOrigin(0.5f,0.5f)
    renderEffect=null}
   .padding(24.dp)){
  Box(Modifier.fillMaxSize()
   .graphicsLayer{scaleX=pressScale;scaleY=pressScale
    translationX=wiggle.value.dp.toPx()
    // Press squish pinned to the top edge: centre origin moved
    // the shell off the camera hole while touching it.
    transformOrigin=TransformOrigin(0.5f,0f)
    // Radius never exceeds half the CURRENT height: on collapse
    // the radius spring raced to 18.5dp while height was still
    // ~150dp, squaring the corners mid-morph.
    shape=RoundedCornerShape(minOf(44.dp,hState.value/2));clip=true}
   .background(Color.Black)
   .drawWithContent{drawContent()
    val swd=maxOf(1f,hairlineDp.dp.toPx())
    val r=minOf(44.dp.toPx(),hState.value.toPx()/2f)
    // Hairline tiers (#8/#10): 0.03 was invisible on black --
    // compact slots floated with no shell shape and the minimal
    // main pill vanished beside its bubble. Small shells get
    // the strongest rim, big cards the faintest.
    drawRoundRect(Color.White.copy(alpha=when{
     shownMinimal||displayed is IslandState.Idle->0.30f
     shownExpanded||shownStack->0.09f
     else->0.15f}),
     Offset(swd/2f,swd/2f),Size(size.width-swd,size.height-swd),
     CornerRadius(r,r),style=Stroke(swd))},
   contentAlignment=Alignment.Center){
   // Shared-element glide: media art + waveform are the SAME
   // elements in compact and expanded -- they travel and resize
   // between slots instead of cross-blurring. During a media
   // expand/collapse both content layers hide their copy and
   // one glide layer moves art/waveform on the morph curve.
   // Keep the glide mounted after settle too so the waveform
   // phase/state never restarts on collapse (same composable).
   val glideFrom=previous?.takeIf{(old,oe,om)->
    old is IslandState.Media&&displayed is IslandState.Media&&
    oe!=shownExpanded&&!om&&!shownMinimal}
   val mediaDisplayed=displayed as? IslandState.Media
   val settledMediaGlide=mediaDisplayed!=null&&previous==null&&
    !shownStack&&!shownMinimal
   val showMediaGlide=glideFrom!=null||settledMediaGlide
   // Glyph scale follows calibration: at 76%/75% the slots
   // shrink and re-centre with the pill instead of crowding
   // its edges at full size. Expanded cards keep full size.
   val glyphScale=(kotlin.math.sqrt(calibScaleX*calibScaleY))
    .coerceIn(0.65f,1.35f)
   // Right-side inset for an in-shell privacy disc beside a bubble,
   // sized from the actual indicator diameter so the disc never
   // overlaps the trailing slot. Retained for outgoing layers so
   // their slots don't jump when the indicator disappears.
   val trailingInset=if(privacyActive&&bubbleState!=null&&!big)
    indicatorDiameterDp+6f else 0f
   // Third layer for A->B->C interruptions: A melts out from its
   // exact last alpha/blur while B resolves out and C resolves in.
   if(underPresent[0]>0.01f)underPrevious?.let{(old,oldExpanded,oldMinimal)->
    val (pw,ph)=if(underWasStack)
     Pair(expandedW,IslandGeom.stackHeightDp(
      maxOf(underActivities.size,underStackCount)).dp)
     else sizeFor(old,oldExpanded,oldMinimal)
    MorphLayer(morph,presenceWeight,false,old,oldExpanded,oldMinimal,
     minOf(pw,if(maxWDp>0f)maxWDp.dp else pw),ph,
     stack=underWasStack,trailingPad=underTrailingPad[0].dp,
     retainedStart=MorphMotion.Layer(underPresent[0],underPresent[1],
      underPresent[2],underPresent[3])){
     if(underWasStack)StackContent(underActivities)
     else Content(old,oldExpanded,false,oldMinimal,holeGuardDp,
      alertAllowed=shownAlert(old),scaleF=if(oldExpanded)1f else glyphScale,
      torchOverride=previewTorchOn)}}
   previous?.let{(old,oldExpanded,oldMinimal)->
    val (pw,ph)=if(previousWasStack)
     Pair(expandedW,IslandGeom.stackHeightDp(
      maxOf(previousActivities.size,previousStackCount)).dp)
     else sizeFor(old,oldExpanded,oldMinimal)
    MorphLayer(morph,presenceWeight,false,old,oldExpanded,oldMinimal,
     minOf(pw,if(maxWDp>0f)maxWDp.dp else pw),ph,
     stack=previousWasStack,trailingPad=prevTrailingPad[0].dp){
     if(previousWasStack)StackContent(previousActivities)
     else Content(old,oldExpanded,false,oldMinimal,holeGuardDp,
      hideShared=glideFrom!=null,alertAllowed=shownAlert(old),
      scaleF=if(oldExpanded)1f else glyphScale,
      torchOverride=previewTorchOn)}}
   MorphLayer(morph,presenceWeight,true,displayed,shownExpanded,
    shownMinimal,tw,th,stack=shownStack,trailingPad=trailingInset.dp){
    if(shownStack)StackContent(allActivities)
    else Content(displayed,shownExpanded,!preview,shownMinimal,
     holeGuardDp,
     hideShared=showMediaGlide,alertAllowed=shownAlert(displayed),
     minimalPresent=bubbleState!=null&&!shownExpanded,
     scaleF=if(shownExpanded)1f else glyphScale,
     torchOverride=previewTorchOn)}
   underTrailingPad[0]=prevTrailingPad[0];prevTrailingPad[0]=trailingInset
   if(showMediaGlide){
    val fromExp=glideFrom?.second ?: !shownExpanded
    SharedMediaGlide(morph,presenceWeight,
     mediaDisplayed!!,fromExp,compactW,expandedW,pillH)}}}}
  // Left-side location indicator (outside island only), waterdrop split/merge.
  if(locationShown){
   DropletNeck(remember(locationAnim){derivedStateOf{locationAnim.value}},wState,hState,indicatorDiameterDp,compactHF,
    IslandGeom.TOUCH_TOP_DP,IslandGeom.SIDE_GAP_DP,wiggle,hairlineDp,
    "left",presenceAlphaState,centreOffsetDp,fixedCentreDp)
   val locD=indicatorDiameterDp
   val locBlur=remember{MorphBlurCache()}
   Box(Modifier.layout{measurable,constraints->
     val dpx=locD.dp.roundToPx()
     val placeable=measurable.measure(Constraints.fixed(dpx,dpx))
     val rw=if(constraints.maxWidth==Constraints.Infinity)dpx else constraints.maxWidth
     val rh=if(constraints.maxHeight==Constraints.Infinity)dpx else constraints.maxHeight
     val centrePx=fixedCentreDp?.dp?.toPx()?:(rw/2f+centreOffsetDp.dp.toPx())
     val shellLeft=centrePx-wState.value.toPx()/2f
     val x=shellLeft-IslandGeom.SIDE_GAP_DP.dp.toPx()-dpx
     val y=(IslandGeom.TOUCH_TOP_DP.dp.toPx()+compactHF.dp.toPx()/2f-dpx/2f).coerceAtLeast(0f)
     layout(rw,rh){placeable.place(x.toInt(),y.toInt())}
    }.size(locD.dp).graphicsLayer{
     val f=locationAnim.value.coerceIn(0f,1f)
     alpha=(f*4f).coerceIn(0f,1f)*presenceAlphaState.value
     scaleX=dropletScaleX(f);scaleY=dropletScaleY(f)
     val blurDp=if(f<=0.01f||f>=0.99f)0f else 12f*(1f-f)
     val step=(blurDp/0.25f).toInt()
     renderEffect=if(step<=0){locBlur.step=-1;locBlur.effect=null;null}
      else{if(locBlur.step!=step){val r=(step*0.25f).dp.toPx();locBlur.step=step
       locBlur.effect=BlurEffect(r,r,TileMode.Decal)};locBlur.effect}
    }
    .drawBehind{
     val f=locationAnim.value.coerceIn(0f,1f)
     if(f>0.01f){
      drawCircle(Color.Black,size.minDimension/2f,center)
      val swd=maxOf(1f,hairlineDp.dp.toPx())
      drawCircle(Color.White.copy(alpha=0.16f*f),size.minDimension/2f-swd/2f,center,style=Stroke(swd))
     }
    },contentAlignment=Alignment.Center){
    Canvas(Modifier.size((locD*0.68f).dp)){
     val w=size.width;val h=size.height
     val arrow=Path().apply{
      moveTo(w*0.94f,h*0.06f);lineTo(w*0.06f,h*0.47f)
      lineTo(w*0.41f,h*0.59f);lineTo(w*0.53f,h*0.94f);close()}
     drawPath(arrow,Color(0xFF0A84FF))
    }}
  }
  // Metaball neck between shell cap and bubble while the droplet
  // splits/merges (WaterDrop.DropletNeck): drawn after the shell,
  // under the bubble, flat opaque black. Draw-phase only, and it
  // reads nothing once detached/absent, so idle redraw stays zero.
  DropletNeck(bubbleFrac,wState,hState,lastBubbleW[0],compactHF,
   IslandGeom.TOUCH_TOP_DP,IslandGeom.SIDE_GAP_DP,wiggle,hairlineDp,
   "right",presenceAlphaState,centreOffsetDp,fixedCentreDp)
  // Detached bubble beside the shell: the shrunk primary
  // activity, or the secondary activity. It buds out of the
  // shell's right cap and travels to its slot as the neck
  // stretches and pinches off (merge = reverse); it does not
  // fade/scale in place at the final gap. Tap restores a minimal
  // primary to compact; tap on a secondary bubble switches to
  // that exact activity (IslandStore.focusActivity, pinned, so a
  // lower-priority secondary really comes forward). Placed from
  // the shell centre + animated shell width, so it tracks the
  // shell edge through morphs and can never pull the shell off
  // centre. Flat opaque black.
  // Always composed (alpha 0 with no bubble): reading the
  // fraction in composition to mount/unmount would recompose
  // the whole pill every frame of the exit spring. The layout
  // lambda reads the fraction instead: relayout per morph frame,
  // zero recomposition.
  run{
   val sec=bubbleState
   // Hit area padded 6dp around the visual bubble (37dp is a
   // mean tap target); the pad reaches exactly to the shell edge
   // on the left, so it never steals shell taps.
   val hitPadDp=6f
   Box(Modifier.layout{measurable,constraints->
     val bw=lastBubbleW[0].dp.roundToPx();val bh=bw
     val pad=hitPadDp.dp.roundToPx()
     val placeable=measurable.measure(
      Constraints.fixed(bw+pad*2,bh+pad*2))
     val rw=if(constraints.maxWidth==Constraints.Infinity)bw
      else constraints.maxWidth
     val rh=if(constraints.maxHeight==Constraints.Infinity)bh
      else constraints.maxHeight
     val shellRight=(fixedCentreDp?.dp?.toPx()?:(rw/2f+
      centreOffsetDp.dp.toPx()))+
      wState.value.roundToPx()/2f
     val x=dropletBubbleLeftPx(shellRight,bw.toFloat(),
      IslandGeom.SIDE_GAP_DP.dp.toPx(),bubbleFrac.value)
      .coerceAtMost((rw-bw-pad).toFloat())
     bubbleFracX[0]=(x-pad)-(x-pad).toInt()
     layout(rw,rh){placeable.place((x-pad).toInt(),
      (IslandGeom.TOUCH_TOP_DP.dp.roundToPx()-pad).coerceAtLeast(0))}},
    contentAlignment=Alignment.Center){
   Box(Modifier.size((bubbleDiameterDp+12f).dp)
    .pressClickable(enabled=sec!=null&&!big&&bubbleHittable,
     scaleTo=0.90f){
     hap(IsleHaptics.Kind.SELECT)
     if(shownMinimal)IslandStore.minimal.value=false
     else if(sec!=null)IslandStore.focusActivity(sec.key)}
    .graphicsLayer{
     val f=bubbleFrac.value
     scaleX=dropletScaleX(f);scaleY=dropletScaleY(f)
     // Opaque almost immediately: a translucent grey droplet over
     // the wallpaper breaks the flat-black shell it budded from.
     // The presence factor only dips it while the whole island
     // dissolves (activity ending with a bubble up), so bubble
     // and shell melt as one body instead of the bubble
     // staying crisp beside a faded shell.
     alpha=(f*4f).coerceIn(0f,1f)*presenceAlphaState.value
     translationX=wiggle.value.dp.toPx()+bubbleFracX[0]
     transformOrigin=TransformOrigin(0.5f,0.5f)}
    .drawBehind{val f=bubbleFrac.value.coerceIn(0f,1f)
     if(f>0.01f)for(i in 3 downTo 1){val grow=i*2.0.dp.toPx()
      drawCircle(Color.Black.copy(alpha=0.0025f*f),
       size.minDimension/2f+grow,
       Offset(size.width/2f,size.height/2f+i*1.0.dp.toPx()))}}
    .padding(6.dp).clip(CircleShape)
    .drawWithContent{
     val f=bubbleFrac.value.coerceIn(0f,1f)
     if(f>0.01f){
      drawCircle(Color.Black,size.minDimension/2f,center)
      drawContent()
      val swd=maxOf(1f,hairlineDp.dp.toPx())
      drawCircle(Color.White.copy(alpha=0.16f*f),
       size.minDimension/2f-swd/2f,center,style=Stroke(swd))
     }},
    contentAlignment=Alignment.Center){
    // Glyph blur morph as the bubble splits off / merges back /
    // swaps activity: layer-phase reads, 0.5dp-quantized cached
    // effect, null once settled or invisible, so idle cost stays
    // zero. Blur is on the glyph only, inside the crisp shell.
    bubbleGlyph?.let{glyph->Box(Modifier.graphicsLayer{
     val f=bubbleFrac.value.coerceIn(0f,1f)
     val g=bubbleGlyphMorph.value.coerceIn(0f,1f)
     alpha=0.55f+0.45f*g
     val splitBlur=if(f<=0.01f||f>=0.99f)0f else 14f*(1f-f)*(1f-f)
     val blurDp=maxOf(splitBlur,14f*(1f-g)*(1f-g))
     val step=(blurDp/0.25f).toInt()
     renderEffect=if(step<=0){bubbleBlurCache.step=-1
      bubbleBlurCache.effect=null;null}
      else{if(bubbleBlurCache.step!=step){val r=(step*0.25f).dp.toPx()
        bubbleBlurCache.step=step
        bubbleBlurCache.effect=BlurEffect(r,r,TileMode.Decal)}
       bubbleBlurCache.effect}}){MinimalGlyph(glyph,bubbleDiameterDp.dp)}}}}}
  // Privacy indicator: green dot for camera, orange for mic
  // (green wins when both), location arrow beside it. Inside
  // the idle shell's right edge; outside a compact activity in
  // its own small black circle. Static shapes, drawn once per
  // toggle -- no per-frame work while it sits there.
  if(privacyShown)Box(Modifier.layout{measurable,constraints->
    val d=indicatorDiameterDp.dp.roundToPx()
    val placeable=measurable.measure(Constraints.fixed(d,d))
    val rw=if(constraints.maxWidth==Constraints.Infinity)d
     else constraints.maxWidth
    val rh=if(constraints.maxHeight==Constraints.Infinity)d
     else constraints.maxHeight
    val cx=(fixedCentreDp?.dp?.toPx()?:(rw/2f+
     centreOffsetDp.dp.toPx()))+
     wState.value.toPx()/2f+privacyOffset.value.toPx()
    val exactPx=cx-d/2f;privacyFracX[0]=exactPx-exactPx.toInt()
    layout(rw,rh){placeable.place(exactPx.toInt(),
     privacyY.value.roundToPx()-d/2)}}){
  val privacyBlurCache=remember{MorphBlurCache()}
  Box(Modifier.fillMaxSize()
   .graphicsLayer{
    val a=privacyAnim.value.coerceIn(0f,1f)
    // Fades with the shell dissolve; otherwise the dot sits
    // crisp inside a melted capsule. Arriving/leaving glyphs
    // unblur through a prominent cached pass on the same spring.
    alpha=a*presenceAlphaState.value
    scaleX=0.7f+0.3f*a;scaleY=0.7f+0.3f*a
    translationX=wiggle.value.dp.toPx()+privacyFracX[0]
    val blurDp=if(a<=0.01f||a>=0.99f)0f else
     8f*Math.pow((1f-a).toDouble(),0.9).toFloat()
    val step=(blurDp/0.25f).toInt()
    renderEffect=if(step<=0){privacyBlurCache.step=-1
     privacyBlurCache.effect=null;null}
     else{if(privacyBlurCache.step!=step){
      val r=(step*0.25f).dp.toPx();privacyBlurCache.step=step
      privacyBlurCache.effect=BlurEffect(r,r,TileMode.Decal)}
      privacyBlurCache.effect}}
   .drawBehind{val d=privacyDisc.value.coerceIn(0f,1f)
    if(d>0.01f){for(i in 3 downTo 1){val grow=i*1.8.dp.toPx()
      drawCircle(Color.Black.copy(alpha=0.0025f*d),
       size.minDimension/2f+grow,
       Offset(size.width/2f,size.height/2f+i*0.9.dp.toPx()))}
     // Disc fill in the draw phase: reading the disc fraction
     // for a background alpha recomposed this box every frame
     // of the in/out spring.
     drawCircle(Color.Black.copy(alpha=d),size.minDimension/2f,center)}}
   .clip(CircleShape)
   .drawWithContent{drawContent()
    val d=privacyDisc.value.coerceIn(0f,1f)
    if(d>0.01f){val swd=maxOf(1f,hairlineDp.dp.toPx())
     drawCircle(Color.White.copy(alpha=0.08f*d),
      size.minDimension/2f-swd/2f,center,style=Stroke(swd))}},
   contentAlignment=Alignment.Center){
   PrivacyGlyphs(showCamera,showMic,indSize,
    holeWDp)}}}}}
private class CoordsHolder{var c:LayoutCoordinates?=null}
/** Shared art/waveform glide between compact and expanded media.
 * Positions are shell-absolute dp (compact slots vs expanded
 * header row); interpolation reads morph in the layout/layer
 * phase only -- zero recomposition per frame. Art scales
 * 24->56 from its top-left corner, waveform travels to the
 * trailing header slot and grows 14->18. */
@Composable private fun SharedMediaGlide(
 morph:Animatable<Float,AnimationVector1D>,
 presence:Animatable<Float,AnimationVector1D>,
 s:IslandState.Media,
 fromExpanded:Boolean,compactW:Dp,expandedW:Dp=371.dp,compactH:Dp=36.7.dp){ val compactArt=minOf(25f,compactH.value-12f).coerceAtLeast(20f);val compactArtY=((compactH.value-compactArt)/2f).coerceAtLeast(6f)
 fun lerp(a:Float,b:Float,t:Float)=a+(b-a)*t
 val artBlur=remember{MorphBlurCache()}
 val waveBlur=remember{MorphBlurCache()}
 fun setGlideBlur(cache:MorphBlurCache,p:Float,stepPx:Float):BlurEffect?{
  val blur=(MorphMotion.layer(p,presence.value).blurDp*0.7f)
   .coerceIn(0f,2.2f)
  val step=(blur/0.25f).toInt()
  return if(step<=0){cache.step=-1;cache.effect=null;null}
   else{if(cache.step!=step){val r=step*stepPx
     // Anisotropic: isotropic blur streaked the waveform bars
     // sideways into one horizontal smear mid-expand (#9).
     cache.step=step;cache.effect=BlurEffect(r*0.5f,r,TileMode.Decal)}
    cache.effect}}
 val stepPx=with(androidx.compose.ui.platform.LocalDensity.current){
  0.25f.dp.toPx()}
 Box(Modifier.fillMaxSize()){
  // Compact (14,7) 24dp -> expanded (18,16) 56dp: the same
  // 56dp composable on both endpoints, so scale alone lands
  // pixel-exact with MediaExpanded's header slot.
  Box(Modifier.layout{measurable,_->
    val p=morph.value.coerceIn(0f,1f);val e=p*p*(3f-2f*p)
    val t=if(fromExpanded)1f-e else e
    val placeable=measurable.measure(Constraints.fixed(
     56.dp.roundToPx(),56.dp.roundToPx()))
    // Scale origin is the layer corner, so the placed offset is
    // multiplied by the scale too: placing at (13,6) with scale
    // 25/56 landed the art at (5.8,2.7), flush to the shell top
    // (Gen S24 + emulator). Divide the offset by the scale so
    // the VISUAL position is the slot position at every t.
    val sc=lerp(compactArt/MediaSlots.EXPANDED_ART_SIZE,1f,t)
    layout(placeable.width,placeable.height){
     placeable.place((lerp(MediaSlots.COMPACT_ART_X,
      MediaSlots.EXPANDED_ART_X,t)/sc).dp.roundToPx(),
      (lerp(compactArtY,
       MediaSlots.EXPANDED_ART_Y,t)/sc).dp.roundToPx())}}
   .graphicsLayer{val p=morph.value.coerceIn(0f,1f)
    val e=p*p*(3f-2f*p);val t=if(fromExpanded)1f-e else e
    val sc=lerp(compactArt/
     MediaSlots.EXPANDED_ART_SIZE,1f,t);scaleX=sc;scaleY=sc
    transformOrigin=TransformOrigin(0f,0f)
    renderEffect=setGlideBlur(artBlur,p,stepPx)}){
   TrackArt(s,56.dp)}
  // Compact (compactW-37,11) 14dp tall -> expanded
  // (expandedW-41,35) 18dp tall; bar widths stay 3dp.
  Box(Modifier.layout{measurable,_->
    val p=morph.value.coerceIn(0f,1f);val e=p*p*(3f-2f*p)
    val t=if(fromExpanded)1f-e else e
    val placeable=measurable.measure(Constraints.fixed(
     23.dp.roundToPx(),18.dp.roundToPx()))
    layout(placeable.width,placeable.height){
     placeable.place(
      lerp(MediaSlots.compactWaveX(compactW.value),
       MediaSlots.expandedWaveX(expandedW.value),t).dp.roundToPx(),
      lerp(MediaSlots.COMPACT_WAVE_Y,
       MediaSlots.EXPANDED_WAVE_Y,t).dp.roundToPx())}}
   .graphicsLayer{val p=morph.value.coerceIn(0f,1f)
    val e=p*p*(3f-2f*p);val t=if(fromExpanded)1f-e else e
    scaleX=1f;scaleY=lerp(MediaSlots.COMPACT_WAVE_H/
     MediaSlots.EXPANDED_WAVE_H,1f,t)
    transformOrigin=TransformOrigin(0f,0f)
    renderEffect=setGlideBlur(waveBlur,p,stepPx)}){
   Wave(s.playing,18.dp)}}}
private class MorphBlurCache{var step=-1;var effect:BlurEffect?=null}
/** Presence dissolve envelope: 0 at both morph ends, 1 at the
 * midpoint, scaled by the presence weight. The shell is one
 * shared body across a transition, so it cannot start faded
 * (that pops in one frame); instead it melts -- blur, shrink,
 * fade -- as the old presentation leaves and resolves as the
 * new one arrives. sin(pi*p) is symmetric, so an interrupted
 * reversal (morph resumes at 1-p) keeps alpha/scale/blur
 * exactly continuous. Morph is read only while weight > 0,
 * so ordinary morphs never invalidate the shell/shadow. */
private fun presenceDip(weight:Float,
 morph:Animatable<Float,AnimationVector1D>):Float=
 MorphMotion.presenceDip(weight,morph.value)
/** Sibling-layer opacity at a given dip: shadow, neck, bubble
 * and privacy indicators melt with the content dissolve while
 * the black shell itself stays alpha=1 every frame. */
private fun presenceAlpha(dip:Float)=
 1f-0.30f*dip.coerceIn(0f,1f)
/** Apple icon/text blur morph, cheap edition. The v0.9 removal was
 * Modifier.blur with the radius read in composition: every morph
 * frame recomposed + relaid the layer and churned RenderEffects.
 * Here the radius is read inside graphicsLayer (layer/draw phase,
 * zero recomposition), quantized to 0.5dp steps with the effect
 * object cached between steps, capped at 6dp, and set to null the
 * moment the morph settles -- so the offscreen blur pass exists
 * only for the ~0.45s of a transition, never at idle, and settled
 * text is never sitting in a blur layer. Same spring spec as the
 * shell size, so content and shell settle as one motion: incoming
 * starts blurred/small/low and sharpens, outgoing blurs, shrinks
 * and lifts away, exactly Apple's cross-blur. TileMode.Decal so
 * glyph edges fade out instead of smearing clamped edge pixels. */
@Composable private fun MorphLayer(morph:Animatable<Float,AnimationVector1D>,
 presence:Animatable<Float,AnimationVector1D>,
 incoming:Boolean,state:IslandState,expanded:Boolean,minimal:Boolean,
 w:Dp,h:Dp,stack:Boolean=false,trailingPad:Dp=0.dp,
 retainedStart:MorphMotion.Layer?=null,content:@Composable ()->Unit){
 // Plain holder, not snapshot state: written from the layer phase,
 // must never invalidate composition.
 val blurCache=remember{MorphBlurCache()}
 val m:Modifier=Modifier.fillMaxSize().graphicsLayer{
  val p=morph.value.coerceIn(0f,1f)
  val wgt=presence.value.coerceIn(0f,1f)
  // Both layers are evaluated with the SAME function of their own
  // resolve progress r: incoming r=p, outgoing r=1-p. That makes
  // alpha exactly complementary (never an empty black slab), makes
  // the blur prominent and slow, and makes a mid-flight reversal
  // bit-for-bit continuous: when morph mirrors to 1-p the old
  // incoming layer's r does not change. A third (retained) layer
  // starts from the exact alpha/blur/scale it had at the cut.
  val layer=retainedStart?.let{MorphMotion.retainedLayer(p,it)}
   ?:MorphMotion.layer(if(incoming)p else 1f-p,wgt)
  alpha=layer.alpha
  scaleX=layer.scale;scaleY=layer.scale
  // Compact layers scale about their centre so slots stay on
  // the lens line; big cards stay top-anchored under the shell
  // top edge. Presence centre-anchors big cards so peek in/out
  // melts about the middle, lerped by weight to avoid a pop.
  transformOrigin=TransformOrigin(0.5f,
   if(h>60.dp)0.5f*wgt else 0.5f)
  translationY=layer.translationYDp.dp.toPx()
  // No blur pass on an invisible layer; visible frames keep the
  // full 0.25dp-quantized cached effect, capped at 4dp in
  // MorphMotion. Horizontal radius is 0.6x vertical: isotropic
  // blur smeared controls sideways past the shell outline on
  // expand (#9); the cross-blur read survives on the Y axis.
  val blurDp=if(layer.alpha<=0.01f)0f else layer.blurDp
  val step=(blurDp/0.25f).toInt()
  renderEffect=if(step<=0){blurCache.step=-1;blurCache.effect=null;null}
   else{if(blurCache.step!=step){val r=(step*0.25f).dp.toPx()
     blurCache.step=step
     blurCache.effect=BlurEffect(r*0.6f,r,TileMode.Decal)}
    blurCache.effect}}
 // Compact/minimal: slim padding so slots clear the hole guard;
 // big cards: roomier, content starts below the top slot row.
 val bigLayer=expanded||state is IslandState.Peek||
  state is IslandState.Hello||
  // Flashlight COMPACT is a pill, not a card: counting it as
  // big gave it 16+16dp vertical padding inside a 36.7dp
  // shell, squashing the glyph to a ~5dp speck (#5).
  (expanded&&state is IslandState.Alert&&
   (state.kind.equals("flashlight",true)||
    state.label.contains("flashlight",true)))||
  (state as? IslandState.Call)?.incoming==true||(state is IslandState.Call&&expanded)
 // Single-row expanded cards (timer/recording/stopwatch and
 // generic Live) are sized as content + 24 in sizeFor, and
 // their rows centre themselves with fillMaxHeight; the
 // generic 16+16 big-card pad top-anchored them and left
 // the lower half black (#4/#12). Torch card is sized to
 // its arc+glyph, so it takes a slim 10 pad all round (#11).
 val flashExp=expanded&&state is IslandState.Alert&&
  (state.kind.equals("flashlight",true)||
   state.label.contains("flashlight",true))
 val singleRowExp=expanded&&(state is IslandState.Timer||
  state is IslandState.Recording||
  (state is IslandState.Live&&!isNavLive(state)))
 val padH=when{minimal->0.dp;stack->14.dp;flashExp->10.dp;
  bigLayer->18.dp;else->14.dp}
 val padV=when{minimal->0.dp;stack->12.dp;flashExp->10.dp;
  singleRowExp->12.dp;state is IslandState.Peek->10.dp;
  bigLayer->16.dp;else->4.dp}
 // Stack only: empty camera/status-bar row above card one,
 // matching IslandGeom.stackHeightDp (#13).
 val padTop=if(stack)padV+IslandGeom.STACK_TOP_INSET_DP.dp else padV
 // Content measured ONCE at its final size, top-anchored and
 // clipped by the springing shell (Apple: content resolves,
 // shell reveals it). Measuring at the animated shell size
 // reflowed text, slots and controls every morph frame.
 Box(m,contentAlignment=Alignment.TopCenter){
  Box(Modifier.requiredSize(w,h).padding(start=padH,end=padH+trailingPad,top=padTop,bottom=padV),
   contentAlignment=if(bigLayer)Alignment.TopCenter else Alignment.Center){
   CompositionLocalProvider(LocalHoleShift provides trailingPad.value){
    content()}}}}
/** Leading/trailing slots either side of the camera hole: the centre
 * spacer is holeGuardDp wide and always empty, so no content can
 * render under the lens. Slot content is width-constrained to its
 * side (text ellipsises instead of crossing the hole). The inset
 * from a right-side privacy disc is mirrored on the left so the
 * guard stays exactly on the lens centre (an asymmetric inset used
 * to shift the guard ~13dp left and let trailing text cross the
 * camera when two activities and the indicator were both up). */
@Composable private fun HoleSlots(holeGuardDp:Float,
 leading:@Composable BoxScope.()->Unit,trailing:@Composable BoxScope.()->Unit){
 val shift=HoleGuard.mirroredInset(LocalHoleShift.current)
 Row(Modifier.fillMaxWidth().padding(end=shift.dp).offset(x=shift.dp),
  verticalAlignment=Alignment.CenterVertically){
  Box(Modifier.weight(1f),contentAlignment=Alignment.CenterStart){leading()}
  Spacer(Modifier.width(holeGuardDp.dp))
  Box(Modifier.weight(1f),contentAlignment=Alignment.CenterEnd){trailing()}}}
@Composable private fun Content(s:IslandState,expanded:Boolean,interactive:Boolean,
 minimal:Boolean=false,holeGuardDp:Float=31f,hideShared:Boolean=false,
 alertAllowed:Boolean=true,minimalPresent:Boolean=false,scaleF:Float=1f,
 torchOverride:Boolean?=null){
 val ctx=LocalContext.current
 when(s){
  is IslandState.Idle->Unit // pure black, camera alone (Apple idle)
  // Minimal: shell is back at exact idle size, empty black
  // around the camera; the glyph lives in the detached bubble.
  is IslandState.Media->if(minimal)Unit
   else if(expanded)MediaExpanded(s,interactive,holeGuardDp,hideShared)
   else HoleSlots(holeGuardDp,
    {if(hideShared)Spacer(Modifier.size((27f*scaleF).dp)) else TrackArt(s,(27f*scaleF).dp)},
    {if(hideShared)Spacer(Modifier.width(18.dp).height(14.dp))
     else Wave(s.playing,(18f*scaleF).dp)})
  is IslandState.Timer->if(minimal)Unit
   else if(expanded)TimerExpanded(s,interactive,holeGuardDp)
   else HoleSlots(holeGuardDp,
    {TimerClockIcon(s,(20f*scaleF).dp)},
    {TimerText(s,(13f*scaleF).sp)})
  is IslandState.Peek->Column(Modifier.fillMaxWidth()){
   // Banner form: app icon disc, title/text beside it. The
   // old top-slot row put the icon under the status clock
   // and clipped the text at the shell's bottom edge.
   Row(Modifier.fillMaxWidth(),
    verticalAlignment=Alignment.CenterVertically){
    AppIcon(s.pkg,44.dp)
    Spacer(Modifier.width(12.dp))
    Column(Modifier.weight(1f)){
     Text(s.title,color=Color.White,fontSize=16.sp,
      fontWeight=FontWeight.SemiBold,maxLines=1,
      overflow=TextOverflow.Ellipsis)
     if(s.text.isNotBlank())Text(s.text,
      color=Color.White.copy(alpha=0.6f),fontSize=13.sp,
      maxLines=if(expanded)3 else 1,
      overflow=TextOverflow.Ellipsis)}
    Text("\u203a",color=Color.White.copy(alpha=0.6f),fontSize=20.sp)}
   if(expanded&&s.actions.isNotEmpty()){Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
     s.actions.forEach{(label,intent)->
      GlassButton(label,interactive){try{intent.send()}catch(e:Exception){}
       IslandStore.dismissTransient(s)}}}}}
  is IslandState.Live->if(expanded)LiveExpanded(s,holeGuardDp)
   else LiveCompact(s,holeGuardDp,minimalPresent,scaleF)
  is IslandState.Alert->if(!alertAllowed)Unit
  else if(s.kind.equals("flashlight",true)||
   s.label.contains("flashlight",true))
   FlashlightContent(expanded,interactive,holeGuardDp,torchOverride)
  else if(s.label=="Charging")Row(Modifier.fillMaxWidth()
   .padding(horizontal=4.dp),
   verticalAlignment=Alignment.CenterVertically){
   Text("Charging",color=Color.White,fontSize=16.sp,
    fontWeight=FontWeight.Medium,maxLines=1,softWrap=false)
   Spacer(Modifier.weight(1f))
   // Percent + battery are one fixed-width trailing group:
   // the label side yields, the percent never clips.
   Row(verticalAlignment=Alignment.CenterVertically,
    modifier=Modifier.requiredWidth(104.dp),
    horizontalArrangement=Arrangement.End){
    RollingDigits(s.value,Color(0xFF30D158),16.sp)
    Spacer(Modifier.width(7.dp))
    ChargingGlyph(s.value.removeSuffix("%").toIntOrNull()?:0)}}
  else if(s.label in listOf("Ring","Silent","Vibrate","Do Not Disturb")){
   val tint=when(s.label){"Ring"->Color.White
    "Silent"->Color(0xFFFF453A)
    "Do Not Disturb"->Color(0xFFBF5AF2)
    else->Color(0xFFFF9F0A)}
   Row(Modifier.fillMaxWidth(),
    verticalAlignment=Alignment.CenterVertically){
    Box(contentAlignment=Alignment.Center){
     IosGlyph(IosIconKind.Bell,tint,Modifier.size(22.dp))
     if(s.label!="Ring")Canvas(Modifier.size(24.dp)){
      // Black underlay cuts the bell cleanly; thin tint slash.
      drawLine(Color.Black,Offset(size.width*0.16f,size.height*0.84f),
       Offset(size.width*0.84f,size.height*0.16f),
       strokeWidth=3.6.dp.toPx(),cap=StrokeCap.Round)
      drawLine(tint,Offset(size.width*0.16f,size.height*0.84f),
       Offset(size.width*0.84f,size.height*0.16f),
       strokeWidth=1.8.dp.toPx(),cap=StrokeCap.Round)}}
    Spacer(Modifier.weight(1f))
    Text(s.label,color=tint,fontSize=17.sp,
     fontWeight=FontWeight.SemiBold,maxLines=1,softWrap=false)}}
  else{
   // Compact system pill (Apple): glyph left in its tint,
   // label, then a green/red status dot at the trailing
   // edge -- connected/on green, disconnected/off red.
   // Never an expanded banner for a small system update.
   val alertKind=(s.kind.ifBlank{s.label}).lowercase()
   val drawnKind=when{
    alertKind.contains("bluetooth")->IosIconKind.Bluetooth
    alertKind.contains("wi-fi")||alertKind.contains("wifi")->
     IosIconKind.Wifi
    alertKind.contains("airplane")||alertKind.contains("flight")->
     IosIconKind.Plane
    alertKind.contains("disturb")||alertKind.contains("dnd")->
     IosIconKind.Moon
    alertKind.contains("headphone")||alertKind.contains("audio")->
     IosIconKind.Music
    alertKind.contains("heart")||alertKind.contains("love")->
     IosIconKind.Heart
    s.label.contains("lock",true)->IosIconKind.Shield
    s.label.contains("battery",true)->IosIconKind.Battery
    else->IosIconKind.Sparkle}
   val tint=when(drawnKind){
    IosIconKind.Moon->Color(0xFFBF5AF2)
    IosIconKind.Bluetooth,IosIconKind.Wifi->Color(0xFF0A84FF)
    IosIconKind.Plane->Color(0xFFFF9F0A)
    IosIconKind.Battery->Color(0xFFFF453A)
    IosIconKind.Heart->Color(0xFFFF375F)
    else->Color.White}
   val off=s.label.contains("off",true)||
    s.label.contains("disconnected",true)||
    s.value.equals("off",true)||
    s.value.contains("disconnect",true)
   Row(Modifier.fillMaxWidth().padding(horizontal=2.dp),
    verticalAlignment=Alignment.CenterVertically){
    IosGlyph(drawnKind,tint,Modifier.size(22.dp))
    Spacer(Modifier.width(10.dp))
    Text(s.label,color=Color.White,fontSize=16.sp,
     fontWeight=FontWeight.SemiBold,maxLines=1,softWrap=false,
     overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f))
    if(s.value.isNotBlank()&&!s.value.equals("on",true)&&
     !s.value.equals("off",true)||
    s.value.contains("disconnect",true)){
     Text(s.value,color=Color.White.copy(alpha=0.6f),
      fontSize=14.sp,maxLines=1,softWrap=false)
     Spacer(Modifier.width(8.dp))}
    Box(Modifier.size(10.dp).clip(CircleShape)
     .background(if(off)Color(0xFFFF453A) else Color(0xFF30D158)))}}
  is IslandState.Call->"call:${s.incoming}"
  is IslandState.Recording->"rec:${s.countdown>0}:${s.voice}"
  is IslandState.Stopwatch->"stopwatch:${s.elapsedMs}"
  else->s.key}
 val presentation=presentationKey(state)
 LaunchedEffect(presenceMorph){
  val m=MorphMotion.spring(if(presenceMorph)MorphMotion.Phase.EXPAND
   else MorphMotion.Phase.COLLAPSE)
  presenceWeight.animateTo(if(presenceMorph)1f else 0f,
   spring(dampingRatio=m.damping,stiffness=m.stiffness))}
 // Shell dissolve alpha as a State for the sibling layers
 // (shadow, neck, bubble, privacy) that must fade with the
 // shell. Gated inside presenceDip: at weight 0 morph is not
 // read, so ordinary morphs never invalidate these layers.
 val presenceAlphaState=remember{derivedStateOf{
  presenceAlpha(presenceDip(presenceWeight.value,morph))}}
 // Empty-island hold wiggle: a decaying left-right spring offset
 // in dp, read only in the layer phase. Zero at rest, so idle
 // redraws stay zero.
 val wiggle=remember{Animatable(0f)}
 val wiggleScope=rememberCoroutineScope()
 var wiggleJob by remember{mutableStateOf<Job?>(null)}
 var lastTouch by remember{mutableLongStateOf(0L)}
 val hapCtx=LocalContext.current
 fun hap(k:IsleHaptics.Kind){IsleHaptics.play(hapCtx,k)}
 // Data refresh in its own effect: keying the morph effect by the
 // state object would cancel a running blur morph on any same-class
 // update (e.g. media position) and strand the previous layer.
 LaunchedEffect(state){if(displayed::class==state::class&&
  presentationKey(displayed)==presentation){displayed=state}}
 // Key the morph by the TARGET presentation, never the raw
 // expanded/minimal flags: the effect itself normalises those
 // flags (expanded=true on a non-expandable state -> false),
 // and keying by the raw flags made that write cancel the
 // effect mid-morph -- during delay(70)/animateTo -- stranding
 // morph at ~0 with previous!=null. Incoming content then sat
 // at alpha 0 forever inside a shell already sprung to the new
 // size: Gen's empty wide black pill on any task on/off/touch.
 // Normalising a flag whose target is already false does not
 // change the target, so it no longer relaunches/cancels.
 val targetExpanded=(expanded||state is IslandState.Ringing)&&
  (state is IslandState.Media||
  state is IslandState.Peek||state is IslandState.Timer||
  state is IslandState.Live||state is IslandState.Call||
  state is IslandState.Recording||isFlash(state)||
  state is IslandState.Ringing||
  state is IslandState.Stopwatch)
 val targetMinimal=minimal&&!targetExpanded&&
  (state is IslandState.Media||state is IslandState.Timer||
   state is IslandState.Stopwatch)
 LaunchedEffect(state::class,state.key,targetExpanded,targetMinimal,
  stackActive,stackCount,presentation){
  if(displayed::class==state::class&&displayed.key==state.key&&
   shownExpanded==targetExpanded&&
   shownMinimal==targetMinimal&&shownStack==stackActive&&
   shownStackCount==stackCount&&
   (shownPresentation==""||shownPresentation==presentation)){
   shownPresentation=presentation
   // Same presentation: refresh data only. Never snap morph here --
   // this branch also runs when we force expanded/minimal=false
   // mid-morph, and snapping would kill the running blur crossfade.
   displayed=state
   // Safety net: a previous layer must never strand (see keying
   // note above). If one is somehow still up in the same
   // presentation, finish its morph instead of leaving the
   // incoming layer invisible inside the resized shell.
   if(previous!=null){val m=MorphMotion.spring(motionPhase.value)
    morph.animateTo(1f,spring(dampingRatio=m.damping,stiffness=m.stiffness),
     initialVelocity=morph.velocity)
    previous=null;underPrevious=null;underPresent[0]=0f
    previousWasStack=false;presenceMorph=false}}
  else{
   val wgt0=presenceWeight.value.coerceIn(0f,1f)
   // Presence (activity arriving/leaving) drives a deeper content
   // dissolve on the SAME morph clock; the shell never dissolves
   // (alpha=1, blur=0 every frame). sin(pi*p) is symmetric, so a
   // mid-dissolve reversal is continuous.
   presenceMorph=isPresenceTransition(displayed,state)
   // A->B->C interruption: keep A alive under B for one morph so
   // it melts away from its exact last alpha/blur instead of
   // popping out in a single frame.
   if(previous!=null&&morph.value<0.99f){
    val old=MorphMotion.layer(1f-morph.value,wgt0)
    underPresent[0]=old.alpha;underPresent[1]=old.scale
    underPresent[2]=old.blurDp;underPresent[3]=old.translationYDp
    underPrevious=previous
    underWasStack=previousWasStack
    underActivities=previousActivities
    underStackCount=previousStackCount}
   else{underPrevious=null;underPresent[0]=0f}
   previous=Triple(displayed,shownExpanded,shownMinimal)
   previousWasStack=shownStack
   previousActivities=allActivities
   previousStackCount=shownStackCount
   displayed=state;shownExpanded=targetExpanded;shownMinimal=targetMinimal
   shownStack=stackActive;shownStackCount=stackCount
   shownPresentation=presentation
   if(!preview&&expanded&&!targetExpanded)
    IslandStore.expanded.value=false
   if(!preview&&minimal&&!targetMinimal)
    IslandStore.minimal.value=false
   // Interruptible, Apple-style: if a morph is mid-flight (expand
   // then instantly collapse, peek dismissed mid-blur), do NOT
   // snapTo(0) -- that popped the outgoing layer from its current
   // alpha/blur/scale to fully opaque+max-blur in one frame.
   // Starting the new morph at 1-p keeps the layer that was
   // incoming (now outgoing) at exactly the same alpha
   // (1-(1-p)=p), blur (9(1-p)) and scale (1-0.06(1-p)=0.94+0.06p)
   // it had the frame before; on a reversal the returning layer
   // likewise resumes at the alpha it had faded to. Settled
   // morph (p=1) starts at 0 as before.
   val vel=morph.velocity
   morph.snapTo((1f-morph.value).coerceIn(0f,1f))
   // iOS order of events: the SHELL spring leads. The black
   // capsule starts stretching first, only then does content
   // cross-blur -- outgoing blurring/fading away, incoming
   // resolving from scale 0.90 + blur + fade. Head start is
   // short (30ms): at 70ms + the incoming delay window, an
   // idle->activity morph sat as an empty wide black capsule
   // with nothing in it (Gen's glitch screenshot). Reversals
   // skip the delay so interruption stays 1:1 with the finger.
   // Presence runs slower and more fluid than an ordinary
   // morph: the shell+content dissolve (below) needs time to
   // melt through its midpoint and resolve, Apple-style,
   // instead of snapping between presentations. Same
   // Animatable, so a reversal still resumes at 1-p with the
   // envelope exactly continuous (sin(pi*p) is symmetric).
   val m=MorphMotion.spring(motionPhase.value)
   morph.animateTo(1f,spring(dampingRatio=m.damping,stiffness=m.stiffness),
    initialVelocity=-vel)
   previous=null
   // Settled: drop the flag so the weight decays at rest
   // (envelope is identity at p=1) instead of leaking a
   // partial dissolve into the next ordinary morph. A
   // cancelled effect never reaches here; the interrupting
   // transition sets the flag for itself.
   presenceMorph=false}}
 // Apple timing, Gen's rule: when the island is done -- music
 // not playing, no timer running, nothing happening for ~10s --
 // it goes EMPTY: shell morphs back to the bare idle capsule,
 // no compact slots, no minimal bubble left behind (paused
 // media used to sit in a detached art bubble forever). The
 // 10s runs from the pause / last touch, in every tier
 // (compact, minimal, expanded); any touch, resume, or new
 // activity resets it via the effect keys. A dormant secondary
 // (paused media beside a running timer) retires the same way
 // without touching the primary. Playing media, a running
 // timer, a call and Live Activities are "something", so they
 // stay, exactly like iPhone; expanded still shrinks to
 // compact after 5s untouched.
 fun isDormant(s:IslandState?)=
  (s as? IslandState.Media)?.playing==false||
  (s as? IslandState.Timer)?.paused==true||
  (s as? IslandState.Live)?.let{it.paused||it.progress>=100}==true
 val mediaLive=(displayed as? IslandState.Media)?.playing==true||
  (secondary as? IslandState.Media)?.playing==true
 val voiceLive=displayed is IslandState.Recording||secondary is IslandState.Recording
 LaunchedEffect(mediaLive){if(mediaLive)while(true){
  mediaWaveAnim.animateTo(6.2832f,tween(1350,easing=CubicBezierEasing(0.37f,0f,0.63f,1f)))
  mediaWaveAnim.animateTo(0f,tween(1350,easing=CubicBezierEasing(0.37f,0f,0.63f,1f)))}}
 LaunchedEffect(voiceLive){if(voiceLive)while(true){
  voiceWaveAnim.animateTo(6.2832f,tween(1150,easing=CubicBezierEasing(0.37f,0f,0.63f,1f)))
  voiceWaveAnim.animateTo(0f,tween(1150,easing=CubicBezierEasing(0.37f,0f,0.63f,1f)))}}
 val primaryDormant=isDormant(displayed)
 val dormant=primaryDormant||isDormant(secondary)
 LaunchedEffect(expanded,minimal,displayed::class,secondary?.let{it::class},
  // Track identity too: skipping to a new paused track is
  // "something happening", so its 10s starts fresh.
  (displayed as? IslandState.Media)?.title,
  (secondary as? IslandState.Media)?.title,
  (displayed as? IslandState.Media)?.playing,
  (displayed as? IslandState.Timer)?.paused,
  (displayed as? IslandState.Live)?.let{it.paused||it.progress>=100},
  (secondary as? IslandState.Media)?.playing,
  (secondary as? IslandState.Timer)?.paused,
  (secondary as? IslandState.Live)?.let{it.paused||it.progress>=100},lastTouch){
  when{
   preview->Unit
   // Expanded active primary collapses first (5s); the dormant
   // secondary then retires on the next pass.
   displayed is IslandState.Ringing->Unit // ringing never auto-collapses
   expanded&&!primaryDormant->{delay(5000);IslandStore.expanded.value=false}
   dormant->{delay(5000);IslandStore.retireDormant()}
   else->Unit}}
 val expandable=displayed is IslandState.Media||displayed is IslandState.Peek||
  displayed is IslandState.Timer||displayed is IslandState.Live||
  displayed is IslandState.Call||displayed is IslandState.Recording||displayed is IslandState.Locked||isFlash(displayed)||
  displayed is IslandState.Ringing
 // EVEN SIZES: one geometry per presentation tier, identical
 // for every activity, so switching activities never resizes
 // the pill. Compact is one size; minimal splits -- the shell
 // returns to the exact idle size around the camera and the
 // activity detaches into the round bubble beside it. Idle and
 // compact sizes come from IslandGeom (cutout plus padding),
 // shared with the service window tiers.
 val (idleWF,idleHF)=IslandGeom.idleSizeDp(idleMode,holeWDp,holeHDp,
  calibScaleX,calibScaleY,calibShape,privacyActive)
 val idleW=(idleWF*prefs.blankScale).dp
 val compactW=(IslandGeom.compactWidthDp(holeWDp,calibScaleX,if(screenWDp>0f)screenWDp else 360f)*prefs.compactScale).dp
 val compactHF=IslandGeom.pillHeightDp(holeHDp,calibScaleY)
 val pillH=compactHF.dp
 val idleH=(idleHF*prefs.blankScale).dp
 // Target geometry per presentation, shared by the shell spring
 // and BOTH morph layers: each layer renders at its own final
 // size (see MorphLayer), so content never reflows inside the
 // springing shell -- reflowing text/controls every frame was
 // the visible interaction jitter.
 // Explicit Pair(...) throughout: `expandedW to if/when{...}` does
 // not parse (a control-structure expression cannot be the right
 // operand of an infix call), which broke CI.
 val expandedW=((if(maxWDp>0f)maxWDp else if(screenWDp>0f)IslandGeom.expandedWidthDp(screenWDp) else 338f)*prefs.expandedScale).dp
 fun sizeFor(s:IslandState,exp:Boolean,min:Boolean):Pair<Dp,Dp>{
  return when(s){
   is IslandState.Idle->Pair(idleW,idleH)
   is IslandState.Media->when{
    exp->Pair(expandedW,196.dp)
    // Minimal main shell is a capsule at pill height (Apple:
    // idle-width pill + detached bubble), never the fit-camera
    // idle disc: that read as an empty black circle beside
    // the bubble (#10). Sync IslandService.presetDp.
    min->Pair(maxOf(idleW,86.dp),pillH)
    else->Pair(compactW,pillH)}
   is IslandState.Timer->when{
    // 88 = 12+12 MorphLayer pad + 64 content (label + 36sp
    // digits); 92 with top-anchored content left a black
    // empty bottom third (FRAME-BUGS #12).
    exp->Pair(expandedW,88.dp)
    min->Pair(maxOf(idleW,86.dp),pillH)
    else->Pair(compactW,pillH)}
   is IslandState.Live->when{
    // Maps compact is direction-arrow only: a narrower pill
    // that hugs the arrow and the lens, no text to truncate.
    !exp&&isNavLive(s)->Pair(
     IslandGeom.mapsCompactWidthDp(idleW.value).dp,pillH)
    !exp->Pair(compactW,pillH)
    // Expanded maps/voice are banner capsules, not tall cards.
    isNavLive(s)->Pair(expandedW,152.dp)
    // Stopwatch is a single centred row (title + elapsed +
    // glyph), not a generic text card: 112 left its lower
    // half empty (#12). Same 88 as the timer row.
    s.subText.equals("Stopwatch",true)&&s.startedAtMs>0->
     Pair(expandedW,88.dp)
    s.progress>=0->Pair(expandedW,124.dp)
    s.text.isBlank()->Pair(expandedW,92.dp)
    else->Pair(expandedW,112.dp)}
   is IslandState.Call->
    if(s.incoming||exp)Pair(expandedW,112.dp) else Pair(compactW,pillH)
   is IslandState.Hello->Pair(minOf(288.dp,expandedW),96.dp)
   is IslandState.Ringing->Pair(expandedW,112.dp)
   is IslandState.Peek->Pair(expandedW,when{
    !exp->84.dp
    s.actions.isNotEmpty()->140.dp
    s.text.isBlank()->96.dp
    else->116.dp})
   // Charging compact peek: the capsule widens to ~320 wide
   // (bolt+battery left, green percent right), holds briefly,
   // then collapses back -- never a tall banner.
   is IslandState.Alert->when{
    !preview&&!alertAllowed(s)->Pair(idleW,idleH)
    // Every small system update is a compact pill, never an
    // expanded banner: glyph left, label, status dot right.
    !isFlash(s)->Pair(IslandGeom.systemPillWidthDp(
      if(s.label=="Ring")"ring" else "silent",
      if(screenWDp>0f)screenWDp else 360f).dp,pillH)
    // Flashlight expanded: narrow tall card sized to its
    // content (percent + arc + 64dp glyph). The old
    // flashExpandedSizeDp (~168x180) left a large empty
    // grey card around a tiny detached arc (#11). Keep in
    // sync with IslandService.presetDp.
    isFlash(s)&&exp->Pair(
     minOf(expandedW.value*0.48f,164f).dp,204.dp)
    // Flashlight compact: torch glyph only beside the lens.
    isFlash(s)->Pair(maxOf(idleW+64.dp,124.dp),pillH)
    else->Pair(IslandGeom.systemPillWidthDp("silent",
      if(screenWDp>0f)screenWDp else 360f).dp,pillH)}
   // 84 = 12+12 pad + 60 row (52-54dp stop control);
    // 92 top-anchored read as a huge empty shell (#4/#12).
   is IslandState.Recording->if(exp)Pair(expandedW,84.dp)
    else Pair(compactW,pillH)
   is IslandState.Locked->Pair(maxOf(idleW,72.dp),pillH)
   is IslandState.TimerPicker->Pair(expandedW,140.dp)
   else->Pair(idleW,idleH)}}
 val (tw0,th0)=sizeFor(displayed,shownExpanded,shownMinimal)
 val tw=if(stackActive)expandedW else if(privacyActive&&!shownExpanded&&!shownMinimal)tw0+20.dp else tw0
 val th=if(stackActive)
  IslandGeom.stackHeightDp(allActivities.size).dp else th0
 val big=stackActive||shownExpanded||displayed is IslandState.TimerPicker||
  (displayed as? IslandState.Call)?.incoming==true||
  displayed is IslandState.Hello||displayed is IslandState.Peek||
  displayed is IslandState.Ringing||
  (displayed as? IslandState.Alert)?.let{
   isFlash(it)&&shownExpanded&&alertAllowed(it)}==true
 // ONE spring for width/height/radius. Switching specs when
 // `big` flips mid-flight reset velocity and read as jitter;
 // separate springs also let w/h/radius settle out of sync.
 // The window is fixed per tier (service side), so this spring
 // runs entirely inside it -- no per-frame window IPC.
 // The spec is chosen once per target size and then held for
 // the whole morph. Recomputing it on every recomposition
 // flipped an in-flight expansion onto the collapse spec the
 // moment any data tick recomposed the pill, which read as a
 // mid-morph glitch. Direction is read against the previous
 // target, held in a plain holder updated only here.
 val lastTarget=remember{mutableListOf<Dp?>(null,null)}
 // ONE phase and ONE spring for the shell size, the morph clock
 // and the presence envelope. Remembered alongside the target
 // size so an in-flight morph is never re-specified mid-flight
 // by a data tick, and shell/content settle as one body.
 val spec=remember(tw,th){
  val pw=lastTarget[0];val ph=lastTarget[1]
  lastTarget[0]=tw;lastTarget[1]=th
  val phase=MorphMotion.phase(pw?.value,ph?.value,tw.value,th.value,
   compactW.value,pillH.value)
  motionPhase.value=phase
  val m=MorphMotion.spring(phase)
  spring<Dp>(dampingRatio=m.damping,stiffness=m.stiffness)}
 // Deferred reads: keep the animation States undelegated and read
 // .value only inside layout/graphicsLayer/draw lambdas below.
 // Delegated `by` reads here subscribed this whole composable to
 // every spring frame, so each morph frame recomposed the entire
 // pill (both content layers, text, glass setup, gesture lambdas)
 // just to resize the shell. Now a morph frame is layout+draw
 // only -- zero recomposition -- which is where the jank/RAM went.
 val wState=animateDpAsState(tw,spec,label="w")
 val hState=animateDpAsState(th,spec,label="h")
 // Corner radius is derived from the current animated height
 // every frame, never sprung separately: a separate radius
 // spring reached its small target while the shell was still
 // tall and wide, squaring the corners mid-collapse.
 var pressed by remember{mutableStateOf(false)}
 val pressScale by animateFloatAsState(if(pressed&&!big)0.96f else 1f,
  spring(dampingRatio=0.55f,stiffness=380f),label="press")
 // Central exclusion zone: physical hole (calibrated) + clearance.
 // No glyph/text may render inside it -- the lens hides it (Gen's
 // S24 photos: title/countdown/label ran under the camera).
 val holeGuardDp=(maxOf(holeWDp,holeHDp)*calibScaleX).coerceIn(16f,30f)+12f
 val ctx0=LocalContext.current
 fun openApp(){val d=displayed
  val intent=when(d){is IslandState.Peek->d.openIntent
   is IslandState.Live->d.openIntent;is IslandState.Timer->d.openIntent
   is IslandState.Ringing->d.openIntent;else->null}
  val pkg=when(d){is IslandState.Media->d.pkg;is IslandState.Peek->d.pkg
   is IslandState.Live->d.pkg;is IslandState.Timer->d.pkg
   is IslandState.Call->d.pkg;is IslandState.Ringing->d.pkg;else->""}
  try{if(intent!=null)intent.send()
   else if(pkg.isNotBlank()){
    val launch=ctx0.packageManager.getLaunchIntentForPackage(pkg)
    if(launch!=null)ctx0.startActivity(
     launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}}catch(e:Exception){}
  if(d is IslandState.Peek)IslandStore.dismissTransient(d)
  IslandStore.expanded.value=false}
 // Gesture handlers. One unified pointer loop below --
 // separate detectTap+detectDrag competed and swipes died.
 // Inline lambdas, NOT ::localFun references: a reference taken
 // before its local-fun declaration captured the composition
 // values of whichever recomposition created it, so gestures
 // acted on stale state. A fresh lambda per recomposition +
 // rememberUpdatedState means the Unit-keyed pointer loop
 // always calls the latest handler; expanded/minimal are read
 // from the flows at gesture time.
 val tapH by rememberUpdatedState({
  hap(IsleHaptics.Kind.TAP);when{
  IslandStore.minimal.value->IslandStore.minimal.value=false
  isFlash(displayed)->IslandStore.expanded.value=
   !IslandStore.expanded.value
  displayed is IslandState.Alert||displayed is IslandState.Hello->
   IslandStore.dismissTransient()
  displayed is IslandState.Idle->Unit // idle tap does nothing
  displayed is IslandState.Ringing->Unit // system settings: no foreground switch
   else->openApp()}})
 val longH by rememberUpdatedState({
  hap(IsleHaptics.Kind.LONG);when{
  displayed is IslandState.Ringing->Unit // focus state: no toggle
  expandable->IslandStore.expanded.value=!IslandStore.expanded.value
  // Holding the empty island: a slight left-right spring
  // wiggle and nothing else -- no expand, no card. A nudge to
  // one side, then an under-damped spring back through centre
  // with decaying overshoot. Layer-phase offset only.
  displayed is IslandState.Idle->{
   wiggleJob?.cancel()
   wiggleJob=wiggleScope.launch{
    wiggle.animateTo(2.5f,tween(90))
    wiggle.animateTo(0f,spring(dampingRatio=0.55f,stiffness=300f))}}
  else->Unit}})
 val downH by rememberUpdatedState({
  hap(IsleHaptics.Kind.EXPAND);when{
  // Swipe down on the expanded island does nothing; on the
  // empty island it also does nothing.
  IslandStore.stackShown.value->Unit
  IslandStore.expanded.value->IslandStore.showStack()
  expandable->IslandStore.expanded.value=true
  else->Unit}})
 val upH by rememberUpdatedState({
  hap(IsleHaptics.Kind.SELECT);when{
  displayed is IslandState.Ringing->Unit
  // Swipe up collapses ONE tier: stack -> expanded card it came
  // from, expanded -> compact, compact -> switch/minimal below.
  IslandStore.stackShown.value->{IslandStore.stackShown.value=false
   IslandStore.expanded.value=true}
  IslandStore.expanded.value->IslandStore.expanded.value=false
  // Swipe up on the compact island moves to the next live
  // activity (tap-to-switch kept); with only one activity it
  // shrinks media/timer to minimal as before.
  secondary!=null&&!IslandStore.minimal.value->
   IslandStore.focusNext(1)
  !IslandStore.minimal.value&&(displayed is IslandState.Media||
   displayed is IslandState.Timer)->IslandStore.minimal.value=true
  displayed is IslandState.Peek||
   displayed is IslandState.Alert||displayed is IslandState.Hello->
   IslandStore.dismissTransient()
  else->Unit}})
 val sideH by rememberUpdatedState<(Int)->Unit>({ dir->
  hap(IsleHaptics.Kind.SELECT);when{
  displayed is IslandState.Peek||
   displayed is IslandState.Alert->IslandStore.dismissTransient()
  else->IslandStore.focusNext(dir)}})
 // Detached minimal bubble: the primary activity itself when
 // it has shrunk to minimal, else the secondary activity beside
 // a compact primary. One bubble, one size per kind (round, or
 // wider for a timer countdown). It is placed from the shell
 // centre (see root below), never in a row that could pull the
 // shell off the camera.
 val bubbleState=if(displayed is IslandState.Locked)null else if(shownMinimal)displayed else secondary?.takeIf{!big&&
  (displayed as? IslandState.Alert)?.label !in
   listOf("Charging","Silent","Vibrate","Ring","Do Not Disturb")}
 // True circle for every kind: width and height are exactly
 // the island (pill) height, never a wider oval for a
 // countdown. The detached indicator disc is the smaller
 // sibling: pill height scaled by the indicator-size pref.
 val bubbleDiameterDp=compactHF
 val indicatorDiameterDp=compactHF*indSize
 val bubbleWDp=if(bubbleState!=null)bubbleDiameterDp else null
 // Bubble enter/exit fraction on the shell spring spec: scale,
 // alpha and glyph blur all read it in the layer phase. The
 // bubble keeps its last width while shrinking out so it does
 // not snap narrower the frame the activity ends.
 // Plain holder, not snapshot state: written during
 // composition, read in the layout phase.
 val lastBubbleW=remember{floatArrayOf(37f)}
 lastBubbleW[0]=bubbleDiameterDp
 // Slightly under-damped: the overshoot past 1 is the droplet
 // snap-off recoil, the undershoot on merge pulls it into the shell.
 val bubbleMotion=MorphMotion.spring(MorphMotion.Phase.SMALL)
 val bubbleFrac=animateFloatAsState(if(bubbleState!=null)1f else 0f,
  spring(dampingRatio=bubbleMotion.damping,
   stiffness=bubbleMotion.stiffness),label="bubble")
 val bubbleBlurCache=remember{MorphBlurCache()}
 // Glyph kept through the exit merge (it used to pop out the frame
 // the activity ended, leaving an empty black bubble to shrink),
 // then dropped once the merge has settled so a retained timer
 // glyph cannot tick/redraw at idle under the alpha-0 layer.
 var lastBubble by remember{mutableStateOf<IslandState?>(null)}
 // Identity only: writing every data update here would schedule
 // a second recomposition per media/nav tick for a glyph that is
 // only ever read during the exit merge.
 SideEffect{bubbleState?.let{
  if(lastBubble?.key!=it.key||lastBubble?.javaClass!=it.javaClass)
   lastBubble=it}}
 LaunchedEffect(bubbleState,bubbleFrac.value){
  if(bubbleState==null && bubbleFrac.value<=0.02f) lastBubble=null
 }
 val bubbleGlyph=bubbleState?:lastBubble
 // Glyph blur morph when the bubble's activity swaps in place
 // (tap-switch: old primary drops into the bubble) instead of an
 // instant glyph cut. Read in the layer phase only.
 val bubbleGlyphMorph=remember{Animatable(1f)}
 // Hit gating crosses only twice per split/merge, so composition
 // never subscribes to per-frame bubble progress. A budding or
 // merged bubble is visually invisible and must not eat taps
 // meant for the shell or the status bar beside it.
 var bubbleHittable by remember{mutableStateOf(false)}
 LaunchedEffect(Unit){snapshotFlow{
  bubbleFrac.value>0.45f&&presenceAlphaState.value>0.45f
 }.collect{bubbleHittable=it}}
 var lastBubbleGlyphKey by remember{mutableStateOf<String?>(null)}
 LaunchedEffect(bubbleGlyph?.key){
  val k=bubbleGlyph?.key
  if(k!=null&&lastBubbleGlyphKey!=null&&k!=lastBubbleGlyphKey&&
   bubbleState!=null){
   val gv=bubbleGlyphMorph.velocity
   bubbleGlyphMorph.snapTo(0f)
   val m=MorphMotion.spring(MorphMotion.Phase.SMALL)
   bubbleGlyphMorph.animateTo(1f,spring(dampingRatio=m.damping,
    stiffness=m.stiffness),initialVelocity=-gv)}
  if(k!=null)lastBubbleGlyphKey=k}
 val rootCoords=remember{CoordsHolder()}
 // Shell centre pinned from window LEFT edge (expanded centre),
 // never root centre: window width varies by tier and resize
 // lag then cannot move centre. Preview centres in its stage.
 val fixedCentreDp=if(preview||maxWDp<=0f)null
  else IslandGeom.TOUCH_PAD_X_DP+maxWDp/2f
 val shellFracX=remember{floatArrayOf(0f)}
 val shellFracY=remember{floatArrayOf(0f)}
 val bubbleFracX=remember{floatArrayOf(0f)}
 val privacyFracX=remember{floatArrayOf(0f)}
 // Privacy indicator placement. Idle (and big cards, where an
 // outside circle would leave the screen): inside the shell's
 // right edge. Compact activity: just outside the right edge
 // (past the bubble when one is present) in a small black
 // circle. The offset of the indicator centre from the shell's
 // right edge springs between those anchors on the shell spec,
 // so idle -> activity carries the dot out through the edge
 // instead of popping; the black disc fades in as it leaves.
 val privacyOutside=false
 val privacyOffsetTarget=when{
  privacyOutside->(IslandGeom.rightExtraDp(bubbleWDp,false)+
   IslandGeom.SIDE_GAP_DP+indicatorDiameterDp/2f).dp
  big->(-24f).dp
  else->(-16f).dp}
 val privacyOffset=animateDpAsState(privacyOffsetTarget,spec,label="privX")
 val privacyYTarget=if(big&&privacyActive)
  (IslandGeom.TOUCH_TOP_DP+24f).dp
  else(IslandGeom.TOUCH_TOP_DP+compactHF/2f).dp
 val privacyY=animateDpAsState(privacyYTarget,spec,label="privY")
 val privacyDisc=animateFloatAsState(if(privacyOutside)1f else 0f,
  spring(dampingRatio=bubbleMotion.damping,
   stiffness=bubbleMotion.stiffness),label="privDisc")
 // Indicator presence fades/scales on toggle only; composed
 // only while visible, so an idle island with no camera/mic/
 // location in use draws nothing extra.
 var privacyShown by remember{mutableStateOf(false)}
 val privacyAnim=remember{Animatable(0f)}
 LaunchedEffect(privacyActive){
  if(privacyActive){privacyShown=true
   privacyAnim.animateTo(1f,spring(dampingRatio=bubbleMotion.damping,
    stiffness=bubbleMotion.stiffness))}
  else if(privacyShown){delay(1400)
   if(!privacyActive){val m=MorphMotion.spring(MorphMotion.Phase.COLLAPSE)
    privacyAnim.animateTo(0f,spring(dampingRatio=m.damping,
     stiffness=m.stiffness));privacyShown=false}}}
 // Location: left outside only. Waterdrop split/merge, blur-out on expand.
 var locationShown by remember{mutableStateOf(false)}
 val locationAnim=remember{Animatable(0f)}
 val locationTarget=showLocation&&!big
 LaunchedEffect(locationTarget){
  if(locationTarget){locationShown=true
   locationAnim.animateTo(1f,spring(dampingRatio=bubbleMotion.damping,
    stiffness=bubbleMotion.stiffness))}
  else if(locationShown){val m=MorphMotion.spring(MorphMotion.Phase.COLLAPSE)
   locationAnim.animateTo(0f,spring(dampingRatio=m.damping,
    stiffness=m.stiffness));locationShown=false}}
 // Root fills the overlay window and carries the gesture loop,
 // so the hit area is the full shell plus the window's
 // transparent pad (IslandGeom: 30dp sides, 22 top, 34 bottom,
 // more on the right when a bubble/privacy circle sits there)
 // -- the whole island, not just the part over the camera.
 // Children are placed from the root centre in the layout
 // phase: shell centre == root centre == window centre ==
 // cutout centre at every morph frame, whatever the window
 // width does. The old row-plus-offset layout put the shell a
 // fixed 16dp right of centre and let window/root width
 // mismatches coerce the layout and shift it sideways when an
 // activity ended.
 CompositionLocalProvider(LocalMediaWavePhase provides mediaWaveAnim.asState(), LocalVoiceWavePhase provides voiceWaveAnim.asState()){
 Box(Modifier.fillMaxSize()
  .onGloballyPositioned{rootCoords.c=it}
  .pointerInput(Unit){if(preview)return@pointerInput
   // iPhone gesture grammar, classified by WHERE the finger
   // lands relative to the shell centre, not just direction
   // (Gen S24: "Touch target not good, gestures need work. See
   // how iPhone Dynamic Island touch gestures work"):
   //  * tap (release <300ms, drift <16dp) = open the app
   //  * touch-and-hold 320ms = expand (toggle; empty = wiggle)
   //  * swipe DOWN, or from the CENTRE outward = expand
   //  * swipe UP, or from a SIDE inward = collapse
   //    (expanded -> compact -> minimal, banner dismiss)
   //  * swipe ACROSS the whole island (side to opposite side),
   //    or flick a side outward = switch activities
   // Direction lock: the first axis past the 8dp slop wins for
   // the whole touch, so a diagonal drag can't fire expand
   // then switch (or vice versa). Thresholds are lower than
   // v0.12.1 (18/30dp + 12dp slop ate real gestures) and a tap
   // tolerates 16dp of finger roll.
   // Interaction-glitch fixes, all load-bearing:
   //  * positions are ROOT coordinates: the root box is centre-
   //    anchored and resizes with the shell spring, so local
   //    coordinates of a stationary finger drift by half the
   //    width delta mid-morph -- a tap during collapse read as
   //    a horizontal swipe and switched activities.
   //  * a touch a child control consumed (play/pause, scrubber
   //    drag, call answer/decline, glass buttons,
   //    bubble) never also fires the island gesture: scrubbing
   //    used to switch activity at 30dp, tapping answer also
   //    opened the dialer, bubble tap double-fired.
   //  * one pointer id is tracked: a second finger lifting no
   //    longer ends the touch and re-fires as a fresh tap/swipe.
   //  * tap requires a real Release, not a cancellation.
   val vSwipePx=14.dp.toPx();val slop=8.dp.toPx()
   val centerZonePx=28.dp.toPx();val sideZonePx=40.dp.toPx()
   val outPx=24.dp.toPx();val inPx=20.dp.toPx()
   val inFirePx=44.dp.toPx();val acrossPx=64.dp.toPx()
   val flickPx=36.dp.toPx();val tapDriftPx=16.dp.toPx()
   awaitPointerEventScope{while(true){
    val down=awaitPointerEvent().changes.firstOrNull{it.pressed}?:continue
    val pid=down.id
    fun rootPos(ch:PointerInputChange)=
     rootCoords.c?.localToRoot(ch.position)?:ch.position
    var childHandled=down.isConsumed
    if(!childHandled)pressed=true
    lastTouch=System.currentTimeMillis()
    val startPos=rootPos(down);val startTime=down.uptimeMillis
    // Shell centre in root coords: the root fills the window
    // and the shell is centre-anchored in it, so centre x is
    // half the root width at touch-down.
    val centerX=fixedCentreDp?.dp?.toPx()?:
     ((rootCoords.c?.size?.width?:0)/2f+centreOffsetDp.dp.toPx())
    val startRel=startPos.x-centerX
    var fired=false;var longFired=false;var longCancelled=false
    var lockedAxis=0 // 1=vertical 2=horizontal
    var maxDrift=0f
    val longAt=System.currentTimeMillis()+320
    while(true){
     val ev=withTimeoutOrNull(
      if(fired||longFired||longCancelled||childHandled)Long.MAX_VALUE
      else (longAt-System.currentTimeMillis()).coerceAtLeast(1)){
      awaitPointerEvent() }
     if(ev==null){ // held still (16dp roll tolerated) -> long
      // press; moved further -> long cancelled, swipe still fires
      if(!fired&&!childHandled&&maxDrift<tapDriftPx){
       longFired=true;longH()}
      else longCancelled=true
      continue}
     val ch=ev.changes.firstOrNull{it.id==pid}?:break
     if(ch.isConsumed&&!childHandled){childHandled=true;pressed=false}
     val pos=rootPos(ch)
     val dx=pos.x-startPos.x;val dy=pos.y-startPos.y
     maxDrift=maxOf(maxDrift,abs(dx),abs(dy))
     // Long child interaction (scrubbing) counts as touching:
     // expanded must not auto-collapse mid-scrub. Throttled so
     // move events don't recompose per frame.
     if(childHandled){val now=System.currentTimeMillis()
      if(now-lastTouch>1000)lastTouch=now}
     if(lockedAxis==0&&(abs(dx)>slop||abs(dy)>slop))
      lockedAxis=if(abs(dy)>=abs(dx))1 else 2
     if(!fired&&!longFired&&!childHandled){
      when{
       lockedAxis==1&&dy>vSwipePx->{fired=true;downH()}
       lockedAxis==1&&dy<-vSwipePx->{fired=true;upH()}
       lockedAxis==2->{
        val posRel=startRel+dx
        // Swipe across the compact island = next task, in
        // priority order, whichever way the finger travels.
        // This outranks centre-out expand / side-in collapse
        // whenever another activity is waiting; with nothing
        // waiting the old grammar below still applies. In the
        // stack, card swipes are consumed by the cards.
        if(!IslandStore.expanded.value&&
         !IslandStore.stackShown.value&&
         IslandStore.secondary.value!=null&&abs(dx)>36.dp.toPx()){
         fired=true;sideH(if(dx<0)1 else -1)}
        val inward=startRel!=0f&&(dx>0)!=(startRel>0)
        if(!fired)when{
         // Across FIRST: a fast traverse can jump past the
         // side-in distance in one event; landing on the
         // opposite side is a switch, never a collapse.
         abs(startRel)>sideZonePx&&inward&&abs(dx)>acrossPx&&
          (posRel>0)!=(startRel>0)&&abs(posRel)>inPx->
           {fired=true;sideH(if(dx<0)-1 else 1)}
         // Centre outward = expand.
         abs(startRel)<=centerZonePx&&abs(dx)>outPx->
          {fired=true;downH()}
         // Side inward = collapse once clearly heading in
         // (44dp) while still on the starting side; a shorter
         // side-in collapses on release below, so a traverse
         // that crosses the centre can still become a switch.
         abs(startRel)>sideZonePx&&inward&&abs(dx)>inFirePx&&
          (posRel>0)==(startRel>0)->
          {fired=true;upH()}
         // Flick a side outward = switch activities.
         abs(startRel)>sideZonePx&&!inward&&abs(dx)>flickPx->
          {fired=true;sideH(if(dx<0)-1 else 1)}}}}}
     if(!ch.pressed){
      if(!fired&&!longFired&&!childHandled&&
       ev.type==PointerEventType.Release){
       val inward=startRel!=0f&&(dx>0)!=(startRel>0)
       when{
        // Side-in released before traverse distance: collapse.
        lockedAxis==2&&abs(startRel)>sideZonePx&&inward&&
         abs(dx)>inPx->upH()
        // Tap = open app: quick release, small drift. Finger
        // roll up to 16dp counts; the old axis-lock requirement
        // ate taps that drifted past the 12dp slop.
        ch.uptimeMillis-startTime<300&&maxDrift<tapDriftPx->tapH()}}
      break}}
    pressed=false}}},
  contentAlignment=Alignment.TopStart){
  // Drawn soft shadow behind the shell in every presentation:
  // a few expanding low-alpha rounded rects read in the draw
  // phase, so it tracks the spring with no recomposition and
  // no window-level elevation change to jump on tier swaps.
  Canvas(Modifier.fillMaxSize()){
   val ps=pressScale
   // Shadow dissolves/scales with the shell on a presence
   // morph, centre-anchored like it; a crisp full shadow
   // behind a faded shell read as a ghost capsule.
   val dip=presenceDip(presenceWeight.value,morph)
   val pScale=(1f-0.02f*dip)*
    (0.55f+0.45f*shellPresenceAnim.value.coerceIn(0f,1f))
   val sw=wState.value.toPx()*ps*pScale
   val sh=hState.value.toPx()*ps*pScale
   val compactPx=compactHF.dp.toPx()
   val top0=IslandGeom.TOUCH_TOP_DP.dp.toPx()+
    if(hState.value.toPx()<=compactPx+4.dp.toPx())
     (compactPx-hState.value.toPx())/2f else 0f
   val top=top0+(hState.value.toPx()*ps-sh)/2f
   val left=(fixedCentreDp?.dp?.toPx()?:(size.width/2f+
    centreOffsetDp.dp.toPx()))-sw/2f+
    wiggle.value.dp.toPx()
   val r=minOf(44.dp.toPx(),sh/2f)
   for(i in 3 downTo 1){val grow=i*2.2.dp.toPx()
    val expansion=((sh-compactPx)/(120.dp.toPx()-compactPx)).coerceIn(0f,1f)
    drawRoundRect(Color.Black.copy(alpha=0.02f*expansion/i),
     Offset(left-grow,top-grow*0.30f+i*0.17.dp.toPx()),
     Size(sw+grow*2f,sh+grow*0.85f),CornerRadius(r+grow,r+grow))}}
  // Flat opaque black shell in every presentation, with a very
  // thin hairline boundary. Placed by layout from the root centre;
  // wiggle/press are layer-phase transforms, so a morph or
  // wiggle frame is layout+draw only, zero recomposition.
  Box(Modifier.layout{measurable,constraints->
    val sw=wState.value.roundToPx();val sh=hState.value.roundToPx()
    // Symmetric 24dp pad around the shell inside its layer:
    // room for the presence blur to feather past the shell
    // edge instead of clipping at the layer bounds. Symmetric,
    // so the layer centre is still exactly the shell centre.
    val padPx=24.dp.roundToPx()
    val placeable=measurable.measure(
     Constraints.fixed(sw+padPx*2,sh+padPx*2))
    val rw=if(constraints.maxWidth==Constraints.Infinity)sw
     else constraints.maxWidth
    val rh=if(constraints.maxHeight==Constraints.Infinity)sh
     else constraints.maxHeight
    // Centre-pin compact/idle/minimal shells on the lens:
    // idle exact-fit height is shorter than compact, so
    // top-pinning put its centre above the camera. Big
    // cards keep the top pin.
    val compactPx=compactHF.dp.roundToPx()
    val exactTop=IslandGeom.TOUCH_TOP_DP.dp.toPx()+
     maxOf(0f,(compactPx-hState.value.toPx())/2f)
    val topPx=exactTop.toInt()
    shellFracY[0]=exactTop-topPx
    val exactLeft=(fixedCentreDp?.dp?.toPx()?:(rw/2f+
     centreOffsetDp.dp.toPx()))-wState.value.toPx()/2f-padPx
    shellFracX[0]=exactLeft-exactLeft.toInt()
    layout(rw,rh){placeable.place(
     exactLeft.toInt(),topPx-padPx)}}){
  // Presence dissolve: shell AND content (this layer wraps
  // both) blur + scale + fade through the morph midpoint and
  // resolve back -- the fruity disappear/reappear. Identity
  // at p=0 and p=1 (sin envelope), so no pop when a morph
  // starts, settles, or reverses; centre origin and no
  // translation, so the capsule never shifts sideways off
  // the cutout while it melts. Blur is the same quantized,
  // cached, null-at-rest effect the content layers use, so
  // a settled island pays no offscreen pass.
  Box(Modifier.fillMaxSize().graphicsLayer{
    // Subpixel centre: layout placement is integer px and shell
    // width parity flips as it springs, alternating centre by
    // 0.5px. Compensate fractionally in layer phase so centre
    // is exact every frame. Root width is fixed (service), so
    // size.width here is stable across tiers.
    translationX=shellFracX[0];translationY=shellFracY[0]
    // Presence envelope: appear/disappear melts through a
    // slight shrink + fade + blur at the morph midpoint and
    // resolves crisp at both ends, so no presentation ever
    // pops in or vanishes in one frame. Restart/stop drives
    // shellPresence to 0 and back for a full dissolve into
    // (and regrow out of) the cutout. Settled = identity, no
    // offscreen pass at rest.
    val pres=shellPresenceAnim.value.coerceIn(0f,1f)
    alpha=1f // flat black shell, every frame
    val sc=0.72f+0.28f*pres
    // Droplet stretch: while the bubble splits/merges the
    // shell elongates a touch toward it, then relaxes.
    scaleX=sc*(1f+0.028f*kotlin.math.sin(locationAnim.value*3.14159f));scaleY=sc*(1f-0.012f*kotlin.math.sin(locationAnim.value*3.14159f))
    transformOrigin=TransformOrigin(0.5f,0.5f)
    renderEffect=null}
   .padding(24.dp)){
  Box(Modifier.fillMaxSize()
   .graphicsLayer{scaleX=pressScale;scaleY=pressScale
    translationX=wiggle.value.dp.toPx()
    // Press squish pinned to the top edge: centre origin moved
    // the shell off the camera hole while touching it.
    transformOrigin=TransformOrigin(0.5f,0f)
    // Radius never exceeds half the CURRENT height: on collapse
    // the radius spring raced to 18.5dp while height was still
    // ~150dp, squaring the corners mid-morph.
    shape=RoundedCornerShape(minOf(44.dp,hState.value/2));clip=true}
   .background(Color.Black)
   .drawWithContent{drawContent()
    val swd=maxOf(1f,hairlineDp.dp.toPx())
    val r=minOf(44.dp.toPx(),hState.value.toPx()/2f)
    // Hairline tiers (#8/#10): 0.03 was invisible on black --
    // compact slots floated with no shell shape and the minimal
    // main pill vanished beside its bubble. Small shells get
    // the strongest rim, big cards the faintest.
    drawRoundRect(Color.White.copy(alpha=when{
     shownMinimal||displayed is IslandState.Idle->0.30f
     shownExpanded||shownStack->0.09f
     else->0.15f}),
     Offset(swd/2f,swd/2f),Size(size.width-swd,size.height-swd),
     CornerRadius(r,r),style=Stroke(swd))},
   contentAlignment=Alignment.Center){
   // Shared-element glide: media art + waveform are the SAME
   // elements in compact and expanded -- they travel and resize
   // between slots instead of cross-blurring. During a media
   // expand/collapse both content layers hide their copy and
   // one glide layer moves art/waveform on the morph curve.
   // Keep the glide mounted after settle too so the waveform
   // phase/state never restarts on collapse (same composable).
   val glideFrom=previous?.takeIf{(old,oe,om)->
    old is IslandState.Media&&displayed is IslandState.Media&&
    oe!=shownExpanded&&!om&&!shownMinimal}
   val mediaDisplayed=displayed as? IslandState.Media
   val settledMediaGlide=mediaDisplayed!=null&&previous==null&&
    !shownStack&&!shownMinimal
   val showMediaGlide=glideFrom!=null||settledMediaGlide
   // Glyph scale follows calibration: at 76%/75% the slots
   // shrink and re-centre with the pill instead of crowding
   // its edges at full size. Expanded cards keep full size.
   val glyphScale=(kotlin.math.sqrt(calibScaleX*calibScaleY))
    .coerceIn(0.65f,1.35f)
   // Right-side inset for an in-shell privacy disc beside a bubble,
   // sized from the actual indicator diameter so the disc never
   // overlaps the trailing slot. Retained for outgoing layers so
   // their slots don't jump when the indicator disappears.
   val trailingInset=if(privacyActive&&bubbleState!=null&&!big)
    indicatorDiameterDp+6f else 0f
   // Third layer for A->B->C interruptions: A melts out from its
   // exact last alpha/blur while B resolves out and C resolves in.
   if(underPresent[0]>0.01f)underPrevious?.let{(old,oldExpanded,oldMinimal)->
    val (pw,ph)=if(underWasStack)
     Pair(expandedW,IslandGeom.stackHeightDp(
      maxOf(underActivities.size,underStackCount)).dp)
     else sizeFor(old,oldExpanded,oldMinimal)
    MorphLayer(morph,presenceWeight,false,old,oldExpanded,oldMinimal,
     minOf(pw,if(maxWDp>0f)maxWDp.dp else pw),ph,
     stack=underWasStack,trailingPad=underTrailingPad[0].dp,
     retainedStart=MorphMotion.Layer(underPresent[0],underPresent[1],
      underPresent[2],underPresent[3])){
     if(underWasStack)StackContent(underActivities)
     else Content(old,oldExpanded,false,oldMinimal,holeGuardDp,
      alertAllowed=shownAlert(old),scaleF=if(oldExpanded)1f else glyphScale,
      torchOverride=previewTorchOn)}}
   previous?.let{(old,oldExpanded,oldMinimal)->
    val (pw,ph)=if(previousWasStack)
     Pair(expandedW,IslandGeom.stackHeightDp(
      maxOf(previousActivities.size,previousStackCount)).dp)
     else sizeFor(old,oldExpanded,oldMinimal)
    MorphLayer(morph,presenceWeight,false,old,oldExpanded,oldMinimal,
     minOf(pw,if(maxWDp>0f)maxWDp.dp else pw),ph,
     stack=previousWasStack,trailingPad=prevTrailingPad[0].dp){
     if(previousWasStack)StackContent(previousActivities)
     else Content(old,oldExpanded,false,oldMinimal,holeGuardDp,
      hideShared=glideFrom!=null,alertAllowed=shownAlert(old),
      scaleF=if(oldExpanded)1f else glyphScale,
      torchOverride=previewTorchOn)}}
   MorphLayer(morph,presenceWeight,true,displayed,shownExpanded,
    shownMinimal,tw,th,stack=shownStack,trailingPad=trailingInset.dp){
    if(shownStack)StackContent(allActivities)
    else Content(displayed,shownExpanded,!preview,shownMinimal,
     holeGuardDp,
     hideShared=showMediaGlide,alertAllowed=shownAlert(displayed),
     minimalPresent=bubbleState!=null&&!shownExpanded,
     scaleF=if(shownExpanded)1f else glyphScale,
     torchOverride=previewTorchOn)}
   underTrailingPad[0]=prevTrailingPad[0];prevTrailingPad[0]=trailingInset
   if(showMediaGlide){
    val fromExp=glideFrom?.second ?: !shownExpanded
    SharedMediaGlide(morph,presenceWeight,
     mediaDisplayed!!,fromExp,compactW,expandedW,pillH)}}}}
  // Left-side location indicator (outside island only), waterdrop split/merge.
  if(locationShown){
   DropletNeck(remember(locationAnim){derivedStateOf{locationAnim.value}},wState,hState,indicatorDiameterDp,compactHF,
    IslandGeom.TOUCH_TOP_DP,IslandGeom.SIDE_GAP_DP,wiggle,hairlineDp,
    "left",presenceAlphaState,centreOffsetDp,fixedCentreDp)
   val locD=indicatorDiameterDp
   val locBlur=remember{MorphBlurCache()}
   Box(Modifier.layout{measurable,constraints->
     val dpx=locD.dp.roundToPx()
     val placeable=measurable.measure(Constraints.fixed(dpx,dpx))
     val rw=if(constraints.maxWidth==Constraints.Infinity)dpx else constraints.maxWidth
     val rh=if(constraints.maxHeight==Constraints.Infinity)dpx else constraints.maxHeight
     val centrePx=fixedCentreDp?.dp?.toPx()?:(rw/2f+centreOffsetDp.dp.toPx())
     val shellLeft=centrePx-wState.value.toPx()/2f
     val x=shellLeft-IslandGeom.SIDE_GAP_DP.dp.toPx()-dpx
     val y=(IslandGeom.TOUCH_TOP_DP.dp.toPx()+compactHF.dp.toPx()/2f-dpx/2f).coerceAtLeast(0f)
     layout(rw,rh){placeable.place(x.toInt(),y.toInt())}
    }.size(locD.dp).graphicsLayer{
     val f=locationAnim.value.coerceIn(0f,1f)
     alpha=(f*4f).coerceIn(0f,1f)*presenceAlphaState.value
     scaleX=dropletScaleX(f);scaleY=dropletScaleY(f)
     val blurDp=if(f<=0.01f||f>=0.99f)0f else 12f*(1f-f)
     val step=(blurDp/0.25f).toInt()
     renderEffect=if(step<=0){locBlur.step=-1;locBlur.effect=null;null}
      else{if(locBlur.step!=step){val r=(step*0.25f).dp.toPx();locBlur.step=step
       locBlur.effect=BlurEffect(r,r,TileMode.Decal)};locBlur.effect}
    }
    .drawBehind{
     val f=locationAnim.value.coerceIn(0f,1f)
     if(f>0.01f){
      drawCircle(Color.Black,size.minDimension/2f,center)
      val swd=maxOf(1f,hairlineDp.dp.toPx())
      drawCircle(Color.White.copy(alpha=0.16f*f),size.minDimension/2f-swd/2f,center,style=Stroke(swd))
     }
    },contentAlignment=Alignment.Center){
    Canvas(Modifier.size((locD*0.68f).dp)){
     val w=size.width;val h=size.height
     val arrow=Path().apply{
      moveTo(w*0.94f,h*0.06f);lineTo(w*0.06f,h*0.47f)
      lineTo(w*0.41f,h*0.59f);lineTo(w*0.53f,h*0.94f);close()}
     drawPath(arrow,Color(0xFF0A84FF))
    }}
  }
  // Metaball neck between shell cap and bubble while the droplet
  // splits/merges (WaterDrop.DropletNeck): drawn after the shell,
  // under the bubble, flat opaque black. Draw-phase only, and it
  // reads nothing once detached/absent, so idle redraw stays zero.
  DropletNeck(bubbleFrac,wState,hState,lastBubbleW[0],compactHF,
   IslandGeom.TOUCH_TOP_DP,IslandGeom.SIDE_GAP_DP,wiggle,hairlineDp,
   "right",presenceAlphaState,centreOffsetDp,fixedCentreDp)
  // Detached bubble beside the shell: the shrunk primary
  // activity, or the secondary activity. It buds out of the
  // shell's right cap and travels to its slot as the neck
  // stretches and pinches off (merge = reverse); it does not
  // fade/scale in place at the final gap. Tap restores a minimal
  // primary to compact; tap on a secondary bubble switches to
  // that exact activity (IslandStore.focusActivity, pinned, so a
  // lower-priority secondary really comes forward). Placed from
  // the shell centre + animated shell width, so it tracks the
  // shell edge through morphs and can never pull the shell off
  // centre. Flat opaque black.
  // Always composed (alpha 0 with no bubble): reading the
  // fraction in composition to mount/unmount would recompose
  // the whole pill every frame of the exit spring. The layout
  // lambda reads the fraction instead: relayout per morph frame,
  // zero recomposition.
  run{
   val sec=bubbleState
   // Hit area padded 6dp around the visual bubble (37dp is a
   // mean tap target); the pad reaches exactly to the shell edge
   // on the left, so it never steals shell taps.
   val hitPadDp=6f
   Box(Modifier.layout{measurable,constraints->
     val bw=lastBubbleW[0].dp.roundToPx();val bh=bw
     val pad=hitPadDp.dp.roundToPx()
     val placeable=measurable.measure(
      Constraints.fixed(bw+pad*2,bh+pad*2))
     val rw=if(constraints.maxWidth==Constraints.Infinity)bw
      else constraints.maxWidth
     val rh=if(constraints.maxHeight==Constraints.Infinity)bh
      else constraints.maxHeight
     val shellRight=(fixedCentreDp?.dp?.toPx()?:(rw/2f+
      centreOffsetDp.dp.toPx()))+
      wState.value.roundToPx()/2f
     val x=dropletBubbleLeftPx(shellRight,bw.toFloat(),
      IslandGeom.SIDE_GAP_DP.dp.toPx(),bubbleFrac.value)
      .coerceAtMost((rw-bw-pad).toFloat())
     bubbleFracX[0]=(x-pad)-(x-pad).toInt()
     layout(rw,rh){placeable.place((x-pad).toInt(),
      (IslandGeom.TOUCH_TOP_DP.dp.roundToPx()-pad).coerceAtLeast(0))}},
    contentAlignment=Alignment.Center){
   Box(Modifier.size((bubbleDiameterDp+12f).dp)
    .pressClickable(enabled=sec!=null&&!big&&bubbleHittable,
     scaleTo=0.90f){
     hap(IsleHaptics.Kind.SELECT)
     if(shownMinimal)IslandStore.minimal.value=false
     else if(sec!=null)IslandStore.focusActivity(sec.key)}
    .graphicsLayer{
     val f=bubbleFrac.value
     scaleX=dropletScaleX(f);scaleY=dropletScaleY(f)
     // Opaque almost immediately: a translucent grey droplet over
     // the wallpaper breaks the flat-black shell it budded from.
     // The presence factor only dips it while the whole island
     // dissolves (activity ending with a bubble up), so bubble
     // and shell melt as one body instead of the bubble
     // staying crisp beside a faded shell.
     alpha=(f*4f).coerceIn(0f,1f)*presenceAlphaState.value
     translationX=wiggle.value.dp.toPx()+bubbleFracX[0]
     transformOrigin=TransformOrigin(0.5f,0.5f)}
    .drawBehind{val f=bubbleFrac.value.coerceIn(0f,1f)
     if(f>0.01f)for(i in 3 downTo 1){val grow=i*2.0.dp.toPx()
      drawCircle(Color.Black.copy(alpha=0.0025f*f),
       size.minDimension/2f+grow,
       Offset(size.width/2f,size.height/2f+i*1.0.dp.toPx()))}}
    .padding(6.dp).clip(CircleShape)
    .drawWithContent{
     val f=bubbleFrac.value.coerceIn(0f,1f)
     if(f>0.01f){
      drawCircle(Color.Black,size.minDimension/2f,center)
      drawContent()
      val swd=maxOf(1f,hairlineDp.dp.toPx())
      drawCircle(Color.White.copy(alpha=0.16f*f),
       size.minDimension/2f-swd/2f,center,style=Stroke(swd))
     }},
    contentAlignment=Alignment.Center){
    // Glyph blur morph as the bubble splits off / merges back /
    // swaps activity: layer-phase reads, 0.5dp-quantized cached
    // effect, null once settled or invisible, so idle cost stays
    // zero. Blur is on the glyph only, inside the crisp shell.
    bubbleGlyph?.let{glyph->Box(Modifier.graphicsLayer{
     val f=bubbleFrac.value.coerceIn(0f,1f)
     val g=bubbleGlyphMorph.value.coerceIn(0f,1f)
     alpha=0.55f+0.45f*g
     val splitBlur=if(f<=0.01f||f>=0.99f)0f else 14f*(1f-f)*(1f-f)
     val blurDp=maxOf(splitBlur,14f*(1f-g)*(1f-g))
     val step=(blurDp/0.25f).toInt()
     renderEffect=if(step<=0){bubbleBlurCache.step=-1
      bubbleBlurCache.effect=null;null}
      else{if(bubbleBlurCache.step!=step){val r=(step*0.25f).dp.toPx()
        bubbleBlurCache.step=step
        bubbleBlurCache.effect=BlurEffect(r,r,TileMode.Decal)}
       bubbleBlurCache.effect}}){MinimalGlyph(glyph,bubbleDiameterDp.dp)}}}}}
  // Privacy indicator: green dot for camera, orange for mic
  // (green wins when both), location arrow beside it. Inside
  // the idle shell's right edge; outside a compact activity in
  // its own small black circle. Static shapes, drawn once per
  // toggle -- no per-frame work while it sits there.
  if(privacyShown)Box(Modifier.layout{measurable,constraints->
    val d=indicatorDiameterDp.dp.roundToPx()
    val placeable=measurable.measure(Constraints.fixed(d,d))
    val rw=if(constraints.maxWidth==Constraints.Infinity)d
     else constraints.maxWidth
    val rh=if(constraints.maxHeight==Constraints.Infinity)d
     else constraints.maxHeight
    val cx=(fixedCentreDp?.dp?.toPx()?:(rw/2f+
     centreOffsetDp.dp.toPx()))+
     wState.value.toPx()/2f+privacyOffset.value.toPx()
    val exactPx=cx-d/2f;privacyFracX[0]=exactPx-exactPx.toInt()
    layout(rw,rh){placeable.place(exactPx.toInt(),
     privacyY.value.roundToPx()-d/2)}}){
  val privacyBlurCache=remember{MorphBlurCache()}
  Box(Modifier.fillMaxSize()
   .graphicsLayer{
    val a=privacyAnim.value.coerceIn(0f,1f)
    // Fades with the shell dissolve; otherwise the dot sits
    // crisp inside a melted capsule. Arriving/leaving glyphs
    // unblur through a prominent cached pass on the same spring.
    alpha=a*presenceAlphaState.value
    scaleX=0.7f+0.3f*a;scaleY=0.7f+0.3f*a
    translationX=wiggle.value.dp.toPx()+privacyFracX[0]
    val blurDp=if(a<=0.01f||a>=0.99f)0f else
     8f*Math.pow((1f-a).toDouble(),0.9).toFloat()
    val step=(blurDp/0.25f).toInt()
    renderEffect=if(step<=0){privacyBlurCache.step=-1
     privacyBlurCache.effect=null;null}
     else{if(privacyBlurCache.step!=step){
      val r=(step*0.25f).dp.toPx();privacyBlurCache.step=step
      privacyBlurCache.effect=BlurEffect(r,r,TileMode.Decal)}
      privacyBlurCache.effect}}
   .drawBehind{val d=privacyDisc.value.coerceIn(0f,1f)
    if(d>0.01f){for(i in 3 downTo 1){val grow=i*1.8.dp.toPx()
      drawCircle(Color.Black.copy(alpha=0.0025f*d),
       size.minDimension/2f+grow,
       Offset(size.width/2f,size.height/2f+i*0.9.dp.toPx()))}
     // Disc fill in the draw phase: reading the disc fraction
     // for a background alpha recomposed this box every frame
     // of the in/out spring.
     drawCircle(Color.Black.copy(alpha=d),size.minDimension/2f,center)}}
   .clip(CircleShape)
   .drawWithContent{drawContent()
    val d=privacyDisc.value.coerceIn(0f,1f)
    if(d>0.01f){val swd=maxOf(1f,hairlineDp.dp.toPx())
     drawCircle(Color.White.copy(alpha=0.08f*d),
      size.minDimension/2f-swd/2f,center,style=Stroke(swd))}},
   contentAlignment=Alignment.Center){
   PrivacyGlyphs(showCamera,showMic,indSize,
    holeWDp)}}}}}
private class CoordsHolder{var c:LayoutCoordinates?=null}
/** Shared art/waveform glide between compact and expanded media.
 * Positions are shell-absolute dp (compact slots vs expanded
 * header row); interpolation reads morph in the layout/layer
 * phase only -- zero recomposition per frame. Art scales
 * 24->56 from its top-left corner, waveform travels to the
 * trailing header slot and grows 14->18. */
@Composable private fun SharedMediaGlide(
 morph:Animatable<Float,AnimationVector1D>,
 presence:Animatable<Float,AnimationVector1D>,
 s:IslandState.Media,
 fromExpanded:Boolean,compactW:Dp,expandedW:Dp=371.dp,compactH:Dp=36.7.dp){ val compactArt=minOf(25f,compactH.value-12f).coerceAtLeast(20f);val compactArtY=((compactH.value-compactArt)/2f).coerceAtLeast(6f)
 fun lerp(a:Float,b:Float,t:Float)=a+(b-a)*t
 val artBlur=remember{MorphBlurCache()}
 val waveBlur=remember{MorphBlurCache()}
 fun setGlideBlur(cache:MorphBlurCache,p:Float,stepPx:Float):BlurEffect?{
  val blur=(MorphMotion.layer(p,presence.value).blurDp*0.7f)
   .coerceIn(0f,2.2f)
  val step=(blur/0.25f).toInt()
  return if(step<=0){cache.step=-1;cache.effect=null;null}
   else{if(cache.step!=step){val r=step*stepPx
     // Anisotropic: isotropic blur streaked the waveform bars
     // sideways into one horizontal smear mid-expand (#9).
     cache.step=step;cache.effect=BlurEffect(r*0.5f,r,TileMode.Decal)}
    cache.effect}}
 val stepPx=with(androidx.compose.ui.platform.LocalDensity.current){
  0.25f.dp.toPx()}
 Box(Modifier.fillMaxSize()){
  // Compact (14,7) 24dp -> expanded (18,16) 56dp: the same
  // 56dp composable on both endpoints, so scale alone lands
  // pixel-exact with MediaExpanded's header slot.
  Box(Modifier.layout{measurable,_->
    val p=morph.value.coerceIn(0f,1f);val e=p*p*(3f-2f*p)
    val t=if(fromExpanded)1f-e else e
    val placeable=measurable.measure(Constraints.fixed(
     56.dp.roundToPx(),56.dp.roundToPx()))
    // Scale origin is the layer corner, so the placed offset is
    // multiplied by the scale too: placing at (13,6) with scale
    // 25/56 landed the art at (5.8,2.7), flush to the shell top
    // (Gen S24 + emulator). Divide the offset by the scale so
    // the VISUAL position is the slot position at every t.
    val sc=lerp(compactArt/MediaSlots.EXPANDED_ART_SIZE,1f,t)
    layout(placeable.width,placeable.height){
     placeable.place((lerp(MediaSlots.COMPACT_ART_X,
      MediaSlots.EXPANDED_ART_X,t)/sc).dp.roundToPx(),
      (lerp(compactArtY,
       MediaSlots.EXPANDED_ART_Y,t)/sc).dp.roundToPx())}}
   .graphicsLayer{val p=morph.value.coerceIn(0f,1f)
    val e=p*p*(3f-2f*p);val t=if(fromExpanded)1f-e else e
    val sc=lerp(compactArt/
     MediaSlots.EXPANDED_ART_SIZE,1f,t);scaleX=sc;scaleY=sc
    transformOrigin=TransformOrigin(0f,0f)
    renderEffect=setGlideBlur(artBlur,p,stepPx)}){
   TrackArt(s,56.dp)}
  // Compact (compactW-37,11) 14dp tall -> expanded
  // (expandedW-41,35) 18dp tall; bar widths stay 3dp.
  Box(Modifier.layout{measurable,_->
    val p=morph.value.coerceIn(0f,1f);val e=p*p*(3f-2f*p)
    val t=if(fromExpanded)1f-e else e
    val placeable=measurable.measure(Constraints.fixed(
     23.dp.roundToPx(),18.dp.roundToPx()))
    layout(placeable.width,placeable.height){
     placeable.place(
      lerp(MediaSlots.compactWaveX(compactW.value),
       MediaSlots.expandedWaveX(expandedW.value),t).dp.roundToPx(),
      lerp(MediaSlots.COMPACT_WAVE_Y,
       MediaSlots.EXPANDED_WAVE_Y,t).dp.roundToPx())}}
   .graphicsLayer{val p=morph.value.coerceIn(0f,1f)
    val e=p*p*(3f-2f*p);val t=if(fromExpanded)1f-e else e
    scaleX=1f;scaleY=lerp(MediaSlots.COMPACT_WAVE_H/
     MediaSlots.EXPANDED_WAVE_H,1f,t)
    transformOrigin=TransformOrigin(0f,0f)
    renderEffect=setGlideBlur(waveBlur,p,stepPx)}){
   Wave(s.playing,18.dp)}}}
private class MorphBlurCache{var step=-1;var effect:BlurEffect?=null}
/** Presence dissolve envelope: 0 at both morph ends, 1 at the
 * midpoint, scaled by the presence weight. The shell is one
 * shared body across a transition, so it cannot start faded
 * (that pops in one frame); instead it melts -- blur, shrink,
 * fade -- as the old presentation leaves and resolves as the
 * new one arrives. sin(pi*p) is symmetric, so an interrupted
 * reversal (morph resumes at 1-p) keeps alpha/scale/blur
 * exactly continuous. Morph is read only while weight > 0,
 * so ordinary morphs never invalidate the shell/shadow. */
private fun presenceDip(weight:Float,
 morph:Animatable<Float,AnimationVector1D>):Float=
 MorphMotion.presenceDip(weight,morph.value)
/** Sibling-layer opacity at a given dip: shadow, neck, bubble
 * and privacy indicators melt with the content dissolve while
 * the black shell itself stays alpha=1 every frame. */
private fun presenceAlpha(dip:Float)=
 1f-0.30f*dip.coerceIn(0f,1f)
/** Apple icon/text blur morph, cheap edition. The v0.9 removal was
 * Modifier.blur with the radius read in composition: every morph
 * frame recomposed + relaid the layer and churned RenderEffects.
 * Here the radius is read inside graphicsLayer (layer/draw phase,
 * zero recomposition), quantized to 0.5dp steps with the effect
 * object cached between steps, capped at 6dp, and set to null the
 * moment the morph settles -- so the offscreen blur pass exists
 * only for the ~0.45s of a transition, never at idle, and settled
 * text is never sitting in a blur layer. Same spring spec as the
 * shell size, so content and shell settle as one motion: incoming
 * starts blurred/small/low and sharpens, outgoing blurs, shrinks
 * and lifts away, exactly Apple's cross-blur. TileMode.Decal so
 * glyph edges fade out instead of smearing clamped edge pixels. */
@Composable private fun MorphLayer(morph:Animatable<Float,AnimationVector1D>,
 presence:Animatable<Float,AnimationVector1D>,
 incoming:Boolean,state:IslandState,expanded:Boolean,minimal:Boolean,
 w:Dp,h:Dp,stack:Boolean=false,trailingPad:Dp=0.dp,
 retainedStart:MorphMotion.Layer?=null,content:@Composable ()->Unit){
 // Plain holder, not snapshot state: written from the layer phase,
 // must never invalidate composition.
 val blurCache=remember{MorphBlurCache()}
 val m:Modifier=Modifier.fillMaxSize().graphicsLayer{
  val p=morph.value.coerceIn(0f,1f)
  val wgt=presence.value.coerceIn(0f,1f)
  // Both layers are evaluated with the SAME function of their own
  // resolve progress r: incoming r=p, outgoing r=1-p. That makes
  // alpha exactly complementary (never an empty black slab), makes
  // the blur prominent and slow, and makes a mid-flight reversal
  // bit-for-bit continuous: when morph mirrors to 1-p the old
  // incoming layer's r does not change. A third (retained) layer
  // starts from the exact alpha/blur/scale it had at the cut.
  val layer=retainedStart?.let{MorphMotion.retainedLayer(p,it)}
   ?:MorphMotion.layer(if(incoming)p else 1f-p,wgt)
  alpha=layer.alpha
  scaleX=layer.scale;scaleY=layer.scale
  // Compact layers scale about their centre so slots stay on
  // the lens line; big cards stay top-anchored under the shell
  // top edge. Presence centre-anchors big cards so peek in/out
  // melts about the middle, lerped by weight to avoid a pop.
  transformOrigin=TransformOrigin(0.5f,
   if(h>60.dp)0.5f*wgt else 0.5f)
  translationY=layer.translationYDp.dp.toPx()
  // No blur pass on an invisible layer; visible frames keep the
  // full 0.25dp-quantized cached effect, capped at 4dp in
  // MorphMotion. Horizontal radius is 0.6x vertical: isotropic
  // blur smeared controls sideways past the shell outline on
  // expand (#9); the cross-blur read survives on the Y axis.
  val blurDp=if(layer.alpha<=0.01f)0f else layer.blurDp
  val step=(blurDp/0.25f).toInt()
  renderEffect=if(step<=0){blurCache.step=-1;blurCache.effect=null;null}
   else{if(blurCache.step!=step){val r=(step*0.25f).dp.toPx()
     blurCache.step=step
     blurCache.effect=BlurEffect(r*0.6f,r,TileMode.Decal)}
    blurCache.effect}}
 // Compact/minimal: slim padding so slots clear the hole guard;
 // big cards: roomier, content starts below the top slot row.
 val bigLayer=expanded||state is IslandState.Peek||
  state is IslandState.Hello||
  // Flashlight COMPACT is a pill, not a card: counting it as
  // big gave it 16+16dp vertical padding inside a 36.7dp
  // shell, squashing the glyph to a ~5dp speck (#5).
  (expanded&&state is IslandState.Alert&&
   (state.kind.equals("flashlight",true)||
    state.label.contains("flashlight",true)))||
  (state as? IslandState.Call)?.incoming==true||(state is IslandState.Call&&expanded)
 // Single-row expanded cards (timer/recording/stopwatch and
 // generic Live) are sized as content + 24 in sizeFor, and
 // their rows centre themselves with fillMaxHeight; the
 // generic 16+16 big-card pad top-anchored them and left
 // the lower half black (#4/#12). Torch card is sized to
 // its arc+glyph, so it takes a slim 10 pad all round (#11).
 val flashExp=expanded&&state is IslandState.Alert&&
  (state.kind.equals("flashlight",true)||
   state.label.contains("flashlight",true))
 val singleRowExp=expanded&&(state is IslandState.Timer||
  state is IslandState.Recording||
  (state is IslandState.Live&&!isNavLive(state)))
 val padH=when{minimal->0.dp;stack->14.dp;flashExp->10.dp;
  bigLayer->18.dp;else->14.dp}
 val padV=when{minimal->0.dp;stack->12.dp;flashExp->10.dp;
  singleRowExp->12.dp;state is IslandState.Peek->10.dp;
  bigLayer->16.dp;else->4.dp}
 // Stack only: empty camera/status-bar row above card one,
 // matching IslandGeom.stackHeightDp (#13).
 val padTop=if(stack)padV+IslandGeom.STACK_TOP_INSET_DP.dp else padV
 // Content measured ONCE at its final size, top-anchored and
 // clipped by the springing shell (Apple: content resolves,
 // shell reveals it). Measuring at the animated shell size
 // reflowed text, slots and controls every morph frame.
 Box(m,contentAlignment=Alignment.TopCenter){
  Box(Modifier.requiredSize(w,h).padding(start=padH,end=padH+trailingPad,top=padTop,bottom=padV),
   contentAlignment=if(bigLayer)Alignment.TopCenter else Alignment.Center){
   CompositionLocalProvider(LocalHoleShift provides trailingPad.value){
    content()}}}}
/** Leading/trailing slots either side of the camera hole: the centre
 * spacer is holeGuardDp wide and always empty, so no content can
 * render under the lens. Slot content is width-constrained to its
 * side (text ellipsises instead of crossing the hole). The inset
 * from a right-side privacy disc is mirrored on the left so the
 * guard stays exactly on the lens centre (an asymmetric inset used
 * to shift the guard ~13dp left and let trailing text cross the
 * camera when two activities and the indicator were both up). */
@Composable private fun HoleSlots(holeGuardDp:Float,
 leading:@Composable BoxScope.()->Unit,trailing:@Composable BoxScope.()->Unit){
 val shift=HoleGuard.mirroredInset(LocalHoleShift.current)
 Row(Modifier.fillMaxWidth().padding(end=shift.dp).offset(x=shift.dp),
  verticalAlignment=Alignment.CenterVertically){
  Box(Modifier.weight(1f),contentAlignment=Alignment.CenterStart){leading()}
  Spacer(Modifier.width(holeGuardDp.dp))
  Box(Modifier.weight(1f),contentAlignment=Alignment.CenterEnd){trailing()}}}
@Composable private fun Content(s:IslandState,expanded:Boolean,interactive:Boolean,
 minimal:Boolean=false,holeGuardDp:Float=31f,hideShared:Boolean=false,
 alertAllowed:Boolean=true,minimalPresent:Boolean=false,scaleF:Float=1f,
 torchOverride:Boolean?=null){
 val ctx=LocalContext.current
 when(s){
  is IslandState.Idle->Unit // pure black, camera alone (Apple idle)
  // Minimal: shell is back at exact idle size, empty black
  // around the camera; the glyph lives in the detached bubble.
  is IslandState.Media->if(minimal)Unit
   else if(expanded)MediaExpanded(s,interactive,holeGuardDp,hideShared)
   else HoleSlots(holeGuardDp,
    {if(hideShared)Spacer(Modifier.size((27f*scaleF).dp)) else TrackArt(s,(27f*scaleF).dp)},
    {if(hideShared)Spacer(Modifier.width(18.dp).height(14.dp))
     else Wave(s.playing,(18f*scaleF).dp)})
  is IslandState.Timer->if(minimal)Unit
   else if(expanded)TimerExpanded(s,interactive,holeGuardDp)
   else HoleSlots(holeGuardDp,
    {TimerClockIcon(s,(20f*scaleF).dp)},
    {TimerText(s,(13f*scaleF).sp)})
  is IslandState.Peek->Column(Modifier.fillMaxWidth()){
   // Banner form: app icon disc, title/text beside it. The
   // old top-slot row put the icon under the status clock
   // and clipped the text at the shell's bottom edge.
   Row(Modifier.fillMaxWidth(),
    verticalAlignment=Alignment.CenterVertically){
    AppIcon(s.pkg,44.dp)
    Spacer(Modifier.width(12.dp))
    Column(Modifier.weight(1f)){
     Text(s.title,color=Color.White,fontSize=16.sp,
      fontWeight=FontWeight.SemiBold,maxLines=1,
      overflow=TextOverflow.Ellipsis)
     if(s.text.isNotBlank())Text(s.text,
      color=Color.White.copy(alpha=0.6f),fontSize=13.sp,
      maxLines=if(expanded)3 else 1,
      overflow=TextOverflow.Ellipsis)}
    Text("\u203a",color=Color.White.copy(alpha=0.6f),fontSize=20.sp)}
   if(expanded&&s.actions.isNotEmpty()){Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
     s.actions.forEach{(label,intent)->
      GlassButton(label,interactive){try{intent.send()}catch(e:Exception){}
       IslandStore.dismissTransient(s)}}}}}
  is IslandState.Live->if(expanded)LiveExpanded(s,holeGuardDp)
   else LiveCompact(s,holeGuardDp,minimalPresent,scaleF)
  is IslandState.Alert->if(!alertAllowed)Unit
  else if(s.kind.equals("flashlight",true)||
   s.label.contains("flashlight",true))
   FlashlightContent(expanded,interactive,holeGuardDp,torchOverride)
  else if(s.label=="Charging")Row(Modifier.fillMaxWidth()
   .padding(horizontal=4.dp),
   verticalAlignment=Alignment.CenterVertically){
   Text("Charging",color=Color.White,fontSize=16.sp,
    fontWeight=FontWeight.Medium,maxLines=1,softWrap=false)
   Spacer(Modifier.weight(1f))
   // Percent + battery are one fixed-width trailing group:
   // the label side yields, the percent never clips.
   Row(verticalAlignment=Alignment.CenterVertically,
    modifier=Modifier.requiredWidth(104.dp),
    horizontalArrangement=Arrangement.End){
    RollingDigits(s.value,Color(0xFF30D158),16.sp)
    Spacer(Modifier.width(7.dp))
    ChargingGlyph(s.value.removeSuffix("%").toIntOrNull()?:0)}}
  else if(s.label in listOf("Ring","Silent","Vibrate","Do Not Disturb")){
   val tint=when(s.label){"Ring"->Color.White
    "Silent"->Color(0xFFFF453A)
    "Do Not Disturb"->Color(0xFFBF5AF2)
    else->Color(0xFFFF9F0A)}
   Row(Modifier.fillMaxWidth(),
    verticalAlignment=Alignment.CenterVertically){
    Box(contentAlignment=Alignment.Center){
     IosGlyph(IosIconKind.Bell,tint,Modifier.size(22.dp))
     if(s.label!="Ring")Canvas(Modifier.size(24.dp)){
      // Black underlay cuts the bell cleanly; thin tint slash.
      drawLine(Color.Black,Offset(size.width*0.16f,size.height*0.84f),
       Offset(size.width*0.84f,size.height*0.16f),
       strokeWidth=3.6.dp.toPx(),cap=StrokeCap.Round)
      drawLine(tint,Offset(size.width*0.16f,size.height*0.84f),
       Offset(size.width*0.84f,size.height*0.16f),
       strokeWidth=1.8.dp.toPx(),cap=StrokeCap.Round)}}
    Spacer(Modifier.weight(1f))
    Text(s.label,color=tint,fontSize=17.sp,
     fontWeight=FontWeight.SemiBold,maxLines=1,softWrap=false)}}
  else{
   // Banner form: coloured glyph disc, label with the value
   // as its subtitle -- no far-right value across an empty
   // middle (the old DND banner). Height is banner-tight.
   val alertKind=(s.kind.ifBlank{s.label}).lowercase()
   val drawnKind=when{
    alertKind.contains("bluetooth")->IosIconKind.Bluetooth
    alertKind.contains("wi-fi")||alertKind.contains("wifi")->
     IosIconKind.Wifi
    alertKind.contains("airplane")||alertKind.contains("flight")->
     IosIconKind.Plane
    alertKind.contains("disturb")||alertKind.contains("dnd")->
     IosIconKind.Moon
    alertKind.contains("heart")||alertKind.contains("love")->
     IosIconKind.Heart
    s.label.contains("lock",true)->IosIconKind.Shield
    s.label.contains("Silent",true)||s.label.contains("Vibrate",true)||
     s.label.contains("Ring",true)||s.label.contains("Disturb",true)->IosIconKind.Bell
    s.label.contains("Charging",true)||s.label.contains("battery",true)->IosIconKind.Battery
    else->IosIconKind.Sparkle}
   val discColor=when(drawnKind){
    IosIconKind.Moon->Color(0xFF5E5CE6)
    IosIconKind.Bluetooth,IosIconKind.Wifi->Color(0xFF0A84FF)
    IosIconKind.Plane->Color(0xFFFF9F0A)
    IosIconKind.Battery->Color(0xFF30D158)
    IosIconKind.Heart->Color(0xFFFF375F)
    else->Color(0xFF8E8E93)}
   Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
    Box(Modifier.size(44.dp).clip(CircleShape)
     .background(discColor.copy(alpha=0.28f)),
     contentAlignment=Alignment.Center){
     IosGlyph(drawnKind,discColor,Modifier.size(22.dp))}
    Spacer(Modifier.width(12.dp))
    Column(Modifier.weight(1f)){
     Text(s.label,color=Color.White,fontSize=16.sp,
      fontWeight=FontWeight.SemiBold,maxLines=1,
      overflow=TextOverflow.Ellipsis)
     if(s.value.isNotBlank())Text(s.value,
      color=Color.White.copy(alpha=0.6f),fontSize=13.sp,
      maxLines=1,overflow=TextOverflow.Ellipsis)}}}
  is IslandState.Call->if(s.incoming||expanded){
   // Apple expanded call: contact left, decline/answer circles right.
   Column(Modifier.fillMaxWidth()){
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
     Box(Modifier.size(42.dp).clip(CircleShape).background(Color(0xFF2C2C2E)),contentAlignment=Alignment.Center){
      val bmp=remember(s.avatarPath){ if(s.avatarPath.isBlank()) null else try{ android.graphics.BitmapFactory.decodeFile(s.avatarPath) }catch(e:Exception){null} }
      if(bmp!=null){
       androidx.compose.foundation.Image(bitmap=bmp.asImageBitmap(),contentDescription=null,modifier=Modifier.fillMaxSize(),contentScale=androidx.compose.ui.layout.ContentScale.Crop)
      } else {
       val initial=s.name.trim().firstOrNull()?.uppercaseChar()?.toString()?:"?"
       Text(initial,color=Color.White,fontSize=18.sp,fontWeight=FontWeight.SemiBold)
      }
     }
     Spacer(Modifier.width(12.dp))
     Column(Modifier.weight(1f)){
      Text(s.name.ifBlank{"Call"},color=Color.White,fontSize=if(s.name.length>18)14.sp else 17.sp,
       fontWeight=FontWeight.SemiBold,maxLines=1,softWrap=false,overflow=TextOverflow.Ellipsis)
      if(s.incoming)Text("mobile",color=Color.White.copy(alpha=0.6f),fontSize=13.sp)
      else if(s.startedAtMs>0)ElapsedText(s.startedAtMs)}
     CallButton(IosIconKind.Phone,Color(0xFFFF453A),interactive,rotation=135f){
       try{s.decline?.send()}catch(e:Exception){}};Spacer(Modifier.width(14.dp))
     if(s.incoming)CallButton(IosIconKind.Phone,Color(0xFF30D158),interactive){
       try{s.answer?.send()}catch(e:Exception){}}}}}
   else HoleSlots(holeGuardDp,
    {IosGlyph(IosIconKind.Phone,Color(0xFF30D158),Modifier.size((16f*scaleF).dp))},
    {if(s.startedAtMs>0)ElapsedText(s.startedAtMs)})
  is IslandState.Hello->Box(Modifier.fillMaxSize(),
   contentAlignment=Alignment.Center){
   Text("hello",color=Color.White,fontFamily=IsleScript,
    fontSize=44.sp,maxLines=1,softWrap=false)}
  is IslandState.Ringing->RingingContent(s,interactive)
  is IslandState.Recording->RecordingContent(s,expanded,holeGuardDp,minimalPresent,scaleF,interactive)
  is IslandState.Locked->LockedContent(s,holeGuardDp,scaleF)
  is IslandState.TimerPicker->TimerPickerContent(s)
  else->Unit}}
/** Elapsed clock for recording/call/live: counts up from a
 * start epoch, tabular, never backwards. */
@Composable private fun ElapsedClock(startedAtMs:Long,
 color:Color=Color.White,size:TextUnit=15.sp){
 var now by remember{mutableLongStateOf(System.currentTimeMillis())}
 LaunchedEffect(startedAtMs){while(true){
  delay(1000L-(System.currentTimeMillis()%1000L)+1L)
  now=System.currentTimeMillis()}}
 val sec=if(startedAtMs>0)((now-startedAtMs)/1000)
  .coerceAtLeast(0) else 0L
 Text(fmtRem(sec),color=color,fontSize=size,
  fontWeight=FontWeight.SemiBold,style=Tabular,
  maxLines=1,softWrap=false)}
/** Recording (screen or voice): countdown ring + numeral,
 * then red dot with elapsed trailing in compact (leading
 * glyph only when a minimal bubble is present), and an
 * expanded card with elapsed, level wave for voice, and
 * stop/pause where the source app offers them. */
@Composable private fun RecordingContent(s:IslandState.Recording,
 expanded:Boolean,holeGuardDp:Float,minimalPresent:Boolean=false,
 scaleF:Float=1f,interactive:Boolean=true){
 val red=Color(0xFFFF453A)
 if(expanded&&s.voice){
  Row(Modifier.fillMaxWidth().fillMaxHeight(),
   verticalAlignment=Alignment.CenterVertically){
   VoiceWave(Modifier.weight(1f).height(36.dp),trail=true)
   Spacer(Modifier.width(16.dp))
   if(s.countdown>0)Text(s.countdown.toString(),color=red,fontSize=22.sp,fontWeight=FontWeight.SemiBold,style=Tabular)
   else ElapsedClock(s.startedAtMs,red,22.sp)
   Spacer(Modifier.width(16.dp))
   Box(Modifier.size(52.dp).clip(CircleShape).border(3.dp,Color.White,CircleShape)
    .pressClickable(enabled=interactive){
     val pi=s.stopAction?:s.openIntent;try{pi?.send()}catch(e:Exception){}
     if(s.stopAction!=null)IslandStore.endActivity(s.key)},contentAlignment=Alignment.Center){
    Box(Modifier.size(20.dp).clip(RoundedCornerShape(5.dp)).background(red))}}
  return}
 if(expanded){Row(Modifier.fillMaxWidth().fillMaxHeight(),
  verticalAlignment=Alignment.CenterVertically){
  Box(Modifier.size(52.dp).clip(CircleShape)
   .background(red.copy(alpha=0.22f)),
   contentAlignment=Alignment.Center){
   Box(Modifier.size(15.dp).clip(CircleShape).background(red))}
  Spacer(Modifier.width(12.dp))
  Column(Modifier.weight(1f)){
   Text("Screen Recording",color=Color.White,fontSize=16.sp,
    fontWeight=FontWeight.SemiBold,maxLines=1,
    overflow=TextOverflow.Ellipsis)
   if(s.countdown>0)Text("Starting in ${s.countdown}",
    color=Color.White.copy(alpha=0.6f),fontSize=13.sp)
   else ElapsedClock(s.startedAtMs,red,15.sp)}
  s.pauseAction?.let{pi->
   CircleControl(IosIconKind.Pause,Color.White.copy(alpha=0.16f),
    Color.White,interactive){
    try{pi.send()}catch(e:Exception){}}
   Spacer(Modifier.width(10.dp))}
  run{
   Box(Modifier.size(54.dp).clip(CircleShape).background(red)
    .pressClickable(enabled=interactive){
     val pi=s.stopAction?:s.openIntent
     try{pi?.send()}catch(e:Exception){}
     if(s.stopAction!=null)IslandStore.endActivity(s.key)},
    contentAlignment=Alignment.Center){
    Box(Modifier.size(18.dp).clip(RoundedCornerShape(4.dp))
     .background(Color.White))}}};return}
 HoleSlots(holeGuardDp,
  {Row(verticalAlignment=Alignment.CenterVertically){
    if(s.countdown>0)Canvas(Modifier.size((24f*scaleF).dp)){
     drawCircle(Color.White.copy(alpha=0.25f),
      size.minDimension/2f,center,style=Stroke(2.5.dp.toPx()))
     drawArc(Color.White,-90f,360f*(s.countdown/3f),false,
      Offset(1.dp.toPx(),1.dp.toPx()),
      Size(size.width-2.dp.toPx(),size.height-2.dp.toPx()),
      style=Stroke(2.5.dp.toPx(),cap=StrokeCap.Round))}
    else if(s.voice){
     // Compact voice: red six-bar waveform leading; the orange
     // mic dot is the privacy indicator at the lens.
     VoiceWave(Modifier.width((46f*scaleF).dp)
      .height((21f*scaleF).dp))}
    else Box(Modifier.size((13f*scaleF).dp).clip(CircleShape)
     .background(red))}},
  {when{
    s.countdown>0->Text(s.countdown.toString(),
     color=Color.White,fontSize=(20f*scaleF).sp,
     fontWeight=FontWeight.SemiBold,style=Tabular)
    else->ElapsedClock(s.startedAtMs,
     if(s.voice)red else Color.White,(14f*scaleF).sp)}})}
/** Six-bar voice waveform, centre-weighted, one phase clock
 * read in the draw phase. Bars are rounded caps, red. */
@Composable private fun VoiceWave(modifier:Modifier,trail:Boolean=false){
 val phaseState=LocalVoiceWavePhase.current
 val profile=listOf(0.35f,0.5f,0.42f,0.65f,0.9f,1f,0.8f,0.55f,0.7f,0.45f,0.6f,0.38f,0.5f,0.34f)
 Row(modifier,horizontalArrangement=
  Arrangement.spacedBy(3.5.dp,Alignment.Start),
  verticalAlignment=Alignment.CenterVertically){
  profile.forEachIndexed{i,f->
   Box(Modifier.width(4.dp).fillMaxHeight()
    .graphicsLayer{
     scaleY=(0.30f+0.70f*abs(sin(phaseState.value+i*0.95f)))*f
     transformOrigin=TransformOrigin(0.5f,0.5f)}
    .clip(RoundedCornerShape(2.dp))
    .background(Color(0xFFFF453A)))}
  // Apple dotted trail: grey dots fading after the live bars.
  if(trail)repeat(9){i->Box(Modifier.size(3.dp).clip(CircleShape)
   .background(Color.White.copy(alpha=0.42f-0.04f*i)))}}}
/** Ringing focus card: label/time, attention pulse, Stop and
 * Snooze capsules where the source app exposes them. */
@Composable private fun RingingContent(s:IslandState.Ringing,
 interactive:Boolean){
 val orange=Color(0xFFFF9F0A)
 val pulse=rememberInfiniteTransition(label="ringPulse")
 val p by pulse.animateFloat(1f,1.035f,
  infiniteRepeatable(tween(620,
   easing=CubicBezierEasing(0.37f,0f,0.63f,1f)),
   RepeatMode.Reverse),label="ringScale")
 Row(Modifier.fillMaxWidth().graphicsLayer{
   scaleX=p;scaleY=p},
  verticalAlignment=Alignment.CenterVertically){
  Box(Modifier.size(48.dp).clip(CircleShape)
   .background(orange.copy(alpha=0.22f)),
   contentAlignment=Alignment.Center){
   IosGlyph(IosIconKind.Bell,orange,Modifier.size(24.dp))}
  Spacer(Modifier.width(12.dp))
  Column(Modifier.weight(1f)){
   Text(s.label.ifBlank{if(s.alarm)"Alarm" else "Timer"},
    color=Color.White,fontSize=17.sp,
    fontWeight=FontWeight.SemiBold,maxLines=1,
    overflow=TextOverflow.Ellipsis)
   Text(s.timeText.ifBlank{
     if(s.alarm)"Alarm ringing" else "Timer finished"},
    color=orange,fontSize=15.sp,fontWeight=FontWeight.SemiBold,
    style=Tabular,maxLines=1,softWrap=false)}
  run{val pi=s.snoozeAction
   Box(Modifier.clip(RoundedCornerShape(50))
    .background(Color.White.copy(alpha=0.18f))
    .pressClickable(enabled=interactive){
     try{(pi?:s.openIntent)?.send()}catch(e:Exception){}
     if(pi!=null)IslandStore.removeActivity(s.key)}
    .padding(horizontal=16.dp,vertical=10.dp)){
    Text(if(s.alarm)"Snooze" else "Repeat",color=Color.White,
     fontSize=15.sp,fontWeight=FontWeight.SemiBold,
     maxLines=1,softWrap=false)}
   Spacer(Modifier.width(10.dp))}
  Box(Modifier.clip(RoundedCornerShape(50))
   .background(Color(0xFFFF453A))
   .pressClickable(enabled=interactive){
    s.stopAction?.let{try{it.send()}catch(e:Exception){}}
    IslandStore.removeActivity(s.key)}
   .padding(horizontal=18.dp,vertical=10.dp)){
   Text("Stop",color=Color.White,fontSize=15.sp,
    fontWeight=FontWeight.SemiBold,maxLines=1,softWrap=false)}}}
/** Lockscreen padlock, redrawn to the reference: small glyph
 * (about 0.42 of pill height), left inside the wide black
 * pill, body wider than tall, thin shackle that lifts and
 * gaps on the right when open. */
@Composable private fun LockedContent(s:IslandState.Locked,
 holeGuardDp:Float,scaleF:Float=1f){
 val openF by animateFloatAsState(if(s.open)1f else 0f,
  spring(dampingRatio=0.88f,stiffness=260f),label="lockOpen")
 // Apple: padlock sits at the LEFT of the pill, camera
 // centred, right side empty -- never centred on the lens.
 Box(Modifier.fillMaxWidth().padding(start=16.dp),
  contentAlignment=Alignment.CenterStart){
  Canvas(Modifier.width((15f*scaleF).dp)
     .height((17f*scaleF).dp)){
    val w=size.width;val h=size.height
    val stroke=w*0.10f
    // Shackle: arc over the body; open lifts it and the
    // right leg stops short of the body, leaving the gap.
    val lift=openF*h*0.14f
    val shackleTop=h*0.06f-lift
    val shackleH=h*0.52f
    drawArc(Color.White,180f,180f,false,
     Offset(w*0.24f,shackleTop),Size(w*0.52f,shackleH),
     style=Stroke(stroke,cap=StrokeCap.Round))
    drawLine(Color.White,Offset(w*0.24f,shackleTop+shackleH/2f),
     Offset(w*0.24f,h*0.52f),stroke,StrokeCap.Round)
    val rightBottom=h*0.52f-openF*h*0.20f
    drawLine(Color.White,Offset(w*0.76f,shackleTop+shackleH/2f),
     Offset(w*0.76f,rightBottom),stroke,StrokeCap.Round)
    // Body: rounded rect, wider than tall, solid white.
    drawRoundRect(Color.White,Offset(w*0.08f,h*0.48f),
     Size(w*0.84f,h*0.46f),CornerRadius(w*0.16f,w*0.16f))}}}
/** Timer picker: orange ruler, fixed centre marker, edge
 * fade, start capsule. Scrubbing is 1:1 with the finger on
 * a continuous value (no step jumps, no absurd durations:
 * 1 minute to 2 hours). Release keeps the finger's velocity:
 * the ruler coasts with exponential decay, ticking a haptic
 * per minute it crosses, then springs onto the nearest
 * minute -- the same tick while scrubbing, coasting and
 * snapping, so the three phases feel like one motion. */
@Composable private fun TimerPickerContent(s:IslandState.TimerPicker){
 val ctx=LocalContext.current;val hapCtx=LocalContext.current
 fun hap(k:IsleHaptics.Kind){IsleHaptics.play(hapCtx,k)}
 // Continuous minutes; the displayed value is its rounding.
 val minutes=remember(s.seconds){
  Animatable((s.seconds/60f).coerceIn(1f,120f))}
 val scope=rememberCoroutineScope()
 var lastTick by remember{
  mutableIntStateOf(minutes.value.roundToInt())}
 var flingJob by remember{mutableStateOf<Job?>(null)}
 val tracker=remember{VelocityTracker()}
 var lastDragMs by remember{mutableLongStateOf(0L)}
 val shownSeconds=(minutes.value.roundToInt()*60)
  .coerceIn(60,7200)
 fun tickCheck(v:Float){
  val m=v.roundToInt().coerceIn(1,120)
  if(m!=lastTick){lastTick=m;hap(IsleHaptics.Kind.SCRUB)}}
 // Settle onto the nearest minute on the shell spring,
 // ticking if the snap itself crosses a minute boundary.
 suspend fun snap(){
  minutes.animateTo(
   minutes.value.roundToInt().toFloat().coerceIn(1f,120f),
   spring(dampingRatio=0.90f,stiffness=340f)){tickCheck(value)}}
 fun fling(velocityMinPerSec:Float){
  flingJob?.cancel()
  flingJob=scope.launch{
   var v=velocityMinPerSec.coerceIn(-90f,90f)
   // Coast only while the decay still carries real speed;
   // below that the snap spring owns the settle. A slow
   // release therefore snaps at once, a hard flick travels
   // v/2.4 minutes before the spring takes over.
   if(abs(v)>3f){
    var lastFrame=withFrameMillis{it}
    while(abs(v)>2.5f){
     val frame=withFrameMillis{it}
     val dt=((frame-lastFrame)/1000f).coerceIn(0f,0.05f)
     lastFrame=frame
     if(dt<=0f)continue
     val next=(minutes.value+v*dt).coerceIn(1f,120f)
     minutes.snapTo(next);tickCheck(next)
     // Hard stop at either end of the ruler: no overshoot
     // past 1 minute / 2 hours, the snap is already home.
     if(next<=1f||next>=120f)break
     v*=exp(-2.4f*dt)}}
   snap()}}
 Column(Modifier.fillMaxWidth()){
  Box(Modifier.fillMaxWidth().height(54.dp)
   .pointerInput(Unit){detectHorizontalDragGestures(
     onDragStart={off->
       // Grabbing the ruler kills any coast/snap mid-flight.
       flingJob?.cancel()
       scope.launch{minutes.stop()}
       tracker.resetTracking()
       lastDragMs=android.os.SystemClock.uptimeMillis()
       tracker.addPosition(lastDragMs,off)},
     onHorizontalDrag={change,drag->
       change.consume()
       tracker.addPosition(change.uptimeMillis,change.position)
       lastDragMs=change.uptimeMillis
       val next=(minutes.value-drag/12.dp.toPx())
        .coerceIn(1f,120f)
       tickCheck(next)
       scope.launch{minutes.snapTo(next)}},
     onDragEnd={
       // A finger that paused before lifting has no fling,
       // however fast it was moving before the pause.
       val stale=android.os.SystemClock.uptimeMillis()-
        lastDragMs>80L
       val pxPerSec=if(stale)0f
        else tracker.calculateVelocity().x
       // Dragging left raises the value, so the sign flips
       // into minutes per second at 12dp per minute.
       fling(-pxPerSec/12.dp.toPx())},
     onDragCancel={
       flingJob?.cancel()
       flingJob=scope.launch{snap()}})}){
   Canvas(Modifier.fillMaxSize()){
    val cx=size.width/2f;val spacing=12.dp.toPx()
    val value=minutes.value
    val first=(value-40).toInt().coerceAtLeast(0)
    for(minute in first..(value+40).toInt()+1){
     if(minute<1||minute>120)continue
     val x=cx+(minute-value)*spacing
     if(x<0||x>size.width)continue
     val major=minute%5==0
     val edge=(1f-abs(x-cx)/(size.width/2f)).coerceIn(0f,1f)
     val a=0.12f+0.88f*edge*edge
     drawLine(Color(0xFFFF9F0A).copy(alpha=a),
      Offset(x,size.height*0.10f),
      Offset(x,size.height*if(major)0.58f else 0.40f),
      if(major)2.4.dp.toPx() else 1.4.dp.toPx(),
      StrokeCap.Round)
     if(major&&minute%15==0){
      val paint=android.graphics.Paint().apply{
       color=android.graphics.Color.argb(
        (a*160).toInt(),255,255,255)
       textSize=10.dp.toPx();textAlign=android.graphics.Paint.Align.CENTER
       isAntiAlias=true}
      drawContext.canvas.nativeCanvas.drawText(
       fmtRem(minute*60L),x,size.height*0.86f,paint)}}
    val tri=Path().apply{moveTo(cx-7.dp.toPx(),size.height)
     lineTo(cx+7.dp.toPx(),size.height)
     lineTo(cx,size.height-10.dp.toPx());close()}
    drawPath(tri,Color.White)}}
  Spacer(Modifier.height(8.dp))
  Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
   Box(Modifier.clip(RoundedCornerShape(50)).background(Color(0xFFFF9F0A))
    .pressClickable(){
      hap(IsleHaptics.Kind.SUCCESS)
      try{ctx.startActivity(Intent(AlarmClock.ACTION_SET_TIMER)
        .putExtra(AlarmClock.EXTRA_LENGTH,shownSeconds)
        .putExtra(AlarmClock.EXTRA_SKIP_UI,true)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}catch(e:Exception){}
      IslandStore.dismissTransient()}
    .padding(horizontal=18.dp,vertical=12.dp)){
    Text("Start Timer",color=Color.White,fontSize=15.sp,fontWeight=FontWeight.SemiBold)}
   Spacer(Modifier.weight(1f))
   Text(fmtRem(shownSeconds.toLong()),color=Color(0xFFFF9F0A),
    fontSize=34.sp,fontWeight=FontWeight.SemiBold,style=Tabular)}}}
/** All active cards stack (pull down on expanded). Tap a
 * card to focus it expanded; swipe a card sideways to end
 * that task -- destructive ends (timer cancel, recording
 * stop) arm a confirm row first, the rest end at once. */
@Composable private fun StackContent(activities:List<IslandState>){
 val ctx=LocalContext.current
 val hapCtx=LocalContext.current
 fun hap(k:IsleHaptics.Kind){IsleHaptics.play(hapCtx,k)}
 fun endTask(a:IslandState){
  hap(IsleHaptics.Kind.END)
  when(a){
   is IslandState.Timer->a.cancelAction?.let{
    try{it.send()}catch(e:Exception){}}
   is IslandState.Media->MediaControls.stop()
   is IslandState.Recording->a.stopAction?.let{
    try{it.send()}catch(e:Exception){}}
   is IslandState.Call->a.decline?.let{
    try{it.send()}catch(e:Exception){}}
   is IslandState.Live->a.actions.firstOrNull{
    it.first.contains("stop",true)||
     it.first.contains("end",true)||
     it.first.contains("cancel",true)}?.second?.let{
     try{it.send()}catch(e:Exception){}}
   is IslandState.Alert->if(a.kind=="flashlight")
    DeviceActions.torch(ctx)
   else->Unit}
  IslandStore.endActivity(a.key)
  if(IslandStore.allActivities.value.isEmpty())
   IslandStore.stackShown.value=false}
 fun destructive(a:IslandState)=a is IslandState.Timer||
  a is IslandState.Recording||
  (a is IslandState.Live&&a.actions.any{
   it.first.contains("stop",true)})
 Column(Modifier.fillMaxWidth(),
  verticalArrangement=Arrangement.spacedBy(8.dp)){
  activities.take(4).forEach{a->key(a.key){
   val offsetAnim=remember{Animatable(0f)}
   val cardScope=rememberCoroutineScope()
   var armed by remember{mutableStateOf(false)}
   Box(Modifier.fillMaxWidth().height(76.dp)){
    // End zone revealed behind the sliding card.
    Box(Modifier.fillMaxSize().graphicsLayer{alpha=if(offsetAnim.value<-1f)1f else 0f}.clip(RoundedCornerShape(24.dp)).background(Color(0xFFFF453A)),
     contentAlignment=Alignment.CenterEnd){
     Text("End",color=Color.White,fontSize=15.sp,
      fontWeight=FontWeight.SemiBold,
      modifier=Modifier.padding(end=20.dp))}
    Row(Modifier.fillMaxSize()
     .offset{IntOffset(offsetAnim.value.roundToInt(),0)}
     .clip(RoundedCornerShape(24.dp))
     .background(Color.Black)
     .border(0.5.dp,Color.White.copy(alpha=0.18f),RoundedCornerShape(24.dp))
     .pointerInput(a.key){detectHorizontalDragGestures(
       onHorizontalDrag={change,drag->
        change.consume()
        val next=(offsetAnim.value+drag)
         .coerceIn(-220.dp.toPx(),0f)
        cardScope.launch{offsetAnim.snapTo(next)}},
       onDragEnd={
        if(offsetAnim.value<-96.dp.toPx()){
         if(destructive(a)){armed=true
          cardScope.launch{offsetAnim.animateTo(0f,
           spring(dampingRatio=0.85f,stiffness=240f))}}
         else endTask(a)}
        else cardScope.launch{offsetAnim.animateTo(0f,
         spring(dampingRatio=0.85f,stiffness=240f))}},
       onDragCancel={cardScope.launch{offsetAnim.animateTo(0f,
        spring(dampingRatio=0.85f,stiffness=240f))}})}
     .pressClickable(){
       if(!armed){IslandStore.stackShown.value=false
        IslandStore.focusActivity(a.key)
        IslandStore.expanded.value=true}}
     .padding(horizontal=16.dp),
     verticalAlignment=Alignment.CenterVertically){
     if(a is IslandState.Media)TrackArt(a,40.dp) else MinimalGlyph(a,40.dp);Spacer(Modifier.width(14.dp))
     if(armed){
      Column(Modifier.weight(1f)){
       Text("End this task?",color=Color.White,fontSize=16.sp,
        fontWeight=FontWeight.SemiBold)
       Text("Swipe again or tap End to confirm",
        color=Color.White.copy(alpha=0.6f),fontSize=13.sp)}
      GlassButton("Keep",true){armed=false}
      Spacer(Modifier.width(8.dp))
      Box(Modifier.clip(RoundedCornerShape(50))
       .background(Color(0xFFFF453A))
       .pressClickable(){endTask(a)}
       .padding(horizontal=16.dp,vertical=8.dp)){
       Text("End",color=Color.White,fontSize=14.sp,
        fontWeight=FontWeight.SemiBold)}}
     else{
      Column(Modifier.weight(1f)){
       Text(when(a){is IslandState.Media->
          a.title.ifBlank{"Now Playing"}
         is IslandState.Timer->a.label
         is IslandState.Live->a.title
         is IslandState.Call->a.name.ifBlank{"Call"}
         is IslandState.Recording->
          if(a.voice)"Voice Recording" else "Screen Recording"
         is IslandState.Alert->a.label
         else->a.key},color=Color.White,fontSize=16.sp,
        fontWeight=FontWeight.SemiBold,maxLines=1,
        overflow=TextOverflow.Ellipsis)
       when(a){
        is IslandState.Timer->TimerText(a,13.sp)
        is IslandState.Recording->
         if(a.countdown>0)Text("Starting in ${a.countdown}",
          color=Color.White.copy(alpha=0.6f),fontSize=13.sp)
         else ElapsedClock(a.startedAtMs,
          Color(0xFFFF453A),13.sp)
        is IslandState.Media->Text(
         a.artist.ifBlank{if(a.playing)"Playing" else "Paused"},
         color=Color.White.copy(alpha=0.6f),fontSize=13.sp,
         maxLines=1,overflow=TextOverflow.Ellipsis)
        is IslandState.Live->if(a.subText.equals("Stopwatch",true)&&a.startedAtMs>0)ElapsedText(a.startedAtMs) else Text(a.text,
         color=Color.White.copy(alpha=0.6f),fontSize=13.sp,
         maxLines=1,overflow=TextOverflow.Ellipsis)
        else->Text("",fontSize=13.sp)}}
      Text("\u203a",color=Color.White.copy(alpha=0.85f),
       fontSize=22.sp,fontWeight=FontWeight.SemiBold)}}}}}
  if(activities.size>4)Box(Modifier.fillMaxWidth().height(22.dp),
   contentAlignment=Alignment.Center){
   Text("+${activities.size-4} more",
    color=Color.White.copy(alpha=0.55f),fontSize=13.sp,
    fontWeight=FontWeight.SemiBold)}}}
/** Mic-level wave: bars track the live RMS from the recognizer. */
@Composable private fun LevelWave(level:Float){
 val anim by animateFloatAsState(level.coerceIn(0.05f,1f),
  spring(dampingRatio=0.75f,stiffness=320f),label="level")
 // Fixed-height row: bar heights animate inside it, so the
 // column above/below never shifts with the mic level.
 Row(Modifier.height(24.dp),
  horizontalArrangement=Arrangement.spacedBy(3.dp),
  verticalAlignment=Alignment.CenterVertically){
  listOf(0.45f,0.8f,1f,0.7f,0.4f).forEach{f->
   Box(Modifier.width(3.5.dp).height((4f+20f*anim*f).dp)
    .clip(RoundedCornerShape(2.dp)).background(Color(0xFF30D158)))}}}
/** Apple charging leading slot: green bolt + battery outline
 * whose green fill is the actual charge level. Drawn, no emoji,
 * no font glyph. Static -- zero redraws while it peeks. */
@Composable private fun ChargingGlyph(pct:Int){
 val green=Color(0xFF30D158)
 val fillFrac=animateFloatAsState(pct.coerceIn(0,100)/100f,
  spring(dampingRatio=0.92f,stiffness=170f),label="chargeFill")
 Canvas(Modifier.width(34.dp).height(18.dp)){
  val w=size.width;val h=size.height
  // Battery only, no bolt: green outline + fill + nub.
  val bx=w*0.02f;val bw=w*0.86f;val by=h*0.18f;val bh=h*0.64f
  drawRoundRect(green.copy(alpha=0.55f),Offset(bx,by),
   androidx.compose.ui.geometry.Size(bw,bh),
   androidx.compose.ui.geometry.CornerRadius(bh*0.32f,bh*0.32f),
   style=androidx.compose.ui.graphics.drawscope.Stroke(width=h*0.09f))
  drawRoundRect(green.copy(alpha=0.55f),
   Offset(bx+bw+w*0.02f,h*0.38f),
   androidx.compose.ui.geometry.Size(w*0.035f,h*0.24f),
   androidx.compose.ui.geometry.CornerRadius(h*0.06f,h*0.06f))
  val fill=fillFrac.value.coerceIn(0f,1f)*(bw-h*0.22f)
  if(fill>0f)drawRoundRect(green,Offset(bx+h*0.11f,by+h*0.11f),
   androidx.compose.ui.geometry.Size(fill,bh-h*0.22f),
   androidx.compose.ui.geometry.CornerRadius(bh*0.22f,bh*0.22f))}}

/** Navigation Live Activity (Maps/Waze/...). The data slice
 * decomposes the notification into heading/eta/distance/
 * routeProgress; detection also accepts a nav package so a post
 * that arrives without the decomposition still renders as nav
 * (parsed from title/text below) instead of falling back to the
 * generic renderer that showed route progress as "1%" or
 * truncated "Arrive 7:53 pm" to "Arrivâ€¦" in the trailing slot. */
private fun isNavLive(s:IslandState.Live):Boolean=
 s.headingText.isNotBlank()||s.etaText.isNotBlank()||
 s.routeProgress>=0||s.pkg.contains("maps",true)||
 s.pkg.contains("waze",true)||s.pkg.contains("navigation",true)
private val NavLeadDistanceRe=Regex(
 """^\s*(\d+(?:[.,]\d+)?\s*(?:km|mi|m|ft|yd))\s*[·•\-–:]\s*(.+)$""")
private val NavEtaClockRe=Regex(
 """(?i)\b(?:arriv\w*|eta)\b[^0-9]{0,12}(\d{1,2}:\d{2}\s*(?:am|pm)?)""")
private val NavClockRe=Regex("""\b(\d{1,2}:\d{2}\s*(?:am|pm))\b""",
 RegexOption.IGNORE_CASE)
private val NavDurationRe=Regex(
 """(?i)\b(?:(\d+)\s*h(?:rs?|ours?)?\s*)?(\d+)\s*min\b|\b(\d+)\s*h(?:rs?|ours?)\b""")
private val NavHeadingRe=Regex(
 """(?i)\bhead(?:ing)?\s+(north[-\s]?east|north[-\s]?west|south[-\s]?east|south[-\s]?west|north|south|east|west)\b""")
private class NavInfo(val instruction:String,val eta:String,
 val etaLabel:String,val distance:String,val remaining:String,
 val heading:String,val directionDeg:Float)
/** Arrow rotation for a manoeuvre: 0 = straight/head, -90 = left,
 * 90 = right, diagonals for slight/sharp, 180 = U-turn. */
private fun navDirection(instruction:String):Float{
 val t=instruction.lowercase()
 return when{
  t.contains("u-turn")||t.contains("uturn")||t.contains("u turn")->180f
  t.contains("roundabout")->45f
  (t.contains("slight")||t.contains("bear")||t.contains("keep"))&&
   t.contains("left")->-45f
  (t.contains("slight")||t.contains("bear")||t.contains("keep"))&&
   t.contains("right")->45f
  t.contains("sharp")&&t.contains("left")->-135f
  t.contains("sharp")&&t.contains("right")->135f
  t.contains("left")->-90f
  t.contains("right")->90f
  t.contains("merge")||t.contains("exit")||t.contains("ramp")->45f
  else->0f}}
private fun parseNavEta(vararg sources:String):String{
 for(src in sources){
  if(src.isBlank())continue
  NavEtaClockRe.find(src)?.let{return it.groupValues[1].trim()}
  NavClockRe.find(src)?.let{return it.groupValues[1].trim()}
  NavDurationRe.find(src)?.let{m->
   val h=m.groupValues[1].toIntOrNull()?:m.groupValues[3].toIntOrNull()?:0
   val min=m.groupValues[2].toIntOrNull()?:0
   return if(h>0)"${h}h${min}m" else "${min} min"}}
 return ""}
private fun navInfo(s:IslandState.Live):NavInfo{
 val lead=NavLeadDistanceRe.find(s.title)
 val rawInstruction=s.headingText.ifBlank{
  lead?.groupValues?.get(2)?.trim()?:s.title}
 val instructionRaw=when{
  rawInstruction.matches(Regex("""\d+(?:[.,]\d+)?\s*(?:km|mi|m|ft|yd)"""))->s.subText.ifBlank{s.text}
  rawInstruction.isBlank()||rawInstruction.equals("Navigation",true)->s.subText.ifBlank{s.text}.ifBlank{rawInstruction}
  else->rawInstruction
 }
 val summary=Regex("(?i)^\\d+\\s*min\\s*[·•-]\\s*\\d+(?:[.,]\\d+)?\\s*(?:km|mi|m).*").matches(instructionRaw)
 val instruction=if(summary)listOf(s.text,s.subText).firstOrNull{Regex("(?i)\\b(head|turn|continue|merge|exit|keep|bear|roundabout)\\b").containsMatchIn(it)}?:"Directions" else instructionRaw.ifBlank{"Directions"}
 val distance=s.distanceText.ifBlank{
  lead?.groupValues?.get(1)?.trim().orEmpty()}
 val eta=s.etaText.ifBlank{
  parseNavEta(s.subText,s.text,s.title).ifBlank{
   // Listener puts the slot ETA (or distance) in text; a short
   // text that is neither instruction nor distance is the ETA.
   if(s.text.isNotBlank()&&s.text!=instruction&&
    s.text!=distance&&s.text.length<=10&&
    !s.text.contains("arriv",true))s.text else ""}}
 val etaLabel=s.etaLabel.ifBlank{
  if(eta.contains(':'))"Arrive $eta" else eta}
 val heading=NavHeadingRe.find(instruction)?.groupValues?.get(1)
  ?.lowercase()?.replace("-","")?.replace(" ","")
  ?.let{when(it){"north"->"N";"south"->"S";"east"->"E";"west"->"W"
   "northeast"->"NE";"northwest"->"NW";"southeast"->"SE"
   "southwest"->"SW";else->""}}.orEmpty()
 return NavInfo(instruction,eta,etaLabel,distance,
  s.remainingText,heading,navDirection(instruction))}
/** Drawn manoeuvre arrow (no emoji/font glyph), rotated to the
 * turn. Static shape: zero redraw while it sits in the slot. */
@Composable private fun NavArrow(deg:Float,color:Color,modifier:Modifier){
 Canvas(modifier){
  val cx=size.width/2f;val cy=size.height/2f
  val r=minOf(size.width,size.height)/2f
  val rad=deg*0.017453292f;val c=cos(rad);val sn=sin(rad)
  // Rounded manoeuvre arrow: slim shaft + chevron head, round
  // caps/joins (Apple glyph), rotated to the turn direction.
  fun pt(x:Float,y:Float)=Offset(cx+(x*c-y*sn)*r,cy+(x*sn+y*c)*r)
  val sw=r*0.34f
  drawLine(color,pt(0f,0.88f),pt(0f,-0.62f),sw,StrokeCap.Round)
  val head=Path().apply{moveTo(pt(-0.52f,-0.08f).x,pt(-0.52f,-0.08f).y)
   lineTo(pt(0f,-0.88f).x,pt(0f,-0.88f).y)
   lineTo(pt(0.52f,-0.08f).x,pt(0.52f,-0.08f).y)}
  drawPath(head,color,style=Stroke(sw,cap=StrokeCap.Round,join=StrokeJoin.Round))}}
/** Compact nav: manoeuvre arrow + distance-to-turn (or compass
 * heading) leading, ETA trailing. Never route progress, never a
 * truncated raw string: both tokens are slot-sized and set
 * softWrap=false so they cannot ellipsise mid-word. */
@Composable private fun LiveCompact(s:IslandState.Live,holeGuardDp:Float,minimalPresent:Boolean=false,scaleF:Float=1f){
 if(!isNavLive(s)){
  val isStopwatch=s.subText.equals("Stopwatch",true)&&s.startedAtMs>0L
  HoleSlots(holeGuardDp,{if(isStopwatch)StopwatchGlyph((24f*scaleF).dp) else AppIcon(s.pkg,(24f*scaleF).dp)},
   {if(isStopwatch)ElapsedText(s.startedAtMs,13.sp)
    else Text(if(s.progress in 1..100)"${s.progress}%"
     else s.text.ifBlank{s.title},
     color=Color(0xFF30D158),fontSize=(15f*scaleF).sp,style=Tabular,
     fontWeight=FontWeight.SemiBold,maxLines=1,
     overflow=TextOverflow.Ellipsis)})
  return}
 // Maps compact: direction only. One manoeuvre arrow in a ring
 // leading, nothing trailing -- no ETA/distance text to cut off.
 val nav=navInfo(s)
 HoleSlots(holeGuardDp,
  {NavArrow(nav.directionDeg,Color(0xFF64D2FF),
     Modifier.size((24f*scaleF).dp))},
  {val tok=listOf(nav.distance,nav.remaining).firstOrNull{it.isNotBlank()&&it.length<=12}.orEmpty()
   if(tok.isNotBlank())Text(tok,color=Color.White,
    fontSize=(14f*scaleF).sp,style=Tabular,
    fontWeight=FontWeight.SemiBold,maxLines=1,softWrap=false)})}
/** Expanded nav is a tight instruction card: manoeuvre + ETA on
 * the hole row, instruction below the lens, remaining distance,
 * route-progress bar. No mini-map placeholder, no empty black
 * slab (128dp, sized in sizeFor). Generic Live keeps its card. */
@Composable private fun LiveExpanded(s:IslandState.Live,holeGuardDp:Float){
 if(!isNavLive(s)){
  val isSw=s.subText.equals("Stopwatch",true)&&s.startedAtMs>0
  Row(Modifier.fillMaxWidth().fillMaxHeight(),verticalAlignment=Alignment.CenterVertically){
  Column(Modifier.weight(1f)){
   if(!isSw)HoleSlots(holeGuardDp,{AppIcon(s.pkg)},
    {if(s.progress>=0)Text("${s.progress}%",
      color=Color(0xFF30D158),fontSize=15.sp,
      fontWeight=FontWeight.SemiBold,style=Tabular)})
   if(!isSw)Spacer(Modifier.height(8.dp))
   Text(s.title,color=Color.White,fontSize=16.sp,
    fontWeight=FontWeight.SemiBold,maxLines=1,
    overflow=TextOverflow.Ellipsis)
   if(isSw)ElapsedText(s.startedAtMs,30.sp)
   else if(s.text.isNotBlank())Text(s.text,
    color=Color.White.copy(alpha=0.6f),fontSize=13.sp,maxLines=2,
    overflow=TextOverflow.Ellipsis)
   if(s.progress>=0){Spacer(Modifier.height(10.dp))
    ProgressBar(s.progress)}}
  if(isSw){Spacer(Modifier.width(14.dp));StopwatchGlyph(36.dp)}}
  return}
 val nav=navInfo(s)
 val ctx=LocalContext.current
 Column(Modifier.fillMaxWidth()){
  Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
   NavArrow(nav.directionDeg,Color.White,Modifier.size(54.dp))
   Spacer(Modifier.width(14.dp))
   Column(Modifier.weight(1f)){
    Text(nav.instruction,color=Color.White,fontSize=27.sp,
     lineHeight=31.sp,fontWeight=FontWeight.Bold,maxLines=2,
     overflow=TextOverflow.Ellipsis)
    val sub=listOf(nav.distance,nav.etaLabel)
     .filter{it.isNotBlank()}.distinct().joinToString(" \u00b7 ")
    if(sub.isNotBlank())Text(sub,color=Color.White.copy(alpha=0.62f),
     fontSize=14.sp,style=Tabular,maxLines=1,softWrap=false)}}
  Spacer(Modifier.height(14.dp))
  Box(Modifier.fillMaxWidth().height(46.dp)
   .clip(RoundedCornerShape(23.dp))
   .background(Color(0xFF3A0A0A))
   .pressClickable(){
    val end=s.actions.firstOrNull{it.first.contains("exit",true)||it.first.contains("end",true)||it.first.contains("stop",true)}
    try{(end?.second?:s.openIntent)?.send()}catch(_:Exception){}},
   contentAlignment=Alignment.Center){
   Text("End Route",color=Color(0xFFFF453A),fontSize=17.sp,
    fontWeight=FontWeight.SemiBold)}}}
@Composable private fun ProgressBar(progress:Int){
 Box(Modifier.fillMaxWidth().height(3.5.dp)
  .clip(RoundedCornerShape(2.dp))
  .background(Color.White.copy(alpha=0.22f))){
  if(progress>0)Box(Modifier.fillMaxWidth(progress/100f)
   .height(3.5.dp).clip(RoundedCornerShape(2.dp))
   .background(Color(0xFF0A84FF)))}}
@Composable private fun MinimalGlyph(s:IslandState,diameter:Dp=37.dp){when(s){
 is IslandState.Recording->Box(Modifier.size(13.dp).clip(CircleShape).background(Color(0xFFFF453A)))
 is IslandState.Locked->LockedContent(s,31f)
 is IslandState.Media->TrackArt(s,diameter,circle=true)
 // Glyphs sit smaller than the disc that carries them, scaled
 // from the disc diameter so a calibration change cannot push
 // them into the hairline.
 is IslandState.Timer->TimerClockIcon(s,diameter*0.62f)
 is IslandState.Call->IosGlyph(IosIconKind.Phone,Color(0xFF30D158),
  Modifier.size(diameter*0.42f))
 is IslandState.Live->if(isNavLive(s))
  NavArrow(navDirection(s.headingText.ifBlank{s.title}),
   Color(0xFF30D158),Modifier.size(diameter*0.5f))
  else if(s.subText.equals("Stopwatch",true))StopwatchGlyph(diameter*0.72f) else AppIcon(s.pkg,diameter*0.78f)
 else->Text("\u2022",color=Color.White,fontSize=14.sp)}}
@Composable private fun CallButton(kind:IosIconKind,bg:Color,interactive:Boolean,rotation:Float=0f,onClick:()->Unit){
 val hapCtx=LocalContext.current
 fun hap(k:IsleHaptics.Kind){IsleHaptics.play(hapCtx,k)}
 Box(Modifier.size(48.dp).pressClickable(enabled=interactive,
   scaleTo=0.90f){hap(IsleHaptics.Kind.TAP);onClick()}
  .clip(CircleShape).background(bg),
  contentAlignment=Alignment.Center){IosGlyph(kind,Color.White,Modifier.size(24.dp).graphicsLayer{rotationZ=rotation})}}
@Composable private fun StopwatchGlyph(size:Dp=24.dp){Canvas(Modifier.size(size)){val w=this.size.width;val h=this.size.height;val c=Color(0xFFFF9F0A);drawLine(c,Offset(w*0.38f,h*0.08f),Offset(w*0.62f,h*0.08f),w*0.09f,StrokeCap.Round);drawLine(c,Offset(w*0.5f,h*0.08f),Offset(w*0.5f,h*0.22f),w*0.09f,StrokeCap.Round);drawCircle(c,w*0.34f,Offset(w*0.5f,h*0.58f),style=Stroke(w*0.09f));drawLine(c,Offset(w*0.5f,h*0.58f),Offset(w*0.5f,h*0.36f),w*0.08f,StrokeCap.Round);drawCircle(c,w*0.05f,Offset(w*0.5f,h*0.58f))}}
@Composable private fun ElapsedText(startMs:Long,size:TextUnit=15.sp){
 var now by remember{mutableLongStateOf(System.currentTimeMillis())}
 LaunchedEffect(startMs){while(true){
  delay(1000L-(System.currentTimeMillis()%1000L)+1L)
  now=System.currentTimeMillis()}}
 val sec=((now-startMs)/1000).coerceAtLeast(0)
 Text(String.format("%d:%02d",sec/60,sec%60),color=Color(0xFF30D158),
  fontSize=size,fontWeight=FontWeight.SemiBold,style=Tabular,maxLines=1,softWrap=false)}
/** Apple expanded Now Playing (371x196): 56dp artwork with
 * title/artist beside it and the waveform trailing, scrubber with
 * elapsed/remaining under its ends, centred transport controls.
 * The 6dp top spacer drops the title line below the camera hole's
 * bottom edge, so long titles ellipsise without crossing the lens. */
@Composable private fun MediaExpanded(s:IslandState.Media,interactive:Boolean,holeGuardDp:Float=31f,
 hideShared:Boolean=false){
 var tick by remember(s.title,s.positionMs){mutableLongStateOf(0L)}
 LaunchedEffect(s.title,s.playing,s.positionMs){tick=0L
  // Wall-clock elapsed, not a counted second per loop pass:
  // loop overshoot used to accumulate and the scrubber drifted
  // behind the real position, then jumped on the next post.
  val startMs=System.currentTimeMillis()
  while(s.playing){delay(500)
   tick=System.currentTimeMillis()-startMs}}
 val dur=s.durationMs
 var scrub by remember(s.title){mutableStateOf<Float?>(null)}
 val pos=if(scrub!=null&&dur>0)(dur*scrub!!).toLong()
  else (s.positionMs+tick).coerceAtLeast(0)
 // Exact-slotted header: 56dp art at (18,16) and 18dp waveform
 // at (expandedW-41,35), matching SharedMediaGlide's expanded
 // endpoint so the shared elements land without a size/position
 // jump. Total height 156dp fits inside 196 - 2*16 = 164dp,
 // so nothing is clipped by the shell.
 Column(Modifier.fillMaxWidth()){
  Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
   if(hideShared)Spacer(Modifier.size(56.dp)) else TrackArt(s,56.dp)
   Spacer(Modifier.width(14.dp))
   Box(Modifier.weight(1f)){TrackText(s.title,s.artist)}
   Spacer(Modifier.width(12.dp))
   if(hideShared)Spacer(Modifier.width(18.dp).height(18.dp))
   else Wave(s.playing,18.dp)}
  Spacer(Modifier.height(10.dp))
  var barW by remember{mutableFloatStateOf(1f)}
  Box(Modifier.fillMaxWidth().height(16.dp)
   .onSizeChanged{barW=it.width.toFloat().coerceAtLeast(1f)}
   .pointerInput(interactive,dur){if(interactive&&dur>0){
    detectTapGestures{off:Offset->
     MediaControls.seekTo((dur*(off.x/barW).coerceIn(0f,1f)).toLong())}}}
   .pointerInput(interactive,dur){if(interactive&&dur>0){
    detectHorizontalDragGestures(
     onDragStart={off->scrub=(off.x/barW).coerceIn(0f,1f)},
     onHorizontalDrag={change,_->
      scrub=(change.position.x/barW).coerceIn(0f,1f)},
     onDragEnd={scrub?.let{MediaControls.seekTo((dur*it).toLong())};scrub=null},
     onDragCancel={scrub=null})}},
   contentAlignment=Alignment.CenterStart){
   Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp))
    .background(Color.White.copy(alpha=0.30f)))
   val frac=if(dur>0)(pos.toFloat()/dur).coerceIn(0f,1f) else 0f
   if(frac>0f)Box(Modifier.fillMaxWidth(frac).height(5.dp)
    .clip(RoundedCornerShape(3.dp)).background(Color.White))}
  Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
   Text(fmtMs(pos),color=Color.White.copy(alpha=0.6f),fontSize=12.sp,style=Tabular)
   Text(if(dur>0)"-"+fmtMs((dur-pos).coerceAtLeast(0)) else "",
    color=Color.White.copy(alpha=0.6f),fontSize=12.sp,style=Tabular)}
  Spacer(Modifier.height(4.dp))
  val ctx=LocalContext.current
  Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
   Row(verticalAlignment=Alignment.CenterVertically){
    ControlButton(IosIconKind.Prev,26.dp,48.dp,interactive){MediaControls.prev()}
    Spacer(Modifier.width(28.dp))
    ControlButton(if(s.playing)IosIconKind.Pause else IosIconKind.Play,
     34.dp,56.dp,interactive){MediaControls.playPause()}
    Spacer(Modifier.width(28.dp))
    ControlButton(IosIconKind.Next,26.dp,48.dp,interactive){MediaControls.next()}}
   // Output picker at the trailing edge of the transport row.
   Box(Modifier.align(Alignment.CenterEnd).size(48.dp).clip(CircleShape)
    .pressClickable(enabled=interactive){
     try{ctx.startActivity(Intent("android.settings.panel.action.MEDIA_OUTPUT")
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}
     catch(e:Exception){try{
      val launch=ctx.packageManager.getLaunchIntentForPackage(s.pkg)
      if(launch!=null)ctx.startActivity(
       launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}
      catch(e2:Exception){}}},
    contentAlignment=Alignment.Center){OutputGlyph()}}}}
private fun fmtMs(ms:Long):String{val sec=ms/1000
 return if(sec>=3600)String.format("%d:%02d:%02d",sec/3600,sec%3600/60,sec%60)
 else String.format("%d:%02d",sec/60,sec%60)}
/** Drawn SF transport glyph, white on black, with Apple's press
 * shrink. No emoji text, no circle background (Apple plain glyphs). */
@Composable private fun ControlButton(kind:IosIconKind,glyph:Dp,touch:Dp,
 interactive:Boolean,onClick:()->Unit){
 val hapCtx=LocalContext.current
 fun hap(k:IsleHaptics.Kind){IsleHaptics.play(hapCtx,k)}
 val interaction=remember{MutableInteractionSource()}
 val pressed by interaction.collectIsPressedAsState()
 val scale by animateFloatAsState(if(pressed)0.88f else 1f,
  spring(dampingRatio=MorphMotion.spring(MorphMotion.Phase.SMALL).damping,
   stiffness=MorphMotion.spring(MorphMotion.Phase.SMALL).stiffness),
  label="press")
 // Glyph changes (play <-> pause) blur-morph: the outgoing
 // glyph blurs/shrinks away while the incoming resolves,
 // never a hard swap. Same-kind renders are untouched.
 var shown by remember{mutableStateOf(kind)}
 var outgoing by remember{mutableStateOf<IosIconKind?>(null)}
 val p=remember{Animatable(1f)}
 val inBlur=remember{MorphBlurCache()}
 val outBlur=remember{MorphBlurCache()}
 LaunchedEffect(kind){if(kind!=shown){outgoing=shown;shown=kind
  p.snapTo(if(p.value>=0.99f)0f else (1f-p.value).coerceIn(0f,1f))
  val m=MorphMotion.spring(MorphMotion.Phase.SMALL)
  p.animateTo(1f,spring(dampingRatio=m.damping,stiffness=m.stiffness))
  outgoing=null}}
 Box(Modifier.size(touch).pressPhysics(interaction,0.90f,2.4f,
   if(interactive)IsleHaptics.Kind.SELECT else null).clip(CircleShape)
  .clickable(interactionSource=interaction,indication=null,
   enabled=interactive){hap(IsleHaptics.Kind.TAP);onClick()},
  contentAlignment=Alignment.Center){
  outgoing?.let{old->
   IosGlyph(old,Color.White,Modifier.size(glyph).graphicsLayer{
    val v=p.value.coerceIn(0f,1f)
    alpha=1f-v;val sc=scale*(1f-0.14f*v);scaleX=sc;scaleY=sc
    setBlur(outBlur,9f*v*v)})}
  IosGlyph(shown,Color.White,Modifier.size(glyph).graphicsLayer{
   val v=p.value.coerceIn(0f,1f)
   alpha=if(outgoing!=null)v else 1f
   val sc=scale*(if(outgoing!=null)0.86f+0.14f*v else 1f)
   scaleX=sc;scaleY=sc
   setBlur(inBlur,if(outgoing!=null)9f*(1f-v)*(1f-v) else 0f)})}}
@Composable private fun GlassButton(label:String,interactive:Boolean,onClick:()->Unit){
 // Apple expanded-island buttons: flat white-16% capsule, NO border
 // (the rim-brush outline was another visible boundary on black).
 val interaction=remember{MutableInteractionSource()};val pressed by interaction.collectIsPressedAsState();val scale by animateFloatAsState(if(pressed)0.92f else 1f,spring(dampingRatio=0.55f,stiffness=380f),label="glassPress")
 Box(Modifier.pressPhysics(interaction,0.92f,2.4f,
   if(interactive)IsleHaptics.Kind.SELECT else null)
  .graphicsLayer{scaleX=scale;scaleY=scale}.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha=0.16f))
  .clickable(interactionSource=interaction,indication=null,
   enabled=interactive,onClick=onClick).padding(horizontal=16.dp,vertical=8.dp)){
  Text(label,color=Color.White,fontSize=14.sp,fontWeight=FontWeight.SemiBold,
   maxLines=1,softWrap=false,overflow=TextOverflow.Ellipsis)}}
@Composable private fun TimerText(s:IslandState.Timer,size:TextUnit,
 forceOrange:Boolean=false){
 // Unknown end: never show a fabricated frozen zero; the word
 // fits the slot whole, a known end shows the real countdown.
 if((s.paused&&s.remainingMs<=0)||(!s.paused&&s.endsAtMs<=0)){
  Text("Timer",color=if(s.paused&&!forceOrange)
   Color.White.copy(alpha=0.6f) else Color(0xFFFF9F0A),
   fontSize=size,fontWeight=FontWeight.SemiBold,
   maxLines=1,softWrap=false);return}
 if(s.paused){val rem=TimerDisplay.floorSeconds(s.remainingMs)
  RollingDigits(fmtRem(rem),
   if(forceOrange)Color(0xFFFF9F0A) else Color.White.copy(alpha=0.6f),
   // Hour format is longer: shrink, never truncate or wrap.
   if(rem>=3600)size*0.8f else size)}
 else CountdownText(s.endsAtMs,size,forceOrange)}
private fun fmtRem(rem:Long):String=
 if(rem>=3600)String.format("%d:%02d:%02d",rem/3600,rem%3600/60,rem%60)
 else String.format("%d:%02d",rem/60,rem%60)
@Composable private fun CountdownText(endsAtMs:Long,size:TextUnit,
 forceOrange:Boolean=false){
 var now by remember{mutableLongStateOf(System.currentTimeMillis())}
 // Was the end still in the future when this countdown first
 // composed? If not, it is stale data: show the word, never a
 // frozen fabricated zero. One that reaches zero on screen
 // earned its zero.
 val sawFuture=remember(endsAtMs){endsAtMs>System.currentTimeMillis()}
 LaunchedEffect(endsAtMs){while(true){now=System.currentTimeMillis()
  val left=endsAtMs-now;if(left<=0)break
  delay(TimerDisplay.nextTickDelayMs(endsAtMs,now))}
  now=System.currentTimeMillis()}
 if(!sawFuture){
  Text("Timer",color=Color(0xFFFF9F0A),fontSize=size,
   fontWeight=FontWeight.SemiBold,maxLines=1,softWrap=false);return}
 // Floor, in step with the system chronometer.
 val rem=TimerDisplay.floorSeconds(endsAtMs-now)
 RollingDigits(fmtRem(rem),
  if(rem<=10)Color(0xFFFF453A) else Color(0xFFFF9F0A),
  if(rem>=3600)size*0.8f else size)}
/** Per-digit countdown transition: each digit lives in a fixed
 * tabular cell (no width jitter), keyed from the right so the
 * seconds cell keeps its identity as the length changes. A
 * changed digit rolls in from above with blur and scale on a
 * soft spring while the old one rolls out below; unchanged
 * digits do nothing. Blur exists only during the roll. */
@Composable private fun RollingDigits(text:String,color:Color,size:TextUnit){
 Row(verticalAlignment=Alignment.CenterVertically){
  text.forEachIndexed{i,ch->key(text.length-1-i){
   if(ch.isDigit())RollingDigit(ch,color,size)
   else Box(Modifier.width((size.value*when(ch){'%'->0.98f;':'->0.36f;'.'->0.32f;else->0.62f}).dp)
    .height((size.value*1.22f).dp),contentAlignment=Alignment.Center){
    Text(ch.toString(),color=color,fontSize=size,
     fontWeight=FontWeight.SemiBold,style=Tabular,lineHeight=size,
     maxLines=1,softWrap=false)}}}}}
@Composable private fun RollingDigit(ch:Char,color:Color,size:TextUnit){
 var shown by remember{mutableStateOf(ch)}
 var outgoing by remember{mutableStateOf<Char?>(null)}
 val p=remember{Animatable(1f)}
 val inBlur=remember{MorphBlurCache()}
 val outBlur=remember{MorphBlurCache()}
 LaunchedEffect(ch){if(ch!=shown){outgoing=shown;shown=ch
  // Interruptible: a digit that changes again mid-roll resumes
  // from the mirrored progress instead of snapping the old
  // digit back to fully opaque for one frame.
  p.snapTo(if(p.value>=0.99f)0f else (1f-p.value).coerceIn(0f,0.6f))
  // Dedicated fast spring (~160ms): the shared SMALL spring
  // took ~400ms, so a seconds digit was two overlapping
  // glyphs for nearly half of every second (digit ghost).
  p.animateTo(1f,spring(dampingRatio=0.9f,stiffness=1100f))
  outgoing=null}}
 val cellH=(size.value*1.34f).dp
 Box(Modifier.width((size.value*0.72f).dp).height(cellH)
  .clip(RectangleShape),contentAlignment=Alignment.Center){
  outgoing?.let{old->Text(old.toString(),color=color,fontSize=size,
   fontWeight=FontWeight.SemiBold,style=Tabular,lineHeight=size,
   maxLines=1,softWrap=false,modifier=Modifier.graphicsLayer{
    val v=p.value.coerceIn(0f,1f);val e=v*v*(3f-2f*v)
    // Outgoing fully gone by the midpoint: any later and the
    // pair reads as one smeared double digit.
    alpha=(0.35f*(1f-e*2f)).coerceAtLeast(0f)
    translationY=e*size.value*0.55f.dp.toPx()
    val sc=1f-0.12f*e;scaleX=sc;scaleY=sc
    setBlur(outBlur,0f)})}
  Text(shown.toString(),color=color,fontSize=size,
   fontWeight=FontWeight.SemiBold,style=Tabular,lineHeight=size,
   maxLines=1,softWrap=false,modifier=Modifier.graphicsLayer{
    val v=p.value.coerceIn(0f,1f);val e=v*v*(3f-2f*v)
    alpha=0.25f+0.75f*e
    translationY=-(1f-e)*size.value*0.55f.dp.toPx()
    val sc=0.88f+0.12f*e;scaleX=sc;scaleY=sc
    setBlur(inBlur,0f)})}}
/** Shared timer-ring total. The state carries no total, so the
 * total is the largest remaining seen for this timer, kept in
 * one place so the compact slot, the detached bubble and any
 * remount all draw the same fraction instead of each starting
 * at a full ring. A remaining time that jumps UP by more than
 * two seconds is a new (or extended) timer: the total resets
 * to it, so the ring starts full again. */
private object TimerRingTotal{
 private var key="";private var totalMs=0L;private var lastMs=-1L
 @Synchronized fun fraction(timerKey:String,remMs:Long):Float{
  if(timerKey!=key||lastMs<0L||remMs>lastMs+2000L){
   key=timerKey;totalMs=remMs}
  else if(remMs>totalMs)totalMs=remMs
  lastMs=remMs
  return if(totalMs>0L)(remMs.toFloat()/totalMs).coerceIn(0f,1f)
   else 0f}}
/** Dynamic timer ring: the arc is the remaining fraction of
 * the total (see [TimerRingTotal]) and the hand points at the
 * arc tip, both swept continuously from the wall clock in the
 * draw phase -- no per-second step, no tween lag behind the
 * real remaining time. Red for the last ten seconds. An
 * unknown end draws the plain track with the hand at twelve:
 * no fabricated fraction. */
@Composable private fun TimerClockIcon(s:IslandState.Timer,iconSize:Dp){
 val unknown=(s.paused&&s.remainingMs<=0)||(!s.paused&&s.endsAtMs<=0)
 val timerKey=s.pkg+"\u0000"+s.label
 fun remNow()=when{unknown->0L;s.paused->s.remainingMs
  else->(s.endsAtMs-System.currentTimeMillis()).coerceAtLeast(0L)}
 val fracAnim=remember(timerKey){Animatable(
  if(unknown)0f else TimerRingTotal.fraction(timerKey,remNow()))}
 var urgent by remember(timerKey){mutableStateOf(
  !unknown&&!s.paused&&remNow()<=10000L)}
 LaunchedEffect(s.endsAtMs,s.paused,s.remainingMs){
  if(unknown){fracAnim.snapTo(0f);urgent=false}
  else if(s.paused){
   fracAnim.snapTo(TimerRingTotal.fraction(timerKey,s.remainingMs))
   urgent=false}
  else while(true){
   val rem=remNow()
   fracAnim.snapTo(TimerRingTotal.fraction(timerKey,rem))
   val u=rem<=10000L;if(u!=urgent)urgent=u
   if(rem<=0L)break
   delay(250)}}
 val color=when{urgent->Color(0xFFFF453A)
  s.paused&&!unknown->Color.White.copy(alpha=0.6f)
  else->Color(0xFFFF9F0A)}
 Canvas(Modifier.size(iconSize)){
  val f=fracAnim.value.coerceIn(0f,1f)
  val stroke=(size.minDimension*0.11f).coerceAtLeast(1.2.dp.toPx())
  val r=(size.minDimension-stroke)/2f;val c=center
  drawCircle(Color.White.copy(alpha=0.18f),r,c,style=Stroke(stroke))
  if(f>0.001f)drawArc(color,-90f,360f*f,false,
   Offset(c.x-r,c.y-r),Size(r*2f,r*2f),
   style=Stroke(stroke,cap=StrokeCap.Round))
  // Hand at the arc tip: twelve o'clock at full, sweeping
  // clockwise back to twelve as the fraction drains. Unknown
  // end keeps the hand at twelve over the plain track.
  val ang=(-90f+360f*if(unknown)1f else f)*0.017453292f
  drawLine(color,c,
   Offset(c.x+cos(ang)*r*0.60f,c.y+sin(ang)*r*0.60f),
   stroke*0.92f,StrokeCap.Round)
  drawCircle(color,stroke*0.55f,c)}}
/** Expanded timer: pause circle and close circle on the left,
 * big orange countdown on the right with the label small above
 * it. A missing control intent falls back to the clock app
 * rather than faking the action. */
@Composable private fun TimerExpanded(s:IslandState.Timer,interactive:Boolean,holeGuardDp:Float=31f){
 val ctx=LocalContext.current
 fun openClock(){try{ctx.startActivity(
   Intent(AlarmClock.ACTION_SHOW_TIMERS)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}
  catch(e:Exception){}
  IslandStore.expanded.value=false}
 val unknown=(s.paused&&s.remainingMs<=0)||(!s.paused&&s.endsAtMs<=0)
 val label=when{s.label.isNotBlank()&&!(unknown&&s.label=="Timer")->s.label
  s.paused->"Paused";else->"Timer"}
 Row(Modifier.fillMaxWidth().fillMaxHeight(),
  verticalAlignment=Alignment.CenterVertically){
  CircleControl(if(s.paused)IosIconKind.Play else IosIconKind.Pause,
   Color.White.copy(alpha=0.16f),Color(0xFFFF9F0A),interactive,48.dp){
   val pi=s.pauseAction
   if(pi!=null)try{pi.send()}catch(e:Exception){} else openClock()}
  Spacer(Modifier.width(12.dp))
  CircleControl(IosIconKind.Close,Color.White.copy(alpha=0.16f),
   Color.White,interactive,48.dp){
   val pi=s.cancelAction
   if(pi!=null){try{pi.send()}catch(e:Exception){}
    IslandStore.removeActivity("timer")} else openClock()}
  Spacer(Modifier.weight(1f))
  Column(horizontalAlignment=Alignment.End,
   modifier=Modifier.padding(end=4.dp).widthIn(min=72.dp)){
   if(label!="Timer")Text(label,color=Color.White.copy(alpha=0.6f),
    fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis,
    modifier=Modifier.widthIn(max=160.dp))
   // 36sp: label (15) + digit cell (36*1.34=48) fits the
   // 64dp inner row; 40sp overflowed it and clipped.
   TimerText(s,36.sp,forceOrange=true)}}}
/** Filled circle control with a press shrink. */
@Composable private fun CircleControl(kind:IosIconKind,bg:Color,
 glyphColor:Color,interactive:Boolean,size:Dp=54.dp,onClick:()->Unit){
 val hapCtx=LocalContext.current
 fun hap(k:IsleHaptics.Kind){IsleHaptics.play(hapCtx,k)}
 val interaction=remember{MutableInteractionSource()}
 val pressed by interaction.collectIsPressedAsState()
 val scale by animateFloatAsState(if(pressed)0.9f else 1f,
  spring(dampingRatio=0.80f,stiffness=330f),label="circlePress")
 Box(Modifier.size(size).pressPhysics(interaction,0.92f,2.4f,
   if(interactive)IsleHaptics.Kind.SELECT else null)
  .graphicsLayer{scaleX=scale;scaleY=scale}
  .clip(CircleShape).background(bg)
  .clickable(interactionSource=interaction,indication=null,
   enabled=interactive){
   hap(IsleHaptics.Kind.TAP)
   onClick()},contentAlignment=Alignment.Center){
  IosGlyph(kind,glyphColor,Modifier.size(size*0.42f))}}
/** Output glyph: a triangle under two radiating arcs. */
@Composable private fun OutputGlyph(){
 Canvas(Modifier.size(24.dp)){
  val w=size.width;val h=size.height
  val stroke=Stroke(width=w*0.075f,cap=StrokeCap.Round)
  drawArc(Color.White,-150f,120f,false,Offset(w*0.14f,h*0.02f),
   Size(w*0.72f,h*0.72f),style=stroke)
  drawArc(Color.White.copy(alpha=0.75f),-150f,120f,false,
   Offset(w*0.28f,h*0.16f),Size(w*0.44f,h*0.44f),style=stroke)
  val tri=Path().apply{moveTo(w*0.50f,h*0.58f)
   lineTo(w*0.78f,h*0.90f);lineTo(w*0.22f,h*0.90f);close()}
  drawPath(tri,Color.White)}}
/** Quantized, cached blur for a transition layer: steps of
 * half a dp, effect object reused between steps, null once
 * settled so no offscreen pass survives the transition. */
private fun GraphicsLayerScope.setBlur(cache:MorphBlurCache,blurDp:Float){
 val step=(blurDp/0.25f).toInt()
 renderEffect=if(step<=0){cache.step=-1;cache.effect=null;null}
  else{if(cache.step!=step){val r=(step*0.25f).dp.toPx()
    cache.step=step;cache.effect=BlurEffect(r,r,TileMode.Decal)}
   cache.effect}}
/** Artwork with a track-change transition: the outgoing cover
 * crossfades, grows slightly and blurs away while the new one
 * resolves from a smaller blurred scale. Same-track art
 * arriving late fades in over the placeholder; a same-track
 * replacement with art already up swaps plainly. */
@Composable private fun TrackArt(s:IslandState.Media,size:Dp,
 circle:Boolean=false){
 val trackKey=s.title+"\u0000"+s.artist
 var shownKey by remember{mutableStateOf(trackKey)}
 var shownArt by remember{mutableStateOf(s.art)}
 var prevArt by remember{mutableStateOf<Bitmap?>(null)}
 var hasPrev by remember{mutableStateOf(false)}
 val p=remember{Animatable(1f)}
 val inBlur=remember{MorphBlurCache()}
 val outBlur=remember{MorphBlurCache()}
 LaunchedEffect(trackKey,s.art){
  if(trackKey!=shownKey){
   // New track, art not loaded yet: keep the outgoing cover
   // up (never a placeholder mid-transition) and cross-blur
   // only when the real art lands.
   if(s.art==null&&shownArt!=null){shownKey=trackKey;return@LaunchedEffect}
   prevArt=shownArt;hasPrev=true
   shownKey=trackKey;shownArt=s.art
   p.snapTo(if(p.value>=0.99f)0f else (1f-p.value).coerceIn(0f,1f))
   p.animateTo(1f,spring(dampingRatio=MorphMotion.spring(MorphMotion.Phase.SMALL).damping,
     stiffness=MorphMotion.spring(MorphMotion.Phase.SMALL).stiffness))
   hasPrev=false;prevArt=null}
  else if(s.art!==shownArt){
   if(s.art!=null&&shownArt!=null){prevArt=shownArt;hasPrev=true
    shownArt=s.art;p.snapTo(0f)
    p.animateTo(1f,spring(dampingRatio=MorphMotion.spring(MorphMotion.Phase.SMALL).damping,
     stiffness=MorphMotion.spring(MorphMotion.Phase.SMALL).stiffness))
    hasPrev=false;prevArt=null}
   else if(shownArt==null&&s.art!=null){prevArt=null;hasPrev=true
    shownArt=s.art;p.snapTo(0f)
    p.animateTo(1f,spring(dampingRatio=MorphMotion.spring(MorphMotion.Phase.SMALL).damping,
     stiffness=MorphMotion.spring(MorphMotion.Phase.SMALL).stiffness))
    hasPrev=false}
   else shownArt=s.art}}
 Box(Modifier.size(size)){
  if(hasPrev)Box(Modifier.fillMaxSize().graphicsLayer{
    val v=p.value.coerceIn(0f,1f);val e=v*v*(3f-2f*v)
    alpha=1f-e;val sc=1f+0.07f*e;scaleX=sc;scaleY=sc
    setBlur(outBlur,10f*v*v)}){ArtBitmap(prevArt,size,circle)}
  Box(Modifier.fillMaxSize().graphicsLayer{
    val v=p.value.coerceIn(0f,1f);val e=v*v*(3f-2f*v)
    alpha=if(hasPrev)e else 1f
    val sc=if(hasPrev)0.93f+0.07f*e else 1f;scaleX=sc;scaleY=sc
    setBlur(inBlur,if(hasPrev)10f*(1f-v)*(1f-v) else 0f)}){
   ArtBitmap(shownArt,size,circle)}}}
/** Title/artist with a subtle blur transition on track change:
 * fixed height, so the header never jumps while text swaps. */
@Composable private fun TrackText(title:String,artist:String){
 val trackKey=title+"\u0000"+artist
 var shownKey by remember{mutableStateOf(trackKey)}
 var shown by remember{mutableStateOf(title to artist)}
 var prev by remember{mutableStateOf<Pair<String,String>?>(null)}
 val p=remember{Animatable(1f)}
 val inBlur=remember{MorphBlurCache()}
 val outBlur=remember{MorphBlurCache()}
 LaunchedEffect(trackKey){if(trackKey!=shownKey){prev=shown
  shownKey=trackKey;shown=title to artist
  p.snapTo(if(p.value>=0.99f)0f else (1f-p.value).coerceIn(0f,1f))
  p.animateTo(1f,spring(dampingRatio=MorphMotion.spring(MorphMotion.Phase.SMALL).damping,
     stiffness=MorphMotion.spring(MorphMotion.Phase.SMALL).stiffness))
  prev=null}}
 Box(Modifier.fillMaxWidth().height(46.dp)){
  prev?.let{old->Column(Modifier.fillMaxWidth().graphicsLayer{
    val v=p.value.coerceIn(0f,1f);val e=v*v*(3f-2f*v)
    alpha=1f-e;translationY=-e*5.dp.toPx()
    setBlur(outBlur,9f*v*v)}){TitleArtist(old.first,old.second)}}
  Column(Modifier.fillMaxWidth().graphicsLayer{
    val v=p.value.coerceIn(0f,1f);val e=v*v*(3f-2f*v)
    alpha=if(prev!=null)e else 1f
    translationY=if(prev!=null)(1f-e)*5.dp.toPx() else 0f
    setBlur(inBlur,if(prev!=null)9f*(1f-v)*(1f-v) else 0f)}){
   TitleArtist(shown.first,shown.second)}}}
@Composable private fun TitleArtist(title:String,artist:String){
 Text(title.ifBlank{"Now Playing"},color=Color.White,fontSize=17.sp,
  fontWeight=FontWeight.SemiBold,maxLines=1,
  overflow=TextOverflow.Ellipsis)
 if(artist.isNotBlank())Text(artist,
  color=Color.White.copy(alpha=0.6f),fontSize=15.sp,maxLines=1,
  overflow=TextOverflow.Ellipsis)
 else Spacer(Modifier.height(19.dp))}
@Composable private fun ArtBitmap(b:Bitmap?,size:Dp,circle:Boolean=false){
 val shape:Shape=if(circle)CircleShape
  else RoundedCornerShape(size*0.22f)
 // Force rounded-square: centre-crop wide video thumbnails to a
 // square bitmap first, never a wide rectangle in the island.
 val square=remember(b){b?.let{val side=minOf(it.width,it.height)
  if(it.width==it.height)it else Bitmap.createBitmap(it,
   (it.width-side)/2,(it.height-side)/2,side,side)}}
 if(square!=null)Image(square.asImageBitmap(),null,
  Modifier.size(size).clip(shape),contentScale=ContentScale.Crop)
 // Placeholder: system grey tile, drawn note glyph.
 else Box(Modifier.size(size).clip(shape)
  .background(Brush.linearGradient(listOf(
   Color(0xFF3A3A3C),Color(0xFF1C1C1E)))),
  contentAlignment=Alignment.Center){
  IosGlyph(IosIconKind.Music,Color.White.copy(alpha=0.75f),
   Modifier.size(size*0.52f))}}
@Composable private fun Wave(playing:Boolean,barMax:Dp=14.dp){
 // Five centre-weighted bars on one phase clock, read in the
 // draw phase. Paused: amplitude springs to zero and the bars
 // freeze flat and low -- they never keep dancing.
 val amp=animateFloatAsState(if(playing)1f else 0f,
  spring(dampingRatio=MorphMotion.spring(MorphMotion.Phase.SMALL).damping,
   stiffness=MorphMotion.spring(MorphMotion.Phase.SMALL).stiffness),
  label="waveAmp")
 val waveBlurCache=remember{MorphBlurCache()}
 val phaseState=LocalMediaWavePhase.current
 val profile=listOf(0.45f,0.78f,1f,0.72f,0.42f)
 Row(horizontalArrangement=Arrangement.spacedBy(2.dp),
  verticalAlignment=Alignment.CenterVertically,
  modifier=Modifier.graphicsLayer{
   val a=amp.value.coerceIn(0f,1f)
   val step=((8f*4f*a*(1f-a))/0.25f).toInt()
   renderEffect=if(step<=0){waveBlurCache.step=-1
    waveBlurCache.effect=null;null}
    else{if(waveBlurCache.step!=step){
     val r=(step*0.25f).dp.toPx();waveBlurCache.step=step
     waveBlurCache.effect=BlurEffect(r,r,TileMode.Decal)}
     waveBlurCache.effect}}){
  profile.forEachIndexed{i,f->
   Box(Modifier.width(3.5.dp).height(barMax)
    .graphicsLayer{
     val a=amp.value.coerceIn(0f,1f)
     val live=(0.32f+0.68f*abs(sin(phaseState.value+i*1.05f)))*f
     scaleY=0.26f+(live-0.26f)*a
     alpha=0.55f+0.45f*a}
    .clip(RoundedCornerShape(2.dp))
    .background(Color.White))}}}
private val iconCache=object:LinkedHashMap<String,Bitmap>(16,0.75f,true){
 override fun removeEldestEntry(eldest:MutableMap.MutableEntry<String,Bitmap>)=size>16}
@Composable private fun AppIcon(pkg:String,iconSize:Dp=32.dp){
 val ctx=LocalContext.current
 var bmp by remember(pkg){mutableStateOf(iconCache[pkg])}
 LaunchedEffect(pkg){if(pkg.isNotBlank()&&bmp==null){
  val loaded=withContext(Dispatchers.IO){try{
   val d=ctx.packageManager.getApplicationIcon(pkg)
   val b=Bitmap.createBitmap(96,96,Bitmap.Config.ARGB_8888)
   val c=android.graphics.Canvas(b);d.setBounds(0,0,96,96);d.draw(c);b
  }catch(e:Exception){null}}
  if(loaded!=null){iconCache[pkg]=loaded;bmp=loaded}}}
 val current=bmp
 if(current!=null)Image(current.asImageBitmap(),null,
  Modifier.size(iconSize).clip(RoundedCornerShape(iconSize*0.25f)))
 else Box(Modifier.size(iconSize)
  .clip(RoundedCornerShape(iconSize*0.25f)).background(Color.DarkGray))}
/** Privacy glyphs: one dot (green camera, orange mic, green
 * wins when both are live). Location is rendered separately
 * on the left outside the island. */
@Composable private fun PrivacyGlyphs(camera:Boolean,mic:Boolean,
 scale:Float=0.85f,holeDp:Float=19f){
 Row(horizontalArrangement=Arrangement.spacedBy((4f*scale).dp),
  verticalAlignment=Alignment.CenterVertically){
  if(camera||mic)Box(Modifier.size((7.5f*scale).dp).clip(CircleShape)
   .background(if(camera)Color(0xFF30D158) else Color(0xFFFF9F0A)))}}
/** Drawn torch glyph: head, handle, and rays while lit. */
@Composable private fun TorchGlyph(on:Boolean,modifier:Modifier,
 lit:Float=if(on)1f else 0f){
 val f=lit.coerceIn(0f,1f)
 // White even while off (Apple); 0.72 alpha read as a grey
 // speck on the black card (#11). Lit warms to full white.
 val color=Color.White.copy(alpha=0.92f+0.08f*f)
 Canvas(modifier){
  val w=size.width;val h=size.height
  // Glyph fills its box: the old drawing occupied only the
  // middle third (x .34-.66, y .24-.90), so a 24dp compact
  // glyph rendered as an ~8dp speck in a wide pill (#5).
  val head=Path().apply{
   moveTo(w*0.26f,h*0.06f);lineTo(w*0.74f,h*0.06f)
   quadraticBezierTo(w*0.71f,h*0.16f,w*0.61f,h*0.38f)
   lineTo(w*0.39f,h*0.38f)
   quadraticBezierTo(w*0.29f,h*0.16f,w*0.26f,h*0.06f);close()}
  drawPath(head,color)
  drawRoundRect(color,Offset(w*0.40f,h*0.38f),Size(w*0.20f,h*0.56f),CornerRadius(w*0.10f,w*0.10f))
  drawCircle(Color.Black.copy(alpha=0.35f),w*0.05f,Offset(w*0.5f,h*0.62f))
 }}
/** Flashlight presentation. Compact: glyph and label either
 * side of the lens with the live brightness percent trailing
 * (the reference pill: translucent yellow fill proportion,
 * percent at the trailing edge). Expanded (touch-and-hold
 * or tap): the same header with an on/off pill, plus that
 * fill as a continuous drag surface -- the fill and percent
 * sit exactly where the finger leaves them, never snapped
 * to stepped levels. Only the hardware write is quantised:
 * the continuous fraction maps onto the torch strength
 * range (ceil(fraction * maxLevel), 0 = off) and is sent
 * only when that hardware level actually changes, so a drag
 * crosses each level once instead of spamming the camera
 * API per frame. A plain on/off torch (max level 1) still
 * drags continuously in the UI and simply lights for any
 * fraction above zero. State comes from the shared torch
 * flow, so external toggles stay honest; preview
 * (torchOverride set, non-interactive) never writes. */
@Composable private fun FlashlightContent(expanded:Boolean,
 interactive:Boolean,holeGuardDp:Float,
 torchOverride:Boolean?=null){
 val ctx=LocalContext.current
 val hapCtx=LocalContext.current
 fun hap(k:IsleHaptics.Kind){IsleHaptics.play(hapCtx,k)}
 val torch by IslandStore.torch.collectAsState()
 val on=torchOverride?:torch.on
 // Lighting and dousing resolve through the same soft
 // transition as every other content change: rays grow and
 // fade in, the glyph warms, nothing cuts.
 val litState=animateFloatAsState(if(on)1f else 0f,
  spring(dampingRatio=0.88f,stiffness=220f),label="torchLit")
 val maxLevel=maxOf(1,torch.maxLevel)
 // Continuous brightness 0..1, remembered while off so
 // reopening / relighting keeps its place.
 var brightness by remember{mutableFloatStateOf(0.6f)}
 var lastOnBrightness by remember{mutableFloatStateOf(0.6f)}
 var dragging by remember{mutableStateOf(false)}
 // Last hardware level sent (-1 = unknown, forces a write).
 var appliedLevel by remember{mutableIntStateOf(-1)}
 // The drag/tap lambdas below are captured once by
 // pointerInput, so anything they read must be snapshot
 // state, never a plain composition value that goes stale.
 val onNow by rememberUpdatedState(on)
 val maxLevelNow by rememberUpdatedState(maxLevel)
 // External changes (quick-settings tile, another app, the
 // settings row) re-seat the fill from the real level --
 // but never fight the finger mid-drag, and a level-1 torch
 // reports no fraction, so its remembered fill stands.
 LaunchedEffect(torch.on,torch.level,torch.maxLevel){
  if(torchOverride==null&&!dragging){
   appliedLevel=if(torch.on)torch.level else 0
   if(torch.on&&torch.level>0&&maxLevel>1){
    brightness=(torch.level.toFloat()/maxLevel)
     .coerceIn(0f,1f)
    lastOnBrightness=brightness}}}
 fun hardwareLevel(f:Float)=if(f<=0f)0 else
  ceil(f*maxLevelNow).toInt().coerceIn(1,maxLevelNow)
 fun applyBrightness(f:Float){
  val v=f.coerceIn(0f,1f)
  // Endpoint tick only: a tick per hardware step would
  // reintroduce the stepped feel the drag removes.
  if((v==0f||v==1f)&&brightness!=v)
   hap(IsleHaptics.Kind.SLIDER_END)
  brightness=v
  if(v>0f)lastOnBrightness=v
  if(torchOverride!=null)return
  val target=hardwareLevel(v)
  if(target!=appliedLevel||(target>0&&!onNow)||
   (target==0&&onNow)){
   // One tick per hardware level crossed, like a detented
   // dial; endpoint tick above stays the stronger stop.
   if(appliedLevel>0&&target>0&&target!=appliedLevel)
    hap(IsleHaptics.Kind.SLIDER)
   appliedLevel=target
   DeviceActions.torchLevel(ctx,target)}}
 val percent=if(on)maxOf(1,(brightness*100).roundToInt())
  else (brightness*100).roundToInt()
 // Glyph warmth follows the fraction, as in the reference:
 // dim fill, dimmer glyph; full fill, full rays.
 val glyphLit=litState.value*(0.35f+0.65f*brightness)
 if(!expanded){
  // Compact: torch glyph only in the leading slot at near-idle
  // width, white while off, warming/full while on.
  HoleSlots(holeGuardDp,
   {TorchGlyph(on,Modifier.size(30.dp).graphicsLayer{
     val sc=0.92f+0.08f*litState.value;scaleX=sc;scaleY=sc},
     glyphLit)},
   {})
  return}
 // Expanded torch card, behaviour modelled on the reference
 // interaction (studied from Arusaky/Dynamic-Island-, whose
 // licence is all-rights-reserved: no code or assets copied,
 // this is an independent implementation of the interaction):
 // RELATIVE drag deltas with an axis dead-zone, so a vertical
 // brightness swipe never widens the beam and a horizontal
 // beam swipe never steps the LED level. Full power in ~0.55
 // card heights, full spread in ~0.62 card widths. Display
 // spread/power spring to the target, so the gauge and bloom
 // settle instead of tracking the finger rigidly; no clock
 // runs while steady. Tap toggles.
 var boxH by remember{mutableFloatStateOf(1f)}
 var boxW by remember{mutableFloatStateOf(1f)}
 var beamWidth by remember{mutableFloatStateOf(0.62f)}
 val beamAnim=animateFloatAsState(beamWidth,
  spring(dampingRatio=0.88f,stiffness=520f),label="beamWidth")
 val powerAnim=animateFloatAsState(
  if(on)brightness else 0f,
  spring(dampingRatio=0.88f,stiffness=520f),label="beamPower")
 fun toggleTorch(){
  hap(if(on)IsleHaptics.Kind.TOGGLE_OFF
   else IsleHaptics.Kind.TOGGLE_ON)
  if(on){appliedLevel=0;DeviceActions.torch(ctx)}
  else applyBrightness(lastOnBrightness)}
 Box(Modifier.fillMaxSize()
  .onSizeChanged{boxW=it.width.toFloat().coerceAtLeast(1f)
   boxH=it.height.toFloat().coerceAtLeast(1f)}
  .semantics{
   contentDescription="Flashlight"
   if(maxLevel>1){
    progressBarRangeInfo=ProgressBarRangeInfo(
     hardwareLevel(brightness).toFloat(),
     1f..maxLevel.toFloat(),maxLevel-2)
    setProgress{v->
     applyBrightness((v/maxLevel).coerceIn(0f,1f));true}}}
  .pointerInput(interactive){if(interactive)
   detectTapGestures{toggleTorch()}}
  .pointerInput(interactive){if(interactive)
   detectDragGestures(
    onDragStart={dragging=true},
    onDrag={change,drag->
     change.consume()
     val dx=drag.x/boxW;val dy=drag.y/boxH
     // Axis dead-zone: the minor axis must exceed ~1/3 of
     // the major axis before it counts at all.
     val useX=if(abs(dx)<abs(dy)*0.32f)0f else dx
     val useY=if(abs(dy)<abs(dx)*0.32f)0f else dy
     if(useX!=0f){
      val next=(beamWidth+useX/0.62f).coerceIn(0f,1f)
      if((next==0f||next==1f)&&beamWidth!=next)
       hap(IsleHaptics.Kind.SLIDER_END)
      beamWidth=next}
     if(useY!=0f)applyBrightness(
      (brightness-useY/0.55f).coerceIn(0f,1f))},
    onDragEnd={dragging=false},
    onDragCancel={dragging=false})},
  contentAlignment=Alignment.Center){
  Canvas(Modifier.fillMaxSize()){
   val w=size.width;val h=size.height;val cx=w/2f
   val spread=beamAnim.value.coerceIn(0f,1f)
   val power=powerAnim.value.coerceIn(0f,1f)
   // Emitter sits low; gauge arc radius grows with power
   // toward a throw radius that shrinks as the beam widens,
   // half-angle opens with spread. Dotted remainder shows
   // the unlit part of the throw.
   val emitY=h-62.dp.toPx()
   val throwR=(0.52f-0.10f*spread)*h
   val litR=14.dp.toPx()+(throwR-14.dp.toPx())*power
   val halfDeg=6f+38f*spread
   if(power>0.01f){
    // Layered bloom: hot core stretching to the arc, wide
    // soft halo, faint blue/gold rim only at wide spread.
    fun bloom(color:Color,cy:Float,rx:Float,ry:Float,a:Float){
     if(a<=0.003f)return
     val c=Offset(cx,cy)
     drawCircle(brush=Brush.radialGradient(
      listOf(color.copy(alpha=a),color.copy(alpha=a*0.45f),
       Color.Transparent),center=c,radius=maxOf(rx,ry)),
      radius=maxOf(rx,ry),center=c)}
    bloom(Color(0xFFA3AFFF),emitY-litR*0.30f,
     w*(0.30f+0.16f*spread),litR*0.85f,0.16f*power)
    bloom(Color.White,emitY-litR*0.42f,
     w*(0.16f+0.20f*spread),litR*0.72f,0.34f*power)
    if(spread>0.15f){
     bloom(Color(0xFFBFFFEA),emitY-litR*0.34f,
      w*0.34f*spread,litR*0.30f,0.10f*spread*power)
     bloom(Color(0xFFFFBF89),emitY-litR*0.22f,
      w*0.30f*spread,litR*0.24f,0.08f*spread*power)}
    bloom(Color.White,emitY-6.dp.toPx(),
     16.dp.toPx()+8.dp.toPx()*spread,22.dp.toPx(),0.55f*power)}
   // Dotted unlit remainder + lit gauge arc.
   val ink=Color.White
   if(power<0.99f){
    var deg=-halfDeg
    while(deg<=halfDeg){
     val rad=Math.toRadians(deg.toDouble())
     drawCircle(ink.copy(alpha=0.22f*(1f-power)),1.4.dp.toPx(),
      Offset(cx+sin(rad).toFloat()*throwR,
       emitY-cos(rad).toFloat()*throwR))
     deg+=4.5f}}
   drawArc(ink.copy(alpha=0.35f+0.55f*power),
    -90f-halfDeg,2f*halfDeg,false,
    Offset(cx-litR,emitY-litR),Size(litR*2f,litR*2f),
    style=Stroke(2.5.dp.toPx(),cap=StrokeCap.Round))}
  Box(Modifier.align(Alignment.BottomCenter)
   .padding(bottom=10.dp)){
   TorchGlyph(on,Modifier.size(64.dp),glyphLit)}}}
/**
 * Animated preview built from the real shell, not a mockup:
 * the same [IslandPill] cycles through live scenes, so the
 * morph, blur resolve, rolling digits and torch lighting the
 * user sees here are the ones the overlay performs. The stage
 * is maximised to the available width with no border; scenes
 * are local state only and never touch the live store.
 *
 * Scene order: timer compact (digits rolling), timer expanded,
 * media compact, media expanded, charging (percent rolling up),
 * flashlight off, flashlight lighting in the pill, flashlight
 * expanded, hello, silent, idle,
 * then back to the timer appearing.
 */
@Composable fun IslandPreview(modifier:Modifier=Modifier,
 active:Boolean=true,holeWDp:Float=18f,holeHDp:Float=18f,
 calibScaleX:Float=1f,calibScaleY:Float=1f,
 calibShape:String="circle",idleMode:String="camera"){
 // #14: mirror the live island when an activity is actually
 // up instead of cycling unrelated demo scenes over it; the
 // demo cycle only runs while the real island is idle.
 val liveState by IslandStore.state.collectAsState()
 val liveExpanded by IslandStore.expanded.collectAsState()
 val liveMinimal by IslandStore.minimal.collectAsState()
 val demoMirror by IslandStore.demoMirror.collectAsState()
 val liveActive=liveState !is IslandState.Idle||demoMirror
 var step by remember{mutableIntStateOf(0)}
 var chargePct by remember{mutableIntStateOf(78)}
 val timerEnd=remember{
  System.currentTimeMillis()+(14*60+59)*1000L}
 val durations=listOf(3400L,3200L,3000L,3400L,3400L,
  1500L,2600L,3200L,2600L,3400L,1800L)
 LaunchedEffect(active,liveActive){
  if(!active||liveActive)return@LaunchedEffect
  while(true){
   delay(durations[step%durations.size])
   step=(step+1)%durations.size}}
 LaunchedEffect(active){
  if(!active)return@LaunchedEffect
  while(true){delay(1500)
   chargePct=if(chargePct>=97)78 else chargePct+1}}
 val timer=IslandState.Timer(timerEnd,"Timer",pkg="preview")
 val demoArt=remember{val b=Bitmap.createBitmap(240,240,Bitmap.Config.ARGB_8888)
  val c=android.graphics.Canvas(b)
  val g=android.graphics.LinearGradient(0f,0f,240f,240f,
   intArrayOf(0xFF1B2A4A.toInt(),0xFF7B2D8B.toInt(),0xFFFF7A45.toInt()),
   null,android.graphics.Shader.TileMode.CLAMP)
  c.drawRect(0f,0f,240f,240f,android.graphics.Paint().apply{shader=g})
  val pnt=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
  pnt.color=0x66FFFFFF;c.drawCircle(178f,58f,44f,pnt)
  pnt.color=0x40FFFFFF;c.drawCircle(52f,196f,64f,pnt)
  pnt.color=0xFFFFFFFF.toInt();pnt.textSize=118f
  pnt.typeface=android.graphics.Typeface.create(
   android.graphics.Typeface.SERIF,android.graphics.Typeface.BOLD_ITALIC)
  c.drawText("\u266A",66f,168f,pnt);b}
 val media=IslandState.Media("Midnight City","M83",true,
  durationMs=243000L,positionMs=76000L,art=demoArt)
 val scene:Triple<IslandState,Boolean,Boolean?> =
  if(liveActive)Triple(liveState,liveExpanded,null)
  else when(step){
  0->Triple(timer,false,null)
  1->Triple(timer,true,null)
  2->Triple(media,false,null)
  3->Triple(media,true,null)
  4->Triple(IslandState.Alert("Charging","$chargePct%"),
   false,null)
  5->Triple(IslandState.Alert("Flashlight","","","flashlight"),
   false,false)
  6->Triple(IslandState.Alert("Flashlight","","","flashlight"),
   false,true)
  7->Triple(IslandState.Alert("Flashlight","","","flashlight"),
   true,true)
  8->Triple(IslandState.Hello,false,null)
  9->Triple(IslandState.Alert("Silent","","","silent"),false,null)
  else->Triple(IslandState.Idle,false,null)}
 BoxWithConstraints(modifier.fillMaxWidth().height(264.dp)
  .clip(RoundedCornerShape(28.dp))
  .background(Brush.linearGradient(listOf(
   Color(0xFF1B2A4A),Color(0xFF3A1C4D),Color(0xFF5A2A1A)))),
  contentAlignment=Alignment.TopCenter){
  val stageW=maxWidth.value
  // Wordmark centred in the preview card, under the cycling
  // island -- the logo's home in the preview, not a corner.
  Box(Modifier.fillMaxSize().padding(top=64.dp),
   contentAlignment=Alignment.Center){
   Text("isle",color=Color.White.copy(alpha=0.92f),
    fontFamily=IsleScript,fontSize=30.sp,maxLines=1,
    softWrap=false)}
  Box(Modifier.padding(top=12.dp)){IslandPill(scene.first,idleMode,holeWDp,holeHDp,
   calibScaleX,calibScaleY,
   maxWDp=(stageW-32f).coerceIn(260f,408f),
   calibShape=calibShape,screenWDp=stageW,
   preview=true,previewExpanded=scene.second,
   previewMinimal=liveActive&&liveMinimal,
   previewTorchOn=scene.third)}}}
