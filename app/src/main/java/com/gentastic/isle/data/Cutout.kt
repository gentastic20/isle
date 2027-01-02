package com.gentastic.isle.data
import android.content.Context
import android.graphics.Rect
import android.graphics.RectF
import android.view.DisplayCutout
import android.view.Surface
import android.view.WindowManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.abs
enum class CutoutType{CENTER_HOLE,CORNER_LEFT,CORNER_RIGHT,NOTCH,PILL,DUAL,NONE,LANDSCAPE_EDGE}
/** Cutout geometry in dp, in display coordinates for the current
 * rotation. [fromPath] is true when centre/size came from the
 * cutout path bounds (the physical shape) rather than a bounding
 * rect, which on some phones is a status-bar-height strip whose
 * centre is not the lens centre. */
data class CutoutInfo(val type:CutoutType,val centerXDp:Float,val centerYDp:Float,val widthDp:Float,val heightDp:Float,
 val screenWDp:Float,val screenHDp:Float,val rotation:Int,val displayId:Int,
 val fromPath:Boolean=false){
 val anchorOffsetFromCenterDp get()=centerXDp-screenWDp/2f}
object CutoutStore{val info=MutableStateFlow<CutoutInfo?>(null)}
/** Shared island geometry: IslandPill (shell placement) and
 * IslandService (overlay window tier) must agree on every number
 * here or the shell drifts off the camera. The shell centre is
 * the window centre horizontally and TOUCH_TOP_DP + pillHeight/2
 * from the window top, at every morph frame: the window is
 * centre-anchored by gravity, so growing/shrinking its width
 * (bubble/privacy room, tier changes) can never shift the shell
 * sideways. Right-side extras (detached bubble, privacy circle)
 * therefore reserve symmetric window width -- the left half is
 * touch pad, which is what makes the whole island easy to hit. */
object IslandGeom{
 // Touch pad is deliberately SMALL: the overlay window is the
 // hit area, so every pad dp is a transparent strip that eats
 // status-bar/app taps and shade pulls beside the island
 // (Gen: island taps only, collapsed pass-through). The pad
 // inside the window cannot pass touches through -- only
 // touches beyond the window fall to the app below
 // (FLAG_NOT_TOUCH_MODAL while collapsed) -- so the window
 // hugs the shell: 6dp side / 6dp bottom tolerates finger
 // roll on the shell edge and no more. The window stays
 // symmetric around the shell centre because the renderer
 // centre-anchors the shell in the window; an asymmetric
 // window would need the renderer to know the offset, so the
 // mirrored left room beside a bubble/privacy circle is the
 // accepted cost, minimised by these pads. TOUCH_TOP stays
 // 22: that strip sits mostly above the screen edge (window
 // y is negative), so it blocks nothing and gives morph
 // overshoot room. IslandService additionally gates pad
 // touches inside the window by shell/bubble/privacy rect.
 const val TOUCH_PAD_X_DP=6f
 const val TOUCH_TOP_DP=22f
 const val TOUCH_BOTTOM_DP=6f
 const val SIDE_GAP_DP=4f
 const val PRIVACY_CIRCLE_DP=34f
 /** Compact/idle shell height: 37dp nominal, but always the
  * cutout height plus padding so a tall notch/pill cutout is
  * fully covered. Idle and compact share this height, so the
  * shell centre stays on the lens centre in both. */
 fun pillHeightDp(holeHDp:Float,scaleY:Float):Float=
  maxOf(36.7f*scaleY,minOf(holeHDp+12f,52f)*scaleY).coerceIn(2f,56f)
 /** Idle shell size. Fit-camera hugs the cutout plus a few dp of
  * padding per side (capsule shape wider); dynamic keeps the
  * wide capsule but never narrower than the cutout plus room.
  * A privacy indicator inside the idle shell needs clear black
  * right of the lens, so the shell widens for it. Calibration
  * scale defaults to 1 (auto); it is a tweak, not the fit. */
 fun idleSizeDp(idleMode:String,holeWDp:Float,holeHDp:Float,
  scaleX:Float,scaleY:Float,shape:String,privacy:Boolean):Pair<Float,Float>{
  // Fit-camera is EXACT: the physical cutout plus ~1dp (a few
  // px) of padding per side, nothing more. Circle = a disc the
  // size of the lens; capsule = same height, wider pill. The
  // old +16/+40dp padding and fixed 37dp height made a fat
  // oval floating around the camera. Calibration scale is the
  // user override on top of the exact fit.
  if(idleMode!="dynamic"){
   // A punch hole is round: diameter is the SMALLER side. Some
   // devices report the cutout path as a status-bar-height strip
   // (19x34dp on the S24); using the tall side made the fitted
   // shell a fat oval floating around the lens -- the Fit
   // overshoot. Exact fit = lens diameter + 1dp seam per side.
   val d=minOf(holeWDp,holeHDp).coerceAtLeast(8f)
   val wide=holeWDp>holeHDp*1.8f // notch / pill cutout: keep width
   var w=(if(shape=="capsule")maxOf(holeWDp,d)+26f
     else if(wide)holeWDp+2f else d+2f)*scaleX
   if(privacy)w=maxOf(w,d+44f)
   return Pair(w.coerceAtMost(320f),((d+2f)*scaleY).coerceAtMost(56f))}
  var w=115f*scaleX
  if(privacy)w=maxOf(w,holeWDp+48f)
  return Pair(w,pillHeightDp(holeHDp,scaleY))}
 // Compact is 230pt on a 393pt phone (0.585 of screen width),
 // scaled to this display and never below the timer-readable
 // 178dp floor. Screen width defaults to the 360dp class.
 const val PRIVACY_WIDEN_DP=28f
 /** Invisible camera-exclusion perimeter width: exact detected
  * cutout diameter, user scale, plus clearance each side.
  * Nothing renders inside this width around the lens centre. */
 fun exclusionGuardDp(holeWDp:Float,holeHDp:Float,scale:Float=1f,
  padDp:Float=6f):Float=
  (maxOf(holeWDp,holeHDp).coerceIn(8f,60f)*scale.coerceIn(0.8f,1.4f)
   +2f*padDp.coerceIn(0f,16f))
 fun mediaExpandedHeightDp(lyric:Boolean)=if(lyric)212f else 170f
 fun compactWidthDp(holeWDp:Float,scaleX:Float,
  screenWDp:Float=360f,guardDp:Float=0f):Float{
  // Derived from the exclusion perimeter: guard centre, one
  // worst-case slot (44dp timer) and 10dp edge pad per side.
  // A fixed 138dp starved the trailing slot once the privacy
  // inset mirrored, truncating the countdown.
  val g=if(guardDp>0f)guardDp else exclusionGuardDp(holeWDp,holeWDp)
  return (maxOf(138f,g+108f)*scaleX)
   .coerceAtMost(maxOf(150f,0.46f*screenWDp))}
 // System pills, measured: charging/silent 265pt, ring 200pt
 // on a 393pt phone, scaled the same way.
 fun systemPillWidthDp(kind:String,screenWDp:Float=360f):Float=
  // Charging carries label + rolling percent + battery glyph:
  // floor it so the percent can never clip at small widths.
  if(kind=="ring")0.46f*screenWDp
  else maxOf(196f,0.54f*screenWDp)
 // Expanded/banner: screen width minus 24 (12dp margins), radius 44.
 fun expandedWidthDp(screenWDp:Float):Float=
  (screenWDp-32f).coerceIn(240f,380f)
 // Detached bubble is a CIRCLE: width always equals the shell
 // height it sits beside (pillHeightDp), never a 62dp oval for
 // timers or a 37dp-wide/49dp-tall oval for media.
 fun bubbleWidthDp(isTimer:Boolean,scaleX:Float,holeHDp:Float=18f,
  scaleY:Float=1f):Float=pillHeightDp(holeHDp,scaleY)
 /** Distance from the shell's right edge to the far edge of the
  * right-side extras, in shell order: bubble, then privacy. */
 fun rightExtraDp(bubbleWDp:Float?,privacyOutside:Boolean):Float{
  var x=0f
  if(bubbleWDp!=null)x+=SIDE_GAP_DP+bubbleWDp
  if(privacyOutside)x+=SIDE_GAP_DP+PRIVACY_CIRCLE_DP
  return x}
 /** Window width for a shell preset: symmetric around the shell
  * centre (so the shell never shifts), small touch pad on the
  * left, extras plus a small pad on the right. */
 fun windowWidthDp(presetWDp:Float,rightExtraDp:Float):Float=
  // Asymmetric: small pad on the left, extras room only on the
  // right where the bubble/privacy disc actually sit. The old
  // symmetric window mirrored the extras room as dead touch pad
  // on the left -- the oversized mask covering content beneath.
  // The renderer receives the resulting centre offset.
  presetWDp+2f*rightExtraDp+2f*TOUCH_PAD_X_DP
 /** Shell centre relative to window centre (dp, negative =
  * left of centre) for the asymmetric window above. */
 fun shellCentreOffsetDp(rightExtraDp:Float):Float=
  0f
 fun windowHeightDp(presetHDp:Float):Float=
  maxOf(presetHDp,36.7f)+TOUCH_TOP_DP+TOUCH_BOTTOM_DP
 /** Stack (all-cards) shell height: up to four 76dp cards
  * with 8dp gaps inside 12dp vertical padding, plus a slim
  * "+n more" row when more activities are waiting. Shared
  * by renderer and window tier so the shell never clips
  * the first or last card. */
 fun mapsCompactWidthDp(idleWDp:Float):Float=maxOf(idleWDp+80f,146f)
 fun flashExpandedSizeDp(expandedWDp:Float): Pair<Float, Float> =
  Pair(minOf(expandedWDp*0.48f,168f), minOf(expandedWDp*0.52f,180f))
 // Empty camera/status-bar row above the first stack card:
 // the shell top pin sits in the status bar, so a card flush
 // to the shell top rendered under the clock/icons and across
 // the lens during stack grow (#13). Renderer pads by this
 // same inset (MorphLayer), keeping the two in agreement.
 const val STACK_TOP_INSET_DP=16f
 fun stackHeightDp(count:Int):Float{
  val shown=count.coerceIn(1,4)
  return STACK_TOP_INSET_DP+shown*64f+(shown-1)*8f+24f+
   if(count>4)30f else 0f}}
object CutoutProbe{
 fun probe(ctx:Context,cutout:DisplayCutout?=null):CutoutInfo{
  val wm=ctx.getSystemService(WindowManager::class.java)
  val metrics=wm.maximumWindowMetrics; val b=metrics.bounds
  val density=ctx.resources.displayMetrics.density.coerceAtLeast(0.1f)
  val sw=b.width()/density; val sh=b.height()/density
  val dc=cutout?:try{metrics.windowInsets.displayCutout}catch(e:Exception){null}
  val rotation=try{ctx.display?.rotation?:Surface.ROTATION_0}
   catch(e:Exception){Surface.ROTATION_0}
  @Suppress("DEPRECATION") val rotation2=try{
   wm.defaultDisplay.rotation}catch(e:Exception){rotation}
  val displayId=try{ctx.display?.displayId?:0}catch(e:Exception){0}
  val statusDp=statusBarDp(ctx)
  val landscape=rotation2==Surface.ROTATION_90||rotation2==Surface.ROTATION_270
  fun classify(wDp:Float,hDp:Float,cxDp:Float):CutoutType=when{
   landscape->CutoutType.LANDSCAPE_EDGE
   wDp in 60f..150f&&hDp in 20f..44f&&abs(cxDp-sw/2f)<=sw*0.12f->CutoutType.PILL
   wDp>60f->CutoutType.NOTCH
   cxDp<sw*0.25f->CutoutType.CORNER_LEFT
   cxDp>sw*0.75f->CutoutType.CORNER_RIGHT
   abs(cxDp-sw/2f)<=sw*0.08f->CutoutType.CENTER_HOLE
   cxDp<sw/2f->CutoutType.CORNER_LEFT else->CutoutType.CORNER_RIGHT}
  // Preferred source: the cutout path bounds are the physical
  // shape (lens/notch outline), so their centre is the centre
  // the shell must sit on and their size is what the idle shell
  // pads around. Bounding rects are the fallback: on the S24
  // the rect is a status-bar-height strip (19x34dp) whose
  // centre sits above the lens, which put the island too high.
  val pathBounds=try{dc?.cutoutPath?.let{path->
   val r=RectF();path.computeBounds(r,true)
   if(r.width()>0f&&r.height()>0f)r else null}}catch(e:Exception){null}
  if(pathBounds!=null){
   val wDp=pathBounds.width()/density;val hDp=pathBounds.height()/density
   val cxDp=pathBounds.centerX()/density;val cyDp=pathBounds.centerY()/density
   // Sanity: a top cutout in portrait, or a side cutout in
   // landscape; reject full-width / absurd shapes some OEMs
   // report and fall through to the rects.
   val plausible=wDp<sw*0.65f&&hDp<sh*0.25f&&
    pathBounds.left>=-density*2f&&pathBounds.right<=b.width()+density*2f&&
    pathBounds.top>=-density*2f&&pathBounds.bottom<=b.height()+density*2f&&
    (landscape||cyDp<statusDp*2f)
   if(plausible){
    val type=classify(wDp,hDp,cxDp)
    // Punch-hole path bounds can be a status-bar strip, not the
    // lens: a tall narrow shape is a round hole whose diameter
    // is its width. Report the diameter both ways so fit,
    // pill height and centre math use the real lens.
    val hole=type==CutoutType.CENTER_HOLE||
     type==CutoutType.CORNER_LEFT||type==CutoutType.CORNER_RIGHT
    return if(hole&&hDp>wDp*1.35f)
     CutoutInfo(type,cxDp,cyDp,wDp,wDp,sw,sh,rotation2,
      displayId,fromPath=true)
    else CutoutInfo(type,cxDp,cyDp,wDp,hDp,sw,sh,rotation2,
     displayId,fromPath=true)}}
  val rects=(dc?.boundingRects?:emptyList()).filter{it.width()>0&&it.height()>0}
  // Sanity: reject full-width rects and cap height at status bar.
  val top=rects.filter{it.top<=statusDp*density*1.5f&&it.width()<b.width()*0.5f}
  fun info(t:CutoutType,r:Rect?):CutoutInfo{
   if(r==null)return CutoutInfo(t,sw/2f,statusDp/2f,0f,0f,sw,sh,rotation2,displayId)
   val h=minOf(r.height()/density,statusDp.coerceAtLeast(24f))
   val w=r.width()/density
   // Punch-hole rects can report full status-bar height; the
   // lens is round, diameter is the smaller side. Centre from
   // the rect itself (fallback only -- path bounds above are
   // the accurate centre when the platform provides them).
   val hole=t==CutoutType.CENTER_HOLE||t==CutoutType.CORNER_LEFT||t==CutoutType.CORNER_RIGHT
   val d=minOf(w,h)
   return CutoutInfo(t,r.exactCenterX()/density,r.exactCenterY()/density,
    if(hole)d else w,if(hole)d else h,sw,sh,rotation2,displayId)}
  if(landscape){
   val edge=rects.firstOrNull(); return info(CutoutType.LANDSCAPE_EDGE,edge)}
  if(top.size>=2){
   val l=top.minBy{it.left}; val r=top.maxBy{it.right}
   val span=Rect(l.left,minOf(l.top,r.top),r.right,maxOf(l.bottom,r.bottom)); return info(CutoutType.DUAL,span)}
  val r=top.maxByOrNull{it.width()}?:return info(CutoutType.NONE,null)
  return info(classify(r.width()/density,r.height()/density,
   r.exactCenterX()/density),r)}
 private fun statusBarDp(ctx:Context):Float{
  val id=ctx.resources.getIdentifier("status_bar_height","dimen","android")
  return if(id>0)ctx.resources.getDimensionPixelSize(id)/ctx.resources.displayMetrics.density else 24f}}
