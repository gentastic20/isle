package com.gentastic.isle
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gentastic.isle.data.*
import com.gentastic.isle.service.GlassCaptureService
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
 // Bumped when the MediaProjection consent sheet returns, so the
 // true-glass toggle re-reads its real state (grant or cancel).
 private var trueGlassTick by mutableStateOf(0)
 private val captureConsent=registerForActivityResult(
  ActivityResultContracts.StartActivityForResult()){res->
  val prefs=Prefs(this);trueGlassTick++
  val data=res.data
  if(res.resultCode==RESULT_OK&&data!=null){
   prefs.trueGlass=true
   try{GlassCaptureService.start(this,res.resultCode,data)}
   catch(e:Exception){
    GlassState.captureStatus.value="True glass could not start: ${e.message}"}}
  else{prefs.trueGlass=false
   GlassState.captureStatus.value=
    "True glass off — screen-capture grant declined."}}
 /** Opt-in TRUE liquid glass: Android's consent sheet, every
  * session (14+ single-use token). Nothing captures without it. */
 private fun requestTrueGlass(){
  try{
   val mpm=getSystemService(
    android.media.projection.MediaProjectionManager::class.java)
   val intent=if(android.os.Build.VERSION.SDK_INT>=34)
    mpm.createScreenCaptureIntent(
     android.media.projection.MediaProjectionConfig
      .createConfigForDefaultDisplay())
   else mpm.createScreenCaptureIntent()
   captureConsent.launch(intent)
  }catch(e:Exception){
   GlassState.captureStatus.value="True glass unavailable: ${e.message}"}}
 private fun stopTrueGlass(){
  Prefs(this).trueGlass=false
  GlassCaptureService.stop(this)
  GlassState.captureStatus.value="True glass off."}
 override fun onNewIntent(i:Intent){super.onNewIntent(i);setIntent(i);applyDemo(i)}
 // Debug-only demo/screenshot hook, e.g.:
 //   am start -n com.gentastic.isle/.MainActivity --ei tab 1 --es demo media
 // demo: media|search|peek|timer. No-op in release (DEBUG=false, R8 strips).
 private fun applyDemo(i:Intent?){
  if(!BuildConfig.DEBUG||i==null)return
  if(i.hasExtra("tab"))tab=i.getIntExtra("tab",0).coerceIn(0,2)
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
 override fun onCreate(b:Bundle?){super.onCreate(b);val prefs=Prefs(this);applyDemo(intent)
  if(android.os.Build.VERSION.SDK_INT>=33&&
   checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=
   android.content.pm.PackageManager.PERMISSION_GRANTED)
   requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),7)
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
    Scaffold(containerColor=Color.Transparent,bottomBar={
     NavigationBar(containerColor=Color(0xCC141824)){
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
    else if(!it){stopService(Intent(this@MainActivity,IslandService::class.java))
     GlassCaptureService.stop(this@MainActivity)}}
   ToggleRow("Media",prefs.media){prefs.media=it}
   ToggleRow("Notification peeks",prefs.peeks){prefs.peeks=it}
   ToggleRow("Assistant blob (opt-in)",prefs.assistant){prefs.assistant=it}
   ToggleRow("Auto-check updates",prefs.autoUpdate){prefs.autoUpdate=it}
   ToggleRow("Real backdrop blur (Search)",prefs.glassBlur){prefs.glassBlur=it}
   val captureActive by GlassState.captureActive.collectAsState()
   val captureStatus by GlassState.captureStatus.collectAsState()
   key(trueGlassTick,captureActive){
    ToggleRow("True liquid glass (screen capture)",captureActive){on->
     if(on)requestTrueGlass() else stopTrueGlass()}}
   Text("The real thing: Isle refracts the actual backdrop behind " +
    "the island, like Apple. Android asks for screen-capture " +
    "permission each session and shows its capture indicator; " +
    "only the top strip is used, on-device only, never stored " +
    "or sent. Off = black shell with glass rim.",
    color=Color.White.copy(alpha=0.65f),fontSize=13.sp)
   captureStatus?.let{Text(it,color=Color.White.copy(alpha=0.85f),
    fontSize=13.sp)}
   if(prefs.trueGlass&&!captureActive)
    Button({requestTrueGlass()}){
     Text("Start true liquid glass")}
   Text(if(try{getSystemService(android.view.WindowManager::class.java)
     .isCrossWindowBlurEnabled}catch(e:Exception){false})
    "Cross-window blur: ON on this device — Search refracts the real backdrop."
    else "Cross-window blur: OFF on this device (common on Samsung / Battery Saver) — black glass shell is the fallback.",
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
  GlassCard(Modifier.fillMaxWidth()){Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
   Text("Permissions",color=Color.White,fontWeight=FontWeight.SemiBold,fontSize=17.sp)
   Text(if(overlayOk&&listenerOk)"All set — island starts automatically."
    else "Grant both, then the island starts by itself. No Start button needed.",
    color=Color.White.copy(alpha=0.65f),fontSize=13.sp)
   Button({startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
     Uri.parse("package:$packageName")))},
    colors=ButtonDefaults.buttonColors(
     containerColor=if(overlayOk)Color(0xFF1E4620) else Color(0xFFD0BCFF),
     contentColor=if(overlayOk)Color.White else Color(0xFF381E72))){
     Text(if(overlayOk)"✓ Display over other apps" else "Allow display over other apps")}
   Button({startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))},
    colors=ButtonDefaults.buttonColors(
     containerColor=if(listenerOk)Color(0xFF1E4620) else Color(0xFFD0BCFF),
     contentColor=if(listenerOk)Color.White else Color(0xFF381E72))){
     Text(if(listenerOk)"✓ Notification access" else "Allow notification access")}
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
