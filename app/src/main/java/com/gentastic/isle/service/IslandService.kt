package com.gentastic.isle.service
import android.app.*
import android.content.*
import android.graphics.PixelFormat
import android.hardware.camera2.*
import android.os.*
import android.view.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.lifecycle.*
import androidx.savedstate.*
import com.gentastic.isle.LockPillActivity
import com.gentastic.isle.MainActivity
import com.gentastic.isle.R
import com.gentastic.isle.data.*
import com.gentastic.isle.ui.IslandPill
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.media.AudioManager
import kotlin.math.roundToInt

/** Overlay window FIXED per presentation tier: shell preset +
 * touch pad + right-side extras room (IslandGeom). Centre
 * anchoring is atomic (IslandWindowGeometry): gravity is
 * always top-left, widths are even, and x is derived from the
 * one rounded centre, so x + width / 2 is identical at every
 * tier. A tier change writes x, y, width, height and flags
 * into the params before a single relayout call -- growth in
 * the same frame the shell spring retargets (a post-composition
 * effect let the shell spring clipped inside the old window
 * and then unclip sideways, the opening/closing glitch), and
 * shrink only ~550ms after a collapse so the morph is never
 * clipped. The window is never removed and re-added on a state
 * change, and no centre gravity is used, so the platform never
 * clamps a near-full-width frame inside the display and shifts
 * the shell. No per-frame window resizes either -- that was
 * relayout IPC every frame, jitter and heat.
 *
 * Hosting layer: by default the window is
 * TYPE_APPLICATION_OVERLAY, which the platform layers below
 * the notification shade and below the keyguard. When the
 * user enables the optional accessibility service
 * (IsleAccessibilityService, no content retrieval), the same
 * windows are hosted as TYPE_ACCESSIBILITY_OVERLAY through
 * that service, which layers above the status bar, the shade
 * and the lockscreen -- the island itself then shows on the
 * lockscreen and over the shade, and the status strip can
 * cover the real status bar. Without it, the fallback is
 * the application overlay (attached, unfocusable,
 * cutout-aware, visible through a translucent shade scrim
 * and present the instant the shade closes) plus the
 * lockscreen pill activity. Hosting changes rebuild the
 * windows at the new layer; island state lives in the
 * shared store and is untouched by the rebuild. */
class IslandService:Service(),LifecycleOwner,ViewModelStoreOwner,SavedStateRegistryOwner{
 companion object{const val ACTION_RESTART="com.gentastic.isle.RESTART"
  const val ACTION_LOCK_DISMISSED="com.gentastic.isle.LOCK_DISMISSED"
  // Accessibility hosting connected/disconnected: rebuild the
  // windows at the layer that now applies.
  const val ACTION_HOSTING_CHANGED="com.gentastic.isle.HOSTING_CHANGED"
  // NO foreground service, NO persistent notification (Gen:
  // "Notification showing not needed. Get rid of that."). An FGS
  // notification cannot be hidden -- Android mandates it -- so
  // the island is a plain started service instead. It stays
  // alive because the system-bound notification listener holds
  // the process at bound-foreground importance, the overlay
  // window is attached, and START_STICKY + the listener's 20s
  // rescan revive it if an OEM killer ever takes it. The ONLY
  // notification Isle ever posts now is the lock-only Live
  // Update (id 2), cancelled on unlock.
  @Volatile var running=false
  fun start(c:Context,action:String?=null){
   try{c.startService(Intent(c,IslandService::class.java)
    .apply{if(action!=null)setAction(action)})}
   catch(e:Exception){}}
  fun startIfNeeded(c:Context){if(!running)start(c)}}
 private val lifecycleRegistry=LifecycleRegistry(this)
 override val lifecycle get()=lifecycleRegistry
 override val viewModelStore=ViewModelStore()
 private val savedStateController=SavedStateRegistryController.create(this)
 override val savedStateRegistry get()=savedStateController.savedStateRegistry
 private var view:GatedComposeView?=null
 private var attached=false
 private var wasPlugged:Boolean?=null
 private var media:MediaRepo?=null
 private var torchCb:CameraManager.TorchCallback?=null
 private var lastRinger=-1
 private var overlayParams:WindowManager.LayoutParams?=null
 // Touch gating (Gen: island taps only, collapsed pass-through,
 // outside tap collapses expanded only). The window is shell +
 // small pad + bubble room; touches are island gestures ONLY
 // when they land on the shell or the detached bubble rect
 // (window coords, updated per presentation tier in showOverlay).
 // Pad touches are consumed+ignored while collapsed (they used
 // to open the app / expand from transparent nothing), and act
 // as an outside tap while expanded. Truly-outside touches:
 // collapsed window is NOT_TOUCH_MODAL so they pass to the app
 // below (and ACTION_OUTSIDE is ignored -- collapseExpanded()
 // no-ops unless expanded); expanded window drops
 // NOT_TOUCH_MODAL so the outside tap collapses instead of
 // also clicking the app underneath. Locked is
 // NOT_TOUCHABLE outright: keyguard gestures pass straight
 // through even at the accessibility layer, where the pill
 // draws over the lockscreen. The window itself stays
 // ATTACHED and NOT_FOCUSABLE in every tier, shade
 // included, at either hosting layer.
 // Gate rects for the current presentation, plus the union
 // with the previous presentation while the shell springs
 // between sizes (TouchGate). The union expires once the
 // morph settles; after that only the settled shell, bubble
 // and privacy circle are island, and the transparent pad
 // around them is as small as IslandGeom allows. No rects
 // yet means nothing is island -- never the whole window.
 private var touchRects:TouchGate.Rects?=null
 private var touchUnion:TouchGate.Rects?=null
 private var touchUnionUntilMs=0L
 private fun touchOnIsland(x:Int,y:Int):Boolean{
  val rects=if(System.currentTimeMillis()<=touchUnionUntilMs)
   touchUnion?:touchRects else touchRects
  return rects?.contains(x,y)==true}
 private var gestureOnIsland=false
 private var gestureTracked=false
 private var expandedModal=false
 private var lastAppliedFrame:IslandWindowGeometry.Frame?=null
 private var lastAppliedFlags:Int?=null
 // Bumped on configuration change so the composition re-reads
 // display metrics instead of keeping the width and density
 // captured when the overlay was first created (a rotation
 // otherwise left the frame centred on the old display width).
 private var configTick by mutableStateOf(0)
 private var lastRotation=-1
 /** Window hosting: accessibility layer when the optional
  * service is connected, application overlay otherwise.
  * Views are created with the host as context and added
  * through the host's window manager, which the
  * accessibility window type requires. */
 private fun hostContext():Context=
  IsleAccessibilityService.instance?:this
 private fun hostWm():WindowManager=
  IsleAccessibilityService.instance?.hostWindowManager
   ?:getSystemService(WindowManager::class.java)
 private fun windowType():Int=
  if(IsleAccessibilityService.connected)
   WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
  else WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
 /** Either grant hosts the island: the overlay permission,
  * or the accessibility service (which needs no overlay
  * grant for its own window type). */
 private fun canHost():Boolean=
  IsleAccessibilityService.connected||
   android.provider.Settings.canDrawOverlays(this)
 private var prefsListener:
  android.content.SharedPreferences.OnSharedPreferenceChangeListener?=null
 private var foregroundReseedDue=true
 /** The one flag set for the overlay. Always unfocusable (no
  * text field lives in the island, and a focusable window
  * fights the shade and keyboard for input), never dim or blur
  * behind, not touchable while locked (the composition stays
  * attached behind the keyguard, ready to reveal on unlock),
  * touch-modal only while expanded so an outside tap collapses
  * without also clicking the app underneath. */
 private fun overlayFlags(expanded:Boolean):Int{
  var f=WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
   WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
   WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
   WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
  // Locked pill is interactable: touchable, but not touch-modal
  // while compact so unlock/shade gestures pass around it.
  // Outside-tap swallow toggle: on = expanded window modal, tap
  // collapses and never reaches app below. Off = not-touch-modal,
  // ACTION_OUTSIDE collapses and the tap registers underneath.
  // The stack is never modal: a shade pull starting outside
  // the cards must reach the shade, not die as an outside
  // tap (Gen: shade blocked while the island had more
  // stuff). Single expanded card keeps the swallow toggle.
  if(!expanded||IslandStore.stackShown.value||
   !Prefs(this).swallowOutsideTap)
   f=f or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
  return f}
 private fun applyTouchFlags(){
  val p=overlayParams?:return;val v=view?:return
  val f=overlayFlags(expandedModal)
  if(f!=p.flags){p.flags=f;lastAppliedFlags=f
   if(v.parent!=null)try{hostWm().updateViewLayout(v,p)}
   catch(e:Exception){}}}
 /** Present one window frame atomically: every field that
  * moves the shell (gravity, x, y, width, height) plus flags
  * is written before the single relayout call, and the touch
  * rects are derived from the same frame, so input gating can
  * never disagree with what is on screen. Unchanged frames
  * skip the relayout entirely, so same-tier data updates
  * (media position, timer tick) never touch the window. */
 private fun applyWindowFrame(frame:IslandWindowGeometry.Frame,
  flags:Int,shellWpx:Int,shellHpx:Int,pillHpx:Int,
  bubbleWpx:Int?,privacyOutside:Boolean,density:Float,
  centreOffsetPx:Int=0){
  val p=overlayParams?:return;val v=view?:return
  // Gate rects from the same geometry the renderer springs
  // between: shell centre-pinned, bubble travel span, privacy
  // circle included. On a size change the gate unions the
  // previous rects (re-centred in the new frame) with the
  // target for the morph duration, so a tap lands on island
  // exactly where island is drawn at every spring frame --
  // the old target-only rect, top-pinned even for the short
  // idle shell and missing the privacy circle entirely,
  // disagreed with the visual shell for the whole morph.
  val bubbleWdp=bubbleWpx?.let{it/density}
  val privacyOffsetPx=((IslandGeom.rightExtraDp(bubbleWdp,false)+
   IslandGeom.SIDE_GAP_DP+IslandGeom.PRIVACY_CIRCLE_DP/2f)*density)
   .roundToInt()
  val rects=TouchGate.rects(frame.width,shellWpx,shellHpx,pillHpx,
   (IslandGeom.TOUCH_TOP_DP*density).roundToInt(),bubbleWpx,
   (IslandGeom.SIDE_GAP_DP*density).roundToInt(),
   (2f*density).roundToInt(),privacyOutside,
   (IslandGeom.PRIVACY_CIRCLE_DP*density).roundToInt(),
   privacyOffsetPx,(2f*density).roundToInt(),centreOffsetPx)
  val prevRects=touchRects
  if(prevRects!=null&&prevRects!=rects){
   // Re-centre the previous shell rect in this frame: the
   // shell centre is the frame centre at every tier, so the
   // union is the morph's swept area.
   val dx=centreOffsetPx-(prevRects.shell.left+
    prevRects.shell.right)/2
   fun shift(r:TouchGate.RectPx)=TouchGate.RectPx(
    r.left+dx,r.top,r.right+dx,r.bottom)
   touchUnion=TouchGate.Rects(shift(prevRects.shell),
    prevRects.bubble?.let{shift(it)},
    prevRects.privacy?.let{shift(it)}).union(rects)
   touchUnionUntilMs=System.currentTimeMillis()+700L}
  val rectsChanged=touchRects!=rects
  touchRects=rects
  // Touchable region = shell/bubble/privacy only, so the dead
  // left area of the fixed-left window passes shade pulls and
  // app taps through at input-dispatcher level. Reflective:
  // hidden API may block it, gate below is the fallback.
  try{
   val region=android.graphics.Region()
   fun add(r:TouchGate.RectPx){region.op(r.left,r.top,r.right,
    r.bottom,android.graphics.Region.Op.UNION)}
   add(rects.shell);rects.bubble?.let{add(it)}
   rects.privacy?.let{add(it)}
   val vri=v.javaClass.getMethod("getViewRootImpl").invoke(v)
   if(vri!=null)vri.javaClass.getMethod("setTouchableRegion",
    android.graphics.Region::class.java).invoke(vri,region)
  }catch(e:Exception){}
  if(rectsChanged)v.requestLayout()
  if(frame==lastAppliedFrame&&flags==lastAppliedFlags&&
   p.x==frame.x&&p.y==frame.y&&p.width==frame.width&&
   p.height==frame.height&&p.flags==flags)return
  p.gravity=Gravity.TOP or Gravity.LEFT
  p.x=frame.x;p.y=frame.y;p.width=frame.width;p.height=frame.height
  p.flags=flags;p.alpha=1f;p.dimAmount=0f;p.setBlurBehindRadius(0)
  // No window animation on frame changes: an animated resize
  // interpolates x and width separately and the centre wanders.
  p.windowAnimations=0
  if(Build.VERSION.SDK_INT>=30)p.layoutInDisplayCutoutMode=
   WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
  lastAppliedFrame=frame;lastAppliedFlags=flags
  if(v.parent!=null)try{hostWm().updateViewLayout(v,p)}
  catch(e:Exception){}}
 // Lockscreen presence, two surfaces:
 // 1. The pill itself: TYPE_APPLICATION_OVERLAY windows layer
 //    UNDER the keyguard, so the overlay can never show locked
 //    (Gen S24: media Now Bar at the bottom, nothing at the top).
 //    LockPillActivity is a transparent showWhenLocked activity
 //    rendering the same IslandPill in a non-touchable top band
 //    -- the alarm/call mechanism, keyguard untouched beneath.
 //    Launched on screen-off / wake-while-locked; background
 //    launch is exempt for SYSTEM_ALERT_WINDOW holders.
 // 2. ONE promoted Live Update notification (Android 16):
 //    status-bar chip + Samsung Now Bar controls on
 //    lockscreen/AOD, carrying the pill activity as its
 //    full-screen intent. Posted ONLY while locked and ONLY
 //    for a real live activity (timer/media/live), cancelled
 //    on unlock -- unlocked, neither surface exists.
 // Snapshot state, not a plain var: the overlay composition reads
 // it and empties itself while locked (see setContent below).
 private var locked by mutableStateOf(false)
 private var lastLockSig:String?=null
 // Last-seen system states, seeded at start so only real
 // changes flash an indicator (a receiver registering must
 // never announce the state the phone was already in).
 private var lastBluetooth=-1
 private var lastWifi=-1
 private var lastAirplane=-1
 private var lastDnd=-1
 private var lastFlashKey=""
 private val coalesceHandler=Handler(Looper.getMainLooper())
 private var pendingRinger:Runnable?=null
 private var lastDndChangeMs=0L
 private var lastFlashMs=0L
 /** Transient system indicator: one banner, auto-dismissed,
  * respecting its per-indicator preference and never over
  * the lockscreen or a call. Duplicate broadcasts for one
  * change (several system actions fire together) collapse
  * into a single flash. */
 private fun flashIndicator(a:IslandState.Alert,ms:Long=2200){
  val prefs=Prefs(this)
  val allowed=when(a.kind){
   "bluetooth"->prefs.indBluetooth
   "wifi"->prefs.indWifi
   "airplane"->prefs.indAirplane
   "dnd"->prefs.indDnd
   "battery","charging"->prefs.indBattery
   "silent"->prefs.indSilent
   else->true}
  if(!allowed)return
  // Lockscreen stays compact-only: no transient banners over
  // the keyguard (the old Locked/Unlocked flashes were a huge
  // card). Live activities still show via the lock pill, or
  // the island itself at the accessibility layer.
  if(locked||IslandStore.state.value is IslandState.Call)return
  val key=a.kind+"|"+a.label+"|"+a.value
  val now=System.currentTimeMillis()
  if(key==lastFlashKey&&now-lastFlashMs<3000L)return
  lastFlashKey=key;lastFlashMs=now
  IslandStore.showTransient(a)
  // Dismiss on schedule, except an expanded flashlight
  // card: the user opened it to work the strength control,
  // so it stays until they collapse or switch it off.
  val handler=Handler(Looper.getMainLooper())
  lateinit var dismiss:Runnable
  dismiss=Runnable{
   if(a.kind=="flashlight"&&IslandStore.expanded.value&&
    IslandStore.currentTransient()==a)
    handler.postDelayed(dismiss,2000)
   else IslandStore.dismissTransient(a)}
  handler.postDelayed(dismiss,ms)}
 private val systemEvents=object:BroadcastReceiver(){
  override fun onReceive(c:Context,i:Intent){
   when(i.action){
    Intent.ACTION_SCREEN_OFF->{locked=true
     // New lock session: a back-swipe dismissal from the last
     // session no longer suppresses the pill.
     IslandStore.lockPillDismissed=false
     // Compact only on the lockscreen: collapse any expanded /
     // minimal presentation and drop transients, so waking the
     // phone shows the compact pill, never a banner flash.
     IslandStore.expanded.value=false;IslandStore.minimal.value=false
     IslandStore.dismissTransient();applyTouchFlags()
     // Launch the lock pill NOW, while the screen is dark
     // (turnScreenOn=false, so it does not light back up):
     // when Gen wakes the phone the pill is already sitting
     // over the camera, no launch latency on the lockscreen.
     // At the accessibility layer the island itself is over
     // the keyguard and no pill activity is launched.
     launchLockPill()
     postLockLive(IslandStore.primary.value)}
    // Woke to the lockscreen (SCREEN_OFF may have been missed if
    // the service started locked): pill + Live Update up.
    Intent.ACTION_SCREEN_ON->if(getSystemService(KeyguardManager::class.java)
     .isKeyguardLocked){locked=true;applyTouchFlags();launchLockPill()
      postLockLive(IslandStore.primary.value)}
     // No secure lock set: USER_PRESENT may never fire, so a
     // locked=true latched at SCREEN_OFF would otherwise stick
     // forever (stale Live Update, and now a gated overlay).
     else if(locked)handback()
    // Unlock: hand the pill back from LockPillActivity to the
    // overlay (see handback()).
    Intent.ACTION_USER_PRESENT->handback()
    Intent.ACTION_BATTERY_LOW->flashIndicator(
     IslandState.Alert("Low battery","","",kind="battery"),4000)
    AudioManager.RINGER_MODE_CHANGED_ACTION->{
     val mode=getSystemService(AudioManager::class.java).ringerMode
     if(lastRinger!=-1&&mode!=lastRinger){
      // Samsung DND toggles also flip ringer mode; both broadcasts
      // race and whichever flashed last won randomly. Coalesce:
      // wait 450ms, DND change in that window suppresses ringer.
      pendingRinger?.let{coalesceHandler.removeCallbacks(it)}
      val alert=when(mode){
       AudioManager.RINGER_MODE_SILENT->IslandState.Alert("Silent","","",kind="silent")
       AudioManager.RINGER_MODE_VIBRATE->IslandState.Alert("Vibrate","","",kind="silent")
       else->IslandState.Alert("Ring","","",kind="silent")}
      val r=Runnable{if(System.currentTimeMillis()-lastDndChangeMs>450L)flashIndicator(alert)}
      pendingRinger=r;coalesceHandler.postDelayed(r,450L)}
     lastRinger=mode}
    NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED->{
     val f=getSystemService(NotificationManager::class.java)
      .currentInterruptionFilter
     val on=if(f!=NotificationManager.INTERRUPTION_FILTER_ALL)1 else 0
     if(lastDnd!=-1&&on!=lastDnd){lastDndChangeMs=System.currentTimeMillis()
      pendingRinger?.let{coalesceHandler.removeCallbacks(it)};pendingRinger=null
      flashIndicator(IslandState.Alert("Do Not Disturb",
       if(on==1)"On" else "Off","",kind="dnd"))}
     lastDnd=on}
    // Bluetooth adapter on/off. State rides the intent, so
    // no bluetooth permission is needed to observe it.
    android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED->{
     val st=i.getIntExtra(
      android.bluetooth.BluetoothAdapter.EXTRA_STATE,-1)
     val on=when(st){
      android.bluetooth.BluetoothAdapter.STATE_ON->1
      android.bluetooth.BluetoothAdapter.STATE_OFF->0
      else->-1}
     if(on!=-1){
      if(lastBluetooth!=-1&&on!=lastBluetooth)flashIndicator(
       IslandState.Alert(
        if(on==1)"Bluetooth on" else "Bluetooth off",
        "","",kind="bluetooth"))
      lastBluetooth=on}}
    // A device connecting is its own indicator moment.
    android.bluetooth.BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED->{
     val st=i.getIntExtra(
      android.bluetooth.BluetoothAdapter.EXTRA_CONNECTION_STATE,-1)
     if(st==android.bluetooth.BluetoothAdapter.STATE_CONNECTED)
      flashIndicator(IslandState.Alert(
       "Bluetooth connected","","",kind="bluetooth"))
     else if(st==android.bluetooth.BluetoothAdapter.STATE_DISCONNECTED)
      flashIndicator(IslandState.Alert(
       "Bluetooth disconnected","","",kind="bluetooth"))}
    android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED->{
     val name=try{i.getParcelableExtra(
      android.bluetooth.BluetoothDevice.EXTRA_DEVICE,
      android.bluetooth.BluetoothDevice::class.java)?.name}
      catch(e:Exception){null}
     flashIndicator(IslandState.Alert(
      name?.takeIf{it.isNotBlank()}?:"Bluetooth connected",
      "Connected","",kind="bluetooth"))}
    android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED->{
     val name=try{i.getParcelableExtra(
      android.bluetooth.BluetoothDevice.EXTRA_DEVICE,
      android.bluetooth.BluetoothDevice::class.java)?.name}
      catch(e:Exception){null}
     flashIndicator(IslandState.Alert(
      name?.takeIf{it.isNotBlank()}?:"Bluetooth disconnected",
      "Disconnected","",kind="bluetooth"))}
    Intent.ACTION_HEADSET_PLUG->{
     val plugged=i.getIntExtra("state",0)==1
     flashIndicator(IslandState.Alert(
      if(plugged)"Headphones connected"
      else "Headphones disconnected","","",kind="headphones"))}
    // Wi-Fi radio on/off, again from the intent extra so no
    // wifi permission is needed for the indicator itself.
    android.net.wifi.WifiManager.WIFI_STATE_CHANGED_ACTION->{
     val st=i.getIntExtra(
      android.net.wifi.WifiManager.EXTRA_WIFI_STATE,-1)
     val on=when(st){
      android.net.wifi.WifiManager.WIFI_STATE_ENABLED->1
      android.net.wifi.WifiManager.WIFI_STATE_DISABLED->0
      else->-1}
     if(on!=-1){
      if(lastWifi!=-1&&on!=lastWifi)flashIndicator(
       IslandState.Alert(
        if(on==1)"Wi-Fi on" else "Wi-Fi off","","",kind="wifi"))
      lastWifi=on}}
    android.net.wifi.WifiManager.NETWORK_STATE_CHANGED_ACTION->{
     @Suppress("DEPRECATION") val info=i.getParcelableExtra(
      android.net.wifi.WifiManager.EXTRA_NETWORK_INFO,
      android.net.NetworkInfo::class.java)
     if(info!=null&&info.isConnected)
      flashIndicator(IslandState.Alert(
       "Wi-Fi connected","","",kind="wifi"))
     else if(info!=null&&info.state==
      android.net.NetworkInfo.State.DISCONNECTED)
      flashIndicator(IslandState.Alert(
       "Wi-Fi disconnected","","",kind="wifi"))}
    Intent.ACTION_AIRPLANE_MODE_CHANGED->{
     val on=if(i.getBooleanExtra("state",false))1 else 0
     if(lastAirplane!=-1&&on!=lastAirplane)flashIndicator(
      IslandState.Alert(
       if(on==1)"Airplane mode on" else "Airplane mode off",
       "","",kind="airplane"))
     lastAirplane=on}}}}
 private val battery=object:BroadcastReceiver(){override fun onReceive(c:Context,i:Intent){
  val plugged=i.getIntExtra(BatteryManager.EXTRA_PLUGGED,0)!=0
  val prev=wasPlugged;wasPlugged=plugged
  val cur=IslandStore.state.value
  if(prev==false&&plugged&&cur !is IslandState.Call&&!locked){
   val alert=IslandState.Alert("Charging",
    (i.getIntExtra(BatteryManager.EXTRA_LEVEL,0)*100/
     maxOf(1,i.getIntExtra(BatteryManager.EXTRA_SCALE,100)))
     .toString()+"%","",kind="charging")
   // Brief compact peek (~2.6s), then the capsule collapses
   // back to whatever was showing (or empty idle). It does
   // not sit expanded, and unplugging dismisses early.
   // flashIndicator applies the battery-indicator toggle.
   flashIndicator(alert,2600)}
  else if(prev==true&&!plugged&&cur is IslandState.Alert&&
   cur.label.contains("Charging"))
   IslandStore.dismissTransient(cur)}}
 /** Brightness percent when the torch has strength levels,
  * else blank -- continuous presentation, matching the
  * drag fill in the island (no stepped level readout). */
 private fun torchLevelText():String{
  val t=IslandStore.torch.value
  return if(t.maxLevel>1&&t.level>0)
   "${t.level*100/t.maxLevel}%"
  else ""}
 override fun onCreate(){super.onCreate();running=true;com.gentastic.isle.data.FrameStats.start()
  savedStateController.performRestore(null)
  lifecycleRegistry.currentState=Lifecycle.State.CREATED
  // ONE notification max, ever, and only while locked with a
  // live activity running: the promoted lockscreen Live Update
  // (id 2, LOW, silent, cancelled on unlock). Unlocked, Isle
  // posts NOTHING -- no persistent "Isle is running" entry, no
  // status-bar icon. cancelAll + deleting the old channels
  // (incl. the old FGS "isle-service") clears stale entries
  // from older builds on upgrade.
  val nm=getSystemService(NotificationManager::class.java)
  try{nm.cancelAll()}catch(e:Exception){}
  try{nm.deleteNotificationChannel("isle")}catch(e:Exception){}
  try{nm.deleteNotificationChannel("isle-live")}catch(e:Exception){}
  try{nm.deleteNotificationChannel("isle-service")}catch(e:Exception){}
  nm.createNotificationChannel(NotificationChannel("isle-lock-live",
   "Lockscreen island",NotificationManager.IMPORTANCE_LOW).apply{
   description="Timer, media and live activities on the lockscreen"
   setShowBadge(false);setSound(null,null);enableVibration(false)
   lockscreenVisibility=Notification.VISIBILITY_PUBLIC})
  registerReceiver(battery,IntentFilter(Intent.ACTION_BATTERY_CHANGED))
  // Seed indicator states so only real changes flash.
  // Settings.Global mirrors these radios without needing
  // their runtime permissions just to observe state.
  try{lastBluetooth=android.provider.Settings.Global.getInt(
    contentResolver,"bluetooth_on",0)}catch(e:Exception){}
  try{lastWifi=android.provider.Settings.Global.getInt(
    contentResolver,android.provider.Settings.Global.WIFI_ON,0)}
  catch(e:Exception){}
  try{lastAirplane=android.provider.Settings.Global.getInt(
    contentResolver,
    android.provider.Settings.Global.AIRPLANE_MODE_ON,0)}
  catch(e:Exception){}
  lastDnd=if(nm.currentInterruptionFilter!=
   NotificationManager.INTERRUPTION_FILTER_ALL)1 else 0
  lastRinger=getSystemService(AudioManager::class.java).ringerMode
  fun systemFilter(withBluetoothConnection:Boolean)=
   IntentFilter().apply{
    addAction(Intent.ACTION_SCREEN_OFF);addAction(Intent.ACTION_SCREEN_ON)
    addAction(Intent.ACTION_USER_PRESENT)
    addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
    addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
    addAction(Intent.ACTION_BATTERY_LOW)
    addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
    addAction(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED)
    if(withBluetoothConnection){
     addAction(android.bluetooth.BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED)
     addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED)
     addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED)}
    addAction(Intent.ACTION_HEADSET_PLUG)
    addAction(android.net.wifi.WifiManager.WIFI_STATE_CHANGED_ACTION)
    addAction(android.net.wifi.WifiManager.NETWORK_STATE_CHANGED_ACTION)}
  // The bluetooth connection action is permission-gated on
  // newer platform versions; if registration refuses it,
  // register without it rather than lose every indicator.
  try{registerReceiver(systemEvents,systemFilter(true))}
  catch(e:Exception){
   try{registerReceiver(systemEvents,systemFilter(false))}
   catch(e2:Exception){}}
  IslandStore.setPriorityOrder(Prefs(this).priorityOrder)
  prefsListener=Prefs(this).listen{k->
   if(k==null||k=="priorityOrder")
    IslandStore.setPriorityOrder(Prefs(this).priorityOrder)}
  val cam=getSystemService(CameraManager::class.java)
  TorchState.probeMaxLevel(this)
  torchCb=object:CameraManager.TorchCallback(){
   override fun onTorchModeChanged(id:String,enabled:Boolean){
    TorchState.onPlatformChanged(enabled)
    val cur=IslandStore.state.value
    if(enabled&&Prefs(this@IslandService).indFlashlight){
     // Persistent while on: compact indicator stays discoverable,
     // tap/hold expands segmented control. Not a 2.6s flash.
     IslandStore.setActivity(IslandState.Alert("Flashlight on",
      torchLevelText(),"",kind="flashlight"))}
    else if(!enabled){
     IslandStore.removeActivity("Alert")
     if(cur is IslandState.Alert&&cur.label.contains("Flashlight"))
      IslandStore.dismissTransient(cur)}}
   // Strength changes (our slider or another app's) update
   // the shared state and refresh a showing flashlight
   // indicator in place. API 33+ callback; never invoked
   // on older runtimes.
   override fun onTorchStrengthLevelChanged(id:String,
    newStrengthLevel:Int){
    TorchState.onPlatformChanged(true,newStrengthLevel)
    val cur=IslandStore.state.value
    if(Prefs(this@IslandService).indFlashlight)
     IslandStore.setActivity(IslandState.Alert(
      "Flashlight on",torchLevelText(),"",kind="flashlight"))}}
  cam.registerTorchCallback(torchCb!!,Handler(Looper.getMainLooper()))
  // Android 15 screen-recording visibility callback (indicator
  // only; Isle never captures). Samsung recorder may not use
  // MediaProjection, so notification detection remains primary.
  if(Build.VERSION.SDK_INT>=35)try{
   val wm2=getSystemService(WindowManager::class.java)
   wm2.addScreenRecordingCallback(mainExecutor){state->
    if(state==WindowManager.SCREEN_RECORDING_STATE_VISIBLE){
     if(Prefs(this).indRecording)
      IslandStore.setActivity(IslandState.Recording(0,
       startedAtMs=System.currentTimeMillis()))}
    else if(IslandStore.activity("recording")!=null)
     IslandStore.removeActivity("recording")}}
  catch(e:Exception){}
  // No backdrop blur: the shell is flat opaque black in every
  // presentation, so there is nothing to blur behind and no
  // blur listener to keep alive.
  // No accelerometer tilt listener: an always-on sensor for a
  // specular nudge is pure heat/battery. The glass rim uses a
  // fixed light direction.
  // Lockscreen Live Update follows the primary activity while
  // locked (timer starts/pauses, track changes, live progress);
  // postLockLive no-ops unlocked and dedupes identical signatures,
  // so media position ticks never repost.
  locked=getSystemService(KeyguardManager::class.java).isKeyguardLocked
  if(locked)launchLockPill()
  lifecycleScope.launch{IslandStore.primary.collect{postLockLive(it)}}
  // Foreground suppression + self-healing, one slow loop:
  //  - poll usage events (only meaningful with the grant; the
  //    query is a short in-memory window) so an activity whose
  //    app is on screen hides and returns on home/recents;
  //  - re-attach the overlay if the system removed the view
  //    and resync the lock flag -- a detached view or a latched
  //    locked=true was the island "randomly disappearing"
  //    until the app was opened again.
  lifecycleScope.launch{
   // Foreground suppression, arbitrated: accessibility window
   // events are authoritative while connected (they write
   // through IslandStore's arbiter directly); this loop is
   // only the usage-stats fallback/heal, queries run off the
   // main thread, and a reseed can never clear a known latch
   // on an empty fold. The old loop overwrote the instant
   // accessibility value with a stale latch every 350ms on
   // the main thread -- that fight was the island jumping on
   // every app switch, and the queries stole morph frames.
   var fg=Foreground.Snapshot(null)
   var since=System.currentTimeMillis()-Foreground.SEED_LOOKBACK_MS
   var lastReseedMs=0L
   while(true){
    delay(if(IsleAccessibilityService.connected)4000 else 1500)
    val now=System.currentTimeMillis()
    if(locked){
     fg=Foreground.Snapshot(null)
     IslandStore.setForegroundPkg(null,
      ForegroundArbiter.Source.LOCK)
     foregroundReseedDue=true}
    else if(!IsleAccessibilityService.connected){
     val reseedDue=foregroundReseedDue||
      Foreground.needsReseed(fg,now)||now-lastReseedMs>60_000L
     fg=withContext(Dispatchers.IO){
      if(reseedDue){
       foregroundReseedDue=false;lastReseedMs=now
       val lookback=if(Foreground.needsReseed(fg,now))
        Foreground.RESEED_LOOKBACK_MS
        else Foreground.SEED_LOOKBACK_MS
       ForegroundArbiter.heal(fg,
        Foreground.reseed(this@IslandService,lookback))}
      else ForegroundArbiter.heal(fg,
       Foreground.poll(this@IslandService,fg,since))}
     IslandStore.setForegroundPkg(
      fg.pkg?.takeIf{it!=packageName},
      ForegroundArbiter.Source.USAGE)}
    since=System.currentTimeMillis()-2_000
    // Rotation watchdog: onConfigurationChanged is not
    // guaranteed for a service overlay; without this the
    // landscape island stayed at portrait metrics/anchor.
    @Suppress("DEPRECATION") val rot=try{
      getSystemService(WindowManager::class.java)
       .defaultDisplay.rotation}catch(e:Exception){0}
    if(rot!=lastRotation){lastRotation=rot
     updateCutout();configTick++
     if(attached)rebuildHosting()}
    if(view?.parent==null)ensureOverlay()
    val kg=getSystemService(KeyguardManager::class.java).isKeyguardLocked
    if(!kg&&locked)handback()}}
  media=MediaRepo(this).also{it.start()}
  updateCutout();showOverlay();showHello()
  lifecycleRegistry.currentState=Lifecycle.State.STARTED}
 override fun onConfigurationChanged(c:android.content.res.Configuration){
  super.onConfigurationChanged(c);updateCutout();configTick++
  // Rotation: attached overlay keeps portrait metrics/anchor
  // until rebuilt; landscape modes rendered at portrait spot.
  if(attached)rebuildHosting()
 }
 /** Refresh cutout geometry. A probe that finds nothing (service
  * context insets can lag a rotation) must not overwrite a good
  * path-derived centre with the status-bar fallback, or the
  * island jumps off the lens until the next good probe. */
 private fun updateCutout(){
  val info=CutoutProbe.probe(this)
  if(info.type!=CutoutType.NONE||CutoutStore.info.value==null)
   CutoutStore.info.value=info}
 /** Unlock handback, the one place lock->overlay returns:
  * clear the lock flag (the overlay composition stayed alive
  * behind the keyguard, so clearing the flag and the
  * not-touchable bit is the whole reveal -- no recomposition
  * from empty, no pop), cancel the lock Live Update, reset
  * the back dismissal, refresh stale media, and make sure the
  * overlay is attached. LockPillActivity finishes itself on
  * unlock; this
  * runs from USER_PRESENT, SCREEN_ON-unlocked, onStartCommand
  * resync, and the activity's own unlock notice, so a missed
  * broadcast cannot strand either surface. Idempotent. */
 private fun handback(){
  val wasLocked=locked
  locked=false;IslandStore.lockPillDismissed=false
  if(wasLocked&&!com.gentastic.isle.data.BiometricSession.finished()){
   // No biometric scan was seen (PIN/pattern, or a modality
   // Android never reported): padlock shackle opens in
   // place, then pill collapses away. Never fake a face or
   // fingerprint success we did not detect.
   val open=IslandState.Locked(open=true)
   IslandStore.showTransient(open)
   Handler(Looper.getMainLooper()).postDelayed(
    {IslandStore.dismissTransient(open)},700)}
  // Whatever was foreground before locking is stale now:
  // reseed the suppression latch from a long lookback.
  foregroundReseedDue=true
  cancelLockLive();applyTouchFlags();media?.refresh();ensureOverlay()}
 /** Put the transparent pill activity over the keyguard, only
  * when a live activity exists (LockPillPolicy): idle and
  * transient alerts leave the normal lockscreen completely
  * alone, with no activity launched over it at all.
  * singleInstance: re-launching just brings the existing pill
  * forward, never stacks copies. Guarded on the overlay grant
  * (that grant IS the background-launch exemption; without it
  * the island is off anyway) and the master toggle.
  * Persistence guards:
  *  - keyguard is re-checked at launch time, not just our flag:
  *    a stale locked=true must never launch the pill over an
  *    unlocked app the user just opened;
  *  - a back dismissal suppresses relaunch for the rest of
  *    this lock session (plain lockscreen, no pill, and the
  *    lock Live Update is cancelled with it). */
 private fun launchLockPill(){
  // At the accessibility layer the island window itself
  // draws over the keyguard as the compact pill; launching
  // the pill activity too would double it.
  if(IsleAccessibilityService.connected)return
  if(IslandStore.lockPillDismissed)return
  if(!getSystemService(KeyguardManager::class.java).isKeyguardLocked){
   if(locked)handback();return}
  locked=true
  if(!LockPillPolicy.shouldShow(true,false,
   IslandStore.primary.value))return
  if(!Prefs(this).enabled||
   !android.provider.Settings.canDrawOverlays(this))return
  try{startActivity(Intent(this,LockPillActivity::class.java)
   .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
    Intent.FLAG_ACTIVITY_NO_ANIMATION))}
  catch(e:Exception){}}
 private fun cancelLockLive(){
  lastLockSig=null
  try{getSystemService(NotificationManager::class.java).cancel(2)}
  catch(e:Exception){}}
 /** The lockscreen controls. The pill itself is
  * LockPillActivity (overlay windows cannot draw over the
  * keyguard); while locked the primary live activity is ALSO
  * posted as ONE promoted Live Update (Android 16): status-bar
  * chip + Samsung Now Bar on lockscreen/AOD, prominent
  * lockscreen card elsewhere. Eligibility (Google): ongoing,
  * title, standard/
  * BigText style, no RemoteViews, not colorized/group-summary,
  * channel above IMPORTANCE_MIN, POST_PROMOTED_NOTIFICATIONS in
  * the manifest, promotion requested via the extras key (androidx
  * core 1.15 has no setRequestPromotedOngoing; the string extra is
  * the documented compileSdk-36 route). Pre-Android-16 it degrades
  * to a silent ongoing lockscreen notification. Calls are skipped:
  * the dialer already owns the lockscreen. Idle/alerts/peeks post
  * nothing -- iPhone idle is just the black cutout too. */
 private fun postLockLive(primary:IslandState?){
  if(!locked){if(lastLockSig!=null)cancelLockLive();return}
  // Dismissed for this lock session: the plain lockscreen
  // stays plain. Reposting on the next track or timer change
  // would bring the controls surface back over it.
  if(IslandStore.lockPillDismissed){cancelLockLive();return}
  // Floored seconds, matching the system chronometer and the
  // pill countdown (TimerDisplay); a ceiling here ran the chip
  // a second behind the clock app.
  fun fmt(ms:Long):String=TimerDisplay.format(ms)
  val b=NotificationCompat.Builder(this,"isle-lock-live")
   .setSmallIcon(R.drawable.ic_isle_pill)
   .setOngoing(true).setSilent(true).setOnlyAlertOnce(true)
   .setPriority(NotificationCompat.PRIORITY_LOW)
   .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
   .setShowWhen(false).setColorized(false).setAutoCancel(false)
  // Full-screen intent = the canonical keyguard route: while
  // locked/screen-off the system launches the pill activity
  // over the lockscreen. Second route beside the direct
  // SYSTEM_ALERT_WINDOW-exempt launch; if full-screen-intent
  // access was never granted it is simply ignored. OMITTED
  // after a back-swipe dismissal: reposting this notification
  // (track change, timer update) must not relaunch the pill
  // over the normal lockscreen the user asked for.
  if(!IslandStore.lockPillDismissed&&
   !IsleAccessibilityService.connected)
   b.setFullScreenIntent(PendingIntent.getActivity(this,8,
    Intent(this,LockPillActivity::class.java)
     .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
      Intent.FLAG_ACTIVITY_NO_ANIMATION),
    PendingIntent.FLAG_IMMUTABLE or
     PendingIntent.FLAG_UPDATE_CURRENT),true)
  var sig:String?=null;var short=""
  fun openApp(pkg:String,fallback:PendingIntent?=null){
   val i=if(pkg.isNotBlank())
    packageManager.getLaunchIntentForPackage(pkg) else null
   b.setContentIntent(fallback?:PendingIntent.getActivity(this,7,
    i?:Intent(this,MainActivity::class.java),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))}
  when(primary){
   is IslandState.Timer->{
    // endsAtMs=0 = end unknowable (Samsung Clock bare extras).
    // remain then reads hugely negative and the old code
    // cancelled the Live Update outright -- Gen's lockscreen
    // showed Samsung's media Now Bar and no timer surface at
    // all. Unknown end still posts: title/status/actions,
    // short text "Timer", just no chronometer.
    val knownEnd=primary.endsAtMs>0
    val remain=when{
     primary.paused->primary.remainingMs
     knownEnd->primary.endsAtMs-System.currentTimeMillis()
     else->0L}
    if(!primary.paused&&knownEnd&&remain<=0){cancelLockLive();return}
    sig="timer|${primary.label}|${primary.paused}|"+
     (if(primary.paused)"${primary.remainingMs/1000}"
      else "${primary.endsAtMs}")
    // remain>0 only: paused-with-unknown-remaining formatted
    // fmt(0)="0:00" on the chip/Now Bar -- a fabricated end.
    short=if(remain>0)fmt(remain) else "Timer"
    b.setContentTitle(primary.label.ifBlank{"Timer"})
     .setContentText(if(primary.paused)"Paused" else "Timer running")
     .setCategory(NotificationCompat.CATEGORY_STATUS)
     .setStyle(NotificationCompat.BigTextStyle()
      .bigText(if(primary.paused)"Paused" else "Timer running"))
    if(!primary.paused&&knownEnd)
     b.setWhen(primary.endsAtMs).setShowWhen(true)
      .setUsesChronometer(true).setChronometerCountDown(true)
    primary.pauseAction?.let{b.addAction(
     android.R.drawable.ic_media_pause,"Pause",it)}
    primary.cancelAction?.let{b.addAction(
     android.R.drawable.ic_menu_close_clear_cancel,"Cancel",it)}
    openApp(primary.pkg,primary.openIntent)}
   is IslandState.Media->{
    if(primary.title.isBlank()){cancelLockLive();return}
    sig="media|${primary.title}|${primary.artist}|${primary.playing}"
    short=if(primary.playing)"Playing" else "Paused"
    b.setContentTitle(primary.title)
     .setContentText(primary.artist.ifBlank{
      if(primary.playing)"Playing" else "Paused"})
     .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
     .setStyle(NotificationCompat.BigTextStyle()
      .bigText(primary.artist))
    primary.art?.let{b.setLargeIcon(it)}
    openApp(primary.pkg)}
   is IslandState.Live->{
    if(primary.title.isBlank()){cancelLockLive();return}
    sig="live|${primary.title}|${primary.text}|${primary.progress}|"+
     "${primary.etaText}|${primary.routeProgress}"
    // Chip text: navigation ETA/distance, never route percent
    // ("1%" at trip start) and never a truncated "Arriv…"
    // (text.take(7) did exactly that). Generic progress only
    // when it IS the activity's progress (download/delivery).
    short=when{
     primary.etaText.isNotBlank()->primary.etaText
     primary.distanceText.isNotBlank()->primary.distanceText
     primary.progress in 1..100->"${primary.progress}%"
     else->primary.text}
    val detail=primary.etaLabel.ifBlank{primary.text}
    b.setContentTitle(primary.headingText.ifBlank{primary.title})
     .setContentText(detail)
     .setCategory(NotificationCompat.CATEGORY_STATUS)
     .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
    val bar=if(primary.routeProgress>=0)primary.routeProgress
     else primary.progress
    if(bar in 0..100)b.setProgress(100,bar,false)
    openApp(primary.pkg,primary.openIntent)}
   else->{cancelLockLive();return}}
  if(sig==lastLockSig)return
  lastLockSig=sig
  // A new live activity while locked (timer started from the
  // watch, track changed): make sure the pill activity is up
  // even if the system reaped it while the screen was off.
  // Sig-gated, so media position ticks never relaunch it.
  launchLockPill()
  b.addExtras(Bundle().apply{
   putBoolean("android.requestPromotedOngoing",true)
   if(short.isNotBlank())
    putCharSequence("android.shortCriticalText",short)})
  try{getSystemService(NotificationManager::class.java)
   .notify(2,b.build())}
  catch(e:Exception){}}
 /** Per-indicator preference gate, by kind with a label
  * fallback for alerts that carry no kind. Mirrors the
  * renderer's own gate so window, gate rect and shell
  * agree on size for a switched-off indicator. */
 private fun alertAllowed(a:IslandState.Alert,prefs:Prefs):Boolean{
  val l=a.label.lowercase()
  return when{
   a.kind=="bluetooth"||l.contains("bluetooth")->prefs.indBluetooth
   a.kind=="wifi"||l.contains("wi-fi")||l.contains("wifi")->
    prefs.indWifi
   a.kind=="airplane"||l.contains("airplane")||
    l.contains("flight")->prefs.indAirplane
   a.kind=="dnd"||l.contains("disturb")->prefs.indDnd
   a.kind=="battery"||a.kind=="charging"||
    l.contains("charging")||l.contains("battery")->prefs.indBattery
   a.kind=="silent"||l.contains("silent")||
    l.contains("vibrate")||l.contains("ring")->prefs.indSilent
   else->true}}
 private fun presetDp(s:IslandState,expanded:Boolean,minimal:Boolean,prefs:Prefs,
  holeW:Float,holeH:Float,scaleX:Float,scaleY:Float,maxW:Float,
  privacy:Boolean):Pair<Float,Float>{
  // EVEN SIZES, matching IslandPill exactly via IslandGeom: one
  // compact size for every activity, minimal = exact idle size
  // (activity detaches into the bubble, room below), every
  // expanded/banner card 371 wide. Idle/compact sizes are the
  // cutout plus padding, widened when a privacy dot needs room
  // inside the idle shell.
  val (idleW,idleH)=IslandGeom.idleSizeDp(prefs.idleMode,holeW,holeH,
   scaleX,scaleY,prefs.calibShape,privacy)
  val compactW=IslandGeom.compactWidthDp(holeW,scaleX,
   maxW+32f,IslandGeom.exclusionGuardDp(holeW,holeH,
    prefs.exclScale,prefs.exclPad))*prefs.compactScale
  val compactH=IslandGeom.pillHeightDp(holeH,scaleY)
  // Explicit Pair(...) throughout, same as IslandPill.sizeFor:
  // `371f to if/when{...}` does not parse (a control-structure
  // expression cannot be the right operand of an infix call).
  val (w,h)=when(s){
   is IslandState.Idle->Pair(idleW,idleH)
   is IslandState.Media->when{
    expanded->Pair(maxW,IslandGeom.mediaExpandedHeightDp(prefs.lyrics&&IslandStore.lyricVisible.value))
    minimal->Pair(maxOf(idleW,86f),compactH)
    else->Pair(compactW,compactH)}
   is IslandState.Timer->when{
    expanded->Pair(maxW,88f)
    minimal->Pair(maxOf(idleW,86f),compactH)
    else->Pair(compactW,compactH)}
   is IslandState.Live->when{
    // Maps compact is arrow-only and narrower; expanded is a
    // banner capsule. Mirroring the renderer exactly keeps
    // the gate rect and window on the visual shell.
    !expanded&&(s.headingText.isNotBlank()||
     s.etaText.isNotBlank()||s.routeProgress>=0||
     s.pkg.contains("maps",true)||s.pkg.contains("waze",true))->
     Pair(IslandGeom.mapsCompactWidthDp(idleW),compactH)
    !expanded->Pair(compactW,compactH)
    s.headingText.isNotBlank()||s.etaText.isNotBlank()||
     s.routeProgress>=0->Pair(maxW,152f)
    s.subText.equals("Stopwatch",true)&&s.startedAtMs>0->
     Pair(maxW,88f)
    s.progress>=0->Pair(maxW,124f)
    s.text.isBlank()->Pair(maxW,92f)
    else->Pair(maxW,112f)}
   is IslandState.Call->when{
    s.incoming->Pair(maxW,112f)
    expanded->Pair(maxW,88f)
    else->Pair(maxOf(compactW,184f),compactH)}
   is IslandState.Hello->Pair(minOf(288f,maxW),96f)
   is IslandState.Ringing->Pair(maxW,112f)
   is IslandState.Peek->Pair(maxW,when{
    !expanded->84f
    s.actions.isNotEmpty()->140f
    s.text.isBlank()->96f
    else->116f})
   // Charging compact peek 320 wide, flashlight expands to
   // its strength card, other indicators are banners. An
   // indicator the user switched off renders at idle size
   // in the pill, so the window and gate do the same --
   // otherwise the transparent window would eat taps at
   // banner size around an idle shell.
   is IslandState.Alert->when{
    !alertAllowed(s,prefs)->Pair(idleW,idleH)
    !(s.kind.equals("flashlight",true)||
     s.label.contains("flashlight",true))->Pair(
      IslandGeom.systemPillWidthDp(
       if(s.label=="Ring")"ring" else "silent",maxW+24f),compactH)
    // Match IslandPill.isFlash exactly (kind OR label), or a
    // label-only flashlight gets a banner-height window
    // around a tall torch card and clips it.
    (s.kind.equals("flashlight",true)||
     s.label.contains("flashlight",true))&&expanded->
     Pair(minOf(maxW*0.48f,164f),188f)
    s.kind.equals("flashlight",true)||
     s.label.contains("flashlight",true)->
     Pair(maxOf(idleW+52f,108f),compactH)
    else->Pair(IslandGeom.systemPillWidthDp("silent",maxW+24f),
     compactH)}
   is IslandState.Recording->if(expanded)Pair(maxW,84f)
    else Pair(compactW,compactH)
   is IslandState.Locked->Pair(maxOf(idleW,126f),compactH)
   is IslandState.Biometric->Pair(172f,172f)
   is IslandState.TimerPicker->Pair(maxW,140f)
   else->Pair(idleW,idleH)}
  return minOf(w,maxW) to h}
 /** Gate before child dispatch. The reflective internal-insets
  * region used previously is unreachable at targetSdk 35: the
  * mode setter succeeds, the region field is hidden-API blocked,
  * and the window was left with an empty touchable region. */
 private inner class GatedComposeView(ctx:Context):android.widget.FrameLayout(ctx){
  val compose=ComposeView(ctx)
  init{addView(compose,LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.MATCH_PARENT))}
  fun setContent(content:@androidx.compose.runtime.Composable ()->Unit)=compose.setContent(content)
  fun disposeComposition()=compose.disposeComposition()
  private var downAtMs=0L;private var downX=0f;private var downY=0f
  override fun dispatchTouchEvent(ev:MotionEvent):Boolean{
   when(ev.actionMasked){
    MotionEvent.ACTION_OUTSIDE->{IslandStore.collapseExpanded();return true}
    MotionEvent.ACTION_DOWN->{
     val x=ev.x.toInt();val y=ev.y.toInt()
     gestureOnIsland=touchOnIsland(x,y);gestureTracked=true
     downAtMs=ev.eventTime;downX=ev.x;downY=ev.y
     if(!gestureOnIsland){IslandStore.collapseExpanded();return false}}
    MotionEvent.ACTION_MOVE->if(gestureTracked&&!gestureOnIsland)return false}
   val handled=super.dispatchTouchEvent(ev)
   if(ev.actionMasked==MotionEvent.ACTION_UP||
    ev.actionMasked==MotionEvent.ACTION_CANCEL){
    if(ev.actionMasked==MotionEvent.ACTION_UP&&gestureOnIsland&&
     !locked&&ev.eventTime-downAtMs<300){
     val driftPx=16*resources.displayMetrics.density
     val timer=IslandStore.state.value as? IslandState.Timer
     if(timer!=null&&kotlin.math.abs(ev.x-downX)<driftPx&&
      kotlin.math.abs(ev.y-downY)<driftPx&&
      TimerTapPolicy.shouldOpenClockFallback(
       compact=!IslandStore.expanded.value&&!IslandStore.minimal.value,
       hasOpenIntent=timer.openIntent!=null,
       packageLaunchable=timer.pkg.isNotBlank()&&
        packageManager.getLaunchIntentForPackage(timer.pkg)!=null))
      DeviceActions.openClock(this@IslandService)}
    gestureTracked=false;gestureOnIsland=false}
   return handled||gestureOnIsland}}
 private fun showOverlay(){
  val wm=hostWm()
  // Re-attach path (permission granted late / detached under
  // keyguard): reuse the existing ComposeView + params instead of
  // creating a fresh composition every time and leaking the old.
  val existing=view;val existingParams=overlayParams
  if(existing!=null&&existingParams!=null){
   if(existing.parent==null&&canHost())
    try{wm.addView(existing,existingParams);attached=true}
    catch(e:Exception){attached=false}
   return}
  val density=resources.displayMetrics.density
  // Full display width from the window manager, the same source
  // the cutout probe measures against. Display metrics from a
  // service context can report a narrower app area, which put
  // the computed centre off the lens centre.
  val displayWidthPx=wm.maximumWindowMetrics.bounds.width()
  // First frame already centre-anchored (even width, x from the
  // centre), never a small square at the top-left corner that
  // the first tier computation then jumps to the middle.
  val initialFrame=IslandWindowGeometry.frame(
   displayWidthPx/2f,0,(48*density).roundToInt(),
   (48*density).roundToInt())
  val params=WindowManager.LayoutParams(
   initialFrame.width,initialFrame.height,
   // Accessibility layer when that service is connected
   // (above status bar, shade, keyguard), application
   // overlay otherwise (below shade and keyguard).
   windowType(),
   // Not-touchable until the first tier computes its flags: a
   // fresh island must never eat a status-bar tap, and while
   // locked it stays not-touchable behind the keyguard.
   overlayFlags(false) or
    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
   PixelFormat.TRANSLUCENT).apply{
    gravity=Gravity.TOP or Gravity.LEFT
    x=initialFrame.x;y=initialFrame.y;alpha=1f;dimAmount=0f
    setBlurBehindRadius(0);windowAnimations=0
    // Always lay out into the cutout area: the shell sits on
    // the lens, inside what would otherwise be letterboxed.
    // Staying attached, unfocused and free of dim and blur
    // behind keeps shade behaviour consistent at either
    // hosting layer (see class header).
    if(Build.VERSION.SDK_INT>=30)layoutInDisplayCutoutMode=
     WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS}
  overlayParams=params
  view=GatedComposeView(hostContext()).apply{
   setViewTreeLifecycleOwner(this@IslandService)
   setViewTreeViewModelStoreOwner(this@IslandService)
   setViewTreeSavedStateRegistryOwner(this@IslandService)
   setContent{
    // The composition stays alive while locked and not
    // touchable. At the application layer it sits behind
    // the keyguard and is revealed on unlock with no
    // recomposition from empty and no pop; at the
    // accessibility layer it draws over the keyguard, so
    // what it renders while locked is gated below to the
    // compact live activity only -- no transient banners,
    // no expanded cards, and nothing after a dismissal.
    // The same attached, unfocused window is what sits
    // below the shade at the application layer (visible
    // through a translucent scrim, present the instant the
    // shade closes) and above it at the accessibility
    // layer; it is never detached for the shade.
    @Suppress("UNUSED_EXPRESSION") configTick
    val densityNow=resources.displayMetrics.density
    // Real display size: maximumWindowMetrics in a service
    // context kept portrait bounds after rotation, pinning
    // the landscape island at the portrait centre (left-cut).
    val displayWidthPxNow=try{
     val pt=android.graphics.Point()
     @Suppress("DEPRECATION") display?.getRealSize(pt)
     if(pt.x>0)try{@Suppress("DEPRECATION")
      val r=getSystemService(WindowManager::class.java)
       .defaultDisplay.rotation
     if(r==1||r==3)maxOf(pt.x,pt.y)
     else minOf(pt.x,pt.y)}catch(e:Exception){pt.x} else getSystemService(WindowManager::class.java)
      .maximumWindowMetrics.bounds.width()
    }catch(e:Exception){getSystemService(WindowManager::class.java)
      .maximumWindowMetrics.bounds.width()}
    val screenWDp=displayWidthPxNow/densityNow
    val maxW=IslandGeom.expandedWidthDp(screenWDp)*Prefs(this@IslandService).expandedScale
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
       k=="opening"||k.startsWith("ind")||
       k=="hairline"||k.startsWith("excl")||k=="animSpeed"||k=="lyrics"||k=="swallowOutsideTap"||k=="landscapeAtCamera")prefTick++}
     onDispose{prefs.unlisten(l)}}
    @Suppress("UNUSED_EXPRESSION") prefTick
    IslandStore.recentFocusEnabled=prefs.recentFocus
    IslandStore.setPriorityOrder(prefs.priorityOrder)
    val key=prefs.modeKey(cut?.let{"_${it.displayId}_${it.rotation}"}?: "")
    val landscape=cut?.rotation==1||cut?.rotation==3
    val fixedLandscape=landscape&&prefs.landscapeAtCamera
    val anchor=if(fixedLandscape)(cut?.anchorOffsetFromCenterDp?:0f)+prefs.calibX(key)
     else if(landscape)prefs.calibX(key).coerceIn(-400f,400f)
     else (cut?.anchorOffsetFromCenterDp?:0f)+prefs.calibX(key)
    val centerY=if(fixedLandscape)(cut?.centerYDp?:18f)+prefs.calibY(key)
     else if(landscape)18f+prefs.calibY(key)
     else (cut?.centerYDp?:18f)+prefs.calibY(key)
    val holeW=cut?.widthDp?:18f;val holeH=cut?.heightDp?:18f
    val scaleX=prefs.calibScaleX(key);val scaleY=prefs.calibScaleY(key)
    val secondary by IslandStore.secondary.collectAsState()
    val primary by IslandStore.primary.collectAsState()
    // Locked rendering is compact-live-only (see setContent
    // header): transients wait for unlock, a dismissal
    // leaves the plain lockscreen, expanded/minimal are
    // forced off. Unlocked, the store state renders as-is.
    val stackShown by IslandStore.stackShown.collectAsState()
    val allActs by IslandStore.allActivities.collectAsState()
    val shownState=if(!locked)s else when{
     IslandStore.lockPillDismissed->IslandState.Idle
     // Charging alert animates on lockscreen; otherwise show
     // recording or the padlock. Live activities stay in Now
     // Bar / cards below, not crammed here.
     (s as? IslandState.Alert)?.label=="Charging"->s
     s is IslandState.Biometric->s
     expanded&&primary!=null&&primary !is IslandState.Idle->primary as IslandState
     primary is IslandState.Recording->primary as IslandState
     else->IslandState.Locked(open=false)}
    val privacy by IslandStore.privacy.collectAsState()
    val privacyActive=privacy.camera||privacy.mic||privacy.location
    // Fixed window per presentation tier, computed from the same
    // preset the pill springs to. Effective expanded/minimal mirror
    // IslandPill's shownExpanded/shownMinimal exactly, so a stale
    // expanded flag on a non-expandable state can't inflate the
    // window. Secondary bubble room only beside a compact primary.
    // The stack exists only while two or more activities
    // remain; a task ending under it hands the window back
    // to the surviving presentation in the same frame, so
    // the shell is never clipped into a stack-sized box.
    val stackActive=stackShown&&allActs.size>=2
    val effExpanded=stackActive||(expanded&&
     (shownState is IslandState.Media||
     shownState is IslandState.Peek||shownState is IslandState.Timer||
     shownState is IslandState.Live||shownState is IslandState.Call||
     shownState is IslandState.Recording||shownState is IslandState.TimerPicker||
     shownState is IslandState.Ringing||
     (shownState as? IslandState.Alert)?.kind=="flashlight"))
    val effMinimal=!locked&&minimal&&!effExpanded&&
     (shownState is IslandState.Media||
      shownState is IslandState.Timer)
    val big=effExpanded||shownState is IslandState.TimerPicker||shownState is IslandState.Peek||shownState is IslandState.Biometric||
     shownState is IslandState.Hello||shownState is IslandState.Ringing||
     (shownState as? IslandState.Alert)?.let{
      it.label !in listOf("Charging","Silent","Vibrate","Ring","Do Not Disturb")&&
       alertAllowed(it,prefs)}==true||
     (shownState as? IslandState.Call)?.incoming==true
    val lyricVis=IslandStore.lyricVisible.collectAsState().value
    val (presetW,presetH0)=presetDp(shownState,effExpanded,
     effMinimal,prefs,holeW,holeH,scaleX,scaleY,maxW,privacyActive)
    val presetH=if(stackActive)
     IslandGeom.stackHeightDp(allActs.size) else presetH0
    val presetW2=if(stackActive)maxW
     else if(privacyActive&&!effExpanded&&!effMinimal&&secondary==null)
      presetW+IslandGeom.PRIVACY_WIDEN_DP else presetW
    // Right-side extras beside the shell: detached bubble
    // (secondary activity, or the primary itself shrunk to
    // minimal), then the privacy circle outside a compact
    // activity. Room is reserved symmetrically (IslandGeom) so
    // the shell centre stays on the cutout; the left half of
    // the extra width is touch pad.
    val bubbleKind=if(locked||fixedLandscape)null
     else if(effMinimal)shownState
     else secondary?.takeIf{
      (shownState as? IslandState.Alert)?.label!="Charging"}
    val bubbleW=if(bubbleKind!=null&&!big)
     IslandGeom.bubbleWidthDp(bubbleKind is IslandState.Timer,scaleX,holeH,scaleY)
     else null
    val privacyOutside=false
    val rightExtra=IslandGeom.rightExtraDp(bubbleW,privacyOutside)
    // Window = shell preset + touch pad + symmetric room for
    // right-side extras. Anything outside the window falls
    // through to the app below while collapsed.
    // FIXED window LEFT edge at every tier (expanded left),
    // width hugs the tier so shade/app touches outside the
    // shell pass through. Shell centre is pinned from the
    // left edge in the pill, so window resize lag (new root
    // in old surface or reverse) cannot move the centre --
    // tier-varying x was the horizontal-shift root.
    val targetW=((maxW/2f+presetW2/2f+rightExtra+2f*IslandGeom.TOUCH_PAD_X_DP+18f)*densityNow)
     .roundToInt()
    val targetH=(IslandGeom.windowHeightDp(presetH)*densityNow)
     .roundToInt()
    // Shell centre must sit on the cutout centre: shell top is
    // TOUCH_TOP_DP below the window top and the compact shell
    // is pillHeight tall, so y = centreY - top - pillHeight/2.
    // Negative y is legal with the no-limits flag; do not clamp
    // it above the lens (calibration needs beyond-top range).
    val pillH=IslandGeom.pillHeightDp(holeH,scaleY)
    val shellTopDp=centerY-pillH/2f
    val targetY=((shellTopDp-IslandGeom.TOUCH_TOP_DP)*densityNow)
     .roundToInt()
    // One rounded centre for every tier, from the full display
    // width plus the cutout anchor. The frame derives x from
    // that centre and an even width, so the centre is exact
    // and identical whether the window is idle-sized or
    // near-full-width, with no gravity clamping.
    val centreXPx=displayWidthPxNow/2f+anchor*densityNow
    // Asymmetric window: shell centre sits left of window
    // centre by half the extras room. Frame x derives from
    // the SHELL centre, so the shell stays pinned to the lens
    // at every tier and the dead pad on the left is gone.
    val centreOffsetDp=0f
    val fixedCentrePx=((IslandGeom.TOUCH_PAD_X_DP+maxW/2f)*densityNow)
     .roundToInt()
    val centreOffsetPx=fixedCentrePx
    fun frameFor(wPx:Int,hPx:Int):IslandWindowGeometry.Frame{
     val w=IslandWindowGeometry.evenWidth(wPx)
     // Never clamp x to the screen: clamping shifts the shell
     // centre off the lens for wide tiers (horizontal drift).
     // FLAG_LAYOUT_NO_LIMITS allows the negative x.
     val x=centreXPx.roundToInt()-fixedCentrePx
     return IslandWindowGeometry.Frame(x,targetY,w,hPx)}
    val targetFrame=frameFor(targetW,targetH)
    // Grow immediately, shrink after settle (same centre).
    val immediateFrame=frameFor(
     maxOf(lastAppliedFrame?.width?:0,targetW),
     maxOf(lastAppliedFrame?.height?:0,targetH))
    // Expanded is touch-modal so an outside tap collapses
    // without clicking through; every other tier, idle
    // included, is shell-gated with outside pass-through, so
    // holding the blank island can still wiggle. Locked is
    // not touchable at all (overlayFlags).
    val frameFlags=overlayFlags(effExpanded)
    val shellWpx=(presetW2*densityNow).roundToInt()
    val shellHpx=(presetH*densityNow).roundToInt()
    val pillHpx=(pillH*densityNow).roundToInt()
    val bubbleWpx=bubbleW?.let{(it*densityNow).roundToInt()}
    // Growth and flag changes land in the same frame the shell
    // spring retargets, before layout and draw. The previous
    // post-composition effect ran after that frame: opening a
    // presentation sprang the shell clipped inside the old
    // narrow window and then unclipped it sideways when the
    // window caught up, and closing clipped the same way.
    SideEffect{
     expandedModal=effExpanded
     applyWindowFrame(immediateFrame,frameFlags,
      shellWpx,shellHpx,pillHpx,bubbleWpx,privacyOutside,
      densityNow,centreOffsetPx)}
    // Shrink only after the closing morph settles, as one
    // atomic frame with the same centre. A new tier during
    // the delay cancels the pending shrink by effect restart,
    // and the window is never removed and re-added.
    LaunchedEffect(targetFrame,frameFlags,shellWpx,shellHpx,
     pillHpx,bubbleWpx,privacyOutside,densityNow){
     if(IslandWindowGeometry.needsShrink(
       immediateFrame,targetFrame)){
      delay(720)
      applyWindowFrame(targetFrame,frameFlags,
       shellWpx,shellHpx,pillHpx,bubbleWpx,privacyOutside,
       densityNow,centreOffsetPx)}}
    Box(Modifier.fillMaxSize(),contentAlignment=Alignment.TopCenter){
     IslandPill(shownState,prefs.idleMode,holeW,holeH,scaleX,scaleY,maxW,prefs.calibShape,
      anchor,centerY,screenWDp,centreOffsetDp=centreOffsetDp,landscapeFixed=fixedLandscape)}
    LaunchedEffect(s){if(s is IslandState.Idle)media?.refresh()}}}
  if(canHost())
   try{wm.addView(view,params);attached=true}catch(e:Exception){attached=false}}
 /** Hosting layer changed (accessibility service connected
  * or disconnected): tear both windows down and rebuild at
  * the layer that now applies, status strip first, island
  * above it. Island state is in the shared store, so the
  * rebuild loses nothing but the composition. */
 private fun rebuildHosting(){
  view?.let{v->
   if(v.parent!=null)try{hostWm().removeView(v)}
    catch(e:Exception){}
   try{v.disposeComposition()}catch(e:Exception){}}
  view=null;overlayParams=null;attached=false
  lastAppliedFrame=null;lastAppliedFlags=null
  touchRects=null;touchUnion=null
  updateCutout()
  if(locked)launchLockPill()
  showOverlay()}
 /** Re-attach the overlay if it never attached (permission granted
  * after first start -- v0.5 silently stayed invisible) or detached
  * under the keyguard. Parent check catches system-removed views
  * where our flag still says attached. */
 private fun ensureOverlay(){
  if(view?.parent==null)attached=false
  if(!attached)showOverlay()}
 /** Start/restart greeting: blur-in from nothing, grow from
  * the camera, "hello" in the Isle font, blur out to normal.
  * Both first start and every restart run it. */
 private fun showHello(){
  if(locked)return
  IslandStore.shellPresence.value=1f
  IslandStore.showTransient(IslandState.Hello)
  Handler(Looper.getMainLooper()).postDelayed(
   {IslandStore.dismissTransient(IslandState.Hello)},2600)}
 /** Real restart (Settings > Restart Island): tear the overlay
  * window + composition down completely and rebuild it fresh.
  * The old button only called startForegroundService on the
  * already-running service, so onStartCommand hit ensureOverlay(),
  * saw the view attached, and did nothing visible -- a wedged
  * overlay (stale params/composition/state) stayed wedged and
  * Gen rightly reported "doesn't work". The service itself
  * stays up; the confirmation alert proves the new overlay
  * is alive. */
 private fun restartOverlay(){
  // Visible disappear first: dissolve the shell into the
  // cutout, THEN tear down and rebuild, then regrow with the
  // hello greeting. Instant removal read as a glitch.
  IslandStore.shellPresence.value=0f
  Handler(Looper.getMainLooper()).postDelayed({
   IslandStore.dismissTransient()
   IslandStore.expanded.value=false;IslandStore.minimal.value=false
   view?.let{try{hostWm().removeView(it)}catch(e:Exception){}
    try{it.disposeComposition()}catch(e:Exception){}}
   view=null;overlayParams=null;attached=false
   lastAppliedFrame=null;lastAppliedFlags=null
   touchRects=null;touchUnion=null
   updateCutout()
   media?.refresh();showOverlay()
   showHello()},520)}
 // Re-start (app launch / boot / listener connect):
 // recover the overlay and refresh media (sessions go stale while
 // the service sits idle/locked). ACTION_RESTART = full rebuild.
 override fun onStartCommand(i:Intent?,flags:Int,startId:Int):Int{
  if(!Prefs(this).enabled){stopSelf();return START_NOT_STICKY}
  // Back dismissal on the lockscreen: remember it for this
  // lock session and take the lock Live Update down with the
  // pill, revealing the plain lockscreen.
  if(i?.action==ACTION_LOCK_DISMISSED){
   IslandStore.lockPillDismissed=true;cancelLockLive()}
  // Re-sync the lock flag with reality (a missed USER_PRESENT /
  // SCREEN_ON must not leave the overlay gated or ungated).
  val kgLocked=getSystemService(KeyguardManager::class.java)
   .isKeyguardLocked
  if(kgLocked&&!locked){locked=true;launchLockPill()}
  else if(!kgLocked&&locked)handback()
  if(i?.action==ACTION_RESTART)restartOverlay()
  else if(i?.action==ACTION_HOSTING_CHANGED){
   // Accessibility layer gained or lost: rebuild both
   // windows at the layer that now applies. If the island
   // is locked and the layer was just lost, the lock pill
   // activity takes over again (rebuildHosting relaunches).
   rebuildHosting();media?.refresh()}
  else{ensureOverlay();media?.refresh()}
  return START_STICKY}
 override fun onDestroy(){running=false;attached=false;cancelLockLive();android.util.Log.i("IsleFrames",com.gentastic.isle.data.FrameStats.stop().toString())
  IslandStore.shellPresence.value=1f
  viewModelStore.clear()
  prefsListener?.let{try{Prefs(this).unlisten(it)}catch(e:Exception){}}
  prefsListener=null
  view?.let{try{hostWm().removeView(it)}catch(e:Exception){}}
  media?.stop();media=null
  torchCb?.let{try{getSystemService(CameraManager::class.java)
   .unregisterTorchCallback(it)}catch(e:Exception){}}
  try{unregisterReceiver(battery)}catch(e:Exception){}
  try{unregisterReceiver(systemEvents)}catch(e:Exception){};lifecycleRegistry.currentState=Lifecycle.State.DESTROYED
  super.onDestroy()}
 override fun onBind(i:Intent?)=null}
