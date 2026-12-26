package com.gentastic.isle.assistant
import android.os.Bundle
import android.service.voice.*
import android.speech.RecognitionService
import com.gentastic.isle.data.*
class IsleVoiceInteractionService:VoiceInteractionService()
class IsleSessionService:VoiceInteractionSessionService(){
 override fun onNewSession(args:Bundle?):VoiceInteractionSession=object:VoiceInteractionSession(this){
  override fun onShow(args:Bundle?,showFlags:Int){IslandStore.state.value=IslandState.Assistant}
  override fun onHide(){IslandStore.state.value=IslandState.Idle}}}
class IsleRecognitionService:RecognitionService(){
 override fun onStartListening(intent:android.content.Intent,listener:Callback){}
 override fun onCancel(listener:Callback){}
 override fun onStopListening(listener:Callback){}}
