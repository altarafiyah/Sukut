package com.osama.cleanwave

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.LinearLayout

/** One normal playback session, with the same built-in speech sample before and after filtering. */
class SpeakerTestActivity : Activity() {
    private enum class Step { ACTIVATION, PREPARE_OFF, LISTEN_OFF, PREPARE_ON, LISTEN_ON, RESULT, INTERRUPTED }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var ui: MobileUi
    private lateinit var body: LinearLayout
    private var step = Step.ACTIVATION
    private var player: MediaPlayer? = null
    private var initiallyOn = false
    private var heardOff: Boolean? = null
    private var heardOn: Boolean? = null
    private var failure: SpeakerTestReport.Failure? = null
    private var answerAfter = 0L
    private var offGaps = false
    private var onGaps = false
    private var offProbe: GapProbe? = null
    private var onProbe: GapProbe? = null
    private var report = ""
    private var resultLabel = R.string.gaps_unknown
    private val endSample = Runnable { stopSample() }

    override fun attachBaseContext(base: Context) { super.attachBaseContext(UiPrefs.wrapLocale(base)) }

    override fun onCreate(state: Bundle?) {
        setTheme(if (UiPrefs.isDark(this)) R.style.Theme_CleanWave_Dark else R.style.Theme_CleanWave_Light)
        super.onCreate(state)
        AppNavigation.configurePage(this)
        ui = MobileUi(this)
        ui.styleBars()
        volumeControlStream = AudioManager.STREAM_MUSIC
        val root = ui.root(600, 18)
        root.addView(ui.button(R.string.back, 0, MobileUi.Tone.PLAIN) { finish() })
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(body)
        setContentView(ui.scroll(root))
        AppNavigation.handleBack(this) { finish() }
        if (state?.getBoolean("has_result") == true) {
            heardOff = state.takeIf { it.containsKey("heard_off") }?.getBoolean("heard_off")
            heardOn = state.takeIf { it.containsKey("heard_on") }?.getBoolean("heard_on")
            failure = SpeakerTestReport.Failure.entries.getOrNull(state.getInt("failed_step", -1))
            report = state.getString("report").orEmpty()
            resultLabel = state.getInt("result_label", R.string.gaps_unknown)
            step = Step.RESULT
        }
        render()
    }

    override fun onResume() {
        super.onResume()
        if (step == Step.ACTIVATION && WorkerConnection.ready) startTest()
    }

    override fun onSaveInstanceState(state: Bundle) {
        if (step == Step.RESULT) {
            state.putBoolean("has_result", true)
            heardOff?.let { state.putBoolean("heard_off", it) }
            heardOn?.let { state.putBoolean("heard_on", it) }
            state.putString("report", report)
            state.putInt("result_label", resultLabel)
            failure?.let { state.putInt("failed_step", it.ordinal) }
        }
        super.onSaveInstanceState(state)
    }

    override fun onStop() {
        if (step in Step.PREPARE_OFF..Step.LISTEN_ON) {
            handler.removeCallbacksAndMessages(null)
            stopSample()
            PlaybackController.disable(this)
            step = Step.INTERRUPTED
            render()
        }
        super.onStop()
    }

    private fun startTest() {
        if (!WorkerConnection.ready) {
            step = Step.ACTIVATION
            render()
            return
        }
        offGaps = false; onGaps = false; offProbe = null; onProbe = null
        heardOff = null
        heardOn = null
        failure = null
        initiallyOn = CleanerPrefs.isEnabled(this)
        step = Step.PREPARE_OFF
        render()
        PlaybackController.disable(this)
        awaitRoute(false)
    }

    private fun awaitRoute(enabled: Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 10_000
        fun poll() {
            if (step != if (enabled) Step.PREPARE_ON else Step.PREPARE_OFF) return
            val status = CleanerPrefs.status(this)
            val ready = if (enabled) CleanerService.isAlive && status == "Active"
                else !CleanerService.isAlive && !CleanerPrefs.startPending(this) && status == "Off"
            when {
                ready -> {
                    step = if (enabled) Step.LISTEN_ON else Step.LISTEN_OFF
                    playSample()
                }
                !WorkerConnection.ready || SystemClock.elapsedRealtime() >= deadline || status.startsWith("Could not") ->
                    finishStep(enabled, null, if (enabled) SpeakerTestReport.Failure.START_FILTER else SpeakerTestReport.Failure.STOP_FILTER)
                else -> handler.postDelayed({ poll() }, 150)
            }
        }
        poll()
    }

    private fun playSample() {
        stopSample()
        val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        val next = runCatching {
            MediaPlayer.create(this, R.raw.speaker_check, attributes, AudioManager.AUDIO_SESSION_ID_GENERATE)
        }.getOrNull()
        val enabled = step == Step.LISTEN_ON
        if (next == null) {
            finishStep(enabled, null, SpeakerTestReport.Failure.PLAY_SAMPLE)
            return
        }
        player = next
        next.setOnErrorListener { failedPlayer, _, _ ->
            if (player === failedPlayer) finishStep(enabled, null, SpeakerTestReport.Failure.PLAY_SAMPLE)
            true
        }
        try {
            next.isLooping = true
            next.start()
        } catch (_: RuntimeException) {
            finishStep(enabled, null, SpeakerTestReport.Failure.PLAY_SAMPLE)
            return
        }
        val probe = GapProbe()
        if (enabled) { onProbe = probe; CleanerService.speakerProbe = probe } else offProbe = probe
        fun sample() {
            if (player !== next) return
            probe.position(runCatching { next.currentPosition }.getOrDefault(-1))
            handler.postDelayed({ sample() }, 250)
        }
        sample()
        val wait = if (enabled) 8000L else 3500L
        answerAfter = SystemClock.elapsedRealtime() + wait
        render()
        handler.postDelayed({ if (player === next) render() }, wait + 50)
        handler.postDelayed(endSample, 25_000)
    }

    private fun stopSample() {
        if (CleanerService.speakerProbe === onProbe) CleanerService.speakerProbe = null
        handler.removeCallbacks(endSample)
        player?.release()
        player = null
    }

    private fun finishStep(enabled: Boolean, heard: Boolean?, problem: SpeakerTestReport.Failure? = null) {
        if (enabled) heardOn = heard else heardOff = heard
        stopSample()
        if (problem != null || enabled) {
            val issue = if (problem == SpeakerTestReport.Failure.START_FILTER)
                SpeakerTestReport.startIssue(CleanerPrefs.error(this)) else null
            if (!initiallyOn || heard != true) PlaybackController.disable(this)
            failure = problem
            report = SpeakerTestReport.format(heardOff, heardOn, failure, offGaps, onGaps, offProbe, onProbe,
                CleanerPrefs.activeCpuLevel(this), CleanerPrefs.startingBuffer(this), CleanerPrefs.effectsCompatibility(this), issue, CleanerPrefs.smart(this))
            resultLabel = when {
                offGaps || onGaps || onProbe?.result(true) == "possible" || offProbe?.result(false) == "possible" -> R.string.gaps_detected
                heardOff == true && heardOn == true && onProbe?.result(true) == "none observed" && offProbe?.result(false) == "none observed" -> R.string.gaps_none
                else -> R.string.gaps_unknown
            }
            step = Step.RESULT
            render()
            return
        }

        step = Step.PREPARE_ON
        render()
        PlaybackController.enable(this)
        awaitRoute(true)
    }

    private fun render() {
        body.removeAllViews()
        body.addView(ui.space(20))
        body.addView(ui.icon(R.drawable.ic_volume, ui.accent, 48))
        body.addView(ui.space(12))
        body.addView(ui.text(R.string.speaker_test, 28f, true).apply { isAccessibilityHeading = true })
        body.addView(ui.space(18))
        val panel = ui.card(18)
        body.addView(panel)
        fun heading(text: Int) {
            panel.addView(ui.text(text, 23f, true).apply {
                isAccessibilityHeading = true
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            })
        }
        fun button(text: Int, icon: Int, filled: Boolean = false, click: () -> Unit) {
            panel.addView(ui.space(ui.actionGapDp))
            panel.addView(ui.button(text, icon, if (filled) MobileUi.Tone.FILLED else MobileUi.Tone.TONAL, click))
        }
        when (step) {
            Step.ACTIVATION -> {
                heading(R.string.speaker_test_activate_first)
                button(R.string.reactivate_now, R.drawable.ic_worker, true) {
                    AppNavigation.openActivation(this, returnToCaller = true)
                }
            }
            Step.LISTEN_OFF, Step.LISTEN_ON -> {
                val enabled = step == Step.LISTEN_ON
                panel.addView(ui.text(if (enabled) R.string.speaker_test_on else R.string.speaker_test_off, 14f, true, ui.accent))
                panel.addView(ui.space(8))
                heading(R.string.speaker_test_heard)
                panel.addView(ui.text(R.string.listen_gaps, 14f, color = ui.secondary))
                if (SystemClock.elapsedRealtime() >= answerAfter) {
                    button(R.string.speaker_test_yes, R.drawable.ic_check_circle, true) { finishStep(enabled, true) }
                    button(R.string.speaker_gaps, R.drawable.ic_delay) {
                        if (enabled) onGaps = true else offGaps = true
                        finishStep(enabled, true)
                    }
                    button(R.string.speaker_test_no, R.drawable.ic_speaker_silent) { finishStep(enabled, false) }
                    button(R.string.speaker_test_replay, R.drawable.ic_volume) { playSample() }
                }
            }
            Step.RESULT -> {
                heading(failure?.title ?: R.string.speaker_test_complete)
                if (failure == null) panel.addView(ui.text(resultLabel, 15f, true, ui.accent))
                button(R.string.speaker_test_share, R.drawable.ic_info, true) {
                    val report = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, report)
                    startActivity(Intent.createChooser(report, null))
                }
                button(R.string.speaker_test_retry, R.drawable.ic_volume) { startTest() }
            }
            Step.INTERRUPTED -> {
                heading(R.string.speaker_test_interrupted)
                button(R.string.speaker_test_retry, R.drawable.ic_volume, true) { startTest() }
            }
            else -> heading(R.string.speaker_test_capturing)
        }
        SukutTypography.apply(body)
    }
}
