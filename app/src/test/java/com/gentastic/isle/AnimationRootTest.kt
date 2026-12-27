package com.gentastic.isle
import com.gentastic.isle.data.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
class AnimationRootTest{
 @After fun clean(){IslandStore.dismissTransient()
  IslandStore.removeActivity("media");IslandStore.removeActivity("timer")
  IslandStore.expanded.value=false;IslandStore.minimal.value=false}
 @Test fun positionTickCoalescedSeekPublishes(){
  IslandStore.setActivity(IslandState.Media("S","A",true,positionMs=1000))
  val before=IslandStore.state.value
  IslandStore.setActivity(IslandState.Media("S","A",true,positionMs=2000))
  assertSame(before,IslandStore.state.value)
  IslandStore.setActivity(IslandState.Media("S","A",true,positionMs=20000))
  assertEquals(20000L,(IslandStore.state.value as IslandState.Media).positionMs)}
 @Test fun peekOverExpandedRestoresTier(){
  IslandStore.setActivity(IslandState.Media("S","A",true))
  IslandStore.expanded.value=true
  IslandStore.showTransient(IslandState.Alert("Ring"))
  assertTrue(IslandStore.state.value is IslandState.Alert)
  IslandStore.dismissTransient()
  assertTrue(IslandStore.state.value is IslandState.Media)
  assertTrue(IslandStore.expanded.value)}
 @Test fun frameReportPercentiles(){
  val r=FrameStats.report(listOf(8_000_000,8_000_000,16_000_000,33_000_000))
  assertEquals(4,r.frames);assertTrue(r.p99Ms>=16.0);assertTrue(r.jankPct>0)}
 @Test fun samsungTransientsHeld(){
  assertTrue(ForegroundArbiter.isTransient("com.samsung.android.honeyboard"))
  assertTrue(ForegroundArbiter.isTransient("com.samsung.android.smartcapture"))}}
