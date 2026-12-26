package com.gentastic.isle.data
import android.graphics.Bitmap
import kotlinx.coroutines.flow.MutableStateFlow
sealed interface IslandState{
 data object Idle:IslandState
 data class Media(val title:String,val artist:String,val playing:Boolean,val art:Bitmap?=null,val pkg:String="",val positionMs:Long=0,val durationMs:Long=0):IslandState
 data class Peek(val title:String,val text:String,val pkg:String=""):IslandState
 data class Alert(val label:String,val value:String=""):IslandState
 data class Call(val name:String,val pkg:String=""):IslandState
 data class Timer(val endsAtMs:Long,val label:String="Timer"):IslandState
 data object Assistant:IslandState
 data object Search:IslandState}
object IslandStore{val state=MutableStateFlow<IslandState>(IslandState.Idle)
 val expanded=MutableStateFlow(false)
 // Apple tiers: expanded -> compact -> minimal (icon-only).
 val minimal=MutableStateFlow(false)}
