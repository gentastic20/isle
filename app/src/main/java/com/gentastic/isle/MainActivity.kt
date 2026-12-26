package com.gentastic.isle
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gentastic.isle.data.*
import com.gentastic.isle.service.IslandService
import com.gentastic.isle.ui.GlassBackdrop
import com.gentastic.isle.ui.GlassCard
import com.gentastic.isle.update.ReleaseInfo
import com.gentastic.isle.update.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity:ComponentActivity(){
 // Hoisted out of setContent so onNewIntent (screenshot script re-launches
 // with --activity-clear-top --activity-single-top) can switch tabs too.
 private var tab by mutableStateOf(0)
 private var showOnboarding by mutableStateOf(false)
 private fun hasPerm(p:String)=checkSelfPermission(p)==
  android.content.pm.PackageManager.PERMISSION_GRANTED
 private fun listenerOk()=Settings.Secure.getString(contentResolver,
  "enabled_notification_listeners")?.contains(packageName)==true
 private fun batteryOk()=try{getSystemService(android.os.PowerManager::class.java)
  .isIgnoringBatteryOptimizations(packageName)}catch(e:Exception){false}
 private fun runtimeMissing():List<String>{
  val want=mutableListOf(android.Manifest.permission.RECORD_AUDIO,
   android.Manifest.permission.ANSWER_PHONE_CALLS)
  if(android.os.Build.VERSION.SDK_INT>=33)
   want.add(android.Manifest.permission.POST_NOTIFICATIONS)
  return want.filter{!hasPerm(it)}}
 private fun allRequiredGranted()=Settings.canDrawOverlays(this)&&listenerOk()&&
  runtimeMissing().isEmpty()&&Updater.canInstall(this)&&batteryOk()
 // Liquid glass is always on with no screen capture, so there is
 // no consent flow, capture service or glass toggle to manage here.
 override fun onNewIntent(i:Intent){super.onNewIntent(i);setIntent(i);applyDemo(i)}
 // Debug-only demo/screenshot hook, e.g.:
 //   am start -n com.gentastic.isle/.MainActivity --ei tab 1 --es demo media
 // demo: media|search|peek|timer. No-op in release (DEBUG=false, R8 strips).
 private fun applyDemo(i:Intent?){
  if(!BuildConfig.DEBUG||i==null)return
  if(i.hasExtra("tab")){tab=i.getIntExtra("tab",0).coerceIn(0,2);showOnboarding=false}
  if(i.getStringExtra("demo")=="onboarding"){showOnboarding=true;return}
  val state:IslandState=when(i.getStringExtra("demo")?.lowercase()){
   "media"->IslandState.Media("Midnight City","M83",playing=true,art=null,pkg="",positionMs=65_000L,durationMs=245_000L)
   "search"->IslandState.Search
   "peek"->IslandState.Peek("Isle","Island demo peek — tap to expand",packageName,actions=emptyList())
   "timer"->IslandState.Timer(System.currentTimeMillis()+15*60_000L)
   "idle"->IslandState.Idle
   "call"->IslandState.Call("Santhi",packageName,true)
   "live"->IslandState.Live("12 min","MG Road · 3.2 km",packageName,42)
   else->return}
  startForegroundService(Intent(this,IslandService::class.java))
  IslandStore.expanded.value=false // each demo starts compact
  fun showDemo(){when(state){is IslandState.Search,is IslandState.Peek->
    IslandStore.showTransient(state);is IslandState.Idle->IslandStore.dismissTransient()
   else->IslandStore.setActivity(state)}}
  showDemo()
  // First service start races this: MediaRepo.refresh() with no live
  // session resets Media->Idle, and our own listener turns the FGS
  // notification into a Peek. Re-assert once the service has settled
  // (the peek's 4.5s dismiss only fires if it is still the state).
  Handler(Looper.getMainLooper()).postDelayed({showDemo()},1200)}
 // Auto-start whenever we come to foreground with permission granted
 // (covers: grant overlay in Settings -> back to Isle). No manual
 // Start tap needed; service onStartCommand re-attaches overlay.
 override fun onResume(){super.onResume()
  val prefs=Prefs(this)
  if(prefs.enabled&&Settings.canDrawOverlays(this))
   try{startForegroundService(Intent(this,IslandService::class.java))}catch(e:Exception){}}
 override fun onCreate(b:Bundle?){super.onCreate(b);val prefs=Prefs(this)
  // First launch: ask for every required permission up front, in one
  // guided flow. Upgraders who already granted everything skip it.
  showOnboarding=!prefs.onboarded&&!allRequiredGranted()
  applyDemo(intent)
  window.decorView.setOnApplyWindowInsetsListener{v,insets->
   CutoutStore.info.value=CutoutProbe.probe(this,insets.displayCutout);v.onApplyWindowInsets(insets)}
  setContent{MaterialTheme(colorScheme=darkColorScheme()){
   var update by remember{mutableStateOf<ReleaseInfo?>(null)}
   LaunchedEffect(Unit){
    if(prefs.autoUpdate){
     prefs.lastUpdateCheck=System.currentTimeMillis()
     val r=withContext(Dispatchers.IO){Updater.checkLatest()}
     if(r!=null)update=r}}
   GlassBackdrop(Modifier.fillMaxSize()){
    if(showOnboarding){Onboarding(prefs){showOnboarding=false}}
    else Scaffold(containerColor=Color.Transparent,bottomBar={
     // Translucent glass bar: backdrop colour shows through, with a
     // bright top edge fading to a faint counter-edge, like the cards.
     NavigationBar(containerColor=Color(0x8C101828),tonalElevation=0.dp,
      modifier=Modifier.border(1.dp,Brush.verticalGradient(listOf(
       Color.White.copy(alpha=0.55f),Color.White.copy(alpha=0.10f),
       Color.White.copy(alpha=0.28f))),RoundedCornerShape(0.dp))){
      listOf("Island","Updates","About").forEachIndexed{i,label->
       NavigationBarItem(tab==i,{tab=i},{Text(listOf("◉","⬇","♥")[i])},label={Text(label)})}}}){pad->
     Column(Modifier.padding(pad).padding(20.dp).verticalScroll(rememberScrollState()),
      verticalArrangement=Arrangement.spacedBy(16.dp)){
      Row(verticalAlignment=Alignment.CenterVertically){
       Image(painterResource(R.drawable.ic_launcher_foreground),"Isle logo",
        Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)))
       Spacer(Modifier.size(14.dp))
       Column{Text("Isle",fontSize=30.sp,fontWeight=FontWeight.Bold,color=Color.White)
        Text("v${Updater.currentVersion(this@MainActivity)} · liquid glass island",
         color=Color.White.copy(alpha=0.65f),fontSize=13.sp)}}
      update?.takeIf{Updater.isNewer(it.version,Updater.currentVersion(this@MainActivity))}
       ?.let{r->GlassCard(Modifier.fillMaxWidth()){Column{
       Text("Update available: ${r.tag}",color=Color.White,fontWeight=FontWeight.SemiBold,fontSize=17.sp)
       Spacer(Modifier.height(8.dp))
       val scope=rememberCoroutineScope();var busy by remember{mutableStateOf(false)}
       Button({if(!busy){busy=true;scope.launch{
        val f=withContext(Dispatchers.IO){Updater.download(this@MainActivity,r){}}
        busy=false;if(f!=null)Updater.install(this@MainActivity,f)
        else tab=1}}},enabled=!busy){
        Text(if(busy)"Downloading…" else "Download & install")}}}}
      when(tab){0->SettingsTab(prefs);1->UpdatesTab(prefs,update){update=it};else->AboutTab()}}}}}}}


 @Composable private fun PermRow(title:String,why:String,ok:Boolean,grant:()->Unit){
  Row(verticalAlignment=Alignment.CenterVertically){
   Column(Modifier.weight(1f)){
    Text(title,color=Color.White,fontSize=16.sp,fontWeight=FontWeight.SemiBold)
    Text(why,color=Color.White.copy(alpha=0.65f),fontSize=13.sp)}
   Spacer(Modifier.size(10.dp))
   Button(grant,enabled=!ok,colors=ButtonDefaults.buttonColors(
    containerColor=if(ok)Color(0xFF1E4620) else Color(0xFFD0BCFF),
    contentColor=if(ok)Color.White else Color(0xFF381E72),
    disabledContainerColor=Color(0xFF1E4620),disabledContentColor=Color.White)){
    Text(if(ok)"✓ Granted" else "Grant")}}}

 // First-launch flow: every permission Isle needs, asked in order.
 // One primary button always points at the next missing grant, so
 // returning from a Settings screen lands on the next step. Status
 // re-checks every second (Settings grants have no result callback).
 @Composable private fun Onboarding(prefs:Prefs,done:()->Unit){
  var tick by remember{mutableStateOf(0)}
  LaunchedEffect(Unit){while(true){tick++;kotlinx.coroutines.delay(1000)}}
  val overlayOk=remember(tick){Settings.canDrawOverlays(this@MainActivity)}
  val listenOk=remember(tick){listenerOk()}
  val runtimeOk=remember(tick){runtimeMissing().isEmpty()}
  val installOk=remember(tick){Updater.canInstall(this@MainActivity)}
  val battOk=remember(tick){batteryOk()}
  fun finish(){prefs.onboarded=true
   if(prefs.enabled&&Settings.canDrawOverlays(this@MainActivity))
    try{startForegroundService(Intent(this@MainActivity,IslandService::class.java))}catch(e:Exception){}
   done()}
  val next:Pair<String,()->Unit>?=when{
   !overlayOk->"Allow display over other apps" to {
    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
     Uri.parse("package:$packageName")))}
   !listenOk->"Allow notification access" to {
    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))}
   !runtimeOk->"Allow microphone, calls & notifications" to {
    requestPermissions(runtimeMissing().toTypedArray(),7)}
   !installOk->"Allow Isle to install updates" to {
    Updater.requestInstallPermission(this@MainActivity)}
   !battOk->"Allow unrestricted battery" to {
    try{startActivity(Intent(
     Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
     Uri.parse("package:$packageName")))}catch(e:Exception){
     startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))}}
   else->null}
  Column(Modifier.fillMaxSize().padding(20.dp)
   .verticalScroll(rememberScrollState()),
   verticalArrangement=Arrangement.spacedBy(16.dp)){
   Row(verticalAlignment=Alignment.CenterVertically){
    Image(painterResource(R.drawable.ic_launcher_foreground),"Isle logo",
     Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)))
    Spacer(Modifier.size(14.dp))
    Column{Text("Welcome to Isle",fontSize=28.sp,
      fontWeight=FontWeight.Bold,color=Color.White)
     Text("A few permissions, then it just works.",
      color=Color.White.copy(alpha=0.65f),fontSize=13.sp)}}
   GlassCard(Modifier.fillMaxWidth()){
    Column(verticalArrangement=Arrangement.spacedBy(16.dp)){
     PermRow("Display over other apps",
      "Draws the island on top of everything.",overlayOk){
      startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
       Uri.parse("package:$packageName")))}
     PermRow("Notification access",
      "Media, calls, timers and live activities come from here.",listenOk){
      startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))}
     PermRow("Microphone, calls & notifications",
      "Voice search, answering calls from the island, and its lockscreen presence.",runtimeOk){
      requestPermissions(runtimeMissing().toTypedArray(),7)}
     PermRow("Install updates",
      "So Isle can update itself in-app.",installOk){
      Updater.requestInstallPermission(this@MainActivity)}
     PermRow("Unrestricted battery",
      "Keeps the island alive across lock and unlock.",battOk){
      try{startActivity(Intent(
       Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
       Uri.parse("package:$packageName")))}catch(e:Exception){
       startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))}}}}
   if(next!=null)Button(next.second,Modifier.fillMaxWidth()){Text(next.first)}
   else Button({finish()},Modifier.fillMaxWidth()){Text("Done — start Isle")}
   TextButton({finish()},Modifier.fillMaxWidth()){
    Text("Skip for now",color=Color.White.copy(alpha=0.65f))}}}

 @Composable private fun ToggleRow(label:String,initial:Boolean,onChange:(Boolean)->Unit){
  var v by remember{mutableStateOf(initial)}
  Row(verticalAlignment=Alignment.CenterVertically){
   Text(label,Modifier.weight(1f),color=Color.White,fontSize=16.sp)
   Switch(v,{v=it;onChange(it)})}}

 @Composable private fun SettingsTab(prefs:Prefs){
  GlassCard(Modifier.fillMaxWidth()){Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
   ToggleRow("Island enabled",prefs.enabled){prefs.enabled=it
    if(it&&Settings.canDrawOverlays(this@MainActivity))
     try{startForegroundService(Intent(this@MainActivity,IslandService::class.java))}catch(e:Exception){}
    else if(!it)stopService(Intent(this@MainActivity,IslandService::class.java))}
   ToggleRow("Media",prefs.media){prefs.media=it}
   ToggleRow("Notification peeks",prefs.peeks){prefs.peeks=it}
   ToggleRow("Assistant blob (opt-in)",prefs.assistant){prefs.assistant=it}
   ToggleRow("Auto-check updates",prefs.autoUpdate){prefs.autoUpdate=it}
   ToggleRow("Real backdrop blur (Search)",prefs.glassBlur){prefs.glassBlur=it}
   Row(verticalAlignment=Alignment.CenterVertically){
    Text("Liquid glass: on",Modifier.weight(1f),
     color=Color.White,fontSize=16.sp)
    Text("●",color=Color(0xFF7EE2A8),fontSize=14.sp)}
   Text("Always on, no screen capture — ever. The island shell " +
    "stays black like Apple's, with a liquid-glass rim, specular " +
    "edge and sheen; the cards in this app are translucent glass " +
    "over the backdrop. Nothing to grant, nothing running in the " +
    "background to feed it.",
    color=Color.White.copy(alpha=0.65f),fontSize=13.sp)
   Text(if(try{getSystemService(android.view.WindowManager::class.java)
     .isCrossWindowBlurEnabled}catch(e:Exception){false})
    "Cross-window blur: on — Search also blurs the real backdrop behind the glass."
    else "Cross-window blur: off on this device (common on Samsung / Battery Saver) — Search uses the black glass shell instead. Liquid glass itself is unaffected.",
    color=Color.White.copy(alpha=0.65f),fontSize=13.sp)}}
  GlassCard(Modifier.fillMaxWidth()){Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
   Text("Idle size",color=Color.White,fontWeight=FontWeight.SemiBold,fontSize=17.sp)
   var mode by remember{mutableStateOf(prefs.idleMode)}
   Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
    listOf("camera" to "Fit camera","dynamic" to "Dynamic Island").forEach{(m,label)->
     val sel=mode==m
     Button({mode=m;prefs.idleMode=m},
      colors=ButtonDefaults.buttonColors(
       containerColor=if(sel)Color(0xFFD0BCFF) else Color.White.copy(alpha=0.12f),
       contentColor=if(sel)Color(0xFF381E72) else Color.White)){Text(label)}}}
   Text(if(mode=="camera")"Glass capsule hugging your camera. Grows when something happens."
    else "Normal Dynamic Island size glass pill, always visible.",
    color=Color.White.copy(alpha=0.65f),fontSize=13.sp)
   Text("Long-press the island for Search or Ask.",
    color=Color.White.copy(alpha=0.65f),fontSize=13.sp)}}
  var permTick by remember{mutableStateOf(0)}
  LaunchedEffect(Unit){while(true){permTick++;kotlinx.coroutines.delay(2000)}}
  val overlayOk=remember(permTick){Settings.canDrawOverlays(this@MainActivity)}
  val listenerOk=remember(permTick){
   Settings.Secure.getString(contentResolver,"enabled_notification_listeners")
    ?.contains(packageName)==true}
  val runtimeOk=remember(permTick){runtimeMissing().isEmpty()}
  val installOk=remember(permTick){Updater.canInstall(this@MainActivity)}
  val battOk=remember(permTick){batteryOk()}
  GlassCard(Modifier.fillMaxWidth()){Column(verticalArrangement=Arrangement.spacedBy(14.dp)){
   Text("Permissions",color=Color.White,fontWeight=FontWeight.SemiBold,fontSize=17.sp)
   Text(if(overlayOk&&listenerOk&&runtimeOk&&installOk&&battOk)
     "All set — island starts automatically."
    else "Grant them all and the island just works. No Start button needed.",
    color=Color.White.copy(alpha=0.65f),fontSize=13.sp)
   PermRow("Display over other apps","Draws the island on top of everything.",overlayOk){
    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
     Uri.parse("package:$packageName")))}
   PermRow("Notification access",
    "Media, calls, timers and live activities come from here.",listenerOk){
    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))}
   PermRow("Microphone, calls & notifications",
    "Voice search, answering calls, lockscreen presence.",runtimeOk){
    requestPermissions(runtimeMissing().toTypedArray(),7)}
   PermRow("Install updates","So Isle can update itself in-app.",installOk){
    Updater.requestInstallPermission(this@MainActivity)}
   PermRow("Unrestricted battery",
    "Keeps the island alive across lock and unlock.",battOk){
    try{startActivity(Intent(
     Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
     Uri.parse("package:$packageName")))}catch(e:Exception){
     startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))}}
   Button({startForegroundService(Intent(this@MainActivity,IslandService::class.java))}){
     Text("Restart island")}}}
  CalibrationCard(prefs)
  Text("Assistant: set Isle as default assistant in system settings to replace the Gemini pill with the blob. Trade-off: lose Hey Google hotword.",
   color=Color.White.copy(alpha=0.65f),fontSize=13.sp)}

 @Composable private fun CalibrationCard(prefs:Prefs){
  GlassCard(Modifier.fillMaxWidth()){Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
   Text("Camera calibration",color=Color.White,fontWeight=FontWeight.SemiBold,fontSize=17.sp)
   val cut by CutoutStore.info.collectAsState()
   val key=cut?.let{"_${it.displayId}_${it.rotation}"}?:""
   var cx by remember(key){mutableStateOf(prefs.calibX(key))}
   var cy by remember(key){mutableStateOf(prefs.calibY(key))}
   var cs by remember(key){mutableStateOf(prefs.calibScale(key))}
   Text(cut?.let{"Detected: ${it.type} hole ${it.widthDp.toInt()}x${it.heightDp.toInt()}dp at ${it.centerXDp.toInt()},${it.centerYDp.toInt()}dp"}?:"Detecting camera…",
    color=Color.White.copy(alpha=0.8f),fontSize=13.sp)
   Text("Drag a slider and the real island moves live. In the preview, align the black pill over the white camera ring.",
    color=Color.White.copy(alpha=0.65f),fontSize=13.sp)
   var shape by remember{mutableStateOf(prefs.calibShape)}
   // Preview = actual idle geometry (same formula as IslandPill):
   // black 37dp pill, width from hole*scale + shape padding, offset
   // by the sliders; white ring = fixed physical camera to align to.
   val holeMin=minOf(cut?.widthDp?:18f,cut?.heightDp?:18f)
   val pillW=((holeMin*cs).coerceIn(16f,26f)+
    if(shape=="capsule")44f else 24f)
   Box(Modifier.fillMaxWidth().height(90.dp).background(Color(0xFF1B2A22),RoundedCornerShape(16.dp)),
    contentAlignment=Alignment.Center){
    Box(Modifier.size(holeMin.dp).clip(CircleShape)
     .border(2.dp,Color.White,CircleShape))
    Box(Modifier.offset(x=cx.dp,y=cy.dp).width(pillW.dp).height(37.dp)
     .clip(RoundedCornerShape(50)).background(Color.Black)
     .border(1.dp,Color.White.copy(alpha=0.35f),RoundedCornerShape(50)),
     contentAlignment=Alignment.Center){
     Box(Modifier.size((holeMin*cs).coerceIn(10f,26f).dp)
      .clip(CircleShape).background(Color(0xFF222222))
      .border(1.dp,Color.White.copy(alpha=0.5f),CircleShape))}}
   Text("X offset ${cx.toInt()}dp",color=Color.White)
   Slider(cx,{cx=kotlin.math.round(it);prefs.setCalibX(cx,key)},valueRange=-24f..24f)
   Text("Y offset ${cy.toInt()}dp",color=Color.White)
   Slider(cy,{cy=kotlin.math.round(it);prefs.setCalibY(cy,key)},valueRange=-12f..12f)
   Text("Size ${(cs*100).toInt()}%",color=Color.White)
   Slider(cs,{cs=it;prefs.setCalibScale(it,key)},valueRange=0.7f..1.4f)
   Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
    Button({shape=if(shape=="circle")"capsule" else "circle";prefs.calibShape=shape}){Text("Shape: $shape")}
    var opening by remember{mutableStateOf(prefs.opening)}
    Button({opening=when(opening){"auto"->"left";"left"->"right";"right"->"centre";else->"auto"};prefs.opening=opening}){Text("Opens: $opening")}}
   Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
    Button({cx=0f;cy=0f;cs=1f;prefs.resetCalibration(key)}){Text("Auto reset")}
    var done by remember{mutableStateOf(prefs.calibrated)}
    Button({done=true;prefs.calibrated=true}){Text(if(done)"Calibrated ✓" else "Done")}}}}}

 @Composable private fun UpdatesTab(prefs:Prefs,release:ReleaseInfo?,
  onRelease:(ReleaseInfo?)->Unit){
  val ctx=LocalContext.current
  val scope=rememberCoroutineScope()
  var checking by remember{mutableStateOf(false)}
  var progress by remember{mutableStateOf<Float?>(null)}
  var downloaded by remember{mutableStateOf<File?>(null)}
  fun check(){if(checking)return;checking=true
   scope.launch{val r=withContext(Dispatchers.IO){Updater.checkLatest()}
    prefs.lastUpdateCheck=System.currentTimeMillis();checking=false
    if(r!=null)onRelease(r)}}
  // Always check on entering the tab — previously this tab kept its own
  // empty state, so the banner knew about v0.4 but no Download button
  // appeared here until Check was tapped manually.
  LaunchedEffect(Unit){check()}
  val newer=release!=null&&
   Updater.isNewer(release.version,Updater.currentVersion(ctx))
  GlassCard(Modifier.fillMaxWidth()){Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
   Text("Updates",color=Color.White,fontWeight=FontWeight.SemiBold,fontSize=18.sp)
   Text(when{checking&&release==null->"Checking GitHub Releases…"
     newer->"Update available: ${release!!.tag} (you're on v${Updater.currentVersion(ctx)})"
     release!=null->"You're up to date on v${Updater.currentVersion(ctx)} (${release.tag} is latest)."
     else->"You're on v${Updater.currentVersion(ctx)}. Couldn't reach GitHub yet."},
    color=Color.White.copy(alpha=0.85f),fontSize=14.sp)
   if(newer&&release!!.notes.isNotBlank())
    Text(release!!.notes.take(1200),color=Color.White.copy(alpha=0.75f),fontSize=13.sp)
   // Download / Install: always visible whenever an update exists.
   if(newer&&release!!.apkUrl!=null&&downloaded==null)
    Button({progress=0f
     scope.launch{val f=withContext(Dispatchers.IO){
       Updater.download(this@MainActivity,release!!){p->scope.launch{progress=p}}}
      progress=null;downloaded=f
      // Updater.download sets installStatus to the specific reason.
      if(f==null&&Updater.installStatus.value==null)
       Updater.installStatus.value="Download failed — try again."}},
     enabled=progress==null){Text("Download ${release!!.tag}")}
   if(newer&&release!!.apkUrl==null)
    Text("Release has no APK attached yet.",color=Color.White.copy(alpha=0.75f))
   progress?.let{p->if(p>=0f)LinearProgressIndicator(progress={p},Modifier.fillMaxWidth())
    else LinearProgressIndicator(Modifier.fillMaxWidth())}
   downloaded?.let{f->
    if(!Updater.canInstall(this@MainActivity))
     Button({Updater.requestInstallPermission(this@MainActivity)}){
      Text("Allow Isle to install updates")}
    Button({Updater.install(this@MainActivity,f)}){Text("Install update")}}
   Updater.installStatus.collectAsState().value?.let{msg->
    Text(msg,color=Color.White.copy(alpha=0.85f),fontSize=14.sp)}
   ToggleRow("Auto-check on launch",prefs.autoUpdate){prefs.autoUpdate=it}
   Button({check()},enabled=!checking){
    Text(if(checking)"Checking…" else "Check for updates")}
   Button({startActivity(Intent(Intent.ACTION_VIEW,
     Uri.parse("https://github.com/gentastic20/isle/releases")))}){Text("Open GitHub Releases")}}}}

 @Composable private fun AboutTab(){
  GlassCard(Modifier.fillMaxWidth()){Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
   Text("A liquid-glass dynamic island for Android. Media, calls, timers, live notifications — pulled from Android, presented our way. On-device only; the only network use is checking GitHub for updates.",
    color=Color.White.copy(alpha=0.9f),fontSize=15.sp)
   Text("Support",color=Color.White,fontWeight=FontWeight.SemiBold,fontSize=17.sp)
   Text("If this helped, buy me a coffee. UPI: gentastic@slc",color=Color.White)
   Image(painterResource(R.drawable.upi_qr),"Donate UPI QR",Modifier.size(220.dp))
   Text("Made by Gen · gentastic20",color=Color.White.copy(alpha=0.65f))}}}}
