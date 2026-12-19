package com.osama.cleanwave

import android.content.Context
import android.os.Handler
import android.os.Looper
import kotlin.math.sin

/**
 * Synthetic, local benchmark. No capture, playback, networking or persisted sample data.
 * It runs by itself once for each activation, while Sukut is open and off. Loading the model
 * takes longer than a start may wait, so it never runs as part of one, and it stops when
 * Sukut is turned on. Background runs would time the slow cores and ask for too much buffering.
 */
internal object DeviceCalibration {
    const val RESULT = "smart_calibration_v1"
    /** The worker process the result belongs to: a new one means Sukut was activated again. */
    internal const val WORKER = "smart_calibration_worker"
    private const val SETTLE = 1500L
    private var failedWorker = -1
    private var scheduled = false
    private val main = Handler(Looper.getMainLooper())
    private val listeners = mutableSetOf<() -> Unit>()
    var running = false
        private set
    var failed = false
        private set

    fun listen(listener: () -> Unit) { listeners.add(listener) }
    fun remove(listener: () -> Unit) { listeners.remove(listener) }
    private fun notifyUi() = listeners.toList().forEach { it() }
    private fun canRun(ctx: Context) = CleanerPrefs.smart(ctx) && !CleanerService.isAlive &&
        !CleanerPrefs.startPending(ctx) && !CleanerPrefs.isEnabled(ctx)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("cleanwave_state", Context.MODE_PRIVATE)
    private fun worker() = if (WorkerConnection.ready) WorkerConnection.workerPid else 0
    private fun wanted(ctx: Context) = !running && canRun(ctx) && !(failed && failedWorker == worker()) &&
        SmartTuner.due(CleanerPrefs.calibrated(ctx), prefs(ctx).getInt(WORKER, 0), worker())

    /** The first measurement starts at once. A repeated one first leaves time to turn Sukut on. */
    fun start(context: Context) {
        val ctx = context.applicationContext
        if (!wanted(ctx)) return
        if (!CleanerPrefs.calibrated(ctx)) { run(ctx); return }
        if (scheduled) return
        scheduled = true
        main.postDelayed({ scheduled = false; if (SukutApplication.uiVisible && wanted(ctx)) run(ctx) }, SETTLE)
    }

    private fun run(ctx: Context) {
        val worker = worker()
        running = true
        failed = false
        notifyUi()
        Thread({
            val result = runCatching { measure(ctx) }
            main.post {
                running = false
                failed = result.isFailure
                if (failed) failedWorker = worker
                result.getOrNull()?.let {
                    // A changed result would restart audio that has begun meanwhile; the next visit measures again.
                    if (!CleanerPrefs.calibrated(ctx) || canRun(ctx)) {
                        CleanerPrefs.storeCalibration(ctx, it)
                        prefs(ctx).edit().putInt(WORKER, worker).apply()
                    }
                }
                notifyUi()
            }
        }, "Sukut-Calibration").start()
    }

    private fun measure(ctx: Context): Int? {
        MusicRemovalProcessor.benchmark(ctx).use { model ->
            fun signal(frames: Int) = ByteArray(frames * 4).also { pcm ->
                repeat(frames) { i ->
                    val n = (2700*sin(i*.034)+1400*sin(i*.091)).toInt()
                    for (c in 0..1) {
                        val v = if (c == 0) n else n*3/4
                        pcm[4*i+2*c] = v.toByte()
                        pcm[4*i+2*c+1] = (v shr 8).toByte()
                    }
                }
            }
            val first = signal(model.firstInputFrames)
            val input = signal(model.inputFrames)
            val output = ByteArray(model.outputFrames*4)
            val samples = LongArray(40)
            model.setSourceMix(0,-100,-10)
            for (i in -4 until samples.size) {
                if (!canRun(ctx)) return null
                val before = System.nanoTime()
                model.process(if (i == -4) first else input, i == -4, output, 0)
                if (i >= 0) samples[i] = System.nanoTime()-before
            }
            return SmartTuner.baseline(samples)
        }
    }
}
