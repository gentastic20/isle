package com.gentastic.isle.service
import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import androidx.core.app.NotificationCompat
import com.gentastic.isle.data.GlassState
import com.gentastic.isle.data.IslandState
import com.gentastic.isle.data.IslandStore
import com.gentastic.isle.data.Prefs

/** Opt-in TRUE liquid glass capture.
 *
 * A third-party overlay cannot sample another app's pixels with any
 * normal API (cross-window blur is blur-only and OFF on Gen's S24).
 * MediaProjection is the only public route to real backdrop pixels,
 * so Isle offers it strictly opt-in:
 *  - Android shows its screen-capture consent sheet every session
 *    (14+: single-use token; 15: per-session). Nothing starts
 *    without that grant, and the system capture indicator shows.
 *  - The virtual display mirrors at 0.4x resolution; only the top
 *    strip (where the island/Search live) is copied out of each
 *    frame, ~15fps. Frames are processed on-device, never stored,
 *    never sent anywhere, and discarded on stop.
 *  - While Search / an expanded card is open, frame updates pause
 *    ("freeze"): the glass keeps refracting the backdrop from just
 *    before it opened instead of capturing itself recursively.
 *  - Any stop (user toggle, system revoke, screen off, lock)
 *    clears the frame and the island falls back to the neutral
 *    AGSL rim over the black shell automatically.
 *
 * This is a separate foreground service of type mediaProjection:
 * Android requires that type (and startForeground before
 * getMediaProjection) and the island's specialUse service cannot
 * change type mid-flight.
 */
class GlassCaptureService:Service(){
 private var projection:MediaProjection?=null
 private var display:VirtualDisplay?=null
 private var reader:ImageReader?=null
 private var thread:HandlerThread?=null
 private var handler:Handler?=null
 private var lastFrameMs=0L
 private var stopped=false
 private val callback=object:MediaProjection.Callback(){
  override fun onStop(){
   GlassState.captureStatus.value=
    "True glass stopped by Android — re-enable it in Isle."
   cleanup();stopSelf()}}
 private val screenEvents=object:BroadcastReceiver(){
  override fun onReceive(c:Context,i:Intent){
   if(i.action==Intent.ACTION_SCREEN_OFF){
    // Capture of a locked/off screen is black frames at best;
    // drop the frame so the shell falls back cleanly, and stop:
    // consent does not survive lock on modern Android anyway.
    GlassState.clearFrame()
    GlassState.captureStatus.value=
     "True glass paused (screen off) — re-enable it in Isle."
    cleanup();stopSelf()}}}
 override fun onBind(i:Intent?)=null
 override fun onStartCommand(i:Intent?,flags:Int,startId:Int):Int{
  val resultCode=i?.getIntExtra(EXTRA_RESULT,Activity.RESULT_CANCELED)
   ?:Activity.RESULT_CANCELED
  val data:Intent?=if(Build.VERSION.SDK_INT>=33)
   i?.getParcelableExtra(EXTRA_DATA,Intent::class.java)
  else @Suppress("DEPRECATION") i?.getParcelableExtra(EXTRA_DATA)
  if(resultCode!=Activity.RESULT_OK||data==null){
   GlassState.captureStatus.value="True glass needs the screen-capture grant."
   stopSelf();return START_NOT_STICKY}
  if(projection!=null)return START_NOT_STICKY // already capturing
  stopped=false
  val nm=getSystemService(NotificationManager::class.java)
  nm.createNotificationChannel(NotificationChannel(
   "isle-glass","Isle true liquid glass",
   NotificationManager.IMPORTANCE_LOW).apply{setShowBadge(false)})
  val notif=NotificationCompat.Builder(this,"isle-glass")
   .setContentTitle("Isle true liquid glass")
   .setContentText("Refracting the real backdrop behind the island")
   .setSmallIcon(android.R.drawable.ic_dialog_info)
   .setOngoing(true).setOnlyAlertOnce(true).build()
  try{
   if(Build.VERSION.SDK_INT>=29)startForeground(3,notif,
    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
   else startForeground(3,notif)
  }catch(e:Exception){
   GlassState.captureStatus.value="True glass could not start: ${e.message}"
   stopSelf();return START_NOT_STICKY}
  try{
   val mpm=getSystemService(MediaProjectionManager::class.java)
   val proj=mpm.getMediaProjection(resultCode,data)
    ?:throw IllegalStateException("no projection")
   projection=proj
   // Android 14+: callback MUST be registered before the virtual
   // display is created, or createVirtualDisplay throws.
   proj.registerCallback(callback,Handler(Looper.getMainLooper()))
   val wm=getSystemService(android.view.WindowManager::class.java)
   val bounds=wm.currentWindowMetrics.bounds
   val density=resources.displayMetrics.density
   // Half resolution is plenty for frosted refraction and keeps
   // CPU/RAM/battery sane; only the top strip is ever copied out.
   val scale=0.4f
   val capW=maxOf(2,(bounds.width()*scale).toInt())
   val capH=maxOf(2,(bounds.height()*scale).toInt())
   val stripH=minOf(capH,(STRIP_DP*density*scale).toInt().coerceAtLeast(2))
   GlassState.captureScale=capW.toFloat()/bounds.width().coerceAtLeast(1)
   thread=HandlerThread("isle-glass").also{it.start()}
   handler=Handler(thread!!.looper)
   val r=ImageReader.newInstance(capW,capH,PixelFormat.RGBA_8888,2)
   reader=r
   r.setOnImageAvailableListener({rd->onFrame(rd,capW,stripH)},handler)
   display=proj.createVirtualDisplay("IsleGlass",capW,capH,
    (resources.displayMetrics.densityDpi*scale).toInt().coerceAtLeast(72),
    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
    r.surface,null,handler)
   registerReceiver(screenEvents,IntentFilter(Intent.ACTION_SCREEN_OFF))
   GlassState.captureActive.value=true
   GlassState.captureStatus.value=
    "True liquid glass ON — refracting the real backdrop."
  }catch(e:Exception){
   GlassState.captureStatus.value="True glass failed: ${e.message}"
   cleanup();stopSelf()}
  return START_NOT_STICKY}
 private fun onFrame(rd:ImageReader,capW:Int,stripH:Int){
  val image:Image=try{rd.acquireLatestImage()}catch(e:Exception){null}?:return
  try{
   val now=SystemClock.uptimeMillis()
   if(now-lastFrameMs<66)return // ~15fps is plenty for glass
   if(!Prefs(this).enabled)return
   // Freeze while a big card is open: refract the backdrop from
   // just before it opened, not the card capturing itself.
   val s=IslandStore.state.value
   if(IslandStore.expanded.value||s is IslandState.Search||
    s is IslandState.Peek||s is IslandState.Assistant||
    (s as? IslandState.Call)?.incoming==true)return
   lastFrameMs=now
   val plane=image.planes.firstOrNull()?:return
   val buffer=plane.buffer
   val pixelStride=plane.pixelStride.coerceAtLeast(1)
   val rowPadding=(plane.rowStride-pixelStride*capW).coerceAtLeast(0)
   val paddedW=capW+rowPadding/pixelStride
   val full=Bitmap.createBitmap(paddedW,image.height,
    Bitmap.Config.ARGB_8888)
   try{
    buffer.rewind();full.copyPixelsFromBuffer(buffer)
    // Crop the island strip; the rest of the frame is discarded.
    val strip=Bitmap.createBitmap(full,0,0,capW,
     minOf(stripH,image.height))
    GlassState.frameState.value=strip
   }finally{full.recycle()}
  }catch(e:Exception){
   // A bad frame must never kill capture; next frame retries.
  }finally{image.close()}}
 private fun cleanup(){
  if(stopped)return;stopped=true
  GlassState.captureActive.value=false
  GlassState.clearFrame()
  try{display?.release()}catch(e:Exception){};display=null
  try{reader?.close()}catch(e:Exception){};reader=null
  projection?.let{p->
   try{p.unregisterCallback(callback)}catch(e:Exception){}
   try{p.stop()}catch(e:Exception){}}
  projection=null
  try{unregisterReceiver(screenEvents)}catch(e:Exception){}
  thread?.quitSafely();thread=null;handler=null
  try{stopForeground(STOP_FOREGROUND_REMOVE)}catch(e:Exception){}}
 override fun onDestroy(){cleanup();super.onDestroy()}
 companion object{
  const val EXTRA_RESULT="resultCode"
  const val EXTRA_DATA="data"
  /** Island + Search card height with headroom, in dp. */
  private const val STRIP_DP=460f
  fun start(c:Context,resultCode:Int,data:Intent){
   val i=Intent(c,GlassCaptureService::class.java)
    .putExtra(EXTRA_RESULT,resultCode).putExtra(EXTRA_DATA,data)
   c.startForegroundService(i)}
  fun stop(c:Context){
   c.stopService(Intent(c,GlassCaptureService::class.java))}}}
