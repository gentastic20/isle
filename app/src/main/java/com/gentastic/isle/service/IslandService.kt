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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
 private var view:ComposeView?=null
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
 private var statusView:ComposeView?=null
 private var statusParams:WindowManager.LayoutParams?=null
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
  bubbleWpx:Int?,privacyOutside:Boolean,density:Float){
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
   privacyOffsetPx,(2f*density).roundToInt())
  val prevRects=touchRects
  if(prevRects!=null&&prevRects!=rects){
   // Re-centre the previous shell rect in this frame: the
   // shell centre is the frame centre at every tier, so the
   // union is the morph's swept area.
   val dx=frame.width/2-(prevRects.shell.left+
    prevRects.shell.right)/2
   fun shift(r:TouchGate.RectPx)=TouchGate.RectPx(
    r.left+dx,r.top,r.right+dx,r.bottom)
   touchUnion=TouchGate.Rects(shift(prevRects.shell),
    prevRects.bubble?.let{shift(it)},
    prevRects.privacy?.let{shift(it)}).union(rects)
   touchUnionUntilMs=System.currentTimeMillis()+700L}
  val rectsChanged=touchRects!=rects
  touchRects=rects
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
     if(lastRinger!=-1&&mode!=lastRinger)flashIndicator(when(mode){
      AudioManager.RINGER_MODE_SILENT->
       IslandState.Alert("Silent","","",kind="silent")
      AudioManager.RINGER_MODE_VIBRATE->
       IslandState.Alert("Vibrate","","",kind="silent")
      else->IslandState.Alert("Ring","","",kind="silent")})
     lastRinger=mode}
    NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED->{
     val f=getSystemService(NotificationManager::class.java)
      .currentInterruptionFilter
     val on=if(f!=NotificationManager.INTERRUPTION_FILTER_ALL)1 else 0
     if(lastDnd!=-1&&on!=lastDnd)flashIndicator(
      IslandState.Alert("Do Not Disturb",
       if(on==1)"On" else "Off","",kind="dnd"))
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
       "Bluetooth connected","","",kind="bluetooth"))}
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
 /** "3/5" when the torch has strength levels, else blank. */
 private fun torchLevelText():String{
  val t=IslandStore.torch.value
  return if(t.maxLevel>1&&t.level>0)"${t.level}/${t.maxLevel}"
  else ""}
 override fun onCreate(){super.onCreate();running=true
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
    if(withBluetoothConnection)addAction(
     android.bluetooth.BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED)
    addAction(android.net.wifi.WifiManager.WIFI_STATE_CHANGED_ACTION)}
  // The bluetooth connection action is permission-gated on
  // newer platform versions; if registration refuses it,
  // register without it rather than lose every indicator.
  try{registerReceiver(systemEvents,systemFilter(true))}
  catch(e:Exception){
   try{registerReceiver(systemEvents,systemFilter(false))}
   catch(e2:Exception){}}
  // Status strip follows its preference live, and indicator
  // toggles repaint it without waiting for its poll tick.
  IslandStore.setPriorityOrder(Prefs(this).priorityOrder)
  prefsListener=Prefs(this).listen{k->
   if(k==null||k=="statusBar"||k.startsWith("ind"))
    Handler(Looper.getMainLooper()).post{applyStatusBar()}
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
   // Foreground latch (Foreground): poll a short overlapping
   // window, clear on pause, unknown means no suppression,
   // and reseed with a long lookback on start, after unlock,
   // when the latch ages past its TTL, and once a minute as
   // a self-heal for missed events. The old loop only ever
   // set the package, so one missed transition latched a
   // stale app and suppressed its activity indefinitely.
   var fg=Foreground.Snapshot(null)
   var since=System.currentTimeMillis()-Foreground.SEED_LOOKBACK_MS
   var lastReseedMs=0L
   while(true){
    delay(350)
    val now=System.currentTimeMillis()
    if(locked){
     // Nothing is "foreground" over the keyguard: a stale
     // Clock/Maps package would suppress the lock pill.
     fg=Foreground.Snapshot(null)
     IslandStore.setForegroundPkg(null)
     foregroundReseedDue=true}
    else{
     val reseedDue=foregroundReseedDue||
      Foreground.needsReseed(fg,now)||now-lastReseedMs>15_000L
     if(reseedDue){
      foregroundReseedDue=false;lastReseedMs=now
      val lookback=if(Foreground.needsReseed(fg,now))
       Foreground.RESEED_LOOKBACK_MS
       else Foreground.SEED_LOOKBACK_MS
      val seeded=Foreground.reseed(this@IslandService,lookback)
      // No access / query failure: unknown, no suppression.
      fg=seeded?:Foreground.Snapshot(null)}
     else{
      val polled=Foreground.poll(this@IslandService,fg,since)
      fg=polled?:Foreground.Snapshot(null)}
     // Our own surfaces must never count as foreground.
     IslandStore.setForegroundPkg(
      fg.pkg?.takeIf{it!=packageName})}
    since=System.currentTimeMillis()-2_000
    // Pre-attached in every state, locked included: at the
    // application layer the window sits behind the keyguard
    // and is revealed on unlock; at the accessibility layer
    // it draws over the keyguard as the compact pill. Either
    // way there is no attach or app-open needed.
    if(view?.parent==null)ensureOverlay()
    if(Prefs(this@IslandService).statusBar&&
     statusView?.parent==null)applyStatusBar()
    val kg=getSystemService(KeyguardManager::class.java).isKeyguardLocked
    if(!kg&&locked)handback()}}
  media=MediaRepo(this).also{it.start()}
  updateCutout();applyStatusBar();showOverlay()
  lifecycleRegistry.currentState=Lifecycle.State.STARTED}
 override fun onConfigurationChanged(c:android.content.res.Configuration){
  super.onConfigurationChanged(c);updateCutout();configTick++
  // Status strip spans the display: resize it with the new
  // width/height, island stays above it (no re-add needed
  // for a layout update, layer order is by add order).
  applyStatusBar()}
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
  if(wasLocked){
   // Padlock shackle opens in place, then pill collapses away
   // to the live activity / idle already underneath.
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
  val compactW=IslandGeom.compactWidthDp(holeW,scaleX)
  val compactH=IslandGeom.pillHeightDp(holeH,scaleY)
  // Explicit Pair(...) throughout, same as IslandPill.sizeFor:
  // `371f to if/when{...}` does not parse (a control-structure
  // expression cannot be the right operand of an infix call).
  val (w,h)=when(s){
   is IslandState.Idle->Pair(idleW,idleH)
   is IslandState.Media->when{
    expanded->Pair(maxW,196f)
    minimal->Pair(idleW,idleH)
    else->Pair(compactW,compactH)}
   is IslandState.Timer->when{
    expanded->Pair(maxW,100f)
    minimal->Pair(idleW,idleH)
    else->Pair(compactW,compactH)}
   is IslandState.Live->when{
    !expanded->Pair(compactW,compactH)
    // Navigation cards are shorter than progress cards;
    // mirroring the renderer exactly keeps the gate rect
    // and window on the visual shell.
    s.headingText.isNotBlank()||s.etaText.isNotBlank()||
     s.routeProgress>=0->Pair(maxW,128f)
    s.progress>=0->Pair(maxW,140f)
    s.text.isBlank()->Pair(maxW,96f)
    else->Pair(maxW,124f)}
   is IslandState.Call->
    if(s.incoming||expanded)Pair(maxW,108f)
    else Pair(compactW,compactH)
   is IslandState.Assistant->Pair(maxW,
    if(s.response.isNotBlank())200f else 150f)
   is IslandState.Peek->Pair(maxW,when{
    !expanded->84f
    s.actions.isNotEmpty()->176f
    s.text.isBlank()->116f
    else->140f})
   // Charging compact peek 320 wide, flashlight expands to
   // its strength card, other indicators are banners. An
   // indicator the user switched off renders at idle size
   // in the pill, so the window and gate do the same --
   // otherwise the transparent window would eat taps at
   // banner size around an idle shell.
   is IslandState.Alert->when{
    !alertAllowed(s,prefs)->Pair(idleW,idleH)
    s.label=="Charging"->Pair(320f,compactH)
    s.kind=="flashlight"&&expanded->Pair(maxW,156f)
    else->Pair(maxW,76f)}
   is IslandState.Recording->if(expanded)Pair(maxW,100f) else Pair(compactW,compactH)
   is IslandState.Locked->Pair(compactW,compactH)
   is IslandState.TimerPicker->Pair(maxW,140f)
   else->Pair(idleW,idleH)}
  return minOf(w,maxW) to h}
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
  view=ComposeView(hostContext()).apply{
   // Touchable region = the visual shell/bubble/privacy
   // rects only, via internal insets. Touches on the
   // transparent window pad then never reach this window at
   // all: they fall to the app below, and a shade pull
   // starting beside the pill reaches the shade even while
   // several activities are up (the pad used to eat it).
   // The shell rect's top strip is excluded too, so a pull
   // from the very top edge opens the shade even over the
   // pill; taps land on the pill body below it. If a device
   // ignores internal insets for overlay windows, the gate
   // listener below still keeps pad taps from acting.
   // Registered reflectively: the internal-insets types are
   // not in the SDK stubs this project compiles against.
   // Any failure leaves the gate listener below in charge.
   val insetsListener:Any?=try{
    val listenerClass=Class.forName(
     "android.view.ViewTreeObserver\$OnComputeInternalInsetsListener")
    java.lang.reflect.Proxy.newProxyInstance(
     listenerClass.classLoader,arrayOf(listenerClass))
    {_,method,args->
     if(method.name=="onComputeInternalInsets"&&
      !args.isNullOrEmpty()){
      val info=args[0]
      val rects=if(System.currentTimeMillis()<=touchUnionUntilMs)
       touchUnion?:touchRects else touchRects
      try{
       val setInsets=info.javaClass.getMethod(
        "setTouchableInsets",Int::class.javaPrimitiveType)
       if(rects==null)setInsets.invoke(info,0)
       else{
        val region=android.graphics.Region()
        val topInset=(8f*resources.displayMetrics.density)
         .roundToInt()
        fun add(r:TouchGate.RectPx,insetTop:Int){
         region.op(android.graphics.Rect(r.left,
          r.top+insetTop,r.right,r.bottom),
          android.graphics.Region.Op.UNION)}
        add(rects.shell,topInset)
        rects.bubble?.let{add(it,0)}
        rects.privacy?.let{add(it,0)}
        // TOUCHABLE_INSETS_REGION = 3.
        setInsets.invoke(info,3)
        val field=info.javaClass.getField("touchableRegion")
        (field.get(info) as android.graphics.Region).set(region)}
      }catch(e:Exception){}}
     null}
   }catch(e:Exception){null}
   if(insetsListener!=null)addOnAttachStateChangeListener(
    object:android.view.View.OnAttachStateChangeListener{
     override fun onViewAttachedToWindow(v:android.view.View){
      try{
       val cls=Class.forName(
        "android.view.ViewTreeObserver\$OnComputeInternalInsetsListener")
       val observer=v.viewTreeObserver
       observer.javaClass.getMethod(
        "removeOnComputeInternalInsetsListener",cls)
        .invoke(observer,insetsListener)
       observer.javaClass.getMethod(
        "addOnComputeInternalInsetsListener",cls)
        .invoke(observer,insetsListener)
      }catch(e:Exception){}}
     override fun onViewDetachedFromWindow(
      v:android.view.View){}})
   // Island taps only: gate every gesture by where it LANDS.
   // On shell/bubble -> Compose gesture grammar as before.
   // On transparent pad -> consumed here, never reaches the
   // pill (collapsed: ignored; expanded: outside-tap collapse
   // only). ACTION_OUTSIDE (touch beyond the window) collapses
   // expanded only; collapsed it has already passed through
   // to the app below via FLAG_NOT_TOUCH_MODAL.
   var downAtMs=0L;var downX=0f;var downY=0f
   setOnTouchListener{_,ev->
    when(ev.actionMasked){
     MotionEvent.ACTION_OUTSIDE->{
      IslandStore.collapseExpanded();true}
     MotionEvent.ACTION_DOWN->{
      val x=ev.x.toInt();val y=ev.y.toInt()
      // No empty-rect fallback: before the first frame
      // computes gate rects, nothing is island.
      val onIsland=touchOnIsland(x,y)
      gestureOnIsland=onIsland;gestureTracked=true
      downAtMs=ev.eventTime;downX=ev.x;downY=ev.y
      if(onIsland)false
      else{IslandStore.collapseExpanded();true}}
     MotionEvent.ACTION_MOVE->gestureTracked&&!gestureOnIsland
     MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL->{
      val consume=gestureTracked&&!gestureOnIsland
      // Compact timer tap opens the clock app, once. The pill
      // gesture opens the timer intent or package when it has
      // one; this fallback covers a timer with neither, whose
      // tap used to do nothing. Hold still expands (the pill
      // long-press), minimal tap still restores compact, and a
      // swipe is neither: duration and drift gate it to a tap.
      if(ev.actionMasked==MotionEvent.ACTION_UP&&gestureOnIsland&&
       !locked&&ev.eventTime-downAtMs<300){
       val driftPx=16*resources.displayMetrics.density
       val timer=IslandStore.state.value as? IslandState.Timer
       if(timer!=null&&
        kotlin.math.abs(ev.x-downX)<driftPx&&
        kotlin.math.abs(ev.y-downY)<driftPx&&
        TimerTapPolicy.shouldOpenClockFallback(
         compact=!IslandStore.expanded.value&&
          !IslandStore.minimal.value,
         hasOpenIntent=timer.openIntent!=null,
         packageLaunchable=timer.pkg.isNotBlank()&&
          packageManager.getLaunchIntentForPackage(timer.pkg)!=null))
        DeviceActions.openClock(this@IslandService)}
      gestureTracked=false;gestureOnIsland=false;consume}
     else->false}}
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
    val displayWidthPxNow=getSystemService(WindowManager::class.java)
     .maximumWindowMetrics.bounds.width()
    val screenWDp=displayWidthPxNow/densityNow
    val maxW=(screenWDp-32f).coerceAtLeast(240f)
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
       k=="glassBlur"||k=="opening"||k.startsWith("ind")||
       k=="hairline"||k=="statusBar"||k=="swallowOutsideTap")prefTick++}
     onDispose{prefs.unlisten(l)}}
    @Suppress("UNUSED_EXPRESSION") prefTick
    val key=cut?.let{"_${it.displayId}_${it.rotation}"}?: ""
    val landscape=cut?.rotation==1||cut?.rotation==3
    val anchor=if(landscape&&!prefs.landscapeAtCamera)prefs.calibX(key)
     else (cut?.anchorOffsetFromCenterDp?:0f)+prefs.calibX(key)
    val centerY=if(landscape&&!prefs.landscapeAtCamera)18f+prefs.calibY(key)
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
     // Lockscreen pill: recording first, else padlock. Live
     // activities stay in Now Bar / cards below, not crammed here.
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
    val effExpanded=(expanded||stackShown)&&
     (shownState is IslandState.Media||
     shownState is IslandState.Peek||shownState is IslandState.Timer||
     shownState is IslandState.Live||shownState is IslandState.Call||
     shownState is IslandState.Recording||shownState is IslandState.TimerPicker||
     (shownState as? IslandState.Alert)?.kind=="flashlight")
    val effMinimal=!locked&&minimal&&!effExpanded&&
     (shownState is IslandState.Media||
      shownState is IslandState.Timer)
    val big=effExpanded||shownState is IslandState.TimerPicker||shownState is IslandState.Peek||
     shownState is IslandState.Assistant||
     (shownState as? IslandState.Alert)?.let{
      it.label!="Charging"&&alertAllowed(it,prefs)}==true||
     (shownState as? IslandState.Call)?.incoming==true
    val (presetW,presetH0)=presetDp(shownState,effExpanded,
     effMinimal,prefs,holeW,holeH,scaleX,scaleY,maxW,privacyActive)
    val presetH=if(stackShown)IslandGeom.stackHeightDp(allActs.size) else presetH0
    // Right-side extras beside the shell: detached bubble
    // (secondary activity, or the primary itself shrunk to
    // minimal), then the privacy circle outside a compact
    // activity. Room is reserved symmetrically (IslandGeom) so
    // the shell centre stays on the cutout; the left half of
    // the extra width is touch pad.
    val bubbleKind=if(effMinimal)shownState
     else secondary?.takeIf{
      (shownState as? IslandState.Alert)?.label!="Charging"}
    val bubbleW=if(bubbleKind!=null&&!big)
     IslandGeom.bubbleWidthDp(bubbleKind is IslandState.Timer,scaleX,holeH,scaleY)
     else null
    val privacyOutside=privacyActive&&
     shownState !is IslandState.Idle&&!big&&presetW<=320f
    val rightExtra=IslandGeom.rightExtraDp(bubbleW,privacyOutside)
    // Window = shell preset + touch pad + symmetric room for
    // right-side extras. Anything outside the window falls
    // through to the app below while collapsed.
    val targetW=(IslandGeom.windowWidthDp(presetW,rightExtra)*densityNow)
     .roundToInt()
    val targetH=(IslandGeom.windowHeightDp(presetH)*densityNow)
     .roundToInt()
    // Shell centre must sit on the cutout centre: shell top is
    // TOUCH_TOP_DP below the window top and the compact shell
    // is pillHeight tall, so y = centreY - top - pillHeight/2.
    // Negative y is legal with the no-limits flag; clamping it
    // pinned the shell below the lens.
    val pillH=IslandGeom.pillHeightDp(holeH,scaleY)
    val targetY=((centerY-IslandGeom.TOUCH_TOP_DP-pillH/2f)*densityNow)
     .roundToInt()
    // One rounded centre for every tier, from the full display
    // width plus the cutout anchor. The frame derives x from
    // that centre and an even width, so the centre is exact
    // and identical whether the window is idle-sized or
    // near-full-width, with no gravity clamping.
    val centreXPx=displayWidthPxNow/2f+anchor*densityNow
    val targetFrame=IslandWindowGeometry.frame(
     centreXPx,targetY,targetW,targetH)
    val immediateFrame=IslandWindowGeometry.immediate(
     lastAppliedFrame,targetFrame)
    // Expanded is touch-modal so an outside tap collapses
    // without clicking through; every other tier, idle
    // included, is shell-gated with outside pass-through, so
    // holding the blank island can still wiggle. Locked is
    // not touchable at all (overlayFlags).
    val frameFlags=overlayFlags(effExpanded)
    val shellWpx=(presetW*densityNow).roundToInt()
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
      densityNow)}
    // Shrink only after the closing morph settles, as one
    // atomic frame with the same centre. A new tier during
    // the delay cancels the pending shrink by effect restart,
    // and the window is never removed and re-added.
    LaunchedEffect(targetFrame,frameFlags,shellWpx,shellHpx,
     pillHpx,bubbleWpx,privacyOutside,densityNow){
     if(IslandWindowGeometry.needsShrink(
       immediateFrame,targetFrame)){
      delay(550)
      applyWindowFrame(targetFrame,frameFlags,
       shellWpx,shellHpx,pillHpx,bubbleWpx,privacyOutside,
       densityNow)}}
    Box(Modifier.fillMaxSize(),contentAlignment=Alignment.TopCenter){
     IslandPill(shownState,prefs.idleMode,holeW,holeH,scaleX,scaleY,maxW,prefs.calibShape,
      prefs.glassBlur,anchor,centerY,screenWDp)}
    LaunchedEffect(s){if(s is IslandState.Idle)media?.refresh()}}}
  if(canHost())
   try{wm.addView(view,params);attached=true}catch(e:Exception){attached=false}}
 /** Status-bar replacement strip (Prefs.statusBar): a
  * separate non-touchable window across the top strip --
  * clock left, system indicators right -- with the island
  * window layered above it.
  *
  * Honest limits: no app can hide or replace the real
  * status bar. This strip draws OVER it, opaque black, so
  * the real clock/icons are covered rather than removed.
  * At the application-overlay layer the real status bar
  * still draws above the strip (the strip is then mostly
  * hidden and the island remains the visible part); the
  * replacement only truly covers the bar at the
  * accessibility layer. Fullscreen apps, the shade and
  * the lockscreen keep their own system surfaces: at the
  * accessibility layer the strip draws over those too,
  * which is the point of the feature, but it cannot react
  * to per-app status-bar styling (light/dark icons) --
  * it is always the black strip. Signal strength is the
  * network-capabilities estimate where the platform
  * reports one; there is no carrier name, no notification
  * icons, and no exact radio state without permissions
  * this app does not ask for.
  *
  * Layer order is add order within a window type, so the
  * strip is added first and the island re-added after it
  * whenever the strip (re)appears. */
 private fun statusBarHeightPx():Int{
  val density=resources.displayMetrics.density
  val id=resources.getIdentifier(
   "status_bar_height","dimen","android")
  val platform=if(id>0)resources.getDimensionPixelSize(id)
   else (24f*density).roundToInt()
  val cutout=CutoutStore.info.value
  val lens=(cutout?.let{it.centerYDp*2f}?:0f)*density
  return maxOf(platform,lens.roundToInt())}
 private fun applyStatusBar(){
  val prefs=Prefs(this)
  if(!prefs.statusBar||!canHost()){
   statusView?.let{v->
    if(v.parent!=null)try{hostWm().removeView(v)}
     catch(e:Exception){}
    try{v.disposeComposition()}catch(e:Exception){}}
   statusView=null;statusParams=null;return}
  val wm=hostWm()
  val width=wm.maximumWindowMetrics.bounds.width()
  val height=statusBarHeightPx()
  val existing=statusView;val existingParams=statusParams
  if(existing!=null&&existingParams!=null){
   if(existing.parent==null){
    try{wm.addView(existing,existingParams);raiseIsland()}
    catch(e:Exception){}}
   else if(existingParams.width!=width||
    existingParams.height!=height||
    existingParams.type!=windowType()){
    existingParams.width=width;existingParams.height=height
    existingParams.type=windowType()
    try{wm.updateViewLayout(existing,existingParams)}
    catch(e:Exception){}}
   return}
  val params=WindowManager.LayoutParams(width,height,
   windowType(),
   WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
   PixelFormat.TRANSLUCENT).apply{
    gravity=Gravity.TOP or Gravity.LEFT;x=0;y=0;alpha=1f
    dimAmount=0f;setBlurBehindRadius(0);windowAnimations=0
    if(Build.VERSION.SDK_INT>=30)layoutInDisplayCutoutMode=
     WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS}
  statusParams=params
  statusView=ComposeView(hostContext()).apply{
   setViewTreeLifecycleOwner(this@IslandService)
   setViewTreeViewModelStoreOwner(this@IslandService)
   setViewTreeSavedStateRegistryOwner(this@IslandService)
   setContent{StatusStrip()}}
  try{wm.addView(statusView,params);raiseIsland()}
  catch(e:Exception){statusView=null;statusParams=null}}
 /** Re-add the island window so it layers above the status
  * strip. Same view and params; only the add order (and
  * therefore the z-order) changes. */
 private fun raiseIsland(){
  val v=view?:return;val p=overlayParams?:return
  if(v.parent==null)return
  try{hostWm().removeView(v);hostWm().addView(v,p);attached=true}
  catch(e:Exception){attached=false}}
 private data class StripState(val clock:String="",
  val batteryPct:Int=-1,val charging:Boolean=false,
  val wifiOn:Boolean=false,val wifiLevel:Int=-1,
  val signalLevel:Int=-1,val airplane:Boolean=false,
  val bluetoothOn:Boolean=false,val dnd:Boolean=false,
  val silent:Boolean=false)
 private fun readStripState():StripState{
  val prefs=Prefs(this)
  val cal=java.util.Calendar.getInstance()
  val is24=android.text.format.DateFormat.is24HourFormat(this)
  val clock=java.text.SimpleDateFormat(
   if(is24)"HH:mm" else "h:mm",java.util.Locale.getDefault())
   .format(cal.time)
  var pct=-1;var charging=false
  try{registerReceiver(null,
    IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let{b->
    val level=b.getIntExtra(BatteryManager.EXTRA_LEVEL,-1)
    val scale=b.getIntExtra(BatteryManager.EXTRA_SCALE,100)
    if(level>=0&&scale>0)pct=level*100/scale
    charging=b.getIntExtra(BatteryManager.EXTRA_PLUGGED,0)!=0}}
  catch(e:Exception){}
  var wifiOn=false;var wifiLevel=-1
  try{val wifi=getSystemService(
    android.net.wifi.WifiManager::class.java)
   wifiOn=wifi?.isWifiEnabled==true
   @Suppress("DEPRECATION")
   val rssi=wifi?.connectionInfo?.rssi?:-127
   if(wifiOn&&rssi>-127)wifiLevel=
    android.net.wifi.WifiManager.calculateSignalLevel(rssi,4)}
  catch(e:Exception){}
  var signal=-1
  try{val cm=getSystemService(
    android.net.ConnectivityManager::class.java)
   val caps=cm?.getNetworkCapabilities(cm.activeNetwork)
   if(caps!=null&&caps.hasTransport(
     android.net.NetworkCapabilities.TRANSPORT_CELLULAR)){
    val dbm=caps.signalStrength
    if(dbm!=Int.MIN_VALUE)signal=when{
     dbm>=-85->4;dbm>=-95->3;dbm>=-105->2;dbm>=-115->1
     else->0}}}
  catch(e:Exception){}
  fun global(key:String)=try{
   android.provider.Settings.Global.getInt(
    contentResolver,key,0)!=0}catch(e:Exception){false}
  return StripState(clock,
   if(prefs.indBattery)pct else -1,charging,
   prefs.indWifi&&wifiOn,wifiLevel,signal,
   prefs.indAirplane&&global(
    android.provider.Settings.Global.AIRPLANE_MODE_ON),
   prefs.indBluetooth&&global("bluetooth_on"),
   prefs.indDnd&&getSystemService(NotificationManager::class.java)
    .currentInterruptionFilter!=
    NotificationManager.INTERRUPTION_FILTER_ALL,
   prefs.indSilent&&getSystemService(AudioManager::class.java)
    .ringerMode!=AudioManager.RINGER_MODE_NORMAL)}
 /** The strip itself: black ground, clock left, indicators
  * right, centre left clear for the island shell. Polls on
  * a slow tick; the clock only changes on the minute and
  * the radios have no single callback covering all of
  * them, so a five-second read of cheap platform state is
  * the honest simple route. */
 @Composable private fun StatusStrip(){
  var strip by remember{mutableStateOf(readStripState())}
  LaunchedEffect(Unit){while(true){
   delay(5000);strip=readStripState()}}
  Row(Modifier.fillMaxSize().background(Color.Black)
   .padding(horizontal=18.dp),
   verticalAlignment=Alignment.CenterVertically){
   Text(strip.clock,color=Color.White,fontSize=14.sp,
    fontWeight=FontWeight.SemiBold)
   Spacer(Modifier.weight(1f))
   if(strip.airplane)StripGlyph("airplane")
   if(strip.dnd)StripGlyph("dnd")
   if(strip.silent)StripGlyph("silent")
   if(strip.bluetoothOn)StripGlyph("bluetooth")
   if(strip.signalLevel>=0&&!strip.airplane)
    StripBars(strip.signalLevel)
   if(strip.wifiOn)StripWifi(strip.wifiLevel)
   if(strip.batteryPct>=0){
    Text("${strip.batteryPct}%",color=Color.White,
     fontSize=12.sp,fontWeight=FontWeight.Medium)
    Spacer(Modifier.width(4.dp))
    StripBattery(strip.batteryPct,strip.charging)}}}
 @Composable private fun StripBars(level:Int){
  Canvas(Modifier.size(width=18.dp,height=12.dp)
   .padding(horizontal=2.dp)){
   val bw=size.width/5f
   for(i in 0 until 4){
    val h=size.height*(0.35f+0.65f*i/3f)
    drawRect(
     if(i<level)Color.White else Color.White.copy(alpha=0.3f),
     Offset(i*bw*1.25f,size.height-h),Size(bw,h))}}}
 @Composable private fun StripWifi(level:Int){
  Canvas(Modifier.size(width=18.dp,height=12.dp)
   .padding(horizontal=2.dp)){
   val cx=size.width/2f;val cy=size.height*0.95f
   for(i in 0 until 3){
    val r=size.height*(0.35f+0.3f*i)
    drawArc(
     if(level<0||i<=level)Color.White
     else Color.White.copy(alpha=0.3f),
     startAngle=-140f,sweepAngle=100f,useCenter=false,
     topLeft=Offset(cx-r,cy-r),size=Size(r*2,r*2),
     style=Stroke(width=1.6f,cap=StrokeCap.Round))}
   drawCircle(Color.White,1.6f,Offset(cx,cy))}}
 @Composable private fun StripBattery(pct:Int,charging:Boolean){
  Canvas(Modifier.size(width=26.dp,height=12.dp)){
   val bodyW=size.width-3f
   drawRoundRect(Color.White.copy(alpha=0.5f),
    Offset(0f,0f),Size(bodyW,size.height),
    androidx.compose.ui.geometry.CornerRadius(3f,3f),
    style=Stroke(1f))
   drawRect(Color.White.copy(alpha=0.5f),
    Offset(bodyW+1f,size.height*0.3f),Size(2f,size.height*0.4f))
   val fill=(bodyW-3f)*pct.coerceIn(0,100)/100f
   if(fill>0f)drawRoundRect(
    if(charging)Color(0xFF30D158)
    else if(pct<=20)Color(0xFFFF453A) else Color.White,
    Offset(1.5f,1.5f),Size(fill,size.height-3f),
    androidx.compose.ui.geometry.CornerRadius(2f,2f))}}
 @Composable private fun StripGlyph(kind:String){
  // Small drawn marks, no icon font: airplane, moon (focus),
  // bell-off (silent), bluetooth rune.
  Canvas(Modifier.size(14.dp).padding(horizontal=2.dp)){
   val w=size.width;val h=size.height
   when(kind){
    "dnd"->drawArc(Color.White,startAngle=60f,sweepAngle=240f,
     useCenter=false,topLeft=Offset(w*0.15f,h*0.1f),
     size=Size(w*0.7f,h*0.8f),
     style=Stroke(width=1.8f,cap=StrokeCap.Round))
    "bluetooth"->{
     drawLine(Color.White,Offset(w*0.35f,h*0.15f),
      Offset(w*0.7f,h*0.38f),strokeWidth=1.6f,cap=StrokeCap.Round)
     drawLine(Color.White,Offset(w*0.7f,h*0.38f),
      Offset(w*0.35f,h*0.62f),strokeWidth=1.6f,cap=StrokeCap.Round)
     drawLine(Color.White,Offset(w*0.35f,h*0.62f),
      Offset(w*0.7f,h*0.85f),strokeWidth=1.6f,cap=StrokeCap.Round)
     drawLine(Color.White,Offset(w*0.5f,h*0.05f),
      Offset(w*0.5f,h*0.95f),strokeWidth=1.6f,cap=StrokeCap.Round)}
    "airplane"->{
     drawLine(Color.White,Offset(w*0.1f,h*0.85f),
      Offset(w*0.9f,h*0.15f),strokeWidth=2f,cap=StrokeCap.Round)
     drawLine(Color.White,Offset(w*0.45f,h*0.55f),
      Offset(w*0.2f,h*0.35f),strokeWidth=2f,cap=StrokeCap.Round)
     drawLine(Color.White,Offset(w*0.65f,h*0.4f),
      Offset(w*0.85f,h*0.65f),strokeWidth=2f,cap=StrokeCap.Round)}
    else->{ // silent: bell with a slash
     drawArc(Color.White,startAngle=180f,sweepAngle=180f,
      useCenter=false,topLeft=Offset(w*0.2f,h*0.15f),
      size=Size(w*0.6f,h*0.7f),
      style=Stroke(width=1.8f,cap=StrokeCap.Round))
     drawLine(Color.White,Offset(w*0.15f,h*0.85f),
      Offset(w*0.85f,h*0.15f),strokeWidth=1.8f,
      cap=StrokeCap.Round)}}}
  Spacer(Modifier.width(2.dp))}
 /** Hosting layer changed (accessibility service connected
  * or disconnected): tear both windows down and rebuild at
  * the layer that now applies, status strip first, island
  * above it. Island state is in the shared store, so the
  * rebuild loses nothing but the composition. */
 private fun rebuildHosting(){
  statusView?.let{v->
   if(v.parent!=null)try{hostWm().removeView(v)}
    catch(e:Exception){}
   try{v.disposeComposition()}catch(e:Exception){}}
  statusView=null;statusParams=null
  view?.let{v->
   if(v.parent!=null)try{hostWm().removeView(v)}
    catch(e:Exception){}
   try{v.disposeComposition()}catch(e:Exception){}}
  view=null;overlayParams=null;attached=false
  lastAppliedFrame=null;lastAppliedFlags=null
  touchRects=null;touchUnion=null
  updateCutout()
  if(locked)launchLockPill()
  applyStatusBar();showOverlay()}
 /** Re-attach the overlay if it never attached (permission granted
  * after first start -- v0.5 silently stayed invisible) or detached
  * under the keyguard. Parent check catches system-removed views
  * where our flag still says attached. */
 private fun ensureOverlay(){
  if(view?.parent==null)attached=false
  if(!attached)showOverlay()}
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
  IslandStore.dismissTransient()
  IslandStore.expanded.value=false;IslandStore.minimal.value=false
  view?.let{try{hostWm().removeView(it)}catch(e:Exception){}
   try{it.disposeComposition()}catch(e:Exception){}}
  view=null;overlayParams=null;attached=false
  lastAppliedFrame=null;lastAppliedFlags=null
  touchRects=null;touchUnion=null
  updateCutout()
  // Island re-added after the status strip, so it stays on
  // the top layer of the two.
  media?.refresh();applyStatusBar();showOverlay()
  val alert=IslandState.Alert("Island restarted")
  IslandStore.showTransient(alert)
  Handler(Looper.getMainLooper()).postDelayed(
   {IslandStore.dismissTransient(alert)},1800)}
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
  else{ensureOverlay();applyStatusBar();media?.refresh()}
  return START_STICKY}
 override fun onDestroy(){running=false;attached=false;cancelLockLive()
  viewModelStore.clear()
  prefsListener?.let{try{Prefs(this).unlisten(it)}catch(e:Exception){}}
  prefsListener=null
  statusView?.let{try{hostWm().removeView(it)}catch(e:Exception){}}
  statusView=null;statusParams=null
  view?.let{try{hostWm().removeView(it)}catch(e:Exception){}}
  media?.stop();media=null
  torchCb?.let{try{getSystemService(CameraManager::class.java)
   .unregisterTorchCallback(it)}catch(e:Exception){}}
  try{unregisterReceiver(battery)}catch(e:Exception){}
  try{unregisterReceiver(systemEvents)}catch(e:Exception){};lifecycleRegistry.currentState=Lifecycle.State.DESTROYED
  super.onDestroy()}
 override fun onBind(i:Intent?)=null}
