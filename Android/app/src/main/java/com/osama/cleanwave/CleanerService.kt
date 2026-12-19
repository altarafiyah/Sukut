package com.osama.cleanwave

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log

class CleanerService : Service() {
    companion object {
        const val ACTION_ENABLE = "com.osama.cleanwave.action.ENABLE"
        const val ACTION_DISABLE = "com.osama.cleanwave.action.DISABLE"
        const val ACTION_CONFIGURE = "com.osama.cleanwave.action.CONFIGURE"
        const val ACTION_PAUSE = "com.osama.cleanwave.action.PAUSE_FILTER"
        const val ACTION_RESUME = "com.osama.cleanwave.action.RESUME_FILTER"
        @Volatile internal var sessionOutput = 0
            private set
        const val PAUSED = "Playback paused"
        const val PAUSING = "Pausing playback"
        private const val ACTION_NEXT_MODE = "com.osama.cleanwave.action.NEXT_MODE"
        const val CHANNEL_ID = "cleanwave_processing"
        const val NOTIFICATION_ID = 1001
        /** Quick taps through the modes restart once, after the last tap. */
        private const val RESTART_SETTLE_MS = 350L
        /** A new output device settles (and Android stops moving the track) before the rebuild. */
        private const val ROUTE_SETTLE_MS = 800L

        @Volatile
        var isAlive: Boolean = false
            private set
        internal var speakerProbe: GapProbe? = null // Main thread, only during the built-in sample.
        internal data class Levels(val buffer: Int, val cpu: Int, val effects: Boolean)
        internal var levelsChanged: (() -> Unit)? = null
        internal var liveLevels: Levels? = null
            private set(value) {
                if (field != value) {
                    field = value
                    levelsChanged?.invoke()
                }
            }
        @Volatile internal var routeGeneration: Long = 0
            private set
    }

    private var backend: WorkerBackend? = null
    private var playback: Android11Playback? = null
    private var localEngine: PrivilegedAudioService? = null
    private var paused = false
    private var pausing = false
    private val pauseExpiry = Runnable { if (paused) requestStop() }
    private var failed = false
    private var activeMode = MusicRemovalProcessor.DIALOGUE
    private var activeSmart = false
    private var activeBuffering = 0
    private var activeEffects = false
    private var activeSource = ""
    private var lastFallbacks = 0L
    private var lastRecoveries = 0L
    private var lastProbeFailures = 0L
    private var lastUnderruns = 0L
    private val playbackAdvice = PlaybackAdvicePolicy()
    private val alertGate = PlaybackAlertGate()
    private val renderedPattern = Regex("""\brendered_frames=(\d+)""")
    private val packetPattern = Regex("\\bpackets=(\\d+)")
    private val counterPattern = Regex("(?:^|; )(?<name>fallback_events|recoveries|recovery_probe_failures|output_underruns)=(?<value>[0-9]+)")
    private var destroyed = false
    private val handler = Handler(Looper.getMainLooper())
    /** The output device class (speaker, Bluetooth, wired) the running route plays to. */
    private var outputClass = -1
    private val repair = RouteRepair()
    private var activeDevice = -1
    private val audio by lazy { getSystemService(android.media.AudioManager::class.java) }
    private val disconnect = object : android.media.AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(devices: Array<out android.media.AudioDeviceInfo>) {
            // Some vendor tracks lose their routing callback when a headset disappears.
            if (outputClass == 1 && devices.any { it.isSink && it.id == activeDevice } && !submixRoute)
                settleRoute()
        }
    }
    private fun settleRoute() {
        repair.routeChanged(SystemClock.elapsedRealtime())
        PlaybackAlerts.clearAdvice(this)
        CleanerPrefs.setBufferingAdvice(this, false)
        scheduleRestart(ROUTE_SETTLE_MS)
    }
    private var routeStartedAt = 0L
    private var lastPackets = -1L
    /** The worker runs the remote-submix fallback (no audio policy, e.g. Huawei Android 12).
     *  There a rebuild leaves paused players stuck on the speaker, unfiltered, so the
     *  automatic rebuilds below are skipped; the worker re-pins its own output instead. */
    private var submixRoute = false
    /** One clean rebuild, applied after taps and route changes have settled. */
    private val restart = Runnable { restartNow() }
    private var switchingMode = false
    private var routeStarted = false
    private var notifiedBypass = false
    private var stopRequested = false
    private var refused = false

    @SuppressLint("ForegroundServiceType") // Merged manifest declares specialUse; AGP 8.7 lint predates compileSdk 36.
    override fun onCreate() {
        super.onCreate()
        CleanerPrefs.prepareNewEngine(this)
        CleanerPrefs.rememberCurrentBoot(this)
        isAlive = true
        if (!CleanerPrefs.cancelledStart(this)) CleanerPrefs.setEnabled(this, true)
        CleanerPrefs.clearStartPending(this)
        audio.registerAudioDeviceCallback(disconnect, handler)
        createChannel()
        val starting = notification(uiString(R.string.notification_starting))
        // Never enter projection mode on the normal worker route.
        try {
            startForeground(NOTIFICATION_ID, starting, if (android.os.Build.VERSION.SDK_INT >= 34)
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        } catch (problem: IllegalStateException) {
            // Android may recreate this sticky service while Sukut is in the background.
            Log.w("CleanWaveLifecycle", "Foreground start refused: ${problem.javaClass.simpleName}")
            refused = true
        }
    }

    // Lint misses the two service types in the manifest. Each start below passes the one it needs.
    @android.annotation.SuppressLint("ForegroundServiceType")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (refused || intent?.action == ACTION_DISABLE || CleanerPrefs.cancelledStart(this)) {
            requestStop()
            return START_NOT_STICKY
        }
        if (stopRequested) return START_NOT_STICKY
        if (intent?.action == ACTION_PAUSE || intent?.action == ACTION_RESUME) {
            val session = playback
            if (session == null) {
                if (backend == null) stopSelf()
                return START_NOT_STICKY
            }
            if (intent.action == ACTION_PAUSE && !paused && !pausing && !switchingMode && routeStarted) {
                val current = backend ?: return START_NOT_STICKY
                handler.removeCallbacks(restart)
                pausing = true
                CleanerPrefs.setStatus(this, PAUSING)
                current.stop {
                    if (!destroyed && !stopRequested) {
                        backend = null
                        pausing = false
                        paused = true
                        session.pause()
                        CleanerPrefs.setStatus(this, PAUSED)
                        updateNotification(uiString(R.string.compat_paused))
                        handler.postDelayed(pauseExpiry, 10 * 60_000L)
                    }
                }
            } else if (intent.action == ACTION_RESUME && paused) {
                handler.removeCallbacks(pauseExpiry)
                if (session.canResume()) {
                    paused = false
                    updateNotification(uiString(R.string.notification_starting))
                    startBackend()
                } else requestStop()
            }
            return START_NOT_STICKY
        }
        if (paused || pausing) return START_NOT_STICKY
        if (intent?.action == ACTION_CONFIGURE || intent?.action == ACTION_NEXT_MODE) {
            if (intent.action == ACTION_NEXT_MODE) {
                CleanerPrefs.setSourcePreset(this, AudioModes.nextFilter(CleanerPrefs.sourcePreset(this)).id)
                ModeSwitchTileService.requestRefresh(this)
                if (backend == null) {
                    startBackend()
                    return START_STICKY
                }
            }
            if (backend != null && (activeMode != CleanerPrefs.processingMode(this) ||
                    activeSmart != CleanerPrefs.smart(this) || (!activeSmart && activeBuffering != CleanerPrefs.buffering(this)) || activeEffects != CleanerPrefs.effectsCompatibility(this) ||
                    activeSource != CleanerPrefs.sourceApp(this))) {
                scheduleRestart(RESTART_SETTLE_MS)
            } else {
                backend?.updateMusicReduction()
                updateNotification(uiString(if (notifiedBypass) R.string.recovering else R.string.notification_active))
                CleanerTileService.requestRefresh(this)
            }
            return if (playback == null) START_STICKY else START_NOT_STICKY
        }
        if (backend != null) return if (playback == null) START_STICKY else START_NOT_STICKY

        if (android.os.Build.VERSION.SDK_INT == 30 && intent?.hasExtra(Android11Playback.CONSENT) == true) {
            try {
                startForeground(NOTIFICATION_ID, notification(uiString(R.string.compat_active)),
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
                val session = Android11Playback(this) { requestStop() }
                playback = session
                localEngine = session.open(requireNotNull(intent.getParcelableExtra<Intent>(Android11Playback.CONSENT)),
                    intent.getIntExtra(Android11Playback.OUTPUT, -1))
                sessionOutput = session.outputLabel
                intent.removeExtra(Android11Playback.CONSENT)
            } catch (problem: Exception) {
                playback?.close()
                failed = true
                CleanerPrefs.setEnabled(this, false)
                CleanerPrefs.setStatus(this, "Could not start", "Android 11 playback unavailable")
                stopSelf()
                return START_NOT_STICKY
            }
        }
        startBackend()
        return if (playback == null) START_STICKY else START_NOT_STICKY
    }

    private fun requestStop() {
        if (stopRequested) return
        stopRequested = true
        CleanerPrefs.beginStop(this)
        CleanerTileService.requestRefresh(this)
        val current = backend
        backend = null
        if (current == null) {
            if (playback != null) finishStop() else WorkerBackend.stopExisting(this) { finishStop() }
        } else {
            current.stop(afterStopped = { finishStop() })
        }
    }

    private fun finishStop() {
        if (destroyed) return
        CleanerPrefs.setStatus(this, "Off")
        CleanerTileService.requestRefresh(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startBackend() {
        if (destroyed || stopRequested || switchingMode || backend != null) return
        activeMode = CleanerPrefs.processingMode(this)
        activeSmart = CleanerPrefs.smart(this)
        activeBuffering = CleanerPrefs.startingBuffer(this)
        activeEffects = CleanerPrefs.effectsCompatibility(this)
        activeSource = CleanerPrefs.sourceApp(this)
        lastFallbacks = 0; lastRecoveries = 0; lastProbeFailures = 0; lastUnderruns = 0
        playbackAdvice.reset()
        CleanerPrefs.resetRecovery(this)
        CleanerPrefs.setStatus(this, "Starting privileged audio route")
        val next = WorkerBackend(this, object : WorkerBackend.Listener {
            override fun onOutputRoute(deviceId: Int, deviceType: Int) {
                if (destroyed || stopRequested) return
                if (playback != null) {
                    if (playback?.matches(deviceId) == false) handler.post { requestStop() }
                    return
                }
                val optionsChanged = CleanerPrefs.observeOutputRoute(this@CleanerService, deviceId, deviceType)
                val kind = CleanerPrefs.outputClass(deviceType)
                val moved = outputClass >= 0 && kind != outputClass
                activeDevice = deviceId
                outputClass = kind
                // Bluetooth, speaker, wired: Android moves the playing track, but its queued
                // reserve and size can be lost on the way and the sound can starve. Rebuild
                // the route once, cleanly, after the new device has settled.
                if (optionsChanged || (moved && !submixRoute)) settleRoute()
            }

            override fun onStarted(detail: String) {
                if (destroyed || stopRequested || CleanerPrefs.cancelledStart(this@CleanerService)) return
                switchingMode = false
                PlaybackAlerts.recovered(this@CleanerService)
                if (routeStarted) speakerProbe?.let { it.restarts++ }
                liveLevels = null
                routeGeneration++
                routeStarted = true
                routeStartedAt = SystemClock.elapsedRealtime(); repair.resetProgress(); lastPackets = -1
                notifiedBypass = false
                CleanerPrefs.setEnabled(this@CleanerService, true)
                CleanerPrefs.setStatus(this@CleanerService, "Active", detail)
                updateNotification(uiString(R.string.notification_active))
                CleanerTileService.requestRefresh(this@CleanerService)
            }

            override fun onFailed(reason: String) {
                if (destroyed || stopRequested) return
                failed = true
                val failureStatus = if (routeStarted) {
                    "Audio route stopped"
                } else {
                    "Could not start"
                }
                CleanerPrefs.setEnabled(this@CleanerService, false)
                // Sukut was filtering and lost its worker: come back on by itself once it returns.
                if (routeStarted && playback == null) CleanerPrefs.markResumeAfterWorker(this@CleanerService)
                CleanerPrefs.setStatus(this@CleanerService, failureStatus, reason)
                PlaybackAlerts.failed(this@CleanerService, routeStarted)
                CleanerTileService.requestRefresh(this@CleanerService)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }

            override fun onStopped() = Unit

            override fun onProgress(detail: String, metrics: String) {
                if (destroyed || stopRequested || CleanerPrefs.cancelledStart(this@CleanerService)) return
                if (playback != null && metrics.contains("speech_output=true") &&
                    metrics.contains("routed_output_type=2;")) speakerProbe?.speakerSignal = true
                CleanerPrefs.setStatus(this@CleanerService, "Active", detail)
                if (metrics.isNotBlank()) { submixRoute = metrics.contains("route=submix_fallback"); recordRecovery(metrics) }
                val bypassed = detail.startsWith("AI temporarily bypassed")
                if (bypassed && !notifiedBypass) {
                    notifiedBypass = true
                    updateNotification(uiString(R.string.notification_busy))
                } else if (!bypassed && notifiedBypass) {
                    notifiedBypass = false
                    updateNotification(uiString(R.string.notification_active))
                }
                // Standby is an audio state, not a notification event. Keep the
                // user's ongoing notification stable as playback sleeps/wakes.
            }
        })
        backend = next
        next.start(localEngine)
    }

    private fun scheduleRestart(delay: Long) {
        if (destroyed || stopRequested || backend == null) return
        handler.removeCallbacks(restart); handler.postDelayed(restart, delay)
    }
    /** Rebuild capture and playback with the current settings and a fresh reserve. */
    private fun restartNow() {
        if (destroyed || stopRequested || backend == null) return
        activeMode = CleanerPrefs.processingMode(this)
        activeSmart = CleanerPrefs.smart(this)
        activeBuffering = CleanerPrefs.startingBuffer(this)
        activeEffects = CleanerPrefs.effectsCompatibility(this)
        activeSource = CleanerPrefs.sourceApp(this)
        lastFallbacks = 0; lastRecoveries = 0; lastProbeFailures = 0; lastUnderruns = 0
        repair.resetProgress(); lastPackets = -1
        playbackAdvice.reset()
        CleanerPrefs.resetRecovery(this)
        switchingMode = true
        CleanerPrefs.setStatus(this, "Starting privileged audio route")
        updateNotification(uiString(R.string.notification_starting))
        backend?.restartRoute()
    }

    override fun onDestroy() {
        liveLevels = null
        destroyed = true
        handler.removeCallbacks(pauseExpiry)
        sessionOutput = 0
        audio.unregisterAudioDeviceCallback(disconnect)
        PlaybackAlerts.clearAdvice(this)
        handler.removeCallbacks(restart)
        backend?.stop()
        backend = null
        playback?.close()
        playback = null
        localEngine = null
        isAlive = false
        CleanerPrefs.setEnabled(this, false)
        if (!failed) CleanerPrefs.setStatus(this, "Off")
        CleanerTileService.requestRefresh(this)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, uiString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun notification(text: String): Notification {
        val nextMode = AudioModes.nextFilter(CleanerPrefs.sourcePreset(this))
        val changeMode = PendingIntent.getService(
            this, 3, Intent(this, CleanerService::class.java).setAction(ACTION_NEXT_MODE),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val open = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val turnOff = PendingIntent.getService(
            this,
            2,
            Intent(this, CleanerService::class.java).setAction(ACTION_DISABLE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_sukut_tile)
            .setContentTitle(uiString(R.string.app_name))
            .setContentText(when {
                paused -> uiString(R.string.compat_paused_detail)
                playback != null -> uiString(R.string.compat_active)
                else -> modeNotification(text)
            })
            .setContentIntent(open)
            .apply {
                if (playback != null) {
                    val action = if (paused) ACTION_RESUME else ACTION_PAUSE
                    val control = PendingIntent.getService(this@CleanerService, 4,
                        Intent(this@CleanerService, CleanerService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)
                    addAction(Notification.Action.Builder(null,
                        uiString(if (paused) R.string.compat_resume else R.string.compat_pause), control).build())
                } else addAction(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this@CleanerService, nextMode.icon),
                    uiString(nextMode.label), changeMode).build())
            }
            .addAction(Notification.Action.Builder(null, uiString(R.string.turn_off), turnOff).build())
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setOngoing(true)
            .build()
    }

    private fun uiString(id: Int): String = UiPrefs.wrapLocale(this).getString(id)
    private fun modeNotification(text: String): String {
        val mode = uiString(AudioModes.mode(CleanerPrefs.sourcePreset(this)).label)
        val label = UiPrefs.wrapLocale(this).getString(R.string.notification_mode, mode)
        return if (text == uiString(R.string.notification_active)) label else "$label · $text"
    }

    private fun recordRecovery(metrics: String) {
        var fallbacks = lastFallbacks
        var recoveries = lastRecoveries
        var failures = lastProbeFailures
        var underruns = lastUnderruns
        counterPattern.findAll(metrics).forEach { match ->
            val value = match.groups["value"]!!.value.toLongOrNull() ?: 0
            when (match.groups["name"]!!.value) {
                "fallback_events" -> fallbacks = value
                "recoveries" -> recoveries = value
                "output_underruns" -> underruns = value
                else -> failures = value
            }
        }
        val now = SystemClock.elapsedRealtime()
        if (fallbacks > lastFallbacks || recoveries > lastRecoveries || failures > lastProbeFailures)
            CleanerPrefs.recordRecovery(this, false)
        val packets = packetPattern.find(metrics)?.groupValues?.get(1)?.toLongOrNull()
        if (packets != null && !stopRequested && !destroyed && !failed) {
            fun level(key: String) = metrics.substringAfter("; $key=", "").substringBefore(';').toIntOrNull()
            val b = level("buffering")
            val c = level("cpu_level")
            liveLevels = if (b != null && c != null && b in 0..3 && c in 0..3)
                Levels(b,c,metrics.contains("; effects_compatibility=true;")) else null
            speakerProbe?.observeTuning(metrics)
            speakerProbe?.record(underruns - lastUnderruns, fallbacks - lastFallbacks,
                failures - lastProbeFailures, packets - lastPackets.coerceAtLeast(0))
            // Treat sustained dry output as a gap only after route recovery has had
            // time to work. A single route change should not trigger an alert.
            val buffer = CleanerPrefs.buffering(this)
            val trouble = playbackAdvice.observe(now, packets, fallbacks + failures, underruns) &&
                repair.canAdvise(now) && speakerProbe == null
            CleanerPrefs.setBufferingAdvice(this, trouble)
            val stage = if (activeSmart) 5 else if (buffer == 3 && CleanerPrefs.lowCpuMode(this)) 4 else buffer
            if (alertGate.shouldAlert(now, trouble, stage)) PlaybackAlerts.gaps(this)
        }
        healStarvedRoute(now, packets, underruns, metrics)
        lastUnderruns = underruns
        lastFallbacks = fallbacks; lastRecoveries = recoveries; lastProbeFailures = failures
    }

    /** Recreating a live track introduces its own gap. Only repair a stalled output. */
    private fun healStarvedRoute(now: Long, packets: Long?, underruns: Long, metrics: String) {
        val flowing = packets != null && lastPackets >= 0 && packets > lastPackets
        if (packets != null) lastPackets = packets
        val position = renderedPattern.find(metrics)?.groupValues?.get(1)?.toLongOrNull()
        val eligible = flowing && !switchingMode && !submixRoute && playback == null &&
            !stopRequested && !destroyed && !failed && now - routeStartedAt >= 2_000
        if (repair.tryRepair(now, eligible, position, underruns > lastUnderruns)) {
            Log.i("CleanWaveAudio", "Playback head stalled after starvation; rebuilding once")
            scheduleRestart(0)
        }
    }

    private var lastNotificationText: String? = null
    private fun updateNotification(text: String) {
        val signature = modeNotification(text)
        if (lastNotificationText == signature) return
        lastNotificationText = signature
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, notification(text))
    }
}
