package com.gentastic.isle.ui
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.dp
import com.gentastic.isle.data.IslandState
@Composable fun IslandPill(state:IslandState){
 val expanded=state !is IslandState.Idle
 val w by animateDpAsState(if(expanded)300.dp else 120.dp,spring(stiffness=Spring.StiffnessLow),label="w")
 val h by animateDpAsState(if(expanded)64.dp else 32.dp,spring(stiffness=Spring.StiffnessLow),label="h")
 Box(Modifier.width(w).height(h).clip(RoundedCornerShape(50))
  .background(Brush.linearGradient(listOf(Color(0xFF111827),Color(0xFF2A211C),Color(0xFF111827))))
  .border(1.dp,Color.White.copy(alpha=.35f),RoundedCornerShape(50)),
  contentAlignment=Alignment.Center){
  Text(when(state){is IslandState.Idle->""
   is IslandState.Media->"${state.title} · ${state.artist}"
   is IslandState.Peek->"${state.title} ${state.text}".trim()
   is IslandState.Alert->state.label
   is IslandState.Call->"Call · ${state.name}"
   is IslandState.Assistant->"Listening…"},
   color=Color(0xFFF5E6D3),maxLines=1)}}
