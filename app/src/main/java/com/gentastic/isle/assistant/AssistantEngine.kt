package com.gentastic.isle.assistant
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.MediaStore
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.gentastic.isle.data.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * The assistant behind the blob. Isle takes the default-assistant
 * role, so the Gemini pill/animation never appears; this engine is
 * what actually answers:
 *  - Speech in: the system recognizer (Google's, explicitly NOT
 *    Isle's own stub RecognitionService, which would loop), with
 *    live partial transcript + mic level driving the island wave.
 *  - Device commands run on-device, no network: timer, alarm,
 *    flashlight, open app, media transport / play-from-search,
 *    navigation, web search, camera, volume, time/date/battery.
 *  - Everything else is a Gemini question: answered by the Gemini
 *    API with the user's own free AI Studio key (Settings), shown
 *    in the island and spoken. No key -> opens the Gemini app if
 *    installed, else web search, and says why. Isle cannot silently
 *    borrow the Gemini app's account -- no public API for that.
 *  - Speech out: system TTS. Tap / swipe-up on the island stops it.
 * Zero cost at idle: recognizer + TTS exist only during a session.
 */
object AssistantEngine{
 private val main=Handler(Looper.getMainLooper())
 @Volatile private var recognizer:SpeechRecognizer?=null
 @Volatile private var tts:TextToSpeech?=null
 @Volatile private var ttsReady=false
 @Volatile private var session=0
 @Volatile private var appCtx:Context?=null

 fun start(ctx:Context){
  val c=ctx.applicationContext;appCtx=c
  val id=++session
  stopInternal(keepSession=true)
  show("listening")
  if(ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=
   android.content.pm.PackageManager.PERMISSION_GRANTED){
   fail(id,"Microphone permission needed — grant it in Isle settings.");return}
  main.post{
   if(id!=session)return@post
   val comp=recognizerComponent(c)
   val rec=try{
    if(comp!=null)SpeechRecognizer.createSpeechRecognizer(c,comp)
    else SpeechRecognizer.createSpeechRecognizer(c)
   }catch(e:Exception){null}
   if(rec==null||!SpeechRecognizer.isRecognitionAvailable(c)){
    fail(id,"No speech recognizer on this phone.");return@post}
   recognizer=rec
   rec.setRecognitionListener(listener(c,id))
   val intent=Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply{
    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
     RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS,true)
    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,3)
    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,1400L)
    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,900L)}
   try{rec.startListening(intent)}
   catch(e:Exception){fail(id,"Couldn't start listening. Try again.")}}}
 /** Explicit non-Isle recognizer: as default assistant our own
  * RecognitionService would otherwise be picked and hear nothing. */
 private fun recognizerComponent(c:Context):ComponentName?{
  val services=try{c.packageManager.queryIntentServices(
   Intent(android.speech.RecognitionService.SERVICE_INTERFACE),0)}
   catch(e:Exception){emptyList()}
  val others=services.filter{it.serviceInfo.packageName!=c.packageName}
  val pick=others.firstOrNull{
   it.serviceInfo.packageName=="com.google.android.googlequicksearchbox"}
   ?:others.firstOrNull{it.serviceInfo.packageName.contains("google",true)}
   ?:others.firstOrNull()
  return pick?.let{ComponentName(it.serviceInfo.packageName,it.serviceInfo.name)}}
 private fun listener(c:Context,id:Int)=object:RecognitionListener{
  override fun onReadyForSpeech(p:Bundle?){}
  override fun onBeginningOfSpeech(){}
  override fun onRmsChanged(rms:Float){
   if(id!=session)return
   val cur=IslandStore.currentTransient() as? IslandState.Assistant?:return
   if(cur.phase!="listening")return
   // rms dB roughly -2..10 -> 0..1 for the wave bars.
   val level=((rms+2f)/12f).coerceIn(0.05f,1f)
   if(kotlin.math.abs(level-cur.level)>0.08f)
    IslandStore.showTransient(cur.copy(level=level))}
  override fun onBufferReceived(b:ByteArray?){}
  override fun onEndOfSpeech(){if(id==session)show("thinking",
   transcript=(IslandStore.currentTransient() as? IslandState.Assistant)?.transcript?:"")}
  override fun onError(error:Int){
   if(id!=session)return
   // NO_MATCH / SPEECH_TIMEOUT with a partial already shown: use it.
   val partial=(IslandStore.currentTransient() as? IslandState.Assistant)
    ?.transcript?.trim().orEmpty()
   if(partial.isNotBlank()&&(error==SpeechRecognizer.ERROR_NO_MATCH||
     error==SpeechRecognizer.ERROR_SPEECH_TIMEOUT)){handle(c,id,partial);return}
   fail(id,when(error){
    SpeechRecognizer.ERROR_NO_MATCH,
    SpeechRecognizer.ERROR_SPEECH_TIMEOUT->"Didn't catch that. Try again."
    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS->
     "Microphone permission needed — grant it in Isle settings."
    SpeechRecognizer.ERROR_NETWORK,SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
    SpeechRecognizer.ERROR_SERVER->"Speech service is offline right now."
    else->"Listening failed. Try again."})}
  override fun onResults(results:Bundle?){
   if(id!=session)return
   val text=results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
    ?.firstOrNull()?.trim().orEmpty()
   if(text.isBlank())fail(id,"Didn't catch that. Try again.")
   else handle(c,id,text)}
  override fun onPartialResults(partial:Bundle?){
   if(id!=session)return
   val text=partial?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
    ?.firstOrNull()?.trim().orEmpty()
   if(text.isNotBlank())show("listening",transcript=text,
    level=(IslandStore.currentTransient() as? IslandState.Assistant)?.level?:0.3f)}
  override fun onEvent(type:Int,params:Bundle?){}}
 fun stop(){
  session++
  stopInternal(keepSession=false)
  IslandStore.dismissTransient()}
 private fun stopInternal(keepSession:Boolean){
  main.post{try{recognizer?.cancel()}catch(e:Exception){}
   try{recognizer?.destroy()}catch(e:Exception){};recognizer=null
   try{tts?.stop()}catch(e:Exception){}}}
 private fun show(phase:String,transcript:String="",response:String="",
  level:Float=0.3f)=IslandStore.showTransient(
  IslandState.Assistant(phase,transcript,response,level))
 private fun fail(id:Int,msg:String){
  if(id!=session)return
  show("error",response=msg)
  main.postDelayed({if(id==session)IslandStore.dismissTransient()},4200)}
 private fun answer(c:Context,id:Int,transcript:String,text:String,
  speak:Boolean=true,dismissMs:Long=9000){
  if(id!=session)return
  show("speaking",transcript,text)
  if(speak)speak(c,id,text)
  main.postDelayed({if(id==session)IslandStore.dismissTransient()},dismissMs)}
 private fun speak(c:Context,id:Int,text:String){
  main.post{
   if(id!=session)return@post
   val existing=tts
   if(existing!=null&&ttsReady){existing.speak(text,
    TextToSpeech.QUEUE_FLUSH,null,"isle-$id");return@post}
   tts=TextToSpeech(c){status->
    ttsReady=status==TextToSpeech.SUCCESS
    if(ttsReady&&id==session){
     tts?.language=Locale.getDefault()
     tts?.setOnUtteranceProgressListener(object:UtteranceProgressListener(){
      override fun onStart(u:String?){}
      override fun onDone(u:String?){
       // Answer read out: collapse shortly after, Apple-style.
       main.postDelayed({if(id==session)IslandStore.dismissTransient()},1600)}
      @Deprecated("deprecated") override fun onError(u:String?){}})
     tts?.speak(text,TextToSpeech.QUEUE_FLUSH,null,"isle-$id")}}}}

 /** Command router: device actions first (instant, offline), then
  * Gemini for anything that is actually a question. */
 private fun handle(c:Context,id:Int,raw:String){
  val q=raw.trim().trimEnd('.','!','?')
  val s=q.lowercase(Locale.US)
  show("thinking",transcript=q)
  fun done(text:String,dismissMs:Long=5200)=answer(c,id,q,text,dismissMs=dismissMs)
  // Timer: "set a timer for 5 minutes", "timer 30 seconds"
  Regex("""timer(?: for)? (\d+)\s*(second|minute|hour)s?""").find(s)?.let{m->
   val n=m.groupValues[1].toIntOrNull()?:0
   val secs=n*when(m.groupValues[2]){"hour"->3600;"minute"->60;else->1}
   if(secs>0){setTimer(c,secs)
    done("Timer set for ${m.groupValues[1]} ${m.groupValues[2]}"+
     if(n==1)"" else "s");return}}
  // Alarm: "set an alarm for 7:30 am"
  Regex("""alarm(?: for)? (\d{1,2})(?::(\d{2}))?\s*(am|pm)?""").find(s)?.let{m->
   var hour=m.groupValues[1].toIntOrNull()?:-1
   val min=m.groupValues[2].toIntOrNull()?:0
   when(m.groupValues[3]){"pm"->if(hour<12)hour+=12;"am"->if(hour==12)hour=0}
   if(hour in 0..23){try{c.startActivity(Intent(AlarmClock.ACTION_SET_ALARM)
     .putExtra(AlarmClock.EXTRA_HOUR,hour)
     .putExtra(AlarmClock.EXTRA_MINUTES,min)
     .putExtra(AlarmClock.EXTRA_SKIP_UI,true)
     .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}catch(e:Exception){}
    done("Alarm set for ${m.groupValues[1]}:"+
     "%02d".format(min)+" ${m.groupValues[3]}".trim());return}}
  if(s.contains("flashlight")||s.contains("torch")){
   val wantOn=when{s.contains("off")->false;s.contains("on")->true;else->null}
   val now=if(wantOn==null||wantOn!=TorchState.on)SearchActions.torch(c)
    else TorchState.on
   done("Flashlight ${if(now)"on" else "off"}");return}
  if(s.startsWith("open ")||s.startsWith("launch ")){
   val name=q.substringAfter(' ').trim()
   val app=SearchActions.installedApps(c).firstOrNull{
    it.first.equals(name,true)}
    ?:SearchActions.installedApps(c).firstOrNull{
     it.first.contains(name,true)||name.contains(it.first,true)}
   if(app!=null){SearchActions.launchApp(c,app.second)
    done("Opening ${app.first}",3600);return}
   // fall through to Gemini/search below
  }
  when{
   s=="pause"||s.startsWith("pause ")||s=="stop music"||
    s=="stop the music"->{MediaControls.playPause();done("Paused");return}
   s=="resume"||s=="play"||s=="play music"||s=="resume music"->
    {MediaControls.playPause();done("Playing");return}
   s.contains("next song")||s.contains("next track")||s=="skip"->
    {MediaControls.next();done("Next track");return}
   s.contains("previous song")||s.contains("last song")->
    {MediaControls.prev();done("Previous track");return}
   s.startsWith("play ")->{
    val query=q.substring(5).trim()
    try{c.startActivity(Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
     .putExtra(MediaStore.EXTRA_MEDIA_FOCUS,"vnd.android.cursor.item/*")
     .putExtra(android.app.SearchManager.QUERY,query)
     .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}catch(e:Exception){
     SearchActions.openLinkOrSearch(c,"play $query")}
    done("Playing $query",4200);return}
   s.contains("volume up")||s.contains("louder")->
    {adjustVolume(c,AudioManager.ADJUST_RAISE);done("Volume up");return}
   s.contains("volume down")||s.contains("quieter")->
    {adjustVolume(c,AudioManager.ADJUST_LOWER);done("Volume down");return}
   s=="mute"||s.contains("mute the")->
    {adjustVolume(c,AudioManager.ADJUST_MUTE);done("Muted");return}
   s.contains("take a photo")||s.contains("take a picture")||
    s=="open camera"||s=="camera"->{SearchActions.camera(c)
    done("Camera",3200);return}
   s.startsWith("navigate to ")||s.startsWith("directions to ")||
    s.startsWith("take me to ")->{
    val dest=q.substringAfter(" to ").trim()
    try{c.startActivity(Intent(Intent.ACTION_VIEW,
     Uri.parse("geo:0,0?q="+Uri.encode(dest)))
     .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}catch(e:Exception){
     SearchActions.openLinkOrSearch(c,"directions to $dest")}
    done("Navigating to $dest",4200);return}
   s.startsWith("call ")->{
    // No contacts permission by design: hand the name to the dialer.
    try{c.startActivity(Intent(Intent.ACTION_DIAL)
     .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}catch(e:Exception){}
    done("Opening dialer for ${q.substring(5).trim()}",4200);return}
   s.contains("what time")||s=="time"->{
    done("It's "+SimpleDateFormat("h:mm a",Locale.US).format(Date()));return}
   s.contains("what day")||s.contains("what date")||s.contains("today's date")->
    {done(SimpleDateFormat("EEEE, d MMMM",Locale.US).format(Date()));return}
   s.contains("battery")->{val bm=c.getSystemService(
     android.os.BatteryManager::class.java)
    val pct=bm?.getIntProperty(
     android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)?:-1
    done(if(pct>=0)"Battery is at $pct percent" else "Battery level unknown")
    return}
   s.startsWith("search for ")||s.startsWith("google ")->
    {val query=q.substringAfter(' ').removePrefix("for ").trim()
     SearchActions.openLinkOrSearch(c,query)
     done("Searching for $query",4200);return}}
  askGemini(c,id,q)}
 private fun setTimer(c:Context,secs:Int){
  try{c.startActivity(Intent(AlarmClock.ACTION_SET_TIMER)
   .putExtra(AlarmClock.EXTRA_LENGTH,secs)
   .putExtra(AlarmClock.EXTRA_MESSAGE,"Timer")
   .putExtra(AlarmClock.EXTRA_SKIP_UI,true)
   .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}catch(e:Exception){}}
 private fun adjustVolume(c:Context,dir:Int){
  try{c.getSystemService(AudioManager::class.java)
   ?.adjustStreamVolume(AudioManager.STREAM_MUSIC,dir,
    AudioManager.FLAG_SHOW_UI)}catch(e:Exception){}}
 private fun askGemini(c:Context,id:Int,q:String){
  val key=Prefs(c).geminiKey.trim()
  if(key.isBlank()){
   // No key: the Gemini app itself is the honest fallback (Isle
   // can't drive another app's account). Say so, open it if present.
   val gemini=c.packageManager.getLaunchIntentForPackage(
    "com.google.android.apps.bard")
   if(gemini!=null){
    answer(c,id,q,"Add a free Gemini API key in Isle settings and "+
     "I'll answer right here. Opening Gemini for now.",dismissMs=6500)
    main.postDelayed({if(id==session)try{c.startActivity(
     gemini.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}catch(e:Exception){}},900)}
   else{
    answer(c,id,q,"Add a free Gemini API key in Isle settings and "+
     "I'll answer right here. Searching the web instead.",dismissMs=6500)
    main.postDelayed({if(id==session)
     SearchActions.openLinkOrSearch(c,q)},900)}
   return}
  thread(name="isle-gemini"){
   val text=try{geminiRequest(key,q)}catch(e:Exception){null}
   main.post{if(id!=session)return@post
    if(text.isNullOrBlank())
     answer(c,id,q,"Gemini didn't answer — check the API key or connection.",
      dismissMs=6500)
    else answer(c,id,q,text,dismissMs=16000)}}}
 private fun geminiRequest(key:String,q:String):String?{
  val conn=URL("https://generativelanguage.googleapis.com/v1beta/"+
   "models/gemini-2.5-flash:generateContent")
   .openConnection() as HttpURLConnection
  conn.requestMethod="POST";conn.doOutput=true
  conn.connectTimeout=15000;conn.readTimeout=30000
  conn.setRequestProperty("Content-Type","application/json")
  conn.setRequestProperty("x-goog-api-key",key)
  val body=JSONObject()
   .put("systemInstruction",JSONObject().put("parts",JSONArray()
    .put(JSONObject().put("text",
     "You are Isle, a voice assistant in a phone's Dynamic Island. "+
     "Answer in at most 3 short spoken sentences, plain text, no markdown."))))
   .put("contents",JSONArray().put(JSONObject().put("parts",JSONArray()
    .put(JSONObject().put("text",q)))))
  conn.outputStream.use{it.write(body.toString().toByteArray())}
  if(conn.responseCode !in 200..299){conn.disconnect();return null}
  val json=JSONObject(conn.inputStream.bufferedReader().readText())
  conn.disconnect()
  val parts=json.optJSONArray("candidates")?.optJSONObject(0)
   ?.optJSONObject("content")?.optJSONArray("parts")?:return null
  val sb=StringBuilder()
  for(i in 0 until parts.length())
   sb.append(parts.optJSONObject(i)?.optString("text").orEmpty())
  return sb.toString().trim().ifBlank{null}}}
