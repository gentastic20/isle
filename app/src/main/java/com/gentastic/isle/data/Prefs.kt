package com.gentastic.isle.data
import android.content.Context
import android.content.SharedPreferences
class Prefs(c:Context){private val p=c.getSharedPreferences("isle",0)
 init{
  // v6: placement/size are automatic from the cutout path now,
  // and the shell centre math changed (it sat right of the lens
  // by a fixed offset). Stored calibration was compensating for
  // the old geometry, so reset it once: auto fit is the default,
  // calibration is only a small offset/fallback tweak after that.
  if(!p.getBoolean("v6",false)){val e=p.edit()
   p.all.keys.filter{it.startsWith("calib")}.forEach{e.remove(it)}
   e.putBoolean("v6",true).putBoolean("calibrated",false).apply()}}
 var enabled get()=p.getBoolean("enabled",true); set(v)=p.edit().putBoolean("enabled",v).apply()
 var media get()=p.getBoolean("media",true); set(v)=p.edit().putBoolean("media",v).apply()
 var peeks get()=p.getBoolean("peeks",true); set(v)=p.edit().putBoolean("peeks",v).apply()
 var size get()=p.getFloat("size",1f); set(v)=p.edit().putFloat("size",v).apply()
 // Calibration offset on top of the automatic cutout centre,
 // per display+rotation via key suffix. Zero = exact auto fit;
 // only needed when detection is off or unavailable.
 private fun legacy(k:String)=k.removeSuffix("_camera")
  .removeSuffix("_dynamic")
 fun calibX(k:String="")=p.getFloat("calibX$k",
  p.getFloat("calibX${legacy(k)}",0f))
 fun setCalibX(v:Float,k:String="")=p.edit().putFloat("calibX$k",v).apply()
 fun calibY(k:String="")=p.getFloat("calibY$k",
  p.getFloat("calibY${legacy(k)}",0f))
 fun setCalibY(v:Float,k:String="")=p.edit().putFloat("calibY$k",v).apply()
 // Independent horizontal / vertical size tweak. Both fall back
 // to the legacy uniform calibScale. 1.0 = automatic size
 // (cutout plus padding); the sliders only nudge from there.
 // Size range is 5%..220% on both axes: near-invisible at the
 // floor, still wide at the ceiling. Clamped on read and write
 // so a stored value can never sit outside the slider range.
 fun calibScaleX(k:String="")=p.getFloat("calibScaleX$k",p.getFloat("calibScaleX${legacy(k)}",p.getFloat("calibScale$k",1f))).coerceIn(0.05f,2.2f)
 fun setCalibScaleX(v:Float,k:String="")=p.edit().putFloat("calibScaleX$k",v.coerceIn(0.05f,2.2f)).apply()
 fun calibScaleY(k:String="")=p.getFloat("calibScaleY$k",p.getFloat("calibScaleY${legacy(k)}",p.getFloat("calibScale$k",1f))).coerceIn(0.05f,2.2f)
 fun setCalibScaleY(v:Float,k:String="")=p.edit().putFloat("calibScaleY$k",v.coerceIn(0.05f,2.2f)).apply()
 var blankScale get()=p.getFloat("blankScale",1f).coerceIn(0.5f,1.8f); set(v)=p.edit().putFloat("blankScale",v.coerceIn(0.5f,1.8f)).apply()
 var compactScale get()=p.getFloat("compactScale",1f).coerceIn(0.7f,1.4f); set(v)=p.edit().putFloat("compactScale",v.coerceIn(0.7f,1.4f)).apply()
 var expandedScale get()=p.getFloat("expandedScale",1f).coerceIn(0.8f,1.15f); set(v)=p.edit().putFloat("expandedScale",v.coerceIn(0.8f,1.15f)).apply()
 var calibShape get()=p.getString("calibShape","circle")?:"circle"; set(v)=p.edit().putString("calibShape",v).apply()
 var opening get()=p.getString("opening","auto")?:"auto"; set(v)=p.edit().putString("opening",v).apply()
 var idleVisibility get()=p.getString("idleVisibility","invisible")?:"invisible"; set(v)=p.edit().putString("idleVisibility",v).apply()
 var calibrated get()=p.getBoolean("calibrated",false); set(v)=p.edit().putBoolean("calibrated",v).apply()
 // Idle shell: fit the camera cutout plus padding by default
 // ("camera"); "dynamic" is the wide capsule option. An explicit
 // stored choice is respected; only the fresh-install default
 // changed.
 var idleMode get()=p.getString("idleMode","camera")?:"camera"; set(v)=p.edit().putString("idleMode",v).apply()
 // Adjustment sets are stored per cutout style: punch-hole
 // ("camera") and wide capsule ("dynamic") never share
 // position/size. Key = display/rotation suffix + mode.
 fun modeKey(base:String,mode:String=idleMode)=
  base+"_"+(if(mode=="dynamic")"dynamic" else "camera")
 // Camera-exclusion perimeter fine adjust. Defaults are the
 // exact detected cutout + 6dp clearance: automatic, the
 // user never has to think about it.
 var exclPad get()=p.getFloat("exclPad",6f).coerceIn(0f,16f)
  set(v)=p.edit().putFloat("exclPad",v.coerceIn(0f,16f)).apply()
 var exclScale get()=p.getFloat("exclScale",1f).coerceIn(0.8f,1.4f)
  set(v)=p.edit().putFloat("exclScale",v.coerceIn(0.8f,1.4f)).apply()
 var exclX get()=p.getFloat("exclX",0f).coerceIn(-16f,16f)
  set(v)=p.edit().putFloat("exclX",v.coerceIn(-16f,16f)).apply()
 var exclY get()=p.getFloat("exclY",0f).coerceIn(-16f,16f)
  set(v)=p.edit().putFloat("exclY",v.coerceIn(-16f,16f)).apply()
 var iosMode get()=p.getBoolean("iosMode",true); set(v)=p.edit().putBoolean("iosMode",v).apply()
 var animSpeed get()=p.getFloat("animSpeed",1f).coerceIn(0.5f,2f); set(v)=p.edit().putFloat("animSpeed",v.coerceIn(0.5f,2f)).apply()
 /** Reference defaults, complete: every preference the mode
  * governs returns to its default in one edit. Saved presets
  * and onboarding/update state survive. Turning the mode off
  * only flips the flag, preserving all tweaks. */
 fun applyIosDefaults(){val e=p.edit();e.putBoolean("iosMode",true)
  e.putFloat("animSpeed",1f);e.putFloat("blankScale",1f)
  e.putFloat("compactScale",1f);e.putFloat("expandedScale",1f)
  e.putFloat("size",1f);e.putString("idleMode","camera")
  e.putString("calibShape","circle");e.putString("opening","auto")
  e.putString("idleVisibility","invisible")
  e.putBoolean("landscapeAtCamera",true)
  e.putBoolean("swallowOutsideTap",true)
  e.putBoolean("recentFocus",true);e.remove("priorityOrder")
  e.putFloat("hairline",0.75f);e.putFloat("indSize",0.85f)
  e.putBoolean("liquidGlass",false);e.putBoolean("lyrics",true)
  e.putBoolean("media",true);e.putBoolean("peeks",true)
  e.putFloat("exclPad",6f);e.putFloat("exclScale",1f)
  e.putFloat("exclX",0f);e.putFloat("exclY",0f)
  e.putFloat("touchTopDp",22f)
  for(k in listOf("indMic","indCamera","indBluetooth","indWifi",
   "indAirplane","indDnd","indBattery","indSilent",
   "indRecording","indFlashlight"))e.putBoolean(k,true)
  e.putBoolean("indLocation",false)
  for(k in p.all.keys)if(k.startsWith("calibX")||
   k.startsWith("calibY")||k.startsWith("calibScale"))e.remove(k)
  e.putBoolean("calibrated",false)
  e.apply()}
 var liquidGlass get()=p.getBoolean("liquidGlass",false); set(v)=p.edit().putBoolean("liquidGlass",v).apply()
 // Indicator customisation: one switch per indicator the
 // island can show (privacy first, then system state). All
 // default on; off hides that indicator everywhere. The
 // overlay reads these through listen() like calibration,
 // so a toggle lands on the island immediately.
 var indMic get()=p.getBoolean("indMic",true); set(v)=p.edit().putBoolean("indMic",v).apply()
 var indCamera get()=p.getBoolean("indCamera",true); set(v)=p.edit().putBoolean("indCamera",v).apply()
 var indLocation get()=p.getBoolean("indLocation",false); set(v)=p.edit().putBoolean("indLocation",v).apply()
  // Top padding offset offset from the automatic cutout centre.
  // Default 22dp (S24 calibrated to 17.2dp via Settings → Island → Calibration → Top padding).
  var touchTopDp get()=p.getFloat("touchTopDp",22f).coerceIn(10f,40f); set(v)=p.edit().putFloat("touchTopDp",v.coerceIn(10f,40f)).apply()
 var indBluetooth get()=p.getBoolean("indBluetooth",true); set(v)=p.edit().putBoolean("indBluetooth",v).apply()
 var indWifi get()=p.getBoolean("indWifi",true); set(v)=p.edit().putBoolean("indWifi",v).apply()
 var indAirplane get()=p.getBoolean("indAirplane",true); set(v)=p.edit().putBoolean("indAirplane",v).apply()
 var indDnd get()=p.getBoolean("indDnd",true); set(v)=p.edit().putBoolean("indDnd",v).apply()
 var indBattery get()=p.getBoolean("indBattery",true); set(v)=p.edit().putBoolean("indBattery",v).apply()
 var indSilent get()=p.getBoolean("indSilent",true); set(v)=p.edit().putBoolean("indSilent",v).apply()
 var landscapeAtCamera get()=p.getBoolean("landscapeAtCamera",true); set(v)=p.edit().putBoolean("landscapeAtCamera",v).apply()
 var swallowOutsideTap get()=p.getBoolean("swallowOutsideTap",true); set(v)=p.edit().putBoolean("swallowOutsideTap",v).apply()
 var indRecording get()=p.getBoolean("indRecording",true); set(v)=p.edit().putBoolean("indRecording",v).apply()
 var indFlashlight get()=p.getBoolean("indFlashlight",true); set(v)=p.edit().putBoolean("indFlashlight",v).apply()
 var lyrics get()=p.getBoolean("lyrics",true); set(v)=p.edit().putBoolean("lyrics",v).apply()
 // Indicator scale and shell hairline width, clamped on read
 // and write like the calibration scales so a stored value
 // can never sit outside the slider range.
 var indSize get()=p.getFloat("indSize",0.85f).coerceIn(0.6f,1.4f)
  set(v)=p.edit().putFloat("indSize",v.coerceIn(0.6f,1.4f)).apply()
 var hairline get()=p.getFloat("hairline",0.75f).coerceIn(0.5f,2.0f)
  set(v)=p.edit().putFloat("hairline",v.coerceIn(0.5f,2.0f)).apply()
 // Activity priority order (csv of category keys). Default
 // is the reference order; settings reorders it and the
 // store ranks/swipe-cycles by it live.
 var priorityOrder get()=PriorityOrder.parse(
  p.getString("priorityOrder",null))
  set(v)=p.edit().putString("priorityOrder",
   PriorityOrder.serialize(v)).apply()
 // When on, the most recently interacted/foreground app's
 // activity owns the island (over priority order).
 var recentFocus get()=p.getBoolean("recentFocus",true)
  set(v)=p.edit().putBoolean("recentFocus",v).apply()
 var onboarded get()=p.getBoolean("onboarded",false); set(v)=p.edit().putBoolean("onboarded",v).apply()
 var autoUpdate get()=p.getBoolean("autoUpdate",true); set(v)=p.edit().putBoolean("autoUpdate",v).apply()
 var lastUpdateCheck get()=p.getLong("lastUpdateCheck",0L); set(v)=p.edit().putLong("lastUpdateCheck",v).apply()
 // Realtime change feed: apply() updates memory synchronously and
 // fires listeners immediately, so the overlay can react to slider
 // drags frame-by-frame instead of polling (old 1s poll compared
 // calibX("") while sliders write calibX_<display>_<rotation> --
 // the snapshot never changed, so the pill never moved live).
 fun listen(cb:(String?)->Unit):SharedPreferences.OnSharedPreferenceChangeListener{
  val l=SharedPreferences.OnSharedPreferenceChangeListener{_,k->cb(k)}
  p.registerOnSharedPreferenceChangeListener(l);return l}
 fun unlisten(l:SharedPreferences.OnSharedPreferenceChangeListener)=
  p.unregisterOnSharedPreferenceChangeListener(l)
 fun resetCalibration(k:String=""){p.edit().remove("calibX$k").remove("calibY$k")
  .remove("calibScale$k").remove("calibScaleX$k").remove("calibScaleY$k")
  .putBoolean("calibrated",false).apply()}
 // Per-device fit + up to three saved size/dimension presets.
 // A preset is the full calibration tuple for one display key;
 // applying one writes it back through the same keys the
 // sliders use, so preview and overlay move together.
 /** Fit to this device: clear every calibration override so
  * the exact detected camera geometry is the default again.
  * Saved presets survive. */
 fun fitToDevice(){val e=p.edit()
  for(k in p.all.keys)if(k.startsWith("calib"))e.remove(k)
  // Fit means hug THIS device's camera: leaving the wide
  // dynamic idle mode on made Fit land on a 115dp pill that
  // ignored the lens entirely (the overshoot report).
  e.putString("idleMode","camera")
  e.putBoolean("calibrated",true).apply()}
 var lastSeenVersion get()=p.getString("lastSeenVersion","")?:""
  set(v)=p.edit().putString("lastSeenVersion",v).apply()
 fun hasPreset(slot:Int)=p.contains("preset${slot}X")
 fun savePreset(slot:Int,k:String=""){p.edit()
  .putFloat("preset${slot}X",calibX(k)).putFloat("preset${slot}Y",calibY(k))
  .putFloat("preset${slot}SX",calibScaleX(k))
  .putFloat("preset${slot}SY",calibScaleY(k))
  .putFloat("preset${slot}Blank",blankScale).putFloat("preset${slot}Compact",compactScale).putFloat("preset${slot}Expanded",expandedScale).putString("preset${slot}Shape",calibShape).apply()}
 fun applyPreset(slot:Int,k:String=""):Boolean{
  if(!hasPreset(slot))return false
  setCalibX(p.getFloat("preset${slot}X",0f),k)
  setCalibY(p.getFloat("preset${slot}Y",0f),k)
  setCalibScaleX(p.getFloat("preset${slot}SX",1f),k)
  setCalibScaleY(p.getFloat("preset${slot}SY",1f),k)
  blankScale=p.getFloat("preset${slot}Blank",1f);compactScale=p.getFloat("preset${slot}Compact",1f);expandedScale=p.getFloat("preset${slot}Expanded",1f);calibShape=p.getString("preset${slot}Shape","circle")?:"circle"
  calibrated=true;return true} // Named presets (unbounded list, JSON per entry), each bound
 // to its cutout style. Applying one switches style + writes
 // that style's adjustment set through the live keys.
 fun namedPresets():List<IslandPreset>{
  val raw=p.getString("namedPresets","")?:""
  if(raw.isBlank())return emptyList()
  return raw.split("\n").mapNotNull{IslandPreset.fromJson(it)}}
 private fun storePresets(list:List<IslandPreset>)=
  p.edit().putString("namedPresets",
   list.joinToString("\n"){it.toJson()}).apply()
 fun currentPreset(name:String,k:String):IslandPreset{
  val mk=modeKey(k)
  return IslandPreset(IslandPreset.cleanName(name),idleMode,
   calibX(mk),calibY(mk),calibScaleX(mk),calibScaleY(mk),
   blankScale,compactScale,expandedScale,calibShape,
   exclPad,exclScale,exclX,exclY)}
 fun saveNamedPreset(name:String,k:String):IslandPreset{
  val pr=currentPreset(name,k)
  storePresets(namedPresets().filter{it.name!=pr.name}+pr)
  return pr}
 fun renamePreset(old:String,new:String):Boolean{
  val list=namedPresets();if(list.none{it.name==old})return false
  storePresets(list.map{if(it.name==old)
   it.copy(name=IslandPreset.cleanName(new)) else it});return true}
 fun deletePreset(name:String)=
  storePresets(namedPresets().filter{it.name!=name})
 fun importPreset(json:String):IslandPreset?{
  val pr=IslandPreset.fromJson(json)?:return null
  storePresets(namedPresets().filter{it.name!=pr.name}+pr)
  return pr}
 fun applyNamedPreset(pr:IslandPreset,k:String){
  idleMode=pr.mode;val mk=modeKey(k,pr.mode)
  setCalibX(pr.x,mk);setCalibY(pr.y,mk)
  setCalibScaleX(pr.scaleX,mk);setCalibScaleY(pr.scaleY,mk)
  blankScale=pr.blank;compactScale=pr.compact
  expandedScale=pr.expanded;calibShape=pr.shape
  exclPad=pr.exclPad;exclScale=pr.exclScale
  exclX=pr.exclX;exclY=pr.exclY;calibrated=true}
}
