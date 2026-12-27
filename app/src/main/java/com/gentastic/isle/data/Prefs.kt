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
 var assistant get()=p.getBoolean("assistant",false); set(v)=p.edit().putBoolean("assistant",v).apply()
 var size get()=p.getFloat("size",1f); set(v)=p.edit().putFloat("size",v).apply()
 // Calibration offset on top of the automatic cutout centre,
 // per display+rotation via key suffix. Zero = exact auto fit;
 // only needed when detection is off or unavailable.
 fun calibX(k:String="")=p.getFloat("calibX$k",0f); fun setCalibX(v:Float,k:String="")=p.edit().putFloat("calibX$k",v).apply()
 fun calibY(k:String="")=p.getFloat("calibY$k",0f); fun setCalibY(v:Float,k:String="")=p.edit().putFloat("calibY$k",v).apply()
 // Independent horizontal / vertical size tweak. Both fall back
 // to the legacy uniform calibScale. 1.0 = automatic size
 // (cutout plus padding); the sliders only nudge from there.
 // Size range is 5%..220% on both axes: near-invisible at the
 // floor, still wide at the ceiling. Clamped on read and write
 // so a stored value can never sit outside the slider range.
 fun calibScaleX(k:String="")=p.getFloat("calibScaleX$k",p.getFloat("calibScale$k",1f)).coerceIn(0.05f,2.2f)
 fun setCalibScaleX(v:Float,k:String="")=p.edit().putFloat("calibScaleX$k",v.coerceIn(0.05f,2.2f)).apply()
 fun calibScaleY(k:String="")=p.getFloat("calibScaleY$k",p.getFloat("calibScale$k",1f)).coerceIn(0.05f,2.2f)
 fun setCalibScaleY(v:Float,k:String="")=p.edit().putFloat("calibScaleY$k",v.coerceIn(0.05f,2.2f)).apply()
 var calibShape get()=p.getString("calibShape","circle")?:"circle"; set(v)=p.edit().putString("calibShape",v).apply()
 var opening get()=p.getString("opening","auto")?:"auto"; set(v)=p.edit().putString("opening",v).apply()
 var idleVisibility get()=p.getString("idleVisibility","invisible")?:"invisible"; set(v)=p.edit().putString("idleVisibility",v).apply()
 var calibrated get()=p.getBoolean("calibrated",false); set(v)=p.edit().putBoolean("calibrated",v).apply()
 // Idle shell: fit the camera cutout plus padding by default
 // ("camera"); "dynamic" is the wide capsule option. An explicit
 // stored choice is respected; only the fresh-install default
 // changed.
 var idleMode get()=p.getString("idleMode","camera")?:"camera"; set(v)=p.edit().putString("idleMode",v).apply()
 var glassBlur get()=p.getBoolean("glassBlur",true); set(v)=p.edit().putBoolean("glassBlur",v).apply()
 var liquidGlass get()=p.getBoolean("liquidGlass",true); set(v)=p.edit().putBoolean("liquidGlass",v).apply()
 // Indicator customisation: one switch per indicator the
 // island can show (privacy first, then system state). All
 // default on; off hides that indicator everywhere. The
 // overlay reads these through listen() like calibration,
 // so a toggle lands on the island immediately.
 var indMic get()=p.getBoolean("indMic",true); set(v)=p.edit().putBoolean("indMic",v).apply()
 var indCamera get()=p.getBoolean("indCamera",true); set(v)=p.edit().putBoolean("indCamera",v).apply()
 var indLocation get()=p.getBoolean("indLocation",true); set(v)=p.edit().putBoolean("indLocation",v).apply()
 var indBluetooth get()=p.getBoolean("indBluetooth",true); set(v)=p.edit().putBoolean("indBluetooth",v).apply()
 var indWifi get()=p.getBoolean("indWifi",true); set(v)=p.edit().putBoolean("indWifi",v).apply()
 var indAirplane get()=p.getBoolean("indAirplane",true); set(v)=p.edit().putBoolean("indAirplane",v).apply()
 var indDnd get()=p.getBoolean("indDnd",true); set(v)=p.edit().putBoolean("indDnd",v).apply()
 var indBattery get()=p.getBoolean("indBattery",true); set(v)=p.edit().putBoolean("indBattery",v).apply()
 var indSilent get()=p.getBoolean("indSilent",true); set(v)=p.edit().putBoolean("indSilent",v).apply()
 // Status-bar replacement: time and system indicators move
 // around the island. Default off -- it changes what the top
 // of every screen looks like, so it is opt-in only.
 var landscapeAtCamera get()=p.getBoolean("landscapeAtCamera",true); set(v)=p.edit().putBoolean("landscapeAtCamera",v).apply()
 var swallowOutsideTap get()=p.getBoolean("swallowOutsideTap",true); set(v)=p.edit().putBoolean("swallowOutsideTap",v).apply()
 var indRecording get()=p.getBoolean("indRecording",true); set(v)=p.edit().putBoolean("indRecording",v).apply()
 var indFlashlight get()=p.getBoolean("indFlashlight",true); set(v)=p.edit().putBoolean("indFlashlight",v).apply()
 var statusBar get()=p.getBoolean("statusBar",false); set(v)=p.edit().putBoolean("statusBar",v).apply()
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
 var onboarded get()=p.getBoolean("onboarded",false); set(v)=p.edit().putBoolean("onboarded",v).apply()
 var geminiKey get()=p.getString("geminiKey","")?:""; set(v)=p.edit().putString("geminiKey",v).apply()
 var autoUpdate get()=p.getBoolean("autoUpdate",true); set(v)=p.edit().putBoolean("autoUpdate",v).apply()
 var lastUpdateCheck get()=p.getLong("lastUpdateCheck",0L); set(v)=p.edit().putLong("lastUpdateCheck",v).apply()
 var touchDiagnostic get()=p.getString("touchDiagnostic","No island touch recorded yet")?:"No island touch recorded yet"; set(v)=p.edit().putString("touchDiagnostic",v).apply()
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
  .putBoolean("calibrated",false).apply()}}
