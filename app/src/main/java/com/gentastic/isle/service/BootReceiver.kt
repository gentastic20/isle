package com.gentastic.isle.service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.gentastic.isle.data.Prefs
/** Auto-start after reboot / app update (island was dead until the
 * Start button was tapped again). FGS-from-boot may be restricted on
 * some OEM builds -- wrapped; the notification-listener connect hook
 * is the reliable second path. */
class BootReceiver:BroadcastReceiver(){
 override fun onReceive(c:Context,i:Intent){
  val p=Prefs(c)
  if(p.enabled&&Settings.canDrawOverlays(c))
   try{c.startForegroundService(Intent(c,IslandService::class.java))}
   catch(e:Exception){}}}
