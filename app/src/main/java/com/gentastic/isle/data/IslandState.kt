package com.gentastic.isle.data
import kotlinx.coroutines.flow.MutableStateFlow
sealed interface IslandState{data object Idle:IslandState
 data class Media(val title:String,val artist:String,val playing:Boolean):IslandState
 data class Peek(val title:String,val text:String):IslandState
 data class Alert(val label:String):IslandState
 data class Call(val name:String):IslandState
 data object Assistant:IslandState}
object IslandStore{val state=MutableStateFlow<IslandState>(IslandState.Idle)}
