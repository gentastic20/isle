package com.gentastic.isle.ui
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.gentastic.isle.data.IslandState
/** OriginOS-style water-drop morph: stretch toward opening direction + blur resolve.
 *  Transient only; at rest no blur layer, no per-frame work. */
@Composable fun WaterDrop(state:IslandState,anchorOffsetDp:Float,opening:String,content: @Composable () -> Unit){
 val morph=remember{Animatable(1f)}; var last by remember{mutableStateOf(state.javaClass)}
 LaunchedEffect(state.javaClass){if(last!=state.javaClass){last=state.javaClass;morph.snapTo(0f)
  morph.animateTo(1f,spring(dampingRatio=0.55f,stiffness=380f))}}
 val p=morph.value.coerceIn(0f,1.15f)
 // Compact/idle hug the camera anchor; banner/expanded settle to screen centre.
 val hug=state is IslandState.Idle||state is IslandState.Media||state is IslandState.Timer
 val dir=when(opening){"left"->-1f;"right"->1f;else->if(anchorOffsetDp<0)-1f else 1f}
 val targetX=if(hug)anchorOffsetDp else 0f
 val x by animateFloatAsState(targetX,spring(dampingRatio=0.72f,stiffness=520f),label="anchorX")
 var m:Modifier=Modifier.offset(x=x.dp).graphicsLayer{
  scaleX=1f+0.14f*(1f-p)*dir*dir; scaleY=1f-0.10f*(1f-p); alpha=0.35f+0.65f*p.coerceAtMost(1f)}
 if(p<0.92f)m=m.blur(((1f-p)*10f).dp)
 Box(m){content()}}
