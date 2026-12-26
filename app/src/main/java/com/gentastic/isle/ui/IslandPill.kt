package com.gentastic.isle.ui
import android.content.Intent
import android.graphics.Bitmap
import android.provider.AlarmClock
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.gentastic.isle.data.*
import kotlinx.coroutines.*
import kotlin.math.abs
import kotlin.math.roundToInt

/** iOS behaviour: tap expand/collapse, long-press Search, swipe up
 * dismiss/collapse, swipe down expand, sideways track skip. Gesture
 * target >=80x64dp around visual shell (idle camera pill ~14dp inside
 * status-bar touch zone was untappable in v0.3). */
@Composable fun IslandPill(state:IslandState,idleMode:String="camera",holeWDp:Float=18f,
 holeHDp:Float=18f,calibScale:Float=1f,maxWDp:Float=368f,calibShape:String="circle",glassBlur:Boolean=true,
 anchorDp:Float=0f,centerYDp:Float=18f,screenWDp:Float=0f,
 onGeometry:(Float,Float)->Unit={_,_->}){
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
 var lastTouch by remember{mutableLongStateOf(0L)}
 val haptics=LocalHapticFeedback.current
 // Data refresh in its own effect: keying the morph effect by the
 // state object would cancel a running blur morph on any same-class
 // update (e.g. media position) and strand the previous layer.
 LaunchedEffect(state){if(displayed::class==state::class){displayed=state
  if(state is IslandState.Media&&state.playing&&IslandStore.minimal.value)
   IslandStore.minimal.value=false}}
 LaunchedEffect(state::class,expanded,minimal){
  val targetExpanded=expanded&&(state is IslandState.Media||
   state is IslandState.Peek||state is IslandState.Timer||
   state is IslandState.Live)
  val targetMinimal=minimal&&!targetExpanded&&
   (state is IslandState.Media||state is IslandState.Timer)
  if(displayed::class==state::class&&shownExpanded==targetExpanded&&
   shownMinimal==targetMinimal){
   // Same presentation: refresh data only. Never snap morph here --
   // this branch also runs when we force expanded/minimal=false
   // mid-morph, and snapping would kill the running blur crossfade.
   displayed=state
   if(state is IslandState.Media&&state.playing&&minimal)
    IslandStore.minimal.value=false}
  else{previous=Triple(displayed,shownExpanded,shownMinimal)
   displayed=state;shownExpanded=targetExpanded;shownMinimal=targetMinimal
   if(expanded&&!targetExpanded)IslandStore.expanded.value=false
   if(minimal&&!targetMinimal)IslandStore.minimal.value=false
   morph.snapTo(0f)
   morph.animateTo(1f,spring(dampingRatio=0.82f,stiffness=300f))
   previous=null}}
 // Apple timing: expanded shrinks to compact after 5s untouched;
 // paused media compact shrinks to minimal (art only) after 15s;
 // timer compact to minimal (icon only) after 30s. Playing media and
 // calls stay compact like Live Activities. Any touch resets.
 LaunchedEffect(expanded,minimal,displayed,lastTouch){
  when{
   expanded->{delay(5000);IslandStore.expanded.value=false}
   minimal->Unit
   displayed is IslandState.Media&&!(displayed as IslandState.Media).playing->
    {delay(15000);IslandStore.minimal.value=true}
   displayed is IslandState.Timer->Unit // Apple keeps countdown trailing
   else->Unit}}
 val expandable=displayed is IslandState.Media||displayed is IslandState.Peek||
  displayed is IslandState.Timer||displayed is IslandState.Live||displayed is IslandState.Call
 val (tw0,th)=when(displayed){
  // Idle must be VISIBLE (v0.5 fit-camera pill merged invisibly into
  // the hole and read as "doesn't work"): camera mode is a glass
  // capsule hugging the hole, dynamic mode the full pill.
  // Apple geometry scaled to a punch-hole: compact = hole + two ~52dp
  // slots, 37dp tall; expanded 371x84-160 radius 44; banner = expanded
  // width at 84. Idle camera-fit is pure black hugging the hole.
  is IslandState.Idle->if(idleMode=="dynamic")124.dp to 37.dp
   else{val d=(minOf(holeWDp,holeHDp)*calibScale).coerceIn(16f,26f)
    // Calibration shape: capsule hugs wider, circle tighter.
    (d+if(calibShape=="capsule")44f else 24f).dp to 37.dp}
  is IslandState.Search->368.dp to 384.dp
  // Compact = leading slot + camera hole + trailing slot (nothing
  // under the lens); expanded heights include the top slot row so
  // title/text/controls sit BELOW the hole, Apple-style.
  is IslandState.Media->when{shownExpanded->368.dp to 220.dp;shownMinimal->96.dp to 37.dp;else->156.dp to 37.dp}
  is IslandState.Timer->when{shownExpanded->368.dp to 156.dp;shownMinimal->96.dp to 37.dp;else->164.dp to 37.dp}
  is IslandState.Live->if(shownExpanded)368.dp to 140.dp else 164.dp to 37.dp
  is IslandState.Call->if((displayed as IslandState.Call).incoming)368.dp to 128.dp else 160.dp to 37.dp
  is IslandState.Assistant->368.dp to 132.dp
  is IslandState.Peek->368.dp to when{!shownExpanded->92.dp
   (displayed as IslandState.Peek).actions.isNotEmpty()->176.dp
   (displayed as IslandState.Peek).text.isBlank()->116.dp;else->140.dp}
  is IslandState.Alert->320.dp to 56.dp}
 val tw=minOf(tw0,maxWDp.dp)
 val big=displayed is IslandState.Search||shownExpanded||
  (displayed as? IslandState.Call)?.incoming==true||
  displayed is IslandState.Assistant||displayed is IslandState.Peek
 // ONE spring for width/height/radius (Apple response ~0.42s,
 // damping ~0.82). Switching specs when `big` flips mid-flight
 // reset velocity and read as jitter; separate springs also let
 // w/h/radius settle out of sync.
 val spec=remember{spring<Dp>(dampingRatio=0.82f,stiffness=300f)}
 val w by animateDpAsState(tw,spec,label="w")
 val h by animateDpAsState(th,spec,label="h")
 val radius by animateDpAsState(when{
  displayed is IslandState.Peek&&!shownExpanded->34.dp
  big->44.dp;else->th/2},spec,label="r")
 val shape=RoundedCornerShape(radius)
 // Realtime liquid glass in EVERY state (idle included) -- Gen:
 // "no actual realtime liquid glass yet" when it only ran on big
 // cards. Clock throttled to 30fps, read in draw phase only.
 val glassTime=rememberGlassTime()
 val crossBlur by GlassState.crossBlur.collectAsState()
 val trueGlass by GlassState.captureActive.collectAsState()
 var pressed by remember{mutableStateOf(false)}
 val pressScale by animateFloatAsState(if(pressed)0.96f else 1f,
  spring(dampingRatio=0.6f,stiffness=600f),label="press")
 // Central exclusion zone: physical hole (calibrated) + clearance.
 // No glyph/text may render inside it -- the lens hides it (Gen's
 // S24 photos: title/countdown/label ran under the camera).
 val holeGuardDp=(maxOf(holeWDp,holeHDp)*calibScale).coerceIn(16f,30f)+12f
 val secondary by IslandStore.secondary.collectAsState()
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
 fun collapseOrDismiss(){when{
  IslandStore.expanded.value->IslandStore.expanded.value=false
  displayed is IslandState.Search||displayed is IslandState.Peek||
   displayed is IslandState.Alert->IslandStore.dismissTransient()}}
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
  displayed is IslandState.Idle->Unit // Apple: idle tap does nothing
  IslandStore.expanded.value->Unit // controls inside handle taps
  else->openApp()}})
 val longH by rememberUpdatedState({
  haptics.performHapticFeedback(HapticFeedbackType.LongPress);when{
  displayed is IslandState.Search->IslandStore.dismissTransient()
  expandable->IslandStore.expanded.value=!IslandStore.expanded.value
  displayed is IslandState.Idle->IslandStore.showTransient(IslandState.Search)
  else->Unit}})
 val downH by rememberUpdatedState({
  haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove);when{
  displayed is IslandState.Search->Unit
  expandable&&!IslandStore.expanded.value->IslandStore.expanded.value=true
  else->IslandStore.showTransient(IslandState.Search)}})
 val upH by rememberUpdatedState({
  haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
  collapseOrDismiss()})
 val sideH by rememberUpdatedState<(Int)->Unit>({ _->
  haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove);when{
  displayed is IslandState.Peek||displayed is IslandState.Search||
   displayed is IslandState.Alert->IslandStore.dismissTransient()
  else->IslandStore.focusNext()}})
 val secRoomTarget=if(secondary!=null&&!big)90.dp else 0.dp
 val secRoom by animateDpAsState(secRoomTarget,spec,label="sec")
 // Window tracks the animated shell every frame (service side):
 // the old grow-instantly/shrink-after-380ms window snapped around
 // a springing shell and the top edge jumped hug<->big = jitter.
 val geoCb by rememberUpdatedState(onGeometry)
 LaunchedEffect(Unit){snapshotFlow{w.value+16f+secRoom.value to h.value+28f}
  .collect{(gw,gh)->geoCb(gw,gh)}}
 Box(Modifier.width(w+16.dp+secRoom).height(h+28.dp)
  // Keyed Unit: keying by expanded/minimal restarted the gesture
  // loop the moment a swipe flipped state, killing open/close.
  // Handlers read current state via the flows/composition values
  // captured fresh each recomposition through rememberUpdatedState.
  .pointerInput(Unit){
   val swipePx=22.dp.toPx();val slop=10.dp.toPx()
   awaitPointerEventScope{while(true){
    val down=awaitPointerEvent().changes.firstOrNull{it.pressed}?:continue
    pressed=true;lastTouch=System.currentTimeMillis()
    val startPos=down.position;val startTime=down.uptimeMillis
    var fired=false;var longFired=false
    val longAt=System.currentTimeMillis()+340
    while(true){
     val ev=withTimeoutOrNull(
      if(fired||longFired)Long.MAX_VALUE
      else (longAt-System.currentTimeMillis()).coerceAtLeast(1)){
      awaitPointerEvent() }
     if(ev==null){ // held still -> long press
      if(!fired&&!longFired){longFired=true;longH()}
      val up=awaitPointerEvent()
      if(up.changes.none{it.pressed})break else continue}
     val ch=ev.changes.firstOrNull()?:break
     val dx=ch.position.x-startPos.x;val dy=ch.position.y-startPos.y
     if(!fired&&!longFired){
      when{
       dy>swipePx&&abs(dy)>abs(dx)->{fired=true;downH()}
       dy<-swipePx&&abs(dy)>abs(dx)->{fired=true;upH()}
       abs(dx)>swipePx*1.4f&&abs(dx)>abs(dy)->{fired=true;sideH(if(dx<0)-1 else 1)}}}
     if(!ch.pressed){
      if(!fired&&!longFired&&abs(dx)<slop&&abs(dy)<slop&&
       ch.uptimeMillis-startTime<340)tapH()
      break}}
    pressed=false}}},
  contentAlignment=Alignment.Center){
  var shell:Modifier=Modifier.width(w).height(h)
   .graphicsLayer{scaleX=pressScale;scaleY=pressScale}
   .clip(shape)
   // Apple: black opaque shell in every presentation. Liquid glass is
   // the rim/refraction only -- idle/compact near-invisible, expanded
   // and Search get the visible glass edge. (v0.6 aurora body = weird.)
   // Search + real cross-window blur: translucent shell so the
   // blurred actual backdrop shows through the glass. Every other
   // state (and blur-off devices): Apple black opaque.
   .background(Color.Black.copy(alpha=when{
    // TRUE glass live: shell thins so the refracted real backdrop
    // (drawn by the shader) carries the surface; centre stays
    // near-black via tint, Search reads as frosted glass.
    trueGlass&&displayed is IslandState.Search->0.30f
    trueGlass&&big->0.55f
    trueGlass->0.85f
    displayed is IslandState.Search&&glassBlur&&crossBlur->0.52f
    // Samsung cross-blur OFF: still glass, not a black slab --
    // backdrop shows through dimmed (no blur available to us).
    displayed is IslandState.Search->0.84f
    else->1f}))
  shell=shell.liquidGlass(time=glassTime,radiusDp=radius.value,
   intensity=when{displayed is IslandState.Search->1.25f;big->1.1f
    displayed is IslandState.Peek||displayed is IslandState.Alert->0.8f
    displayed is IslandState.Idle->0.5f;else->0.75f},
   shape=shape,press=if(pressed)1f else 0f,
   // Shell top-left on screen (dp): centred on the hole anchor,
   // top pinned 18.5dp above hole centre (grows downward).
   backdropOriginDp=if(trueGlass&&screenWDp>0f)Offset(
    screenWDp/2f+anchorDp-w.value/2f+(if(secRoom>0.dp)22.5f else 0f),
    centerYDp-18.5f) else null,
   glassAlpha=when{displayed is IslandState.Search->0.88f;big->0.70f
    displayed is IslandState.Idle->0.40f;else->0.55f},
   backdropTint=when{displayed is IslandState.Search->0.95f;big->0.50f
    else->0.70f})
  // Offset by half the bubble+gap so the PRIMARY shell stays centred
  // on the camera hole; the minimal bubble detaches to its right
  // (centring the whole row shifted slots off the hole by 22.5dp).
  Row(Modifier.offset(x=if(secRoom>0.dp)22.5.dp else 0.dp),
   verticalAlignment=Alignment.CenterVertically,
   horizontalArrangement=Arrangement.spacedBy(8.dp)){
  Box(shell,contentAlignment=Alignment.Center){
   previous?.let{(old,oldExpanded,oldMinimal)->
    MorphLayer(morph,false,old,oldExpanded,oldMinimal){
     Content(old,oldExpanded,false,oldMinimal,holeGuardDp)}}
   MorphLayer(morph,true,displayed,shownExpanded,shownMinimal){
    Content(displayed,shownExpanded,true,shownMinimal,holeGuardDp)}}
  // Apple minimal: second activity as detached circular bubble.
  secondary?.takeIf{!big}?.let{sec->
   Box(Modifier.height(37.dp)
    .width(if(sec is IslandState.Timer)62.dp else 37.dp)
    .clip(RoundedCornerShape(50)).background(Color.Black)
    .liquidGlass(time=glassTime,radiusDp=50f,intensity=0.75f,
     shape=RoundedCornerShape(50))
    .clickable(interactionSource=remember{MutableInteractionSource()},
     indication=null){IslandStore.focusNext()},
    contentAlignment=Alignment.Center){MinimalGlyph(sec)}}}}}
/** Apple icon/text blur morph: incoming content starts blurred,
 * slightly small and low, sharpening as it settles; outgoing blurs
 * away. Alpha/scale/offset read morph in the draw phase; blur is
 * quantised to 0.5dp steps so the RenderEffect is rebuilt a handful
 * of times per morph, not every frame (blur layers are the RAM/GPU
 * cost here, and only exist mid-morph). */
@Composable private fun MorphLayer(morph:Animatable<Float,AnimationVector1D>,
 incoming:Boolean,state:IslandState,expanded:Boolean,minimal:Boolean,
 content:@Composable ()->Unit){
 val blurDp by remember(morph,incoming){derivedStateOf{
  val p=morph.value.coerceIn(0f,1f)
  val b=if(incoming)(1f-p)*8f else p*8f
  (b*2f).roundToInt()/2f}}
 var m:Modifier=Modifier.fillMaxSize().graphicsLayer{
  val p=morph.value.coerceIn(0f,1f)
  alpha=if(incoming)p else 1f-p
  val sc=if(incoming)0.94f+0.06f*p else 1f-0.06f*p
  scaleX=sc;scaleY=sc
  translationY=if(incoming)(1f-p)*6.dp.toPx() else -p*4.dp.toPx()}
 if(blurDp>0.4f)m=m.blur(blurDp.dp)
 // Compact/minimal: slim padding so slots clear the hole guard;
 // big cards: roomier, content starts below the top slot row.
 val bigLayer=expanded||state is IslandState.Search||state is IslandState.Peek||
  state is IslandState.Assistant||(state as? IslandState.Call)?.incoming==true
 val padH=when{minimal->0.dp;bigLayer->18.dp;else->14.dp}
 val padV=when{minimal->0.dp;state is IslandState.Peek&&!expanded->8.dp;bigLayer->12.dp;else->4.dp}
 Box(m.padding(horizontal=padH,vertical=padV),contentAlignment=Alignment.Center){content()}}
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
 minimal:Boolean=false,holeGuardDp:Float=31f){
 val ctx=LocalContext.current
 when(s){
  is IslandState.Idle->Unit // pure black, camera alone (Apple idle)
  is IslandState.Media->if(minimal)Box(Modifier.fillMaxSize()
    .padding(end=8.dp),contentAlignment=Alignment.CenterEnd){Art(s.art,24.dp)}
   else if(expanded)MediaExpanded(s,interactive,holeGuardDp)
   else HoleSlots(holeGuardDp,{Art(s.art,24.dp)},{Wave(s.playing)})
  is IslandState.Timer->if(minimal)Box(Modifier.fillMaxSize()
    .padding(end=12.dp),contentAlignment=Alignment.CenterEnd){
    Text("⏳",fontSize=15.sp)}
   else if(expanded)TimerExpanded(s,interactive,holeGuardDp)
   else HoleSlots(holeGuardDp,{Text("⏳",fontSize=15.sp)},
    {TimerText(s,13.sp)})
  is IslandState.Peek->Column(Modifier.fillMaxWidth()){
   // Top row slots either side of the hole; title/text below it.
   HoleSlots(holeGuardDp,{AppIcon(s.pkg)},
    {Text("›",color=Color.White.copy(alpha=0.6f),fontSize=20.sp)})
   Spacer(Modifier.height(6.dp))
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
    {Text(if(s.progress>=0)"${s.progress}%" else s.text.ifBlank{s.title},
     color=Color(0xFF30D158),fontSize=14.sp,fontWeight=FontWeight.SemiBold,
     maxLines=1,overflow=TextOverflow.Ellipsis)})
  is IslandState.Alert->HoleSlots(holeGuardDp,
   {Row(verticalAlignment=Alignment.CenterVertically){
     if(s.icon.isNotBlank()){Text(s.icon,fontSize=17.sp);Spacer(Modifier.width(8.dp))}
     Text(s.label,color=Color.White,fontSize=15.sp,fontWeight=FontWeight.SemiBold,
      maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f,false))}},
   {if(s.value.isNotBlank())Text(s.value,color=Color(0xFF30D158),fontSize=15.sp,
     fontWeight=FontWeight.SemiBold,maxLines=1)})
  is IslandState.Call->if(s.incoming)Column(Modifier.fillMaxWidth()){
    // Icon left of hole, answer/decline right of hole, name below.
    HoleSlots(holeGuardDp,{AppIcon(s.pkg)},
     {Row(verticalAlignment=Alignment.CenterVertically){
       CallButton("✕",Color(0xFFFF453A),interactive){
        try{s.decline?.send()}catch(e:Exception){}}
       Spacer(Modifier.width(14.dp))
       CallButton("📞",Color(0xFF30D158),interactive){
        try{s.answer?.send()}catch(e:Exception){}}}})
    Spacer(Modifier.height(6.dp))
    Text(s.name,color=Color.White,fontSize=17.sp,fontWeight=FontWeight.SemiBold,
     maxLines=1,overflow=TextOverflow.Ellipsis)
    Text("mobile",color=Color.White.copy(alpha=0.6f),fontSize=13.sp)}
   else HoleSlots(holeGuardDp,
    {Text("📞",color=Color(0xFF30D158),fontSize=15.sp)},
    {if(s.startedAtMs>0)ElapsedText(s.startedAtMs)})
  is IslandState.Assistant->Column(Modifier.fillMaxWidth(),
   horizontalAlignment=Alignment.CenterHorizontally){
   HoleSlots(holeGuardDp,
    {Text("✦",color=Color(0xFFBF5AF2),fontSize=24.sp)},
    {Text("🎙",fontSize=20.sp)})
   Spacer(Modifier.height(10.dp))
   Text("Listening…",color=Color.White,fontSize=17.sp,fontWeight=FontWeight.SemiBold)
   Spacer(Modifier.height(6.dp));Wave(true)}
  is IslandState.Search->SearchAskCard(interactive)}}
@Composable private fun MinimalGlyph(s:IslandState){when(s){
 is IslandState.Media->Art(s.art,24.dp)
 is IslandState.Timer->TimerText(s,11.sp)
 is IslandState.Call->Text("📞",fontSize=14.sp)
 is IslandState.Live->AppIcon(s.pkg)
 else->Text("•",color=Color.White,fontSize=14.sp)}}
@Composable private fun CallButton(glyph:String,bg:Color,interactive:Boolean,onClick:()->Unit){
 val haptics=LocalHapticFeedback.current
 Box(Modifier.size(48.dp).clip(CircleShape).background(bg)
  .clickable(interactionSource=remember{MutableInteractionSource()},indication=null,
   enabled=interactive){haptics.performHapticFeedback(HapticFeedbackType.LongPress);onClick()},
  contentAlignment=Alignment.Center){Text(glyph,color=Color.White,fontSize=20.sp)}}
@Composable private fun ElapsedText(startMs:Long){
 var now by remember{mutableLongStateOf(System.currentTimeMillis())}
 LaunchedEffect(startMs){while(true){delay(1000);now=System.currentTimeMillis()}}
 val sec=((now-startMs)/1000).coerceAtLeast(0)
 Text(String.format("%d:%02d",sec/60,sec%60),color=Color(0xFF30D158),
  fontSize=15.sp,fontWeight=FontWeight.SemiBold,fontFamily=FontFamily.Monospace)}
@Composable private fun MediaExpanded(s:IslandState.Media,interactive:Boolean,holeGuardDp:Float=31f){
 var tick by remember(s.title,s.positionMs){mutableLongStateOf(0L)}
 LaunchedEffect(s.title,s.playing,s.positionMs){tick=0L
  while(s.playing){delay(1000);tick+=1000}}
 val pos=(s.positionMs+tick).coerceAtLeast(0);val dur=s.durationMs
 Column(Modifier.fillMaxWidth()){
  // Art left of hole, waveform right of hole; title/artist below.
  HoleSlots(holeGuardDp,{Art(s.art,48.dp)},{Wave(s.playing)})
  Spacer(Modifier.height(8.dp))
  Text(s.title.ifBlank{"Now playing"},color=Color.White,fontSize=16.sp,
   fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
  if(s.artist.isNotBlank())Text(s.artist,color=Color.White.copy(alpha=0.6f),
   fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
  Spacer(Modifier.height(8.dp))
  var barW by remember{mutableFloatStateOf(1f)}
  Box(Modifier.fillMaxWidth().height(16.dp)
   .onSizeChanged{barW=it.width.toFloat().coerceAtLeast(1f)}
   .pointerInput(interactive,dur){if(interactive&&dur>0)detectTapGestures{off:Offset->
    MediaControls.seekTo((dur*(off.x/barW)).toLong())}},
   contentAlignment=Alignment.CenterStart){
   Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))
    .background(Color.White.copy(alpha=0.22f)))
   val frac=if(dur>0)(pos.toFloat()/dur).coerceIn(0f,1f) else 0f
   Box(Modifier.fillMaxWidth(frac).height(4.dp).clip(RoundedCornerShape(2.dp))
    .background(Color.White))}
  Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
   Text(fmtMs(pos),color=Color.White.copy(alpha=0.6f),fontSize=11.sp,
    fontFamily=FontFamily.Monospace)
   Text(if(dur>0)"-"+fmtMs((dur-pos).coerceAtLeast(0)) else "",
    color=Color.White.copy(alpha=0.6f),fontSize=11.sp,fontFamily=FontFamily.Monospace)}
  Spacer(Modifier.height(6.dp))
  Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly,
   verticalAlignment=Alignment.CenterVertically){
   ControlButton("⏮",44.dp,interactive){MediaControls.prev()}
   ControlButton(if(s.playing)"⏸" else "▶",56.dp,interactive){MediaControls.playPause()}
   ControlButton("⏭",44.dp,interactive){MediaControls.next()}}}}
private fun fmtMs(ms:Long):String{val sec=ms/1000
 return if(sec>=3600)String.format("%d:%02d:%02d",sec/3600,sec%3600/60,sec%60)
 else String.format("%d:%02d",sec/60,sec%60)}
@Composable private fun ControlButton(glyph:String,size:Dp,interactive:Boolean,onClick:()->Unit){
 val haptics=LocalHapticFeedback.current
 Box(Modifier.size(size).clip(CircleShape).background(Color.White.copy(alpha=0.14f))
  .border(1.dp,shellRimBrush(),CircleShape)
  .clickable(interactionSource=remember{MutableInteractionSource()},indication=null,
   enabled=interactive){haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove);onClick()},
  contentAlignment=Alignment.Center){
  Text(glyph,color=Color.White,fontSize=if(size>50.dp)24.sp else 19.sp)}}
@Composable private fun GlassButton(label:String,interactive:Boolean,onClick:()->Unit){
 Box(Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha=0.16f))
  .border(1.dp,shellRimBrush(),RoundedCornerShape(50))
  .clickable(interactionSource=remember{MutableInteractionSource()},indication=null,
   enabled=interactive,onClick=onClick).padding(horizontal=16.dp,vertical=8.dp)){
  Text(label,color=Color.White,fontSize=14.sp,fontWeight=FontWeight.SemiBold)}}
@Composable private fun TimerText(s:IslandState.Timer,size:TextUnit){
 if(s.paused){val rem=s.remainingMs/1000
  Text(if(rem>=3600)String.format("%d:%02d:%02d",rem/3600,rem%3600/60,rem%60)
   else String.format("%d:%02d",rem/60,rem%60),
   color=Color.White.copy(alpha=0.6f),fontSize=size,
   fontWeight=FontWeight.SemiBold,fontFamily=FontFamily.Monospace)}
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
  color=if(rem<=10)Color(0xFFFF453A) else Color(0xFFFF9F0A),fontSize=size,
  fontWeight=FontWeight.SemiBold,fontFamily=FontFamily.Monospace)}
@Composable private fun TimerExpanded(s:IslandState.Timer,interactive:Boolean,holeGuardDp:Float=31f){
 val ctx=LocalContext.current
 Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally){
  HoleSlots(holeGuardDp,{Text("⏳",fontSize=17.sp)},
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
 else Box(Modifier.size(size).clip(RoundedCornerShape(r)).background(Color.DarkGray),
  contentAlignment=Alignment.Center){
  Text("♪",color=Color.White,fontSize=if(size>30.dp)24.sp else 13.sp)}}
@Composable private fun Wave(playing:Boolean){
 if(!playing){Row(horizontalArrangement=Arrangement.spacedBy(2.dp),
  verticalAlignment=Alignment.CenterVertically){
  listOf(8,14,10,6).forEach{barH->Box(Modifier.width(3.dp).height(barH.dp)
   .clip(RoundedCornerShape(2.dp)).background(Color(0xFFFF9F0A)))}};return}
 val t=rememberInfiniteTransition(label="wave")
 Row(horizontalArrangement=Arrangement.spacedBy(2.dp),
  verticalAlignment=Alignment.CenterVertically){
  for(i in 0..3){val a by t.animateFloat(0.3f,1f,
   infiniteRepeatable(tween(400+i*90),RepeatMode.Reverse),label="b$i")
   // Fixed-size bar, scaleY read in draw phase: no per-frame layout.
   Box(Modifier.width(3.dp).height(20.dp)
    .graphicsLayer{scaleY=0.3f+0.7f*a}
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
     textStyle=TextStyle(color=Color.White,fontSize=20.sp),
     cursorBrush=SolidColor(Color(0xFF64D2FF)),
     keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),
     keyboardActions=KeyboardActions(onSearch={
      if(query.isNotBlank()){SearchActions.openLinkOrSearch(ctx,query);dismiss()}}),
     modifier=Modifier.fillMaxWidth().focusRequester(focus))}
   Box(Modifier.size(40.dp).clip(CircleShape)
    .clickable(interactionSource=remember{MutableInteractionSource()},indication=null,
     enabled=interactive){SearchActions.voice(ctx);dismiss()},
    contentAlignment=Alignment.Center){Text("🎙",fontSize=18.sp)}}
  Spacer(Modifier.height(14.dp))
  Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly){
   listOf("📷" to "Camera","🎵" to "Music","⏰" to "Timer","🔦" to "Torch")
    .forEach{(icon,label)->
     Column(horizontalAlignment=Alignment.CenterHorizontally){
      Box(Modifier.size(52.dp).clip(RoundedCornerShape(14.dp))
       .background(Color.White.copy(alpha=0.14f))
       .border(1.dp,shellRimBrush(),RoundedCornerShape(14.dp))
       .clickable(interactionSource=remember{MutableInteractionSource()},indication=null,
        enabled=interactive){
        when(label){"Camera"->SearchActions.camera(ctx);"Music"->SearchActions.music(ctx)
         "Timer"->SearchActions.timer(ctx,5);"Torch"->SearchActions.torch(ctx)};dismiss()},
       contentAlignment=Alignment.Center){Text(icon,fontSize=24.sp)}
      Text(label,color=Color.White.copy(alpha=0.8f),fontSize=11.sp)}}}
  Spacer(Modifier.height(14.dp))
  val matches=if(query.isBlank())emptyList()
   else apps.filter{it.first.contains(query,true)}.take(4)
  when{
   matches.isNotEmpty()->{
    Text("Apps",color=Color.White,fontSize=15.sp,fontWeight=FontWeight.SemiBold)
    Spacer(Modifier.height(6.dp))
    matches.forEach{(label,pkg)->SuggestionRow("▦",label,interactive){
     SearchActions.launchApp(ctx,pkg);dismiss()}}}
   query.isNotBlank()->SuggestionRow("🔍","Search web for \"$query\"",interactive){
    SearchActions.openLinkOrSearch(ctx,query);dismiss()}
   else->{
    if(!clipboard.isNullOrBlank()){
     Text("On Clipboard",color=Color.White,fontSize=15.sp,fontWeight=FontWeight.SemiBold)
     Spacer(Modifier.height(6.dp))
     SuggestionRow("🔗",clipboard.take(48),interactive){
      SearchActions.openLinkOrSearch(ctx,clipboard);dismiss()}
     Spacer(Modifier.height(10.dp))}
    Text("Suggestions",color=Color.White,fontSize=15.sp,fontWeight=FontWeight.SemiBold)
    Spacer(Modifier.height(6.dp))
    SuggestionRow("✦","Play something",interactive){SearchActions.music(ctx);dismiss()}
    SuggestionRow("✦","Set a 5 minute timer",interactive){SearchActions.timer(ctx,5);dismiss()}
    SuggestionRow("✦","Toggle flashlight",interactive){SearchActions.torch(ctx);dismiss()}}}}}
@Composable private fun SuggestionRow(glyph:String,label:String,interactive:Boolean,
 onClick:()->Unit){
 Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
  .clickable(interactionSource=remember{MutableInteractionSource()},indication=null,
   enabled=interactive,onClick=onClick).padding(vertical=8.dp,horizontal=4.dp),
  verticalAlignment=Alignment.CenterVertically){
  Text(glyph,color=Color(0xFF64D2FF),fontSize=14.sp);Spacer(Modifier.width(10.dp))
  Text(label,color=Color.White.copy(alpha=0.92f),fontSize=15.sp,maxLines=1,
   overflow=TextOverflow.Ellipsis)}}
