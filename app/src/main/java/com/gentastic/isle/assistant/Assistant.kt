package com.gentastic.isle.assistant
import android.os.Bundle
import android.service.voice.*
import android.speech.RecognitionService
import com.gentastic.isle.data.*
class IsleVoiceInteractionService:VoiceInteractionService()
/** Default-assistant session: long-press home / power / corner swipe
 * lands here instead of Gemini. The island IS the assistant UI --
 * AssistantEngine listens, runs device commands, asks Gemini, and
 * speaks the answer from the pill. No Gemini pill, no separate card. */
class IsleSessionService:VoiceInteractionSessionService(){
 override fun onNewSession(args:Bundle?):VoiceInteractionSession=
  object:VoiceInteractionSession(this){
  override fun onShow(args:Bundle?,showFlags:Int){
   // Overlay must be running to draw the pill.
   try{startForegroundService(android.content.Intent(
    this@IsleSessionService,com.gentastic.isle.service.IslandService::class.java))}
   catch(e:Exception){}
   AssistantEngine.start(this@IsleSessionService)}
  override fun onHide(){AssistantEngine.stop()}}}
/** Required by the voice-interaction declaration. Isle itself never
 * uses it (AssistantEngine picks Google's recognizer explicitly --
 * using our own would loop); other apps get a clean error instead
 * of hanging. */
class IsleRecognitionService:RecognitionService(){
 override fun onStartListening(intent:android.content.Intent,listener:Callback){
  try{listener.error(android.speech.SpeechRecognizer.ERROR_CLIENT)}
  catch(e:Exception){}}
 override fun onCancel(listener:Callback){}
 override fun onStopListening(listener:Callback){}}
