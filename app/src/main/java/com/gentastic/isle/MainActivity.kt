package com.gentastic.isle
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Quantized cached blur for app microanimations: one effect object
 * per step, null once settled so no idle offscreen pass survives. */
private class MicroBlurCache{
 private var step=-1;private var effect:BlurEffect?=null
 fun effect(step:Int,radiusPx:Float):BlurEffect?{
  if(step<=0){this.step=-1;effect=null;return null}
  if(this.step!=step){
   this.step=step
   effect=BlurEffect(step*radiusPx,step*radiusPx,TileMode.Decal)}
  return effect}
}
/**
 * App UI in the iOS Settings design language: black background,
 * large titles, flat search field, inset grouped lists with
 * coloured icon tiles, green switches, segmented controls, flat
 * dark blue-text buttons (no liquid-glass buttons), Inter type,
 * and a floating liquid-glass tab bar. Pages are a real
 * HorizontalPager; the tab blob is derived from the pager
 * position so tab and page can never disagree. Scroll edges
 * dissolve into progressive blur. See ui/Ios.kt / ui/Glass.kt.
 * The island overlay is separate.
 */
// Inter for every Material text style (see ui/Ios.kt Inter).
private val InterTypography=Typography(
 displayLarge=Typography().displayLarge.copy(fontFamily=Inter),
 displayMedium=Typography().displayMedium.copy(fontFamily=Inter),
 displaySmall=Typography().displaySmall.copy(fontFamily=Inter),
 headlineLarge=Typography().headlineLarge.copy(fontFamily=Inter),
 headlineMedium=Typography().headlineMedium.copy(fontFamily=Inter),
 headlineSmall=Typography().headlineSmall.copy(fontFamily=Inter),
 titleLarge=Typography().titleLarge.copy(fontFamily=Inter),
 titleMedium=Typography().titleMedium.copy(fontFamily=Inter),
 titleSmall=Typography().titleSmall.copy(fontFamily=Inter),
 bodyLarge=Typography().bodyLarge.copy(fontFamily=Inter),
 bodyMedium=Typography().bodyMedium.copy(fontFamily=Inter),
 bodySmall=Typography().bodySmall.copy(fontFamily=Inter),
 labelLarge=Typography().labelLarge.copy(fontFamily=Inter),
 labelMedium=Typography().labelMedium.copy(fontFamily=Inter),
 labelSmall=Typography().labelSmall.copy(fontFamily=Inter))

class MainActivity:ComponentActivity(){
 // Hoisted out of setContent so onNewIntent (screenshot script re-launches
 // with --activity-clear-top --activity-single-top) can switch tabs too.
 private var tab by mutableStateOf(0)
 private val demoQueryState=mutableStateOf("")
 private var demoQuery by demoQueryState
 private val demoHandler=Handler(Looper.getMainLooper())
 private var showOnboarding by mutableStateOf(false)
 private var showLoading by mutableStateOf(false)
 private fun hasPerm(p:String)=checkSelfPermission(p)==
  android.content.pm.PackageManager.PERMISSION_GRANTED
 private fun listenerOk()=Settings.Secure.getString(contentResolver,
  "enabled_notification_listeners")?.contains(packageName)==true
 private fun usageOk()=Foreground.hasAccess(this)
 private fun accessibilityOk()=Settings.Secure.getString(contentResolver,
  Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)?.contains(packageName)==true
 private fun batteryOk()=try{getSystemService(android.os.PowerManager::class.java)
  .isIgnoringBatteryOptimizations(packageName)}catch(e:Exception){false}
 private fun runtimeMissing():List<String>{
  val want=mutableListOf(android.Manifest.permission.ANSWER_PHONE_CALLS,
   android.Manifest.permission.ACCESS_FINE_LOCATION,android.Manifest.permission.ACCESS_COARSE_LOCATION)
  if(android.os.Build.VERSION.SDK_INT>=33)
   want.add(android.Manifest.permission.POST_NOTIFICATIONS)
  return want.filter{!hasPerm(it)}}
 private fun allRequiredGranted()=Settings.canDrawOverlays(this)&&listenerOk()&&
  accessibilityOk()&&runtimeMissing().isEmpty()&&Updater.canInstall(this)&&batteryOk()&&usageOk()
 // Liquid glass is always on with no screen capture, so there is
 // no consent flow, capture service or glass toggle to manage here.
 override fun onNewIntent(i:Intent){super.onNewIntent(i);setIntent(i);applyDemo(i)}
 // Debug-only demo/screenshot hook, e.g.:
 //   am start -n com.gentastic.isle/.MainActivity --ei tab 1 --es demo media
 // demo: media|privacy|peek|timer. No-op in release (DEBUG=false, R8 strips).
 // Generated cover art for demo/screenshot media state, so shots
 // show real artwork instead of the placeholder tile. Debug-only
 // path (applyDemo is DEBUG-gated); no bundled copyrighted art.
 private fun demoArt():android.graphics.Bitmap{
  val b=android.graphics.Bitmap.createBitmap(512,512,android.graphics.Bitmap.Config.ARGB_8888)
  val c=android.graphics.Canvas(b);val p=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
  p.shader=android.graphics.LinearGradient(0f,0f,0f,512f,
   intArrayOf(0xFF1B2A6B.toInt(),0xFF7B2D8B.toInt(),0xFFFF7E47.toInt()),null,
   android.graphics.Shader.TileMode.CLAMP)
  c.drawRect(0f,0f,512f,512f,p);p.shader=null
  p.color=0xFFFFD166.toInt();c.drawCircle(256f,300f,105f,p)
  p.color=0xFF14102E.toInt()
  val hs=intArrayOf(150,230,180,300,210,260,160,240)
  for(k in hs.indices)c.drawRect(k*64f,(512-hs[k]).toFloat(),k*64f+58f,512f,p)
  p.color=0xCCFFFFFF.toInt()
  for(k in 0 until 40)c.drawCircle((k*137%512).toFloat(),(k*89%220).toFloat(),3f,p)
  return b}
 private fun applyDemo(i:Intent?){
  if(!BuildConfig.DEBUG||i==null)return
  if(i.hasExtra("tab")){tab=i.getIntExtra("tab",0).coerceIn(0,3);showOnboarding=false}
  demoQuery=when(i.getStringExtra("demo")){"settings-appearance"->"appearance";"settings-calibration"->"calibration";"settings-preset"->"preset";else->i.getStringExtra("query")?:""}
  // Each demo starts from a clean island. Activities stack by
  // priority and transients preempt, so without this a demo Call
  // (100) hid every later Live/Timer/Idle demo and a demo Peek
  // transient hid the Timer demo -- screenshots 07-09 and 12-15
  // were byte-identical and the visual gate verified nothing.
  fun clearDemo(){IslandStore.dismissTransient();IslandStore.clearFocus()
   IslandStore.removeActivity("media");IslandStore.removeActivity("timer")
   IslandStore.removeActivity("live")
   IslandStore.removeActivity("call:com.google.android.dialer");IslandStore.removeActivity("recording");IslandStore.removeActivity("voice-recording");IslandStore.removeActivity("locked");IslandStore.removeActivity("Alert");IslandStore.removeActivity("ringing");IslandStore.stackShown.value=false
   IslandStore.expanded.value=false;IslandStore.minimal.value=false}
  if(i.getStringExtra("demo")=="onboarding"){clearDemo();showOnboarding=true;return}
  val state:IslandState=when(i.getStringExtra("demo")?.lowercase()){
   "media"->IslandState.Media("Midnight City","M83",playing=!i.getBooleanExtra("minimal",false),art=demoArt(),pkg="com.spotify.music",positionMs=65_000L,durationMs=245_000L)
   "privacy"->IslandState.Idle
   "peek"->IslandState.Peek("Isle","Island demo peek — tap to expand",packageName,actions=emptyList())
   "timer"->IslandState.Timer(System.currentTimeMillis()+15*60_000L)
   // Samsung bare-extras timer: end unknowable, label+controls only.
   "timer-unknown"->IslandState.Timer(0L)
   "charging"->IslandState.Alert("Charging","85%")
   "idle"->IslandState.Idle
   "call"->IslandState.Call("Santhi","com.google.android.dialer",true)
   "call-ongoing"->IslandState.Call("Santhi","com.google.android.dialer",false,startedAtMs=System.currentTimeMillis()-2_400_000L)
   "stopwatch"->IslandState.Live("Stopwatch","4:01","com.google.android.deskclock",-1,subText="Stopwatch",startedAtMs=System.currentTimeMillis()-7_080L)
   "stopwatch-paused"->IslandState.Live("Stopwatch","0:09","com.google.android.deskclock",-1,paused=true,subText="Stopwatch",startedAtMs=System.currentTimeMillis()-9_420L)
   "live"->IslandState.Live("12 min","MG Road · 3.2 km",packageName,42)
   "maps"->IslandState.Live("Turn left toward MG Road","Arrive 9:12 pm","com.google.android.apps.maps",-1,headingText="Turn left toward MG Road",etaText="9:12 pm",etaLabel="Arrive 9:12 pm",distanceText="100 m",remainingText="3.2 km",routeProgress=42)
   "ringing"->IslandState.Ringing("Timer",packageName,alarm=false)
   "recording"->IslandState.Recording(0,startedAtMs=System.currentTimeMillis()-42_000L)
   "voice"->IslandState.Recording(0,startedAtMs=System.currentTimeMillis()-65_000L,voice=true)
   "dnd"->IslandState.Alert("Do Not Disturb","On","",kind="dnd")
   "flashlight"->IslandState.Alert("Flashlight on","","",kind="flashlight")
   "locked"->IslandState.Locked(false)
   "locked-open"->IslandState.Locked(true)
   "timer-privacy"->IslandState.Timer(System.currentTimeMillis()+15*60_000L)
   "media-long"->IslandState.Media("When The Moon Reaches For The Stars Tonight","Azumi Takahashi and the Atlantic Orchestra",playing=true,art=demoArt(),pkg="com.spotify.music",positionMs=65_000L,durationMs=245_000L)
   "face"->IslandState.Biometric(IslandState.Biometric.Kind.Face)
   "finger"->IslandState.Biometric(IslandState.Biometric.Kind.Fingerprint)
   "face-ok"->IslandState.Biometric(IslandState.Biometric.Kind.Face,IslandState.Biometric.Phase.Success)
   "finger-ok"->IslandState.Biometric(IslandState.Biometric.Kind.Fingerprint,IslandState.Biometric.Phase.Success)
   "picker"->IslandState.TimerPicker(900)
   "stack","multi"->IslandState.Idle
   "hello"->IslandState.Hello
   "silent"->IslandState.Alert("Silent","","","silent")
   "bluetooth"->IslandState.Alert("Bluetooth connected","","","bluetooth")
   "bluetooth-off"->IslandState.Alert("Bluetooth disconnected","","","bluetooth")
   "wifi"->IslandState.Alert("Wi-Fi connected","","","wifi")
   "clear"->IslandState.Idle
   "ring"->IslandState.Alert("Ring","","","ring")
   "vibrate"->IslandState.Alert("Vibrate","","","vibrate")
   else->return}
  if(i.getStringExtra("demo")=="clear"){
   IslandStore.demoMirror.value=false;clearDemo();return}
  if(i.hasExtra("landscapeAtCamera"))
   Prefs(this).landscapeAtCamera=
    i.getBooleanExtra("landscapeAtCamera",true)
  IslandStore.demoMirror.value=true
  IslandService.start(this)
  clearDemo() // each demo starts compact, nothing left over
  // Expanded/minimal are set directly, not by screenshot gestures:
  // touches starting in the status-bar strip belong to the system
  // shade on the emulator, so gesture-driven expanded shots stayed
  // compact or caught the shade. Applied inside showDemo because
  // showTransient resets expanded, and the delayed re-assert below
  // must not collapse an expanded demo either.
  fun showDemo(){
   if(i.getStringExtra("demo")=="privacy")
    IslandStore.setPrivacy(camera=true,mic=false,location=true)
   if(i.getStringExtra("demo")=="timer-privacy")
    IslandStore.setPrivacy(camera=false,mic=true,location=false)
   if(i.getStringExtra("demo")=="stack"||
    i.getStringExtra("demo")=="multi"){
    IslandStore.setActivity(IslandState.Media("Midnight City","M83",
     playing=true,art=demoArt(),pkg="com.spotify.music",positionMs=65_000L,durationMs=245_000L))
    IslandStore.setActivity(IslandState.Timer(
     System.currentTimeMillis()+15*60_000L))
    IslandStore.setActivity(IslandState.Recording(0,
     startedAtMs=System.currentTimeMillis()-42_000L))
    if(i.getStringExtra("demo")=="stack"){
     IslandStore.expanded.value=true
     IslandStore.stackShown.value=true}
    return}
   // Lit torch for the screenshot gate: the emulator has no
   // LED, so seed the store truth the card renders from.
   if(i.getStringExtra("demo")=="flashlight")
    IslandStore.torch.value=TorchInfo(on=true,level=7,maxLevel=10)
   when(state){is IslandState.Peek,is IslandState.Hello,is IslandState.Alert,is IslandState.TimerPicker,is IslandState.Biometric->
    IslandStore.showTransient(state);is IslandState.Idle->IslandStore.dismissTransient()
   else->IslandStore.setActivity(state)}
   if(i.getBooleanExtra("expanded",false))IslandStore.expanded.value=true
   if(i.getBooleanExtra("minimal",false))IslandStore.minimal.value=true}
  // Privacy demo dots must not leak into later demo shots.
  if(i.getStringExtra("demo")=="privacy")IslandStore.setPrivacy(camera=true,mic=false,location=true)
  else if(i.getStringExtra("demo")=="timer-privacy")
   IslandStore.setPrivacy(camera=false,mic=true,location=false)
  else IslandStore.setPrivacy(PrivacyState())
  showDemo()
  // First service start races this: MediaRepo.refresh() with no live
  // session resets Media->Idle. Re-assert once the service has settled
  // (the peek's 4.5s dismiss only fires if it is still the state).
  demoHandler.removeCallbacksAndMessages(null)
  demoHandler.postDelayed({showDemo()},1200)
  demoHandler.postDelayed({showDemo()},2600)}
 // Auto-start whenever we come to foreground with permission granted
 // (covers: grant overlay in Settings -> back to Isle). No manual
 // Start tap needed; service onStartCommand re-attaches overlay.
 override fun onResume(){super.onResume()
  val prefs=Prefs(this)
  // Prompt on every app open until every required grant lands
  // (demo/screenshot launches carry a tab extra and skip it).
  if(!intent.hasExtra("tab")&&!allRequiredGranted())showOnboarding=true
  if(prefs.enabled&&Settings.canDrawOverlays(this))
   IslandService.start(this)}
 override fun onCreate(b:Bundle?){super.onCreate(b);val prefs=Prefs(this)
  // Per-device fit runs on first setup and after every update:
  // the island is sized to this device's camera and that fit
  // becomes the device default (presets are kept).
  val ver=Updater.currentVersion(this)
  if(prefs.lastSeenVersion!=ver){
   prefs.fitToDevice();prefs.lastSeenVersion=ver}
  // First launch: ask for every required permission up front, in one
  // guided flow. Upgraders who already granted everything skip it.
  showOnboarding=!allRequiredGranted()
  // Animated loading only on a cold start (process was dead /
  // first launch), never on return from recents or a demo
  // relaunch. Content composes underneath, so the reveal is
  // instant when the animation lands.
  showLoading=b==null&&!intent.hasExtra("tab")
  applyDemo(intent)
  window.decorView.setOnApplyWindowInsetsListener{v,insets->
   CutoutStore.info.value=CutoutProbe.probe(this,insets.displayCutout);v.onApplyWindowInsets(insets)}
  setContent{MaterialTheme(typography=InterTypography,colorScheme=darkColorScheme(
   primary=Ios.Blue,background=Ios.Bg,surface=Ios.Group,
   onBackground=Ios.Label,onSurface=Ios.Label)){
   var update by remember{mutableStateOf<ReleaseInfo?>(null)}
   var updateProgress by remember{mutableStateOf(0f)}
   var downloadProgress by remember{mutableStateOf(0f)}
   var showUpdateNotification by remember{mutableStateOf(false)}
   LaunchedEffect(Unit){
    // Throttled: unauthenticated GitHub allows 60 checks/hour
    // per IP, so launch + tab entry must not burn it.
    if(prefs.autoUpdate&&System.currentTimeMillis()-
     prefs.lastUpdateCheck>6*3600_000L){
     val r=withContext(Dispatchers.IO){Updater.checkLatest()}
     // Cache only success: a failed check must retry next
     // launch, not sit on "couldn't reach" for six hours.
     if(r!=null){prefs.lastUpdateCheck=System.currentTimeMillis()
      update=r
      updateProgress=0f
      if(Updater.isNewer(r.version,Updater.currentVersion(this@MainActivity)))
       IslandStore.showTransient(IslandState.Peek("Isle","Update ${r.version} available",
        "com.gentastic.isle",null,emptyList(),"update:${r.version}"))}}}
   // Real liquid glass (Kyant recipe): record the pages as a
   // backdrop; the floating tab bar, its blob and the scroll
   // edges refract/blur it. Genuine refraction of pixels behind
   // them -- possible in-app because we own the backdrop.
   val backdrop=rememberLayerBackdrop{drawRect(Ios.Bg);drawContent()}
   // Liquid glass is a user toggle: on = refracting tab bar +
   // clear selection blob; off = flat dark bar + flat blob,
   // same geometry/gestures either way.
   var liquidGlass by remember{mutableStateOf(prefs.liquidGlass)}
   // HorizontalPager is the SINGLE source of truth for page
   // position. The tab blob, edge-blur intensity and selected
   // tab are all derived from pagerState (currentPage +
   // currentPageOffsetFraction), so tab/page mismatch is
   // impossible by construction -- the old hand-rolled
   // 3-box offset pager could place pages a full page away
   // from where the pill said they were. Tab taps and pill
   // scrubs drive the pager; pager swipes drive the tab.
   val pagerState=rememberPagerState(initialPage=tab.coerceIn(0,3)){4}
   var dragIndex by remember{mutableStateOf<Int?>(null)}
   var pressed by remember{mutableStateOf(false)}
   var scrubbing by remember{mutableStateOf(false)}
   val barScope=rememberCoroutineScope()
   var scrubJob by remember{mutableStateOf<Job?>(null)}
   fun blobPos():Float=(pagerState.currentPage+
    pagerState.currentPageOffsetFraction).coerceIn(0f,3f)
   // Pager -> tab: currentPage flips at the halfway point of a
   // swipe, so the selected tab follows the page under the blob.
   LaunchedEffect(pagerState){
    snapshotFlow{pagerState.currentPage}.collect{page->
     if(!scrubbing)tab=page}}
   // External tab changes (demo intent, update banner) -> pager.
   // Guarded by isScrollInProgress so a user swipe (which sets
   // tab via the collector above) is never fought by an
   // animateScrollToPage back to the page already arriving.
   LaunchedEffect(tab){
    if(!scrubbing&&!pagerState.isScrollInProgress&&
     pagerState.settledPage!=tab)
     pagerState.animateScrollToPage(tab,
      animationSpec=spring(dampingRatio=0.74f,stiffness=195f))}
   val grow by animateFloatAsState(if(scrubbing)1.10f else 1f,
    spring(dampingRatio=0.66f,stiffness=220f),label="blobGrow")
   val squish by animateFloatAsState(if(pressed&&!scrubbing)0.96f else 1f,
    spring(dampingRatio=0.62f,stiffness=260f),label="blobSquish")
   // One scroll state per page, kept across tab switches.
   val pageScrolls=remember{List(4){ScrollState(0)}}
   Box(Modifier.fillMaxSize().background(Ios.Bg)){
    if(showLoading)LoadingScreen{showLoading=false}
    else if(showOnboarding){Onboarding(prefs){showOnboarding=false}}
    else{
     HorizontalPager(state=pagerState,
      modifier=Modifier.fillMaxSize().then(if(liquidGlass)Modifier.layerBackdrop(backdrop) else Modifier),
      beyondViewportPageCount=1,key={it}){page->
      when(page){
       0->PageColumn(pageScrolls[0]){
        IosLargeTitle("Island")
        update?.takeIf{Updater.isNewer(it.version,
         Updater.currentVersion(this@MainActivity))}
         ?.let{r->UpdateBanner(r){tab=2}}
        IslandTab(prefs,active=tab==0&&!pageScrolls[0].isScrollInProgress)}
       1->PageColumn(pageScrolls[1]){
        IosLargeTitle("App")
        AppTab(prefs,liquidGlass){liquidGlass=it}}
       2->PageColumn(pageScrolls[2]){
        IosLargeTitle("Updates")
        UpdatesTab(prefs,update,active=tab==2){update=it}}
       else->PageColumn(pageScrolls[3]){
        IosLargeTitle("About")
        AboutTab()}}}
     // Progressive blur scroll edges, top and bottom. Intensity
     // follows the scroll position of the page(s) currently
     // under the pill (interpolated mid-slide) and is read in
     // draw phase only -- zero recomposition, zero idle redraws.
     val edgePx=with(androidx.compose.ui.platform.LocalDensity.current){
      56.dp.toPx()}
     fun edgeIntensity(top:Boolean):Float{
      val pos=blobPos()
      val i=pos.toInt().coerceIn(0,2);val f=(pos-i).coerceIn(0f,1f)
      fun one(sc:ScrollState)=if(top)(sc.value/edgePx).coerceIn(0f,1f)
       else if(sc.maxValue==Int.MAX_VALUE)0f
       else ((sc.maxValue-sc.value)/edgePx).coerceIn(0f,1f)
      return one(pageScrolls[i])*(1f-f)+one(pageScrolls[i+1])*f}
     ScrollEdgeBlur(if(liquidGlass)backdrop else null,top=true,
      Modifier.align(Alignment.TopCenter).fillMaxWidth().height(84.dp))
      {edgeIntensity(true)}
     ScrollEdgeBlur(if(liquidGlass)backdrop else null,top=false,
      Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(108.dp))
      {edgeIntensity(false)}
     // Floating liquid-glass tab bar: vibrancy + blur 8dp +
     // lens 24/24 depthEffect, dark tint 0.34, gradient rim.
     // Selection is one fluid clear glass blob that springs
     // between tabs, stretching with its own velocity (jelly
     // squash), squishing on press, growing while scrubbed --
     // and it can be dragged across the bar, snapping to the
     // nearest tab on release, pages sliding with it.
     val barShape=RoundedCornerShape(32.dp)
     val density=androidx.compose.ui.platform.LocalDensity.current
     val blurPx=with(density){8.dp.toPx()};val lensPx=with(density){24.dp.toPx()}
     val blobLensPx=with(density){18.dp.toPx()}
     val blobBlurPx=with(density){2.dp.toPx()}
     Box(Modifier.align(Alignment.BottomCenter)
      .pressPhysicsValue(pressed,scaleTo=0.985f,blurMaxDp=1.4f,haptic=null)
      .navigationBarsPadding()
      .padding(horizontal=18.dp,vertical=10.dp).fillMaxWidth().height(62.dp)
      .then(if(liquidGlass&&android.os.Build.VERSION.SDK_INT>=33)
       Modifier.drawBackdrop(backdrop=backdrop,shape={barShape},
        effects={vibrancy();blur(blurPx)
         lens(lensPx,lensPx,depthEffect=true)},
        highlight={Highlight.Default},shadow={Shadow.Default},
        onDrawSurface={drawRect(Color(0xFF121212).copy(alpha=0.34f))})
       else Modifier.clip(barShape).background(Color(0xF21C1C1E)))
      .border(0.5.dp,Brush.verticalGradient(listOf(
       Color.White.copy(alpha=0.22f),Color.White.copy(alpha=0.06f),
       Color.White.copy(alpha=0.14f))),barShape)
      .padding(5.dp)){
      BoxWithConstraints(Modifier.fillMaxSize()){
       val itemW=maxWidth/4
       val itemWPx=constraints.maxWidth/4f
       // The blob itself: brighter glass lens over the same backdrop,
       // so content refracts through it as it travels. Position is a
       // layout-phase offset derived from the pager, stretch a
       // draw-phase scale -- no recomposition per frame.
       val blobShape=RoundedCornerShape(27.dp)
       Box(Modifier.width(itemW).fillMaxHeight()
        .offset{IntOffset(
         kotlin.math.round(blobPos()*itemWPx).toInt(),0)}
        .graphicsLayer{
         // Jelly stretch peaks mid-transition: the pager's
         // offset fraction is 0 settled, +/-0.5 between pages.
         val v=kotlin.math.abs(pagerState.currentPageOffsetFraction)*2f
         scaleX=(1f+v*0.16f)*grow*squish
         scaleY=(1f-v*0.05f)*grow*squish}
        .then(if(liquidGlass&&android.os.Build.VERSION.SDK_INT>=33)
         // Clear lens blob: almost no fill, the refraction
         // and rim carry it, content stays readable through
         // the selection as it travels.
         Modifier.drawBackdrop(backdrop=backdrop,shape={blobShape},
          effects={vibrancy();blur(blobBlurPx)
           lens(blobLensPx,blobLensPx,depthEffect=true)},
          highlight={Highlight.Default},shadow={Shadow.Default},
          onDrawSurface={drawRect(Color.White.copy(alpha=0.07f))})
         else Modifier.clip(blobShape)
          .background(Color(0xFF3A3A3C))
          .border(0.5.dp,Color.White.copy(alpha=0.10f),blobShape)))
       Row(Modifier.fillMaxSize(),
        verticalAlignment=Alignment.CenterVertically){
        val items=listOf(
         Triple("Island",IosIconKind.Island,0),
         Triple("App",IosIconKind.Gear,1),
         Triple("Updates",IosIconKind.Download,2),
         Triple("About",IosIconKind.Heart,3))
        items.forEach{(label,kind,i)->
         val sel=(dragIndex?:tab)==i
         val tint by animateColorAsState(
          if(sel)Ios.Blue else Ios.Secondary,
          spring(dampingRatio=0.74f,stiffness=195f),label="tabTint")
         val iconScale by animateFloatAsState(if(sel)1.12f else 1f,
          spring(dampingRatio=0.66f,stiffness=210f),label="tabIcon")
         val iconBlur=remember{MicroBlurCache()}
         val iconDensity=androidx.compose.ui.platform.LocalDensity.current
         Column(Modifier.weight(1f).fillMaxHeight(),
          horizontalAlignment=Alignment.CenterHorizontally,
          verticalArrangement=Arrangement.Center){
          IosGlyph(kind,tint,Modifier.size(27.dp).graphicsLayer{
           scaleX=iconScale;scaleY=iconScale
           val t=((iconScale-1f)/0.12f).coerceIn(0f,1f)
           val b=8f*4f*t*(1f-t)
           val step=(b/0.5f).toInt()
           renderEffect=iconBlur.effect(step,
            with(iconDensity){0.5f.dp.toPx()})})
          Text(label,color=tint,fontFamily=Inter,fontSize=11.sp,
           lineHeight=12.sp,letterSpacing=0.12.sp,
           fontWeight=FontWeight.Medium)}}}
       // One gesture surface for the whole bar: tap selects,
       // drag scrubs the pager (blob follows by derivation),
       // release springs the pager onto the nearest tab.
       Box(Modifier.fillMaxSize().pointerInput(itemWPx){
        awaitPointerEventScope{
         while(true){
          val down=awaitFirstDown();val startX=down.position.x
          // awaitPointerEventScope is @RestrictsSuspension: pager
          // scroll calls cannot suspend inside it, so route them
          // through barScope (Main dispatcher, same as pointer
          // events). Scrub jobs cancel their predecessor so a
          // fast drag never queues stale positions.
          pressed=true;IsleHaptics.play(this@MainActivity,IsleHaptics.Kind.SELECT);scrubJob?.cancel()
          var dragging=false
          while(true){
           val change=awaitPointerEvent().changes
            .firstOrNull{it.id==down.id}?:break
           if(!change.pressed){
            val target=if(dragging)(dragIndex?:tab)
             else (startX/itemWPx).toInt().coerceIn(0,3)
            if(target!=tab)IsleHaptics.play(this@MainActivity,
             IsleHaptics.Kind.SELECT)
            tab=target;dragIndex=null;pressed=false;scrubbing=false
            scrubJob?.cancel()
            scrubJob=barScope.launch{
             pagerState.animateScrollToPage(target,
              animationSpec=spring(dampingRatio=0.85f,stiffness=380f))}
            break}
           val x=change.position.x
           if(!dragging&&kotlin.math.abs(x-startX)>viewConfiguration.touchSlop){
            dragging=true;scrubbing=true}
           if(dragging){
            change.consume()
            val pos=(x/itemWPx-0.5f).coerceIn(0f,3f)
            val idx=kotlin.math.round(pos).toInt()
            if(idx!=dragIndex)IsleHaptics.play(this@MainActivity,
             IsleHaptics.Kind.SELECT)
            dragIndex=idx
            // scrollToPage takes page + offset in [-0.5, 0.5].
            val page=idx.coerceIn(0,3)
            scrubJob?.cancel()
            scrubJob=barScope.launch{
             pagerState.scrollToPage(page,pos-page)}}}}}})}}}}}}}

 // One pager page: own vertical scroll (position kept across tab
 // switches), large-title rhythm, bottom room for the floating
 // tab bar. Status-bar padding sits INSIDE the scroll content so
 // the title slides under the top scroll-edge blur.
 @Composable private fun PageColumn(
  scroll:ScrollState,content:@Composable ColumnScope.()->Unit){
  Column(Modifier.fillMaxSize().verticalScroll(scroll)
   .statusBarsPadding().padding(horizontal=16.dp)
   .padding(top=18.dp,bottom=152.dp),
   verticalArrangement=Arrangement.spacedBy(26.dp),content=content)}

 @Composable private fun UpdateBanner(r:ReleaseInfo,onFail:()->Unit){
  val scope=rememberCoroutineScope();var busy by remember{mutableStateOf(false)}
  fun startUpdate(){if(!busy){busy=true;scope.launch{
   val f=withContext(Dispatchers.IO){Updater.download(this@MainActivity,r){}}
   busy=false;if(f!=null)Updater.install(this@MainActivity,f)
   else onFail()}}}
  Box(Modifier.pressClickable(enabled=!busy){startUpdate()}){
   IosGroup{
    IosRow(IosIconKind.Download,Ios.Blue,"Update available",
     "Isle ${r.tag} is ready to install")
    IosDivider()
    Box(Modifier.padding(16.dp)){
     IosButton(if(busy)"Downloading…" else "Download & Install",enabled=!busy){startUpdate()}}}}}

 @Composable private fun AppIcon(size:androidx.compose.ui.unit.Dp){
  Image(painterResource(R.drawable.ic_launcher_foreground),"Isle",
   Modifier.size(size).clip(RoundedCornerShape(size*0.24f)))}

 @Composable private fun PermRow(kind:IosIconKind,tile:Color,title:String,
  why:String,ok:Boolean,grant:()->Unit){
  IosRow(kind,tile,title,why,
   value=if(ok)"✓" else "Grant",
   valueColor=if(ok)Ios.Green else Ios.Blue,
   chevron=!ok,onClick=if(ok)null else grant)}

 // First-launch flow, welcome-sheet style: app icon, large
 // title, feature list of every permission Isle needs, one primary
 // button that always points at the next missing grant.
 /** Cold-start loading: the island itself performs. A lens
  * disc buds into the compact pill (droplet stretch, neck
  * pinch), artwork and waveform resolve with the blur-morph
  * timing, the wordmark rises under it, then the whole thing
  * springs away into the app. ~1s, layer-phase only. */
 @Composable private fun LoadingScreen(done:()->Unit){
  val t=remember{androidx.compose.animation.core.Animatable(0f)}
  LaunchedEffect(Unit){
   t.animateTo(1f,tween(1180,easing=
    androidx.compose.animation.core.CubicBezierEasing(0.22f,1f,0.36f,1f)))
   done()}
  fun seg(a:Float,b:Float):Float=
   ((t.value-a)/(b-a)).coerceIn(0f,1f).let{it*it*(3f-2f*it)}
  Box(Modifier.fillMaxSize().background(Ios.Bg),
   contentAlignment=Alignment.Center){
   Column(horizontalAlignment=Alignment.CenterHorizontally,
    modifier=Modifier.blur((9f*seg(0.88f,1f)).dp)){
    Box(Modifier.blur((10f*(1f-seg(0.05f,0.62f))).dp)
     .graphicsLayer{
      val grow=seg(0f,0.55f)
      scaleX=0.24f+0.76f*grow
      scaleY=0.72f+0.28f*grow
      alpha=seg(0f,0.12f)*(1f-seg(0.88f,1f))}
     .width(196.dp).height(46.dp)
     .clip(RoundedCornerShape(50)).background(Color.Black)
     .border(0.5.dp,Brush.verticalGradient(listOf(
      Color.White.copy(alpha=0.28f),Color.White.copy(alpha=0.05f),
      Color.White.copy(alpha=0.16f))),RoundedCornerShape(50))
     .padding(horizontal=14.dp),
     contentAlignment=Alignment.Center){
     Row(Modifier.fillMaxWidth(),
      horizontalArrangement=Arrangement.SpaceBetween,
      verticalAlignment=Alignment.CenterVertically){
      Box(Modifier.size(26.dp).graphicsLayer{
        alpha=seg(0.30f,0.62f);scaleX=0.6f+0.4f*seg(0.30f,0.62f)
        scaleY=scaleX}
       .clip(RoundedCornerShape(7.dp))
       .background(Brush.linearGradient(listOf(
        Color(0xFFFF9F0A),Color(0xFFFF375F),Color(0xFFBF5AF2)))))
      Row(horizontalArrangement=Arrangement.spacedBy(3.dp),
       verticalAlignment=Alignment.CenterVertically){
       listOf(0.45f,0.85f,0.6f,1f).forEachIndexed{i,f->
        Box(Modifier.width(3.5.dp)
         .height((16f*f*(0.4f+0.6f*seg(0.35f+i*0.06f,0.7f+i*0.06f))).dp)
         .clip(RoundedCornerShape(2.dp))
         .background(Color(0xFFFF9F0A)))}}}}
    Spacer(Modifier.height(26.dp))
    Box(Modifier.blur((8f*(1f-seg(0.42f,0.82f))).dp)
     .graphicsLayer{
      alpha=seg(0.42f,0.78f)*(1f-seg(0.9f,1f))
      translationY=(1f-seg(0.42f,0.78f))*14.dp.toPx()}){
     IsleWordmark(44.sp)}
    Spacer(Modifier.height(18.dp))
    // White iOS-style loading bar, blurring in with the wordmark.
    Box(Modifier.width(132.dp).height(3.5.dp)
     .blur((5f*(1f-seg(0.35f,0.8f))).dp)
     .graphicsLayer{alpha=seg(0.3f,0.7f)*(1f-seg(0.9f,1f))}
     .clip(RoundedCornerShape(2.dp))
     .background(Color.White.copy(alpha=0.22f))){
     Box(Modifier.fillMaxWidth(seg(0.1f,0.92f)).fillMaxHeight()
      .clip(RoundedCornerShape(2.dp)).background(Color.White))}}}}
 @Composable private fun Onboarding(prefs:Prefs,done:()->Unit){
  var tick by remember{mutableStateOf(0)}
  val overlayOk=remember(tick){Settings.canDrawOverlays(this@MainActivity)}
  val listenOk=remember(tick){listenerOk()}
  val runtimeOk=remember(tick){runtimeMissing().isEmpty()}
  val installOk=remember(tick){Updater.canInstall(this@MainActivity)}
  val battOk=remember(tick){batteryOk()}
  val usageOkS=remember(tick){usageOk()}
  val accessOk=remember(tick){accessibilityOk()}
  fun finish(){prefs.onboarded=true
   if(prefs.enabled&&Settings.canDrawOverlays(this@MainActivity))
    IslandService.start(this@MainActivity)
   done()}
  fun grantOverlay(){startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
   Uri.parse("package:$packageName")))}
  fun grantListener(){startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))}
  fun grantAccessibility(){try{startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))}
   catch(e:Exception){startActivity(Intent(Settings.ACTION_SETTINGS))}}
  fun openAppInfo(){try{startActivity(Intent(
    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
    Uri.fromParts("package",packageName,null)))}catch(e:Exception){}}
  fun grantRuntime(){requestPermissions(runtimeMissing().toTypedArray(),7)}
  fun grantInstall(){Updater.requestInstallPermission(this@MainActivity)}
  fun grantUsage(){try{startActivity(Intent(
    Settings.ACTION_USAGE_ACCESS_SETTINGS))}catch(e:Exception){}}
  fun grantBattery(){try{startActivity(Intent(
    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
    Uri.parse("package:$packageName")))}catch(e:Exception){
    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))}}
  val next:Pair<String,()->Unit>?=when{
   !overlayOk->"Allow Display Over Other Apps" to {grantOverlay()}
   !listenOk->"Allow Notification Access" to {grantListener()}
   !accessOk->"Allow Accessibility Overlay" to {grantAccessibility()}
   !runtimeOk->"Allow Calls & Notifications" to {grantRuntime()}
   !installOk->"Allow Isle to Install Updates" to {grantInstall()}
   !battOk->"Allow Unrestricted Battery" to {grantBattery()}
   !usageOkS->"Allow Usage Access" to {grantUsage()}
   else->null}
  val grantedCount=listOf(overlayOk,listenOk,accessOk,runtimeOk,installOk,battOk,usageOkS).count{it}
  LaunchedEffect(next==null){if(next!=null)while(true){tick++;
   kotlinx.coroutines.delay(1000)}}
  // Flat dark capsule CTA floating over the permission list
  // (Settings style, blue text) -- no glass, no backdrop.
  Box(Modifier.fillMaxSize()){
   Column(Modifier.fillMaxSize()
    .statusBarsPadding().verticalScroll(rememberScrollState())
    .padding(horizontal=16.dp).padding(bottom=156.dp),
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
    Text("A few permissions, then it just works.\n$grantedCount of 7 granted",
     color=Ios.Secondary,fontSize=15.sp,lineHeight=20.sp,textAlign=TextAlign.Center)
    Spacer(Modifier.height(30.dp))
    IosGroup{
     PermRow(IosIconKind.Layers,Ios.Indigo,"Display Over Other Apps",
      "Draws the island on top of everything.",overlayOk){grantOverlay()}
     IosDivider()
     PermRow(IosIconKind.Bell,Ios.Red,"Notification Access",
      "Media, calls, timers and live activities come from here.",listenOk){grantListener()}
     IosDivider()
     PermRow(IosIconKind.Accessibility,Ios.Teal,"Accessibility Overlay",
      "Island above shade, lockscreen and status bar. No screen reading.",accessOk){grantAccessibility()}
     IosDivider()
     PermRow(IosIconKind.Phone,Ios.Orange,"Calls & Notifications",
      "Answering calls from the island, and its lockscreen presence.",runtimeOk){grantRuntime()}
     IosDivider()
     PermRow(IosIconKind.Install,Ios.Blue,"Install Updates",
      "So Isle can update itself in-app.",installOk){grantInstall()}
     IosDivider()
     PermRow(IosIconKind.Battery,Ios.Green,"Unrestricted Battery",
      "Keeps the island alive across lock and unlock.",battOk){grantBattery()}
     IosDivider()
     PermRow(IosIconKind.Expand,Ios.Purple,"Usage Access",
      "Hides an activity while its own app is on screen.",usageOkS){grantUsage()}}
    Spacer(Modifier.height(16.dp))
    if(!listenOk||!accessOk)IosGroup(header="Restricted setting?",
     footer="If the three-dot item is missing, do step 1 first — or it is already allowed."){
     Column(Modifier.padding(horizontal=16.dp,vertical=14.dp),
      verticalArrangement=Arrangement.spacedBy(10.dp)){
      Text("Sideloaded apps can be blocked at first. If Android says \u201CRestricted setting\u201D:",
       color=Ios.Label,fontSize=15.sp,lineHeight=20.sp)
      Text("1. Close Isle completely (swipe it away from Recents), then open Isle again. Restricted settings only unlock after that open, close, reopen.",
       color=Ios.Secondary,fontSize=15.sp,lineHeight=20.sp)
      Text("2. Tap the button below to open App Info, tap the three dots at the top right, then Allow restricted settings and confirm.",
       color=Ios.Secondary,fontSize=15.sp,lineHeight=20.sp)
      Text("3. Come back here and turn Notification Access / Accessibility on.",
       color=Ios.Secondary,fontSize=15.sp,lineHeight=20.sp)}
     IosDivider(inset=16.dp)
     IosPlainButton("Open App Info — Allow Restricted Settings"){openAppInfo()}}}
   Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
    .padding(horizontal=16.dp,vertical=8.dp)){
    if(next!=null)IosButton(next.first){next.second()}
    else IosButton("Done — Start Isle"){finish()}
    IosPlainButton("Skip for Now",color=Ios.Secondary,inset=0.dp){finish()}}}}

 @Composable private fun IslandTab(prefs:Prefs,active:Boolean){
  // Glass search, Settings-style: filters the groups below by
  // section/row keywords. Empty query = the full page.
  var query by demoQueryState
  fun show(vararg keys:String)=query.isBlank()||
   keys.any{it.contains(query.trim(),ignoreCase=true)}
  val showIsland=show("island","media","notification peeks",
   "flashlight","torch")
  val showPreview=show("preview","customisation","customization","calibration",
   "appearance","indicator","hairline","size","camera","preset","fit")
  val showCustomisation=show("customisation","customization","priority",
   "order","indicator",
   "microphone","camera","location","bluetooth","wi-fi","wifi","airplane",
   "do not disturb","battery","silent","hairline","size")
  val showAppearance=show("appearance","idle size","fit camera",
   "dynamic island")
  val showPermissions=show("permissions","overlay","notification access",
   "microphone","install updates","battery","restart","accessibility",
   "shade","lock screen")
  val showCalibration=show("calibration","camera","offset","size","shape","opens")
  var mode by remember{mutableStateOf(prefs.idleMode)}
  var torch by remember{mutableStateOf(TorchState.on)}
  LaunchedEffect(active){if(active)torch=TorchState.on}
  // Permission polling only while this page is the selected tab:
  // all three pages stay composed for the slide, so an ungated
  // ticker would recompose off-screen pages forever.
  var permTick by remember{mutableStateOf(0)}
  val overlayOk=remember(permTick){Settings.canDrawOverlays(this@MainActivity)}
  val listenOk=remember(permTick){listenerOk()}
  val runtimeOk=remember(permTick){runtimeMissing().isEmpty()}
  val installOk=remember(permTick){Updater.canInstall(this@MainActivity)}
  val battOk=remember(permTick){batteryOk()}
  val usageOkS=remember(permTick){usageOk()}
  val allPerms=overlayOk&&listenOk&&runtimeOk&&installOk&&battOk&&usageOkS
  // Poll only while something is missing (returning from a
  // system settings screen flips the row); all granted = the
  // ticker stops and the page is fully idle. Switching tabs
  // re-runs this and rechecks once via the first tick.
  LaunchedEffect(active,allPerms){if(active&&!allPerms)while(true){
   permTick++;kotlinx.coroutines.delay(2000)}}
  if(showPreview)IslandPreviewCard(prefs,active)
  IosSearchField(query,{query=it})
  if(query.isBlank()){
   // Profile-style hero card, like the top of Settings.
   IosGroup{
    Row(Modifier.fillMaxWidth().padding(16.dp),
     verticalAlignment=Alignment.CenterVertically){
     AppIcon(60.dp)
     Spacer(Modifier.width(14.dp))
     Column(Modifier.weight(1f)){
      IsleWordmark(30.sp)
      Text("Version ${Updater.currentVersion(this@MainActivity)}",
       color=Ios.Secondary,fontSize=13.sp)}
     Text("●",color=Ios.Green,fontSize=12.sp)}}}
  if(showIsland)IosGroup(header="Island",
   footer="The island is flat opaque black with a hairline edge. No screen capture, ever."){
   IosToggleRow(IosIconKind.Island,Color(0xFF000000),"Island",null,prefs.enabled){prefs.enabled=it
    if(it&&Settings.canDrawOverlays(this@MainActivity))
     IslandService.start(this@MainActivity)
    else if(!it)stopService(Intent(this@MainActivity,IslandService::class.java))}
   IosDivider()
   IosToggleRow(IosIconKind.Music,Ios.Pink,"Media",null,prefs.media){prefs.media=it}
   IosDivider()
   IosToggleRow(IosIconKind.Music,Ios.Pink,"Lyrics",
    "Synced line in the expanded player, from LRCLIB",prefs.lyrics){prefs.lyrics=it}
   IosDivider()
   IosToggleRow(IosIconKind.Bell,Ios.Red,"Notification Peeks",null,prefs.peeks){prefs.peeks=it}
   IosDivider()
   IosRow(IosIconKind.Flashlight,Ios.Yellow,"Flashlight",
    "Tap to switch the torch; drag in the island for brightness",value=if(torch)"On" else "Off",
    valueColor=if(torch)Ios.Yellow else Ios.Secondary,chevron=true){
    torch=DeviceActions.torch(this@MainActivity)
    if(torch){IslandStore.setActivity(IslandState.Alert("Flashlight on","","",kind="flashlight"));IslandStore.expanded.value=true}}}
   IosDivider()
   IosRow(IosIconKind.Clock,Ios.Orange,"Timer Picker",
    "Scrub the ruler in the island to start a timer",chevron=true){
    IslandService.start(this@MainActivity)
    IslandStore.showTransient(IslandState.TimerPicker(900))}
  if(showAppearance)IosGroup(header="Cutout Style",
   footer="Automatic by default: placement and size come from your detected camera. Each style keeps its own adjustment below."){
   Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
    IosSegmented(listOf("Camera Punch Hole","Island Style"),
     if(mode=="camera")0 else 1){i->
     mode=if(i==0)"camera" else "dynamic";prefs.idleMode=mode}
    Text(if(mode=="camera")"Hugs the camera punch hole exactly. Grows when something happens."
     else "Wide island-style capsule, flat black, always visible.",
     color=Ios.Secondary,fontSize=13.sp,lineHeight=18.sp)}
}
  if(showCalibration)CalibrationCard(prefs,active)
  if(showCustomisation)CustomisationCard(prefs)
  if(showPermissions)IosGroup(header="Permissions",
   footer=if(allPerms)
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
   PermRow(IosIconKind.Phone,Ios.Orange,"Calls & Notifications",
    "Answering calls, lockscreen presence.",runtimeOk){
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
   IosDivider()
   PermRow(IosIconKind.Expand,Ios.Purple,"Usage Access",
    "Hides an activity while its own app is on screen.",usageOkS){
    try{startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))}
    catch(e:Exception){}}
   IosDivider()
   IosRow(IosIconKind.Accessibility,Ios.Teal,"Accessibility Overlay",
    "Optional: lets the island stay above the shade and lock screen. "+
     "Turn Isle on in Accessibility settings; without it, the island "+
     "works as before.",chevron=true){
    try{startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))}
    catch(e:Exception){
     try{startActivity(Intent(Settings.ACTION_SETTINGS))}
     catch(e2:Exception){}}}
   IosDivider()
   IosRow(IosIconKind.Shield,Ios.Gray,"Allow Restricted Settings",
    "Close Isle, reopen it, then: App Info \u2192 three dots \u2192 Allow restricted settings.",
    chevron=true){
    try{startActivity(Intent(
     Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
     Uri.fromParts("package",packageName,null)))}catch(e:Exception){}}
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
  if(query.isNotBlank()&&!showIsland&&!showAppearance&&
   !showPermissions&&!showCalibration&&!showCustomisation&&!showPreview)
   IosGroup{
    IosRow(IosIconKind.Search,Ios.Gray,"No Results",
     "Nothing matches \u201C${query.trim()}\u201D")}
  if(query.isBlank())Text("Tap the island to expand. Swipe across or up to switch activities; pull down for all of them.",
   color=Ios.Secondary,fontSize=13.sp,lineHeight=18.sp,
   modifier=Modifier.padding(horizontal=16.dp))}

 /** App-level settings: in-app appearance and setup shortcuts.
  * Island behaviour lives on the Island tab. */
 @Composable private fun AppTab(prefs:Prefs,liquidGlass:Boolean,
  onGlass:(Boolean)->Unit){
  IosGroup(header="Appearance",
   footer="Liquid Glass refracts the tab bar and selection blob. Off is the flat dark bar."){
   var iosMode by remember{mutableStateOf(prefs.iosMode)}
   IosToggleRow(IosIconKind.Island,Ios.Blue,"iOS",
    "Apple Dynamic Island defaults: motion, size, priority",iosMode){
    iosMode=it;if(it)prefs.applyIosDefaults() else prefs.iosMode=false}
   IosDivider()
   var animSpeed by remember{mutableStateOf(prefs.animSpeed)}
   Column(Modifier.padding(16.dp)){
    CalibSlider("Animation Speed",
     "${kotlin.math.round(animSpeed*100)}%",animSpeed,0.5f..2f,0.05f){
     animSpeed=it;prefs.animSpeed=it}}
   IosDivider()
   IosToggleRow(IosIconKind.Drop,Ios.Teal,"Liquid Glass",
    "Refracting tab bar and selection blob",liquidGlass){
    prefs.liquidGlass=it;onGlass(it)}}
 }
 // Live preview at the top of the Island page: the real
 // IslandPill (ui/IslandPill.kt IslandPreview) cycling its
 // scenes on a maximised stage -- full page width, no
 // grouped-card (grey) border around it. Header/footer keep
 // the grouped-list rhythm of the page. Calibration, shape
 // and idle mode are read live off Prefs + the cutout feed,
 // so a slider or toggle below moves the preview the same
 // frame it moves the overlay; indicator/hairline prefs are
 // read inside IslandPill itself. Preview scenes are local
 // state only and never touch the live store or the torch.
 @Composable private fun IslandPreviewCard(prefs:Prefs,active:Boolean){
  val cut by CutoutStore.info.collectAsState()
  var prefTick by remember{mutableStateOf(0)}
  DisposableEffect(prefs){val l=prefs.listen{k->
    if(k==null||k.startsWith("calib")||k=="idleMode"||k.startsWith("excl")||k=="animSpeed")prefTick++}
   onDispose{prefs.unlisten(l)}}
  @Suppress("UNUSED_EXPRESSION") prefTick
  val key=prefs.modeKey(cut?.let{"_${it.displayId}_${it.rotation}"}?:"")
  Column{
   Text("PREVIEW",color=Ios.Secondary,fontSize=13.sp,lineHeight=18.sp,
    letterSpacing=(-0.08).sp,
    modifier=Modifier.padding(start=16.dp,bottom=7.dp))
   IslandPreview(active=active,
    holeWDp=cut?.widthDp?:18f,holeHDp=cut?.heightDp?:18f,
    calibScaleX=prefs.calibScaleX(key),
    calibScaleY=prefs.calibScaleY(key),
    calibShape=prefs.calibShape,idleMode=prefs.idleMode,
    calibOffsetX=prefs.calibX(key),calibOffsetY=prefs.calibY(key))
   Text("Mirrors your live island while an activity is up, otherwise cycles its states -- same morph, blur and rolling digits as the overlay. Calibration and indicator settings apply instantly.",
    color=Ios.Secondary,fontSize=13.sp,lineHeight=18.sp,
    letterSpacing=(-0.08).sp,
    modifier=Modifier.padding(start=16.dp,end=16.dp,top=8.dp))}}
 /** Activity priority: which type owns the compact island
  * when several are active, and the order a swipe cycles
  * through them. Default is the reference order; reorder
  * with the arrows, reset any time. Applies live. */
 @Composable private fun PriorityOrderCard(prefs:Prefs){
  var order by remember{mutableStateOf(prefs.priorityOrder)}
  fun apply(next:List<String>){
   order=PriorityOrder.parse(next.joinToString(","))
   prefs.priorityOrder=order
   IslandStore.setPriorityOrder(order)}
  var recentFocus by remember{mutableStateOf(prefs.recentFocus)}
  IosGroup(header="Focus",
   footer="When on, the most recently used app's activity comes forward."){
   IosToggleRow(IosIconKind.Expand,Ios.Blue,"Recent app focus",null,recentFocus){
    recentFocus=it;prefs.recentFocus=it;IslandStore.recentFocusEnabled=it}}
  Spacer(Modifier.height(10.dp))
  val icons=mapOf("call" to (IosIconKind.Phone to Ios.Green),
   "recording" to (IosIconKind.Camera to Ios.Red),
   "timer" to (IosIconKind.Clock to Ios.Orange),
   "flashlight" to (IosIconKind.Flashlight to Ios.Yellow),
   "media" to (IosIconKind.Music to Ios.Pink),
   "live" to (IosIconKind.Waveform to Ios.Blue))
  IosGroup(header="Activity Priority",
   footer=if(PriorityOrder.isDefault(order))
    "Default order. The topmost active type owns the island; swipe across the island to cycle through the rest."
    else "Custom order. The topmost active type owns the island; swipe across the island to cycle through the rest."){
   order.forEachIndexed{i,k->
    if(i>0)IosDivider()
    val (kind,tile)=icons[k]!!
    // FLIP-style reorder: each row remembers its previous index
    // and springs from the old slot to the new one with a blur
    // resolve, instead of swapping instantly.
    key(k){
    var prevIndex by remember{mutableIntStateOf(i)}
    val rowOffset=remember{Animatable(0f)}
    val rowBlur=remember{Animatable(0f)}
    LaunchedEffect(i){
     if(prevIndex!=i){
      val delta=(prevIndex-i)*52f
      prevIndex=i
      rowOffset.snapTo(delta);rowBlur.snapTo(10f)
      launch{rowOffset.animateTo(0f,
       spring(dampingRatio=0.72f,stiffness=195f))}
      rowBlur.animateTo(0f,
       spring(dampingRatio=0.74f,stiffness=160f))}}
    Row(Modifier.fillMaxWidth()
     .offset{IntOffset(0,rowOffset.value.dp.roundToPx())}
     .blur(rowBlur.value.dp)
     .padding(horizontal=16.dp,vertical=10.dp),
     verticalAlignment=Alignment.CenterVertically){
     Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp))
      .background(tile),contentAlignment=Alignment.Center){
      IosGlyph(kind,Color.White,Modifier.size(18.dp))}
     Spacer(Modifier.width(12.dp))
     Text(PriorityOrder.LABELS[k]?:"",color=Ios.Label,
      fontSize=17.sp,modifier=Modifier.weight(1f))
     Text("${i+1}",color=Ios.Secondary,fontSize=15.sp)
     Spacer(Modifier.width(10.dp))
     Text("↑",color=if(i==0)Ios.Secondary.copy(alpha=0.35f)
      else Ios.Blue,fontSize=19.sp,
      modifier=Modifier.clip(RoundedCornerShape(8.dp))
       .pressClickable(enabled=i>0,scaleTo=0.85f){
        IsleHaptics.play(this@MainActivity,IsleHaptics.Kind.SELECT)
        val next=order.toMutableList()
        val t=next[i-1];next[i-1]=next[i];next[i]=t
        apply(next)}
       .padding(horizontal=8.dp,vertical=4.dp))
     Text("↓",color=if(i==order.lastIndex)
      Ios.Secondary.copy(alpha=0.35f) else Ios.Blue,
      fontSize=19.sp,
      modifier=Modifier.clip(RoundedCornerShape(8.dp))
       .pressClickable(enabled=i<order.lastIndex,scaleTo=0.85f){
        IsleHaptics.play(this@MainActivity,IsleHaptics.Kind.SELECT)
        val next=order.toMutableList()
        val t=next[i+1];next[i+1]=next[i];next[i]=t
        apply(next)}
       .padding(horizontal=8.dp,vertical=4.dp))}}}
   // Reset appears/disappears with the standard blur animation,
   // never a pop.
   AnimatedVisibility(!PriorityOrder.isDefault(order),
    enter=fadeIn(tween(520))+expandVertically(
     spring(dampingRatio=0.74f,stiffness=160f)),
    exit=fadeOut(tween(420))+shrinkVertically(
     spring(dampingRatio=0.80f,stiffness=205f))){
    Column(Modifier.blur(
     if(PriorityOrder.isDefault(order))8.dp else 0.dp)){
     IosDivider(inset=16.dp)
     IosPlainButton("Reset to Default"){
      apply(PriorityOrder.DEFAULT)}}}
   if(false){
    IosDivider(inset=16.dp)
    IosPlainButton("Reset to Default"){
     apply(PriorityOrder.DEFAULT)}}}}
 @Composable private fun CustomisationCard(prefs:Prefs){
  var indSize by remember{mutableStateOf(prefs.indSize)}
  var hairline by remember{mutableStateOf(prefs.hairline)}
  PriorityOrderCard(prefs)
  IosGroup(header="Customisation",
   footer="Indicators only appear while that thing is active. "+
    "Off hides it everywhere in the island, preview included."){
   IosToggleRow(IosIconKind.Mic,Ios.Orange,"Microphone",
    "Shown while the microphone is in use",prefs.indMic){prefs.indMic=it}
   IosDivider()
   IosToggleRow(IosIconKind.Camera,Ios.Green,"Camera",
    "Shown while a camera is in use",prefs.indCamera){prefs.indCamera=it}
   IosDivider()
   IosToggleRow(IosIconKind.Location,Ios.Blue,"Location",
    "Shown while location is in use",prefs.indLocation){prefs.indLocation=it}
   IosDivider()
   IosToggleRow(IosIconKind.Bluetooth,Ios.Blue,"Bluetooth",
    "Bluetooth state in the island",prefs.indBluetooth){prefs.indBluetooth=it}
   IosDivider()
   IosToggleRow(IosIconKind.Wifi,Ios.Teal,"Wi-Fi",
    "Wi-Fi state in the island",prefs.indWifi){prefs.indWifi=it}
   IosDivider()
   IosToggleRow(IosIconKind.Plane,Ios.Orange,"Airplane Mode",
    "Shown while it is on",prefs.indAirplane){prefs.indAirplane=it}
   IosDivider()
   IosToggleRow(IosIconKind.Moon,Ios.Indigo,"Do Not Disturb",
    "Shown while it is on",prefs.indDnd){prefs.indDnd=it}
   IosDivider()
   IosToggleRow(IosIconKind.Battery,Ios.Green,"Battery",
    "Battery level and charging",prefs.indBattery){prefs.indBattery=it}
   IosDivider()
   IosToggleRow(IosIconKind.Silent,Ios.Red,"Silent Mode",
    "Shown while the phone is silenced",prefs.indSilent){prefs.indSilent=it}
   IosDivider()
   IosToggleRow(IosIconKind.Camera,Ios.Red,"Screen Recording",
    "Red dot in the island while recording",prefs.indRecording){prefs.indRecording=it}
   IosDivider()
   IosToggleRow(IosIconKind.Flashlight,Ios.Yellow,"Flashlight",
    "Compact indicator and brightness control while on",prefs.indFlashlight){prefs.indFlashlight=it}
   IosDivider()
   IosToggleRow(IosIconKind.Expand,Ios.Blue,"Outside Tap Swallow",
    "Expanded island: outside tap only collapses, nothing underneath registers",prefs.swallowOutsideTap){prefs.swallowOutsideTap=it}
   IosDivider()
   IosToggleRow(IosIconKind.Expand,Ios.Teal,"Landscape Fixed at Camera",
    "Default on: island stays fixed at the physical camera in landscape, same place as portrait. Off: top centre of the landscape screen",prefs.landscapeAtCamera){prefs.landscapeAtCamera=it}
   IosDivider(inset=16.dp)
   Column(Modifier.padding(16.dp),
    verticalArrangement=Arrangement.spacedBy(14.dp)){
    CalibSlider("Indicator Size",
     "${kotlin.math.round(indSize*100)}%",indSize,0.6f..1.4f,0.005f){
     indSize=it.coerceIn(0.6f,1.4f);prefs.indSize=indSize}
    CalibSlider("Hairline Width",
     "%.2fdp".format(hairline),hairline,0.5f..2.0f,0.01f){
     hairline=it.coerceIn(0.5f,2.0f);prefs.hairline=hairline}}
}}

 @Composable private fun CalibrationCard(prefs:Prefs,active:Boolean=true){
  val cut by CutoutStore.info.collectAsState()
  val baseKey=cut?.let{"_${it.displayId}_${it.rotation}"}?:""
  var modeTick by remember{mutableStateOf(0)}
  DisposableEffect(prefs){val l=prefs.listen{k->
    if(k=="idleMode")modeTick++};onDispose{prefs.unlisten(l)}}
  @Suppress("UNUSED_EXPRESSION") modeTick
  val key=prefs.modeKey(baseKey)
  var cx by remember(key){mutableStateOf(prefs.calibX(key))}
  var cy by remember(key){mutableStateOf(prefs.calibY(key))}
  var csx by remember(key){mutableStateOf(prefs.calibScaleX(key))}
  var csy by remember(key){mutableStateOf(prefs.calibScaleY(key))}
  var fine by remember{mutableStateOf(false)}
  var exclPad by remember{mutableStateOf(prefs.exclPad)}
  var exclScale by remember{mutableStateOf(prefs.exclScale)}
  var exclX by remember{mutableStateOf(prefs.exclX)}
  var exclY by remember{mutableStateOf(prefs.exclY)}
  var shape by remember{mutableStateOf(prefs.calibShape)}
  var opening by remember{mutableStateOf(prefs.opening)}
  var done by remember{mutableStateOf(prefs.calibrated)}
  val holeMin=minOf(cut?.widthDp?:18f,cut?.heightDp?:18f)
  // Realtime preview: the 100% idle geometry scaled directly
  // by the two size sliders, bound with no animation between
  // finger and preview, so every drag frame shows the exact
  // percentage -- down to the 5% floor on either axis, up to
  // the wide 220% ceiling. The white ring is the fixed
  // physical camera to align the black pill over.
  val (baseW,baseH)=IslandGeom.idleSizeDp(prefs.idleMode,
   cut?.widthDp?:18f,cut?.heightDp?:18f,1f,1f,shape,false)
  val pillW=baseW*csx;val pillH=baseH*csy
  IosGroup(header="Placement & Size",
   footer="Automatic from your camera by default. Fine Adjust is only there if detection is off on your phone."){
   Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
    IosRow(IosIconKind.Camera,Ios.Gray,"Camera",
     cut?.let{"${it.type} hole ${"%.1f".format(it.widthDp)}×${"%.1f".format(it.heightDp)}dp, centre ${"%.1f".format(it.centerXDp)}, ${"%.1f".format(it.centerYDp)}dp"}
      ?:"Detecting…")
    BoxWithConstraints(Modifier.fillMaxWidth().height(140.dp)
     .clip(RoundedCornerShape(12.dp)).background(Color(0xFF101410)),
     contentAlignment=Alignment.Center){
     // Scale only when needed so the pill+offset stays visible;
     // larger box reduces clipping for wider Y/X calibration.
     val fit=minOf(1f,
      (maxWidth.value-24f)/maxOf(holeMin,pillW+2f*kotlin.math.abs(cx)),
      120f/maxOf(holeMin,pillH+2f*kotlin.math.abs(cy)))
     Box(Modifier.size((holeMin*fit).dp).clip(CircleShape)
      .border(2.dp,Color.White,CircleShape))
     val pillShape=RoundedCornerShape((pillH*fit/2f).dp)
     Box(Modifier.offset(x=(cx*fit).dp,y=(cy*fit).dp)
      .width((pillW*fit).dp).height((pillH*fit).dp)
      .clip(pillShape).background(Color.Black)
      .border(0.5.dp,Color.White.copy(alpha=0.6f),pillShape))}
    // Values are absolute, from the detected camera: at auto
    // they read the exact detected centre and exact fitted
    // size, never 0/0. A manual nudge shows as a signed delta.
    fun centreLabel(base:Float?,off:Float):String=
     if(base==null)"${off.toInt()}dp"
     else "${"%.1f".format(base+off)}dp"+
      if(off==0f)"" else " (${if(off>0f)"+" else ""}${"%.1f".format(off)})"
    var highlight by remember{mutableStateOf(false)}
    DisposableEffect(highlight,active){
     IslandStore.calibrating.value=highlight&&active
     onDispose{IslandStore.calibrating.value=false}}
    IosToggleRow(IosIconKind.Camera,Ios.Red,"Highlight Island",
     "Red shell with a white rim while you place it",highlight){
     highlight=it}
    Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
     Box(Modifier.weight(1f)){IosSecondaryButton("Centre"){
      cx=0f;prefs.setCalibX(cx,key)
      IsleHaptics.play(this@MainActivity,IsleHaptics.Kind.SELECT)}}
     Box(Modifier.weight(1f)){IosSecondaryButton("Reset Position"){
      cx=0f;cy=0f;prefs.setCalibX(cx,key);prefs.setCalibY(cy,key)
      IsleHaptics.play(this@MainActivity,IsleHaptics.Kind.SELECT)}}}
    IosToggleRow(IosIconKind.Expand,Ios.Blue,"Fine Adjust",
     "Position, size and camera exclusion for the selected style",fine){fine=it}
    if(fine){
    CalibSlider("Centre X",centreLabel(cut?.centerXDp,cx),cx,-400f..400f,0.5f){
     cx=it;prefs.setCalibX(cx,key)}
    CalibSlider("Centre Y",centreLabel(cut?.centerYDp,cy),cy,-200f..600f,0.5f){
     cy=it;prefs.setCalibY(cy,key)}
    CalibSlider("Horizontal Size",
     "${kotlin.math.round(pillW)}dp · ${kotlin.math.round(csx*100)}%",
     csx,0.05f..2.2f,0.002f){
     csx=it.coerceIn(0.05f,2.2f);prefs.setCalibScaleX(csx,key)}
    CalibSlider("Vertical Size",
     "${kotlin.math.round(pillH)}dp · ${kotlin.math.round(csy*100)}%",
     csy,0.05f..2.2f,0.002f){
     csy=it.coerceIn(0.05f,2.2f);prefs.setCalibScaleY(csy,key)}
    var blankS by remember{mutableStateOf(prefs.blankScale)}
    var compactS by remember{mutableStateOf(prefs.compactScale)}
    var expandedS by remember{mutableStateOf(prefs.expandedScale)}
    CalibSlider("Blank Island Size","${kotlin.math.round(blankS*100)}%",blankS,0.5f..1.8f,0.005f){blankS=it;prefs.blankScale=it}
    CalibSlider("Collapsed Size","${kotlin.math.round(compactS*100)}%",compactS,0.7f..1.4f,0.005f){compactS=it;prefs.compactScale=it}
    CalibSlider("Enlarged Size","${kotlin.math.round(expandedS*100)}%",expandedS,0.8f..1.15f,0.002f){expandedS=it;prefs.expandedScale=it}
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
     Text("Shape",color=Ios.Label,fontSize=17.sp)
     IosSegmented(listOf("Circle","Capsule"),if(shape=="circle")0 else 1){i->
      shape=if(i==0)"circle" else "capsule";prefs.calibShape=shape}}
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
     Text("Opens",color=Ios.Label,fontSize=17.sp)
     IosSegmented(listOf("Auto","Left","Right","Centre"),
      listOf("auto","left","right","centre").indexOf(opening).coerceAtLeast(0)){i->
      opening=listOf("auto","left","right","centre")[i];prefs.opening=opening}}
    CalibSlider("Camera Clearance","${"%.1f".format(exclPad)}dp",
     exclPad,0f..16f,0.5f){exclPad=it;prefs.exclPad=it}
    CalibSlider("Exclusion Size","${kotlin.math.round(exclScale*100)}%",
     exclScale,0.8f..1.4f,0.01f){exclScale=it;prefs.exclScale=it}
    CalibSlider("Exclusion X","${"%.1f".format(exclX)}dp",
     exclX,-16f..16f,0.5f){exclX=it;prefs.exclX=it}
    CalibSlider("Exclusion Y","${"%.1f".format(exclY)}dp",
     exclY,-16f..16f,0.5f){exclY=it;prefs.exclY=it}
    Text("Nothing is drawn inside the camera exclusion perimeter; content flows around it automatically.",
     color=Ios.Secondary,fontSize=13.sp,lineHeight=18.sp)
    }
    IosButton("Fit to This Device"){
     // Size the island to this device's camera and make that
     // fit the default for this device.
     cx=0f;cy=0f;csx=1f;csy=1f;done=true
     prefs.fitToDevice()
     IsleHaptics.play(this@MainActivity,IsleHaptics.Kind.SUCCESS)}
    // Named presets per cutout style: save, load, rename,
    // share/export and import (validated on import).
    var presetTick by remember{mutableStateOf(0)}
    @Suppress("UNUSED_EXPRESSION") presetTick
    var presetName by remember{mutableStateOf("")}
    var renameTarget by remember{mutableStateOf<String?>(null)}
    val importLauncher=rememberLauncherForActivityResult(
     ActivityResultContracts.OpenDocument()){uri->
     if(uri!=null)try{
      val text=contentResolver.openInputStream(uri)
       ?.bufferedReader()?.readText()?:""
      val pr=prefs.importPreset(text)
      Toast.makeText(this@MainActivity,
       if(pr!=null)"Imported ${pr.name}" else "Invalid preset file",
       Toast.LENGTH_SHORT).show();presetTick++
     }catch(e:Exception){
      Toast.makeText(this@MainActivity,"Invalid preset file",
       Toast.LENGTH_SHORT).show()}}
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
     Text("Presets",color=Ios.Label,fontSize=17.sp)
     OutlinedTextField(presetName,{presetName=it},
      label={Text(if(renameTarget!=null)
       "Rename $renameTarget" else "Preset name")},
      singleLine=true,modifier=Modifier.fillMaxWidth())
     Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
      Box(Modifier.weight(1f)){IosButton(
       if(renameTarget!=null)"Rename" else "Save Preset"){
       if(renameTarget!=null){
        prefs.renamePreset(renameTarget!!,presetName)
        renameTarget=null}
       else prefs.saveNamedPreset(
        presetName.ifBlank{"Preset ${prefs.namedPresets().size+1}"},
        baseKey)
       presetName="";presetTick++
       IsleHaptics.play(this@MainActivity,IsleHaptics.Kind.SUCCESS)}}
      Box(Modifier.weight(1f)){IosSecondaryButton("Import"){
       importLauncher.launch(arrayOf("application/json","text/plain","*/*"))}}}
     prefs.namedPresets().forEach{pr->
      Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
       Text("${pr.name} · ${if(pr.mode=="dynamic")"Island Style" else "Punch Hole"}",
        color=Ios.Label,fontSize=15.sp)
       Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Box(Modifier.weight(1f)){IosSecondaryButton("Load"){
         prefs.applyNamedPreset(pr,baseKey)
         cx=prefs.calibX(prefs.modeKey(baseKey,pr.mode))
         cy=prefs.calibY(prefs.modeKey(baseKey,pr.mode))
         csx=prefs.calibScaleX(prefs.modeKey(baseKey,pr.mode))
         csy=prefs.calibScaleY(prefs.modeKey(baseKey,pr.mode))
         shape=prefs.calibShape;done=true;presetTick++
         IsleHaptics.play(this@MainActivity,IsleHaptics.Kind.SELECT)}}
        Box(Modifier.weight(1f)){IosSecondaryButton("Share"){
         val send=Intent(Intent.ACTION_SEND).apply{
          type="application/json"
          putExtra(Intent.EXTRA_SUBJECT,"${pr.name}.isle-preset.json")
          putExtra(Intent.EXTRA_TEXT,pr.toJson())}
         startActivity(Intent.createChooser(send,"Share preset"))}}
        Box(Modifier.weight(1f)){IosSecondaryButton("Rename"){
         renameTarget=pr.name;presetName=pr.name}}
        Box(Modifier.weight(1f)){IosSecondaryButton("Delete"){
         prefs.deletePreset(pr.name);presetTick++}}}}}}
    Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
     Box(Modifier.weight(1f)){IosSecondaryButton("Auto Reset"){
      // Back to the exact detected camera geometry: centre on
      // the lens, size = the automatic exact fit. The sliders
      // above then read those detected numbers, not 0/0.
      cx=0f;cy=0f;csx=1f;csy=1f;done=false
      prefs.resetCalibration(key)}}
     Box(Modifier.weight(1f)){IosButton(if(done)"Calibrated ✓" else "Done"){
      done=true;prefs.calibrated=true}}}
    if(cx==0f&&cy==0f&&csx==1f&&csy==1f)Text(
     cut?.let{"Auto: exact detected camera ${"%.1f".format(it.widthDp)}×${"%.1f".format(it.heightDp)}dp at ${"%.1f".format(it.centerXDp)}, ${"%.1f".format(it.centerYDp)}dp."}
      ?:"Auto: waiting for camera detection.",
     color=Ios.Secondary,fontSize=13.sp,lineHeight=18.sp)}}}

 @Composable private fun CalibSlider(label:String,value:String,v:Float,
  range:ClosedFloatingPointRange<Float>,step:Float=0f,
  onChange:(Float)->Unit){
  Column{
   Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
    Text(label,color=Ios.Label,fontSize=17.sp,modifier=Modifier.weight(1f))
    Text(value,color=Ios.Secondary,fontSize=15.sp)
    Spacer(Modifier.width(8.dp))
    val step=if(step>0f)step else (range.endInclusive-range.start)/1000f
    Box(Modifier.size(32.dp).clip(CircleShape).background(Ios.Group).pressClickable(scaleTo=0.88f){onChange((v-step).coerceIn(range.start,range.endInclusive))},contentAlignment=Alignment.Center){Text("-",color=Ios.Label,fontSize=20.sp)}
    Spacer(Modifier.width(6.dp))
    Box(Modifier.size(32.dp).clip(CircleShape).background(Ios.Group).pressClickable(scaleTo=0.88f){onChange((v+step).coerceIn(range.start,range.endInclusive))},contentAlignment=Alignment.Center){Text("+",color=Ios.Label,fontSize=20.sp)}}
   IosSlider(v,range,onChange)}}

 /** Status text that blurs out and blurs back in slowly on
  * every change -- checking dissolves into the result, the
  * way island content morphs. */
 @Composable private fun BlurSwapText(text:String){
  AnimatedContent(text,transitionSpec={
   (fadeIn(tween(700))+slideInVertically(tween(700)){it/3}) togetherWith
   (fadeOut(tween(450))+slideOutVertically(tween(450)){-it/3})},
   label="updateStatus"){value->
   // Blur is strongest mid-swap: driven by the same clock as
   // the fade via a short entry animation per new value.
   val blur=remember(value){
    androidx.compose.animation.core.Animatable(9f)}
   LaunchedEffect(value){blur.animateTo(0f,tween(750,
    easing=androidx.compose.animation.core.CubicBezierEasing(
     0.22f,1f,0.36f,1f)))}
   Text(value,color=Ios.Secondary,fontSize=15.sp,
    textAlign=TextAlign.Center,
    modifier=Modifier.blur(blur.value.dp))}}
 /** Inset rounded progress: 6dp track, blue fill at the real
  * fraction springing between updates, tabular percent, and a
  * shimmering indeterminate capsule while connecting. */
 @Composable private fun UpdateProgressBar(p:Float){
  val frac by animateFloatAsState(p.coerceIn(0f,1f),
   spring(dampingRatio=0.92f,stiffness=170f),label="dlFrac")
  Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Ios.Group).padding(horizontal=20.dp,vertical=16.dp),
   verticalArrangement=Arrangement.spacedBy(8.dp)){
   Box(Modifier.fillMaxWidth().height(5.dp)
    .clip(RoundedCornerShape(3.dp))
    .background(Color.White.copy(alpha=0.14f))){
    if(p<0f){
     val t=rememberInfiniteTransition(label="dlShimmer")
     val x by t.animateFloat(-0.35f,1f,
      infiniteRepeatable(tween(1100,
       easing=androidx.compose.animation.core.LinearEasing),
       androidx.compose.animation.core.RepeatMode.Restart),
      label="dlX")
     Box(Modifier.fillMaxWidth(0.35f).fillMaxHeight()
      .offset{IntOffset((x*600).toInt(),0)}
      .clip(RoundedCornerShape(3.dp)).background(Ios.Blue))}
    else Box(Modifier.fillMaxWidth(frac).fillMaxHeight()
     .clip(RoundedCornerShape(3.dp)).background(Ios.Blue))}
   Row(Modifier.fillMaxWidth(),
    horizontalArrangement=Arrangement.SpaceBetween){
    Text(if(p<0f)"Connecting…" else "Downloading…",
     color=Ios.Secondary,fontSize=13.sp)
    if(p>=0f)Text("${kotlin.math.round(frac*100)}%",
     color=Ios.Secondary,fontSize=13.sp,
     fontWeight=FontWeight.SemiBold)}}}
 private fun cleanNotes(md:String):String=md.lines().joinToString("\n"){l->
  l.trim().removePrefix("## ").removePrefix("# ")
   .replace("**","").replace(Regex("\\[(.+?)]\\(.+?\\)"),"$1")}
  .replace(Regex("\n{3,}"),"\n\n").trim()
 @Composable private fun UpdatesTab(prefs:Prefs,release:ReleaseInfo?,
  active:Boolean,onRelease:(ReleaseInfo?)->Unit){
  val ctx=LocalContext.current
  val scope=rememberCoroutineScope()
  var checking by remember{mutableStateOf(false)}
  var progress by remember{mutableStateOf<Float?>(null)}
  var downloaded by remember{mutableStateOf<File?>(null)}
  fun check(){if(checking)return;checking=true
   scope.launch{val r=withContext(Dispatchers.IO){Updater.checkLatest()}
    prefs.lastUpdateCheck=System.currentTimeMillis();checking=false
    if(r!=null)onRelease(r)}}
  // Check on entering the page. Pages stay composed for the
  // slide, so "entering" is becoming the selected tab, not
  // first composition -- otherwise this would fire at launch
  // and never again.
  LaunchedEffect(active){
   if(active&&(release==null||System.currentTimeMillis()-
    prefs.lastUpdateCheck>3600_000L))check()}
  val newer=release!=null&&
   Updater.isNewer(release.version,Updater.currentVersion(ctx))
  val checkErr by Updater.checkError.collectAsState()
  Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally){
   AppIcon(76.dp)
   Spacer(Modifier.height(14.dp))
   IsleWordmark(32.sp)
   Text("Version ${Updater.currentVersion(ctx)}",color=Ios.Secondary,fontSize=15.sp)
   Spacer(Modifier.height(10.dp))
   BlurSwapText(when{checking->"Checking for updates…"
     newer->"Isle ${release!!.tag} is available."
     release!=null->"Isle is up to date."
     else->checkErr?:"Couldn't reach GitHub yet."})}
  if(release!=null&&release!!.notes.isNotBlank())
   IosGroup(header="What's New in ${release!!.tag}"){
    Text(cleanNotes(release!!.notes),color=Ios.Label,fontSize=15.sp,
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
   progress?.let{p->UpdateProgressBar(p)}
   downloaded?.let{f->
    if(!Updater.canInstall(this@MainActivity))
     IosSecondaryButton("Allow Isle to Install Updates"){
      Updater.requestInstallPermission(this@MainActivity)}
    IosButton("Install Update"){Updater.install(this@MainActivity,f)}}
   Updater.installStatus.collectAsState().value
    ?.takeIf{newer||downloaded!=null}?.let{msg->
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
   IsleWordmark(38.sp,modifier=Modifier.padding(vertical=4.dp))
   Text("Version ${Updater.currentVersion(this@MainActivity)}",
    color=Ios.Secondary,fontSize=15.sp)
   Spacer(Modifier.height(12.dp))
   Text("A dynamic island for Android. Media, calls, timers and live notifications — pulled from Android, presented our way. On-device only; the only network use is checking GitHub for updates.",
    color=Ios.Secondary,fontSize=15.sp,lineHeight=21.sp,
    textAlign=TextAlign.Center,modifier=Modifier.padding(horizontal=8.dp))}
  IosGroup{
   IosRow(IosIconKind.Info,Ios.Blue,"Developer",value="Gen")
   IosDivider()
   IosRow(IosIconKind.Globe,Ios.Gray,"GitHub",value="gentastic20",chevron=true){
    startActivity(Intent(Intent.ACTION_VIEW,
     Uri.parse("https://github.com/gentastic20/isle")))}
   IosDivider()
   IosRow(IosIconKind.Chai,Ios.Orange,
    stringResource(R.string.buy_me_a_chai),value="gentastic@slc",
    chevron=true){payUpi()}}
  IosGroup(header=stringResource(R.string.buy_me_a_chai),
   footer=stringResource(R.string.buy_me_a_chai_footer)){
   Box(Modifier.fillMaxWidth().padding(top=18.dp),
    contentAlignment=Alignment.Center){
    IosGlyph(IosIconKind.Heart,Ios.Pink,Modifier.size(32.dp))}
   Box(Modifier.fillMaxWidth().padding(20.dp),contentAlignment=Alignment.Center){
    Image(painterResource(R.drawable.upi_qr),
     stringResource(R.string.buy_me_a_chai_qr_description),
     Modifier.size(210.dp).clip(RoundedCornerShape(16.dp)).background(Color.White)
      .pressClickable{payUpi()}.padding(10.dp))}
   Box(Modifier.padding(horizontal=16.dp).padding(bottom=16.dp)){
    IosButton(stringResource(R.string.buy_me_a_chai_button)){payUpi()}}}
  Text("Made by Gen · gentastic20",color=Ios.Secondary,fontSize=13.sp,
   textAlign=TextAlign.Center,modifier=Modifier.fillMaxWidth())}

 // Tap-to-pay: hand the UPI id to whichever payment app the user
 // picks (chooser, no amount baked in -- they enter it there).
 // No UPI app installed -> copy the id instead of dead-ending.
 private fun copyUpiId(){
  getSystemService(ClipboardManager::class.java)
   ?.setPrimaryClip(ClipData.newPlainText("UPI ID","gentastic@slc"))
  Toast.makeText(this,"No UPI app found — UPI ID copied",
   Toast.LENGTH_SHORT).show()}
 private fun payUpi(){
  // Chooser first, unconditionally: querying handlers for a
  // custom scheme is package-visibility filtered and reports
  // none even when payment apps are installed. The system
  // chooser sees them all; copy is the fallback if the launch
  // itself fails.
  val intent=Intent(Intent.ACTION_VIEW,
   Uri.parse("upi://pay?pa=gentastic@slc&pn=Gen&cu=INR"))
  try{startActivity(Intent.createChooser(intent,getString(R.string.buy_me_a_chai)))}
  catch(e:Exception){copyUpiId()}}
}
