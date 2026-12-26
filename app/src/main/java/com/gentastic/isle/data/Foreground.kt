package com.gentastic.isle.data
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process

/**
 * Foreground-app detection for activity suppression (the island
 * must not duplicate the app already on screen).
 *
 * There is no public callback for "another app came to front"
 * for a regular app: RunningAppProcessInfo is own-process only
 * since Android 5.1, and an accessibility service would be a
 * heavy permission for this. UsageStats is the supported
 * route: with the user-granted usage-access toggle, queryEvents
 * reports ACTIVITY_RESUMED per package. We poll a short window
 * only while an activity is live (IslandService), which is a
 * tiny in-memory query, and degrade to "unknown" (no
 * suppression) without the grant -- never guess.
 *
 * Home/recents report the launcher / SystemUI package, which
 * matches no activity package, so suppressed activities return
 * there exactly as required.
 */
object Foreground {
 fun hasAccess(c: Context): Boolean = try {
  val ops = c.getSystemService(AppOpsManager::class.java)
  ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
   Process.myUid(), c.packageName) == AppOpsManager.MODE_ALLOWED
 } catch (e: Exception) { false }

 /** Last resumed package in [sinceMs, now], or null. */
 fun current(c: Context, sinceMs: Long): String? {
  if (!hasAccess(c)) return null
  return try {
   val usm = c.getSystemService(UsageStatsManager::class.java)
   val events = usm.queryEvents(sinceMs, System.currentTimeMillis())
   val ev = UsageEvents.Event()
   var pkg: String? = null
   while (events.hasNextEvent()) {
    events.getNextEvent(ev)
    if (ev.eventType == UsageEvents.Event.ACTIVITY_RESUMED)
     pkg = ev.packageName
   }
   pkg
  } catch (e: Exception) { null }
 }
}
