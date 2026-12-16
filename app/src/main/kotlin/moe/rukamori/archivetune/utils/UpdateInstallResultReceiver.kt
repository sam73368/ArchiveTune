/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.utils

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import moe.rukamori.archivetune.R
import timber.log.Timber
import java.io.File

class UpdateInstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(Intent.EXTRA_INTENT)
                    } ?: return
                PendingInstallPrompt.offer(context, confirmIntent)
                showInstallReadyNotification(context, confirmIntent)
            }

            PackageInstaller.STATUS_SUCCESS -> {
                PendingInstallPrompt.clear()
                NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
            }

            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                PendingInstallPrompt.clear()
                NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
            }

            else -> {
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                Timber.tag("UpdateInstall").w("Update install did not complete: status=%d message=%s", status, message)
                NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
                val apkPath = intent.getStringExtra(EXTRA_APK_PATH)
                val retryWithoutProfile =
                    intent.getBooleanExtra(EXTRA_WITH_PROFILE, false) &&
                        apkPath != null &&
                        (status == PackageInstaller.STATUS_FAILURE || status == PackageInstaller.STATUS_FAILURE_INVALID)
                val apkFile = apkPath?.let(::File)?.takeIf { it.isFile }
                when {
                    retryWithoutProfile && apkFile != null -> {
                        Timber.tag("UpdateInstall").w("Retrying the update without the install-time profile")
                        AppUpdateInstaller.installApk(context, apkFile, withProfile = false)
                    }

                    apkFile != null -> {
                        showInstallFailedToast(context, status, message)
                        Timber.tag("UpdateInstall").w("Handing the update to the system package installer")
                        PendingInstallPrompt.offer(context, AppUpdateInstaller.systemInstallerIntent(context, apkFile))
                    }

                    else -> {
                        PendingInstallPrompt.clear()
                        showInstallFailedToast(context, status, message)
                    }
                }
            }
        }
    }

    private fun showInstallFailedToast(
        context: Context,
        status: Int,
        message: String?,
    ) {
        val detail = message?.takeIf { it.isNotBlank() } ?: statusName(status)
        val text = context.getString(R.string.update_install_failed, detail)
        Handler(Looper.getMainLooper()).post {
            runCatching { Toast.makeText(context.applicationContext, text, Toast.LENGTH_LONG).show() }
        }
    }

    private fun statusName(status: Int): String =
        when (status) {
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "blocked"
            PackageInstaller.STATUS_FAILURE_CONFLICT -> "conflict"
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "incompatible"
            PackageInstaller.STATUS_FAILURE_INVALID -> "invalid"
            PackageInstaller.STATUS_FAILURE_STORAGE -> "storage"
            else -> "status $status"
        }

    private fun showInstallReadyNotification(
        context: Context,
        confirmIntent: Intent,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.update_notification_channel_name),
                    NotificationManager.IMPORTANCE_HIGH,
                ),
            )
        }
        val pendingIntent =
            PendingIntent.getActivity(
                context,
                NOTIFICATION_ID,
                confirmIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val notification =
            NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.small_icon)
                .setContentTitle(context.getString(R.string.update_notification_title))
                .setContentText(context.getString(R.string.update_text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
        }
    }

    companion object {
        const val ACTION_INSTALL_RESULT = "moe.rukamori.archivetune.action.UPDATE_INSTALL_RESULT"
        const val EXTRA_APK_PATH = "moe.rukamori.archivetune.extra.UPDATE_APK_PATH"
        const val EXTRA_WITH_PROFILE = "moe.rukamori.archivetune.extra.UPDATE_WITH_PROFILE"
        private const val CHANNEL_ID = "update_install_channel"
        private const val NOTIFICATION_ID = 9998
    }
}
