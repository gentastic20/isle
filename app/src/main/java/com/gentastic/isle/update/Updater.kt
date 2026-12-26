package com.gentastic.isle.update

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseInfo(
    val tag: String,
    val name: String,
    val notes: String,
    val apkUrl: String?,
    val apkName: String?,
    val pageUrl: String,
) {
    val version: String get() = tag.trimStart('v', 'V')
}

/** GitHub Releases auto-update for gentastic20/isle. No account, no tracking. */
object Updater {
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
            var apkUrl: String? = null; var apkName: String? = null
            val assets = json.optJSONArray("assets")
            if (assets != null) for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val n = a.optString("name")
                if (n.endsWith(".apk", ignoreCase = true)) {
                    // Prefer a release (non-debug) APK when several are attached.
                    if (apkUrl == null || !n.contains("debug", ignoreCase = true)) {
                        apkUrl = a.optString("browser_download_url"); apkName = n
                    }
                }
            }
            ReleaseInfo(
                tag = json.optString("tag_name"),
                name = json.optString("name").ifBlank { json.optString("tag_name") },
                notes = json.optString("body"),
                apkUrl = apkUrl, apkName = apkName,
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
    fun download(ctx: Context, info: ReleaseInfo, onProgress: (Float) -> Unit): File? = try {
        val url = info.apkUrl ?: return null
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val out = File(dir, info.apkName ?: "isle-${info.version}.apk")
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000; readTimeout = 30000
            setRequestProperty("User-Agent", "Isle-Updater")
            instanceFollowRedirects = true
        }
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
        if (out.length() > 0) out else null
    } catch (e: Exception) { null }

    fun canInstall(ctx: Context): Boolean =
        android.os.Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    fun requestInstallPermission(ctx: Context) {
        try { ctx.startActivity(Intent(
            android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            android.net.Uri.parse("package:${ctx.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) {}
    }

    /** Hand the APK to the system installer (user confirms there). */
    fun install(ctx: Context, apk: File) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", apk)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    }
}
