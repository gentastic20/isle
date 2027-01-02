package com.gentastic.isle
import com.gentastic.isle.data.IslandGeom
import com.gentastic.isle.data.IslandPreset
import com.gentastic.isle.ui.MorphMotion
import org.junit.Assert.*
import org.junit.Test
class PresetGeomTest{
 @Test fun exclusionIsExactCutoutPlusClearance(){
  assertEquals(31f,IslandGeom.exclusionGuardDp(19f,19f,1f,6f),0.01f)
  assertEquals(19f,IslandGeom.exclusionGuardDp(19f,19f,1f,0f),0.01f)
  assertTrue(IslandGeom.exclusionGuardDp(19f,34f,1f,6f)>=31f)}
 @Test fun compactSlotFitsWorstTimerWithPrivacy(){
  val guard=IslandGeom.exclusionGuardDp(19f,19f,1f,6f)
  val w=IslandGeom.compactWidthDp(19f,1f,360f,guard)
  // pad 10 + slot + guard/2 each side; privacy widen mirrors inset
  val slot=(w+IslandGeom.PRIVACY_WIDEN_DP-20f-28f-guard)/2f
  assertTrue("slot $slot",slot>=40f)}
 @Test fun mediaHeightsFitColumn(){
  assertEquals(170f,IslandGeom.mediaExpandedHeightDp(false),0.01f)
  assertEquals(212f,IslandGeom.mediaExpandedHeightDp(true),0.01f)}
 @Test fun presetRoundTrip(){
  val p=IslandPreset("My Fit","dynamic",1.5f,-2f,1.1f,0.9f,
   1f,1f,1f,"capsule",7f,1.05f,2f,-1f)
  assertEquals(p,IslandPreset.fromJson(p.toJson()))}
 @Test fun presetRejectsMalformed(){
  assertNull(IslandPreset.fromJson("hello"))
  assertNull(IslandPreset.fromJson(
   "{\"islePreset\":1,\"mode\":\"evil\",\"x\":0,\"y\":0,\"scaleX\":1,\"scaleY\":1}"))
  assertNull(IslandPreset.fromJson(
   "{\"islePreset\":1,\"mode\":\"camera\",\"x\":9999,\"y\":0,\"scaleX\":1,\"scaleY\":1}"))
  assertNull(IslandPreset.fromJson(
   "{\"islePreset\":1,\"mode\":\"camera\",\"x\":0,\"y\":0,\"scaleX\":99,\"scaleY\":1}"))}
 @Test fun animSpeedScalesStiffness(){
  val slow=MorphMotion.spring(MorphMotion.Phase.EXPAND,0.5f)
  val fast=MorphMotion.spring(MorphMotion.Phase.EXPAND,2f)
  assertTrue(fast.stiffness>slow.stiffness*10f)
  assertEquals(slow.damping,fast.damping,0.001f)}}
