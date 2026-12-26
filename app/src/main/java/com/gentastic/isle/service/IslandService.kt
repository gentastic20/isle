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

/** Overlay window FIXED per presentation tier: preset + touch padding.
 * On a tier change the window grows immediately (transparent, shell
 * springs inside it, top edge pinned to the camera) and shrinks only
 * ~480ms after a collapse so the morph is never clipped. No per-frame
 * window resizes -- that was updateViewLayout IPC every frame =
 * jitter + heat. Search state makes the window focusable so the
 * Search-or-Ask text field gets the keyboard; outside touch
 * dismisses it. */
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
 private var mirrorJobRef:kotlinx.coroutines.Job?=null
 private var overlayParams:WindowManager.LayoutParams?=null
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
    // Lock: KEEP the mirror posted -- it IS the lockscreen / Now Bar
    // island. Re-post so it is fresh going under the keyguard.
    Intent.ACTION_SCREEN_OFF->{postMirror(IslandStore.primary.value)
     flash(IslandState.Alert("Locked","","🔒"),1600)}
    // Unlock: media sessions and the overlay can both go stale
    // under the keyguard. Refresh media, re-attach the overlay if
    // it detached, and FORCE-repost the mirror even when the
    // primary activity is unchanged (StateFlow would not re-emit).
    Intent.ACTION_USER_PRESENT->{media?.refresh();ensureOverlay()
     postMirror(IslandStore.primary.value)
     flash(IslandState.Alert("Unlocked","","🔓"),1600)}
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
  // Cancelled in onDestroy -- an unscoped collect kept posting
  // mirror notifications (and leaking the service) after destroy.
  mirrorJobRef?.cancel()
  val scope=kotlinx.coroutines.CoroutineScope(
   kotlinx.coroutines.Dispatchers.Main)
  mirrorJobRef=scope.launch{IslandStore.primary.collect{prim->postMirror(prim)}}}
 /** Post (or cancel) the lockscreen mirror for [prim]. Called on
  * every primary change AND directly on lock/unlock/start, so an
  * unchanged primary still re-posts after unlock -- collect alone
  * would never re-emit an equal value. */
 private fun postMirror(prim:IslandState?){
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
    .setColorized(false).setShowWhen(false)
    .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
   if(s is IslandState.Timer&&!s.paused)b.setWhen(s.endsAtMs)
    .setUsesChronometer(true).setChronometerCountDown(true)
    .setShowWhen(true)
   try{val nm=getSystemService(NotificationManager::class.java)
    if(s is IslandState.Idle)nm.cancel(2) else nm.notify(2,b.build())}
   catch(e:Exception){}}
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
  // No accelerometer tilt listener: an always-on sensor for a
  // specular nudge is pure heat/battery. The glass rim uses a
  // fixed light direction.
  media=MediaRepo(this).also{it.start()}
  CutoutStore.info.value=CutoutProbe.probe(this);showOverlay()
  lifecycleRegistry.currentState=Lifecycle.State.STARTED}
 override fun onConfigurationChanged(c:android.content.res.Configuration){
  super.onConfigurationChanged(c);CutoutStore.info.value=CutoutProbe.probe(this)}
 private fun presetDp(s:IslandState,expanded:Boolean,minimal:Boolean,prefs:Prefs,
  holeW:Float,holeH:Float,scale:Float,maxW:Float):Pair<Float,Float>{
  val (w,h)=when(s){
   is IslandState.Idle->if(prefs.idleMode=="dynamic")124f to 37f
    else{val d=(minOf(holeW,holeH)*scale).coerceIn(16f,26f)
     (d+if(prefs.calibShape=="capsule")44f else 24f) to 37f}
   is IslandState.Search->368f to 360f
   // Must match IslandPill geometry exactly: compact slots either
   // side of the hole, expanded content below it, minimal glyph
   // beside it. This preset IS the fixed window tier.
   is IslandState.Media->when{expanded->368f to 196f;minimal->96f to 37f;else->156f to 37f}
   is IslandState.Timer->when{expanded->368f to 156f;minimal->96f to 37f;else->164f to 37f}
   is IslandState.Live->if(expanded)368f to 140f else 164f to 37f
   is IslandState.Call->if(s.incoming)368f to 128f else 160f to 37f
   is IslandState.Assistant->368f to 132f
   is IslandState.Peek->368f to when{!expanded->84f
    s.actions.isNotEmpty()->176f;s.text.isBlank()->116f;else->140f}
   is IslandState.Alert->320f to 52f}
  return minOf(w,maxW) to h}
 private fun showOverlay(){
  val wm=getSystemService(WindowManager::class.java)
  // Re-attach path (permission granted late / detached under
  // keyguard): reuse the existing ComposeView + params instead of
  // creating a fresh composition every time and leaking the old.
  val existing=view;val existingParams=overlayParams
  if(existing!=null&&existingParams!=null){
   if(existing.parent==null&&
    android.provider.Settings.canDrawOverlays(this))
    try{wm.addView(existing,existingParams);attached=true}
    catch(e:Exception){attached=false}
   return}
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
  overlayParams=params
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
    val glassBlur=prefs.glassBlur
    val secondary by IslandStore.secondary.collectAsState()
    val crossBlur by GlassState.crossBlur.collectAsState()
    // Fixed window per presentation tier, computed from the same
    // preset the pill springs to. Effective expanded/minimal mirror
    // IslandPill's shownExpanded/shownMinimal exactly, so a stale
    // expanded flag on a non-expandable state can't inflate the
    // window. Secondary bubble room only beside a compact primary.
    val effExpanded=expanded&&(s is IslandState.Media||
     s is IslandState.Peek||s is IslandState.Timer||s is IslandState.Live)
    val effMinimal=minimal&&!effExpanded&&
     (s is IslandState.Media||s is IslandState.Timer)
    val big=s is IslandState.Search||effExpanded||s is IslandState.Peek||
     s is IslandState.Assistant||(s as? IslandState.Call)?.incoming==true
    val (presetW,presetH)=presetDp(s,effExpanded,effMinimal,prefs,
     holeW,holeH,scale,maxW)
    val secRoom=if(secondary!=null&&!big)90f else 0f
    // Window = shell + 16dp width / 28dp height touch pad (+ bubble
    // room). Anything outside falls through to the app below
    // (FLAG_NOT_TOUCH_MODAL).
    val targetW=((presetW+16f+secRoom)*density).roundToInt()
    val targetH=((presetH+28f)*density).roundToInt()
    val isSearch=s is IslandState.Search
    // Tier change only -- same-tier data updates (media position,
    // timer tick) never touch the window. Grow IMMEDIATELY to the
    // larger of current/target per axis (transparent window, shell
    // springs inside, top edge pinned to the camera); shrink after
    // ~480ms so the collapse morph is never clipped. A new tier
    // mid-delay cancels the pending shrink via effect restart.
    LaunchedEffect(targetW,targetH,isSearch,glassBlur,crossBlur,
     anchor,centerY){
     params.flags=if(isSearch)
      params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
     else params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
     val blurOn=isSearch&&glassBlur&&crossBlur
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
     // y never changes with tier: island grows out of the camera.
     params.y=maxOf(0f,(centerY-32.5f)*density).roundToInt()
     params.width=maxOf(params.width,targetW)
     params.height=maxOf(params.height,targetH)
     try{wm.updateViewLayout(view,params)}catch(e:Exception){}
     if(params.width!=targetW||params.height!=targetH){
      delay(480)
      params.width=targetW;params.height=targetH
      try{wm.updateViewLayout(view,params)}catch(e:Exception){}}}
    Box(Modifier.fillMaxSize(),contentAlignment=Alignment.TopCenter){
     IslandPill(s,prefs.idleMode,holeW,holeH,scale,maxW,prefs.calibShape,
      prefs.glassBlur,anchor,centerY,screenWDp)}
    LaunchedEffect(s){if(s is IslandState.Idle)media?.refresh()}}}
  if(android.provider.Settings.canDrawOverlays(this))
   try{wm.addView(view,params);attached=true}catch(e:Exception){attached=false}}
 /** Re-attach the overlay if it never attached (permission granted
  * after first start -- v0.5 silently stayed invisible) or detached
  * under the keyguard. Parent check catches system-removed views
  * where our flag still says attached. */
 private fun ensureOverlay(){
  if(view?.parent==null)attached=false
  if(!attached)showOverlay()}
 // Re-start (app launch / boot / listener connect / Start button):
 // recover the overlay, refresh media (sessions go stale while the
 // service sits idle/locked), and force-repost the mirror.
 override fun onStartCommand(i:Intent?,flags:Int,startId:Int):Int{
  if(!Prefs(this).enabled){stopSelf();return START_NOT_STICKY}
  ensureOverlay();media?.refresh();postMirror(IslandStore.primary.value)
  return START_STICKY}
 override fun onDestroy(){attached=false;mirrorJobRef?.cancel()
  viewModelStore.clear()
  view?.let{try{getSystemService(WindowManager::class.java).removeView(it)}catch(e:Exception){}}
  media?.stop();media=null
  torchCb?.let{try{getSystemService(CameraManager::class.java)
   .unregisterTorchCallback(it)}catch(e:Exception){}}
  blurListener?.let{try{getSystemService(WindowManager::class.java)
   .removeCrossWindowBlurEnabledListener(it)}catch(e:Exception){}}
  try{unregisterReceiver(battery)}catch(e:Exception){}
  try{unregisterReceiver(systemEvents)}catch(e:Exception){};lifecycleRegistry.currentState=Lifecycle.State.DESTROYED
  super.onDestroy()}
 override fun onBind(i:Intent?)=null}
