package com.gentastic.isle.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast
import java.io.File

/**
 * Receives the PackageInstaller session result. The system sends
 * STATUS_PENDING_USER_ACTION with a confirmation intent — launching it shows
 * the system installer's own prompt (no chooser, no third-party installer).
 */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= 33)
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else @Suppress("DEPRECATION")
                    intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    try {
                        ctx.startActivity(confirm)
                        Updater.installStatus.value = "Confirm the update in the system installer."
                    } catch (e: Exception) {
                        Updater.installStatus.value =
                            "Could not open system installer: ${e.message}"
                    }
                } else {
                    Updater.installStatus.value = "System installer sent no confirmation screen."
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                // Update landed; drop cached APKs so a stale download can
                // never be offered again.
                try { File(ctx.cacheDir, "updates").listFiles()
                    ?.forEach { it.delete() } } catch (_: Exception) {}
                Updater.installStatus.value = "Update installed."
                Toast.makeText(ctx, "Isle updated", Toast.LENGTH_LONG).show()
            }
            PackageInstaller.STATUS_FAILURE_ABORTED ->
                Updater.installStatus.value = "Install cancelled."
            PackageInstaller.STATUS_FAILURE_BLOCKED ->
                Updater.installStatus.value =
                    "Install blocked by the system. ${message ?: ""}".trim()
            PackageInstaller.STATUS_FAILURE_CONFLICT ->
                Updater.installStatus.value =
                    "Install conflict (signature/version). Uninstall Isle once, " +
                        "then install manually. ${message ?: ""}".trim()
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                Updater.installStatus.value = "APK incompatible with this device. ${message ?: ""}".trim()
            PackageInstaller.STATUS_FAILURE_INVALID ->
                Updater.installStatus.value = "APK invalid or corrupt. ${message ?: ""}".trim()
            PackageInstaller.STATUS_FAILURE_STORAGE ->
                Updater.installStatus.value = "Not enough storage to install."
            else ->
                Updater.installStatus.value =
                    "Install failed (status $status). ${message ?: ""}".trim()
        }
    }
}
