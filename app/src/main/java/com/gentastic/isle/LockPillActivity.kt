package com.gentastic.isle
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.gentastic.isle.data.CutoutStore
import com.gentastic.isle.data.IslandState
import com.gentastic.isle.data.IslandStore
import com.gentastic.isle.data.Prefs
import com.gentastic.isle.service.IslandService
import com.gentastic.isle.ui.IslandPill

/** The lockscreen pill. TYPE_APPLICATION_OVERLAY windows are
 * layered UNDER the keyguard by the platform, so the overlay
 * pill can never appear there -- the one surface a third-party
 * app may put over the lockscreen is an Activity with
 * showWhenLocked (the alarm-clock / incoming-call mechanism).
 *
 * v0.13 shape: ONLY the compact pill, in a small transparent
 * window hugging the camera band (not a 300dp full-width slab),
 * so the keyguard clock, widgets and Now Bar below are never
 * covered. The window is FLAG_NOT_TOUCHABLE: every touch --
 * shade pull, unlock swipe, widget tap -- passes straight
 * through to the lockscreen. It is deliberately FOCUSABLE
 * (no FLAG_NOT_FOCUSABLE) so the back gesture/button is
 * delivered here instead of the keyguard: back finishes this
 * activity and reveals the plain normal lockscreen. It
 * finishes on unlock (USER_PRESENT, plus a keyguard re-check
 * on resume) and hands back to the overlay. Expanded/minimal
 * are forced off while locked -- the overlay composition is
 * paused then, so this cannot collapse anything the user sees
 * unlocked beyond returning to compact, which the lock
 * handoff already did. An incoming call renders as the
 * compact pill too (name + elapsed); answering stays with the
 * dialer's own lockscreen UI.
 *
 * Launched by IslandService on screen-off / wake-while-locked.
 * Background-activity-launch is exempt for apps holding
 * SYSTEM_ALERT_WINDOW (granted in onboarding), and the lock
 * Live Update also carries this activity as its full-screen
 * intent as a second route. turnScreenOn is deliberately OFF:
 * locking the phone must never light the screen back up. */
class LockPillActivity:ComponentActivity(){
 private val unlock=object:BroadcastReceiver(){
  override fun onReceive(c:Context,i:Intent){finishToOverlay()}}
 /** Unlock handback: tell the service (its onStartCommand
  * resync clears the lock gate, cancels the lock Live Update
  * and re-attaches/ungates the overlay -- a missed
  * USER_PRESENT in the service was "unlock, no island"), then
  * remove this task entirely so it can never pop back over
  * the app the user opens next. */
 private fun finishToOverlay(){
  IslandService.start(this)
  finishAndRemoveTask()}
 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState)
  setShowWhenLocked(true)
  setTurnScreenOn(false)
  // Back gesture/button: dismiss the pill, reveal the normal
  // lockscreen underneath. The keyguard itself is untouched --
  // the phone stays locked, just without the island. The
  // dismissal is remembered for this lock session: the service
  // must not relaunch the pill (directly or via the Live
  // Update full-screen intent) until the next lock.
  onBackPressedDispatcher.addCallback(this,
   object:OnBackPressedCallback(true){
    override fun handleOnBackPressed(){
     IslandStore.lockPillDismissed=true
     finishAndRemoveTask()}})
  WindowCompat.setDecorFitsSystemWindows(window,false)
  window.setBackgroundDrawableResource(android.R.color.transparent)
  window.setDimAmount(0f)
  // NOT_FOCUSABLE + NOT_TOUCHABLE: a pure visual band over the
  // keyguard. The focusable version made Samsung treat this
  // activity as the top app and hide the keyguard clock/
  // widgets behind it (power wake showed a black screen with
  // only the pill). Unfocused, the keyguard stays the focused
  // surface -- clock, widgets, Now Bar, unlock swipe and the
  // back gesture all behave as the normal lockscreen, with
  // the compact pill drawn over the camera band.
  window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
   WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
   WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
   WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
  window.setBackgroundDrawable(
   android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
  // Compact-pill band only: wide enough for the compact shell
  // plus a detached secondary bubble, tall enough for the shell
  // around the camera centre plus morph overshoot -- and no
  // more, so nothing below the status band is ever covered.
  val prefs0=Prefs(this)
  val cut0=CutoutStore.info.value
  val key0=cut0?.let{"_${it.displayId}_${it.rotation}"}?:""
  val density=resources.displayMetrics.density
  val screenWDp=resources.displayMetrics.widthPixels/density
  val anchorDp=(cut0?.anchorOffsetFromCenterDp?:0f)+prefs0.calibX(key0)
  val centerYDp=(cut0?.centerYDp?:18f)+prefs0.calibY(key0)
  val scaleX=prefs0.calibScaleX(key0);val scaleY=prefs0.calibScaleY(key0)
  // The window must contain the largest presentation allowed
  // over the keyguard, or the shell clips at the window edge:
  // a non-charging alert is a 371x84 banner (Silent/Ring/DND/
  // low battery can all fire while locked), and a compact pill
  // plus detached bubble plus privacy circle reaches ~184dp
  // from the shell centre. On a ~360dp screen maxW already
  // caps the banner inside 340dp; wider screens need the room.
  val maxShellWDp=minOf(371f,screenWDp-24f)
  val widthDp=minOf(screenWDp-8f,maxOf(340f*scaleX,maxShellWDp+4f))
  val heightDp=maxOf(84f,centerYDp+46f*scaleY,
   centerYDp-18.5f*scaleY+88f)
  window.setLayout((widthDp*density).toInt(),(heightDp*density).toInt())
  window.attributes=window.attributes.apply{
   // Explicit left gravity + computed x (centre gravity gets
   // clamped inside the display at near-full width and shifts
   // the shell sideways -- same jump as the overlay).
   gravity=Gravity.TOP or Gravity.LEFT
   x=((screenWDp/2f+anchorDp-widthDp/2f)*density).toInt();y=0}
  registerReceiver(unlock,IntentFilter(Intent.ACTION_USER_PRESENT))
  setContent{
   val state by IslandStore.state.collectAsState()
   val primary by IslandStore.primary.collectAsState()
   val expanded by IslandStore.expanded.collectAsState()
   val minimal by IslandStore.minimal.collectAsState()
   val cut by CutoutStore.info.collectAsState()
   val prefs=remember{Prefs(this)}
   // Compact only on the lockscreen: never let a stale or
   // gesture-set expanded/minimal flag grow the pill over the
   // clock/widgets (the window is not touchable, so no lock
   // gesture can set them; this guards state carried in).
   LaunchedEffect(expanded,minimal){
    if(expanded)IslandStore.expanded.value=false
    if(minimal)IslandStore.minimal.value=false}
   // Privacy on the lockscreen: notification peeks, the
   // deprecated Search state and the assistant never render
   // over the keyguard. What shows is the primary live
   // activity (media/timer/live/call), transient alerts
   // (Locked/Unlocked/charging), or the bare empty idle
   // capsule around the camera.
   val raw=when{
    state is IslandState.Alert->state
    primary!=null->primary!!
    else->IslandState.Idle}
   // Incoming call would render the big card; compact it.
   val shown=if(raw is IslandState.Call&&raw.incoming)
    raw.copy(incoming=false) else raw
   // Activity ended while locked: leave the normal lockscreen
   // completely alone instead of lingering as an idle band.
   LaunchedEffect(primary,state){
    if(primary==null&&state !is IslandState.Alert)
     finishAndRemoveTask()}
   val key=cut?.let{"_${it.displayId}_${it.rotation}"}?:""
   val anchor=(cut?.anchorOffsetFromCenterDp?:0f)+prefs.calibX(key)
   val centerY=(cut?.centerYDp?:18f)+prefs.calibY(key)
   val scaleX2=prefs.calibScaleX(key);val scaleY2=prefs.calibScaleY(key)
   val maxW=minOf(371f,screenWDp-24f)
   // IslandPill's root carries its transparent touch pad around
   // the shell; offset so the SHELL centre sits on the camera
   // centre, matching the overlay window math in IslandService.
   // The window itself is already centred on the anchor, so no
   // extra horizontal offset is applied here.
   Box(Modifier.fillMaxSize(),contentAlignment=Alignment.TopCenter){
    Box(Modifier.offset(y=(centerY-18.5f*scaleY2-22f).dp)){
     IslandPill(shown,prefs.idleMode,cut?.widthDp?:18f,
      cut?.heightDp?:18f,scaleX2,scaleY2,maxW,prefs.calibShape,
      prefs.glassBlur,anchor,centerY,screenWDp)}}}}
 override fun onResume(){
  super.onResume()
  // Launched with no secure lock set (keyguard not actually
  // locked), or unlocked while we were paused: the overlay
  // owns the pill now, this window must not linger on top --
  // hand back and remove the task so opening an app cannot
  // pop this activity back to the front.
  if(!getSystemService(KeyguardManager::class.java).isKeyguardLocked)
   finishToOverlay()}
 override fun onDestroy(){
  try{unregisterReceiver(unlock)}catch(e:Exception){}
  super.onDestroy()}}
