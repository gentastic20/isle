package com.gentastic.isle.service
import android.accessibilityservice.AccessibilityService
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/**
 * Optional top-layer hosting for the island and the status
 * strip.
 *
 * Why this exists: TYPE_APPLICATION_OVERLAY windows layer
 * below the notification shade and below the keyguard, so
 * the island cannot draw over either, and a status-bar
 * replacement strip sits under the real status bar.
 * TYPE_ACCESSIBILITY_OVERLAY windows, available only to a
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
 * and it ignores every accessibility event. It reads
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
  // Rebuild the island windows at the top layer. The start
  // is a no-op beyond window hosting when the island is
  // disabled (IslandService checks its preference first).
  IslandService.start(this,IslandService.ACTION_HOSTING_CHANGED)}
 override fun onUnbind(intent:android.content.Intent?):Boolean{
  if(instance==this)instance=null
  // Fall back to the application overlay (and the lock pill
  // activity) so disabling this service never strands the
  // island on a layer that no longer exists.
  IslandService.start(this,IslandService.ACTION_HOSTING_CHANGED)
  return super.onUnbind(intent)}
 override fun onDestroy(){
  if(instance==this)instance=null
  super.onDestroy()}
 /** No-op by design: no content is retrieved and no event
  * is acted on. See the class header. */
 override fun onAccessibilityEvent(event:AccessibilityEvent?){}
 override fun onInterrupt(){}}
