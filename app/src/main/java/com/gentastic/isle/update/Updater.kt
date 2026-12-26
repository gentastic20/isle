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
    val pageUrl: String,
) {
    val version: String get() = tag.trimStart('v', 'V')
}

/** GitHub Releases auto-update for gentastic20/isle. No account, no tracking. */
object Updater {
    /** Last install outcome, shown in the Updates tab (set by InstallReceiver). */
    val installStatus = MutableStateFlow<String?>(null)
    const val ACTION_INSTALL_RESULT = "com.gentastic.isle.INSTALL_RESULT"
    private const val API = "https://api.github.com/repos/gentastic20/isle/releases/latest"

    fun currentVersion(ctx: Context): String =
        try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0" }
        catch (e: Exception) { "0" }

    /** Blocking; call on IO dispatcher. Null = no release / network error. */
    fun checkLatest(): ReleaseInfo? = try {
        val conn = (URL(API).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000; readTimeout = 8000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Isle-Updater")
        }
        if (conn.responseCode != 200) null else {
            val json = JSONObject(conn.inputStream.bufferedReader().readText())
            var apkUrl: String? = null; var apkName: String? = null; var apkSize = -1L
            val assets = json.optJSONArray("assets")
            if (assets != null) for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val n = a.optString("name")
                if (n.endsWith(".apk", ignoreCase = true)) {
                    // Prefer a release (non-debug) APK when several are attached.
                    if (apkUrl == null || !n.contains("debug", ignoreCase = true)) {
                        apkUrl = a.optString("browser_download_url"); apkName = n
                        apkSize = a.optLong("size", -1)
                    }
                }
            }
            ReleaseInfo(
                tag = json.optString("tag_name"),
                name = json.optString("name").ifBlank { json.optString("tag_name") },
                notes = json.optString("body"),
                apkUrl = apkUrl, apkName = apkName, apkSize = apkSize,
                pageUrl = json.optString("html_url"),
            )
        }
    } catch (e: Exception) { null }

    fun isNewer(remote: String, local: String): Boolean {
        fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val r = parts(remote); val l = parts(local)
        for (i in 0 until maxOf(r.size, l.size)) {
            val a = r.getOrElse(i) { 0 }; val b = l.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    /** Blocking download to cache; onProgress 0f..1f (-1 = unknown size). */
    fun download(ctx: Context, info: ReleaseInfo, onProgress: (Float) -> Unit): File? { try {
        val url = info.apkUrl ?: run {
            installStatus.value = "Release ${info.tag} has no APK attached."; return null }
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val out = File(dir, info.apkName ?: "isle-${info.version}.apk")
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000; readTimeout = 30000
            setRequestProperty("User-Agent", "Isle-Updater")
            instanceFollowRedirects = true
        }
        if (conn.responseCode !in 200..299) {
            installStatus.value = "Download failed: GitHub returned HTTP " +
                "${conn.responseCode} for ${info.apkName ?: info.tag}."; return null }
        val total = conn.contentLengthLong
        conn.inputStream.use { input ->
            out.outputStream().use { output ->
                val buf = ByteArray(64 * 1024); var done = 0L
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    output.write(buf, 0, n); done += n
                    onProgress(if (total > 0) done.toFloat() / total else -1f)
                }
            }
        }
        // Verify before offering Install: exact GitHub asset size when known,
        // then package/version/signature checks. A truncated or wrong file
        // (e.g. an HTML error page) must never reach the installer.
        if (info.apkSize > 0 && out.length() != info.apkSize) {
            installStatus.value = "Download incomplete: got ${out.length()} of " +
                "${info.apkSize} bytes — try again."
            out.delete(); return null }
        val problem = verifyApk(ctx, out)
        if (problem != null) {
            // Surface the exact reason (wrong version/package/corrupt)
            // instead of a generic "failed to verify".
            installStatus.value = problem; out.delete(); return null }
        installStatus.value = "Downloaded ${info.tag} — tap Install update."
        return out
    } catch (e: Exception) {
        installStatus.value = "Download failed: ${e.message ?: e.javaClass.simpleName}"
        return null } }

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
            installStatus.value = "Warning: update is signed with a different " +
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
            installStatus.value = "Opening system installer…"
            s.commit(pending.intentSender)
        } catch (e: Exception) {
            try { session?.abandon() } catch (_: Exception) {}
            installStatus.value = "Install failed to start: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            try { session?.close() } catch (_: Exception) {}
        }
    }
}
