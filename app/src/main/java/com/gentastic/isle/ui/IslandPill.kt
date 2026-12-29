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
private val LocalMediaWavePhase=compositionLocalOf{0f}
private val LocalVoiceWavePhase=compositionLocalOf{0f}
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
 preview:Boolean=false,previewExpanded:Boolean=false,
 previewTorchOn:Boolean?=null,
 // Shell centre relative to root centre (asymmetric window:
 // extras room only on the right, so the shell sits left of
 // the window centre). Every placement below adds this.
 centreOffsetDp:Float=0f){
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
 val mediaWavePhase=mediaWaveAnim.value
 val voiceWavePhase=voiceWaveAnim.value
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
 val minimal=if(preview)false else minimalRaw
 val secondary=if(preview)null else secondaryRaw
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
 val showLocation=!preview&&privacy.location&&prefs.indLocation&&state !is IslandState.Locked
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
    min->Pair(idleW,idleH)
    else->Pair(compactW,pillH)}
   is IslandState.Timer->when{
    exp->Pair(expandedW,92.dp)
    min->Pair(idleW,idleH)
    else->Pair(compactW,pillH)}
   is IslandState.Live->when{
    // Maps compact is direction-arrow only: a narrower pill
    // that hugs the arrow and the lens, no text to truncate.
    !exp&&isNavLive(s)->Pair(
     IslandGeom.mapsCompactWidthDp(idleW.value).dp,pillH)
    !exp->Pair(compactW,pillH)
    // Expanded maps/voice are banner capsules, not tall cards.
    isNavLive(s)->Pair(expandedW,92.dp)
    s.progress>=0->Pair(expandedW,124.dp)
    s.text.isBlank()->Pair(expandedW,92.dp)
    else->Pair(expandedW,112.dp)}
   is IslandState.Call->
    if(s.incoming||exp)Pair(expandedW,108.dp) else Pair(compactW,pillH)
   is IslandState.Hello->Pair(minOf(288.dp,expandedW),96.dp)
   is IslandState.Ringing->Pair(expandedW,104.dp)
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
    s.label=="Charging"||s.label=="Silent"||
     s.label=="Vibrate"||s.label=="Do Not Disturb"->Pair(IslandGeom.systemPillWidthDp(
      "silent",if(screenWDp>0f)screenWDp else 360f).dp,pillH)
    s.label=="Ring"->Pair(IslandGeom.systemPillWidthDp(
      "ring",if(screenWDp>0f)screenWDp else 360f).dp,pillH)
    // Flashlight expanded: tall squircle, ~0.62 of banner
    // width and ~1.3x as tall as wide.
    isFlash(s)&&exp->IslandGeom.flashExpandedSizeDp(expandedW.value).let{Pair(it.first.dp,it.second.dp)}
    // Flashlight compact: torch glyph only beside the lens.
    isFlash(s)->Pair(maxOf(idleW+76.dp,138.dp),pillH)
    else->Pair(expandedW,84.dp)}
   is IslandState.Recording->if(exp)Pair(expandedW,92.dp)
    else Pair(compactW,pillH)
   is IslandState.Locked->Pair(compactW,pillH)
   is IslandState.TimerPicker->Pair(expandedW,140.dp)
   else->Pair(idleW,idleH)}}
 val (tw0,th0)=sizeFor(displayed,shownExpanded,shownMinimal)
 val tw=if(stackActive)expandedW else if(privacyActive&&secondary!=null&&!shownExpanded&&!shownMinimal)tw0+37.dp else tw0
 val th=if(stackActive)
  IslandGeom.stackHeightDp(allActivities.size).dp else th0
 val big=stackActive||shownExpanded||displayed is IslandState.TimerPicker||
  (displayed as? IslandState.Call)?.incoming==true||
  displayed is IslandState.Hello||displayed is IslandState.Peek||
  displayed is IslandState.Ringing||
  (displayed as? IslandState.Alert)?.let{
   it.label !in listOf("Charging","Silent","Vibrate","Ring","Do Not Disturb")&&
    alertAllowed(it)}==true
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
   listOf("Charging","Silent","Vibrate","Ring")}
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
 val privacyOutside=(privacy.camera||privacy.mic)&&displayed !is IslandState.Idle&&
  !big&&tw<=320.dp&&bubbleState==null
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
 CompositionLocalProvider(LocalMediaWavePhase provides mediaWavePhase, LocalVoiceWavePhase provides voiceWavePhase){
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
    drawRoundRect(Color.White.copy(alpha=0.08f),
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
     val head=Path().apply{
   moveTo(w*0.28f,h*0.06f);lineTo(w*0.72f,h*0.06f)
   quadraticBezierTo(w*0.70f,h*0.16f,w*0.60f,h*0.34f)
   lineTo(w*0.40f,h*0.34f)
   quadraticBezierTo(w*0.30f,h*0.16f,w*0.28f,h*0.06f);close()}
  drawPath(head,color)
  drawRoundRect(color,Offset(w*0.41f,h*0.34f),Size(w*0.18f,h*0.60f),CornerRadius(w*0.06f,w*0.06f))
  drawCircle(Color.Black.copy(alpha=0.35f),w*0.035f,Offset(w*0.5f,h*0.58f))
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
   appliedLevel=target
   DeviceActions.torchLevel(ctx,target)}}
 val percent=if(on)maxOf(1,(brightness*100).roundToInt())
  else (brightness*100).roundToInt()
 // Glyph warmth follows the fraction, as in the reference:
 // dim fill, dimmer glyph; full fill, full rays.
 val glyphLit=litState.value*(0.35f+0.65f*brightness)
 if(!expanded){
  // Compact: torch glyph only in the leading slot at near-idle
  // width, lit yellow while on, grey while off.
  HoleSlots(holeGuardDp,
   {TorchGlyph(on,Modifier.size(21.dp).graphicsLayer{
     val sc=0.92f+0.08f*litState.value;scaleX=sc;scaleY=sc},
     glyphLit)},
   {})
  return}
 // Expanded: beam cone fans up from the torch glyph. Vertical
 // drag = brightness (1:1). Horizontal drag = beam width (1:1
 // visual, Apple-like). Arc scales with width and fills with
 // brightness; dotted remainder shows remaining range.
 var boxH by remember{mutableFloatStateOf(1f)}
 var boxW by remember{mutableFloatStateOf(1f)}
 var beamWidth by remember{mutableFloatStateOf(0.62f)}
 val beamWidthNow by rememberUpdatedState(beamWidth)
 Box(Modifier.fillMaxSize()
  .onSizeChanged{boxW=it.width.toFloat().coerceAtLeast(1f)
   boxH=it.height.toFloat().coerceAtLeast(1f)}
  .pointerInput(interactive){if(interactive)
   detectTapGestures{off:Offset->
    applyBrightness(1f-off.y/boxH)}}
  .pointerInput(interactive){if(interactive)
   detectDragGestures(
    onDragStart={off->dragging=true
     applyBrightness(1f-off.y/boxH)
     beamWidth=(off.x/boxW).coerceIn(0.18f,1f)},
    onDrag={change,drag->
     change.consume()
     applyBrightness(1f-change.position.y/boxH)
     val next=(beamWidthNow+drag.x/boxW).coerceIn(0.18f,1f)
     if((next==0.18f||next==1f)&&beamWidth!=next)
      hap(IsleHaptics.Kind.SLIDER_END)
     beamWidth=next},
    onDragEnd={dragging=false},
    onDragCancel={dragging=false})},
  contentAlignment=Alignment.Center){
  Canvas(Modifier.fillMaxSize()){
   val w=size.width;val h=size.height;val cx=w/2f
   val arcR=w*0.34f;val arcCy=h*0.46f
   if(on&&brightness>0.01f){
    val glowR=w*(0.16f+0.24f*beamWidth)*(0.6f+0.4f*brightness)
    drawCircle(brush=androidx.compose.ui.graphics.Brush.radialGradient(listOf(Color.White.copy(alpha=0.95f*brightness),Color.White.copy(alpha=0.35f*brightness),Color.Transparent),center=Offset(cx,h*0.62f),radius=glowR),radius=glowR,center=Offset(cx,h*0.62f))
   }
   drawArc(Color.White.copy(alpha=if(on)0.9f else 0.35f),200f,140f,false,Offset(cx-arcR,arcCy-arcR),Size(arcR*2f,arcR*2f),style=Stroke(2.dp.toPx(),cap=StrokeCap.Round))
   if(!on)drawLine(Color.White.copy(alpha=0.6f),Offset(cx-14.dp.toPx(),h*0.60f),Offset(cx+14.dp.toPx(),h*0.60f),2.5.dp.toPx(),StrokeCap.Round)}
  Box(Modifier.align(Alignment.BottomCenter)
   .padding(bottom=14.dp)){
   TorchGlyph(on,Modifier.size(44.dp),glyphLit)}
  // Tap glyph to toggle; drag elsewhere for brightness/width.
  Box(Modifier.align(Alignment.BottomCenter)
   .padding(bottom=6.dp).size(64.dp).clip(CircleShape)
   .clickable(interactionSource=remember{MutableInteractionSource()},
    indication=null,enabled=interactive){
    hap(if(on)IsleHaptics.Kind.TOGGLE_OFF
     else IsleHaptics.Kind.TOGGLE_ON)
    if(on){appliedLevel=0;DeviceActions.torch(ctx)}
    else applyBrightness(lastOnBrightness)})}}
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
 var step by remember{mutableIntStateOf(0)}
 var chargePct by remember{mutableIntStateOf(78)}
 val timerEnd=remember{
  System.currentTimeMillis()+(14*60+59)*1000L}
 val durations=listOf(3400L,3200L,3000L,3400L,3400L,
  1500L,2600L,3200L,2600L,3400L,1800L)
 LaunchedEffect(active){
  if(!active)return@LaunchedEffect
  while(true){
   delay(durations[step%durations.size])
   step=(step+1)%durations.size}}
 LaunchedEffect(active){
  if(!active)return@LaunchedEffect
  while(true){delay(750)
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
 val scene:Triple<IslandState,Boolean,Boolean?> =when(step){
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
 BoxWithConstraints(modifier.fillMaxWidth().height(280.dp)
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
    fontFamily=IsleScript,fontSize=40.sp,maxLines=1,
    softWrap=false)}
  Box(Modifier.padding(top=18.dp)){IslandPill(scene.first,idleMode,holeWDp,holeHDp,
   calibScaleX,calibScaleY,
   maxWDp=(stageW-22f).coerceIn(260f,408f),
   calibShape=calibShape,screenWDp=stageW,
   preview=true,previewExpanded=scene.second,
   previewTorchOn=scene.third)}}}
