/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.utils

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.view.FrameMetrics
import android.view.Window
import android.view.WindowManager
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.BuildConfig
import java.io.File
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object PerfDiagnostics {
    private const val SLOW_FRAME_MS = 50.0
    private const val STALL_TICK_MS = 100L
    private const val STALL_POLL_MS = 40L
    private const val STALL_THRESHOLD_MS = 150L
    private const val STALL_SAMPLE_MS = 250L
    private const val STALL_SAMPLES = 4
    private const val STALL_FRAMES = 16
    private const val SLOW_FRAME_LIMIT = 200
    private const val STALL_LIMIT = 60
    private const val KEY_LIMIT = 300
    private const val ROUTE_LIMIT = 100
    private const val LOGCAT_LINES = 4000

    private val frameBucketsMs = doubleArrayOf(16.7, 33.4, 50.0, 100.0, 200.0, 500.0)
    private val lock = Any()
    private val startedAt = SystemClock.elapsedRealtime()
    private val histogram = LongArray(frameBucketsMs.size + 1)
    private val slowFrames = ArrayDeque<String>()
    private val stalls = ArrayDeque<String>()
    private val keys = ArrayDeque<String>()
    private val routes = ArrayDeque<String>()

    @Volatile
    private var currentRoute = "-"
    private var frameCount = 0L
    private var frameTotalMs = 0.0
    private var delayedStartFrames = 0L
    private var keyCount = 0L
    private var keyTotalUs = 0L
    private var keyMaxUs = 0L
    private var stallCount = 0L
    private var stallTotalMs = 0L
    private var lastKeyAt = 0L
    private var lastKeyCode = 0
    private var frameThread: HandlerThread? = null
    private var watcherHandler: Handler? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val stallSamples = ArrayList<String>()
    private var lastSampleAt = 0L

    @Volatile
    private var tickPostedAt = 0L

    @Volatile
    private var tickPending = false
    private var frameListener: Any? = null
    private var observedWindow: Window? = null

    private val mainTick =
        Runnable {
            val waited = SystemClock.uptimeMillis() - tickPostedAt
            tickPending = false
            if (waited >= STALL_THRESHOLD_MS) watcherHandler?.post { finishStall(waited) }
        }

    private val stallWatch =
        object : Runnable {
            override fun run() {
                val handler = watcherHandler ?: return
                val now = SystemClock.uptimeMillis()
                if (!tickPending) {
                    tickPending = true
                    tickPostedAt = now
                    mainHandler.post(mainTick)
                    handler.postDelayed(this, STALL_TICK_MS)
                    return
                }
                val waited = now - tickPostedAt
                if (waited >= STALL_THRESHOLD_MS && now - lastSampleAt >= STALL_SAMPLE_MS && stallSamples.size < STALL_SAMPLES) {
                    lastSampleAt = now
                    stallSamples.add("  +${waited}ms ${sampleMainStack()}")
                }
                handler.postDelayed(this, STALL_POLL_MS)
            }
        }

    fun start(activity: Activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        val window = activity.window
        if (observedWindow === window) return
        stop()
        val thread = HandlerThread("PerfDiagnostics").apply { start() }
        val listener = createFrameListener()
        runCatching { window.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper)) }
            .onFailure {
                thread.quitSafely()
                return
            }
        frameThread = thread
        frameListener = listener
        observedWindow = window
        val handler = Handler(thread.looper)
        watcherHandler = handler
        tickPending = false
        handler.post(stallWatch)
    }

    fun stop(owner: Window? = null) {
        if (owner != null && owner !== observedWindow) return
        val window = observedWindow
        val listener = frameListener
        if (window != null && listener != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching { window.removeOnFrameMetricsAvailableListener(listener as Window.OnFrameMetricsAvailableListener) }
        }
        watcherHandler?.removeCallbacksAndMessages(null)
        watcherHandler = null
        mainHandler.removeCallbacks(mainTick)
        frameThread?.quitSafely()
        frameThread = null
        frameListener = null
        observedWindow = null
    }

    fun recordKey(
        keyCode: Int,
        micros: Long,
        handled: Boolean,
        focus: String?,
    ) {
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) {
            keyCount++
            keyTotalUs += micros
            if (micros > keyMaxUs) keyMaxUs = micros
            lastKeyAt = now
            lastKeyCode = keyCode
            keys.addLast("${seconds(now)} key=$keyCode ${micros / 1000.0}ms handled=$handled focus=$focus")
            while (keys.size > KEY_LIMIT) keys.removeFirst()
        }
    }

    fun recordRoute(route: String?) {
        val name = route?.substringBefore('?') ?: "-"
        if (name == currentRoute) return
        currentRoute = name
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) {
            routes.addLast("${seconds(now)} $name")
            while (routes.size > ROUTE_LIMIT) routes.removeFirst()
        }
        android.util.Log.i("TvPerf", "route=$name ${allocationStats()}")
    }

    fun allocationStats(): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return ""
        val allocated = Debug.getRuntimeStat("art.gc.bytes-allocated")?.toLongOrNull() ?: return ""
        return "alloc_kb=${allocated / 1024} gc=${Debug.getRuntimeStat("art.gc.gc-count")}"
    }

    @RequiresApi(Build.VERSION_CODES.N)
    private fun createFrameListener(): Window.OnFrameMetricsAvailableListener =
        Window.OnFrameMetricsAvailableListener { _, metrics, dropped ->
            val totalMs = metrics.getMetric(FrameMetrics.TOTAL_DURATION) / 1_000_000.0
            val now = SystemClock.elapsedRealtime()
            synchronized(lock) {
                frameCount++
                frameTotalMs += totalMs
                val bucket = frameBucketsMs.indexOfFirst { totalMs < it }.let { if (it < 0) frameBucketsMs.size else it }
                histogram[bucket]++
                val delayMs = metrics.getMetric(FrameMetrics.UNKNOWN_DELAY_DURATION) / 1_000_000.0
                if (delayMs > 16.7) delayedStartFrames++
                if (totalMs >= SLOW_FRAME_MS) {
                    slowFrames.addLast(describeFrame(metrics, totalMs, delayMs, dropped, now))
                    while (slowFrames.size > SLOW_FRAME_LIMIT) slowFrames.removeFirst()
                }
            }
        }

    @RequiresApi(Build.VERSION_CODES.N)
    private fun describeFrame(
        metrics: FrameMetrics,
        totalMs: Double,
        delayMs: Double,
        dropped: Int,
        now: Long,
    ): String {
        fun ms(id: Int) = "%.1f".format(Locale.US, metrics.getMetric(id) / 1_000_000.0)
        val sinceKey = if (lastKeyAt > 0) "${now - lastKeyAt}ms after key $lastKeyCode" else "no key yet"
        val gpu =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) " gpu=${ms(FrameMetrics.GPU_DURATION)}" else ""
        return "${seconds(now)} total=${"%.1f".format(Locale.US, totalMs)} delay=${"%.1f".format(Locale.US, delayMs)}" +
            " input=${ms(FrameMetrics.INPUT_HANDLING_DURATION)} anim=${ms(FrameMetrics.ANIMATION_DURATION)}" +
            " layout=${ms(FrameMetrics.LAYOUT_MEASURE_DURATION)} draw=${ms(FrameMetrics.DRAW_DURATION)}" +
            " sync=${ms(FrameMetrics.SYNC_DURATION)} gl=${ms(FrameMetrics.COMMAND_ISSUE_DURATION)}" +
            " swap=${ms(FrameMetrics.SWAP_BUFFERS_DURATION)}$gpu first=${metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME)}" +
            " dropped=$dropped ($sinceKey) route=$currentRoute"
    }

    private fun finishStall(waitedMs: Long) {
        val now = SystemClock.elapsedRealtime()
        val samples = stallSamples.toList()
        stallSamples.clear()
        lastSampleAt = 0L
        synchronized(lock) {
            stallCount++
            stallTotalMs += waitedMs
            stalls.addLast(
                buildString {
                    append("${seconds(now)} ${waitedMs}ms route=$currentRoute")
                    samples.forEach { sample -> append('\n').append(sample) }
                },
            )
            while (stalls.size > STALL_LIMIT) stalls.removeFirst()
        }
    }

    private fun sampleMainStack(): String =
        runCatching {
            Looper
                .getMainLooper()
                .thread.stackTrace
                .take(STALL_FRAMES)
                .joinToString(" < ") { frame -> "${frame.className}.${frame.methodName}:${frame.lineNumber}" }
        }.getOrElse { error -> "stack unavailable: ${error.javaClass.simpleName}" }

    private fun seconds(now: Long): String = "%.1fs".format(Locale.US, (now - startedAt) / 1000.0)

    suspend fun buildSummary(context: Context): String =
        withContext(Dispatchers.IO) {
            buildString {
                appendLine("ArchiveTune diagnostic ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
                appendLine()
                appendDevice(context)
                appendLine()
                appendCompilation(context)
                appendLine()
                appendRecording()
            }
        }

    suspend fun buildReport(context: Context): String =
        withContext(Dispatchers.IO) {
            buildString {
                append(buildSummary(context))
                appendLine()
                appendLine("== Logcat (this process, last $LOGCAT_LINES lines) ==")
                append(readOwnLogcat())
            }
        }

    suspend fun exportToDownloads(context: Context): String {
        val report = buildReport(context)
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return PublicDownloads.saveText(context, "ArchiveTune-diagnostic-$stamp.txt", report)
    }

    private fun StringBuilder.appendDevice(context: Context) {
        appendLine("== Device ==")
        appendLine("App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) ${BuildConfig.BUILD_TYPE} debuggable=${BuildConfig.DEBUG}")
        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}) Android ${Build.VERSION.RELEASE} API ${Build.VERSION.SDK_INT}")
        appendLine("ABIs: ${Build.SUPPORTED_ABIS.joinToString()} 64-bit process=${if (Build.VERSION.SDK_INT >= 23) Process.is64Bit() else false}")
        val preferences = runCatching { kotlinx.coroutines.runBlocking { context.dataStore.data.first() } }.getOrNull()
        appendLine(
            "TV: ${TvPerformance.isTelevision} performance mode=${TvPerformance.isActive(preferences)} lite=${LiteMode.isLite}" +
                " hardware bitmaps=${LiteMode.hardwareBitmapsAllowed} test mode=${PerfTestMode.isEnabled(context)}",
        )
        val metrics = context.resources.displayMetrics
        appendLine("Display: ${metrics.widthPixels}x${metrics.heightPixels} density=${metrics.density} dpi=${metrics.densityDpi}")
        @Suppress("DEPRECATION")
        val display = (context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.defaultDisplay
        if (display != null) {
            val mode = if (Build.VERSION.SDK_INT >= 23) display.mode else null
            appendLine("Display mode: ${mode?.physicalWidth}x${mode?.physicalHeight} @ ${display.refreshRate}Hz")
        }
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        if (activityManager != null) {
            val memory = ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo)
            appendLine(
                "Memory: class=${activityManager.memoryClass}MB large=${activityManager.largeMemoryClass}MB lowRam=${activityManager.isLowRamDevice}" +
                    " avail=${memory.availMem / 1_048_576}MB total=${memory.totalMem / 1_048_576}MB low=${memory.lowMemory}",
            )
        }
        val runtime = Runtime.getRuntime()
        appendLine(
            "Heap: used=${(runtime.totalMemory() - runtime.freeMemory()) / 1_048_576}MB max=${runtime.maxMemory() / 1_048_576}MB" +
                " native=${Debug.getNativeHeapAllocatedSize() / 1_048_576}MB",
        )
        if (Build.VERSION.SDK_INT >= 23) {
            val gc =
                listOf(
                    "art.gc.gc-count",
                    "art.gc.gc-time",
                    "art.gc.blocking-gc-count",
                    "art.gc.blocking-gc-time",
                    "art.gc.bytes-allocated",
                    "art.gc.bytes-freed",
                )
                    .joinToString { key -> "${key.removePrefix("art.gc.")}=${Debug.getRuntimeStat(key)}" }
            appendLine("GC: $gc")
        }
        val resolver = context.contentResolver
        val scales =
            listOf(Settings.Global.WINDOW_ANIMATION_SCALE, Settings.Global.TRANSITION_ANIMATION_SCALE, Settings.Global.ANIMATOR_DURATION_SCALE)
                .joinToString { key -> "$key=${runCatching { Settings.Global.getFloat(resolver, key) }.getOrNull()}" }
        appendLine("Animation scales: $scales")
    }

    private fun StringBuilder.appendCompilation(context: Context) {
        appendLine("== Compilation ==")
        val apk = File(context.applicationInfo.sourceDir)
        appendLine("APK: ${apk.absolutePath} ${apk.length() / 1_048_576}MB")
        val oatRoot = File(apk.parentFile, "oat")
        val odexFiles = oatRoot.listFiles()?.flatMap { isa -> isa.listFiles()?.toList().orEmpty() }.orEmpty()
        if (odexFiles.isEmpty()) appendLine("No oat directory readable at ${oatRoot.absolutePath}")
        odexFiles.forEach { file ->
            val filter = if (file.name.endsWith(".odex")) compilerFilterOf(file) else null
            appendLine("${file.parentFile?.name}/${file.name} ${file.length() / 1024}KB${filter?.let { " compiler-filter=$it" }.orEmpty()}")
        }
        val profile = File("/data/misc/profiles/cur/0/${context.packageName}/primary.prof")
        appendLine("Current profile: ${if (profile.canRead()) "${profile.length()} bytes" else "not readable"}")
        val installed = context.packageManager.getPackageInfo(context.packageName, 0)
        appendLine("Installed: ${Date(installed.firstInstallTime)} updated: ${Date(installed.lastUpdateTime)}")
    }

    private fun compilerFilterOf(file: File): String? =
        runCatching {
            RandomAccessFile(file, "r").use { input ->
                val buffer = ByteArray(minOf(file.length(), 256L * 1024).toInt())
                input.readFully(buffer)
                val marker = "compiler-filter".toByteArray()
                var index = 0
                while (index <= buffer.size - marker.size) {
                    if (buffer[index] == marker[0] && (marker.indices).all { buffer[index + it] == marker[it] }) {
                        val start = index + marker.size + 1
                        var end = start
                        while (end < buffer.size && buffer[end] != 0.toByte()) end++
                        return@use String(buffer, start, end - start, Charsets.US_ASCII)
                    }
                    index++
                }
                null
            }
        }.getOrNull()

    private fun StringBuilder.appendRecording() {
        synchronized(lock) {
            val recordedSeconds = (SystemClock.elapsedRealtime() - startedAt) / 1000
            appendLine("== Frames (since app start, ${recordedSeconds}s, recording=${observedWindow != null}) ==")
            appendLine("Frames: $frameCount, average ${if (frameCount > 0) "%.1f".format(Locale.US, frameTotalMs / frameCount) else "-"}ms")
            val labels = listOf("<17", "17-33", "33-50", "50-100", "100-200", "200-500", ">500")
            appendLine("Histogram (ms): " + labels.indices.joinToString { "${labels[it]}=${histogram[it]}" })
            appendLine("Frames started late (main thread busy before the frame, >16.7ms): $delayedStartFrames")
            appendLine()
            appendLine("== Keys ==")
            appendLine(
                "Keys: $keyCount, average ${if (keyCount > 0) "%.2f".format(Locale.US, keyTotalUs / 1000.0 / keyCount) else "-"}ms," +
                    " worst ${"%.2f".format(Locale.US, keyMaxUs / 1000.0)}ms",
            )
            keys.forEach { appendLine(it) }
            appendLine()
            appendLine("== Slow frames (>= ${SLOW_FRAME_MS.toInt()}ms, last $SLOW_FRAME_LIMIT) ==")
            slowFrames.forEach { appendLine(it) }
            appendLine()
            appendLine("== Main thread stalls (>= ${STALL_THRESHOLD_MS}ms, stack samples every ${STALL_SAMPLE_MS}ms, last $STALL_LIMIT) ==")
            appendLine("Total: $stallCount, ${stallTotalMs}ms")
            stalls.forEach { appendLine(it) }
            appendLine()
            appendLine("== Screens (last $ROUTE_LIMIT) ==")
            routes.forEach { appendLine(it) }
        }
    }

    private fun readOwnLogcat(): String =
        runCatching {
            val process =
                ProcessBuilder("logcat", "-d", "-v", "time", "--pid=${Process.myPid()}", "-t", LOGCAT_LINES.toString())
                    .redirectErrorStream(true)
                    .start()
            val text = process.inputStream.bufferedReader().use { it.readText() }
            process.destroy()
            text
        }.getOrElse { error -> "Unable to read logcat: ${error.message}\n" }
}
