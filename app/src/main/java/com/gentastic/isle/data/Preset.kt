package com.gentastic.isle.data

/** A named, shareable island adjustment preset. Mode is the
 * cutout style the adjustment belongs to: "camera" (punch-hole
 * fit) or "dynamic" (wide capsule). Pure data + hand-rolled
 * JSON so import validation is unit-testable without Android. */
data class IslandPreset(
 val name:String,val mode:String,
 val x:Float,val y:Float,val scaleX:Float,val scaleY:Float,
 val blank:Float,val compact:Float,val expanded:Float,
 val shape:String,val exclPad:Float,val exclScale:Float,
 val exclX:Float,val exclY:Float){
 fun toJson():String{
  fun f(v:Float)="%.4f".format(java.util.Locale.US,v)
  return "{\"islePreset\":1,\"name\":\"${escape(name)}\","+
   "\"mode\":\"$mode\",\"x\":${f(x)},\"y\":${f(y)},"+
   "\"scaleX\":${f(scaleX)},\"scaleY\":${f(scaleY)},"+
   "\"blank\":${f(blank)},\"compact\":${f(compact)},"+
   "\"expanded\":${f(expanded)},\"shape\":\"$shape\","+
   "\"exclPad\":${f(exclPad)},\"exclScale\":${f(exclScale)},"+
   "\"exclX\":${f(exclX)},\"exclY\":${f(exclY)}}"}
 companion object{
  private fun escape(s:String)=s.replace("\\","\\\\")
   .replace("\"","\\\"").replace("\n"," ")
  fun cleanName(s:String)=s.trim().take(40)
   .ifBlank{"Preset"}
  /** Parse + validate an imported preset. Returns null on any
   * malformed/out-of-range input; never throws. */
  fun fromJson(text:String):IslandPreset?{
   if(text.length>8192||!text.contains("\"islePreset\""))return null
   fun num(k:String):Float?=
    Regex("\"$k\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?)")
     .find(text)?.groupValues?.get(1)?.toFloatOrNull()
   fun str(k:String):String?=
    Regex("\"$k\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
     .find(text)?.groupValues?.get(1)
     ?.replace("\\\"","\"")?.replace("\\\\","\\")
   val mode=str("mode")?:return null
   if(mode!="camera"&&mode!="dynamic")return null
   val shape=str("shape")?:"circle"
   if(shape!="circle"&&shape!="capsule")return null
   val x=num("x")?:return null;val y=num("y")?:return null
   val sx=num("scaleX")?:return null;val sy=num("scaleY")?:return null
   val blank=num("blank")?:1f;val compact=num("compact")?:1f
   val expanded=num("expanded")?:1f
   val pad=num("exclPad")?:6f;val es=num("exclScale")?:1f
   val ex=num("exclX")?:0f;val ey=num("exclY")?:0f
   val all=listOf(x,y,sx,sy,blank,compact,expanded,pad,es,ex,ey)
   if(all.any{it.isNaN()||it.isInfinite()})return null
   if(x !in -400f..400f||y !in -200f..600f)return null
   if(sx !in 0.05f..2.2f||sy !in 0.05f..2.2f)return null
   if(blank !in 0.5f..1.8f||compact !in 0.7f..1.4f||
    expanded !in 0.8f..1.15f)return null
   if(pad !in 0f..16f||es !in 0.8f..1.4f)return null
   if(ex !in -16f..16f||ey !in -16f..16f)return null
   return IslandPreset(cleanName(str("name")?:"Preset"),mode,
    x,y,sx,sy,blank,compact,expanded,shape,pad,es,ex,ey)}}}
