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
import com.gentastic.isle.data.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import com.gentastic.isle.service.IslandService
class MainActivity:ComponentActivity(){
 override fun onCreate(b:Bundle?){super.onCreate(b);val prefs=Prefs(this)
  // Reliable cutout from the activity window insets; service reuses via CutoutStore.
  window.decorView.setOnApplyWindowInsetsListener{v,insets->
   CutoutStore.info.value=CutoutProbe.probe(this,insets.displayCutout);v.onApplyWindowInsets(insets)}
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
      Text("Camera calibration",style=MaterialTheme.typography.titleLarge)
      val cut by CutoutStore.info.collectAsState()
      val key=cut?.let{"_${it.displayId}_${it.rotation}"}?:""
      var cx by remember(key){mutableStateOf(prefs.calibX(key))}
      var cy by remember(key){mutableStateOf(prefs.calibY(key))}
      var cs by remember(key){mutableStateOf(prefs.calibScale(key))}
      Text(cut?.let{"Detected: ${it.type} hole ${it.widthDp.toInt()}x${it.heightDp.toInt()}dp at ${it.centerXDp.toInt()},${it.centerYDp.toInt()}dp"}?:"Detecting camera…")
      Text("Align the red circle so it disappears behind the camera; white ring just visible.")
      Box(Modifier.fillMaxWidth().height(90.dp).background(Color(0xFF111111),RoundedCornerShape(16.dp)),
       contentAlignment=Alignment.TopCenter){
       Box(Modifier.padding(top=(18+cy).dp).offset(x=cx.dp)
        .size((28*cs).dp).clip(if(prefs.calibShape=="capsule")RoundedCornerShape(50) else CircleShape)
        .background(Color.Red).border(2.dp,Color.White,
         if(prefs.calibShape=="capsule")RoundedCornerShape(50) else CircleShape))}
      Text("X offset ${cx.toInt()}dp");Slider(cx,{cx=it;prefs.setCalibX(it,key)},valueRange=-24f..24f,steps=47)
      Text("Y offset ${cy.toInt()}dp");Slider(cy,{cy=it;prefs.setCalibY(it,key)},valueRange=-24f..24f,steps=47)
      Text("Size ${(cs*100).toInt()}%");Slider(cs,{cs=it;prefs.setCalibScale(it,key)},valueRange=0.7f..1.4f)
      Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
       Button({prefs.calibShape=if(prefs.calibShape=="circle")"capsule" else "circle"}){Text("Shape: ${prefs.calibShape}")}
       Button({prefs.opening=when(prefs.opening){"auto"->"left";"left"->"right";"right"->"centre";else->"auto"}}){Text("Opens: ${prefs.opening}")}}
      Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
       Button({cx=0f;cy=0f;cs=1f;prefs.resetCalibration(key)}){Text("Auto reset")}
       Button({prefs.calibrated=true}){Text(if(prefs.calibrated)"Calibrated ✓" else "Done")}}
      Text("Assistant: set Isle as default assistant in system settings to replace Gemini pill with the blob. Trade-off: lose Hey Google hotword.")
     }else{
      Text("A liquid-glass dynamic island for Android. Media, calls, timers, live notifications — pulled from Android, presented our way. On-device only.")
      Text("Support",style=MaterialTheme.typography.titleLarge)
      Text("If this helped, buy me a coffee. UPI: gentastic@slc")
      Image(painterResource(R.drawable.upi_qr),"Donate UPI QR",Modifier.size(220.dp))
      Text("Made by Gen · gentastic20")
     }}}}}}}
