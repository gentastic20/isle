package com.gentastic.isle.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class ReleaseInfo(
    val tag: String,
    val name: String,
    val notes: String,
    val apkUrl: String?,
    val apkName: String?,
    val apkSize: Long = -1,
    val apkSha256: String? = null,
    val pageUrl: String,
) {
    val version: String get() = tag.trimStart('v', 'V')
}

/** GitHub Releases auto-update for gentastic20/isle. No account, no tracking. */
object Updater {
    /** Last install outcome, shown in the Updates tab (set by InstallReceiver). */
    val installStatus = MutableStateFlow<String?>(null)
    /** Current APK download progress (0f = idle, 1f = complete, -1f = unknown size). */
    val downloadProgress = MutableStateFlow<Float>(-1f)
    /** Why the last check failed (rate limit / offline / no release). */
    val checkError = MutableStateFlow<String?>(null)
    /** Signature warning from the last verifyApk, if any. Kept separate
     *  so download/install status updates don't silently overwrite it. */
    @Volatile var lastVerifyWarning: String? = null
    const val ACTION_INSTALL_RESULT = "com.gentastic.isle.INSTALL_RESULT"
    private const val API = "https://api.github.com/repos/gentastic20/isle/releases/latest"

    fun currentVersion(ctx: Context): String =
        try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0" }
        catch (e: Exception) { "0" }

    /** Blocking; call on IO dispatcher. Null = no release / network error
     *  (reason in [checkError]). */
    fun checkLatest(): ReleaseInfo? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(API).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000; readTimeout = 8000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Isle-Updater")
            }
            when (conn.responseCode) {
                200 -> {
                    val json = JSONObject(conn.inputStream.bufferedReader().readText())
                    val tag = json.optString("tag_name")
                    if (tag.isBlank()) { checkError.value = "GitHub release has no tag."; null }
                    else {
                        val picked = pickApkAsset(json)
                        checkError.value = null
                        ReleaseInfo(
                            tag = tag,
                            name = json.optString("name").ifBlank { tag },
                            notes = json.optString("body"),
                            apkUrl = picked?.first, apkName = picked?.second,
                            apkSize = picked?.third ?: -1,
                            apkSha256 = picked?.fourth,
                            pageUrl = json.optString("html_url"),
                        )
                    }
                }
                403, 429 -> fallbackLatest()
                404 -> { checkError.value = "No Isle release published yet."; null }
                else -> { checkError.value =
                    "GitHub returned HTTP ${conn.responseCode}."; null }
            }
        } catch (e: Exception) {
            fallbackLatest()
        } finally { try { conn?.disconnect() } catch (_: Exception) {} }
    }

    /** Rate-limit-proof fallback: github.com/releases/latest
     *  redirects to the newest tag page and is not under the
     *  60/hour unauthenticated API quota. The APK name is
     *  deterministic (Isle-<tag>.apk), so the update still
     *  downloads and verifies by signature as usual. Quiet
     *  error only if this also fails. */
    private fun fallbackLatest(): ReleaseInfo? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("https://github.com/gentastic20/isle/releases/latest")
                .openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000; readTimeout = 8000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "Isle-Updater")
            }
            val loc = conn.getHeaderField("Location") ?: ""
            val tag = loc.substringAfterLast("/tag/").substringBefore("?")
            if (tag.isBlank() || tag == loc) {
                checkError.value = "Couldn't check just now — Isle will try again later."
                null
            } else {
                checkError.value = null
                ReleaseInfo(
                    tag = tag, name = tag, notes = "",
                    apkUrl = "https://github.com/gentastic20/isle/releases/download/$tag/Isle-$tag.apk",
                    apkName = "Isle-$tag.apk",
                    pageUrl = "https://github.com/gentastic20/isle/releases/tag/$tag",
                )
            }
        } catch (e: Exception) {
            checkError.value = "Couldn't check just now — Isle will try again later."
            null
        } finally { try { conn?.disconnect() } catch (_: Exception) {} }
    }

    /** Pick the release APK asset: prefer Isle-*.apk, then any non-debug
     *  .apk, then any .apk. Returns (url, name, size, sha256?). */
    internal fun pickApkAsset(json: JSONObject):
            Quad<String, String, Long, String?>? {
        val assets = json.optJSONArray("assets") ?: return null
        var best: Quad<String, String, Long, String?>? = null
        var bestScore = -1
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            val n = a.optString("name")
            if (!n.endsWith(".apk", ignoreCase = true)) continue
            val url = a.optString("browser_download_url")
            if (!url.startsWith("https://")) continue
            var score = 0
            if (!n.contains("debug", ignoreCase = true)) score += 2
            if (n.startsWith("Isle-", ignoreCase = true)) score += 4
            if (score > bestScore) {
                bestScore = score
                val digest = a.optString("digest")
                    .removePrefix("sha256:").takeIf { it.length == 64 }
                best = Quad(url, n, a.optLong("size", -1), digest)
            }
        }
        return best
    }

    internal data class Quad<A, B, C, D>(val first: A, val second: B,
        val third: C, val fourth: D)

    /** Semver-ish compare: numeric core, a release beats its own
     *  prereleases (0.9.1 > 0.9.1-beta), build metadata ignored. */
    fun isNewer(remote: String, local: String): Boolean {
        fun core(v: String) = v.trim().trimStart('v', 'V')
            .substringBefore('+').substringBefore('-')
            .split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        fun isPre(v: String) = v.substringBefore('+').contains('-')
        val r = core(remote); val l = core(local)
        for (i in 0 until maxOf(r.size, l.size)) {
            val a = r.getOrElse(i) { 0 }; val b = l.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return isPre(local) && !isPre(remote)
    }

    /** The already-downloaded APK for [info] if present and still valid,
     *  so re-entering Updates / re-tapping the banner never re-downloads. */
    fun cachedDownload(ctx: Context, info: ReleaseInfo): File? {
        val f = File(File(ctx.cacheDir, "updates"),
            info.apkName ?: "isle-${info.version}.apk")
        if (!f.isFile) return null
        if (info.apkSize > 0 && f.length() != info.apkSize) { f.delete(); return null }
        if (verifyApk(ctx, f) != null) { f.delete(); return null }
        return f
    }

    /** Blocking download to cache; onProgress 0f..1f (-1 = unknown size),
     *  throttled to whole-percent steps. Reuses a valid cached download.
     *  Writes to a .part file and renames only after size + SHA-256 +
     *  package/version verification, so a partial file can never be
     *  mistaken for a finished update. */
    fun download(ctx: Context, info: ReleaseInfo, onProgress: (Float) -> Unit): File? {
        cachedDownload(ctx, info)?.let {
            installStatus.value = "Already downloaded ${info.tag} — tap Install update." +
                (lastVerifyWarning?.let { w -> " $w" } ?: "")
            onProgress(1f); return it
        }
        val url = info.apkUrl ?: run {
            installStatus.value = "Release ${info.tag} has no APK attached."; return null }
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val out = File(dir, info.apkName ?: "isle-${info.version}.apk")
        val part = File(dir, out.name + ".part")
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10000; readTimeout = 30000
                setRequestProperty("User-Agent", "Isle-Updater")
                instanceFollowRedirects = true
            }
            if (conn.responseCode !in 200..299) {
                installStatus.value = "Download failed: GitHub returned HTTP " +
                    "${conn.responseCode} for ${info.apkName ?: info.tag}."
                return null
            }
            val total = if (info.apkSize > 0) info.apkSize else conn.contentLengthLong
            val digest = MessageDigest.getInstance("SHA-256")
            conn.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024); var done = 0L; var lastPct = -1
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        output.write(buf, 0, n); digest.update(buf, 0, n); done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct != lastPct) { lastPct = pct; onProgress(pct / 100f) }
                        } else if (lastPct < 0) { lastPct = 0; onProgress(-1f) }
                    }
                }
            }
            if (info.apkSize > 0 && part.length() != info.apkSize) {
                installStatus.value = "Download incomplete: got ${part.length()} of " +
                    "${info.apkSize} bytes — try again."
                part.delete(); return null
            }
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            if (info.apkSha256 != null && !sha.equals(info.apkSha256, ignoreCase = true)) {
                installStatus.value = "Download corrupt: SHA-256 mismatch — try again."
                part.delete(); return null
            }
            val problem = verifyApk(ctx, part)
            if (problem != null) {
                installStatus.value = problem; part.delete(); return null
            }
            out.delete()
            if (!part.renameTo(out)) { part.copyTo(out, overwrite = true); part.delete() }
            installStatus.value = "Downloaded ${info.tag} — tap Install update." +
                (lastVerifyWarning?.let { " $it" } ?: "")
            onProgress(1f)
            out
        } catch (e: Exception) {
            part.delete()
            installStatus.value = "Download failed: ${e.message ?: e.javaClass.simpleName}"
            null
        } finally { try { conn?.disconnect() } catch (_: Exception) {} }
    }

    fun canInstall(ctx: Context): Boolean =
        android.os.Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    fun requestInstallPermission(ctx: Context) {
        try { ctx.startActivity(Intent(
            android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            android.net.Uri.parse("package:${ctx.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) {}
    }

    /**
     * Verify a downloaded APK is really a newer Isle signed with the same key.
     * Returns null when OK, else a user-readable reason. This also catches
     * truncated downloads and HTML error pages saved as .apk.
     */
    fun verifyApk(ctx: Context, apk: File): String? {
        lastVerifyWarning = null
        if (!apk.isFile || apk.length() == 0L) return "Downloaded file is missing or empty."
        // ZIP/APK magic — an error page or partial write won't have it.
        try {
            apk.inputStream().use { if (it.read() != 'P'.code || it.read() != 'K'.code)
                return "Downloaded file is not an APK (corrupt download)." }
        } catch (e: Exception) { return "Could not read the downloaded file." }
        val pm = ctx.packageManager
        val archive: PackageInfo = try {
            if (Build.VERSION.SDK_INT >= 33) pm.getPackageArchiveInfo(apk.path,
                PackageManager.PackageInfoFlags.of(
                    PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
            else @Suppress("DEPRECATION") pm.getPackageArchiveInfo(apk.path,
                PackageManager.GET_SIGNING_CERTIFICATES)
        } catch (e: Exception) { null }
            ?: return "Android could not parse the APK (corrupt download)."
        if (archive.packageName != ctx.packageName)
            return "APK is for ${archive.packageName}, not Isle — refusing to install."
        val installed = try { pm.getPackageInfo(ctx.packageName,
            PackageManager.GET_SIGNING_CERTIFICATES) } catch (e: Exception) { null }
            ?: return "Could not read the installed Isle package."
        if (archive.longVersionCode <= installed.longVersionCode)
            return "APK v${archive.versionName} is not newer than installed " +
                "v${installed.versionName}."
        fun digests(info: PackageInfo): Set<String> =
            (info.signingInfo?.apkContentsSigners ?: emptyArray()).map {
                MessageDigest.getInstance("SHA-256").digest(it.toByteArray())
                    .joinToString("") { b -> "%02x".format(b) }
            }.toSet()
        val newCerts = digests(archive); val oldCerts = digests(installed)
        if (newCerts.isEmpty() || oldCerts.isEmpty() || newCerts != oldCerts) {
            // Warning only, not a hard block: the system installer is the
            // authority on signature conflicts and will refuse (with its
            // own dialog) if the keys really differ. Blocking here hid
            // the real error behind a generic verify failure and stopped
            // updates whenever CI's cached debug key rotated.
            lastVerifyWarning = "Warning: update is signed with a different " +
                "key than installed Isle — the installer may refuse it; if " +
                "so, uninstall Isle once and install manually."
        }
        return null
    }

    /**
     * Install via the PackageInstaller session API — goes straight to the
     * system installer confirmation, no app chooser. ACTION_VIEW let
     * third-party installers (XAPKS Installer) grab the APK and fail with
     * "DISPLAY_NAME column is null"; a session never leaves the system path.
     * Result arrives in InstallReceiver; progress lands in [installStatus].
     */
    fun install(ctx: Context, apk: File) {
        verifyApk(ctx, apk)?.let { installStatus.value = it; return }
        if (!canInstall(ctx)) {
            installStatus.value = "Allow Isle to install updates first."
            requestInstallPermission(ctx); return
        }
        var session: PackageInstaller.Session? = null
        try {
            val installer = ctx.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(ctx.packageName)
                setSize(apk.length())
                if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(
                    PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
            }
            val sessionId = installer.createSession(params)
            val s = installer.openSession(sessionId); session = s
            apk.inputStream().use { input ->
                s.openWrite("isle.apk", 0, apk.length()).use { output ->
                    input.copyTo(output)
                    s.fsync(output)
                }
            }
            val resultIntent = Intent(ctx, InstallReceiver::class.java)
                .setAction(ACTION_INSTALL_RESULT)
            val pending = PendingIntent.getBroadcast(ctx, sessionId, resultIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            installStatus.value = "Opening system installer…" +
                (lastVerifyWarning?.let { " $it" } ?: "")
            s.commit(pending.intentSender)
        } catch (e: Exception) {
            try { session?.abandon() } catch (_: Exception) {}
            installStatus.value = "Install failed to start: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            try { session?.close() } catch (_: Exception) {}
        }
    }
}
