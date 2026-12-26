package com.gentastic.isle.service
import android.app.*
import android.content.*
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
import com.gentastic.isle.LockPillActivity
import com.gentastic.isle.MainActivity
import com.gentastic.isle.R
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
 companion object{const val ACTION_RESTART="com.gentastic.isle.RESTART"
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
 private var blurListener:Consumer<Boolean>?=null
 private var overlayParams:WindowManager.LayoutParams?=null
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
    Intent.ACTION_SCREEN_OFF->{locked=true
     // Launch the lock pill NOW, while the screen is dark
     // (turnScreenOn=false, so it does not light back up):
     // when Gen wakes the phone the pill is already sitting
     // over the camera, no launch latency on the lockscreen.
     launchLockPill()
     postLockLive(IslandStore.primary.value)
     flash(IslandState.Alert("Locked","",""),1600)}
    // Woke to the lockscreen (SCREEN_OFF may have been missed if
    // the service started locked): pill + Live Update up.
    Intent.ACTION_SCREEN_ON->if(getSystemService(KeyguardManager::class.java)
     .isKeyguardLocked){locked=true;launchLockPill()
      postLockLive(IslandStore.primary.value)}
     // No secure lock set: USER_PRESENT may never fire, so a
     // locked=true latched at SCREEN_OFF would otherwise stick
     // forever (stale Live Update, and now a gated overlay).
     else if(locked){locked=false;cancelLockLive();ensureOverlay()}
    // Unlock: media sessions and the overlay can both go stale
    // under the keyguard -- refresh media, re-attach the overlay.
    // The lockscreen Live Update goes away: the real pill is back.
    Intent.ACTION_USER_PRESENT->{locked=false;cancelLockLive()
     media?.refresh();ensureOverlay()
     flash(IslandState.Alert("Unlocked","",""),1600)}
    Intent.ACTION_BATTERY_LOW->flash(IslandState.Alert("Low battery","",""),4000)
    AudioManager.RINGER_MODE_CHANGED_ACTION->{
     val mode=getSystemService(AudioManager::class.java).ringerMode
     if(lastRinger!=-1&&mode!=lastRinger)flash(when(mode){
      AudioManager.RINGER_MODE_SILENT->IslandState.Alert("Silent","","")
      AudioManager.RINGER_MODE_VIBRATE->IslandState.Alert("Vibrate","","")
      else->IslandState.Alert("Ring","","")})
     lastRinger=mode}
    NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED->{
     val f=getSystemService(NotificationManager::class.java)
      .currentInterruptionFilter
     if(f!=NotificationManager.INTERRUPTION_FILTER_ALL)
      flash(IslandState.Alert("Do Not Disturb","",""))}}}}
 private val battery=object:BroadcastReceiver(){override fun onReceive(c:Context,i:Intent){
  val plugged=i.getIntExtra(BatteryManager.EXTRA_PLUGGED,0)!=0
  val prev=wasPlugged;wasPlugged=plugged
  val cur=IslandStore.state.value
  if(prev==false&&plugged&&cur !is IslandState.Call&&
   cur !is IslandState.Search){val alert=IslandState.Alert("Charging",
(i.getIntExtra(BatteryManager.EXTRA_LEVEL,0)*100/maxOf(1,i.getIntExtra(BatteryManager.EXTRA_SCALE,100))).toString()+"%","")
   // Apple: brief compact peek (~2.6s), then the capsule
   // collapses back to whatever was showing (or empty idle).
   // It does not sit expanded, and unplugging dismisses early.
   IslandStore.showTransient(alert)
   Handler(Looper.getMainLooper()).postDelayed(
    {IslandStore.dismissTransient(alert)},2600)}
  else if(prev==true&&!plugged&&cur is IslandState.Alert&&cur.label.contains("Charging"))
   IslandStore.dismissTransient(cur)}}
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
  registerReceiver(systemEvents,IntentFilter().apply{
   addAction(Intent.ACTION_SCREEN_OFF);addAction(Intent.ACTION_SCREEN_ON)
   addAction(Intent.ACTION_USER_PRESENT)
   addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
   addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
   addAction(Intent.ACTION_BATTERY_LOW)})
  val cam=getSystemService(CameraManager::class.java)
  torchCb=object:CameraManager.TorchCallback(){
   override fun onTorchModeChanged(id:String,enabled:Boolean){
    TorchState.on=enabled
    val cur=IslandStore.state.value
    if(enabled&&cur !is IslandState.Search&&cur !is IslandState.Call)
     IslandStore.showTransient(IslandState.Alert("Flashlight on","",""))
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
  // Lockscreen Live Update follows the primary activity while
  // locked (timer starts/pauses, track changes, live progress);
  // postLockLive no-ops unlocked and dedupes identical signatures,
  // so media position ticks never repost.
  locked=getSystemService(KeyguardManager::class.java).isKeyguardLocked
  if(locked)launchLockPill()
  lifecycleScope.launch{IslandStore.primary.collect{postLockLive(it)}}
  media=MediaRepo(this).also{it.start()}
  CutoutStore.info.value=CutoutProbe.probe(this);showOverlay()
  lifecycleRegistry.currentState=Lifecycle.State.STARTED}
 override fun onConfigurationChanged(c:android.content.res.Configuration){
  super.onConfigurationChanged(c);CutoutStore.info.value=CutoutProbe.probe(this)}
 /** Put the transparent pill activity over the keyguard.
  * singleInstance: re-launching just brings the existing pill
  * forward, never stacks copies. Guarded on the overlay grant
  * (that grant IS the background-launch exemption; without it
  * the island is off anyway) and the master toggle. */
 private fun launchLockPill(){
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
  fun fmt(ms:Long):String{val s=maxOf(0L,ms/1000)
   return if(s>=3600)"${s/3600}:${(s%3600/60).toString().padStart(2,'0')}"
    else "${s/60}:${(s%60).toString().padStart(2,'0')}"}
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
   // access was never granted it is simply ignored.
   .setFullScreenIntent(PendingIntent.getActivity(this,8,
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
    short=if(knownEnd||primary.paused)fmt(remain) else "Timer"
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
    sig="live|${primary.title}|${primary.text}|${primary.progress}"
    short=if(primary.progress in 1..100)"${primary.progress}%"
     else primary.text.take(7)
    b.setContentTitle(primary.title).setContentText(primary.text)
     .setCategory(NotificationCompat.CATEGORY_STATUS)
     .setStyle(NotificationCompat.BigTextStyle()
      .bigText(primary.text))
    if(primary.progress in 0..100)
     b.setProgress(100,primary.progress,false)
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
 private fun presetDp(s:IslandState,expanded:Boolean,minimal:Boolean,prefs:Prefs,
  holeW:Float,holeH:Float,scaleX:Float,scaleY:Float,maxW:Float):Pair<Float,Float>{
  // EVEN SIZES, matching IslandPill exactly: one compact size
  // (164x37 scaled) for every activity, minimal = exact idle
  // size (activity detaches into the bubble, secRoom below),
  // every expanded/banner card 371 wide. Idle height was
  // unscaled here while the pill scaled it -- window tier and
  // shell disagreed whenever calibration scale != 1.
  val idleW=if(prefs.idleMode=="dynamic")124f*scaleX
   else{val d=(minOf(holeW,holeH)*scaleX).coerceIn(12f,32f)
    d+if(prefs.calibShape=="capsule")44f else 24f}
  // Explicit Pair(...) throughout, same as IslandPill.sizeFor:
  // `371f to if/when{...}` does not parse (a control-structure
  // expression cannot be the right operand of an infix call).
  val (w,h)=when(s){
   is IslandState.Idle->Pair(idleW,37f*scaleY)
   is IslandState.Search->Pair(371f,360f)
   // Must match IslandPill geometry exactly: compact slots either
   // side of the hole, expanded content below it, minimal glyph
   // in the detached bubble. This preset IS the fixed window tier.
   is IslandState.Media->when{
    expanded->Pair(371f,196f)
    minimal->Pair(idleW,37f*scaleY)
    else->Pair(164f*scaleX,37f*scaleY)}
   is IslandState.Timer->when{
    expanded->Pair(371f,156f)
    minimal->Pair(idleW,37f*scaleY)
    else->Pair(164f*scaleX,37f*scaleY)}
   is IslandState.Live->
    if(expanded)Pair(371f,140f) else Pair(164f*scaleX,37f*scaleY)
   is IslandState.Call->
    if(s.incoming||expanded)Pair(371f,128f)
    else Pair(164f*scaleX,37f*scaleY)
   is IslandState.Assistant->Pair(371f,
    if(s.response.isNotBlank())200f else 150f)
   is IslandState.Peek->Pair(371f,when{
    !expanded->84f
    s.actions.isNotEmpty()->176f
    s.text.isBlank()->116f
    else->140f})
   // Charging compact peek 320x37, matching IslandPill exactly.
   is IslandState.Alert->if(s.label=="Charging")Pair(320f,37f*scaleY)
    else Pair(371f,84f)}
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
  val maxW=minOf(371f,screenWDp-24f)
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
    // Locked, this overlay window sits UNDER the keyguard --
    // invisible -- yet IslandPill kept composing in full beside
    // LockPillActivity's identical IslandPill: two waveform
    // infinite transitions, two countdown tickers, two blur-
    // morph layer pairs, two dormant timers, double the RAM/
    // battery for one visible pill. Empty the composition while
    // locked; the lock pill runs the same composable once, so
    // morphs/timers/empty-after-10s still happen exactly once.
    // On unlock the pill recomposes fresh at morph=1 (settled,
    // no pop beyond the existing lock->overlay handoff; a live
    // expanded/minimal target blur-morphs in from compact).
    if(locked)return@setContent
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
    val scaleX=prefs.calibScaleX(key);val scaleY=prefs.calibScaleY(key)
    val glassBlur=prefs.glassBlur
    val secondary by IslandStore.secondary.collectAsState()
    val crossBlur by GlassState.crossBlur.collectAsState()
    // Fixed window per presentation tier, computed from the same
    // preset the pill springs to. Effective expanded/minimal mirror
    // IslandPill's shownExpanded/shownMinimal exactly, so a stale
    // expanded flag on a non-expandable state can't inflate the
    // window. Secondary bubble room only beside a compact primary.
    val effExpanded=expanded&&(s is IslandState.Media||
     s is IslandState.Peek||s is IslandState.Timer||s is IslandState.Live||
     s is IslandState.Call)
    val effMinimal=minimal&&!effExpanded&&
     (s is IslandState.Media||s is IslandState.Timer)
    val big=s is IslandState.Search||effExpanded||s is IslandState.Peek||
     s is IslandState.Assistant||
     (s as? IslandState.Alert)?.let{it.label!="Charging"}==true||
     (s as? IslandState.Call)?.incoming==true||(s is IslandState.Call&&effExpanded)
    val (presetW,presetH)=presetDp(s,effExpanded,effMinimal,prefs,
     holeW,holeH,scaleX,scaleY,maxW)
    // Bubble room beside the shell: secondary activity, or the
    // primary itself shrunk to minimal (Apple split). Sized to
    // the bubble kind exactly as IslandPill (timer countdown
    // bubble is wider; fixed 90 clipped it mid-spring).
    val bubbleKind=if(effMinimal)s else secondary?.takeIf{
     (s as? IslandState.Alert)?.label!="Charging"}
    val secRoom=if(bubbleKind!=null&&!big)
     ((if(bubbleKind is IslandState.Timer)140f else 90f)*scaleX-16f)
      .coerceAtLeast(0f) else 0f
    // Window = shell + 48dp width / 44dp height touch pad (+ bubble
    // room): hit area bigger than the visual pill like iPhone's
    // (Gen S24: "Touch target not good"). Must match IslandPill's
    // root layout pad exactly or the shell shifts off the camera.
    // Anything outside falls through to the app below
    // (FLAG_NOT_TOUCH_MODAL).
    val targetW=((presetW+48f+secRoom)*density).roundToInt()
    val targetH=((presetH+44f)*density).roundToInt()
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
      params.setBlurBehindRadius((16f*density).roundToInt())
      params.dimAmount=0.15f}
     else{params.flags=params.flags and
       WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv() and
       WindowManager.LayoutParams.FLAG_DIM_BEHIND.inv()
      params.setBlurBehindRadius(0);params.dimAmount=0f}
     params.x=(anchor*density).roundToInt()
     // Shell centre must sit ON the camera centre: window top pad
     // is 22dp (44dp touch pad / 2), shell half-height 18.5dp, so
     // y=centerY-40.5dp. S24 centreY~17 => y~-23.5dp. The old
     // maxOf(0f,...) clamp pinned y=0 for the ENTIRE +-12dp slider
     // range (Y slider dead, pill permanently ~15dp below the
     // lens). Negative y is legal: FLAG_LAYOUT_NO_LIMITS is set.
     params.y=((centerY-22f-18.5f*scaleY)*density).roundToInt()
     params.width=maxOf(params.width,targetW)
     params.height=maxOf(params.height,targetH)
     try{wm.updateViewLayout(view,params)}catch(e:Exception){}
     if(params.width!=targetW||params.height!=targetH){
      delay(550)
      params.width=targetW;params.height=targetH
      try{wm.updateViewLayout(view,params)}catch(e:Exception){}}}
    Box(Modifier.fillMaxSize(),contentAlignment=Alignment.TopCenter){
     IslandPill(s,prefs.idleMode,holeW,holeH,scaleX,scaleY,maxW,prefs.calibShape,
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
  view?.let{try{getSystemService(WindowManager::class.java)
   .removeView(it)}catch(e:Exception){}
   try{it.disposeComposition()}catch(e:Exception){}}
  view=null;overlayParams=null;attached=false
  CutoutStore.info.value=CutoutProbe.probe(this)
  media?.refresh();showOverlay()
  val alert=IslandState.Alert("Island restarted")
  IslandStore.showTransient(alert)
  Handler(Looper.getMainLooper()).postDelayed(
   {IslandStore.dismissTransient(alert)},1800)}
 // Re-start (app launch / boot / listener connect):
 // recover the overlay and refresh media (sessions go stale while
 // the service sits idle/locked). ACTION_RESTART = full rebuild.
 override fun onStartCommand(i:Intent?,flags:Int,startId:Int):Int{
  if(!Prefs(this).enabled){stopSelf();return START_NOT_STICKY}
  // Re-sync the lock flag with reality (a missed USER_PRESENT /
  // SCREEN_ON must not leave the overlay gated or ungated).
  val kgLocked=getSystemService(KeyguardManager::class.java)
   .isKeyguardLocked
  if(kgLocked&&!locked){locked=true;launchLockPill()}
  else if(!kgLocked&&locked){locked=false;cancelLockLive()}
  if(i?.action==ACTION_RESTART)restartOverlay()
  else{ensureOverlay();media?.refresh()}
  return START_STICKY}
 override fun onDestroy(){running=false;attached=false;cancelLockLive()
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
