package com.gentastic.isle.data
import android.content.Context
import android.graphics.Rect
import android.view.DisplayCutout
import android.view.Surface
import android.view.WindowManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.abs
enum class CutoutType{CENTER_HOLE,CORNER_LEFT,CORNER_RIGHT,NOTCH,PILL,DUAL,NONE,LANDSCAPE_EDGE}
data class CutoutInfo(val type:CutoutType,val centerXDp:Float,val centerYDp:Float,val widthDp:Float,val heightDp:Float,
 val screenWDp:Float,val screenHDp:Float,val rotation:Int,val displayId:Int){
 val anchorOffsetFromCenterDp get()=centerXDp-screenWDp/2f}
object CutoutStore{val info=MutableStateFlow<CutoutInfo?>(null)}
object CutoutProbe{
 fun probe(ctx:Context,cutout:DisplayCutout?=null):CutoutInfo{
  val wm=ctx.getSystemService(WindowManager::class.java)
  val metrics=wm.maximumWindowMetrics; val b=metrics.bounds
  val density=ctx.resources.displayMetrics.density.coerceAtLeast(0.1f)
  val sw=b.width()/density; val sh=b.height()/density
  val dc=cutout?:try{metrics.windowInsets.displayCutout}catch(e:Exception){null}
  val rotation=try{ctx.display?.rotation?:Surface.ROTATION_0}catch(e:Exception){Surface.ROTATION_0}
  val displayId=try{ctx.display?.displayId?:0}catch(e:Exception){0}
  val statusDp=statusBarDp(ctx)
  val rects=(dc?.boundingRects?:emptyList()).filter{it.width()>0&&it.height()>0}
  // Sanity: reject HyperOS-style full-width rects and cap height at status bar.
  val top=rects.filter{it.top<=statusDp*density*1.5f&&it.width()<b.width()*0.5f}
  fun info(t:CutoutType,r:Rect?):CutoutInfo{
   if(r==null)return CutoutInfo(t,sw/2f,statusDp/2f,0f,0f,sw,sh,rotation,displayId)
   val h=minOf(r.height()/density,statusDp.coerceAtLeast(24f))
   val w=r.width()/density
   // Punch-hole rects report full status-bar height (S24: 19x34dp) —
   // the lens is round, diameter is the smaller side. Using h as-is
   // made a vertical capsule. Centre from the rect itself.
   val hole=t==CutoutType.CENTER_HOLE||t==CutoutType.CORNER_LEFT||t==CutoutType.CORNER_RIGHT
   val d=minOf(w,h)
   return CutoutInfo(t,r.exactCenterX()/density,r.exactCenterY()/density,
    if(hole)d else w,if(hole)d else h,sw,sh,rotation,displayId)}
  if(rotation==Surface.ROTATION_90||rotation==Surface.ROTATION_270){
   val edge=rects.firstOrNull(); return info(CutoutType.LANDSCAPE_EDGE,edge)}
  if(top.size>=2){
   val l=top.minBy{it.left}; val r=top.maxBy{it.right}
   val span=Rect(l.left,minOf(l.top,r.top),r.right,maxOf(l.bottom,r.bottom)); return info(CutoutType.DUAL,span)}
  val r=top.maxByOrNull{it.width()}?:return info(CutoutType.NONE,null)
  val wDp=r.width()/density; val hDp=r.height()/density; val cx=r.exactCenterX()/density
  val type=when{
   wDp in 60f..140f&&hDp in 24f..40f->CutoutType.PILL
   wDp>60f->CutoutType.NOTCH
   cx<sw*0.25f->CutoutType.CORNER_LEFT
   cx>sw*0.75f->CutoutType.CORNER_RIGHT
   abs(cx-sw/2f)<=sw*0.08f->CutoutType.CENTER_HOLE
   cx<sw/2f->CutoutType.CORNER_LEFT else->CutoutType.CORNER_RIGHT}
  return info(type,r)}
 private fun statusBarDp(ctx:Context):Float{
  val id=ctx.resources.getIdentifier("status_bar_height","dimen","android")
  return if(id>0)ctx.resources.getDimensionPixelSize(id)/ctx.resources.displayMetrics.density else 24f}}
