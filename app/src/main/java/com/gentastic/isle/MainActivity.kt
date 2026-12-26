package com.gentastic.isle
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gentastic.isle.data.*
import com.gentastic.isle.service.IslandService
import com.gentastic.isle.ui.*
import com.gentastic.isle.update.ReleaseInfo
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import com.gentastic.isle.update.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * App UI in Apple iPhone design language: black background, large
 * titles, inset grouped lists with coloured icon tiles, green
 * switches, segmented controls, and a floating liquid-glass tab
 * bar (iOS 26). See ui/Ios.kt. The island overlay is separate.
 */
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
   // Samsung bare-extras timer: end unknowable, label+controls only.
   "timer-unknown"->IslandState.Timer(0L)
   "charging"->IslandState.Alert("Charging","85%")
   "idle"->IslandState.Idle
   "call"->IslandState.Call("Santhi",packageName,true)
   "live"->IslandState.Live("12 min","MG Road · 3.2 km",packageName,42)
   "assistant"->IslandState.Assistant("speaking","what's the weather like",
    "It's 24 degrees and clear in Durgapur, cooling to 17 tonight.",0.6f)
   else->return}
  IslandService.start(this)
  IslandStore.expanded.value=false // each demo starts compact
  fun showDemo(){when(state){is IslandState.Search,is IslandState.Peek,is IslandState.Assistant,is IslandState.Alert->
    IslandStore.showTransient(state);is IslandState.Idle->IslandStore.dismissTransient()
   else->IslandStore.setActivity(state)}}
  showDemo()
  // First service start races this: MediaRepo.refresh() with no live
  // session resets Media->Idle. Re-assert once the service has settled
  // (the peek's 4.5s dismiss only fires if it is still the state).
  Handler(Looper.getMainLooper()).postDelayed({showDemo()},1200)}
 // Auto-start whenever we come to foreground with permission granted
 // (covers: grant overlay in Settings -> back to Isle). No manual
 // Start tap needed; service onStartCommand re-attaches overlay.
 override fun onResume(){super.onResume()
  val prefs=Prefs(this)
  if(prefs.enabled&&Settings.canDrawOverlays(this))
   IslandService.start(this)}
 override fun onCreate(b:Bundle?){super.onCreate(b);val prefs=Prefs(this)
  // First launch: ask for every required permission up front, in one
  // guided flow. Upgraders who already granted everything skip it.
  showOnboarding=!prefs.onboarded&&!allRequiredGranted()
  applyDemo(intent)
  window.decorView.setOnApplyWindowInsetsListener{v,insets->
   CutoutStore.info.value=CutoutProbe.probe(this,insets.displayCutout);v.onApplyWindowInsets(insets)}
  setContent{MaterialTheme(colorScheme=darkColorScheme(
   primary=Ios.Blue,background=Ios.Bg,surface=Ios.Group,
   onBackground=Ios.Label,onSurface=Ios.Label)){
   var update by remember{mutableStateOf<ReleaseInfo?>(null)}
   LaunchedEffect(Unit){
    if(prefs.autoUpdate){
     prefs.lastUpdateCheck=System.currentTimeMillis()
     val r=withContext(Dispatchers.IO){Updater.checkLatest()}
     if(r!=null)update=r}}
   // Real liquid glass (BitChord/Kyant recipe): record the scrolling
   // content as a backdrop; the floating tab bar refracts it with
   // vibrancy -> blur -> lens. This is genuine refraction of pixels
   // behind the bar -- possible in-app because we own the backdrop.
   val backdrop=rememberLayerBackdrop{drawRect(Ios.Bg);drawContent()}
   Box(Modifier.fillMaxSize().background(Ios.Bg)){
    if(showOnboarding){Onboarding(prefs){showOnboarding=false}}
    else{
     Column(Modifier.fillMaxSize().layerBackdrop(backdrop).statusBarsPadding()
      .verticalScroll(rememberScrollState())
      .padding(horizontal=16.dp).padding(bottom=118.dp),
      verticalArrangement=Arrangement.spacedBy(28.dp)){
      IosLargeTitle(listOf("Island","Updates","About")[tab])
      update?.takeIf{Updater.isNewer(it.version,Updater.currentVersion(this@MainActivity))}
       ?.let{r->
        val scope=rememberCoroutineScope();var busy by remember{mutableStateOf(false)}
        IosGroup{
         IosRow(IosIconKind.Download,Ios.Blue,"Update available",
          "Isle ${r.tag} is ready to install")
         IosDivider()
         Box(Modifier.padding(16.dp)){
          IosButton(if(busy)"Downloading…" else "Download & Install",enabled=!busy){
           if(!busy){busy=true;scope.launch{
            val f=withContext(Dispatchers.IO){Updater.download(this@MainActivity,r){}}
            busy=false;if(f!=null)Updater.install(this@MainActivity,f)
            else tab=1}}}}}}
      when(tab){0->SettingsTab(prefs);1->UpdatesTab(prefs,update){update=it};else->AboutTab()}}
     // Floating liquid-glass tab bar, iOS 26 / BitChord recipe:
     // vibrancy + blur 8dp + lens 24/24 depthEffect, dark tint 0.40.
     // Selection is Apple's fluid blob: ONE glass pill that springs
     // between tabs, stretching with its own velocity (jelly squash),
     // squishing on press, growing while scrubbed -- and it can be
     // dragged across the bar, snapping to the nearest tab on release
     // exactly like iOS 26. Gen: glass was great, blob was missing.
     val barShape=RoundedCornerShape(32.dp)
     val density=androidx.compose.ui.platform.LocalDensity.current
     val blurPx=with(density){8.dp.toPx()};val lensPx=with(density){24.dp.toPx()}
     val blobLensPx=with(density){18.dp.toPx()}
     val blobBlurPx=with(density){2.dp.toPx()}
     val blobPos=remember{Animatable(tab.toFloat())}
     var dragIndex by remember{mutableStateOf<Int?>(null)}
     var pressed by remember{mutableStateOf(false)}
     var scrubbing by remember{mutableStateOf(false)}
     val barScope=rememberCoroutineScope()
     val blobSpring=spring<Float>(dampingRatio=0.78f,stiffness=330f)
     LaunchedEffect(tab){
      if(!scrubbing)blobPos.animateTo(tab.toFloat(),blobSpring)}
     val grow by animateFloatAsState(if(scrubbing)1.10f else 1f,
      spring(dampingRatio=0.65f,stiffness=350f),label="blobGrow")
     val squish by animateFloatAsState(if(pressed&&!scrubbing)0.96f else 1f,
      spring(dampingRatio=0.60f,stiffness=500f),label="blobSquish")
     Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
      .padding(horizontal=18.dp,vertical=10.dp).fillMaxWidth().height(62.dp)
      .then(if(android.os.Build.VERSION.SDK_INT>=33)
       Modifier.drawBackdrop(backdrop=backdrop,shape={barShape},
        effects={vibrancy();blur(blurPx)
         lens(lensPx,lensPx,depthEffect=true)},
        highlight={Highlight.Default},shadow={Shadow.Default},
        onDrawSurface={drawRect(Color(0xFF121212).copy(alpha=0.40f))})
       else Modifier.clip(barShape).background(Color(0xD11C1C1E)))
      .border(0.5.dp,Color.White.copy(alpha=0.10f),barShape)
      .padding(5.dp)){
      BoxWithConstraints(Modifier.fillMaxSize()){
       val itemW=maxWidth/3
       val itemWPx=constraints.maxWidth/3f
       // The blob itself: brighter glass lens over the same backdrop,
       // so content refracts through it as it travels. Position is a
       // layout-phase offset and stretch a draw-phase scale, both
       // reading the Animatable directly -- no recomposition per frame.
       val blobShape=RoundedCornerShape(27.dp)
       Box(Modifier.width(itemW).fillMaxHeight()
        .offset{IntOffset(
         kotlin.math.round(blobPos.value*itemWPx).toInt(),0)}
        .graphicsLayer{
         val v=kotlin.math.abs(blobPos.velocity)
         scaleX=(1f+(v*0.00045f).coerceAtMost(0.38f))*grow*squish
         scaleY=(1f-(v*0.00012f).coerceAtMost(0.10f))*grow*squish}
        .then(if(android.os.Build.VERSION.SDK_INT>=33)
         Modifier.drawBackdrop(backdrop=backdrop,shape={blobShape},
          effects={vibrancy();blur(blobBlurPx)
           lens(blobLensPx,blobLensPx,depthEffect=true)},
          highlight={Highlight.Default},shadow={Shadow.Default},
          onDrawSurface={drawRect(Color.White.copy(alpha=0.14f))})
         else Modifier.clip(blobShape)
          .background(Color.White.copy(alpha=0.16f))
          .border(0.5.dp,Color.White.copy(alpha=0.20f),blobShape)))
       Row(Modifier.fillMaxSize(),
        verticalAlignment=Alignment.CenterVertically){
        val items=listOf(
         Triple("Island",IosIconKind.Island,0),
         Triple("Updates",IosIconKind.Download,1),
         Triple("About",IosIconKind.Heart,2))
        items.forEach{(label,kind,i)->
         val sel=(dragIndex?:tab)==i
         val tint by animateColorAsState(
          if(sel)Ios.Blue else Ios.Secondary,tween(220),label="tabTint")
         val iconScale by animateFloatAsState(if(sel)1.12f else 1f,
          spring(dampingRatio=0.65f,stiffness=400f),label="tabIcon")
         Column(Modifier.weight(1f).fillMaxHeight(),
          horizontalAlignment=Alignment.CenterHorizontally,
          verticalArrangement=Arrangement.Center){
          IosGlyph(kind,tint,Modifier.size(25.dp).graphicsLayer{
           scaleX=iconScale;scaleY=iconScale})
          Text(label,color=tint,fontSize=10.sp,
           lineHeight=12.sp,letterSpacing=0.12.sp,
           fontWeight=FontWeight.Medium)}}}
       // One gesture surface for the whole bar: tap selects, drag
       // scrubs the blob under the finger (Apple behaviour), release
       // springs it onto the nearest tab.
       Box(Modifier.fillMaxSize().pointerInput(itemWPx){
        awaitPointerEventScope{
         while(true){
          val down=awaitFirstDown();val startX=down.position.x
          // awaitPointerEventScope is @RestrictsSuspension: only its
          // own members may suspend inside it, so Animatable's
          // stop()/snapTo() cannot be called directly here. Route
          // them through barScope (Main dispatcher, same as pointer
          // events): the queued stop/snap runs when this loop next
          // suspends on awaitPointerEvent, before the next frame,
          // and launch order preserves stop -> snaps -> release
          // animateTo sequencing.
          pressed=true;barScope.launch{blobPos.stop()}
          var dragging=false
          while(true){
           val change=awaitPointerEvent().changes
            .firstOrNull{it.id==down.id}?:break
           // No changedToUpOrCanceled() in Compose UI: an up or a
           // cancel both arrive with pressed=false (the standard
           // waitForUp pattern), so that is the release test.
           if(!change.pressed){
            val target=if(dragging)(dragIndex?:tab)
             else (startX/itemWPx).toInt().coerceIn(0,2)
            tab=target;dragIndex=null;pressed=false;scrubbing=false
            barScope.launch{blobPos.animateTo(target.toFloat(),blobSpring)}
            break}
           val x=change.position.x
           if(!dragging&&kotlin.math.abs(x-startX)>viewConfiguration.touchSlop){
            dragging=true;scrubbing=true}
           if(dragging){
            change.consume()
            val pos=(x/itemWPx-0.5f).coerceIn(0f,2f)
            dragIndex=kotlin.math.round(pos).toInt()
            barScope.launch{blobPos.snapTo(pos)}}}}}})}}}}}}}

 @Composable private fun AppIcon(size:androidx.compose.ui.unit.Dp){
  Image(painterResource(R.drawable.ic_launcher_foreground),"Isle",
   Modifier.size(size).clip(RoundedCornerShape(size*0.24f)))}

 @Composable private fun PermRow(kind:IosIconKind,tile:Color,title:String,
  why:String,ok:Boolean,grant:()->Unit){
  IosRow(kind,tile,title,why,
   value=if(ok)"✓" else "Grant",
   valueColor=if(ok)Ios.Green else Ios.Blue,
   chevron=!ok,onClick=if(ok)null else grant)}

 // First-launch flow, Apple welcome-sheet style: app icon, large
 // title, feature list of every permission Isle needs, one primary
 // button that always points at the next missing grant.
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
    IslandService.start(this@MainActivity)
   done()}
  fun grantOverlay(){startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
   Uri.parse("package:$packageName")))}
  fun grantListener(){startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))}
  fun grantRuntime(){requestPermissions(runtimeMissing().toTypedArray(),7)}
  fun grantInstall(){Updater.requestInstallPermission(this@MainActivity)}
  fun grantBattery(){try{startActivity(Intent(
    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
    Uri.parse("package:$packageName")))}catch(e:Exception){
    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))}}
  val next:Pair<String,()->Unit>?=when{
   !overlayOk->"Allow Display Over Other Apps" to {grantOverlay()}
   !listenOk->"Allow Notification Access" to {grantListener()}
   !runtimeOk->"Allow Microphone, Calls & Notifications" to {grantRuntime()}
   !installOk->"Allow Isle to Install Updates" to {grantInstall()}
   !battOk->"Allow Unrestricted Battery" to {grantBattery()}
   else->null}
  val grantedCount=listOf(overlayOk,listenOk,runtimeOk,installOk,battOk).count{it}
  Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
   .padding(horizontal=24.dp)){
   Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
    horizontalAlignment=Alignment.CenterHorizontally){
    Spacer(Modifier.height(36.dp))
    AppIcon(84.dp)
    Spacer(Modifier.height(20.dp))
    Text(buildAnnotatedString{
      append("Welcome to ")
      withStyle(SpanStyle(fontFamily=IsleScript,fontSize=42.sp,
       fontWeight=FontWeight.Normal)){append("isle")}},
     color=Ios.Label,fontSize=32.sp,
     fontWeight=FontWeight.Bold,letterSpacing=(-0.5).sp,textAlign=TextAlign.Center)
    Spacer(Modifier.height(8.dp))
    Text("A few permissions, then it just works.\n$grantedCount of 5 granted",
     color=Ios.Secondary,fontSize=15.sp,lineHeight=20.sp,textAlign=TextAlign.Center)
    Spacer(Modifier.height(30.dp))
    IosGroup{
     PermRow(IosIconKind.Layers,Ios.Indigo,"Display Over Other Apps",
      "Draws the island on top of everything.",overlayOk){grantOverlay()}
     IosDivider()
     PermRow(IosIconKind.Bell,Ios.Red,"Notification Access",
      "Media, calls, timers and live activities come from here.",listenOk){grantListener()}
     IosDivider()
     PermRow(IosIconKind.Mic,Ios.Orange,"Microphone, Calls & Notifications",
      "Voice search, answering calls from the island, and its lockscreen presence.",runtimeOk){grantRuntime()}
     IosDivider()
     PermRow(IosIconKind.Install,Ios.Blue,"Install Updates",
      "So Isle can update itself in-app.",installOk){grantInstall()}
     IosDivider()
     PermRow(IosIconKind.Battery,Ios.Green,"Unrestricted Battery",
      "Keeps the island alive across lock and unlock.",battOk){grantBattery()}}
    Spacer(Modifier.height(16.dp))}
   if(next!=null)IosButton(next.first){next.second()}
   else IosButton("Done — Start Isle"){finish()}
   IosPlainButton("Skip for Now",color=Ios.Secondary,inset=0.dp){finish()}
   Spacer(Modifier.height(8.dp))}}

 @Composable private fun SettingsTab(prefs:Prefs){
  // Profile-style hero card, like the top of iOS Settings.
  IosGroup{
   Row(Modifier.fillMaxWidth().padding(16.dp),
    verticalAlignment=Alignment.CenterVertically){
    AppIcon(60.dp)
    Spacer(Modifier.width(14.dp))
    Column(Modifier.weight(1f)){
     IsleWordmark(30.sp)
     Text("Version ${Updater.currentVersion(this@MainActivity)} · Liquid Glass",
      color=Ios.Secondary,fontSize=13.sp)}
    Text("●",color=Ios.Green,fontSize=12.sp)}}
  IosGroup(header="Island",
   footer="The island is flat opaque black like Apple's Dynamic Island — no rim, no boundary. Liquid glass lives in-app and on Search, no screen capture, ever."){
   IosToggleRow(IosIconKind.Island,Color(0xFF000000),"Island",null,prefs.enabled){prefs.enabled=it
    if(it&&Settings.canDrawOverlays(this@MainActivity))
     IslandService.start(this@MainActivity)
    else if(!it)stopService(Intent(this@MainActivity,IslandService::class.java))}
   IosDivider()
   IosToggleRow(IosIconKind.Music,Ios.Pink,"Media",null,prefs.media){prefs.media=it}
   IosDivider()
   IosToggleRow(IosIconKind.Bell,Ios.Red,"Notification Peeks",null,prefs.peeks){prefs.peeks=it}
   IosDivider()
   IosToggleRow(IosIconKind.Sparkle,Ios.Purple,"Assistant Blob",
    "Replace the Gemini pill with the blob",prefs.assistant){prefs.assistant=it}}
  AssistantCard(prefs)
  var mode by remember{mutableStateOf(prefs.idleMode)}
  IosGroup(header="Appearance",
   footer=if(try{getSystemService(android.view.WindowManager::class.java)
     .isCrossWindowBlurEnabled}catch(e:Exception){false})
    "Cross-window blur is on — Search also blurs the real backdrop behind the glass."
    else "Cross-window blur is off on this device (common on Samsung / Battery Saver) — Search uses the black glass shell instead. Liquid glass itself is unaffected."){
   Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
    Text("Idle Size",color=Ios.Label,fontSize=17.sp)
    IosSegmented(listOf("Fit Camera","Dynamic Island"),
     if(mode=="camera")0 else 1){i->
     mode=if(i==0)"camera" else "dynamic";prefs.idleMode=mode}
    Text(if(mode=="camera")"Black capsule hugging your camera. Grows when something happens."
     else "Normal Dynamic Island size, flat black, always visible.",
     color=Ios.Secondary,fontSize=13.sp,lineHeight=18.sp)}
   IosDivider(inset=16.dp)
   IosRow(IosIconKind.Drop,Ios.Teal,"Liquid Glass",value="On")
   IosDivider()
   IosToggleRow(IosIconKind.Waveform,Ios.Indigo,"Real Backdrop Blur",
    "Blur behind Search where supported",prefs.glassBlur){prefs.glassBlur=it}}
  var permTick by remember{mutableStateOf(0)}
  LaunchedEffect(Unit){while(true){permTick++;kotlinx.coroutines.delay(2000)}}
  val overlayOk=remember(permTick){Settings.canDrawOverlays(this@MainActivity)}
  val listenOk=remember(permTick){listenerOk()}
  val runtimeOk=remember(permTick){runtimeMissing().isEmpty()}
  val installOk=remember(permTick){Updater.canInstall(this@MainActivity)}
  val battOk=remember(permTick){batteryOk()}
  IosGroup(header="Permissions",
   footer=if(overlayOk&&listenOk&&runtimeOk&&installOk&&battOk)
     "All set — the island starts automatically."
    else "Grant them all and the island just works. No Start button needed."){
   PermRow(IosIconKind.Layers,Ios.Indigo,"Display Over Other Apps",
    "Draws the island on top of everything.",overlayOk){
    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
     Uri.parse("package:$packageName")))}
   IosDivider()
   PermRow(IosIconKind.Bell,Ios.Red,"Notification Access",
    "Media, calls, timers and live activities come from here.",listenOk){
    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))}
   IosDivider()
   PermRow(IosIconKind.Mic,Ios.Orange,"Microphone, Calls & Notifications",
    "Voice search, answering calls, lockscreen presence.",runtimeOk){
    requestPermissions(runtimeMissing().toTypedArray(),7)}
   IosDivider()
   PermRow(IosIconKind.Install,Ios.Blue,"Install Updates",
    "So Isle can update itself in-app.",installOk){
    Updater.requestInstallPermission(this@MainActivity)}
   IosDivider()
   PermRow(IosIconKind.Battery,Ios.Green,"Unrestricted Battery",
    "Keeps the island alive across lock and unlock.",battOk){
    try{startActivity(Intent(
     Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
     Uri.parse("package:$packageName")))}catch(e:Exception){
     startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))}}
   IosDivider(inset=16.dp)
   // Real restart: ACTION_RESTART makes the service tear down and
   // rebuild the overlay (plain startService on the
   // running service was a no-op -- Gen: "doesn't work"). Label
   // flips as feedback; the island also flashes a confirmation.
   var restartLabel by remember{mutableStateOf("Restart Island")}
   IosPlainButton(restartLabel){
    if(!Settings.canDrawOverlays(this@MainActivity)){
     restartLabel="Grant Overlay First"
     startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
      Uri.parse("package:$packageName")))}
    else{
     prefs.enabled=true
     try{IslandService.start(this@MainActivity,IslandService.ACTION_RESTART)
      restartLabel="Restarted ✓"
      Handler(Looper.getMainLooper()).postDelayed(
       {restartLabel="Restart Island"},2000)}
     catch(e:Exception){restartLabel="Restart Failed"}}}}
  CalibrationCard(prefs)
  Text("Long-press the island for Search or Ask.",
   color=Ios.Secondary,fontSize=13.sp,lineHeight=18.sp,
   modifier=Modifier.padding(horizontal=16.dp))}


 @Composable private fun AssistantCard(prefs:Prefs){
  var key by remember{mutableStateOf(prefs.geminiKey)}
  // ROLE_ASSISTANT is requestable=false in roles.xml, so
  // createRequestRoleIntent() silently finishes RESULT_CANCELED
  // with zero UI -- the old button literally did nothing on
  // Gen's S24. The only route is the system picker: voice-input
  // settings lands on the Digital assistant chooser (Samsung
  // handles it), default-apps list is the fallback. Status is
  // polled like permissions so the row flips to Isle on return.
  fun checkDefault():Boolean=try{
   getSystemService(android.app.role.RoleManager::class.java)
    ?.isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT)==true||
   Settings.Secure.getString(contentResolver,"voice_interaction_service")
    ?.startsWith(packageName)==true}catch(e:Exception){false}
  var tick by remember{mutableStateOf(0)}
  LaunchedEffect(Unit){while(true){tick++;kotlinx.coroutines.delay(1000)}}
  val isDefault=remember(tick){checkDefault()}
  var hint by remember{mutableStateOf<String?>(null)}
  IosGroup(header="Assistant",
   footer="Isle answers from the island: timers, alarms, flashlight, apps, music, navigation and volume run on-device. Questions go to Gemini with your own free API key (aistudio.google.com/apikey) — Isle can't borrow the Gemini app's account. Trade-off of being default assistant: no Hey Google hotword.") {
   IosRow(IosIconKind.Sparkle,Ios.Purple,"Default Assistant",
    value=if(isDefault)"Isle" else "Not Isle")
   IosDivider(inset=16.dp)
   IosPlainButton(if(isDefault)"Assistant Settings" else "Make Isle the Assistant"){
    var opened=false
    for(a in listOf(Settings.ACTION_VOICE_INPUT_SETTINGS,
     Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS,
     Settings.ACTION_SETTINGS)){
     try{startActivity(Intent(a));opened=true;break}
     catch(e:Exception){}}
    hint=when{
     !opened->"Couldn't open Settings — go to Settings → Apps → "+
      "Choose default apps → Digital assistant app → Isle."
     isDefault->null
     else->"In Settings, tap Digital assistant app and pick Isle. "+
      "This row flips to Isle when it's done."}}
   if(hint!=null)Text(hint!!,color=Ios.Secondary,fontSize=13.sp,
    lineHeight=18.sp,
    modifier=Modifier.padding(horizontal=16.dp,vertical=4.dp))
   IosDivider(inset=16.dp)
   Column(Modifier.padding(horizontal=16.dp,vertical=12.dp),
    verticalArrangement=Arrangement.spacedBy(8.dp)){
    Text("Gemini API Key",color=Ios.Label,fontSize=17.sp)
    androidx.compose.foundation.text.BasicTextField(value=key,
     onValueChange={key=it.trim();prefs.geminiKey=key},singleLine=true,
     textStyle=androidx.compose.ui.text.TextStyle(color=Ios.Label,fontSize=15.sp),
     visualTransformation=
      androidx.compose.ui.text.input.PasswordVisualTransformation(),
     decorationBox={inner->
      Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
       .background(Ios.GroupElevated).padding(horizontal=12.dp,vertical=10.dp)){
       if(key.isEmpty())Text("Paste key — free from AI Studio",
        color=Ios.Secondary,fontSize=15.sp)
       inner()}})
    Text(if(key.isBlank())"No key yet: questions open the Gemini app instead."
     else "Key saved. Questions are answered in the island and spoken.",
     color=Ios.Secondary,fontSize=13.sp,lineHeight=18.sp)}
   IosDivider(inset=16.dp)
   IosPlainButton("Get a Free Gemini API Key"){
    try{startActivity(Intent(Intent.ACTION_VIEW,
     Uri.parse("https://aistudio.google.com/apikey")))}catch(e:Exception){}}}}

 @Composable private fun CalibrationCard(prefs:Prefs){
  val cut by CutoutStore.info.collectAsState()
  val key=cut?.let{"_${it.displayId}_${it.rotation}"}?:""
  var cx by remember(key){mutableStateOf(prefs.calibX(key))}
  var cy by remember(key){mutableStateOf(prefs.calibY(key))}
  var csx by remember(key){mutableStateOf(prefs.calibScaleX(key))}
  var csy by remember(key){mutableStateOf(prefs.calibScaleY(key))}
  var shape by remember{mutableStateOf(prefs.calibShape)}
  var opening by remember{mutableStateOf(prefs.opening)}
  var done by remember{mutableStateOf(prefs.calibrated)}
  // Preview = actual idle geometry (same formula as IslandPill):
  // black 37dp pill, width from hole*scale + shape padding, offset
  // by the sliders; white ring = fixed physical camera to align to.
  val holeMin=minOf(cut?.widthDp?:18f,cut?.heightDp?:18f)
  val pillW=((holeMin*csx).coerceIn(16f,26f)+
   if(shape=="capsule")44f else 24f)
  val pillH=37f*csy
  IosGroup(header="Camera Calibration",
   footer="Drag a slider and the real island moves live. In the preview, align the black pill over the white camera ring."){
   Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
    IosRow(IosIconKind.Camera,Ios.Gray,"Camera",
     cut?.let{"${it.type} hole ${it.widthDp.toInt()}×${it.heightDp.toInt()}dp at ${it.centerXDp.toInt()}, ${it.centerYDp.toInt()}dp"}
      ?:"Detecting…")
    Box(Modifier.fillMaxWidth().height(96.dp)
     .clip(RoundedCornerShape(12.dp)).background(Color(0xFF101410)),
     contentAlignment=Alignment.Center){
     Box(Modifier.size(holeMin.dp).clip(CircleShape)
      .border(2.dp,Color.White,CircleShape))
     Box(Modifier.offset(x=cx.dp,y=cy.dp).width(pillW.dp).height(pillH.dp)
      .clip(CircleShape).background(Color.Black)
      .border(0.5.dp,Color.White.copy(alpha=0.35f),CircleShape),
      contentAlignment=Alignment.Center){
      Box(Modifier.width((holeMin*csx).coerceIn(10f,26f).dp)
       .height((holeMin*csy).coerceIn(10f,26f).dp)
       .clip(CircleShape).background(Color(0xFF222222))
       .border(0.5.dp,Color.White.copy(alpha=0.5f),CircleShape))}}
    CalibSlider("X Offset","${cx.toInt()}dp",cx,-24f..24f){
     cx=kotlin.math.round(it);prefs.setCalibX(cx,key)}
    CalibSlider("Y Offset","${cy.toInt()}dp",cy,-12f..12f){
     cy=kotlin.math.round(it);prefs.setCalibY(cy,key)}
    CalibSlider("Horizontal Size","${(csx*100).toInt()}%",csx,0.7f..1.4f){
     csx=it;prefs.setCalibScaleX(it,key)}
    CalibSlider("Vertical Size","${(csy*100).toInt()}%",csy,0.7f..1.4f){
     csy=it;prefs.setCalibScaleY(it,key)}
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
     Text("Shape",color=Ios.Label,fontSize=17.sp)
     IosSegmented(listOf("Circle","Capsule"),if(shape=="circle")0 else 1){i->
      shape=if(i==0)"circle" else "capsule";prefs.calibShape=shape}}
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
     Text("Opens",color=Ios.Label,fontSize=17.sp)
     IosSegmented(listOf("Auto","Left","Right","Centre"),
      listOf("auto","left","right","centre").indexOf(opening).coerceAtLeast(0)){i->
      opening=listOf("auto","left","right","centre")[i];prefs.opening=opening}}
    Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
     Box(Modifier.weight(1f)){IosSecondaryButton("Auto Reset"){
      cx=0f;cy=0f;csx=1f;csy=1f;prefs.resetCalibration(key)}}
     Box(Modifier.weight(1f)){IosButton(if(done)"Calibrated ✓" else "Done"){
      done=true;prefs.calibrated=true}}}}}}

 @Composable private fun CalibSlider(label:String,value:String,v:Float,
  range:ClosedFloatingPointRange<Float>,onChange:(Float)->Unit){
  Column{
   Row(Modifier.fillMaxWidth()){
    Text(label,color=Ios.Label,fontSize=17.sp,modifier=Modifier.weight(1f))
    Text(value,color=Ios.Secondary,fontSize=17.sp)}
   Slider(v,onChange,valueRange=range,
    colors=SliderDefaults.colors(thumbColor=Color.White,
     activeTrackColor=Ios.Blue,inactiveTrackColor=Ios.Separator))}}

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
  val checkErr by Updater.checkError.collectAsState()
  Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally){
   AppIcon(76.dp)
   Spacer(Modifier.height(14.dp))
   IsleWordmark(32.sp)
   Text("Version ${Updater.currentVersion(ctx)}",color=Ios.Secondary,fontSize=15.sp)
   Spacer(Modifier.height(10.dp))
   Text(when{checking&&release==null->"Checking for updates…"
     newer->"Isle ${release!!.tag} is available."
     release!=null->"Isle is up to date."
     else->checkErr?:"Couldn't reach GitHub yet."},
    color=Ios.Secondary,fontSize=15.sp,textAlign=TextAlign.Center)}
  if(newer&&release!!.notes.isNotBlank())
   IosGroup(header="What's New"){
    Text(release!!.notes.take(1200),color=Ios.Label,fontSize=15.sp,
     lineHeight=21.sp,modifier=Modifier.padding(16.dp))}
  Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
   if(newer&&release!!.apkUrl!=null&&downloaded==null)
    IosButton("Download ${release!!.tag}",enabled=progress==null){
     progress=0f
     scope.launch{val f=withContext(Dispatchers.IO){
       Updater.download(this@MainActivity,release!!){p->scope.launch{progress=p}}}
      progress=null;downloaded=f
      // Updater.download sets installStatus to the specific reason.
      if(f==null&&Updater.installStatus.value==null)
       Updater.installStatus.value="Download failed — try again."}}
   if(newer&&release!!.apkUrl==null)
    Text("This release has no APK attached yet.",color=Ios.Secondary,
     fontSize=15.sp,textAlign=TextAlign.Center,
     modifier=Modifier.fillMaxWidth())
   progress?.let{p->if(p>=0f)LinearProgressIndicator(progress={p},
     Modifier.fillMaxWidth(),color=Ios.Blue,trackColor=Ios.Separator)
    else LinearProgressIndicator(Modifier.fillMaxWidth(),
     color=Ios.Blue,trackColor=Ios.Separator)}
   downloaded?.let{f->
    if(!Updater.canInstall(this@MainActivity))
     IosSecondaryButton("Allow Isle to Install Updates"){
      Updater.requestInstallPermission(this@MainActivity)}
    IosButton("Install Update"){Updater.install(this@MainActivity,f)}}
   Updater.installStatus.collectAsState().value?.let{msg->
    Text(msg,color=Ios.Secondary,fontSize=15.sp,textAlign=TextAlign.Center,
     modifier=Modifier.fillMaxWidth())}
   IosSecondaryButton(if(checking)"Checking…" else "Check for Updates",
    enabled=!checking){check()}}
  IosGroup{
   IosToggleRow(IosIconKind.Refresh,Ios.Blue,"Automatic Updates",
    "Check GitHub on launch",prefs.autoUpdate){prefs.autoUpdate=it}
   IosDivider()
   IosRow(IosIconKind.Globe,Ios.Gray,"GitHub Releases",chevron=true){
    startActivity(Intent(Intent.ACTION_VIEW,
     Uri.parse("https://github.com/gentastic20/isle/releases")))}}}

 @Composable private fun AboutTab(){
  Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally){
   AppIcon(84.dp)
   Spacer(Modifier.height(16.dp))
   IsleWordmark(38.sp)
   Text("Version ${Updater.currentVersion(this@MainActivity)}",
    color=Ios.Secondary,fontSize=15.sp)
   Spacer(Modifier.height(12.dp))
   Text("A liquid-glass dynamic island for Android. Media, calls, timers and live notifications — pulled from Android, presented our way. On-device only; the only network use is checking GitHub for updates.",
    color=Ios.Secondary,fontSize=15.sp,lineHeight=21.sp,
    textAlign=TextAlign.Center,modifier=Modifier.padding(horizontal=8.dp))}
  IosGroup{
   IosRow(IosIconKind.Info,Ios.Blue,"Developer",value="Gen")
   IosDivider()
   IosRow(IosIconKind.Globe,Ios.Gray,"GitHub",value="gentastic20",chevron=true){
    startActivity(Intent(Intent.ACTION_VIEW,
     Uri.parse("https://github.com/gentastic20/isle")))}
   IosDivider()
   IosRow(IosIconKind.Heart,Ios.Pink,"Support",value="gentastic@slc")}
  IosGroup(header="Buy Me a Coffee",
   footer="If Isle helped, scan to support development. UPI: gentastic@slc"){
   Box(Modifier.fillMaxWidth().padding(20.dp),contentAlignment=Alignment.Center){
    Image(painterResource(R.drawable.upi_qr),"Donate UPI QR",
     Modifier.size(210.dp).clip(RoundedCornerShape(16.dp)).background(Color.White)
      .padding(10.dp))}}
  Text("Made by Gen · gentastic20",color=Ios.Secondary,fontSize=13.sp,
   textAlign=TextAlign.Center,modifier=Modifier.fillMaxWidth())}
}
