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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.gentastic.isle.data.CutoutStore
import com.gentastic.isle.data.IslandGeom
import com.gentastic.isle.data.IslandState
import com.gentastic.isle.data.IslandStore
import com.gentastic.isle.data.IslandWindowGeometry
import com.gentastic.isle.data.LockPillPolicy
import com.gentastic.isle.data.Prefs
import kotlin.math.roundToInt
import com.gentastic.isle.service.IslandService
import com.gentastic.isle.ui.IslandPill

/** The lockscreen pill. Overlay windows layer under the
 * keyguard, so the one surface an app may put over the
 * lockscreen is an activity shown when locked.
 *
 * Shape: only the compact pill, in a small transparent window
 * hugging the camera band, and only while a live activity
 * exists. Idle and transient alerts launch nothing and leave
 * the normal lockscreen completely alone; no banner card ever
 * renders here, so the clock and widgets below the band are
 * never covered. The window is not touchable, so shade pulls,
 * unlock swipes and widget taps pass straight through to the
 * lockscreen. It is focusable, deliberately: an unfocusable
 * window never receives the back gesture, which then goes to
 * the keyguard and the pill cannot be dismissed. Back
 * finishes this activity for the rest of the lock session and
 * reveals the plain lockscreen. Expanded and minimal are
 * forced off while locked. An incoming call renders as the
 * compact pill; answering stays with the dialer surface.
 *
 * Launched by the service when a live activity exists while
 * locked. Background launch is exempt for overlay-grant
 * holders, and the lock Live Update carries this activity as
 * its full-screen intent as a second route. The screen is
 * never turned on by locking.
 */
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
 private var lastLockFrame:IslandWindowGeometry.Frame?=null
 /** Size and position the compact band atomically: width,
  * height, x and y are written into the attributes before the
  * single assignment, with x derived from the cutout centre
  * (IslandWindowGeometry), so a late cutout probe or a
  * calibration change moves the whole band in one frame
  * instead of leaving the shell off-centre until unlock. The
  * band holds the compact shell plus a detached bubble and a
  * privacy circle, and nothing taller: its bottom edge sits
  * just below the shell, clear of the clock and widgets. */
 private fun applyLockFrame(){
  val prefs=Prefs(this)
  val cut=CutoutStore.info.value
  val key=cut?.let{"_${it.displayId}_${it.rotation}"}?:""
  val density=resources.displayMetrics.density
  val displayWidthPx=getSystemService(
   android.view.WindowManager::class.java)
   .maximumWindowMetrics.bounds.width()
  val screenWDp=displayWidthPx/density
  val anchorDp=(cut?.anchorOffsetFromCenterDp?:0f)+prefs.calibX(key)
  val centerYDp=(cut?.centerYDp?:18f)+prefs.calibY(key)
  val holeW=cut?.widthDp?:18f;val holeH=cut?.heightDp?:18f
  val scaleX=prefs.calibScaleX(key);val scaleY=prefs.calibScaleY(key)
  val compactW=IslandGeom.compactWidthDp(holeW,scaleX)
  val pillH=IslandGeom.pillHeightDp(holeH,scaleY)
  // Widest compact arrangement: detached bubble (width and
  // height exactly the pill height), then the detached
  // indicator disc (pill height scaled by the indicator-size
  // pref, clamped to its slider range).
  val indicatorDp=pillH*prefs.indSize.coerceIn(0.6f,1.4f)
  val rightExtra=IslandGeom.SIDE_GAP_DP+pillH+
   IslandGeom.SIDE_GAP_DP+indicatorDp
  val widthDp=minOf(screenWDp,
   IslandGeom.windowWidthDp(compactW,rightExtra))
  val heightDp=if(IslandStore.expanded.value)centerYDp+260f else centerYDp+pillH/2f+IslandGeom.TOUCH_BOTTOM_DP+6f
  val frame=IslandWindowGeometry.clampedFrame(
   displayWidthPx/2f+anchorDp*density,0,
   (widthDp*density).roundToInt(),
   (heightDp*density).roundToInt(),displayWidthPx)
  if(frame==lastLockFrame)return
  lastLockFrame=frame
  window.attributes=window.attributes.apply{
   gravity=Gravity.TOP or Gravity.LEFT
   x=frame.x;y=frame.y;width=frame.width;height=frame.height
   alpha=1f;dimAmount=0f;windowAnimations=0
   setBlurBehindRadius(0)}}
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
     if(IslandStore.expanded.value){IslandStore.expanded.value=false;return}
     IslandStore.lockPillDismissed=true
     // Tell the service in the same step, so the lock Live
     // Update comes down with the pill and neither surface is
     // relaunched or reposted this lock session.
     IslandService.start(this@LockPillActivity,
      IslandService.ACTION_LOCK_DISMISSED)
     finishAndRemoveTask()}})
  WindowCompat.setDecorFitsSystemWindows(window,false)
  window.setBackgroundDrawableResource(android.R.color.transparent)
  window.setDimAmount(0f)
  // Not touchable, but focusable. Every touch passes to the
  // keyguard; key and back-gesture events come here, which is
  // what makes back dismiss the pill instead of doing nothing
  // on the keyguard. No dim, no blur, transparent background:
  // the lockscreen clock, widgets and controls below the band
  // stay exactly as they are.
  window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
   WindowManager.LayoutParams.FLAG_DIM_BEHIND or
   WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
  // Touchable pill band; not touch-modal, so touches outside the
  // band go to the keyguard (unlock swipe, shortcuts). Outside
  // touches are watched only to collapse an expanded card.
  window.addFlags(WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
   WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
   WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
   WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
  window.setBackgroundDrawable(
   android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
  applyLockFrame()
  registerReceiver(unlock,IntentFilter(Intent.ACTION_USER_PRESENT))
  setContent{
   val primary by IslandStore.primary.collectAsState()
   val expanded by IslandStore.expanded.collectAsState()
   val minimal by IslandStore.minimal.collectAsState()
   val cut by CutoutStore.info.collectAsState()
   val prefs=remember{Prefs(this)}
   // Compact only on the lockscreen: never let a stale or
   // gesture-set expanded/minimal flag grow the pill over the
   // clock/widgets (the window is not touchable, so no lock
   // gesture can set them; this guards state carried in).
   LaunchedEffect(minimal){
    if(minimal)IslandStore.minimal.value=false}
   // Only the primary live activity renders here. Peeks,
   // transient alerts and the assistant never render over the
   // keyguard, so no banner card can cover the clock or
   // widgets; idle renders nothing at all.
   val raw=primary
   // Incoming call would render the big card; compact it.
   val shown=when{
    expanded&&raw!=null&&raw !is IslandState.Idle->raw
    raw is IslandState.Recording->raw
    else->IslandState.Locked(open=false)}
   // No live activity (ended while locked, or a launch that
   // raced its end): leave the normal lockscreen completely
   // alone instead of lingering as an idle band.
   // Padlock pill shows on every lock (unless dismissed);
   // live activities remain in system cards below.
   // Re-derive the band frame when the cutout probe lands or
   // calibration changes, in the same frame as the pill.
   SideEffect{applyLockFrame()}
   val key=cut?.let{"_${it.displayId}_${it.rotation}"}?:""
   val anchor=(cut?.anchorOffsetFromCenterDp?:0f)+prefs.calibX(key)
   val centerY=(cut?.centerYDp?:18f)+prefs.calibY(key)
   val scaleX2=prefs.calibScaleX(key);val scaleY2=prefs.calibScaleY(key)
   val density=resources.displayMetrics.density
   val screenWDp=getSystemService(
    android.view.WindowManager::class.java)
    .maximumWindowMetrics.bounds.width()/density
   val maxW=(screenWDp-32f).coerceAtLeast(240f)
   val pillH=IslandGeom.pillHeightDp(cut?.heightDp?:18f,scaleY2)
   // Offset so the shell centre sits on the camera centre,
   // matching the overlay math: the pill root carries its
   // touch pad above the shell, and the shell height comes
   // from the shared geometry, not a fixed half-height that
   // drifted when the cutout was taller than nominal. The
   // window is already centred on the anchor horizontally.
   Box(Modifier.fillMaxSize(),contentAlignment=Alignment.TopCenter){
    Box(Modifier.offset(
     y=(centerY-IslandGeom.TOUCH_TOP_DP-pillH/2f).dp)){
     IslandPill(shown,prefs.idleMode,cut?.widthDp?:18f,
      cut?.heightDp?:18f,scaleX2,scaleY2,maxW,prefs.calibShape,
      prefs.glassBlur,anchor,centerY,screenWDp)}}}}
 override fun onTouchEvent(e:android.view.MotionEvent):Boolean{
  if(e.action==android.view.MotionEvent.ACTION_OUTSIDE){
   IslandStore.expanded.value=false;return true}
  return super.onTouchEvent(e)}
 override fun onResume(){
  super.onResume()
  // Launched with no secure lock set (keyguard not actually
  // locked), or unlocked while we were paused: the overlay
  // owns the pill now, this window must not linger on top --
  // hand back and remove the task so opening an app cannot
  // pop this activity back to the front.
  if(IslandStore.lockPillDismissed)finishAndRemoveTask()
  else if(!getSystemService(KeyguardManager::class.java)
   .isKeyguardLocked)finishToOverlay()}
 override fun onDestroy(){
  try{unregisterReceiver(unlock)}catch(e:Exception){}
  super.onDestroy()}}
