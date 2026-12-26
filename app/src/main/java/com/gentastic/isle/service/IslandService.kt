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
class IslandService:Service(),LifecycleOwner,ViewModelStoreOwner,SavedStateRegistryOwner{
 private val lifecycleRegistry=LifecycleRegistry(this)
 override val lifecycle get()=lifecycleRegistry
 override val viewModelStore=ViewModelStore()
 private val savedStateController=SavedStateRegistryController.create(this)
 override val savedStateRegistry get()=savedStateController.savedStateRegistry
 private var view:ComposeView?=null
 private val battery=object:BroadcastReceiver(){override fun onReceive(c:Context,i:Intent){
  val plugged=i.getIntExtra(BatteryManager.EXTRA_PLUGGED,0)
  if(plugged!=0)IslandStore.state.value=IslandState.Alert("⚡ Charging", i.getIntExtra(BatteryManager.EXTRA_LEVEL,-1).toString()+"%")}}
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
  cam.registerTorchCallback(object:CameraManager.TorchCallback(){
   override fun onTorchModeChanged(id:String,enabled:Boolean){
    IslandStore.state.value=if(enabled)IslandState.Alert("Flashlight on") else IslandState.Idle}},Handler(Looper.getMainLooper()))
  showOverlay(); lifecycleRegistry.currentState=Lifecycle.State.STARTED}
 private fun showOverlay(){
  val wm=getSystemService(WindowManager::class.java)
  val params=WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT,
   WindowManager.LayoutParams.WRAP_CONTENT,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
   WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
   PixelFormat.TRANSLUCENT).apply{gravity=Gravity.TOP or Gravity.CENTER_HORIZONTAL;y=8}
  view=ComposeView(this).apply{
   setViewTreeLifecycleOwner(this@IslandService);setViewTreeViewModelStoreOwner(this@IslandService)
   setViewTreeSavedStateRegistryOwner(this@IslandService)
   setContent{val s by IslandStore.state.collectAsState();IslandPill(s)}}
  wm.addView(view,params)}
 override fun onDestroy(){view?.let{getSystemService(WindowManager::class.java).removeView(it)}
  unregisterReceiver(battery);lifecycleRegistry.currentState=Lifecycle.State.DESTROYED;super.onDestroy()}
 override fun onBind(i:Intent?)=null}
