package com.gentastic.isle
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.gentastic.isle.data.Prefs
import com.gentastic.isle.service.IslandService
class MainActivity:ComponentActivity(){
 override fun onCreate(b:Bundle?){super.onCreate(b);val prefs=Prefs(this)
  setContent{MaterialTheme(colorScheme=darkColorScheme()){
   var tab by remember{mutableStateOf(0)}
   Scaffold(bottomBar={NavigationBar{
    NavigationBarItem(tab==0,{tab=0},{Text("Settings")},label={Text("Settings")})
    NavigationBarItem(tab==1,{tab=1},{Text("About")},label={Text("About")})}}){pad->
    Column(Modifier.padding(pad).padding(20.dp).verticalScroll(rememberScrollState()),
     verticalArrangement=Arrangement.spacedBy(14.dp)){
     Text("Isle",style=MaterialTheme.typography.headlineLarge)
     if(tab==0){
      var enabled by remember{mutableStateOf(prefs.enabled)}
      var media by remember{mutableStateOf(prefs.media)}
      var peeks by remember{mutableStateOf(prefs.peeks)}
      var assistant by remember{mutableStateOf(prefs.assistant)}
      Row{Text("Island enabled",Modifier.weight(1f));Switch(enabled,{enabled=it;prefs.enabled=it})}
      Row{Text("Media",Modifier.weight(1f));Switch(media,{media=it;prefs.media=it})}
      Row{Text("Notification peeks",Modifier.weight(1f));Switch(peeks,{peeks=it;prefs.peeks=it})}
      Row{Text("Assistant blob (opt-in)",Modifier.weight(1f));Switch(assistant,{assistant=it;prefs.assistant=it})}
      Button({startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:$packageName")))}){Text("Allow display over other apps")}
      Button({startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))}){
        Text("Allow notification access")}
      Button({startForegroundService(Intent(this@MainActivity,IslandService::class.java))}){
        Text("Start island")}
      Text("Assistant: set Isle as default assistant in system settings to replace Gemini pill with the blob. Trade-off: lose Hey Google hotword.")
     }else{
      Text("A liquid-glass dynamic island for Android. Media, calls, timers, live notifications — pulled from Android, presented our way. On-device only.")
      Text("Support",style=MaterialTheme.typography.titleLarge)
      Text("If this helped, buy me a coffee. UPI: gentastic@slc")
      Image(painterResource(R.drawable.upi_qr),"Donate UPI QR",Modifier.size(220.dp))
      Text("Made by Gen · gentastic20")
     }}}}}}}
