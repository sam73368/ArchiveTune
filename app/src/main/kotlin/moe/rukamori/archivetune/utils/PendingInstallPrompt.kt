/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.utils

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import timber.log.Timber

object PendingInstallPrompt {
    private class Offer(
        val intent: Intent,
        val offeredAtMs: Long,
    )

    @Volatile
    private var pending: Offer? = null

    @Volatile
    private var lastPausedAtMs = 0L

    fun offer(
        context: Context,
        intent: Intent,
    ) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        pending = Offer(intent, SystemClock.elapsedRealtime())
        runCatching { context.applicationContext.startActivity(intent) }
            .onFailure { Timber.tag("UpdateInstall").w(it, "Install prompt not started, kept for the next resume") }
    }

    fun clear() {
        pending = null
    }

    fun onActivityPaused() {
        lastPausedAtMs = SystemClock.elapsedRealtime()
    }

    fun onActivityResumed(activity: Activity) {
        val offer = pending ?: return
        pending = null
        if (lastPausedAtMs >= offer.offeredAtMs) return
        Timber.tag("UpdateInstall").i("Install prompt was blocked in the background, opening it now")
        runCatching { activity.startActivity(offer.intent) }
            .onFailure { Timber.tag("UpdateInstall").w(it, "Install prompt could not be opened") }
    }
}
