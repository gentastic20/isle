package com.gentastic.isle

import com.gentastic.isle.update.Updater
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {
    @Test fun newerCore() {
        assertTrue(Updater.isNewer("0.9.1", "0.9.0"))
        assertTrue(Updater.isNewer("v0.10.0", "0.9.9"))
        assertTrue(Updater.isNewer("1.0", "0.99.99"))
        assertFalse(Updater.isNewer("0.9.0", "0.9.0"))
        assertFalse(Updater.isNewer("0.8.4", "0.9.1"))
        assertFalse(Updater.isNewer("v0.9.1", "0.9.1"))
    }
    @Test fun prereleaseAndMetadata() {
        assertTrue(Updater.isNewer("0.9.1", "0.9.1-beta"))
        assertFalse(Updater.isNewer("0.9.1-beta", "0.9.1"))
        assertFalse(Updater.isNewer("0.9.1+build5", "0.9.1"))
        assertTrue(Updater.isNewer("0.9.2-beta", "0.9.1"))
    }
    @Test fun pickAssetPrefersReleaseApk() {
        val json = JSONObject("""{"assets":[
          {"name":"app-debug.apk","browser_download_url":"https://x/d.apk","size":10},
          {"name":"Isle-v0.9.1.apk","browser_download_url":"https://x/r.apk","size":20,
           "digest":"sha256:${"a".repeat(64)}"},
          {"name":"notes.txt","browser_download_url":"https://x/n.txt","size":1}]}""")
        val picked = Updater.pickApkAsset(json)!!
        assertEquals("Isle-v0.9.1.apk", picked.second)
        assertEquals(20L, picked.third)
        assertEquals("a".repeat(64), picked.fourth)
    }
    @Test fun pickAssetRejectsNonHttpsAndMissing() {
        assertNull(Updater.pickApkAsset(JSONObject("""{"assets":[]}""")))
        assertNull(Updater.pickApkAsset(JSONObject("""{"assets":[
          {"name":"Isle.apk","browser_download_url":"http://x/r.apk","size":1}]}""")))
        assertNull(Updater.pickApkAsset(JSONObject("{}")))
    }
}
