package com.gentastic.isle.data
import android.view.Choreographer
/** Frame-interval recorder for morph jank measurement.
 * Pure percentile math is unit-tested; Choreographer sampling
 * is opt-in so idle cost stays zero. */
object FrameStats{
 fun percentile(sorted:List<Long>,p:Double):Long{
  if(sorted.isEmpty())return 0L
  val i=((sorted.size-1)*p).toInt().coerceIn(0,sorted.lastIndex)
  return sorted[i]}
 data class Report(val frames:Int,val p50Ms:Double,val p90Ms:Double,
  val p99Ms:Double,val jankPct:Double)
 fun report(intervalsNs:List<Long>,budgetMs:Double=8.3):Report{
  if(intervalsNs.isEmpty())return Report(0,0.0,0.0,0.0,0.0)
  val s=intervalsNs.sorted()
  fun ms(v:Long)=v/1_000_000.0
  val jank=s.count{ms(it)>budgetMs*2}
  return Report(s.size,ms(percentile(s,0.50)),ms(percentile(s,0.90)),
   ms(percentile(s,0.99)),100.0*jank/s.size)}
 @Volatile private var running=false
 private val samples=mutableListOf<Long>()
 private var lastNs=0L
 private val cb=object:Choreographer.FrameCallback{
  override fun doFrame(t:Long){
   if(!running)return
   if(lastNs>0L)synchronized(samples){
    if(samples.size<6000)samples.add(t-lastNs)}
   lastNs=t;Choreographer.getInstance().postFrameCallback(this)}}
 fun start(){if(running)return;running=true;lastNs=0L
  synchronized(samples){samples.clear()}
  Choreographer.getInstance().postFrameCallback(cb)}
 fun stop():Report{running=false
  Choreographer.getInstance().removeFrameCallback(cb)
  return synchronized(samples){report(samples.toList())}}}
