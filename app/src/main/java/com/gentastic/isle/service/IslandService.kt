package com.gentastic.isle.service
import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.camera2.*
import android.media.session.*
import android.os.*
import android.view.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.ComposeView
import androidx.core.app.NotificationCompat
import androidx.lifecycle.*
import androidx.savedstate.*
import com.gentastic.isle.data.*
import com.gentastic.isle.ui.IslandPill
import com.gentastic.isle.ui.WaterDrop
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
class IslandService:Service(),LifecycleOwner,ViewModelStoreOwner,SavedStateRegistryOwner{
 private val lifecycleRegistry=LifecycleRegistry(this)
 override val lifecycle get()=lifecycleRegistry
 override val viewModelStore=ViewModelStore()
 private val savedStateController=SavedStateRegistryController.create(this)
 override val savedStateRegistry get()=savedStateController.savedStateRegistry
 private var view:ComposeView?=null
 private var wasPlugged:Boolean?=null
 private var media:MediaRepo?=null
 private var torchCb:CameraManager.TorchCallback?=null
 private val battery=object:BroadcastReceiver(){override fun onReceive(c:Context,i:Intent){
  // BATTERY_CHANGED fires constantly: alert only on the plug-in edge, and
  // ignore the sticky first broadcast so start-up doesn't spam "Charging".
  val plugged=i.getIntExtra(BatteryManager.EXTRA_PLUGGED,0)!=0
  val prev=wasPlugged; wasPlugged=plugged
  val cur=IslandStore.state.value
  if(prev==false&&plugged){val alert=IslandState.Alert("⚡ Charging",
    i.getIntExtra(BatteryManager.EXTRA_LEVEL,-1).toString()+"%")
   IslandStore.state.value=alert
   // Apple-style transient: charging flash shrinks back after ~4s.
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
    val cur=IslandStore.state.value
    if(enabled)IslandStore.state.value=IslandState.Alert("Flashlight on")
    else if(cur is IslandState.Alert&&cur.label.contains("Flashlight"))
     IslandStore.state.value=IslandState.Idle}}
  cam.registerTorchCallback(torchCb!!,Handler(Looper.getMainLooper()))
  // Live media sessions (event-driven, no polling). Previously MediaRepo
  // existed but was never started, so the media island could never appear.
  media=MediaRepo(this).also{it.start()}
  CutoutStore.info.value=CutoutProbe.probe(this); showOverlay(); lifecycleRegistry.currentState=Lifecycle.State.STARTED}
 override fun onConfigurationChanged(c:android.content.res.Configuration){super.onConfigurationChanged(c);CutoutStore.info.value=CutoutProbe.probe(this)}
 private fun showOverlay(){
  val wm=getSystemService(WindowManager::class.java)
  // Fixed full-width top window: never moves sideways (anti-flicker, RESEARCH2 §6/§10).
  // Content inside is anchored to the probed cutout centre + calibration.
  val density=resources.displayMetrics.density
  val params=WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT,
   (200*density).toInt(),WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
   WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
   WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
   PixelFormat.TRANSLUCENT).apply{gravity=Gravity.TOP or Gravity.START;x=0;y=0
    if(android.os.Build.VERSION.SDK_INT>=28)layoutInDisplayCutoutMode=
     WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES}
  view=ComposeView(this).apply{
   setViewTreeLifecycleOwner(this@IslandService);setViewTreeViewModelStoreOwner(this@IslandService)
   setViewTreeSavedStateRegistryOwner(this@IslandService)
   setContent{val s by IslandStore.state.collectAsState();val cut by CutoutStore.info.collectAsState()
    val prefs=Prefs(this@IslandService);val key=cut?.let{"_${it.displayId}_${it.rotation}"}?:""
    val anchor=(cut?.anchorOffsetFromCenterDp?:0f)+prefs.calibX(key)
    val topPad=((cut?.centerYDp?:18f)+prefs.calibY(key)-18f).coerceAtLeast(0f)
    Box(Modifier.fillMaxWidth().padding(top=topPad.dp),contentAlignment=Alignment.TopCenter){
     WaterDrop(s,anchor,prefs.opening){
     IslandPill(s,prefs.idleMode,cut?.widthDp?:18f,cut?.heightDp?:18f,prefs.calibScale(key))}}
    // Returning to Idle (peek dismissed, alert timed out): let live media
    // reclaim the island, Apple-style, without any polling loop.
    LaunchedEffect(s){if(s is IslandState.Idle)media?.refresh()}
    // Grow window only for Search card; small otherwise (touch/RAM).
    LaunchedEffect(s is IslandState.Search){
     val h=if(s is IslandState.Search)380 else 200
     params.height=(h*density).toInt()
     try{wm.updateViewLayout(view,params)}catch(e:Exception){}}}}
  wm.addView(view,params)}
 override fun onDestroy(){view?.let{getSystemService(WindowManager::class.java).removeView(it)}
  media?.stop();media=null
  torchCb?.let{try{getSystemService(CameraManager::class.java).unregisterTorchCallback(it)}catch(e:Exception){}}
  unregisterReceiver(battery);lifecycleRegistry.currentState=Lifecycle.State.DESTROYED;super.onDestroy()}
 override fun onBind(i:Intent?)=null}
