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
 * Shade / quick-settings limit: TYPE_APPLICATION_OVERLAY is
 * layered below the notification shade by the platform, and no
 * public window type available to a regular app draws above
 * the shade (system overlay types are signature-only, and an
 * accessibility overlay would need a whole accessibility
 * service and still sits below system UI). Best feasible here:
 * keep the overlay attached, unfocusable and cutout-aware so
 * it is present the instant the shade closes and visible
 * through any translucent shade scrim; it cannot be forced on
 * top of the shade itself. */
class IslandService:Service(),LifecycleOwner,ViewModelStoreOwner,SavedStateRegistryOwner{
 companion object{const val ACTION_RESTART="com.gentastic.isle.RESTART"
  const val ACTION_LOCK_DISMISSED="com.gentastic.isle.LOCK_DISMISSED"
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
 // also clicking the app underneath. Idle (and locked, where
 // the composition is empty under the keyguard) is
 // NOT_TOUCHABLE outright: status-bar taps and shade pulls
 // over the camera pass straight through. The window itself
 // stays ATTACHED and NOT_FOCUSABLE in every tier, shade
 // included -- TYPE_APPLICATION_OVERLAY layers below the shade
 // by platform design, so attached+unfocused+cutout-aware is
 // the best feasible: visible through a translucent scrim and
 // present the instant the shade closes, never detached.
 private val touchShellRect=android.graphics.Rect()
 private var touchBubbleRect:android.graphics.Rect?=null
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
  if(locked)f=f or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
  if(!expanded||locked)
   f=f or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
  return f}
 private fun applyTouchFlags(){
  val p=overlayParams?:return;val v=view?:return
  val f=overlayFlags(expandedModal)
  if(f!=p.flags){p.flags=f;lastAppliedFlags=f
   if(v.parent!=null)try{getSystemService(WindowManager::class.java)
    .updateViewLayout(v,p)}catch(e:Exception){}}}
 /** Present one window frame atomically: every field that
  * moves the shell (gravity, x, y, width, height) plus flags
  * is written before the single relayout call, and the touch
  * rects are derived from the same frame, so input gating can
  * never disagree with what is on screen. Unchanged frames
  * skip the relayout entirely, so same-tier data updates
  * (media position, timer tick) never touch the window. */
 private fun applyWindowFrame(frame:IslandWindowGeometry.Frame,
  flags:Int,shellWpx:Int,shellHpx:Int,bubbleWpx:Int?,density:Float){
  val p=overlayParams?:return;val v=view?:return
  val left=(frame.width-shellWpx)/2
  val top=(IslandGeom.TOUCH_TOP_DP*density).roundToInt()
  val pad=(4*density).roundToInt()
  touchShellRect.set(left-pad,top-pad,left+shellWpx+pad,top+shellHpx+pad)
  touchBubbleRect=bubbleWpx?.let{bw->
   val bLeft=left+shellWpx+(IslandGeom.SIDE_GAP_DP*density).roundToInt()
   android.graphics.Rect(bLeft-pad,top-pad,bLeft+bw+pad,top+shellHpx+pad)}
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
  if(v.parent!=null)try{getSystemService(WindowManager::class.java)
   .updateViewLayout(v,p)}catch(e:Exception){}}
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
    // Lockscreen stays compact-only: no transient banners over
    // the keyguard (the old Locked/Unlocked flashes were a huge
    // 371x84 card). Live activities still show via the lock pill.
    if(locked||IslandStore.state.value is IslandState.Call)return
    IslandStore.showTransient(a)
    Handler(Looper.getMainLooper()).postDelayed(
     {IslandStore.dismissTransient(a)},ms)}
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
  if(prev==false&&plugged&&cur !is IslandState.Call){val alert=IslandState.Alert("Charging",
(i.getIntExtra(BatteryManager.EXTRA_LEVEL,0)*100/maxOf(1,i.getIntExtra(BatteryManager.EXTRA_SCALE,100))).toString()+"%","")
   // Brief compact peek (~2.6s), then the capsule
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
    if(enabled&&!locked&&cur !is IslandState.Call)
     IslandStore.showTransient(IslandState.Alert("Flashlight on","",""))
    else if(!enabled&&cur is IslandState.Alert&&cur.label.contains("Flashlight"))
     IslandStore.dismissTransient(cur)}}
  cam.registerTorchCallback(torchCb!!,Handler(Looper.getMainLooper()))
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
   // Seed lookback is long: an app resumed before the service
   // started must still suppress its own activity.
   var since=System.currentTimeMillis()-600_000
   while(true){
    delay(800)
    if(locked){
     // Nothing is "foreground" over the keyguard: a stale
     // Clock/Maps package would suppress the lock pill.
     IslandStore.setForegroundPkg(null)}
    else{
     val fg=Foreground.current(this@IslandService,since)
     // Our own lock activity must never count as foreground.
     if(fg!=null&&fg!=packageName)IslandStore.setForegroundPkg(fg)
     else if(fg==packageName)IslandStore.setForegroundPkg(null)}
    since=System.currentTimeMillis()-2_000
    // Pre-attached in every state, locked included: the overlay
    // sits behind the keyguard while locked and is simply
    // revealed on unlock, with no attach or app-open needed.
    if(view?.parent==null)ensureOverlay()
    val kg=getSystemService(KeyguardManager::class.java).isKeyguardLocked
    if(!kg&&locked)handback()}}
  media=MediaRepo(this).also{it.start()}
  updateCutout();showOverlay()
  lifecycleRegistry.currentState=Lifecycle.State.STARTED}
 override fun onConfigurationChanged(c:android.content.res.Configuration){
  super.onConfigurationChanged(c);updateCutout();configTick++}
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
  locked=false;IslandStore.lockPillDismissed=false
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
  if(!IslandStore.lockPillDismissed)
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
    expanded->Pair(371f,196f)
    minimal->Pair(idleW,idleH)
    else->Pair(compactW,compactH)}
   is IslandState.Timer->when{
    expanded->Pair(371f,112f)
    minimal->Pair(idleW,idleH)
    else->Pair(compactW,compactH)}
   is IslandState.Live->
    if(expanded)Pair(371f,140f) else Pair(compactW,compactH)
   is IslandState.Call->
    if(s.incoming||expanded)Pair(371f,128f)
    else Pair(compactW,compactH)
   is IslandState.Assistant->Pair(371f,
    if(s.response.isNotBlank())200f else 150f)
   is IslandState.Peek->Pair(371f,when{
    !expanded->84f
    s.actions.isNotEmpty()->176f
    s.text.isBlank()->116f
    else->140f})
   // Charging compact peek 320 wide, matching IslandPill.
   is IslandState.Alert->if(s.label=="Charging")Pair(320f,compactH)
    else Pair(371f,84f)
   else->Pair(idleW,idleH)}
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
   WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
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
    // Shade layering: this window type layers below the
    // notification shade by platform design (see class
    // header), so the island is visible through a translucent
    // shade scrim and present the instant the shade closes,
    // but cannot be drawn above the shade itself. Staying
    // attached, unfocused and free of dim and blur behind is
    // what keeps that behaviour consistent.
    if(Build.VERSION.SDK_INT>=30)layoutInDisplayCutoutMode=
     WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS}
  overlayParams=params
  view=ComposeView(this).apply{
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
      val onIsland=touchShellRect.isEmpty||
       touchShellRect.contains(x,y)||
       touchBubbleRect?.contains(x,y)==true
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
    // The composition stays alive while locked, attached
    // behind the keyguard and not touchable: on unlock the
    // settled pill is simply revealed in sync with the
    // keyguard leaving, with no recomposition from empty and
    // no pop. The cost is a second composed pill beside the
    // lockscreen one while locked; its window is not visible,
    // so the platform skips its drawing, and the shared store
    // keeps both presentations identical. The same attached,
    // unfocused window is what sits below the notification
    // shade: visible through a translucent scrim, present the
    // instant the shade closes, never detached for it.
    @Suppress("UNUSED_EXPRESSION") configTick
    val densityNow=resources.displayMetrics.density
    val displayWidthPxNow=getSystemService(WindowManager::class.java)
     .maximumWindowMetrics.bounds.width()
    val screenWDp=displayWidthPxNow/densityNow
    val maxW=minOf(371f,screenWDp-24f)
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
    val secondary by IslandStore.secondary.collectAsState()
    val privacy by IslandStore.privacy.collectAsState()
    val privacyActive=privacy.camera||privacy.mic||privacy.location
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
    val big=effExpanded||s is IslandState.Peek||
     s is IslandState.Assistant||
     (s as? IslandState.Alert)?.let{it.label!="Charging"}==true||
     (s as? IslandState.Call)?.incoming==true
    val (presetW,presetH)=presetDp(s,effExpanded,effMinimal,prefs,
     holeW,holeH,scaleX,scaleY,maxW,privacyActive)
    // Right-side extras beside the shell: detached bubble
    // (secondary activity, or the primary itself shrunk to
    // minimal), then the privacy circle outside a compact
    // activity. Room is reserved symmetrically (IslandGeom) so
    // the shell centre stays on the cutout; the left half of
    // the extra width is touch pad.
    val bubbleKind=if(effMinimal)s else secondary?.takeIf{
     (s as? IslandState.Alert)?.label!="Charging"}
    val bubbleW=if(bubbleKind!=null&&!big)
     IslandGeom.bubbleWidthDp(bubbleKind is IslandState.Timer,scaleX,holeH,scaleY)
     else null
    val privacyOutside=privacyActive&&s !is IslandState.Idle&&
     !big&&presetW<=320f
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
      shellWpx,shellHpx,bubbleWpx,densityNow)}
    // Shrink only after the closing morph settles, as one
    // atomic frame with the same centre. A new tier during
    // the delay cancels the pending shrink by effect restart,
    // and the window is never removed and re-added.
    LaunchedEffect(targetFrame,frameFlags,shellWpx,shellHpx,
     bubbleWpx,densityNow){
     if(IslandWindowGeometry.needsShrink(
       immediateFrame,targetFrame)){
      delay(550)
      applyWindowFrame(targetFrame,frameFlags,
       shellWpx,shellHpx,bubbleWpx,densityNow)}}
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
  lastAppliedFrame=null;lastAppliedFlags=null
  updateCutout()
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
  else{ensureOverlay();media?.refresh()}
  return START_STICKY}
 override fun onDestroy(){running=false;attached=false;cancelLockLive()
  viewModelStore.clear()
  view?.let{try{getSystemService(WindowManager::class.java).removeView(it)}catch(e:Exception){}}
  media?.stop();media=null
  torchCb?.let{try{getSystemService(CameraManager::class.java)
   .unregisterTorchCallback(it)}catch(e:Exception){}}
  try{unregisterReceiver(battery)}catch(e:Exception){}
  try{unregisterReceiver(systemEvents)}catch(e:Exception){};lifecycleRegistry.currentState=Lifecycle.State.DESTROYED
  super.onDestroy()}
 override fun onBind(i:Intent?)=null}
