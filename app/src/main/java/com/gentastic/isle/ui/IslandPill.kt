package com.gentastic.isle.ui
import android.graphics.Bitmap
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.gentastic.isle.data.IslandState
import kotlinx.coroutines.*
@Composable fun IslandPill(state:IslandState){
 val (tw,th)=when(state){
  is IslandState.Idle->18.dp to 18.dp
  is IslandState.Media->150.dp to 36.dp
  is IslandState.Timer->150.dp to 36.dp
  is IslandState.Call->220.dp to 56.dp
  is IslandState.Assistant->220.dp to 56.dp
  else->320.dp to 56.dp}
 val spec=spring<Dp>(dampingRatio=0.72f,stiffness=520f)
 val w by animateDpAsState(tw,spec,label="w"); val h by animateDpAsState(th,spec,label="h")
 Box(Modifier.width(w).height(h).clip(RoundedCornerShape(50)).background(Color.Black),contentAlignment=Alignment.Center){
  AnimatedContent(state,transitionSpec={
   (fadeIn(tween(200))+scaleIn(tween(200),initialScale=0.9f)).togetherWith(fadeOut(tween(150))+scaleOut(tween(150),targetScale=0.9f))
  },label="c"){s->
   Box(Modifier.fillMaxSize().blur(0.dp).padding(horizontal=14.dp),contentAlignment=Alignment.Center){Content(s)}
  }}}
@Composable private fun Content(s:IslandState){
 when(s){
  is IslandState.Idle->{}
  is IslandState.Media->Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
   Art(s.art); Wave(s.playing)}
  is IslandState.Timer->{var now by remember{mutableLongStateOf(System.currentTimeMillis())}
   LaunchedEffect(s.endsAtMs){while(true){now=System.currentTimeMillis();delay(500)}}
   val rem=((s.endsAtMs-now)/1000).coerceAtLeast(0)
   Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
    Text("⏳",fontSize=15.sp)
    Text(String.format("%d:%02d",rem/60,rem%60),color=if(rem<=10)Color(0xFFFF453A) else Color(0xFFFF9F0A),fontSize=15.sp,fontWeight=FontWeight.SemiBold,fontFamily=FontFamily.Monospace)}}
  is IslandState.Peek->Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
   AppIcon(s.pkg);Spacer(Modifier.width(10.dp))
   Column(Modifier.weight(1f)){
    Text(s.title,color=Color.White,fontSize=15.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
    if(s.text.isNotBlank())Text(s.text,color=Color.White.copy(alpha=.6f),fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis)}}
  is IslandState.Alert->Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
   Text(s.label,color=Color.White,fontSize=15.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
   if(s.value.isNotBlank())Text(s.value,color=Color(0xFF30D158),fontSize=15.sp,fontWeight=FontWeight.SemiBold)}
  is IslandState.Call->Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
   AppIcon(s.pkg);Spacer(Modifier.width(10.dp))
   Text(s.name,color=Color.White,fontSize=15.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f))
   Text("📞",fontSize=16.sp)}
  is IslandState.Assistant->Text("Listening…",color=Color.White,fontSize=15.sp,fontWeight=FontWeight.SemiBold)}}
@Composable private fun Art(b:Bitmap?){
 if(b!=null)Image(b.asImageBitmap(),null,Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)),contentScale=ContentScale.Crop)
 else Box(Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)).background(Color.DarkGray),contentAlignment=Alignment.Center){Text("♪",color=Color.White,fontSize=13.sp)}}
@Composable private fun Wave(playing:Boolean){
 val t=rememberInfiniteTransition(label="wave")
 Row(horizontalArrangement=Arrangement.spacedBy(2.dp),verticalAlignment=Alignment.CenterVertically){
  for(i in 0..3){val a by t.animateFloat(0.3f,1f,infiniteRepeatable(tween(400+i*90),RepeatMode.Reverse),label="b$i")
   Box(Modifier.width(3.dp).height(if(playing)(6+14*a).dp else 6.dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFFFF9F0A)))}}}
@Composable private fun AppIcon(pkg:String){
 val ctx=LocalContext.current
 var bmp by remember(pkg){mutableStateOf<Bitmap?>(null)}
 LaunchedEffect(pkg){if(pkg.isNotBlank())withContext(Dispatchers.IO){
  try{val d=ctx.packageManager.getApplicationIcon(pkg)
   val b=Bitmap.createBitmap(96,96,Bitmap.Config.ARGB_8888);val c=android.graphics.Canvas(b);d.setBounds(0,0,96,96);d.draw(c);bmp=b}catch(e:Exception){}}}
 if(bmp!=null)Image(bmp!!.asImageBitmap(),null,Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)))
 else Box(Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(Color.DarkGray))}
