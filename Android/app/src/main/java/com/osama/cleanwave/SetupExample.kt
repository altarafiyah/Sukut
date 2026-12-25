package com.osama.cleanwave

import android.app.Activity
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * A voice with music and rain, 17.5 seconds long. After the end it goes on from the second sentence. The three recordings are the sound as it was, and the
 * voice and the background as Sukut's own engine separated them (assets/setup-example/make.py), so every mode
 * is only a matter of levels and changes at once.
 */
internal class ExamplePlayer(private val context: Context, private val changed: () -> Unit) {
    /** null is the sound as it was. */
    @Volatile var mode: Int? = null
    @Volatile var backgroundDb = -10
    @Volatile var effects = false; private set
    @Volatile var playing = false; private set
    var preparing = false; private set
    private var sounds: Array<ShortArray>? = null
    private var heights: Array<FloatArray>? = null
    private var thread: Thread? = null
    @Volatile private var frame = 0
    @Volatile private var closed = false
    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    private var focus: AudioFocusRequest? = null

    /** Reads the sounds ahead, so the first tap plays at once. */
    fun prepare() {
        if (sounds != null || preparing) return
        preparing = true
        Thread({
            val read = runCatching { arrayOf(R.raw.example_original, R.raw.example_voice, R.raw.example_background).map { decode(it) }.toTypedArray() }.getOrNull()
            val seen = read?.let(::measure)
            main.post { preparing = false; if (!closed) { sounds = read; heights = seen; if (waiting) { waiting = false; play() } } }
        }, "sukut-example-read").start()
    }
    /** Play was pressed and the sound begins as soon as it is read. */
    var waiting = false; private set

    /** Where the sound is now, in seconds from the beginning. */
    val seconds get() = frame / RATE.toFloat()
    fun play(fromTheBeginning: Boolean = false) {
        if (playing || closed) return
        if (fromTheBeginning) frame = 0
        if (sounds == null) { waiting = true; prepare(); changed(); return }
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attributes())
            .setOnAudioFocusChangeListener({ if (it < 0) pause() }, main).build()
        if (audio.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        focus = request
        // Silence would look like a broken example, so a phone that is muted shows its volume.
        if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)
        playing = true; begin(); changed()
    }
    fun pause() {
        if (waiting) { waiting = false; changed() }
        if (!playing) return
        playing = false; thread?.interrupt(); thread = null
        focus?.let { audio.abandonAudioFocusRequest(it) }; focus = null
        changed()
    }
    /** Dolby and the phone's other effects are used or passed by in the same way as in live filtering. */
    fun setEffects(on: Boolean) { if (effects == on) return; effects = on; if (playing) { thread?.interrupt(); begin() } }
    fun close() { closed = true; pause(); sounds = null }

    /** How high the waves of voice, music and background stand at this moment. */
    fun levels(out: FloatArray) {
        val all = heights ?: return; val at = (frame / BLOCK).coerceIn(0, all[0].size - 1); val now = mode
        out[0] = all[0][at]
        out[1] = if (now == null) all[1][at] else 0f
        out[2] = all[2][at] * when (now) { null, CleanerPrefs.SOURCE_MUSIC_FILTER -> 1f; CleanerPrefs.SOURCE_OPTIMIZED -> ((backgroundDb + 21) / 31f).coerceIn(0f, 1.2f); else -> 0f }
    }

    // Live filtering that is already on would filter the example a second time, so then it uses a kind of sound that is left alone.
    private fun attributes() = AudioAttributes.Builder().setUsage(if (CleanerPrefs.isEnabled(context)) AudioAttributes.USAGE_ASSISTANT else AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()

    private fun begin() {
        val all = sounds ?: return; val before = thread; val full = effects
        thread = Thread({ runCatching { before?.join(400) }; if (!Thread.interrupted()) runCatching { loop(all, full) } }, "sukut-example").apply { start() }
    }
    private fun loop(all: Array<ShortArray>, full: Boolean) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val (original, voice, background) = all; val me = Thread.currentThread(); val length = original.size / 2
        val format = AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
        val track = AudioTrack.Builder().setAudioFormat(format).setAudioAttributes(attributes())
            .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT), BLOCK * 4 * 3))
            .setPerformanceMode(if (full) AudioTrack.PERFORMANCE_MODE_NONE else AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).build()
        val out = ShortArray(BLOCK * 2); val begin = frame; var at = begin; var written = 0L; var fade = 0f
        val gain = target()
        try {
            track.play()
            while (!me.isInterrupted) {
                val wanted = target()
                for (i in 0 until BLOCK) {
                    // Another mode takes over within a tenth of a second, without a click.
                    for (k in 0..2) gain[k] += (wanted[k] - gain[k]).coerceIn(-STEP, STEP)
                    fade = minOf(1f, fade + STEP)
                    for (side in 0..1) { val n = at * 2 + side; out[i * 2 + side] = ((original[n] * gain[0] + voice[n] * gain[1] + background[n] * gain[2]) * fade).toInt().coerceIn(-32768, 32767).toShort() }
                    at = after(at, length)
                }
                if (track.write(out, 0, out.size) < 0) return
                written += BLOCK
                frame = place(begin + (track.playbackHeadPosition.toLong() and 0xffffffffL), length)
            }
            for (i in 0 until BLOCK) { val soft = 1f - i / BLOCK.toFloat(); for (side in 0..1) { val n = at * 2 + side; out[i * 2 + side] = ((original[n] * gain[0] + voice[n] * gain[1] + background[n] * gain[2]) * soft).toInt().coerceIn(-32768, 32767).toShort() }; at = after(at, length) }
            track.write(out, 0, out.size); track.stop()
        } finally { track.release() }
    }
    private fun after(at: Int, length: Int) = if (at + 1 < length) at + 1 else AGAIN
    private fun place(total: Long, length: Int) = if (total < length) total.toInt() else (AGAIN + (total - length) % (length - AGAIN)).toInt()
    private fun target(): FloatArray = when (mode) {
        null -> floatArrayOf(1f, 0f, 0f)
        CleanerPrefs.SOURCE_STRICT -> floatArrayOf(0f, 1f, 0f)
        CleanerPrefs.SOURCE_OPTIMIZED -> floatArrayOf(0f, 1f, 10f.pow(backgroundDb / 20f))
        else -> floatArrayOf(0f, 1f, 1f)
    }

    private fun decode(id: Int): ShortArray {
        val out = ShortArray(LENGTH * 2); var filled = 0
        val extractor = MediaExtractor()
        context.resources.openRawResourceFd(id).use { extractor.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
        extractor.selectTrack(0)
        val format = extractor.getTrackFormat(0); val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        try {
            codec.configure(format, null, null, 0); codec.start()
            val info = MediaCodec.BufferInfo(); var sent = false
            while (filled < out.size) {
                if (!sent) codec.dequeueInputBuffer(5_000).takeIf { it >= 0 }?.let { index ->
                    val size = extractor.readSampleData(codec.getInputBuffer(index)!!, 0)
                    if (size < 0) { codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); sent = true } else { codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0); extractor.advance() }
                }
                val index = codec.dequeueOutputBuffer(info, 5_000)
                if (index < 0) continue
                val samples = codec.getOutputBuffer(index)!!.apply { position(info.offset); limit(info.offset + info.size) }.order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
                val count = minOf(samples.remaining(), out.size - filled); samples.get(out, filled, count); filled += count
                codec.releaseOutputBuffer(index, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        } finally { runCatching { codec.stop() }; codec.release(); extractor.release() }
        check(filled > out.size * 9 / 10) { "example" }
        // The end runs into the place where the sound goes on, so nothing clicks there.
        for (i in 0 until JOIN) { val k = (i + 1f) / JOIN; for (side in 0..1) { val to = (LENGTH - JOIN + i) * 2 + side; out[to] = (out[to] * (1 - k) + out[(AGAIN - JOIN + i) * 2 + side] * k).toInt().toShort() } }
        return out
    }
    private fun measure(all: Array<ShortArray>): Array<FloatArray> {
        val (original, voice, background) = all; val blocks = LENGTH / BLOCK
        fun height(sum: Double, from: Double) = ((10 * log10(sum / (BLOCK * 2.0 * 32768 * 32768) + 1e-12) - from) / 34).coerceIn(0.0, 1.0).toFloat()
        val out = Array(3) { FloatArray(blocks) }
        for (b in 0 until blocks) {
            var v = 0.0; var m = 0.0; var r = 0.0
            for (i in b * BLOCK * 2 until (b + 1) * BLOCK * 2) { val x = voice[i].toDouble(); val y = background[i].toDouble(); val z = original[i] - x - y; v += x * x; m += z * z; r += y * y }
            out[0][b] = height(v, -46.0); out[1][b] = height(m, -46.0); out[2][b] = height(r, -56.0)
        }
        return out
    }

    private companion object {
        const val RATE = 48000
        const val LENGTH = 35 * RATE / 2
        const val AGAIN = 5 * RATE
        const val JOIN = RATE / 25
        const val BLOCK = 480
        const val STEP = 1f / 4800
    }
}

/** A line of text whose words come one after the other. */
internal class RisingText(context: Context) : android.widget.TextView(context) {
    private class Word : android.text.style.CharacterStyle(), android.text.style.UpdateAppearance {
        var seen = 0f
        override fun updateDrawState(paint: android.text.TextPaint) { paint.alpha = (paint.alpha * seen).toInt() }
    }
    private var words = emptyList<Word>()
    private var said: String? = null
    private var coming: android.animation.ValueAnimator? = null
    fun say(text: String, delay: Long = 0) {
        if (text == said) return
        said = text; coming?.cancel()
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) { this.text = text; return }
        val shown = android.text.SpannableString(text); val all = ArrayList<Word>()
        Regex("\\S+").findAll(text).forEach { shown.setSpan(Word().also(all::add), it.range.first, it.range.last + 1, 0) }
        words = all; setText(shown, BufferType.SPANNABLE)
        val step = 70f; val soft = 260f; val whole = step * all.size + soft; val rise = 9 * resources.displayMetrics.density
        translationY = rise
        coming = android.animation.ValueAnimator.ofFloat(0f, whole).apply {
            duration = whole.toLong(); startDelay = delay; interpolator = null
            addUpdateListener { now ->
                val at = now.animatedValue as Float
                words.forEachIndexed { i, word -> val t = ((at - i * step) / soft).coerceIn(0f, 1f); word.seen = 1 - (1 - t) * (1 - t) }
                val t = (at / 320f).coerceIn(0f, 1f); translationY = rise * (1 - t) * (1 - t); invalidate()
            }
            start()
        }
    }
    override fun onDetachedFromWindow() { coming?.end(); super.onDetachedFromWindow() }
}

/**
 * "Hear the difference": one button plays a demo like a video. Voice and music are heard together, two seconds later
 * Sukut opens with Music Filter, then Strict and Dolby follow, each at the moment the voice speaks of it, and the text
 * says what is heard. Nothing can be tapped until the end. Then the same page can be tried by hand, and only
 * what is tapped by hand is kept as a choice.
 */
internal class SetupExample(private val activity: Activity, private val ui: MobileUi, state: android.os.Bundle?) {
    /** [from] is the second of the recording at which a part of the demo begins. */
    private enum class Stage(val from: Float) { READY(0f), MUSIC(0f), STARTING(1.75f), FILTER(2.15f), STRICT(9.85f), EFFECTS(13.45f), DONE(17.4f), FREE(0f) }
    private var stage = if (state?.getBoolean("example_seen") == true) Stage.FREE else Stage.READY
    private val player = ExamplePlayer(activity.applicationContext) { changed() }.apply { backgroundDb = CleanerPrefs.optimizedBackground(activity) }
    private var chosen = CleanerPrefs.sourcePreset(activity)
    private lateinit var waves: WaveView
    private lateinit var power: PowerButton
    private lateinit var title: RisingText
    private lateinit var detail: RisingText
    private lateinit var start: android.widget.TextView
    private lateinit var tiles: ModeTiles
    private lateinit var rain: View
    private lateinit var more: View
    private lateinit var effects: SukutSwitch
    private val parts = ArrayList<LinearLayout>()
    private var showing = false
    private val main = Handler(Looper.getMainLooper())
    private val follow = object : Runnable { override fun run() {
        if (!demo || !player.playing) return
        val now = player.seconds; val next = Stage.entries.last { it.ordinal in Stage.MUSIC.ordinal..Stage.DONE.ordinal && now >= it.from }
        if (next.ordinal > stage.ordinal) go(next)
        if (demo) main.postDelayed(this, 40)
    } }
    private val demo get() = stage.ordinal in Stage.MUSIC.ordinal..Stage.EFFECTS.ordinal
    private val kept get() = CleanerPrefs.effectsCompatibility(activity)

    fun save(state: android.os.Bundle) { state.putBoolean("example_seen", stage == Stage.DONE || stage == Stage.FREE) }
    fun pause() = player.pause()
    fun close() { main.removeCallbacks(follow); stage = Stage.FREE; player.close() }

    fun view(): View {
        player.prepare()
        val page = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; tag = "setup_example" }
        page.addView(ui.card(0).apply {
            clipToOutline = true; setPadding(0, ui.dp(14), 0, ui.dp(16))
            addView(FrameLayout(activity).apply {
                waves = WaveView(activity).apply { source = player::levels }
                addView(waves, FrameLayout.LayoutParams(-1, ui.dp(150), Gravity.CENTER))
                power = PowerButton(activity, ui.palette, 132).apply { tag = "example_power"; ui.springPress(this, .94f); setOnClickListener { ui.tap(this, strong = true); press() } }
                addView(power, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            }, LinearLayout.LayoutParams(-1, -2))
            fun line(name: String, size: Float, bold: Boolean, color: Int, lines: Int) = RisingText(activity).apply {
                val like = ui.text("", size, bold, color); setTextColor(like.textColors); setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, like.textSize); typeface = like.typeface; textDirection = like.textDirection; includeFontPadding = like.includeFontPadding
                tag = name; gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER; minLines = lines; setPadding(ui.dp(20), 0, ui.dp(20), 0)
            }
            title = line("example_words", 20f, true, ui.primary, 1); detail = line("example_detail", 15f, false, ui.secondary, 2)
            title.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            addView(title, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(10) }); addView(detail, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(4) })
            // What is heard now. A part that Sukut removes is struck out.
            addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER; tag = "example_parts"
                for ((icon, name) in listOf(R.drawable.ic_mix_voice to R.string.voice, R.drawable.ic_mix_music to R.string.music, R.drawable.ic_mix_background to R.string.background)) {
                    val part = LinearLayout(activity).apply {
                        gravity = Gravity.CENTER; background = ui.rounded(ui.palette.cardAlt, 14); setPadding(ui.dp(6), ui.dp(8), ui.dp(6), ui.dp(8))
                        addView(ui.icon(icon, ui.secondary, 16)); addView(ui.text(name, 13f, true).apply { maxLines = 1 }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ui.dp(6) })
                    }
                    parts += part; addView(part, LinearLayout.LayoutParams(-2, -2, 1f).apply { if (parts.size > 1) marginStart = ui.dp(8) })
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { marginStart = ui.dp(16); marginEnd = ui.dp(16); topMargin = ui.dp(12); bottomMargin = ui.dp(14) })
            start = ui.button(R.string.demo_play, R.drawable.ic_play, MobileUi.Tone.FILLED) { if (running) player.pause() else begin() }.apply { tag = "example_play" }
            addView(start, LinearLayout.LayoutParams(-1, -2).apply { marginStart = ui.dp(16); marginEnd = ui.dp(16) })
        }, LinearLayout.LayoutParams(-1, -2))
        more = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; tag = "example_more"
            tiles = ModeTiles(activity, AudioModes.filtering) { choose(it) }
            addView(tiles, LinearLayout.LayoutParams(-1, -2))
            addView(ui.card(0).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPaddingRelative(ui.dp(16), ui.dp(12), ui.dp(14), ui.dp(12))
                effects = SukutSwitch(activity).apply { tag = "example_effects"; contentDescription = activity.getString(R.string.phone_effects)
                    setOnCheckedChangeListener { _, on -> if (!showing) { stage = Stage.FREE; OutputQuality.select(activity, if (on) 0 else 1); player.setEffects(on); if (!player.playing) { if (player.mode == null) player.mode = chosen; player.play() }; refresh() } } }
                addView(ui.icon(R.drawable.ic_headphones, ui.accent, 24).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = ui.dp(14) })
                addView(LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(ui.text(R.string.phone_effects, 16f, true)); addView(ui.text(R.string.example_effects, 14f, color = ui.secondary))
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ui.dp(12) })
                addView(effects, LinearLayout.LayoutParams(-2, -2))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO; setOnClickListener { effects.toggle() }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(10) })
            // Last, so that it moves nothing when it comes.
            rain = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL; background = ui.surface(); setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(2))
                val color = ModeStyle.buffer(1, ui.dark)
                val value = ui.text("", 14f, true, color).apply { textDirection = View.TEXT_DIRECTION_LTR; fontFeatureSettings = "tnum" }
                fun label(db: Int) { value.text = "${if (db > 0) "+" else ""}$db dB" }
                addView(LinearLayout(activity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(ui.icon(R.drawable.ic_mix_background, color, 22).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = ui.dp(10) })
                    addView(ui.text(R.string.background_level, 14f, true, color), LinearLayout.LayoutParams(0, -2, 1f)); addView(value)
                })
                addView(TouchSeekBar(activity).apply {
                    tag = "example_background"; max = 30; progress = player.backgroundDb + 20; contentDescription = activity.getString(R.string.background_level); label(player.backgroundDb)
                    SliderStyle.wide(this, ui, color)
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onStartTrackingTouch(bar: SeekBar?) = Unit
                        override fun onStopTrackingTouch(bar: SeekBar?) = Unit
                        override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                            player.backgroundDb = progress - 20; label(progress - 20)
                            if (fromUser) { CleanerPrefs.setOptimizedBackground(activity, progress - 20); look() }
                        }
                    })
                }, LinearLayout.LayoutParams(-1, ui.dp(56)))
            }
            addView(rain, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(10) })
        }
        page.addView(more, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(14) })
        if (stage == Stage.FREE) { player.mode = chosen; player.setEffects(kept) }
        refresh()
        return page
    }

    private val running get() = player.playing || player.waiting
    /** The one button: the demo from its first second. */
    private fun begin() {
        main.removeCallbacks(follow); stage = Stage.MUSIC; player.mode = null; player.setEffects(false)
        player.play(fromTheBeginning = true); refresh()
    }
    private fun go(next: Stage) {
        stage = next
        when (next) {
            Stage.STARTING -> if (android.animation.ValueAnimator.areAnimatorsEnabled()) power.animate().scaleX(.86f).scaleY(.86f).setDuration(130)
                .withEndAction { power.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(android.view.animation.OvershootInterpolator(2.4f)).start() }.start()
            Stage.FILTER -> player.mode = CleanerPrefs.SOURCE_MUSIC_FILTER
            Stage.STRICT -> player.mode = CleanerPrefs.SOURCE_STRICT
            Stage.EFFECTS -> { player.mode = CleanerPrefs.SOURCE_STRICT; player.setEffects(true) }
            Stage.DONE -> { player.pause(); player.setEffects(kept); player.mode = chosen }
            else -> Unit
        }
        refresh()
        if (next == Stage.DONE) StartupMotion.enter(more, 250)
    }
    /** The sound began or stopped. A demo that is interrupted begins again from the start. */
    private fun changed() {
        if (demo && player.playing) { main.removeCallbacks(follow); main.post(follow) }
        else if (demo && !player.waiting) { stage = Stage.READY; player.mode = null; player.setEffects(kept) }
        refresh()
    }
    private fun press() {
        if (stage != Stage.DONE && stage != Stage.FREE) return
        stage = Stage.FREE; player.mode = if (player.mode == null) chosen else null
        if (!player.playing) player.play()
        refresh()
    }
    /** The mode that sounded right is also the one Home begins with. */
    private fun choose(mode: Int) {
        stage = Stage.FREE; chosen = mode; CleanerPrefs.setSourcePreset(activity, mode); player.mode = mode
        if (!player.playing) player.play()
        refresh()
        // On a small screen the slider begins below the edge.
        if (mode == CleanerPrefs.SOURCE_OPTIMIZED) rain.post { rain.requestRectangleOnScreen(android.graphics.Rect(0, 0, rain.width, rain.height + ui.dp(16))) }
    }
    private fun look() {
        val mode = player.mode
        waves.show(if (mode == null) SoundWaves.untouched() else SoundWaves.mode(mode, true, backgroundDb = player.backgroundDb))
        power.setOptimizedMix(0, CleanerPrefs.MUTE_DB, player.backgroundDb, false)
    }
    private fun refresh() {
        if (!::more.isInitialized) return
        val mode = player.mode
        look(); waves.playing(player.playing)
        val tone = mode ?: if (demo || stage == Stage.READY) CleanerPrefs.SOURCE_MUSIC_FILTER else chosen
        power.setMode(tone, ModeStyle.audio(tone, ui.dark))
        power.show(if (stage == Stage.STARTING) PowerButton.State.STARTING else if (mode != null) PowerButton.State.ON else PowerButton.State.OFF, activity.getString(R.string.example_power))
        val open = stage == Stage.DONE || stage == Stage.FREE
        power.isClickable = open; power.isFocusable = open
        val (head, body) = when {
            stage == Stage.READY || stage == Stage.MUSIC && !player.playing -> R.string.demo_ready to R.string.demo_ready_body
            stage == Stage.DONE -> R.string.demo_done to R.string.demo_done_body
            stage == Stage.EFFECTS -> R.string.phone_effects to R.string.demo_effects_body
            mode == null -> R.string.demo_without to R.string.demo_without_body
            mode == CleanerPrefs.SOURCE_STRICT -> R.string.strict to R.string.demo_strict_body
            mode == CleanerPrefs.SOURCE_OPTIMIZED -> R.string.optimized to R.string.demo_mix_body
            else -> R.string.music_filter to R.string.demo_filter_body
        }
        title.say(activity.getString(head)); detail.say(activity.getString(body), 220)
        val heard = booleanArrayOf(true, mode == null, mode != CleanerPrefs.SOURCE_STRICT)
        parts.forEachIndexed { i, part ->
            val label = part.getChildAt(1) as android.widget.TextView
            label.paintFlags = if (heard[i]) label.paintFlags and android.graphics.Paint.STRIKE_THRU_TEXT_FLAG.inv() else label.paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG
            part.contentDescription = label.text.toString() + if (heard[i]) "" else ", " + activity.getString(R.string.off)
            part.animate().alpha(if (heard[i]) 1f else .38f).setDuration(260).start()
        }
        // While the demo plays there is nothing to press. The room stays, so nothing moves.
        start.visibility = if (demo) View.INVISIBLE else View.VISIBLE
        start.setText(if (running) R.string.file_pause else if (stage == Stage.READY) R.string.demo_play else R.string.demo_again)
        start.setCompoundDrawablesRelativeWithIntrinsicBounds(if (running) R.drawable.ic_pause else R.drawable.ic_play, 0, 0, 0)
        more.visibility = if (open) View.VISIBLE else View.GONE
        tiles.select(mode ?: Int.MIN_VALUE)
        showing = true; if (effects.isChecked != player.effects) effects.isChecked = player.effects; showing = false
        rain.visibility = if (mode == CleanerPrefs.SOURCE_OPTIMIZED) View.VISIBLE else View.GONE
    }
}
