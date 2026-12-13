/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.utils

import android.content.Context
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

object PerfTestMode {
    private const val PREFERENCES = "perf_test_mode"
    private const val ENABLED = "enabled"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getBoolean(ENABLED, false)

    fun setEnabled(
        context: Context,
        enabled: Boolean,
    ) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().putBoolean(ENABLED, enabled).apply()
    }

    fun createRecomposer(owner: LifecycleOwner): Recomposer {
        val context = AndroidUiDispatcher.CurrentThread + NoMotion
        val recomposer = Recomposer(context)
        owner.lifecycleScope.launch(context) { recomposer.runRecomposeAndApplyChanges() }
        return recomposer
    }

    private object NoMotion : MotionDurationScale {
        override val scaleFactor: Float
            get() = 0f
    }
}
