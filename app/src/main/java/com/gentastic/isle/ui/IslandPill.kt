package com.gentastic.isle.ui
import android.content.Intent
import android.graphics.Bitmap
import android.provider.AlarmClock
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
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

/** iOS behaviour: tap expand/collapse, long-press Search, swipe up
 * dismiss/collapse, swipe down expand, sideways track skip. Gesture
 * target >=80x64dp around visual shell (idle camera pill ~14dp inside
 * status-bar touch zone was untappable in v0.3). */
@Composable fun IslandPill(state:IslandState,idleMode:String="camera",holeWDp:Float=18f,
 holeHDp:Float=18f,calibScale:Float=1f,maxWDp:Float=368f,calibShape:String="circle"){
 var displayed by remember{mutableStateOf(state)}
 var previous by remember{mutableStateOf<IslandState?>(null)}
 val morph=remember{Animatable(1f)}
 val expanded by IslandStore.expanded.collectAsState()
 val minimal by IslandStore.minimal.collectAsState()
 var lastTouch by remember{mutableLongStateOf(0L)}
 val haptics=LocalHapticFeedback.current
 LaunchedEffect(state){
  if(displayed::class==state::class){displayed=state;previous=null;morph.snapTo(1f)
   if(state is IslandState.Media&&state.playing)IslandStore.minimal.value=false}
  else{previous=displayed;displayed=state;IslandStore.minimal.value=false
   if(state !is IslandState.Media&&state !is IslandState.Peek&&state !is IslandState.Timer)
    IslandStore.expanded.value=false
   morph.snapTo(0f);morph.animateTo(1f,tween(320,easing=FastOutSlowInEasing));previous=null}}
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
   displayed is IslandState.Timer->{delay(30000);IslandStore.minimal.value=true}
   else->Unit}}
 val expandable=displayed is IslandState.Media||displayed is IslandState.Peek||
  displayed is IslandState.Timer
 val (tw0,th)=when(displayed){
  is IslandState.Idle->if(idleMode=="dynamic")124.dp to 36.dp
   else{val d=(minOf(holeWDp,holeHDp)*calibScale).dp.coerceIn(12.dp,26.dp)
    if(calibShape=="capsule")(d*1.7f) to d else d to d}
  is IslandState.Search->368.dp to 384.dp
  is IslandState.Media->when{expanded->368.dp to 168.dp;minimal->64.dp to 37.dp;else->156.dp to 37.dp}
  is IslandState.Timer->when{expanded->368.dp to 128.dp;minimal->56.dp to 37.dp;else->144.dp to 37.dp}
  is IslandState.Call->368.dp to 120.dp
  is IslandState.Assistant->368.dp to 140.dp
  is IslandState.Peek->if(expanded)368.dp to 132.dp else 320.dp to 56.dp
  is IslandState.Alert->320.dp to 56.dp}
 val tw=minOf(tw0,maxWDp.dp)
 val big=displayed is IslandState.Search||expanded||displayed is IslandState.Call||
  displayed is IslandState.Assistant
 val spec=remember{spring<Dp>(dampingRatio=0.72f,stiffness=520f)}
 val bigSpec=remember{spring<Dp>(dampingRatio=0.85f,stiffness=380f)}
 val w by animateDpAsState(tw,if(big)bigSpec else spec,label="w")
 val h by animateDpAsState(th,if(big)bigSpec else spec,label="h")
 val radius by animateDpAsState(if(big)44.dp else th/2,if(big)bigSpec else spec,label="r")
 val shape=RoundedCornerShape(radius)
 val clock=rememberInfiniteTransition(label="glass")
 val glassTime by clock.animateFloat(0f,6.283f,
  infiniteRepeatable(tween(6000,easing=FastOutSlowInEasing),RepeatMode.Restart),label="t")
 var pressed by remember{mutableStateOf(false)}
 val pressScale by animateFloatAsState(if(pressed)0.96f else 1f,
  spring(dampingRatio=0.6f,stiffness=600f),label="press")
 val p=morph.value
 fun collapseOrDismiss(){when{
  expanded->IslandStore.expanded.value=false
  displayed is IslandState.Search||displayed is IslandState.Peek||
   displayed is IslandState.Alert->IslandStore.state.value=IslandState.Idle}}
 fun onTap(){haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove);when{
  minimal->IslandStore.minimal.value=false
  displayed is IslandState.Search->IslandStore.state.value=IslandState.Idle
  expandable->IslandStore.expanded.value=!expanded
  displayed is IslandState.Alert->IslandStore.state.value=IslandState.Idle
  displayed is IslandState.Idle->IslandStore.state.value=IslandState.Search
  else->Unit}}
 fun onLongPress(){haptics.performHapticFeedback(HapticFeedbackType.LongPress)
  IslandStore.expanded.value=false
  IslandStore.state.value=if(displayed is IslandState.Search)IslandState.Idle else IslandState.Search}
 var dragX by remember{mutableFloatStateOf(0f)}
 var dragY by remember{mutableFloatStateOf(0f)}
 Box(Modifier.width(w+12.dp).height(h+12.dp)
  .pointerInput(displayed::class,expanded){detectTapGestures(
   onPress={pressed=true;lastTouch=System.currentTimeMillis();tryAwaitRelease();pressed=false},
   onTap={onTap()},onLongPress={onLongPress()})}
  .pointerInput(displayed::class,expanded){detectDragGestures(
   onDragStart={dragX=0f;dragY=0f;lastTouch=System.currentTimeMillis()},
   onDrag={change,amount->change.consume();dragX+=amount.x;dragY+=amount.y},
   onDragEnd={val ax=abs(dragX);val ay=abs(dragY);when{
    ay>ax&&dragY<-48f->collapseOrDismiss()
    ay>ax&&dragY>48f->if(expandable)IslandStore.expanded.value=true
     else if(displayed is IslandState.Idle)IslandStore.state.value=IslandState.Search
    ax>64f&&displayed is IslandState.Media->{
     haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
     if(dragX<0)MediaControls.next() else MediaControls.prev()}
    ax>64f&&(displayed is IslandState.Peek||displayed is IslandState.Search)->
     IslandStore.state.value=IslandState.Idle}})},
  contentAlignment=Alignment.Center){
  Box(Modifier.width(w).height(h)
   .graphicsLayer{scaleX=pressScale;scaleY=pressScale}
   .clip(shape)
   .background(if(big)Brush.verticalGradient(listOf(Color(0xF21C1C1E),Color(0xE62C2C2E)))
    else Brush.verticalGradient(listOf(Color.Black,Color.Black)))
   .liquidGlass(time=if(big)glassTime else p*3.14f,radiusDp=radius.value,
    intensity=if(big)1f else 0.45f,shape=shape),
   contentAlignment=Alignment.Center){
   previous?.let{old->MorphLayer(1f-p,p*10f,1f-0.06f*p){Content(old,false,false)}}
   MorphLayer(p,(1f-p)*10f,0.94f+0.06f*p){Content(displayed,expanded,true,minimal)}}}}
@Composable private fun MorphLayer(alpha:Float,blurDp:Float,scale:Float,
 content:@Composable ()->Unit){
 if(alpha<=0.01f)return
 var m:Modifier=Modifier.fillMaxSize().graphicsLayer{this.alpha=alpha;scaleX=scale;scaleY=scale}
 if(blurDp>0.4f)m=m.blur(blurDp.dp)
 Box(m.padding(horizontal=16.dp),contentAlignment=Alignment.Center){content()}}
@Composable private fun Content(s:IslandState,expanded:Boolean,interactive:Boolean,minimal:Boolean=false){
 val ctx=LocalContext.current
 when(s){
  is IslandState.Idle->Unit
  is IslandState.Media->if(minimal)Art(s.art,24.dp)
   else if(expanded)MediaExpanded(s,interactive) else Row(
   Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
   horizontalArrangement=Arrangement.SpaceBetween){Art(s.art,24.dp);Wave(s.playing)}
  is IslandState.Timer->if(minimal)Text("⏳",fontSize=15.sp)
   else if(expanded)TimerExpanded(s,interactive) else Row(
   Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
   horizontalArrangement=Arrangement.SpaceBetween){
   Text("⏳",fontSize=15.sp);CountdownText(s.endsAtMs,15.sp)}
  is IslandState.Peek->Column(Modifier.fillMaxWidth()){
   Row(verticalAlignment=Alignment.CenterVertically){AppIcon(s.pkg);Spacer(Modifier.width(10.dp))
    Column(Modifier.weight(1f)){
     Text(s.title,color=Color.White,fontSize=15.sp,fontWeight=FontWeight.SemiBold,
      maxLines=1,overflow=TextOverflow.Ellipsis)
     if(s.text.isNotBlank())Text(s.text,color=Color.White.copy(alpha=0.6f),fontSize=13.sp,
      maxLines=if(expanded)3 else 1,overflow=TextOverflow.Ellipsis)}}
   if(expanded&&s.pkg.isNotBlank()){Spacer(Modifier.height(10.dp))
    GlassButton("Open app",interactive){SearchActions.launchApp(ctx,s.pkg)
     IslandStore.state.value=IslandState.Idle}}}
  is IslandState.Alert->Row(Modifier.fillMaxWidth(),
   verticalAlignment=Alignment.CenterVertically,
   horizontalArrangement=Arrangement.SpaceBetween){
   Text(s.label,color=Color.White,fontSize=15.sp,fontWeight=FontWeight.SemiBold,
    maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f))
   if(s.value.isNotBlank())Text(s.value,color=Color(0xFF30D158),fontSize=15.sp,
    fontWeight=FontWeight.SemiBold)}
  is IslandState.Call->Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
   AppIcon(s.pkg);Spacer(Modifier.width(12.dp))
   Column(Modifier.weight(1f)){
    Text(s.name,color=Color.White,fontSize=17.sp,fontWeight=FontWeight.SemiBold,
     maxLines=1,overflow=TextOverflow.Ellipsis)
    Text("mobile · Isle",color=Color.White.copy(alpha=0.6f),fontSize=13.sp)}
   Text("📞",fontSize=22.sp)}
  is IslandState.Assistant->Row(Modifier.fillMaxWidth(),
   verticalAlignment=Alignment.CenterVertically,
   horizontalArrangement=Arrangement.SpaceBetween){
   Text("✦",color=Color(0xFFBF5AF2),fontSize=24.sp)
   Column(horizontalAlignment=Alignment.CenterHorizontally){
    Text("Listening…",color=Color.White,fontSize=17.sp,fontWeight=FontWeight.SemiBold)
    Wave(true)}
   Text("🎙",fontSize=20.sp)}
  is IslandState.Search->SearchAskCard(interactive)}}
@Composable private fun MediaExpanded(s:IslandState.Media,interactive:Boolean){
 var tick by remember(s.title,s.positionMs){mutableLongStateOf(0L)}
 LaunchedEffect(s.title,s.playing,s.positionMs){tick=0L
  while(s.playing){delay(1000);tick+=1000}}
 val pos=(s.positionMs+tick).coerceAtLeast(0);val dur=s.durationMs
 Column(Modifier.fillMaxWidth()){
  Row(verticalAlignment=Alignment.CenterVertically){Art(s.art,56.dp);Spacer(Modifier.width(12.dp))
   Column(Modifier.weight(1f)){
    Text(s.title.ifBlank{"Now playing"},color=Color.White,fontSize=16.sp,
     fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
    if(s.artist.isNotBlank())Text(s.artist,color=Color.White.copy(alpha=0.6f),
     fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis)}
   Wave(s.playing)}
  Spacer(Modifier.height(12.dp))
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
@Composable private fun TimerExpanded(s:IslandState.Timer,interactive:Boolean){
 val ctx=LocalContext.current
 Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally){
  Text(s.label,color=Color.White.copy(alpha=0.6f),fontSize=13.sp)
  CountdownText(s.endsAtMs,40.sp);Spacer(Modifier.height(8.dp))
  GlassButton("Open Clock",interactive){
   try{ctx.startActivity(Intent(AlarmClock.ACTION_SHOW_TIMERS)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}catch(e:Exception){}
   IslandStore.expanded.value=false}}}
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
   Box(Modifier.width(3.dp).height((6+14*a).dp).clip(RoundedCornerShape(2.dp))
    .background(Color(0xFFFF9F0A)))}}}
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
 fun dismiss(){IslandStore.state.value=IslandState.Idle}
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
