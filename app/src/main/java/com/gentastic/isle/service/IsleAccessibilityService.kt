package com.gentastic.isle.service
import android.accessibilityservice.AccessibilityService
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/**
 * Optional top-layer hosting for the island.
 *
 * Why this exists: TYPE_APPLICATION_OVERLAY windows layer
 * below the notification shade and below the keyguard, so
 * the island cannot draw over either,  TYPE_ACCESSIBILITY_OVERLAY windows, available only to a
 * connected accessibility service, layer above the status
 * bar, the shade and the lockscreen. When the user enables
 * this service, IslandService hosts its windows through
 * here at that layer; when it is off, everything falls back
 * to the application overlay plus the lockscreen pill
 * activity, exactly as before.
 *
 * What this service deliberately does NOT do: it requests
 * no window content (canRetrieveWindowContent=false in the
 * config), no gestures, no interactive-window retrieval,
 * and it reads only the foreground package name from
 * window-state events (for suppression). It reads
 * nothing from the screen and performs no actions; its
 * only job is to lend IslandService a window layer. The
 * config declares no event types beyond the minimum the
 * platform requires, and onAccessibilityEvent is a no-op.
 *
 * Lifecycle: the system binds this service when the user
 * turns it on in Settings and unbinds it when they turn it
 * off. Connect/disconnect notify IslandService, which
 * rebuilds its windows at the new layer (state is kept in
 * the shared store, so nothing about the island resets).
 * If the island itself is disabled in preferences, this
 * service stays bound but hosts nothing.
 */
class IsleAccessibilityService:AccessibilityService(){
 companion object{
  /** The connected instance, or null. IslandService checks
   * this to choose its window type and host context. */
  @Volatile var instance:IsleAccessibilityService?=null
   private set
  val connected:Boolean get()=instance!=null}
 /** Window manager for accessibility-layer windows. Windows
  * of this type must be added through the accessibility
  * service's context, so IslandService creates its views
  * with this service as context while connected. */
 val hostWindowManager:WindowManager
  get()=getSystemService(WindowManager::class.java)
 override fun onServiceConnected(){
  super.onServiceConnected()
  instance=this
  com.gentastic.isle.data.IslandStore.accessibilityConnected=true
  // Rebuild the island windows at the top layer. The start
  // is a no-op beyond window hosting when the island is
  // disabled (IslandService checks its preference first).
  IslandService.start(this,IslandService.ACTION_HOSTING_CHANGED)}
 override fun onUnbind(intent:android.content.Intent?):Boolean{
  if(instance==this)instance=null
  com.gentastic.isle.data.IslandStore.accessibilityConnected=false
  // Fall back to the application overlay (and the lock pill
  // activity) so disabling this service never strands the
  // island on a layer that no longer exists.
  IslandService.start(this,IslandService.ACTION_HOSTING_CHANGED)
  return super.onUnbind(intent)}
 override fun onDestroy(){
  if(instance==this)instance=null
  com.gentastic.isle.data.IslandStore.accessibilityConnected=false
  super.onDestroy()}
 /** Window-state events only: the foreground package name
  * (no content, no text) feeds activity suppression, so
  * entering Settings/another app clears a stale usage-stats
  * latch immediately instead of hiding the pill there.
  * System UI (shade/keyguard) and Isle itself never count. */
 override fun onAccessibilityEvent(event:AccessibilityEvent?){
  if(event==null)return
  val pkg=event.packageName?.toString()?:return
  // Biometric surfaces: system UI only, keyword/class match,
  // nothing stored. A prompt window appearing starts the
  // scan animation; returning to a normal app finishes it.
  val text=(event.text.joinToString(" ")+" "+
   (event.contentDescription?.toString()?:""))
  when(com.gentastic.isle.data.BiometricDetect.classify(
   pkg,event.className?.toString()?:"",text)){
   com.gentastic.isle.data.BiometricDetect.Signal.Face->
    com.gentastic.isle.data.BiometricSession.scanning(
     com.gentastic.isle.data.IslandState.Biometric.Kind.Face)
   com.gentastic.isle.data.BiometricDetect.Signal.Fingerprint,
   com.gentastic.isle.data.BiometricDetect.Signal.Generic->
    com.gentastic.isle.data.BiometricSession.scanning(
     com.gentastic.isle.data.IslandState.Biometric.Kind.Fingerprint)
   com.gentastic.isle.data.BiometricDetect.Signal.Error->
    com.gentastic.isle.data.BiometricSession.error()
   com.gentastic.isle.data.BiometricDetect.Signal.Cancelled->
    com.gentastic.isle.data.BiometricSession.cancelled()
   com.gentastic.isle.data.BiometricDetect.Signal.None->{
    if(event.eventType==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED&&
     pkg!=packageName&&pkg!="com.android.systemui"&&
     com.gentastic.isle.data.BiometricSession.active())
     com.gentastic.isle.data.BiometricSession.finished()}}
  if(event.eventType!=AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)return
  if(pkg==packageName||pkg=="com.android.systemui")return
  com.gentastic.isle.data.IslandStore.setForegroundPkg(pkg,
   com.gentastic.isle.data.ForegroundArbiter.Source.ACCESSIBILITY)}
 override fun onInterrupt(){}}
