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
import com.gentastic.isle.ui.WaterDrop
import kotlinx.coroutines.delay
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
 private val battery=object:BroadcastReceiver(){override fun onReceive(c:Context,i:Intent){
  val plugged=i.getIntExtra(BatteryManager.EXTRA_PLUGGED,0)!=0
  val prev=wasPlugged;wasPlugged=plugged
  val cur=IslandStore.state.value
  if(prev==false&&plugged){val alert=IslandState.Alert("⚡ Charging",
    (i.getIntExtra(BatteryManager.EXTRA_LEVEL,0)*100/maxOf(1,i.getIntExtra(BatteryManager.EXTRA_SCALE,100))).toString()+"%")
   IslandStore.state.value=alert
   Handler(Looper.getMainLooper()).postDelayed(
    {if(IslandStore.state.value==alert)IslandStore.state.value=IslandState.Idle},4000)}
  else if(prev==true&&!plugged&&cur is IslandState.Alert&&cur.label.contains("Charging"))
   IslandStore.state.value=IslandState.Idle}}
 override fun onCreate(){super.onCreate();savedStateController.performRestore(null)
  lifecycleRegistry.currentState=Lifecycle.State.CREATED
  val ch=NotificationChannel("isle","Isle",NotificationManager.IMPORTANCE_LOW)
  getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
  val notif=NotificationCompat.Builder(this,"isle").setContentTitle("Isle")
   .setSmallIcon(android.R.drawable.ic_dialog_info).build()
  if(Build.VERSION.SDK_INT>=34)startForeground(1,notif,ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
  else startForeground(1,notif)
  registerReceiver(battery,IntentFilter(Intent.ACTION_BATTERY_CHANGED))
  val cam=getSystemService(CameraManager::class.java)
  torchCb=object:CameraManager.TorchCallback(){
   override fun onTorchModeChanged(id:String,enabled:Boolean){
    TorchState.on=enabled
    val cur=IslandStore.state.value
    if(enabled&&cur !is IslandState.Search)IslandStore.state.value=IslandState.Alert("Flashlight on")
    else if(!enabled&&cur is IslandState.Alert&&cur.label.contains("Flashlight"))
     IslandStore.state.value=IslandState.Idle}}
  cam.registerTorchCallback(torchCb!!,Handler(Looper.getMainLooper()))
  media=MediaRepo(this).also{it.start()}
  CutoutStore.info.value=CutoutProbe.probe(this);showOverlay()
  lifecycleRegistry.currentState=Lifecycle.State.STARTED}
 override fun onConfigurationChanged(c:android.content.res.Configuration){
  super.onConfigurationChanged(c);CutoutStore.info.value=CutoutProbe.probe(this)}
 private fun presetDp(s:IslandState,expanded:Boolean,minimal:Boolean,prefs:Prefs,
  holeW:Float,holeH:Float,scale:Float,maxW:Float):Pair<Float,Float>{
  val (w,h)=when(s){
   is IslandState.Idle->if(prefs.idleMode=="dynamic")124f to 36f
    else{val d=(minOf(holeW,holeH)*scale).coerceIn(19f,26f)
     (d*2.9f).coerceIn(56f,76f) to (d+8f).coerceIn(27f,34f)}
   is IslandState.Search->368f to 384f
   is IslandState.Media->when{expanded->368f to 168f;minimal->64f to 37f;else->156f to 37f}
   is IslandState.Timer->when{expanded->368f to 128f;minimal->56f to 37f;else->144f to 37f}
   is IslandState.Call->368f to 120f
   is IslandState.Assistant->368f to 140f
   is IslandState.Peek->if(expanded)368f to 132f else 320f to 56f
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
     IslandStore.state.value=IslandState.Idle;true}else false}
   setContent{
    val s by IslandStore.state.collectAsState()
    val expanded by IslandStore.expanded.collectAsState()
    val minimal by IslandStore.minimal.collectAsState()
    val cut by CutoutStore.info.collectAsState()
    val prefs=remember{Prefs(this@IslandService)}
    // Prefs are plain SharedPreferences (no flow): poll 1/s so idle
    // mode / calibration changes in the app apply to the live island
    // without waiting for a state change.
    var prefTick by remember{mutableStateOf(0)}
    LaunchedEffect(Unit){while(true){delay(1000);prefTick++}}
    @Suppress("UNUSED_EXPRESSION") prefTick
    val key=cut?.let{"_${it.displayId}_${it.rotation}"}?: ""
    val anchor=(cut?.anchorOffsetFromCenterDp?:0f)+prefs.calibX(key)
    val centerY=(cut?.centerYDp?:18f)+prefs.calibY(key)
    val holeW=cut?.widthDp?:18f;val holeH=cut?.heightDp?:18f
    val scale=prefs.calibScale(key)
    val (pw,ph)=presetDp(s,expanded,minimal,prefs,holeW,holeH,scale,maxW)
    val hug=s is IslandState.Idle||(s is IslandState.Media&&!expanded)||
     (s is IslandState.Timer&&!expanded)
    // Window = visual island + 12dp touch pad ONLY. Anything outside
    // falls through to the app below (FLAG_NOT_TOUCH_MODAL); the old
    // 80x64dp minimum + 170dp idle pill ate taps near the top of apps.
    // Shrink delayed so the morph isn't clipped.
    LaunchedEffect(s,expanded,minimal,anchor,centerY){
     val targetW=((pw+12f)*density).roundToInt()
     val targetH=((ph+12f)*density).roundToInt()
     val targetX=if(hug)(anchor*density).roundToInt() else 0
     val targetY=if(hug)maxOf(0f,centerY-(ph+12f)/2f)
      else maxOf(4f,centerY-24f)
     val growing=targetW>params.width||targetH>params.height
     if(!growing)delay(380)
     params.width=targetW;params.height=targetH;params.x=targetX
     params.y=(targetY*density).roundToInt()
     params.flags=if(s is IslandState.Search)
      params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
     else params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
     try{wm.updateViewLayout(view,params)}catch(e:Exception){}}
    Box(Modifier.fillMaxSize(),contentAlignment=Alignment.TopCenter){
     WaterDrop(s,0f,prefs.opening){
      IslandPill(s,prefs.idleMode,holeW,holeH,scale,maxW,prefs.calibShape)}}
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
  try{unregisterReceiver(battery)}catch(e:Exception){};lifecycleRegistry.currentState=Lifecycle.State.DESTROYED
  super.onDestroy()}
 override fun onBind(i:Intent?)=null}
