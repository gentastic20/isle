package com.gentastic.isle.service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.gentastic.isle.data.Prefs
/** Auto-start after reboot / app update (island was dead until the
 * Start button was tapped again). Plain startService from a boot
 * receiver may be background-restricted on some builds -- wrapped;
 * the notification-listener connect hook (system rebinds it after
 * boot) is the reliable second path. No FGS, no notification. */
class BootReceiver:BroadcastReceiver(){
 override fun onReceive(c:Context,i:Intent){
  val p=Prefs(c)
  if(p.enabled&&Settings.canDrawOverlays(c))
   IslandService.start(c)}}
