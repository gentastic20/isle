package com.gentastic.isle.service
import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.camera2.*
import android.os.*
import android.view.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.lifecycle.*
import androidx.savedstate.*
import com.gentastic.isle.data.*
import com.gentastic.isle.ui.IslandPill
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import android.media.AudioManager
import java.util.function.Consumer
import kotlin.math.roundToInt

/** Overlay window sized to island preset + touch padding (was full-width
 * x200dp: blocked status-bar/app touches across the top, and the tiny
 * camera-fit pill sat in the status-bar touch zone so tap/hold died).
 * Grow immediately, shrink after morph settles. Search state makes the
 * window focusable so the Search-or-Ask text field gets the keyboard;
 * outside touch dismisses it. */
class IslandService:Service(),LifecycleOwner,ViewModelStoreOwner,SavedStateRegistryOwner{
 private val lifecycleRegistry=LifecycleRegistry(this)
 override val lifecycle get()=lifecycleRegistry
 override val viewModelStore=ViewModelStore()
 private val savedStateController=SavedStateRegistryController.create(this)
 override val savedStateRegistry get()=savedStateController.savedStateRegistry
 private var view:ComposeView?=null
 private var attached=false
 private var wasPlugged:Boolean?=null
 private var media:MediaRepo?=null
 private var torchCb:CameraManager.TorchCallback?=null
 private var lastRinger=-1
 private var blurListener:Consumer<Boolean>?=null
 private var sensorMgr:android.hardware.SensorManager?=null
 private var tiltListener:android.hardware.SensorEventListener?=null
 // Apple transient glyphs: lock/unlock (Face ID), silent/DND, low battery.
 private val systemEvents=object:BroadcastReceiver(){
  override fun onReceive(c:Context,i:Intent){
   fun flash(a:IslandState.Alert,ms:Long=2200){
    if(IslandStore.state.value is IslandState.Call||
     IslandStore.state.value is IslandState.Search)return
    IslandStore.showTransient(a)
    Handler(Looper.getMainLooper()).postDelayed(
     {IslandStore.dismissTransient(a)},ms)}
   when(i.action){
    Intent.ACTION_SCREEN_OFF->flash(IslandState.Alert("Locked","","🔒"),1600)
    Intent.ACTION_USER_PRESENT->flash(IslandState.Alert("Unlocked","","🔓"),1600)
    Intent.ACTION_BATTERY_LOW->flash(IslandState.Alert("Low battery","","🪫"),4000)
    AudioManager.RINGER_MODE_CHANGED_ACTION->{
     val mode=getSystemService(AudioManager::class.java).ringerMode
     if(lastRinger!=-1&&mode!=lastRinger)flash(when(mode){
      AudioManager.RINGER_MODE_SILENT->IslandState.Alert("Silent","","🔕")
      AudioManager.RINGER_MODE_VIBRATE->IslandState.Alert("Vibrate","","📳")
      else->IslandState.Alert("Ring","","🔔")})
     lastRinger=mode}
    NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED->{
     val f=getSystemService(NotificationManager::class.java)
      .currentInterruptionFilter
     if(f!=NotificationManager.INTERRUPTION_FILTER_ALL)
      flash(IslandState.Alert("Do Not Disturb","","🌙"))}}}}
 /** Lockscreen / Now Bar mirror: overlay is invisible under keyguard
  * (platform wall), so the FGS notification carries the primary Live
  * Activity -- Samsung shows it in Now Bar / lock screen / AOD. */
 private fun mirrorJob(){
  val scope=kotlinx.coroutines.CoroutineScope(
   kotlinx.coroutines.Dispatchers.Main)
  scope.launch{IslandStore.primary.collect{prim->
   val s:IslandState=prim?:IslandState.Idle
   val (title,text,cat)=when(s){
    is IslandState.Media->Triple(s.title.ifBlank{"Now playing"},
     s.artist,Notification.CATEGORY_TRANSPORT)
    is IslandState.Timer->Triple("Timer",
     if(s.paused)"Paused" else "Ends "+
      java.text.SimpleDateFormat("h:mm a",java.util.Locale.US)
       .format(java.util.Date(s.endsAtMs)),Notification.CATEGORY_ALARM)
    is IslandState.Call->Triple(s.name,if(s.incoming)"Incoming call"
     else "Ongoing call",Notification.CATEGORY_CALL)
    is IslandState.Live->Triple(s.title,s.text,Notification.CATEGORY_STATUS)
    else->Triple("Isle","Dynamic island",Notification.CATEGORY_SERVICE)}
   // Separate mirror (id 2, default-importance channel): the FGS
   // notification on a LOW channel is invisible to Now Bar.
   // Timer mirrors as a real countdown chronometer so lockscreen/
   // Now Bar ticks like Apple's Live Activity; media/call/live
   // mirror title+text. Overlay itself cannot draw under the
   // keyguard -- this notification IS the lockscreen island.
   val b=NotificationCompat.Builder(this@IslandService,"isle-live")
    .setContentTitle(title).setContentText(text).setCategory(cat)
    .setSmallIcon(android.R.drawable.ic_dialog_info)
    .setOngoing(s !is IslandState.Idle).setOnlyAlertOnce(true)
    .setShowWhen(false)
    .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
   if(s is IslandState.Timer&&!s.paused)b.setWhen(s.endsAtMs)
    .setUsesChronometer(true).setChronometerCountDown(true)
    .setShowWhen(true)
   try{val nm=getSystemService(NotificationManager::class.java)
    if(s is IslandState.Idle)nm.cancel(2) else nm.notify(2,b.build())}
   catch(e:Exception){}}}}
 private val battery=object:BroadcastReceiver(){override fun onReceive(c:Context,i:Intent){
  val plugged=i.getIntExtra(BatteryManager.EXTRA_PLUGGED,0)!=0
  val prev=wasPlugged;wasPlugged=plugged
  val cur=IslandStore.state.value
  if(prev==false&&plugged){val alert=IslandState.Alert("Charging",
(i.getIntExtra(BatteryManager.EXTRA_LEVEL,0)*100/maxOf(1,i.getIntExtra(BatteryManager.EXTRA_SCALE,100))).toString()+"%","⚡")
   IslandStore.showTransient(alert)
   Handler(Looper.getMainLooper()).postDelayed(
    {IslandStore.dismissTransient(alert)},4000)}
  else if(prev==true&&!plugged&&cur is IslandState.Alert&&cur.label.contains("Charging"))
   IslandStore.dismissTransient(cur)}}
 override fun onCreate(){super.onCreate();savedStateController.performRestore(null)
  lifecycleRegistry.currentState=Lifecycle.State.CREATED
  val ch=NotificationChannel("isle","Isle",NotificationManager.IMPORTANCE_LOW)
  getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
  getSystemService(NotificationManager::class.java).createNotificationChannel(
   NotificationChannel("isle-live","Isle live activity",
    NotificationManager.IMPORTANCE_DEFAULT).apply{setShowBadge(false)})
  val notif=NotificationCompat.Builder(this,"isle").setContentTitle("Isle")
   .setSmallIcon(android.R.drawable.ic_dialog_info).build()
  if(Build.VERSION.SDK_INT>=34)startForeground(1,notif,ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
  else startForeground(1,notif)
  registerReceiver(battery,IntentFilter(Intent.ACTION_BATTERY_CHANGED))
  registerReceiver(systemEvents,IntentFilter().apply{
   addAction(Intent.ACTION_SCREEN_OFF);addAction(Intent.ACTION_USER_PRESENT)
   addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
   addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
   addAction(Intent.ACTION_BATTERY_LOW)})
  mirrorJob()
  val cam=getSystemService(CameraManager::class.java)
  torchCb=object:CameraManager.TorchCallback(){
   override fun onTorchModeChanged(id:String,enabled:Boolean){
    TorchState.on=enabled
    val cur=IslandStore.state.value
    if(enabled&&cur !is IslandState.Search&&cur !is IslandState.Call)
     IslandStore.showTransient(IslandState.Alert("Flashlight on","","🔦"))
    else if(!enabled&&cur is IslandState.Alert&&cur.label.contains("Flashlight"))
     IslandStore.dismissTransient(cur)}}
  cam.registerTorchCallback(torchCb!!,Handler(Looper.getMainLooper()))
  // Real backdrop tier: cross-window blur (API 31 = minSdk). Only
  // Search uses blur-behind (it blurs the WHOLE screen -- right for
  // Spotlight, wrong for expanded island). Listener keeps
  // GlassState live for Battery-Saver/OEM toggles.
  val wm0=getSystemService(WindowManager::class.java)
  GlassState.crossBlur.value=try{wm0.isCrossWindowBlurEnabled}catch(e:Exception){false}
  blurListener=Consumer<Boolean>{en->
   GlassState.crossBlur.value=en}
  try{wm0.addCrossWindowBlurEnabledListener(mainExecutor,blurListener!!)}
  catch(e:Exception){}
  // Tilt-reactive specular: accelerometer low-pass nudges the
  // shader light dir; UI rate, tiny deltas ignored (battery).
  sensorMgr=getSystemService(android.hardware.SensorManager::class.java)
  sensorMgr?.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER)?.let{acc->
   tiltListener=object:android.hardware.SensorEventListener{
    override fun onAccuracyChanged(s:android.hardware.Sensor?,a:Int){}
    override fun onSensorChanged(ev:android.hardware.SensorEvent){
     val lx=(-0.55f-ev.values[0]/9.8f*0.45f).coerceIn(-1f,1f)
     val ly=(-0.83f+ev.values[1]/9.8f*0.30f).coerceIn(-1f,0.2f)
     if(kotlin.math.abs(lx-GlassState.lightX)>0.02f||
      kotlin.math.abs(ly-GlassState.lightY)>0.02f){
      GlassState.lightX=lx;GlassState.lightY=ly}}}
   sensorMgr?.registerListener(tiltListener,acc,
    android.hardware.SensorManager.SENSOR_DELAY_UI)}
  media=MediaRepo(this).also{it.start()}
  CutoutStore.info.value=CutoutProbe.probe(this);showOverlay()
  lifecycleRegistry.currentState=Lifecycle.State.STARTED}
 override fun onConfigurationChanged(c:android.content.res.Configuration){
  super.onConfigurationChanged(c);CutoutStore.info.value=CutoutProbe.probe(this)}
 private fun presetDp(s:IslandState,expanded:Boolean,minimal:Boolean,prefs:Prefs,
  holeW:Float,holeH:Float,scale:Float,maxW:Float):Pair<Float,Float>{
  val (w,h)=when(s){
   is IslandState.Idle->if(prefs.idleMode=="dynamic")124f to 37f
    else{val d=(minOf(holeW,holeH)*scale).coerceIn(16f,26f);(d+44f) to 37f}
   is IslandState.Search->368f to 384f
   // Must match IslandPill geometry: compact slots either side of
   // the hole, expanded content below it, minimal glyph beside it.
   is IslandState.Media->when{expanded->368f to 220f;minimal->96f to 37f;else->156f to 37f}
   is IslandState.Timer->when{expanded->368f to 156f;minimal->96f to 37f;else->164f to 37f}
   is IslandState.Live->if(expanded)368f to 140f else 164f to 37f
   is IslandState.Call->if(s.incoming)368f to 128f else 160f to 37f
   is IslandState.Assistant->368f to 132f
   is IslandState.Peek->368f to when{!expanded->92f
    s.actions.isNotEmpty()->176f;s.text.isBlank()->116f;else->140f}
   is IslandState.Alert->320f to 56f}
  return minOf(w,maxW) to h}
 private fun showOverlay(){
  val wm=getSystemService(WindowManager::class.java)
  val density=resources.displayMetrics.density
  val screenWDp=resources.displayMetrics.widthPixels/density
  val maxW=minOf(368f,screenWDp-24f)
  val params=WindowManager.LayoutParams(
   (48*density).roundToInt(),(48*density).roundToInt(),
   WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
   WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
   PixelFormat.TRANSLUCENT).apply{gravity=Gravity.TOP or Gravity.CENTER_HORIZONTAL;x=0;y=0
    if(Build.VERSION.SDK_INT>=28)layoutInDisplayCutoutMode=
     WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES}
  view=ComposeView(this).apply{
   setViewTreeLifecycleOwner(this@IslandService)
   setViewTreeViewModelStoreOwner(this@IslandService)
   setViewTreeSavedStateRegistryOwner(this@IslandService)
   setOnTouchListener{_,ev->
    if(ev.action==MotionEvent.ACTION_OUTSIDE&&
     IslandStore.state.value is IslandState.Search){
     IslandStore.dismissTransient();true}else false}
   setContent{
    val s by IslandStore.state.collectAsState()
    val expanded by IslandStore.expanded.collectAsState()
    val minimal by IslandStore.minimal.collectAsState()
    val cut by CutoutStore.info.collectAsState()
    val prefs=remember{Prefs(this@IslandService)}
    // Realtime prefs: calibration sliders / idle mode / glass toggle
    // in the app move the live pill as you drag. (Old 1s poll read
    // calibX("") but sliders write calibX_<display>_<rotation>, so
    // its snapshot never changed and adjustments only landed on the
    // next island state change -- Gen: "adjusting isn't realtime".)
    var prefTick by remember{mutableStateOf(0)}
    DisposableEffect(prefs){
     val l=prefs.listen{k->
      if(k==null||k.startsWith("calib")||k=="idleMode"||
       k=="glassBlur"||k=="opening")prefTick++}
     onDispose{prefs.unlisten(l)}}
    @Suppress("UNUSED_EXPRESSION") prefTick
    val key=cut?.let{"_${it.displayId}_${it.rotation}"}?: ""
    val anchor=(cut?.anchorOffsetFromCenterDp?:0f)+prefs.calibX(key)
    val centerY=(cut?.centerYDp?:18f)+prefs.calibY(key)
    val holeW=cut?.widthDp?:18f;val holeH=cut?.heightDp?:18f
    val scale=prefs.calibScale(key)
    // Window = visual island + 12dp touch pad ONLY. Anything outside
    // falls through to the app below (FLAG_NOT_TOUCH_MODAL); the old
    // 80x64dp minimum + 170dp idle pill ate taps near the top of apps.
    // Shrink delayed so the morph isn't clipped.
    val glassBlur=prefs.glassBlur
    // Window follows the shell's animated size every frame, top
    // edge pinned to the camera hole (Apple: island grows out of
    // the camera, top never moves). Old code jumped the window to
    // target instantly, delayed shrink 380ms, and moved y between
    // hug/big anchors -- three separate snaps = jittery morph.
    val geoState=remember{mutableStateOf(0f to 0f)}
    LaunchedEffect(s,glassBlur,anchor,centerY){
     // Flags/blur only change with state; size arrives via callback.
     params.flags=if(s is IslandState.Search)
      params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
     else params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
     val blurOn=s is IslandState.Search&&glassBlur&&
      GlassState.crossBlur.value
     if(blurOn){params.flags=params.flags or
       WindowManager.LayoutParams.FLAG_BLUR_BEHIND or
       WindowManager.LayoutParams.FLAG_DIM_BEHIND
      params.setBlurBehindRadius((24f*density).roundToInt())
      params.dimAmount=0.25f}
     else{params.flags=params.flags and
       WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv() and
       WindowManager.LayoutParams.FLAG_DIM_BEHIND.inv()
      params.setBlurBehindRadius(0);params.dimAmount=0f}
     params.x=(anchor*density).roundToInt()
     // Shell top = centreY-18.5dp; 14dp of the window is top pad.
     params.y=maxOf(0f,(centerY-32.5f)*density).roundToInt()
     val (gw,gh)=geoState.value
     if(gw>0f){params.width=(gw*density).roundToInt()
      params.height=(gh*density).roundToInt()}
     try{wm.updateViewLayout(view,params)}catch(e:Exception){}}
    Box(Modifier.fillMaxSize(),contentAlignment=Alignment.TopCenter){
     IslandPill(s,prefs.idleMode,holeW,holeH,scale,maxW,prefs.calibShape,
      prefs.glassBlur,anchor,centerY,screenWDp){gw,gh->
      geoState.value=gw to gh
      val nw=(gw*density).roundToInt();val nh=(gh*density).roundToInt()
      if(kotlin.math.abs(nw-params.width)>=2||
       kotlin.math.abs(nh-params.height)>=2){
       params.width=nw;params.height=nh
       try{wm.updateViewLayout(view,params)}catch(e:Exception){}}}}
    LaunchedEffect(s){if(s is IslandState.Idle)media?.refresh()}}}
  if(android.provider.Settings.canDrawOverlays(this))
   try{wm.addView(view,params);attached=true}catch(e:Exception){attached=false}}
 // Re-start (app launch / boot / listener connect / Start button)
 // must recover an overlay that never attached because permission
 // was granted after first start -- v0.5 silently stayed invisible.
 override fun onStartCommand(i:Intent?,flags:Int,startId:Int):Int{
  if(!Prefs(this).enabled){stopSelf();return START_NOT_STICKY}
  if(!attached)showOverlay()
  return START_STICKY}
 override fun onDestroy(){attached=false
  view?.let{try{getSystemService(WindowManager::class.java).removeView(it)}catch(e:Exception){}}
  media?.stop();media=null
  torchCb?.let{try{getSystemService(CameraManager::class.java)
   .unregisterTorchCallback(it)}catch(e:Exception){}}
  blurListener?.let{try{getSystemService(WindowManager::class.java)
   .removeCrossWindowBlurEnabledListener(it)}catch(e:Exception){}}
  tiltListener?.let{try{sensorMgr?.unregisterListener(it)}catch(e:Exception){}}
  try{unregisterReceiver(battery)}catch(e:Exception){}
  try{unregisterReceiver(systemEvents)}catch(e:Exception){};lifecycleRegistry.currentState=Lifecycle.State.DESTROYED
  super.onDestroy()}
 override fun onBind(i:Intent?)=null}
