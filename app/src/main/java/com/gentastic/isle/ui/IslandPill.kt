package com.gentastic.isle.ui
import android.content.Intent
import android.graphics.Bitmap
import android.provider.AlarmClock
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.gentastic.isle.data.*
import kotlinx.coroutines.*
import kotlin.math.abs
import kotlin.math.sin

/** Apple tabular figures: digits never shift layout per second,
 * without the cheap monospace font. */
private val Tabular=TextStyle(fontFeatureSettings="tnum")
/** iOS behaviour: tap = open app, touch-and-hold = expand, swipe
 * down or from the centre outward = expand / idle = Search,
 * swipe up or from a side inward = collapse (expanded ->
 * compact -> minimal, banner dismiss), swipe across the whole
 * island = switch activities. Hit area is the shell + 48x44dp
 * transparent pad, bigger than the visual pill like iPhone's.
 * The service owns a fixed window per presentation tier; the
 * shell springs inside it. */
@Composable fun IslandPill(state:IslandState,idleMode:String="dynamic",holeWDp:Float=18f,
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
 LaunchedEffect(state::class,targetExpanded,targetMinimal){
  if(displayed::class==state::class&&shownExpanded==targetExpanded&&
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
    spring(dampingRatio=0.92f,stiffness=240f));previous=null}}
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
   if(wasSettled)delay(30)
   morph.animateTo(1f,spring(dampingRatio=0.92f,stiffness=240f))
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
 // EVEN SIZES (Gen S24: "Uneven sizes"): one geometry per
 // presentation tier, identical for every activity, so switching
 // activities never resizes the pill. Compact was 156 (media) /
 // 164 (timer, live) / 160 (call) and minimal was a lopsided
 // 96dp pill with the glyph pinned to its right end and empty
 // black stretching left of the camera. Apple instead: compact
 // is one size, and minimal SPLITS -- the shell returns to the
 // exact idle size around the camera and the activity detaches
 // into the round bubble beside it (see bubbleState below).
 val idleW=if(idleMode=="dynamic")(124f*calibScaleX).dp
  else{val d=(minOf(holeWDp,holeHDp)*calibScaleX).coerceIn(12f,32f)
   // Calibration shape: capsule hugs wider, circle tighter.
   (d+if(calibShape=="capsule")44f else 24f).dp}
 val compactW=(164f*calibScaleX).dp
 val pillH=(37f*calibScaleY).dp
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
   is IslandState.Idle->Pair(idleW,pillH)
   is IslandState.Search->Pair(371.dp,360.dp)
   is IslandState.Media->when{
    exp->Pair(371.dp,196.dp)
    min->Pair(idleW,pillH)
    else->Pair(compactW,pillH)}
   is IslandState.Timer->when{
    exp->Pair(371.dp,156.dp)
    min->Pair(idleW,pillH)
    else->Pair(compactW,pillH)}
   is IslandState.Live->
    if(exp)Pair(371.dp,140.dp) else Pair(compactW,pillH)
   is IslandState.Call->
    if(s.incoming||exp)Pair(371.dp,128.dp) else Pair(compactW,pillH)
   is IslandState.Assistant->Pair(371.dp,
    if(s.response.isNotBlank())200.dp else 150.dp)
   is IslandState.Peek->Pair(371.dp,when{
    !exp->84.dp
    s.actions.isNotEmpty()->176.dp
    s.text.isBlank()->116.dp
    else->140.dp})
   // Charging is Apple's compact peek: the capsule widens to
   // ~320x37 (bolt+battery left, green percent right), holds
   // briefly, then collapses back -- never the 371x84 banner
   // Gen screenshotted on the S24.
   is IslandState.Alert->if(s.label=="Charging")Pair(320.dp,pillH)
    else Pair(371.dp,84.dp)}}
 val (tw0,th)=sizeFor(displayed,shownExpanded,shownMinimal)
 val tw=minOf(tw0,maxWDp.dp)
 val big=displayed is IslandState.Search||shownExpanded||
  (displayed as? IslandState.Call)?.incoming==true||
  displayed is IslandState.Assistant||displayed is IslandState.Peek||
  (displayed is IslandState.Alert&&displayed.label!="Charging")
 // ONE spring for width/height/radius (Apple response ~0.45s,
 // damping 0.80). Switching specs when `big` flips mid-flight
 // reset velocity and read as jitter; separate springs also let
 // w/h/radius settle out of sync. The window is fixed per tier
 // (service side), so this spring runs entirely inside it -- no
 // per-frame window IPC.
 val spec=remember{spring<Dp>(dampingRatio=0.85f,stiffness=195f)}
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
 // Static target shape for the API<33 glass fallback only; the
 // real clip follows radiusState in the layer phase below.
 // NOT named `shape`: a local val would shadow
 // GraphicsLayerScope.shape, turning the graphicsLayer lambda's
 // `shape=...` clip assignment into a val reassignment error.
 val fallbackShape=RoundedCornerShape(targetRadius)
 // Liquid glass ONLY on the Search card (see shell below): the
 // island itself is flat opaque black like Apple's, no rim.
 val glassTime=rememberGlassTime()
 val crossBlur by GlassState.crossBlur.collectAsState()
 var pressed by remember{mutableStateOf(false)}
 val pressScale by animateFloatAsState(if(pressed&&!big)0.98f else 1f,
  spring(dampingRatio=0.85f,stiffness=450f),label="press")
 // Gel press amount on the same spring, read in the glass draw
 // phase: the rim used to snap bright/wide in one frame (binary
 // press=0/1) while the scale sprang -- now both swell together.
 val pressAmount=animateFloatAsState(if(pressed&&!big)1f else 0f,
  spring(dampingRatio=0.85f,stiffness=450f),label="pressAmt")
 // Central exclusion zone: physical hole (calibrated) + clearance.
 // No glyph/text may render inside it -- the lens hides it (Gen's
 // S24 photos: title/countdown/label ran under the camera).
 val holeGuardDp=(maxOf(holeWDp,holeHDp)*calibScaleX).coerceIn(16f,30f)+12f
 val ctx0=LocalContext.current
 val density0=LocalDensity.current
 fun openApp(){val d=displayed
  val intent=when(d){is IslandState.Peek->d.openIntent
   is IslandState.Live->d.openIntent;is IslandState.Timer->d.openIntent;else->null}
  val pkg=when(d){is IslandState.Media->d.pkg;is IslandState.Peek->d.pkg
   is IslandState.Live->d.pkg;is IslandState.Timer->d.pkg
   is IslandState.Call->d.pkg;else->""}
  try{if(intent!=null)intent.send()
   else if(pkg.isNotBlank())SearchActions.launchApp(ctx0,pkg)}catch(e:Exception){}
  if(d is IslandState.Peek)IslandStore.dismissTransient(d)
  IslandStore.expanded.value=false}
 // Apple gestures (iPhone User Guide): tap activity = open its app;
 // touch-and-hold = expand; swipe expanded up = collapse; swipe across
 // = switch activities. Isle additions Gen asked for: swipe DOWN on
 // island = Spotlight/Search (from idle) or expand; long-press idle =
 // Search; swipe up on banner = dismiss. One unified pointer loop --
 // separate detectTap+detectDrag competed and swipes died (v0.6).
 // Inline lambdas, NOT ::localFun references: the old code took a
 // function reference to each handler BEFORE its local-fun
 // declaration (forward reference) and the reference captured the
 // composition values (expandable/expanded/minimal) of whichever
 // recomposition created it, so gestures acted on stale state.
 // A fresh lambda per recomposition + rememberUpdatedState means
 // the Unit-keyed pointer loop always calls the latest handler;
 // expanded/minimal are read from the flows at gesture time.
 val tapH by rememberUpdatedState({
  haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove);when{
  IslandStore.minimal.value->IslandStore.minimal.value=false
  displayed is IslandState.Search->Unit // tapping card must not dismiss typing
  displayed is IslandState.Alert->IslandStore.dismissTransient()
  displayed is IslandState.Assistant->com.gentastic.isle.assistant.AssistantEngine.stop()
  displayed is IslandState.Idle->Unit // Apple: idle tap does nothing
  IslandStore.expanded.value->openApp() // Apple: tap expanded opens app; controls consume their own taps
  else->openApp()}})
 val longH by rememberUpdatedState({
  haptics.performHapticFeedback(HapticFeedbackType.LongPress);when{
  displayed is IslandState.Search->IslandStore.dismissTransient()
  expandable->IslandStore.expanded.value=!IslandStore.expanded.value
  displayed is IslandState.Idle->IslandStore.showTransient(IslandState.Search)
  else->Unit}})
 val downH by rememberUpdatedState({
  haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove);when{
  // Apple: swipe down on the expanded island does nothing.
  displayed is IslandState.Search||IslandStore.expanded.value->Unit
  expandable->IslandStore.expanded.value=true
  displayed is IslandState.Idle->IslandStore.showTransient(IslandState.Search)
  else->Unit}})
 val upH by rememberUpdatedState({
  haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove);when{
  IslandStore.expanded.value->IslandStore.expanded.value=false
  // Apple: swipe up on compact media/timer shrinks to minimal.
  !IslandStore.minimal.value&&(displayed is IslandState.Media||
   displayed is IslandState.Timer)->IslandStore.minimal.value=true
  displayed is IslandState.Assistant->com.gentastic.isle.assistant.AssistantEngine.stop()
  displayed is IslandState.Search||displayed is IslandState.Peek||
   displayed is IslandState.Alert->IslandStore.dismissTransient()
  else->Unit}})
 val sideH by rememberUpdatedState<(Int)->Unit>({ _->
  haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove);when{
  displayed is IslandState.Peek||displayed is IslandState.Search||
   displayed is IslandState.Alert->IslandStore.dismissTransient()
  else->IslandStore.focusNext()}})
 // Detached minimal bubble: the primary activity itself when it
 // has shrunk to minimal (Apple split), else the secondary
 // activity beside a compact primary. One bubble, one size per
 // kind (37 round, 62 for a timer countdown).
 val bubbleState=if(shownMinimal)displayed else secondary?.takeIf{!big&&
  !(displayed is IslandState.Alert&&displayed.label=="Charging")}
 // Room sized to the bubble kind (timer countdown bubble is
 // wider): fixed 90dp clipped it and read uneven. The bubble
 // container below is exactly secRoom wide and springs with it.
 val secRoomTarget=if(bubbleState!=null)
  ((if(bubbleState is IslandState.Timer)140f else 90f)*calibScaleX-16f).dp
   .coerceAtLeast(0.dp) else 0.dp
 val secRoomState=animateDpAsState(secRoomTarget,spec,label="sec")
 // Detached-bubble blur cache (plain holder, layer-phase writes).
 val bubbleBlurCache=remember{MorphBlurCache()}
 val rootCoords=remember{CoordsHolder()}
 // No geometry callback: the service sizes the window ONCE per
 // presentation tier (grow immediately, shrink ~480ms after
 // collapse) and the shell springs inside that fixed transparent
 // window, top edge pinned to the camera. Per-frame window
 // resizes were IPC jitter + heat.
 Box(Modifier.layout{measurable,_->
   // Touch target bigger than the visual shell (Gen S24:
   // "Touch target not good"): +48dp width / +44dp height of
   // transparent pad around the pill, so compact hits at
   // 212x81dp and idle at 172x81dp instead of 180x65 / 140x65.
   // IslandService window pad must match exactly or the shell
   // shifts off the camera.
   val bw=(wState.value+48.dp+secRoomState.value).roundToPx()
   val bh=(hState.value+44.dp).roundToPx()
   val placeable=measurable.measure(Constraints.fixed(bw,bh))
   layout(bw,bh){placeable.place(0,0)}}
  .onGloballyPositioned{rootCoords.c=it}
  // Keyed Unit: keying by expanded/minimal restarted the gesture
  // loop the moment a swipe flipped state, killing open/close.
  // Handlers read current state via the flows/composition values
  // captured fresh each recomposition through rememberUpdatedState.
  .pointerInput(Unit){
   // iPhone gesture grammar, classified by WHERE the finger
   // lands relative to the shell centre, not just direction
   // (Gen S24: "Touch target not good, gestures need work. See
   // how iPhone Dynamic Island touch gestures work"):
   //  * tap (release <300ms, drift <16dp) = open the app
   //  * touch-and-hold 320ms = expand (toggle; idle = Search)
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
   //    drag, call answer/decline, glass buttons, search field,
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
    // Shell centre in root coords: the root is centre-anchored
    // on the camera (offset math at the Row below), so centre
    // x is half the root width at touch-down.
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
  contentAlignment=Alignment.Center){
  var shell:Modifier=Modifier.layout{measurable,_->
    val sw=wState.value.roundToPx();val sh=hState.value.roundToPx()
    val placeable=measurable.measure(Constraints.fixed(sw,sh))
    layout(sw,sh){placeable.place(0,0)}}
   .graphicsLayer{scaleX=pressScale;scaleY=pressScale
    // Press squish pinned to the top edge: centre origin moved
    // the shell off the camera hole while touching it.
    transformOrigin=TransformOrigin(0.5f,0f)
    // Radius never exceeds half the CURRENT height: on collapse
    // the radius spring raced to 18.5dp while height was still
    // ~150dp, squaring the corners mid-morph.
    shape=RoundedCornerShape(minOf(radiusState.value,hState.value/2));clip=true}
   // Apple: island shell is OPAQUE black in every presentation
   // (expanded included -- 0.92 showed widgets through = cheap).
   // Only Search is a glass card: translucent, thinner when real
   // cross-window blur carries it.
   .background(Color.Black.copy(alpha=when{
    displayed is IslandState.Search&&glassBlur&&crossBlur->0.55f
    displayed is IslandState.Search->0.82f
    else->1f}))
  // ALL BLACK, exactly like Apple's Dynamic Island (Gen S24:
  // "Ugly boundary. Make it all black. I said right?"). The AGSL
  // rim painted a grey wash + bright edge line over the black
  // shell -- a visible boundary Apple does not have. Apple's
  // island is a flat opaque black shape in EVERY presentation:
  // idle, compact, minimal, expanded, peek, call, alert,
  // assistant. No rim, no sheen, no specular, no border. Liquid
  // glass lives where Apple puts it: the Search-or-Ask card
  // below and in-app (Kyant backdrop) -- never on the island.
  if(displayed is IslandState.Search)
   shell=shell.liquidGlass(time=glassTime,radiusDp=targetRadius.value,
    radiusProvider={minOf(radiusState.value.value,hState.value.value/2f)},
    pressProvider={pressAmount.value},intensity=1.0f,
    shape=fallbackShape)
  // Offset tracks secRoom so the PRIMARY shell stays centred
  // on the camera hole at every frame (row = shell+gap+bubble
  // container; offset 20+secRoom/2 cancels the container's pull
  // and the 48dp touch pad's margin exactly), bubble detaching
  // to its right. Layout-phase read.
  Row(Modifier.offset{IntOffset((20.dp+secRoomState.value/2).roundToPx(),0)},
   verticalAlignment=Alignment.CenterVertically,
   horizontalArrangement=Arrangement.spacedBy(8.dp)){
  Box(shell,contentAlignment=Alignment.Center){
   // Shared-element glide (Apple): media art + waveform are the
   // SAME elements in compact and expanded -- they travel and
   // resize between slots instead of cross-blurring. During a
   // media expand/collapse both content layers hide their copy
   // and one glide layer moves art/waveform on the morph curve.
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
     fromExpanded,compactW)}}
  // Apple minimal: detached circular bubble beside the shell --
  // the shrunk primary activity, or the secondary activity.
  // Tap restores a minimal primary to compact; tap on a
  // secondary bubble switches focus to it (Apple).
  // The bubble springs in/out WITH secRoom (scale+alpha from the
  // same spring, container width = secRoom): before, it appeared
  // at full size instantly while room/offset sprang from zero,
  // jerking the primary shell off the camera hole and back.
  // Container is always present (width 0 with no bubble) so the
  // primary stays centred on the hole every frame of
  // enter/exit/expand. Flat opaque black, no glass boundary.
  Box(Modifier.layout{measurable,_->
     val bw=secRoomState.value.roundToPx().coerceAtLeast(0)
     val bh=pillH.roundToPx()
     val placeable=measurable.measure(Constraints(
      maxWidth=Constraints.Infinity,minHeight=bh,maxHeight=bh))
     layout(bw,bh){placeable.place(0,0)}},
   contentAlignment=Alignment.CenterStart){
   bubbleState?.let{sec->
    Box(Modifier.height(pillH)
     .width(((if(sec is IslandState.Timer)62f else 37f)*calibScaleX).dp)
     .graphicsLayer{
      val f=if(secRoomTarget.value>0f)
       (secRoomState.value/secRoomTarget).coerceIn(0f,1f) else 0f
      scaleX=0.6f+0.4f*f;scaleY=0.6f+0.4f*f;alpha=f
      transformOrigin=TransformOrigin(0f,0.5f)}
     .clip(RoundedCornerShape(50)).background(Color.Black)
     .clickable(interactionSource=remember{MutableInteractionSource()},
      indication=null,enabled=!big){if(shownMinimal)IslandStore.minimal.value=false
       else IslandStore.focusNext()},
     contentAlignment=Alignment.Center){
     // Apple blur morph for the detached bubble too: its icon /
     // countdown text resolves out of blur as it splits off (and
     // blurs away merging back), same cheap recipe as MorphLayer
     // -- layer-phase read of the secRoom spring, 0.5dp-quantized
     // cached effect, null once settled or invisible, so idle
     // cost stays zero. Blur is on the glyph only, inside the
     // crisp black shell: blurring the shell edge would feather
     // it into the grey boundary Gen rejected.
     Box(Modifier.graphicsLayer{
      val f=if(secRoomTarget.value>0f)
       (secRoomState.value/secRoomTarget).coerceIn(0f,1f) else 0f
      val blurDp=if(f<=0.01f||f>=0.99f)0f else 4f*(1f-f)*(1f-f)
      val step=(blurDp/0.5f).toInt()
      renderEffect=if(step<=0){bubbleBlurCache.step=-1
       bubbleBlurCache.effect=null;null}
       else{if(bubbleBlurCache.step!=step){val r=(step*0.5f).dp.toPx()
         bubbleBlurCache.step=step
         bubbleBlurCache.effect=BlurEffect(r,r,TileMode.Decal)}
        bubbleBlurCache.effect}}){MinimalGlyph(sec)}}}}}}}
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
    transformOrigin=TransformOrigin(0f,0f)}){
   Art(s.art,56.dp)}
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
    transformOrigin=TransformOrigin(0f,0f)}){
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
  val a=if(incoming){val t=((p-0.05f)/0.60f).coerceIn(0f,1f);t*t*(3f-2f*t)}
   else{val t=(p/0.60f).coerceIn(0f,1f);1f-t*t*(3f-2f*t)}
  alpha=a
  val e=p*p*(3f-2f*p)
  val sc=if(incoming)0.90f+0.10f*e else 1f-0.10f*e
  scaleX=sc;scaleY=sc;transformOrigin=TransformOrigin(0.5f,0f)
  translationY=if(incoming)(1f-e)*6.dp.toPx() else -e*4.dp.toPx()
  // No blur pass on an invisible layer: incoming is alpha 0 until
  // p=0.15 (where its blur is near max) and outgoing is alpha 0
  // from p=0.55 while the spring still settles -- both used to
  // pay a full offscreen BlurEffect pass for zero visible pixels
  // on every morph. Visible frames keep the exact same blur.
  val blurDp=if(a<=0.01f)0f else 10f*if(incoming)(1f-p)*(1f-p) else p*p
  val step=(blurDp/0.5f).toInt()
  renderEffect=if(step<=0){blurCache.step=-1;blurCache.effect=null;null}
   else{if(blurCache.step!=step){val r=(step*0.5f).dp.toPx()
     blurCache.step=step;blurCache.effect=BlurEffect(r,r,TileMode.Decal)}
    blurCache.effect}}
 // Compact/minimal: slim padding so slots clear the hole guard;
 // big cards: roomier, content starts below the top slot row.
 val bigLayer=expanded||state is IslandState.Search||state is IslandState.Peek||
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
    {if(hideShared)Spacer(Modifier.size(24.dp)) else Art(s.art,24.dp)},
    {if(hideShared)Spacer(Modifier.width(18.dp).height(14.dp))
     else Wave(s.playing)})
  is IslandState.Timer->if(minimal)Unit
   else if(expanded)TimerExpanded(s,interactive,holeGuardDp)
   else HoleSlots(holeGuardDp,
    {IosGlyph(IosIconKind.Clock,Color(0xFFFF9F0A),Modifier.size(17.dp))},
    {TimerText(s,15.sp)})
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
  is IslandState.Live->if(expanded)Column(Modifier.fillMaxWidth()){
    HoleSlots(holeGuardDp,{AppIcon(s.pkg)},
     {if(s.progress>=0)Text("${s.progress}%",color=Color(0xFF30D158),
       fontSize=15.sp,fontWeight=FontWeight.SemiBold)})
    Spacer(Modifier.height(8.dp))
    Text(s.title,color=Color.White,fontSize=16.sp,fontWeight=FontWeight.SemiBold,
     maxLines=1,overflow=TextOverflow.Ellipsis)
    if(s.text.isNotBlank())Text(s.text,color=Color.White.copy(alpha=0.6f),
     fontSize=13.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
    if(s.progress>=0){Spacer(Modifier.height(10.dp))
     Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))
      .background(Color.White.copy(alpha=0.22f))){
      Box(Modifier.fillMaxWidth(s.progress/100f).height(4.dp)
       .clip(RoundedCornerShape(2.dp)).background(Color(0xFF30D158)))}}}
   else HoleSlots(holeGuardDp,{AppIcon(s.pkg)},
    {Text(if(s.progress in 1..100)"${s.progress}%" else s.text.ifBlank{s.title},
     color=Color(0xFF30D158),fontSize=15.sp,style=Tabular,fontWeight=FontWeight.SemiBold,
     maxLines=1,overflow=TextOverflow.Ellipsis)})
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
  is IslandState.Search->SearchAskCard(interactive)}}
/** Mic-level wave: bars track the live RMS from the recognizer. */
@Composable private fun LevelWave(level:Float){
 val anim by animateFloatAsState(level.coerceIn(0.05f,1f),
  spring(dampingRatio=0.7f,stiffness=600f),label="level")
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
@Composable private fun MinimalGlyph(s:IslandState){when(s){
 is IslandState.Media->Art(s.art,24.dp)
 is IslandState.Timer->TimerText(s,11.sp)
 is IslandState.Call->IosGlyph(IosIconKind.Phone,Color(0xFF30D158),Modifier.size(15.dp))
 is IslandState.Live->AppIcon(s.pkg)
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
   if(hideShared)Spacer(Modifier.size(56.dp)) else Art(s.art,56.dp)
   Spacer(Modifier.width(14.dp))
   Column(Modifier.weight(1f)){
    Text(s.title.ifBlank{"Now Playing"},color=Color.White,fontSize=17.sp,
     fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
    if(s.artist.isNotBlank())Text(s.artist,color=Color.White.copy(alpha=0.6f),
     fontSize=15.sp,maxLines=1,overflow=TextOverflow.Ellipsis)}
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
  Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.Center,
   verticalAlignment=Alignment.CenterVertically){
   ControlButton(IosIconKind.Prev,30.dp,48.dp,interactive){MediaControls.prev()}
   Spacer(Modifier.width(28.dp))
   ControlButton(if(s.playing)IosIconKind.Pause else IosIconKind.Play,
    38.dp,56.dp,interactive){MediaControls.playPause()}
   Spacer(Modifier.width(28.dp))
   ControlButton(IosIconKind.Next,30.dp,48.dp,interactive){MediaControls.next()}}}}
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
  spring(dampingRatio=0.7f,stiffness=600f),label="press")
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
@Composable private fun TimerText(s:IslandState.Timer,size:TextUnit){
 // Unknown end (Samsung RemoteViews timer, bare extras): the
 // compact trailing slot must never show a fabricated red
 // "0:00" -- and before the always-Timer fix this state was a
 // generic green Live pill truncating "Timer running" to
 // "Tim..." in the ~52dp slot (Gen S24). Orange "Timer" fits
 // the slot whole; a scavenged/known end shows the real
 // orange countdown below instead.
 if((s.paused&&s.remainingMs<=0)||(!s.paused&&s.endsAtMs<=0)){
  Text("Timer",color=if(s.paused)Color.White.copy(alpha=0.6f)
   else Color(0xFFFF9F0A),fontSize=size,
   fontWeight=FontWeight.SemiBold,maxLines=1,softWrap=false);return}
 if(s.paused){val rem=s.remainingMs/1000
  Text(if(rem>=3600)String.format("%d:%02d:%02d",rem/3600,rem%3600/60,rem%60)
   else String.format("%d:%02d",rem/60,rem%60),
   color=Color.White.copy(alpha=0.6f),
   // Hour format is 7 chars: shrink, never truncate/wrap in
   // the compact slot or the 62dp minimal bubble.
   fontSize=if(rem>=3600)size*0.8f else size,
   fontWeight=FontWeight.SemiBold,style=Tabular,
   maxLines=1,softWrap=false)}
 else CountdownText(s.endsAtMs,size)}
@Composable private fun CountdownText(endsAtMs:Long,size:TextUnit){
 var now by remember{mutableLongStateOf(System.currentTimeMillis())}
 LaunchedEffect(endsAtMs){while(true){now=System.currentTimeMillis()
  val left=endsAtMs-now;if(left<=0)break
  delay((left%1000).let{if(it==0L)1000 else it})}
  now=System.currentTimeMillis()}
 val rem=((endsAtMs-now)/1000).coerceAtLeast(0)
 Text(if(rem>=3600)String.format("%d:%02d:%02d",rem/3600,rem%3600/60,rem%60)
  else String.format("%d:%02d",rem/60,rem%60),
  color=if(rem<=10)Color(0xFFFF453A) else Color(0xFFFF9F0A),
  fontSize=if(rem>=3600)size*0.8f else size,
  fontWeight=FontWeight.SemiBold,style=Tabular,
  maxLines=1,softWrap=false)}
@Composable private fun TimerExpanded(s:IslandState.Timer,interactive:Boolean,holeGuardDp:Float=31f){
 val ctx=LocalContext.current
 Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally){
  HoleSlots(holeGuardDp,{IosGlyph(IosIconKind.Clock,Color(0xFFFF9F0A),Modifier.size(19.dp))},
   {Text(s.label,color=Color.White.copy(alpha=0.6f),fontSize=13.sp,
     maxLines=1,overflow=TextOverflow.Ellipsis)})
  Spacer(Modifier.height(4.dp))
  TimerText(s,40.sp);Spacer(Modifier.height(8.dp))
  Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
   s.pauseAction?.let{pi->GlassButton(if(s.paused)"Resume" else "Pause",interactive){
    try{pi.send()}catch(e:Exception){}}}
   s.cancelAction?.let{pi->GlassButton("Cancel",interactive){
    try{pi.send()}catch(e:Exception){};IslandStore.removeActivity("timer")}}
   GlassButton("Open Clock",interactive){
   try{ctx.startActivity(Intent(AlarmClock.ACTION_SHOW_TIMERS)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}catch(e:Exception){}
   IslandStore.expanded.value=false}}}}
@Composable private fun Art(b:Bitmap?,size:Dp){
 val r=if(size>30.dp)12.dp else 6.dp
 if(b!=null)Image(b.asImageBitmap(),null,Modifier.size(size).clip(RoundedCornerShape(r)),
  contentScale=ContentScale.Crop)
 // Apple Music placeholder: system grey tile, drawn note glyph.
 else Box(Modifier.size(size).clip(RoundedCornerShape(r))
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
  infiniteRepeatable(tween(900,easing=LinearEasing),RepeatMode.Restart),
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
/** Working Search-or-Ask: real text field (window focusable in Search),
 * app matches, clipboard row, wired tiles/suggestions. */
@Composable private fun SearchAskCard(interactive:Boolean){
 val ctx=LocalContext.current
 var query by remember{mutableStateOf("")}
 val focus=remember{FocusRequester()}
 LaunchedEffect(Unit){if(interactive)try{focus.requestFocus()}catch(e:Exception){}}
 val clipboard=remember{SearchActions.clipboardText(ctx)}
 var apps by remember{mutableStateOf<List<Pair<String,String>>>(emptyList())}
 LaunchedEffect(query){if(query.isNotBlank()&&apps.isEmpty())
  apps=withContext(Dispatchers.IO){SearchActions.installedApps(ctx)}}
 fun dismiss(){IslandStore.dismissTransient()}
 Column(Modifier.fillMaxSize().padding(top=30.dp,bottom=14.dp)){
  Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
   Box(Modifier.weight(1f)){
    if(query.isEmpty())Text("Search or Ask",color=Color.White.copy(alpha=0.5f),fontSize=20.sp)
    BasicTextField(value=query,onValueChange={query=it},singleLine=true,
     enabled=interactive,
     textStyle=TextStyle(color=Color.White,fontSize=20.sp),
     cursorBrush=SolidColor(Color(0xFF64D2FF)),
     keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),
     keyboardActions=KeyboardActions(onSearch={
      if(query.isNotBlank()){SearchActions.openLinkOrSearch(ctx,query);dismiss()}}),
     modifier=Modifier.fillMaxWidth().focusRequester(focus))}
   Box(Modifier.size(40.dp).clip(CircleShape)
    .clickable(interactionSource=remember{MutableInteractionSource()},indication=null,
     enabled=interactive){SearchActions.voice(ctx);dismiss()},
    contentAlignment=Alignment.Center){IosGlyph(IosIconKind.Mic,Color.White,Modifier.size(20.dp))}}
  Spacer(Modifier.height(14.dp))
  Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly){
   listOf(IosIconKind.Camera to "Camera",IosIconKind.Music to "Music",
    IosIconKind.Clock to "Timer",IosIconKind.Sparkle to "Torch")
    .forEach{(icon,label)->
     Column(horizontalAlignment=Alignment.CenterHorizontally){
      Box(Modifier.size(52.dp).clip(RoundedCornerShape(14.dp))
       .background(Color.White.copy(alpha=0.14f))
       .border(1.dp,shellRimBrush(),RoundedCornerShape(14.dp))
       .clickable(interactionSource=remember{MutableInteractionSource()},indication=null,
        enabled=interactive){
        when(label){"Camera"->SearchActions.camera(ctx);"Music"->SearchActions.music(ctx)
         "Timer"->SearchActions.timer(ctx,5);"Torch"->SearchActions.torch(ctx)};dismiss()},
       contentAlignment=Alignment.Center){IosGlyph(icon,Color.White,Modifier.size(24.dp))}
      Text(label,color=Color.White.copy(alpha=0.8f),fontSize=11.sp)}}}
  Spacer(Modifier.height(14.dp))
  val matches=if(query.isBlank())emptyList()
   else apps.filter{it.first.contains(query,true)}.take(4)
  when{
   matches.isNotEmpty()->{
    Text("Apps",color=Color.White,fontSize=15.sp,fontWeight=FontWeight.SemiBold)
    Spacer(Modifier.height(6.dp))
    matches.forEach{(label,pkg)->SuggestionRow(IosIconKind.Layers,label,interactive){
     SearchActions.launchApp(ctx,pkg);dismiss()}}}
   query.isNotBlank()->SuggestionRow(IosIconKind.Search,"Search web for \"$query\"",interactive){
    SearchActions.openLinkOrSearch(ctx,query);dismiss()}
   else->{
    if(!clipboard.isNullOrBlank()){
     Text("On Clipboard",color=Color.White,fontSize=15.sp,fontWeight=FontWeight.SemiBold)
     Spacer(Modifier.height(6.dp))
     SuggestionRow(IosIconKind.Globe,clipboard.take(48),interactive){
      SearchActions.openLinkOrSearch(ctx,clipboard);dismiss()}
     Spacer(Modifier.height(10.dp))}
    Text("Suggestions",color=Color.White,fontSize=15.sp,fontWeight=FontWeight.SemiBold)
    Spacer(Modifier.height(6.dp))
    SuggestionRow(IosIconKind.Sparkle,"Play something",interactive){SearchActions.music(ctx);dismiss()}
    SuggestionRow(IosIconKind.Sparkle,"Set a 5 minute timer",interactive){SearchActions.timer(ctx,5);dismiss()}
    SuggestionRow(IosIconKind.Sparkle,"Toggle flashlight",interactive){SearchActions.torch(ctx);dismiss()}}}}}
@Composable private fun SuggestionRow(kind:IosIconKind,label:String,interactive:Boolean,
 onClick:()->Unit){
 Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
  .clickable(interactionSource=remember{MutableInteractionSource()},indication=null,
   enabled=interactive,onClick=onClick).padding(vertical=8.dp,horizontal=4.dp),
  verticalAlignment=Alignment.CenterVertically){
  IosGlyph(kind,Color(0xFF64D2FF),Modifier.size(16.dp));Spacer(Modifier.width(10.dp))
  Text(label,color=Color.White.copy(alpha=0.92f),fontSize=15.sp,maxLines=1,
   overflow=TextOverflow.Ellipsis)}}
