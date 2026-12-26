package com.gentastic.isle.data
import android.app.PendingIntent
import android.graphics.Bitmap
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Apple presentation model (HIG Live Activities):
 *  - Compact: one Live Activity, leading+trailing slots either side of camera.
 *  - Minimal: several activities; primary attached, next as detached bubble.
 *  - Expanded: touch-and-hold (or alert); 371x84-160pt, radius 44, black opaque.
 *  - Transient alerts (peek/charging/lock/...) preempt, then the previous
 *    activity returns -- never stomped/lost.
 * Priority: Call > Timer > Media > Live (nav/delivery/recording/...).
 */
typealias PeekAction = Pair<String, PendingIntent>

sealed interface IslandState{
 val key:String
 val priority:Int
 data object Idle:IslandState{
  override val key:String="Idle"
  override val priority:Int=0}
 data class Media(val title:String,val artist:String,val playing:Boolean,val art:Bitmap?=null,
  val pkg:String="",val positionMs:Long=0,val durationMs:Long=0):IslandState{
  override val key:String="media"
  override val priority:Int=60}
 data class Peek(val title:String,val text:String,val pkg:String="",
  val openIntent:PendingIntent?=null,
  val actions:List<PeekAction> = emptyList(),
  override val key:String="peek"):IslandState{
  override val priority:Int=0}
 /** Ongoing Live Activity from another app: navigation, delivery, ride,
  * sports, recording, download... (ongoing notification, not media/timer/call). */
 data class Live(val title:String,val text:String,val pkg:String="",
  val progress:Int=-1,val openIntent:PendingIntent?=null,
  // Paused timer fallback (end unknowable): dormant like a
  // paused Timer, retires to empty after 10s.
  val paused:Boolean=false,
  override val key:String="live",
  // Timer fallback (end time unknowable, e.g. Samsung RemoteViews)
  // passes 80 so it still beats Media like a real Timer would --
  // at the default 40 it was invisible behind music (Gen S24).
  override val priority:Int=40):IslandState
 data class Alert(val label:String,val value:String="",val icon:String=""):IslandState{
  override val key:String="Alert"
  override val priority:Int=0}
 data class Call(val name:String,val pkg:String="",val incoming:Boolean=true,
  val answer:PendingIntent?=null,val decline:PendingIntent?=null,
  val startedAtMs:Long=0):IslandState{
  override val key:String="call:$pkg"
  override val priority:Int=100}
 // endsAtMs=0: end unknowable (Samsung RemoteViews timer, bare
 // extras) -- still a Timer with label+controls, never a generic
 // Live card. A later post revealing the end upgrades in place.
 data class Timer(val endsAtMs:Long,val label:String="Timer",val pkg:String="",
  val pauseAction:PendingIntent?=null,val cancelAction:PendingIntent?=null,
  val openIntent:PendingIntent?=null,val paused:Boolean=false,
  val remainingMs:Long=0):IslandState{
  override val key:String="timer"
  override val priority:Int=80}
 /** Assistant session: phase listening|thinking|speaking|error,
  * live transcript, spoken answer, mic level 0..1 for the wave. */
 data class Assistant(val phase:String="listening",val transcript:String="",
  val response:String="",val level:Float=0.3f):IslandState{
  override val key:String="Assistant"
  override val priority:Int=0}
}

/** Privacy indicators: another app is using camera / mic /
 * location right now. Rendered as dots beside the pill by the
 * UI slice; detection lives in IsleNotificationListener
 * (app-ops active watch + camera/mic/GNSS callbacks). */
data class PrivacyState(val camera:Boolean=false,
 val mic:Boolean=false,val location:Boolean=false)

object IslandStore{
 /** Live privacy-indicator state; see [PrivacyState]. */
 val privacy=MutableStateFlow(PrivacyState())
 fun setPrivacy(state:PrivacyState){privacy.value=state}
 fun setPrivacy(camera:Boolean,mic:Boolean,location:Boolean){
  privacy.value=PrivacyState(camera,mic,location)}
 /** What the island shows right now (transient ?: primary activity ?: Idle). */
 val state=MutableStateFlow<IslandState>(IslandState.Idle)
 /** Second activity, shown as Apple's detached minimal bubble. */
 val secondary=MutableStateFlow<IslandState?>(null)
 /** Highest-priority activity (transients never overwrite it). */
 val primary=MutableStateFlow<IslandState?>(null)
 val expanded=MutableStateFlow(false)
 val minimal=MutableStateFlow(false)
 private val activities=mutableListOf<IslandState>()
 private var transient:IslandState?=null
 private var focusKey:String?=null
 private var focusUntilMs=0L
 /** Dormant activities the island has finished with (Gen: music
  * not playing, no timer, nothing for ~10s -> island EMPTY,
  * exactly like iPhone). Paused media/timer used to shrink to a
  * minimal bubble and then linger there forever; now after 10s
  * dormant (IslandPill timing) they retire: shell morphs back
  * to the empty idle capsule, bubble gone, lock Live Update
  * gone (primary excludes them). The activity itself is kept,
  * so resuming playback / unpausing the timer wakes the island
  * instantly, and a peek over it returns to empty, not to a
  * stale paused pill. */
 private val retired=mutableSetOf<String>()
 private fun isDormant(s:IslandState)=
  (s is IslandState.Media&&!s.playing)||
  (s is IslandState.Timer&&s.paused)||
  // Paused timer fallback, or a Live Activity at 100% (download
  // done, delivery arrived): finished, so it empties too.
  (s is IslandState.Live&&(s.paused||s.progress>=100))
 /** Activities the island may show: everything except retired
  * dormant ones. A retired activity that turns active again
  * (playing / timer resumed) is visible by definition. */
 private fun visible()=activities.filter{
  it.key !in retired||!isDormant(it)}

 @Synchronized private fun recompute(){
  // Focus (swipe-across) is temporary: it used to pin media at
  // priority 1000 forever, so a later timer never reached the
  // island (Gen v0.7). Expire it, and a strictly higher-priority
  // activity always wins over focus.
  if(System.currentTimeMillis()>focusUntilMs)focusKey=null
  val vis=visible()
  val topPriority=vis.maxOfOrNull{it.priority}?:0
  val sorted=vis.sortedWith(compareByDescending<IslandState>{
   if(it.key==focusKey&&it.priority>=topPriority)1000 else it.priority})
  primary.value=vis.maxByOrNull{it.priority}
  state.value=transient?:sorted.firstOrNull()?:IslandState.Idle
  secondary.value=if(transient==null)sorted.getOrNull(1) else sorted.firstOrNull()}
 @Synchronized fun activity(key:String)=activities.firstOrNull{it.key==key}
 @Synchronized fun setActivity(s:IslandState){
  val prev=activities.firstOrNull{it.key==s.key}
  // Identical re-post (nav/live updates fire ~1/s): no recompose churn.
  if(prev==s)return
  // Wake a retired activity when something actually happens:
  // playback resumes, timer unpauses, or a NEW track is loaded
  // while paused (skip in the app). A mere paused refresh
  // (seek/position/metadata re-post) stays empty, like iPhone.
  if(!isDormant(s)||(s is IslandState.Media&&prev is IslandState.Media&&
   (s.title!=prev.title||s.artist!=prev.artist)))retired.remove(s.key)
  activities.removeAll{it.key==s.key};activities.add(s);recompute()}
 @Synchronized fun removeActivity(key:String){
  retired.remove(key)
  if(activities.removeAll{it.key==key}){if(focusKey==key)focusKey=null;recompute()}}
 @Synchronized fun removeActivityClass(cls:Class<*>){
  activities.filter{cls.isInstance(it)}.forEach{retired.remove(it.key)}
  if(activities.removeAll{cls.isInstance(it)})recompute()}
 /** 10s of nothing: retire every dormant activity so the island
  * goes empty (or drops just the stale secondary bubble while a
  * real activity keeps running). Expanded/minimal reset only
  * when the shown activity actually changes -- retiring a
  * paused secondary must not collapse expanded playing media. */
 @Synchronized fun retireDormant(){
  val before=state.value.key
  if(!activities.filter{isDormant(it)}.any{retired.add(it.key)})return
  if(focusKey!=null&&focusKey in retired)focusKey=null
  recompute()
  if(state.value.key!=before){expanded.value=false;minimal.value=false}}
 @Synchronized fun hasActivity(key:String)=activities.any{it.key==key}
 /** Peek/alert/Search/Assistant: preempts, previous activity returns after. */
 @Synchronized fun showTransient(s:IslandState){transient=s;expanded.value=false;recompute()}
 @Synchronized fun dismissTransient(ifState:IslandState?=null){
  if(ifState==null||transient==ifState){transient=null;expanded.value=false;recompute()}}
 @Synchronized fun currentTransient()=transient
 /** Swipe across / tap minimal bubble: bring that activity forward. */
 @Synchronized fun focusNext(){
  val sorted=visible().sortedByDescending{it.priority}
  if(sorted.size<2)return
  val cur=state.value
  val next=sorted.firstOrNull{it.key!=cur.key}?:return
  focusKey=next.key;focusUntilMs=System.currentTimeMillis()+30_000
  expanded.value=false;minimal.value=false;recompute()}
 @Synchronized fun clearFocus(){focusKey=null;recompute()}}
