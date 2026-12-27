package com.gentastic.isle.ui
import android.content.Intent
import android.graphics.Bitmap
import android.provider.AlarmClock
import android.provider.Settings
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import kotlin.math.cos
import kotlin.math.sin

/** Tabular figures: digits never shift layout per second,
 * without the cheap monospace font. */
private val Tabular=TextStyle(fontFeatureSettings="tnum")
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
 holeHDp:Float=18f,calibScaleX:Float=1f,calibScaleY:Float=1f,maxWDp:Float=371f,calibShape:String="circle",glassBlur:Boolean=true,
 anchorDp:Float=0f,centerYDp:Float=18f,screenWDp:Float=0f){
 var displayed by remember{mutableStateOf(state)}
 // Previous presentation kept only while a morph runs, so expand /
 // collapse / minimal tier changes blur-morph icon+text exactly like
 // a state change (Apple cross-blurs both ways; before, tap-expand
 // swapped content instantly inside the resizing shell).
 var previous by remember{mutableStateOf<Triple<IslandState,Boolean,Boolean>?>(null)}
 var shownExpanded by remember{mutableStateOf(false)}
 var shownMinimal by remember{mutableStateOf(false)}
 val morph=remember{Animatable(1f)}
 val expanded by IslandStore.expanded.collectAsState()
 val minimal by IslandStore.minimal.collectAsState()
 val secondary by IslandStore.secondary.collectAsState()
 val privacy by IslandStore.privacy.collectAsState()
 val privacyActive=privacy.camera||privacy.mic||privacy.location
 // Empty-island hold wiggle: a decaying left-right spring offset
 // in dp, read only in the layer phase. Zero at rest, so idle
 // redraws stay zero.
 val wiggle=remember{Animatable(0f)}
 val wiggleScope=rememberCoroutineScope()
 var wiggleJob by remember{mutableStateOf<Job?>(null)}
 var lastTouch by remember{mutableLongStateOf(0L)}
 val haptics=LocalHapticFeedback.current
 // Data refresh in its own effect: keying the morph effect by the
 // state object would cancel a running blur morph on any same-class
 // update (e.g. media position) and strand the previous layer.
 LaunchedEffect(state){if(displayed::class==state::class){displayed=state
  if(state is IslandState.Media&&state.playing&&IslandStore.minimal.value)
   IslandStore.minimal.value=false}}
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
 val targetExpanded=expanded&&(state is IslandState.Media||
  state is IslandState.Peek||state is IslandState.Timer||
  state is IslandState.Live||state is IslandState.Call)
 val targetMinimal=minimal&&!targetExpanded&&
  (state is IslandState.Media||state is IslandState.Timer)
 LaunchedEffect(state::class,state.key,targetExpanded,targetMinimal){
  if(displayed::class==state::class&&displayed.key==state.key&&
   shownExpanded==targetExpanded&&
   shownMinimal==targetMinimal){
   // Same presentation: refresh data only. Never snap morph here --
   // this branch also runs when we force expanded/minimal=false
   // mid-morph, and snapping would kill the running blur crossfade.
   displayed=state
   if(state is IslandState.Media&&state.playing&&minimal)
    IslandStore.minimal.value=false
   // Safety net: a previous layer must never strand (see keying
   // note above). If one is somehow still up in the same
   // presentation, finish its morph instead of leaving the
   // incoming layer invisible inside the resized shell.
   if(previous!=null){morph.animateTo(1f,
    spring(dampingRatio=0.88f,stiffness=175f));previous=null}}
  else{previous=Triple(displayed,shownExpanded,shownMinimal)
   displayed=state;shownExpanded=targetExpanded;shownMinimal=targetMinimal
   if(expanded&&!targetExpanded)IslandStore.expanded.value=false
   if(minimal&&!targetMinimal)IslandStore.minimal.value=false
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
   val wasSettled=morph.value>=0.99f
   morph.snapTo((1f-morph.value).coerceIn(0f,1f))
   // iOS order of events: the SHELL spring leads. The black
   // capsule starts stretching first, only then does content
   // cross-blur -- outgoing blurring/fading away, incoming
   // resolving from scale 0.90 + blur + fade. Head start is
   // short (30ms): at 70ms + the incoming delay window, an
   // idle->activity morph sat as an empty wide black capsule
   // with nothing in it (Gen's glitch screenshot). Reversals
   // skip the delay so interruption stays 1:1 with the finger.
   if(wasSettled)delay(45)
   morph.animateTo(1f,spring(dampingRatio=0.88f,stiffness=175f))
   previous=null}}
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
   // Expanded active primary collapses first (5s); the dormant
   // secondary then retires on the next pass.
   expanded&&!primaryDormant->{delay(5000);IslandStore.expanded.value=false}
   dormant->{delay(10000);IslandStore.retireDormant()}
   else->Unit}}
 val expandable=displayed is IslandState.Media||displayed is IslandState.Peek||
  displayed is IslandState.Timer||displayed is IslandState.Live||displayed is IslandState.Call
 // EVEN SIZES: one geometry per presentation tier, identical
 // for every activity, so switching activities never resizes
 // the pill. Compact is one size; minimal splits -- the shell
 // returns to the exact idle size around the camera and the
 // activity detaches into the round bubble beside it. Idle and
 // compact sizes come from IslandGeom (cutout plus padding),
 // shared with the service window tiers.
 val (idleWF,idleHF)=IslandGeom.idleSizeDp(idleMode,holeWDp,holeHDp,
  calibScaleX,calibScaleY,calibShape,privacyActive)
 val idleW=idleWF.dp
 val compactW=IslandGeom.compactWidthDp(holeWDp,calibScaleX).dp
 val compactHF=IslandGeom.pillHeightDp(holeHDp,calibScaleY)
 val pillH=compactHF.dp
 val idleH=idleHF.dp
 // Target geometry per presentation, shared by the shell spring
 // and BOTH morph layers: each layer renders at its own final
 // size (see MorphLayer), so content never reflows inside the
 // springing shell -- reflowing text/controls every frame was
 // the visible interaction jitter.
 // Explicit Pair(...) throughout: `371.dp to if/when{...}` does
 // not parse (a control-structure expression cannot be the right
 // operand of an infix call), which broke CI.
 fun sizeFor(s:IslandState,exp:Boolean,min:Boolean):Pair<Dp,Dp>{
  return when(s){
   is IslandState.Idle->Pair(idleW,idleH)
   is IslandState.Media->when{
    exp->Pair(371.dp,196.dp)
    min->Pair(idleW,idleH)
    else->Pair(compactW,pillH)}
   is IslandState.Timer->when{
    exp->Pair(371.dp,112.dp)
    min->Pair(idleW,idleH)
    else->Pair(compactW,pillH)}
   is IslandState.Live->when{
    !exp->Pair(compactW,pillH)
    isNavLive(s)->Pair(371.dp,128.dp)
    s.progress>=0->Pair(371.dp,140.dp)
    else->Pair(371.dp,128.dp)}
   is IslandState.Call->
    if(s.incoming||exp)Pair(371.dp,128.dp) else Pair(compactW,pillH)
   is IslandState.Assistant->Pair(371.dp,
    if(s.response.isNotBlank())200.dp else 150.dp)
   is IslandState.Peek->Pair(371.dp,when{
    !exp->84.dp
    s.actions.isNotEmpty()->176.dp
    s.text.isBlank()->116.dp
    else->140.dp})
   // Charging compact peek: the capsule widens to ~320 wide
   // (bolt+battery left, green percent right), holds briefly,
   // then collapses back -- never a tall banner.
   is IslandState.Alert->if(s.label=="Charging")Pair(320.dp,pillH)
    else Pair(371.dp,84.dp)
   else->Pair(idleW,idleH)}}
 val (tw0,th)=sizeFor(displayed,shownExpanded,shownMinimal)
 val tw=minOf(tw0,maxWDp.dp)
 val big=shownExpanded||
  (displayed as? IslandState.Call)?.incoming==true||
  displayed is IslandState.Assistant||displayed is IslandState.Peek||
  (displayed as? IslandState.Alert)?.let{it.label!="Charging"}==true
 // ONE spring for width/height/radius. Switching specs when
 // `big` flips mid-flight reset velocity and read as jitter;
 // separate springs also let w/h/radius settle out of sync.
 // The window is fixed per tier (service side), so this spring
 // runs entirely inside it -- no per-frame window IPC.
 val spec=remember{spring<Dp>(dampingRatio=0.82f,stiffness=150f)}
 // Deferred reads: keep the animation States undelegated and read
 // .value only inside layout/graphicsLayer/draw lambdas below.
 // Delegated `by` reads here subscribed this whole composable to
 // every spring frame, so each morph frame recomposed the entire
 // pill (both content layers, text, glass setup, gesture lambdas)
 // just to resize the shell. Now a morph frame is layout+draw
 // only -- zero recomposition -- which is where the jank/RAM went.
 val wState=animateDpAsState(tw,spec,label="w")
 val hState=animateDpAsState(th,spec,label="h")
 val targetRadius=if(big)44.dp else th/2
 val radiusState=animateDpAsState(targetRadius,spec,label="r")
 var pressed by remember{mutableStateOf(false)}
 val pressScale by animateFloatAsState(if(pressed&&!big)0.98f else 1f,
  spring(dampingRatio=0.82f,stiffness=380f),label="press")
 // Central exclusion zone: physical hole (calibrated) + clearance.
 // No glyph/text may render inside it -- the lens hides it (Gen's
 // S24 photos: title/countdown/label ran under the camera).
 val holeGuardDp=(maxOf(holeWDp,holeHDp)*calibScaleX).coerceIn(16f,30f)+12f
 val ctx0=LocalContext.current
 fun openApp(){val d=displayed
  val intent=when(d){is IslandState.Peek->d.openIntent
   is IslandState.Live->d.openIntent;is IslandState.Timer->d.openIntent;else->null}
  val pkg=when(d){is IslandState.Media->d.pkg;is IslandState.Peek->d.pkg
   is IslandState.Live->d.pkg;is IslandState.Timer->d.pkg
   is IslandState.Call->d.pkg;else->""}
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
  haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove);when{
  IslandStore.minimal.value->IslandStore.minimal.value=false
  displayed is IslandState.Alert->IslandStore.dismissTransient()
  displayed is IslandState.Assistant->com.gentastic.isle.assistant.AssistantEngine.stop()
  displayed is IslandState.Idle->Unit // idle tap does nothing
  else->openApp()}})
 val longH by rememberUpdatedState({
  haptics.performHapticFeedback(HapticFeedbackType.LongPress);when{
  expandable->IslandStore.expanded.value=!IslandStore.expanded.value
  // Holding the empty island: a slight left-right spring
  // wiggle and nothing else -- no expand, no card. A nudge to
  // one side, then an under-damped spring back through centre
  // with decaying overshoot. Layer-phase offset only.
  displayed is IslandState.Idle->{
   wiggleJob?.cancel()
   wiggleJob=wiggleScope.launch{
    wiggle.animateTo(4f,tween(70))
    wiggle.animateTo(0f,spring(dampingRatio=0.16f,stiffness=650f))}}
  else->Unit}})
 val downH by rememberUpdatedState({
  haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove);when{
  // Swipe down on the expanded island does nothing; on the
  // empty island it also does nothing.
  IslandStore.expanded.value->Unit
  expandable->IslandStore.expanded.value=true
  else->Unit}})
 val upH by rememberUpdatedState({
  haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove);when{
  IslandStore.expanded.value->IslandStore.expanded.value=false
  // Swipe up on compact media/timer shrinks to minimal.
  !IslandStore.minimal.value&&(displayed is IslandState.Media||
   displayed is IslandState.Timer)->IslandStore.minimal.value=true
  displayed is IslandState.Assistant->com.gentastic.isle.assistant.AssistantEngine.stop()
  displayed is IslandState.Peek||
   displayed is IslandState.Alert->IslandStore.dismissTransient()
  else->Unit}})
 val sideH by rememberUpdatedState<(Int)->Unit>({ _->
  haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove);when{
  displayed is IslandState.Peek||
   displayed is IslandState.Alert->IslandStore.dismissTransient()
  else->IslandStore.focusNext()}})
 // Detached minimal bubble: the primary activity itself when
 // it has shrunk to minimal, else the secondary activity beside
 // a compact primary. One bubble, one size per kind (round, or
 // wider for a timer countdown). It is placed from the shell
 // centre (see root below), never in a row that could pull the
 // shell off the camera.
 val bubbleState=if(shownMinimal)displayed else secondary?.takeIf{!big&&
  (displayed as? IslandState.Alert)?.label!="Charging"}
 // True circle for every kind: diameter is the pill height,
 // never a wider oval for a countdown.
 val bubbleWDp=if(bubbleState!=null)compactHF else null
 // Bubble enter/exit fraction on the shell spring spec: scale,
 // alpha and glyph blur all read it in the layer phase. The
 // bubble keeps its last width while shrinking out so it does
 // not snap narrower the frame the activity ends.
 // Plain holder, not snapshot state: written during
 // composition, read in the layout phase.
 val lastBubbleW=remember{floatArrayOf(37f)}
 lastBubbleW[0]=compactHF
 // Slightly under-damped: the overshoot past 1 is the droplet
 // snap-off recoil, the undershoot on merge pulls it into the shell.
 val bubbleFrac=animateFloatAsState(if(bubbleState!=null)1f else 0f,
  spring(dampingRatio=0.68f,stiffness=165f),label="bubble")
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
 LaunchedEffect(bubbleState){if(bubbleState==null){
  delay(850);if(bubbleState==null)lastBubble=null}}
 val bubbleGlyph=bubbleState?:lastBubble
 // Glyph blur morph when the bubble's activity swaps in place
 // (tap-switch: old primary drops into the bubble) instead of an
 // instant glyph cut. Read in the layer phase only.
 val bubbleGlyphMorph=remember{Animatable(1f)}
 var lastBubbleGlyphKey by remember{mutableStateOf<String?>(null)}
 LaunchedEffect(bubbleGlyph?.key){
  val k=bubbleGlyph?.key
  if(k!=null&&lastBubbleGlyphKey!=null&&k!=lastBubbleGlyphKey&&
   bubbleState!=null){
   bubbleGlyphMorph.snapTo(0f)
   bubbleGlyphMorph.animateTo(1f,spring(dampingRatio=0.88f,stiffness=175f))}
  if(k!=null)lastBubbleGlyphKey=k}
 val rootCoords=remember{CoordsHolder()}
 // Privacy indicator placement. Idle (and big cards, where an
 // outside circle would leave the screen): inside the shell's
 // right edge. Compact activity: just outside the right edge
 // (past the bubble when one is present) in a small black
 // circle. The offset of the indicator centre from the shell's
 // right edge springs between those anchors on the shell spec,
 // so idle -> activity carries the dot out through the edge
 // instead of popping; the black disc fades in as it leaves.
 val privacyOutside=privacyActive&&displayed !is IslandState.Idle&&
  !big&&tw<=320.dp
 val privacyOffsetTarget=when{
  privacyOutside->(IslandGeom.rightExtraDp(bubbleWDp,false)+
   IslandGeom.SIDE_GAP_DP+IslandGeom.PRIVACY_CIRCLE_DP/2f).dp
  big->(-24f).dp
  else->(-16f).dp}
 val privacyOffset=animateDpAsState(privacyOffsetTarget,spec,label="privX")
 val privacyYTarget=if(big&&privacyActive)
  (IslandGeom.TOUCH_TOP_DP+24f).dp
  else(IslandGeom.TOUCH_TOP_DP+compactHF/2f).dp
 val privacyY=animateDpAsState(privacyYTarget,spec,label="privY")
 val privacyDisc=animateFloatAsState(if(privacyOutside)1f else 0f,
  spring(dampingRatio=0.82f,stiffness=150f),label="privDisc")
 // Indicator presence fades/scales on toggle only; composed
 // only while visible, so an idle island with no camera/mic/
 // location in use draws nothing extra.
 var privacyShown by remember{mutableStateOf(false)}
 val privacyAnim=remember{Animatable(0f)}
 LaunchedEffect(privacyActive){
  if(privacyActive){privacyShown=true
   privacyAnim.animateTo(1f,spring(dampingRatio=0.78f,stiffness=275f))}
  else if(privacyShown){
   privacyAnim.animateTo(0f,tween(160));privacyShown=false}}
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
 Box(Modifier.fillMaxSize()
  .onGloballyPositioned{rootCoords.c=it}
  .pointerInput(Unit){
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
    val centerX=(rootCoords.c?.size?.width?:0)/2f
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
        val inward=startRel!=0f&&(dx>0)!=(startRel>0)
        when{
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
   val sw=wState.value.toPx()*ps;val sh=hState.value.toPx()*ps
   val compactPx=compactHF.dp.toPx()
   val top=IslandGeom.TOUCH_TOP_DP.dp.toPx()+
    if(hState.value.toPx()<=compactPx+4.dp.toPx())
     (compactPx-hState.value.toPx())/2f else 0f
   val left=size.width/2f-sw/2f+wiggle.value.dp.toPx()
   val r=minOf(radiusState.value.toPx(),sh/2f)
   for(i in 4 downTo 1){val grow=i*1.8.dp.toPx()
    drawRoundRect(Color.Black.copy(alpha=0.032f),
     Offset(left-grow,top-grow*0.35f+i*1.1.dp.toPx()),
     Size(sw+grow*2f,sh+grow*1.1f),CornerRadius(r+grow,r+grow))}}
  // Flat opaque black shell in every presentation, with a very
  // thin hairline boundary. Placed by layout from the root centre;
  // wiggle/press are layer-phase transforms, so a morph or
  // wiggle frame is layout+draw only, zero recomposition.
  Box(Modifier.layout{measurable,constraints->
    val sw=wState.value.roundToPx();val sh=hState.value.roundToPx()
    val placeable=measurable.measure(Constraints.fixed(sw,sh))
    val rw=if(constraints.maxWidth==Constraints.Infinity)sw
     else constraints.maxWidth
    val rh=if(constraints.maxHeight==Constraints.Infinity)sh
     else constraints.maxHeight
    // Centre-pin compact/idle/minimal shells on the lens:
    // idle exact-fit height is shorter than compact, so
    // top-pinning put its centre above the camera. Big
    // cards keep the top pin.
    val compactPx=compactHF.dp.roundToPx()
    val topPx=IslandGeom.TOUCH_TOP_DP.dp.roundToPx()+
     if(sh<=compactPx+4)(compactPx-sh)/2 else 0
    layout(rw,rh){placeable.place((rw-sw)/2,topPx)}}){
  Box(Modifier.fillMaxSize()
   .graphicsLayer{scaleX=pressScale;scaleY=pressScale
    translationX=wiggle.value.dp.toPx()
    // Press squish pinned to the top edge: centre origin moved
    // the shell off the camera hole while touching it.
    transformOrigin=TransformOrigin(0.5f,0f)
    // Radius never exceeds half the CURRENT height: on collapse
    // the radius spring raced to 18.5dp while height was still
    // ~150dp, squaring the corners mid-morph.
    shape=RoundedCornerShape(minOf(radiusState.value,hState.value/2));clip=true}
   .background(Color.Black)
   .drawWithContent{drawContent()
    val swd=maxOf(1f,0.5.dp.toPx())
    val r=minOf(radiusState.value.toPx(),hState.value.toPx()/2f)
    drawRoundRect(Color.White.copy(alpha=0.15f),
     Offset(swd/2f,swd/2f),Size(size.width-swd,size.height-swd),
     CornerRadius(r,r),style=Stroke(swd))},
   contentAlignment=Alignment.Center){
   // Shared-element glide: media art + waveform are the SAME
   // elements in compact and expanded -- they travel and resize
   // between slots instead of cross-blurring. During a media
   // expand/collapse both content layers hide their copy and
   // one glide layer moves art/waveform on the morph curve.
   val glideFrom=previous?.takeIf{(old,oe,om)->
    old is IslandState.Media&&displayed is IslandState.Media&&
    oe!=shownExpanded&&!om&&!shownMinimal}
   previous?.let{(old,oldExpanded,oldMinimal)->
    val (pw,ph)=sizeFor(old,oldExpanded,oldMinimal)
    MorphLayer(morph,false,old,oldExpanded,oldMinimal,
     minOf(pw,maxWDp.dp),ph){
     Content(old,oldExpanded,false,oldMinimal,holeGuardDp,
      hideShared=glideFrom!=null)}}
   MorphLayer(morph,true,displayed,shownExpanded,shownMinimal,tw,th){
    Content(displayed,shownExpanded,true,shownMinimal,holeGuardDp,
     hideShared=glideFrom!=null)}
   glideFrom?.let{(_,fromExpanded,_)->
    SharedMediaGlide(morph,displayed as IslandState.Media,
     fromExpanded,compactW)}}}
  // Metaball neck between shell cap and bubble while the droplet
  // splits/merges (WaterDrop.DropletNeck): drawn after the shell,
  // under the bubble, flat opaque black. Draw-phase only, and it
  // reads nothing once detached/absent, so idle redraw stays zero.
  DropletNeck(bubbleFrac,wState,hState,lastBubbleW[0],compactHF,
   IslandGeom.TOUCH_TOP_DP,IslandGeom.SIDE_GAP_DP,wiggle)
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
     val bw=lastBubbleW[0].dp.roundToPx();val bh=pillH.roundToPx()
     val pad=hitPadDp.dp.roundToPx()
     val placeable=measurable.measure(
      Constraints.fixed(bw+pad*2,bh+pad*2))
     val rw=if(constraints.maxWidth==Constraints.Infinity)bw
      else constraints.maxWidth
     val rh=if(constraints.maxHeight==Constraints.Infinity)bh
      else constraints.maxHeight
     val shellRight=rw/2f+wState.value.roundToPx()/2f
     val x=dropletBubbleLeftPx(shellRight,bw.toFloat(),
      IslandGeom.SIDE_GAP_DP.dp.toPx(),bubbleFrac.value)
     layout(rw,rh){placeable.place((x-pad).toInt(),
      IslandGeom.TOUCH_TOP_DP.dp.roundToPx()-pad)}}
    .clickable(interactionSource=remember{MutableInteractionSource()},
     indication=null,enabled=sec!=null&&!big){
     haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
     if(shownMinimal)IslandStore.minimal.value=false
     else if(sec!=null)IslandStore.focusActivity(sec.key)},
    contentAlignment=Alignment.Center){
   Box(Modifier.size(pillH)
    .graphicsLayer{
     val f=bubbleFrac.value
     scaleX=dropletScaleX(f);scaleY=dropletScaleY(f)
     // Opaque almost immediately: a translucent grey droplet over
     // the wallpaper breaks the flat-black shell it budded from.
     alpha=(f*3f).coerceIn(0f,1f)
     translationX=wiggle.value.dp.toPx()
     transformOrigin=TransformOrigin(0.5f,0.5f)}
    .drawBehind{val f=bubbleFrac.value.coerceIn(0f,1f)
     if(f>0.01f)for(i in 3 downTo 1){val grow=i*1.6.dp.toPx()
      drawCircle(Color.Black.copy(alpha=0.04f*f),
       size.minDimension/2f+grow,
       Offset(size.width/2f,size.height/2f+i*1.0.dp.toPx()))}}
    .clip(CircleShape).background(Color.Black)
    .drawWithContent{drawContent()
     val f=bubbleFrac.value.coerceIn(0f,1f)
     if(f>0.01f){val swd=maxOf(1f,0.5.dp.toPx())
      drawCircle(Color.White.copy(alpha=0.15f*f),
       size.minDimension/2f-swd/2f,center,style=Stroke(swd))}},
    contentAlignment=Alignment.Center){
    // Glyph blur morph as the bubble splits off / merges back /
    // swaps activity: layer-phase reads, 0.5dp-quantized cached
    // effect, null once settled or invisible, so idle cost stays
    // zero. Blur is on the glyph only, inside the crisp shell.
    bubbleGlyph?.let{glyph->Box(Modifier.graphicsLayer{
     val f=bubbleFrac.value.coerceIn(0f,1f)
     val g=bubbleGlyphMorph.value.coerceIn(0f,1f)
     alpha=0.25f+0.75f*g
     val splitBlur=if(f<=0.01f||f>=0.99f)0f else 6f*(1f-f)*(1f-f)
     val blurDp=maxOf(splitBlur,7f*(1f-g)*(1f-g))
     val step=(blurDp/0.5f).toInt()
     renderEffect=if(step<=0){bubbleBlurCache.step=-1
      bubbleBlurCache.effect=null;null}
      else{if(bubbleBlurCache.step!=step){val r=(step*0.5f).dp.toPx()
        bubbleBlurCache.step=step
        bubbleBlurCache.effect=BlurEffect(r,r,TileMode.Decal)}
       bubbleBlurCache.effect}}){MinimalGlyph(glyph,pillH)}}}}}
  // Privacy indicator: green dot for camera, orange for mic
  // (green wins when both), location arrow beside it. Inside
  // the idle shell's right edge; outside a compact activity in
  // its own small black circle. Static shapes, drawn once per
  // toggle -- no per-frame work while it sits there.
  if(privacyShown)Box(Modifier.layout{measurable,constraints->
    val d=IslandGeom.PRIVACY_CIRCLE_DP.dp.roundToPx()
    val placeable=measurable.measure(Constraints.fixed(d,d))
    val rw=if(constraints.maxWidth==Constraints.Infinity)d
     else constraints.maxWidth
    val rh=if(constraints.maxHeight==Constraints.Infinity)d
     else constraints.maxHeight
    val cx=rw/2+wState.value.roundToPx()/2+privacyOffset.value.roundToPx()
    layout(rw,rh){placeable.place(cx-d/2,
     privacyY.value.roundToPx()-d/2)}}){
  Box(Modifier.fillMaxSize()
   .graphicsLayer{
    val a=privacyAnim.value.coerceIn(0f,1f)
    alpha=a;scaleX=0.7f+0.3f*a;scaleY=0.7f+0.3f*a
    translationX=wiggle.value.dp.toPx()}
   .drawBehind{val d=privacyDisc.value.coerceIn(0f,1f)
    if(d>0.01f)for(i in 3 downTo 1){val grow=i*1.4.dp.toPx()
     drawCircle(Color.Black.copy(alpha=0.04f*d),
      size.minDimension/2f+grow,
      Offset(size.width/2f,size.height/2f+i*0.9.dp.toPx()))}}
   .clip(CircleShape)
   .background(Color.Black.copy(alpha=privacyDisc.value))
   .drawWithContent{drawContent()
    val d=privacyDisc.value.coerceIn(0f,1f)
    if(d>0.01f){val swd=maxOf(1f,0.5.dp.toPx())
     drawCircle(Color.White.copy(alpha=0.15f*d),
      size.minDimension/2f-swd/2f,center,style=Stroke(swd))}},
   contentAlignment=Alignment.Center){
   PrivacyGlyphs(privacy.camera,privacy.mic,privacy.location)}}}}
private class CoordsHolder{var c:LayoutCoordinates?=null}
/** Shared art/waveform glide between compact and expanded media.
 * Positions are shell-absolute dp (compact slots vs expanded
 * header row); interpolation reads morph in the layout/layer
 * phase only -- zero recomposition per frame. Art scales
 * 24->56 from its top-left corner, waveform travels to the
 * trailing header slot and grows 14->18. */
@Composable private fun SharedMediaGlide(
 morph:Animatable<Float,AnimationVector1D>,s:IslandState.Media,
 fromExpanded:Boolean,compactW:Dp){
 fun lerp(a:Float,b:Float,t:Float)=a+(b-a)*t
 val artBlur=remember{MorphBlurCache()}
 val waveBlur=remember{MorphBlurCache()}
 Box(Modifier.fillMaxSize()){
  Box(Modifier.layout{measurable,_->
    val p=morph.value.coerceIn(0f,1f);val e=p*p*(3f-2f*p)
    val t=if(fromExpanded)1f-e else e
    val placeable=measurable.measure(Constraints.fixed(
     56.dp.roundToPx(),56.dp.roundToPx()))
    layout(placeable.width,placeable.height){
     placeable.place(lerp(14f,18f,t).dp.roundToPx(),
      lerp(6.5f,18f,t).dp.roundToPx())}}
   .graphicsLayer{val p=morph.value.coerceIn(0f,1f)
    val e=p*p*(3f-2f*p);val t=if(fromExpanded)1f-e else e
    val sc=lerp(24f/56f,1f,t);scaleX=sc;scaleY=sc
    transformOrigin=TransformOrigin(0f,0f)
    setBlur(artBlur,5f*4f*p*(1f-p))}){
   TrackArt(s,56.dp)}
  Box(Modifier.layout{measurable,_->
    val p=morph.value.coerceIn(0f,1f);val e=p*p*(3f-2f*p)
    val t=if(fromExpanded)1f-e else e
    val placeable=measurable.measure(Constraints.fixed(
     18.dp.roundToPx(),18.dp.roundToPx()))
    layout(placeable.width,placeable.height){
     placeable.place(
      lerp(compactW.value-32f,335f,t).dp.roundToPx(),
      lerp(11.5f,37f,t).dp.roundToPx())}}
   .graphicsLayer{val p=morph.value.coerceIn(0f,1f)
    val e=p*p*(3f-2f*p);val t=if(fromExpanded)1f-e else e
    val sc=lerp(14f/18f,1f,t);scaleX=sc;scaleY=sc
    transformOrigin=TransformOrigin(0f,0f)
    setBlur(waveBlur,4f*4f*p*(1f-p))}){
   Wave(s.playing,18.dp)}}}
private class MorphBlurCache{var step=-1;var effect:BlurEffect?=null}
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
 incoming:Boolean,state:IslandState,expanded:Boolean,minimal:Boolean,
 w:Dp,h:Dp,content:@Composable ()->Unit){
 // Plain holder, not snapshot state: written from the layer phase,
 // must never invalidate composition.
 val blurCache=remember{MorphBlurCache()}
 val m:Modifier=Modifier.fillMaxSize().graphicsLayer{
  val p=morph.value.coerceIn(0f,1f)
  // Apple resolves content before the shell settles: outgoing is
  // gone by p=0.55, incoming smoothsteps in 0.15..0.75 -- no 50/50
  // double-exposure ghost at mid-morph.
  // Incoming waits briefly, then fades in smoothstep while
  // unblurring and growing 0.90 -> 1.00 -- iOS content resolves
  // INTO the already-moving shell, never ahead of it. The two
  // alpha curves OVERLAP (incoming 0.05..0.65, outgoing gone by
  // 0.60): the old 0.18-delay / gone-by-0.45 pairing dipped
  // both layers near zero at mid-morph, so every change flashed
  // an empty wide black shell (Gen: "any change... touching it,
  // it glitches like this; always has been"). Apple never lets
  // the island go visually empty mid-transition.
  val a=if(incoming){val t=((p-0.08f)/0.70f).coerceIn(0f,1f);t*t*(3f-2f*t)}
   else{val t=(p/0.68f).coerceIn(0f,1f);1f-t*t*(3f-2f*t)}
  alpha=a
  val e=p*p*(3f-2f*p)
  val sc=if(incoming)0.88f+0.12f*e else 1f-0.12f*e
  scaleX=sc;scaleY=sc;transformOrigin=TransformOrigin(0.5f,0f)
  translationY=if(incoming)(1f-e)*8.dp.toPx() else -e*5.dp.toPx()
  // No blur pass on an invisible layer: incoming is alpha 0 until
  // p=0.15 (where its blur is near max) and outgoing is alpha 0
  // from p=0.55 while the spring still settles -- both used to
  // pay a full offscreen BlurEffect pass for zero visible pixels
  // on every morph. Visible frames keep the exact same blur.
  val blurDp=if(a<=0.01f)0f else 12f*if(incoming)(1f-p)*(1f-p) else p*p
  val step=(blurDp/0.5f).toInt()
  renderEffect=if(step<=0){blurCache.step=-1;blurCache.effect=null;null}
   else{if(blurCache.step!=step){val r=(step*0.5f).dp.toPx()
     blurCache.step=step;blurCache.effect=BlurEffect(r,r,TileMode.Decal)}
    blurCache.effect}}
 // Compact/minimal: slim padding so slots clear the hole guard;
 // big cards: roomier, content starts below the top slot row.
 val bigLayer=expanded||state is IslandState.Peek||
  state is IslandState.Assistant||
  (state is IslandState.Alert&&state.label!="Charging")||
  (state as? IslandState.Call)?.incoming==true||(state is IslandState.Call&&expanded)
 val padH=when{minimal->0.dp;bigLayer->18.dp;else->14.dp}
 val padV=when{minimal->0.dp;state is IslandState.Peek&&!expanded->6.dp;bigLayer->12.dp;else->4.dp}
 // Content measured ONCE at its final size, top-anchored and
 // clipped by the springing shell (Apple: content resolves,
 // shell reveals it). Measuring at the animated shell size
 // reflowed text, slots and controls every morph frame.
 Box(m,contentAlignment=Alignment.TopCenter){
  Box(Modifier.requiredSize(w,h).padding(horizontal=padH,vertical=padV),
   contentAlignment=Alignment.Center){content()}}}
/** Leading/trailing slots either side of the camera hole: the centre
 * spacer is holeGuardDp wide and always empty, so no content can
 * render under the lens. Slot content is width-constrained to its
 * side (text ellipsises instead of crossing the hole). */
@Composable private fun HoleSlots(holeGuardDp:Float,
 leading:@Composable BoxScope.()->Unit,trailing:@Composable BoxScope.()->Unit){
 Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
  Box(Modifier.weight(1f),contentAlignment=Alignment.CenterStart){leading()}
  Spacer(Modifier.width(holeGuardDp.dp))
  Box(Modifier.weight(1f),contentAlignment=Alignment.CenterEnd){trailing()}}}
@Composable private fun Content(s:IslandState,expanded:Boolean,interactive:Boolean,
 minimal:Boolean=false,holeGuardDp:Float=31f,hideShared:Boolean=false){
 val ctx=LocalContext.current
 when(s){
  is IslandState.Idle->Unit // pure black, camera alone (Apple idle)
  // Minimal: shell is back at exact idle size, empty black
  // around the camera; the glyph lives in the detached bubble.
  is IslandState.Media->if(minimal)Unit
   else if(expanded)MediaExpanded(s,interactive,holeGuardDp,hideShared)
   else HoleSlots(holeGuardDp,
    {if(hideShared)Spacer(Modifier.size(24.dp)) else TrackArt(s,24.dp)},
    {if(hideShared)Spacer(Modifier.width(18.dp).height(14.dp))
     else Wave(s.playing)})
  is IslandState.Timer->if(minimal)Unit
   else if(expanded)TimerExpanded(s,interactive,holeGuardDp)
   else HoleSlots(holeGuardDp,
    {TimerClockIcon(s,20.dp)},
    {TimerText(s,14.sp)})
  is IslandState.Peek->Column(Modifier.fillMaxWidth()){
   // Top row slots either side of the hole; title/text below it.
   HoleSlots(holeGuardDp,{AppIcon(s.pkg)},
    {Text("›",color=Color.White.copy(alpha=0.6f),fontSize=20.sp)})
   Spacer(Modifier.height(4.dp))
   Text(s.title,color=Color.White,fontSize=15.sp,fontWeight=FontWeight.SemiBold,
    maxLines=1,overflow=TextOverflow.Ellipsis)
   if(s.text.isNotBlank())Text(s.text,color=Color.White.copy(alpha=0.6f),fontSize=13.sp,
    maxLines=if(expanded)3 else 1,overflow=TextOverflow.Ellipsis)
   if(expanded&&s.actions.isNotEmpty()){Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
     s.actions.forEach{(label,intent)->
      GlassButton(label,interactive){try{intent.send()}catch(e:Exception){}
       IslandStore.dismissTransient(s)}}}}}
  is IslandState.Live->if(expanded)LiveExpanded(s,holeGuardDp)
   else LiveCompact(s,holeGuardDp)
  is IslandState.Alert->if(s.label=="Charging")HoleSlots(holeGuardDp,
   {ChargingGlyph(s.value.removeSuffix("%").toIntOrNull()?:0)},
   {Text(s.value,color=Color(0xFF30D158),fontSize=15.sp,
     fontWeight=FontWeight.SemiBold,style=Tabular,maxLines=1)})
  else HoleSlots(holeGuardDp,
   {Row(verticalAlignment=Alignment.CenterVertically){
     IosGlyph(when{	s.label.contains("lock",true)->IosIconKind.Shield
      s.label.contains("Silent",true)||s.label.contains("Vibrate",true)||
       s.label.contains("Ring",true)||s.label.contains("Disturb",true)->IosIconKind.Bell
      s.label.contains("Charging",true)||s.label.contains("battery",true)->IosIconKind.Battery
      else->IosIconKind.Sparkle},Color.White,Modifier.size(18.dp))
     Spacer(Modifier.width(8.dp))
     Text(s.label,color=Color.White,fontSize=15.sp,fontWeight=FontWeight.SemiBold,
      maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f,false))}},
   {if(s.value.isNotBlank())Text(s.value,color=Color(0xFF30D158),fontSize=15.sp,
     fontWeight=FontWeight.SemiBold,maxLines=1)})
  is IslandState.Call->if(s.incoming||expanded){
   // Apple expanded call: contact left, decline/answer circles right.
   Column(Modifier.fillMaxWidth()){
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
     AppIcon(s.pkg);Spacer(Modifier.width(12.dp))
     Column(Modifier.weight(1f)){
      Text(s.name.ifBlank{"Call"},color=Color.White,fontSize=17.sp,
       fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
      if(s.incoming)Text("mobile",color=Color.White.copy(alpha=0.6f),fontSize=13.sp)
      else if(s.startedAtMs>0)ElapsedText(s.startedAtMs)}
     s.decline?.let{pi->CallButton(IosIconKind.Close,Color(0xFFFF453A),interactive){
       try{pi.send()}catch(e:Exception){}};Spacer(Modifier.width(14.dp))}
     if(s.incoming)s.answer?.let{pi->
      CallButton(IosIconKind.Phone,Color(0xFF30D158),interactive){
       try{pi.send()}catch(e:Exception){}}}}}}
   else HoleSlots(holeGuardDp,
    {IosGlyph(IosIconKind.Phone,Color(0xFF30D158),Modifier.size(16.dp))},
    {if(s.startedAtMs>0)ElapsedText(s.startedAtMs)})
  is IslandState.Assistant->Column(Modifier.fillMaxWidth(),
   horizontalAlignment=Alignment.CenterHorizontally){
   HoleSlots(holeGuardDp,
    {IosGlyph(IosIconKind.Sparkle,Color(0xFFBF5AF2),Modifier.size(22.dp))},
    {IosGlyph(IosIconKind.Mic,
      if(s.phase=="listening")Color(0xFF30D158) else Color.White,
      Modifier.size(20.dp))})
   Spacer(Modifier.height(8.dp))
   when{
    s.response.isNotBlank()->{
     if(s.transcript.isNotBlank()){
      Text(s.transcript,color=Color.White.copy(alpha=0.55f),fontSize=13.sp,
       maxLines=1,overflow=TextOverflow.Ellipsis)
      Spacer(Modifier.height(4.dp))}
     Text(s.response,color=Color.White,fontSize=16.sp,lineHeight=21.sp,
      maxLines=4,overflow=TextOverflow.Ellipsis)}
    s.phase=="thinking"->{
     Text(s.transcript.ifBlank{"Thinking…"},color=Color.White,
      fontSize=17.sp,fontWeight=FontWeight.SemiBold,maxLines=2,
      overflow=TextOverflow.Ellipsis)
     Spacer(Modifier.height(8.dp));Wave(true)}
    else->{
     Text(s.transcript.ifBlank{"Listening…"},color=Color.White,
      fontSize=17.sp,fontWeight=FontWeight.SemiBold,maxLines=2,
      overflow=TextOverflow.Ellipsis)
     Spacer(Modifier.height(8.dp));LevelWave(s.level)}}}
  else->Unit}}
/** Mic-level wave: bars track the live RMS from the recognizer. */
@Composable private fun LevelWave(level:Float){
 val anim by animateFloatAsState(level.coerceIn(0.05f,1f),
  spring(dampingRatio=0.68f,stiffness=450f),label="level")
 Row(horizontalArrangement=Arrangement.spacedBy(3.dp),
  verticalAlignment=Alignment.CenterVertically){
  listOf(0.45f,0.8f,1f,0.7f,0.4f).forEach{f->
   Box(Modifier.width(3.5.dp).height((4f+20f*anim*f).dp)
    .clip(RoundedCornerShape(2.dp)).background(Color(0xFF30D158)))}}}
/** Apple charging leading slot: green bolt + battery outline
 * whose green fill is the actual charge level. Drawn, no emoji,
 * no font glyph. Static -- zero redraws while it peeks. */
@Composable private fun ChargingGlyph(pct:Int){
 val green=Color(0xFF30D158)
 Canvas(Modifier.width(58.dp).height(18.dp)){
  val w=size.width;val h=size.height
  // Bolt (SF bolt.fill silhouette).
  val bolt=Path().apply{
   moveTo(w*0.20f,0f);lineTo(w*0.04f,h*0.56f);lineTo(w*0.15f,h*0.56f)
   lineTo(w*0.09f,h);lineTo(w*0.30f,h*0.42f);lineTo(w*0.19f,h*0.42f)
   close()}
  drawPath(bolt,green)
  // Battery: outline + terminal nub + proportional fill.
  val bx=w*0.40f;val bw=w*0.52f;val by=h*0.18f;val bh=h*0.64f
  drawRoundRect(Color.White.copy(alpha=0.45f),Offset(bx,by),
   androidx.compose.ui.geometry.Size(bw,bh),
   androidx.compose.ui.geometry.CornerRadius(bh*0.32f,bh*0.32f),
   style=androidx.compose.ui.graphics.drawscope.Stroke(width=h*0.09f))
  drawRoundRect(Color.White.copy(alpha=0.45f),
   Offset(bx+bw+w*0.015f,h*0.38f),
   androidx.compose.ui.geometry.Size(w*0.035f,h*0.24f),
   androidx.compose.ui.geometry.CornerRadius(h*0.06f,h*0.06f))
  val fill=(pct.coerceIn(0,100)/100f)*(bw-h*0.22f)
  if(fill>0f)drawRoundRect(green,Offset(bx+h*0.11f,by+h*0.11f),
   androidx.compose.ui.geometry.Size(fill,bh-h*0.22f),
   androidx.compose.ui.geometry.CornerRadius(bh*0.22f,bh*0.22f))}}

/** Navigation Live Activity (Maps/Waze/...). The data slice
 * decomposes the notification into heading/eta/distance/
 * routeProgress; detection also accepts a nav package so a post
 * that arrives without the decomposition still renders as nav
 * (parsed from title/text below) instead of falling back to the
 * generic renderer that showed route progress as "1%" or
 * truncated "Arrive 7:53 pm" to "Arriv…" in the trailing slot. */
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
 val instruction=s.headingText.ifBlank{
  lead?.groupValues?.get(2)?.trim()?:s.title}
  .ifBlank{"Navigation"}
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
  // Arrow pointing up, unit coords: head + shaft as one polygon.
  val pts=listOf(0f to -1f,0.62f to -0.18f,0.24f to -0.18f,
   0.24f to 0.92f,-0.24f to 0.92f,-0.24f to -0.18f,-0.62f to -0.18f)
  val path=Path()
  pts.forEachIndexed{i,(x,y)->
   val rx=cx+(x*c-y*sn)*r;val ry=cy+(x*sn+y*c)*r
   if(i==0)path.moveTo(rx,ry) else path.lineTo(rx,ry)}
  path.close();drawPath(path,color)}}
/** Compact nav: manoeuvre arrow + distance-to-turn (or compass
 * heading) leading, ETA trailing. Never route progress, never a
 * truncated raw string: both tokens are slot-sized and set
 * softWrap=false so they cannot ellipsise mid-word. */
@Composable private fun LiveCompact(s:IslandState.Live,holeGuardDp:Float){
 if(!isNavLive(s)){
  HoleSlots(holeGuardDp,{AppIcon(s.pkg)},
   {Text(if(s.progress in 1..100)"${s.progress}%"
     else s.text.ifBlank{s.title},
     color=Color(0xFF30D158),fontSize=15.sp,style=Tabular,
     fontWeight=FontWeight.SemiBold,maxLines=1,
     overflow=TextOverflow.Ellipsis)})
  return}
 val nav=navInfo(s)
 HoleSlots(holeGuardDp,
  {Row(verticalAlignment=Alignment.CenterVertically){
    NavArrow(nav.directionDeg,Color(0xFF30D158),Modifier.size(18.dp))
    val lead=nav.distance.replace(" ","").ifBlank{nav.heading}
    if(lead.isNotBlank()){Spacer(Modifier.width(3.dp))
     Text(lead,color=Color.White,fontSize=12.sp,style=Tabular,
      fontWeight=FontWeight.SemiBold,maxLines=1,softWrap=false)}}},
  {val token=nav.eta.replace(" ","")
    .ifBlank{nav.remaining.replace(" ","")}
   if(token.isNotBlank())Text(token,color=Color(0xFF30D158),
    fontSize=if(token.length>6)13.sp else 15.sp,style=Tabular,
    fontWeight=FontWeight.SemiBold,maxLines=1,softWrap=false)})}
/** Expanded nav is a tight instruction card: manoeuvre + ETA on
 * the hole row, instruction below the lens, remaining distance,
 * route-progress bar. No mini-map placeholder, no empty black
 * slab (128dp, sized in sizeFor). Generic Live keeps its card. */
@Composable private fun LiveExpanded(s:IslandState.Live,holeGuardDp:Float){
 if(!isNavLive(s)){
  Column(Modifier.fillMaxWidth()){
   HoleSlots(holeGuardDp,{AppIcon(s.pkg)},
    {if(s.progress>=0)Text("${s.progress}%",
      color=Color(0xFF30D158),fontSize=15.sp,
      fontWeight=FontWeight.SemiBold,style=Tabular)})
   Spacer(Modifier.height(8.dp))
   Text(s.title,color=Color.White,fontSize=16.sp,
    fontWeight=FontWeight.SemiBold,maxLines=1,
    overflow=TextOverflow.Ellipsis)
   if(s.text.isNotBlank())Text(s.text,
    color=Color.White.copy(alpha=0.6f),fontSize=13.sp,maxLines=2,
    overflow=TextOverflow.Ellipsis)
   if(s.progress>=0){Spacer(Modifier.height(10.dp))
    ProgressBar(s.progress)}}
  return}
 val nav=navInfo(s)
 Column(Modifier.fillMaxWidth()){
  HoleSlots(holeGuardDp,
   {Row(verticalAlignment=Alignment.CenterVertically){
     NavArrow(nav.directionDeg,Color(0xFF30D158),Modifier.size(22.dp))
     val lead=nav.distance.ifBlank{nav.heading}
     if(lead.isNotBlank()){Spacer(Modifier.width(6.dp))
      Text(lead,color=Color.White,fontSize=14.sp,style=Tabular,
       fontWeight=FontWeight.SemiBold,maxLines=1,softWrap=false)}}},
   {if(nav.etaLabel.isNotBlank())Text(nav.etaLabel,
     color=Color(0xFF30D158),fontSize=15.sp,style=Tabular,
     fontWeight=FontWeight.SemiBold,maxLines=1,softWrap=false)})
  Spacer(Modifier.height(6.dp))
  Text(nav.instruction,color=Color.White,fontSize=17.sp,
   fontWeight=FontWeight.SemiBold,maxLines=2,
   overflow=TextOverflow.Ellipsis)
  val sub=listOf(nav.remaining,
   s.text.takeIf{it.isNotBlank()&&it!=nav.instruction&&
    it!=nav.eta&&it!=nav.etaLabel&&it!=nav.distance}.orEmpty())
   .filter{it.isNotBlank()}.distinct().joinToString(" · ")
  if(sub.isNotBlank()){Spacer(Modifier.height(2.dp))
   Text(sub,color=Color.White.copy(alpha=0.6f),fontSize=13.sp,
    maxLines=1,overflow=TextOverflow.Ellipsis)}
  if(s.routeProgress in 0..100){Spacer(Modifier.height(8.dp))
   ProgressBar(s.routeProgress)}}}
@Composable private fun ProgressBar(progress:Int){
 Box(Modifier.fillMaxWidth().height(4.dp)
  .clip(RoundedCornerShape(2.dp))
  .background(Color.White.copy(alpha=0.22f))){
  if(progress>0)Box(Modifier.fillMaxWidth(progress/100f).height(4.dp)
   .clip(RoundedCornerShape(2.dp)).background(Color(0xFF30D158)))}}
@Composable private fun MinimalGlyph(s:IslandState,diameter:Dp=37.dp){when(s){
 is IslandState.Media->TrackArt(s,diameter,circle=true)
 is IslandState.Timer->TimerClockIcon(s,23.dp)
 is IslandState.Call->IosGlyph(IosIconKind.Phone,Color(0xFF30D158),Modifier.size(15.dp))
 is IslandState.Live->if(isNavLive(s))
  NavArrow(navDirection(s.headingText.ifBlank{s.title}),
   Color(0xFF30D158),Modifier.size(18.dp)) else AppIcon(s.pkg)
 else->Text("•",color=Color.White,fontSize=14.sp)}}
@Composable private fun CallButton(kind:IosIconKind,bg:Color,interactive:Boolean,onClick:()->Unit){
 val haptics=LocalHapticFeedback.current
 Box(Modifier.size(48.dp).clip(CircleShape).background(bg)
  .clickable(interactionSource=remember{MutableInteractionSource()},indication=null,
   enabled=interactive){haptics.performHapticFeedback(HapticFeedbackType.LongPress);onClick()},
  contentAlignment=Alignment.Center){IosGlyph(kind,Color.White,Modifier.size(24.dp))}}
@Composable private fun ElapsedText(startMs:Long){
 var now by remember{mutableLongStateOf(System.currentTimeMillis())}
 LaunchedEffect(startMs){while(true){delay(1000);now=System.currentTimeMillis()}}
 val sec=((now-startMs)/1000).coerceAtLeast(0)
 Text(String.format("%d:%02d",sec/60,sec%60),color=Color(0xFF30D158),
  fontSize=15.sp,fontWeight=FontWeight.SemiBold,style=Tabular)}
/** Apple expanded Now Playing (371x196): 56dp artwork with
 * title/artist beside it and the waveform trailing, scrubber with
 * elapsed/remaining under its ends, centred transport controls.
 * The 6dp top spacer drops the title line below the camera hole's
 * bottom edge, so long titles ellipsise without crossing the lens. */
@Composable private fun MediaExpanded(s:IslandState.Media,interactive:Boolean,holeGuardDp:Float=31f,
 hideShared:Boolean=false){
 var tick by remember(s.title,s.positionMs){mutableLongStateOf(0L)}
 LaunchedEffect(s.title,s.playing,s.positionMs){tick=0L
  while(s.playing){delay(1000);tick+=1000}}
 val dur=s.durationMs
 var scrub by remember(s.title){mutableStateOf<Float?>(null)}
 val pos=if(scrub!=null&&dur>0)(dur*scrub!!).toLong()
  else (s.positionMs+tick).coerceAtLeast(0)
 Column(Modifier.fillMaxWidth()){
  Spacer(Modifier.height(6.dp))
  Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
   if(hideShared)Spacer(Modifier.size(56.dp)) else TrackArt(s,56.dp)
   Spacer(Modifier.width(14.dp))
   Box(Modifier.weight(1f)){TrackText(s.title,s.artist)}
   Spacer(Modifier.width(12.dp))
   if(hideShared)Spacer(Modifier.width(18.dp).height(18.dp))
   else Wave(s.playing,18.dp)}
  Spacer(Modifier.height(16.dp))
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
  Spacer(Modifier.height(8.dp))
  val ctx=LocalContext.current
  Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
   Row(verticalAlignment=Alignment.CenterVertically){
    ControlButton(IosIconKind.Prev,30.dp,48.dp,interactive){MediaControls.prev()}
    Spacer(Modifier.width(28.dp))
    ControlButton(if(s.playing)IosIconKind.Pause else IosIconKind.Play,
     38.dp,56.dp,interactive){MediaControls.playPause()}
    Spacer(Modifier.width(28.dp))
    ControlButton(IosIconKind.Next,30.dp,48.dp,interactive){MediaControls.next()}}
   // Output picker at the trailing edge of the transport row.
   Box(Modifier.align(Alignment.CenterEnd).size(48.dp).clip(CircleShape)
    .clickable(interactionSource=remember{MutableInteractionSource()},
     indication=null,enabled=interactive){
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
 val haptics=LocalHapticFeedback.current
 val interaction=remember{MutableInteractionSource()}
 val pressed by interaction.collectIsPressedAsState()
 val scale by animateFloatAsState(if(pressed)0.88f else 1f,
  spring(dampingRatio=0.68f,stiffness=450f),label="press")
 Box(Modifier.size(touch).clip(CircleShape)
  .clickable(interactionSource=interaction,indication=null,
   enabled=interactive){haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove);onClick()},
  contentAlignment=Alignment.Center){
  IosGlyph(kind,Color.White,Modifier.size(glyph).graphicsLayer{
   scaleX=scale;scaleY=scale})}}
@Composable private fun GlassButton(label:String,interactive:Boolean,onClick:()->Unit){
 // Apple expanded-island buttons: flat white-16% capsule, NO border
 // (the rim-brush outline was another visible boundary on black).
 Box(Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha=0.16f))
  .clickable(interactionSource=remember{MutableInteractionSource()},indication=null,
   enabled=interactive,onClick=onClick).padding(horizontal=16.dp,vertical=8.dp)){
  Text(label,color=Color.White,fontSize=14.sp,fontWeight=FontWeight.SemiBold)}}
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
   else Box(Modifier.width((size.value*0.34f).dp)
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
  p.snapTo(0f)
  p.animateTo(1f,spring(dampingRatio=0.84f,stiffness=215f))
  outgoing=null}}
 val cellH=(size.value*1.22f).dp
 Box(Modifier.width((size.value*0.62f).dp).height(cellH)
  .clip(RectangleShape),contentAlignment=Alignment.Center){
  outgoing?.let{old->Text(old.toString(),color=color,fontSize=size,
   fontWeight=FontWeight.SemiBold,style=Tabular,lineHeight=size,
   maxLines=1,softWrap=false,modifier=Modifier.graphicsLayer{
    val v=p.value.coerceIn(0f,1f);val e=v*v*(3f-2f*v)
    alpha=1f-e;translationY=e*size.value*0.95f.dp.toPx()
    val sc=1f-0.18f*e;scaleX=sc;scaleY=sc
    setBlur(outBlur,3.5f*v*v)})}
  Text(shown.toString(),color=color,fontSize=size,
   fontWeight=FontWeight.SemiBold,style=Tabular,lineHeight=size,
   maxLines=1,softWrap=false,modifier=Modifier.graphicsLayer{
    val v=p.value.coerceIn(0f,1f);val e=v*v*(3f-2f*v)
    alpha=0.15f+0.85f*e
    translationY=-(1f-e)*size.value*0.95f.dp.toPx()
    val sc=0.82f+0.18f*e;scaleX=sc;scaleY=sc
    setBlur(inBlur,3.5f*(1f-v)*(1f-v))})}}
/** Dynamic timer ring: an arc plus a hand, both driven by the
 * remaining fraction. The state carries no total, so the total
 * is the largest remaining seen for this timer; the fraction
 * then drains from there. Read in the draw phase and eased
 * between second ticks, so the hand sweeps instead of stepping. */
@Composable private fun TimerClockIcon(s:IslandState.Timer,iconSize:Dp){
 val unknown=(s.paused&&s.remainingMs<=0)||(!s.paused&&s.endsAtMs<=0)
 var now by remember{mutableLongStateOf(System.currentTimeMillis())}
 LaunchedEffect(s.endsAtMs,s.paused){
  if(!s.paused&&s.endsAtMs>0){while(true){
   now=System.currentTimeMillis();val left=s.endsAtMs-now
   if(left<=0)break
   delay(TimerDisplay.nextTickDelayMs(s.endsAtMs,now))}
   now=System.currentTimeMillis()}}
 val remMs=when{unknown->0L;s.paused->s.remainingMs
  else->(s.endsAtMs-now).coerceAtLeast(0L)}
 // Plain holder, not snapshot state: written during
 // composition, read for the fraction, never invalidates.
 val total=remember(s.endsAtMs,s.label,s.pkg){longArrayOf(0L)}
 if(remMs>total[0])total[0]=remMs
 val frac=when{unknown->0.72f;total[0]>0L->
  (remMs.toFloat()/total[0]).coerceIn(0f,1f);else->1f}
 val fracState=animateFloatAsState(frac,
  tween(950,easing=LinearEasing),label="timerFrac")
 val color=when{!unknown&&!s.paused&&remMs in 1..10000->
   Color(0xFFFF453A)
  s.paused&&!unknown->Color.White.copy(alpha=0.6f)
  else->Color(0xFFFF9F0A)}
 Canvas(Modifier.size(iconSize)){
  val f=fracState.value.coerceIn(0f,1f)
  val stroke=(size.minDimension*0.11f).coerceAtLeast(1.2.dp.toPx())
  val r=(size.minDimension-stroke)/2f;val c=center
  drawCircle(Color.White.copy(alpha=0.18f),r,c,style=Stroke(stroke))
  if(f>0.001f)drawArc(color,-90f,360f*f,false,
   Offset(c.x-r,c.y-r),Size(r*2f,r*2f),
   style=Stroke(stroke,cap=StrokeCap.Round))
  val ang=(-90f+360f*f)*0.017453292f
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
 Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
  CircleControl(if(s.paused)IosIconKind.Play else IosIconKind.Pause,
   Color.White.copy(alpha=0.16f),Color(0xFFFF9F0A),interactive){
   val pi=s.pauseAction
   if(pi!=null)try{pi.send()}catch(e:Exception){} else openClock()}
  Spacer(Modifier.width(12.dp))
  CircleControl(IosIconKind.Close,Color.White.copy(alpha=0.16f),
   Color.White,interactive){
   val pi=s.cancelAction
   if(pi!=null){try{pi.send()}catch(e:Exception){}
    IslandStore.removeActivity("timer")} else openClock()}
  Spacer(Modifier.weight(1f))
  Column(horizontalAlignment=Alignment.End){
   if(label!="Timer")Text(label,color=Color.White.copy(alpha=0.6f),
    fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis,
    modifier=Modifier.widthIn(max=180.dp))
   TimerText(s,44.sp,forceOrange=true)}}}
/** Filled circle control with a press shrink. */
@Composable private fun CircleControl(kind:IosIconKind,bg:Color,
 glyphColor:Color,interactive:Boolean,onClick:()->Unit){
 val haptics=LocalHapticFeedback.current
 val interaction=remember{MutableInteractionSource()}
 val pressed by interaction.collectIsPressedAsState()
 val scale by animateFloatAsState(if(pressed)0.9f else 1f,
  spring(dampingRatio=0.68f,stiffness=450f),label="circlePress")
 Box(Modifier.size(54.dp).graphicsLayer{scaleX=scale;scaleY=scale}
  .clip(CircleShape).background(bg)
  .clickable(interactionSource=interaction,indication=null,
   enabled=interactive){
   haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
   onClick()},contentAlignment=Alignment.Center){
  IosGlyph(kind,glyphColor,Modifier.size(23.dp))}}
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
 val step=(blurDp/0.5f).toInt()
 renderEffect=if(step<=0){cache.step=-1;cache.effect=null;null}
  else{if(cache.step!=step){val r=(step*0.5f).dp.toPx()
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
  if(trackKey!=shownKey){prevArt=shownArt;hasPrev=true
   shownKey=trackKey;shownArt=s.art;p.snapTo(0f)
   p.animateTo(1f,spring(dampingRatio=0.86f,stiffness=165f))
   hasPrev=false;prevArt=null}
  else if(s.art!==shownArt){
   if(shownArt==null&&s.art!=null){prevArt=null;hasPrev=true
    shownArt=s.art;p.snapTo(0f)
    p.animateTo(1f,spring(dampingRatio=0.86f,stiffness=165f))
    hasPrev=false}
   else shownArt=s.art}}
 Box(Modifier.size(size)){
  if(hasPrev)Box(Modifier.fillMaxSize().graphicsLayer{
    val v=p.value.coerceIn(0f,1f);val e=v*v*(3f-2f*v)
    alpha=1f-e;val sc=1f+0.07f*e;scaleX=sc;scaleY=sc
    setBlur(outBlur,6f*v*v)}){ArtBitmap(prevArt,size,circle)}
  Box(Modifier.fillMaxSize().graphicsLayer{
    val v=p.value.coerceIn(0f,1f);val e=v*v*(3f-2f*v)
    alpha=if(hasPrev)e else 1f
    val sc=if(hasPrev)0.93f+0.07f*e else 1f;scaleX=sc;scaleY=sc
    setBlur(inBlur,if(hasPrev)6f*(1f-v)*(1f-v) else 0f)}){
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
  shownKey=trackKey;shown=title to artist;p.snapTo(0f)
  p.animateTo(1f,spring(dampingRatio=0.88f,stiffness=175f))
  prev=null}}
 Box(Modifier.fillMaxWidth().height(46.dp)){
  prev?.let{old->Column(Modifier.fillMaxWidth().graphicsLayer{
    val v=p.value.coerceIn(0f,1f);val e=v*v*(3f-2f*v)
    alpha=1f-e;translationY=-e*5.dp.toPx()
    setBlur(outBlur,5f*v*v)}){TitleArtist(old.first,old.second)}}
  Column(Modifier.fillMaxWidth().graphicsLayer{
    val v=p.value.coerceIn(0f,1f);val e=v*v*(3f-2f*v)
    alpha=if(prev!=null)e else 1f
    translationY=if(prev!=null)(1f-e)*5.dp.toPx() else 0f
    setBlur(inBlur,if(prev!=null)5f*(1f-v)*(1f-v) else 0f)}){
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
  else RoundedCornerShape(if(size>30.dp)12.dp else 6.dp)
 if(b!=null)Image(b.asImageBitmap(),null,
  Modifier.size(size).clip(shape),contentScale=ContentScale.Crop)
 // Placeholder: system grey tile, drawn note glyph.
 else Box(Modifier.size(size).clip(shape)
  .background(Color(0xFF2C2C2E)),contentAlignment=Alignment.Center){
  IosGlyph(IosIconKind.Music,Color.White.copy(alpha=0.55f),
   Modifier.size(size*0.55f))}}
@Composable private fun Wave(playing:Boolean,barMax:Dp=14.dp){
 if(!playing){Row(horizontalArrangement=Arrangement.spacedBy(2.dp),
  verticalAlignment=Alignment.CenterVertically){
  listOf(0.43f,0.79f,0.57f,0.36f).forEach{f->Box(Modifier.width(3.dp)
   .height(barMax*f).clip(RoundedCornerShape(2.dp))
   .background(Color(0xFFFF9F0A)))}};return}
 // ONE phase animation for all four bars (was four infinite
 // transitions): each bar is a phase-offset sine of the same clock,
 // read in the draw phase -- no per-frame layout or recomposition.
 val t=rememberInfiniteTransition(label="wave")
 val phase by t.animateFloat(0f,6.2832f,
  infiniteRepeatable(tween(1100,easing=LinearEasing),RepeatMode.Restart),
  label="phase")
 Row(horizontalArrangement=Arrangement.spacedBy(2.dp),
  verticalAlignment=Alignment.CenterVertically){
  for(i in 0..3){
   Box(Modifier.width(3.dp).height(barMax)
    .graphicsLayer{scaleY=0.35f+0.65f*abs(sin(phase+i*1.1f))}
    .clip(RoundedCornerShape(2.dp)).background(Color(0xFFFF9F0A)))}}}
private val iconCache=object:LinkedHashMap<String,Bitmap>(16,0.75f,true){
 override fun removeEldestEntry(eldest:MutableMap.MutableEntry<String,Bitmap>)=size>16}
@Composable private fun AppIcon(pkg:String){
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
  Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)))
 else Box(Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(Color.DarkGray))}
/** Privacy glyphs: one dot (green camera, orange mic, green
 * wins when both are live) and/or a location arrow. Drawn
 * shapes only, static while shown. */
@Composable private fun PrivacyGlyphs(camera:Boolean,mic:Boolean,location:Boolean){
 Row(horizontalArrangement=Arrangement.spacedBy(4.dp),
  verticalAlignment=Alignment.CenterVertically){
  if(camera||mic)Box(Modifier.size(8.dp).clip(CircleShape)
   .background(if(camera)Color(0xFF30D158) else Color(0xFFFF9F0A)))
  if(location)Canvas(Modifier.size(11.dp)){
   val w=size.width;val h=size.height
   val arrow=Path().apply{
    moveTo(w*0.92f,h*0.08f);lineTo(w*0.08f,h*0.46f)
    lineTo(w*0.42f,h*0.58f);lineTo(w*0.54f,h*0.92f);close()}
   drawPath(arrow,Color.White)}}}
