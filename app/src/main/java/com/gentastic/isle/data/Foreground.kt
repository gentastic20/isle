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
 * since Android 5.1. UsageStats is the supported route: with
 * the user-granted usage-access toggle, queryEvents reports
 * activity resumed/paused per package. (When the optional
 * accessibility service is enabled it could report window
 * changes, but suppression must not depend on it: usage stats
 * alone drives this, identically in both hosting modes.)
 *
 * The latch rules matter more than the query. The previous
 * version polled a two-second window and only ever SET the
 * foreground package, never cleared it: a missed transition
 * (access revoked, events aged out, a pause with no following
 * resume in the window) latched a stale package forever and
 * suppressed its activity until the process restarted. Now:
 *
 *  - A pause/stop of the latched package clears it. Leaving
 *    an app always pauses it; the next resume (another app,
 *    launcher, recents) re-latches from the same event batch,
 *    so clearing on pause does not flicker in practice.
 *  - Unknown means NO suppression. No access, an empty
 *    reseed, or an expired latch all resolve to unknown
 *    rather than guessing a package.
 *  - The latch has a TTL. Expiry does not clear a genuinely
 *    foreground app (a long video produces no new events);
 *    it triggers a long-lookback reseed, and only a reseed
 *    that finds no live resume -- or a later pause -- clears
 *    it. The service also reseeds periodically and after
 *    unlock, so a missed event self-heals within a minute.
 */
object Foreground {
 /** One usage event, reduced to what the latch needs. */
 data class Event(val type:Int,val pkg:String,val timeMs:Long)
 /** Latch state. [pkg] null = unknown (no suppression).
  * [lastEventMs] is the newest event that produced this
  * state; [seededAtMs] is when a lookback last confirmed it. */
 data class Snapshot(val pkg:String?,val lastEventMs:Long=0L,
  val seededAtMs:Long=0L){
  val known:Boolean get()=pkg!=null}
 const val TTL_MS=10*60_000L
 const val RESEED_LOOKBACK_MS=2*3600_000L
 const val SEED_LOOKBACK_MS=10*60_000L

 fun hasAccess(c: Context): Boolean = try {
  val ops = c.getSystemService(AppOpsManager::class.java)
  ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
   Process.myUid(), c.packageName) == AppOpsManager.MODE_ALLOWED
 } catch (e: Exception) { false }

 /** Fold [events] (oldest first) into [initial]. Pure, so the
  * latch rules are unit-testable without the platform. */
 fun reduce(initial:Snapshot,events:List<Event>,
  nowMs:Long):Snapshot{
  var pkg=initial.pkg;var last=initial.lastEventMs
  for(ev in events){
   when(ev.type){
    UsageEvents.Event.ACTIVITY_RESUMED->{
     pkg=ev.pkg;last=ev.timeMs}
    UsageEvents.Event.ACTIVITY_PAUSED,
    UsageEvents.Event.ACTIVITY_STOPPED->
     // Only the latched package pausing clears the latch; a
     // background app pausing says nothing about the front.
     if(ev.pkg==pkg){pkg=null;last=ev.timeMs}
    UsageEvents.Event.SCREEN_NON_INTERACTIVE->{
     pkg=null;last=ev.timeMs}}}
  return Snapshot(pkg,last,
   if(events.isEmpty())initial.seededAtMs else nowMs)}

 /** True when the latch is old enough to need a reseed before
  * it may keep suppressing. Unknown never needs one. */
 fun needsReseed(s:Snapshot,nowMs:Long):Boolean=
  s.known&&nowMs-maxOf(s.lastEventMs,s.seededAtMs)>TTL_MS

 /** Query events in [sinceMs, now] and fold them into
  * [initial]. Returns null when usage access is missing or
  * the query fails -- the caller must treat that as unknown
  * (clear suppression), never keep a stale latch. An empty
  * result is a valid snapshot: a long lookback with no
  * resume at all means nothing is known to be foreground. */
 fun poll(c:Context,initial:Snapshot,sinceMs:Long):Snapshot?{
  if(!hasAccess(c))return null
  return try{
   val now=System.currentTimeMillis()
   val usm=c.getSystemService(UsageStatsManager::class.java)
   val events=usm.queryEvents(sinceMs,now)
   val ev=UsageEvents.Event()
   val list=mutableListOf<Event>()
   while(events.hasNextEvent()){
    events.getNextEvent(ev)
    val pkg=ev.packageName?:continue
    when(ev.eventType){
     UsageEvents.Event.ACTIVITY_RESUMED,
     UsageEvents.Event.ACTIVITY_PAUSED,
     UsageEvents.Event.ACTIVITY_STOPPED,
     UsageEvents.Event.SCREEN_NON_INTERACTIVE->
      list.add(Event(ev.eventType,pkg,ev.timeStamp))}}
   reduce(initial,list,now)
  }catch(e:Exception){null}}

 /** Long-lookback reseed from scratch: the newest resume in
  * the window with no later pause of that package wins.
  * Null = no access (unknown). A reseed that finds nothing
  * returns an unknown snapshot, clearing any stale latch. */
 fun reseed(c:Context,lookbackMs:Long=RESEED_LOOKBACK_MS):Snapshot?{
  val now=System.currentTimeMillis()
  return poll(c,Snapshot(null),now-lookbackMs)
   ?.copy(seededAtMs=now)}

 /** Last resumed package in [sinceMs, now], or null. Kept for
  * simple callers; the service uses the latch API above. */
 fun current(c: Context, sinceMs: Long): String? =
  poll(c,Snapshot(null),sinceMs)?.pkg
}

/** Single arbiter for foreground writes. Accessibility window
 * events are authoritative while that service is connected;
 * usage-stats is fallback/heal only and must never overwrite a
 * fresher accessibility value (the two-writer fight was the
 * island jumping on every app switch). A change must also
 * settle before suppression reacts: hide fast, show slower,
 * transient packages (launcher/recents/keyboard/permission/
 * installer/systemui) settle longest. Pure decision logic so
 * switch timelines are unit-testable. */
object ForegroundArbiter{
 enum class Source{ACCESSIBILITY,USAGE,LOCK}
 data class Decision(val accept:Boolean,val settleMs:Long)
 private val transientHints=listOf("launcher","recents","inputmethod",
  "keyboard","permissioncontroller","packageinstaller","systemui",
  "settings.intelligence","honeyboard","edgepanel",
  "smartcapture","autofill","credential","samsung.android.app")
 fun isTransient(pkg:String?):Boolean{
  if(pkg.isNullOrBlank())return false
  val p=pkg.lowercase();return transientHints.any{p.contains(it)}}
 fun decide(source:Source,pkg:String?,current:String?,
  accessibilityConnected:Boolean,lastAccessibilityMs:Long,
  nowMs:Long,activityPkgs:Set<String>):Decision{
  if(source==Source.LOCK)return Decision(true,0L)
  if(pkg==current)return Decision(false,0L)
  // Usage never fights a connected accessibility service; it
  // may only heal a latch accessibility has not touched for
  // a full minute (missed event / service wedged).
  if(source==Source.USAGE&&accessibilityConnected&&
   nowMs-lastAccessibilityMs<60_000L)return Decision(false,0L)
  val settle=when{
   // Short settles: long ones swallowed rapid switches whole,
   // then the island teleported to the final state with no
   // morph in between -- read as jumping on the device.
   isTransient(pkg)->320L
   pkg!=null&&pkg in activityPkgs->260L // entering: settle past window flicker
   else->340L} // leaving: show slower, no suppression flicker
  return Decision(true,settle)}
 /** Reseed heal rule: an empty/pause-only fold is "no
  * information", never a reason to clear a known latch. */
 fun heal(current:Foreground.Snapshot,
  seeded:Foreground.Snapshot?):Foreground.Snapshot{
  if(seeded==null)return current
  if(seeded.pkg==null&&current.pkg!=null)return current
  return seeded}}
