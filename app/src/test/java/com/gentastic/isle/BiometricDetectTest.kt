package com.gentastic.isle
import com.gentastic.isle.data.BiometricDetect
import org.junit.Assert.assertEquals
import org.junit.Test
class BiometricDetectTest{
 @Test fun fingerprintPrompt(){
  assertEquals(BiometricDetect.Signal.Fingerprint,
   BiometricDetect.classify("com.android.systemui",
    "BiometricDialog","Use fingerprint to verify"))}
 @Test fun facePrompt(){
  assertEquals(BiometricDetect.Signal.Face,
   BiometricDetect.classify("com.android.systemui",
    "Keyguard","Face recognition"))}
 @Test fun errorAndCancel(){
  assertEquals(BiometricDetect.Signal.Error,
   BiometricDetect.classify("com.android.systemui",
    "BiometricDialog","Fingerprint not recognized, try again"))
  assertEquals(BiometricDetect.Signal.Cancelled,
   BiometricDetect.classify("com.android.systemui",
    "BiometricDialog","Cancel"))}
 @Test fun otherAppsIgnored(){
  assertEquals(BiometricDetect.Signal.None,
   BiometricDetect.classify("com.example.bank",
    "BiometricDialog","Use fingerprint"))}
 @Test fun genericSystemPrompt(){
  assertEquals(BiometricDetect.Signal.Generic,
   BiometricDetect.classify("com.android.systemui",
    "BiometricDialog","Verify it's you"))}}
