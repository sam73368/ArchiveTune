/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.playback

import android.os.SystemClock

internal object CarPauseGuard {
    const val WINDOW_MS = 2_500L

    @Volatile
    private var lastAppPlayAtMs = 0L

    fun onAppPlay() {
        lastAppPlayAtMs = SystemClock.elapsedRealtime()
    }

    fun msSinceAppPlay(): Long =
        if (lastAppPlayAtMs == 0L) Long.MAX_VALUE else SystemClock.elapsedRealtime() - lastAppPlayAtMs

    fun shouldIgnorePause(): Boolean = msSinceAppPlay() < WINDOW_MS
}
