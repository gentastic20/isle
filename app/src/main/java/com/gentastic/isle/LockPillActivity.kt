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
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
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
import com.gentastic.isle.ui.IslandPill

/** The lockscreen pill, for real this time (Gen S24: "Still no
 * pill in lockscreen"). TYPE_APPLICATION_OVERLAY windows are
 * layered UNDER the keyguard by the platform, so the overlay
 * pill can never appear there no matter how it is flagged --
 * that is why v0.12.1's lockscreen presence was only a Now Bar
 * notification at the bottom. The one surface a third-party app
 * may put over the lockscreen is an Activity with
 * showWhenLocked (the alarm-clock / incoming-call mechanism):
 * a fully transparent, non-touchable, top-anchored window that
 * renders the SAME IslandPill composable as the overlay, so
 * geometry, calibration, blur morphs and the empty-after-10s
 * rule are identical locked and unlocked. The keyguard itself
 * stays in place underneath: swipe/fingerprint/PIN unlock,
 * lockscreen widgets and the shade all keep working because
 * the window is FLAG_NOT_TOUCHABLE -- touches pass straight
 * through to the lockscreen. (Controls on the lockscreen are
 * the promoted Live Update / Now Bar's job; tapping through
 * to expand would fight the unlock gesture.)
 *
 * Launched by IslandService on screen-off / wake-while-locked.
 * Background-activity-launch is exempt for apps holding
 * SYSTEM_ALERT_WINDOW (granted in onboarding; Android docs
 * "Activity security"), and the lock Live Update also carries
 * this activity as its full-screen intent as a second route.
 * turnScreenOn is deliberately OFF: locking the phone must
 * never light the screen back up. Finishes the moment the
 * user unlocks (USER_PRESENT), handing back to the overlay. */
class LockPillActivity:ComponentActivity(){
 private val unlock=object:BroadcastReceiver(){
  override fun onReceive(c:Context,i:Intent){finish()}}
 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState)
  setShowWhenLocked(true)
  setTurnScreenOn(false)
  WindowCompat.setDecorFitsSystemWindows(window,false)
  window.setBackgroundDrawableResource(android.R.color.transparent)
  window.setDimAmount(0f)
  window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
   WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
   WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
   WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
  // Top band only: tall enough for the expanded card + morph
  // overshoot, transparent everywhere else. Non-touchable, so
  // the band never eats the shade pull or unlock swipe.
  val density=resources.displayMetrics.density
  window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
   (300*density).toInt())
  window.attributes=window.attributes.apply{
   gravity=Gravity.TOP or Gravity.CENTER_HORIZONTAL;x=0;y=0}
  registerReceiver(unlock,IntentFilter(Intent.ACTION_USER_PRESENT))
  setContent{
   val state by IslandStore.state.collectAsState()
   val primary by IslandStore.primary.collectAsState()
   val cut by CutoutStore.info.collectAsState()
   val prefs=remember{Prefs(this)}
   // Privacy on the lockscreen: notification peeks, Search and
   // the assistant never render over the keyguard. What shows
   // is the primary live activity (media/timer/live/call),
   // Apple transient alerts (Locked/Unlocked/charging), or
   // the bare empty idle capsule around the camera.
   val shown=when{
    state is IslandState.Alert->state
    primary!=null->primary!!
    else->IslandState.Idle}
   val key=cut?.let{"_${it.displayId}_${it.rotation}"}?:""
   val anchor=(cut?.anchorOffsetFromCenterDp?:0f)+prefs.calibX(key)
   val centerY=(cut?.centerYDp?:18f)+prefs.calibY(key)
   val scaleX=prefs.calibScaleX(key);val scaleY=prefs.calibScaleY(key)
   val screenWDp=resources.displayMetrics.widthPixels/
    resources.displayMetrics.density
   val maxW=minOf(371f,screenWDp-24f)
   // IslandPill's root carries its transparent touch pad around
   // the shell; offset so the SHELL centre sits on the camera
   // centre, matching the overlay window math in IslandService.
   Box(Modifier.fillMaxSize(),contentAlignment=Alignment.TopCenter){
    Box(Modifier.offset(x=anchor.dp,
     y=(centerY-18.5f*scaleY-22f).dp)){
     IslandPill(shown,prefs.idleMode,cut?.widthDp?:18f,
      cut?.heightDp?:18f,scaleX,scaleY,maxW,prefs.calibShape,
      prefs.glassBlur,anchor,centerY,screenWDp)}}}}
 override fun onResume(){
  super.onResume()
  // Launched with no secure lock set (keyguard not actually
  // locked), or unlocked while we were paused: the overlay
  // owns the pill now, this window must not linger on top.
  if(!getSystemService(KeyguardManager::class.java).isKeyguardLocked)
   finish()}
 override fun onDestroy(){
  try{unregisterReceiver(unlock)}catch(e:Exception){}
  super.onDestroy()}}
