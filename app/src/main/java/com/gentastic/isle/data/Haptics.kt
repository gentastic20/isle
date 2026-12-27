package com.gentastic.isle.data
import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** Apple-style haptics, mapped to Android primitives/waveforms.
 * Impact/selection/notification families: short crisp taps for
 * selection, softer medium impact for expand, light for collapse,
 * rigid/heavy at long-press threshold, two-pulse success/warning.
 * No haptics for passive updates or banner arrivals. */
object IsleHaptics{
 enum class Kind{TAP,EXPAND,COLLAPSE,SELECT,SLIDER,SLIDER_END,TOGGLE_ON,TOGGLE_OFF,LONG,SUCCESS,WARNING,SCRUB,END}
 private var lastMs=0L
 fun play(ctx:Context,kind:Kind){
  val now=System.currentTimeMillis()
  // Throttle selection/scrub ticks so a fast drag is a texture,
  // not a buzzsaw.
  if((kind==Kind.SLIDER||kind==Kind.SCRUB||kind==Kind.SELECT)&&now-lastMs<35L)return
  lastMs=now
  try{
   val vib=if(Build.VERSION.SDK_INT>=31)
    ctx.getSystemService(VibratorManager::class.java)?.defaultVibrator
   else @Suppress("DEPRECATION") ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
   if(vib==null||!vib.hasVibrator())return
   val (timings,amps)=when(kind){
    Kind.TAP->longArrayOf(10,8,10) to intArrayOf(90,0,150)
    Kind.EXPAND->longArrayOf(10,8,12) to intArrayOf(80,0,140)
    Kind.COLLAPSE->longArrayOf(12) to intArrayOf(80)
    Kind.SELECT->longArrayOf(8) to intArrayOf(75)
    Kind.SLIDER->longArrayOf(8) to intArrayOf(45)
    Kind.SCRUB->longArrayOf(8) to intArrayOf(65)
    Kind.SLIDER_END->longArrayOf(10) to intArrayOf(170)
    Kind.TOGGLE_ON->longArrayOf(12) to intArrayOf(150)
    Kind.TOGGLE_OFF->longArrayOf(10) to intArrayOf(100)
    Kind.LONG->longArrayOf(18) to intArrayOf(215)
    Kind.SUCCESS->longArrayOf(12,68,18) to intArrayOf(160,0,225)
    Kind.WARNING,Kind.END->longArrayOf(20,90,20) to intArrayOf(225,0,225)}
   val effect=if(vib.hasAmplitudeControl())
    VibrationEffect.createWaveform(timings,amps,-1)
   else VibrationEffect.createWaveform(timings,-1)
   if(Build.VERSION.SDK_INT>=33)
    vib.vibrate(effect,VibrationAttributes.createForUsage(
     VibrationAttributes.USAGE_TOUCH))
   else @Suppress("DEPRECATION") vib.vibrate(effect)
  }catch(e:Exception){}}}
