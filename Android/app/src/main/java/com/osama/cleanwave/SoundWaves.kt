package com.osama.cleanwave

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The waves of the sound example in setup, the same as in Sukut on the computer: three bands of lines on each side,
 * for voice, music and background. There is only one pattern. Another mode squeezes it, moves it and changes
 * its height and colour; it never fades into a different one.
 *
 * Every band is painted once into a picture. A frame then only places six pictures, which is hardly any work,
 * so the waves never take time away from the page or from the filter.
 */
internal class SoundWaves(private val density: Float) {
    /** [squeeze] 0…1 brings the same waves closer together. [levels] are the heights of voice, music and background. */
    class Look(val squeeze: Float, val levels: FloatArray, val power: Float, val colors: IntArray)

    private var from = rest(CleanerPrefs.SOURCE_MUSIC_FILTER)
    private var to = from
    private var began = 0L
    private var lasts = 0L
    private var empty = true

    private val brush = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shaders = arrayOfNulls<Shader>(RIBBONS)
    private var sheets: Sheets? = null
    private val place = RectF()
    private var painted: IntArray? = null
    private var brightness = -1f
    /** Called on the main thread when the pictures are ready. */
    var ready: (() -> Unit)? = null

    val moving get() = SystemClock.uptimeMillis() < began + lasts

    /** Goes to [look] from wherever the waves are now, also in the middle of another change. False when it is the same look. */
    fun show(look: Look, animate: Boolean): Boolean {
        if (!empty && same(to, look)) return false
        from = current(); to = look; began = SystemClock.uptimeMillis()
        lasts = if (empty || !animate) 0 else if (from.power != look.power) 420 else if (!from.colors.contentEquals(look.colors)) 460 else 200
        empty = false
        return true
    }
    /** For sound that is playing right now: the heights follow it directly. */
    fun follow(voice: Float, music: Float, background: Float) { val now = live ?: FloatArray(3).also { live = it }; now[0] = voice; now[1] = music; now[2] = background }
    private var live: FloatArray? = null

    private fun same(a: Look, b: Look) = a === b || a.squeeze == b.squeeze && a.power == b.power && a.levels.contentEquals(b.levels) && a.colors.contentEquals(b.colors)
    private fun current(): Look {
        val t = if (lasts == 0L) 1f else ((SystemClock.uptimeMillis() - began).toFloat() / lasts).coerceIn(0f, 1f)
        if (t >= 1f) return to
        // Quick at first and soft at the end, so a tap is answered at once.
        val k = 1 - (1 - t).pow(3)
        fun mix(a: Float, b: Float) = a + (b - a) * k
        return Look(mix(from.squeeze, to.squeeze), FloatArray(3) { mix(from.levels[it], to.levels[it]) }, mix(from.power, to.power),
            IntArray(3) { ThemeColors.mix(from.colors[it], to.colors[it], k) })
    }

    /** Draws around [cy]. */
    fun draw(canvas: Canvas, left: Float, cy: Float, width: Float, height: Float) {
        val base = current(); val levels = live ?: base.levels
        if (base.power <= .004f || width < 2 || height < 2) return
        val wide = ceil(width / 2 * REACH).toInt(); val high = ceil(height * 2 * TALL / 196).toInt()
        var now = sheets
        if (now == null || now.wide != wide || now.high != high) {
            now = find(wide, high, density) { made -> if (sheets?.wide != made.wide || sheets?.high != made.high) { sheets = made; painted = null }; ready?.invoke() }
            // Pictures of another size are stretched until the right ones are ready.
            if (now != null) { sheets = now; painted = null } else now = sheets ?: return
        }
        if (painted?.contentEquals(base.colors) != true || brightness != base.squeeze) paint(base.colors, base.squeeze, wide.toFloat())
        val middle = left + width / 2; val tight = 1 / (1 + (REACH - 1) * base.squeeze)
        brush.color = -0x1000000
        for (ribbon in 0 until RIBBONS) {
            val up = levels[ribbon % 3].coerceAtLeast(.015f) / FULL * base.power
            // A wave that has gone flat is not worth drawing: it fades on its way down.
            val seen = ((levels[ribbon % 3] - .06f) / .24f).coerceIn(0f, 1f) * base.power; if (seen <= .01f) continue
            brush.alpha = (255 * seen).toInt(); brush.shader = shaders[ribbon]
            canvas.save(); canvas.translate(middle, cy); canvas.scale(tight, up)
            place.set(if (ribbon < 3) -wide.toFloat() else 0f, -high / 2f, if (ribbon < 3) 0f else wide.toFloat(), high / 2f)
            canvas.drawBitmap(now.pictures[ribbon], null, place, brush)
            canvas.restore()
        }
        brush.shader = null
    }

    /** The colours run from the far end of the pattern to the middle of the card. */
    private fun paint(colors: IntArray, squeeze: Float, wide: Float) {
        for (side in 0..1) for (band in 0..2) {
            val first = colors[(band + side * 2) % 3]; val second = colors[(band + 1) % 3]
            fun ink(color: Int, alpha: Int) = (color and 0xFFFFFF) or (alpha shl 24)
            // The far end only comes into sight when the waves are squeezed, and it is a little brighter then.
            shaders[side * 3 + band] = LinearGradient(if (side == 0) -wide else wide, 0f, 0f, 0f,
                intArrayOf(ink(first, 55), ink(first, (55 + 95 * squeeze).toInt()), ink(first, 212), ink(second, 255), ink(second, 0)), STOPS, Shader.TileMode.CLAMP)
        }
        painted = colors; brightness = squeeze
    }

    private class Sheets(val wide: Int, val high: Int, val density: Float, val pictures: Array<Bitmap>)

    companion object {
        private const val RIBBONS = 6
        private const val LINES = 7
        /** The pattern reaches further out than the card, so there is more of the same wave to move in. */
        private const val REACH = 1.48f
        private const val TALL = 90f
        private const val FULL = 1.08f
        private const val FLAT = .07f
        private val OFFSETS = floatArrayOf(.28f, 1.82f, 3.55f)
        private fun at(u: Float) = (u + REACH - 1) / REACH
        private val STOPS = floatArrayOf(0f, at(0f), at(.29f), at(.58f), 1f)

        // The pages of setup share one set. Another size replaces it.
        private var kept: Sheets? = null
        private val waiting = HashMap<String, ArrayList<(Sheets) -> Unit>>()
        private fun find(wide: Int, high: Int, density: Float, done: (Sheets) -> Unit): Sheets? {
            kept?.let { if (it.wide == wide && it.high == high && it.density == density) return it }
            if (Looper.myLooper() != Looper.getMainLooper()) return make(wide, high, density)
            val key = "$wide $high $density"; val asked = waiting[key]
            if (asked != null) { if (asked.size < 8) asked += done; return null }
            waiting[key] = arrayListOf(done)
            Thread({
                val made = runCatching { make(wide, high, density) }.getOrNull()
                Handler(Looper.getMainLooper()).post { val all = waiting.remove(key); if (made != null) { kept = made; all?.forEach { it(made) } } }
            }, "sukut-waves").apply { priority = Thread.NORM_PRIORITY - 1; start() }
            return null
        }
        private fun make(wide: Int, high: Int, density: Float) = Sheets(wide, high, density, Array(RIBBONS) { sheet(it / 3, it % 3, wide, high, density).apply { prepareToDraw() } })

        /** How high the pattern stands. Beyond the edge of the card it rises softly again. */
        private fun envelope(u: Float) = if (u < 0) .13f + .24f * sin(-u * 3.1f)
            else (.13f + .87f * sin(PI.toFloat() * u.coerceAtMost(1f).pow(1.16f)).coerceAtLeast(0f).pow(1.7f)) * min(1f, (1 - u) / .23f)

        /** One band of lines, as an opacity for each point. */
        private fun sheet(side: Int, band: Int, wide: Int, high: Int, density: Float): Bitmap {
            val cover = FloatArray(wide * high); val speed = if (band == 1) 11.6f else 9.3f; val offset = OFFSETS[band] + side * .9f
            val tall = (if (side == 0) -75 else 75) * (1 - band * .19f) * FULL * high / (2 * TALL)
            val y = Array(LINES) { FloatArray(wide + 2) }
            for (x in -1..wide) {
                val part = (x + .5f) / wide; val u = (if (side == 0) part else 1 - part) * REACH - (REACH - 1); val phase = u * speed + offset; val height = if (u >= 1) 0f else envelope(u) * tall
                val first = sin(phase) * (.85f + .15f * sin(phase * 1.4f)) + .17f * sin(phase * 1.71f)
                val second = sin(phase + 1.85f + .42f * sin(u * 6 + side)) * .52f; val third = cos(phase * .63f + side) * .82f
                for (line in 0 until LINES) { val q = line / (LINES - 1f); y[line][x + 1] = high / 2f + height * (first * (1 - q) + second * q + q * (1 - q) * third) }
            }
            for (line in 0 until LINES) {
                val row = y[line]; val thick = density * (if (line == 0) 1.45f else .9f) / 2; val strong = if (line == 0) .92f else .075f + .23f * (1 - line / (LINES - 1f)).pow(3)
                for (x in 0 until wide) {
                    val at = row[x + 1]; val slope = (row[x + 2] - row[x]) / 2; val steep = sqrt(1 + slope * slope); val far = (thick + .5f) * steep
                    for (n in (at - far - .5f).toInt().coerceAtLeast(0)..(at + far + .5f).toInt().coerceAtMost(high - 1)) {
                        val ink = (thick + .5f - abs(n + .5f - at) / steep).coerceIn(0f, min(1f, 2 * thick)) * strong
                        if (ink > 0) { val i = n * wide + x; cover[i] = 1 - (1 - cover[i]) * (1 - ink) }
                    }
                }
            }
            val out = Bitmap.createBitmap(wide, high, Bitmap.Config.ALPHA_8); val stride = out.rowBytes; val bytes = ByteArray(stride * high)
            for (n in 0 until high) for (x in 0 until wide) bytes[n * stride + x] = (cover[n * wide + x] * 255 + .5f).toInt().toByte()
            out.copyPixelsFromBuffer(ByteBuffer.wrap(bytes)); return out
        }

        private fun colors(mode: Int) = when (mode) {
            CleanerPrefs.SOURCE_OPTIMIZED -> intArrayOf(0xFF3485DC.toInt(), 0xFF48DBAB.toInt(), 0xFF23BDC1.toInt())
            CleanerPrefs.SOURCE_STRICT -> intArrayOf(0xFF766DFE.toInt(), 0xFFE97FFF.toInt(), 0xFF9983FF.toInt())
            else -> intArrayOf(0xFF586FFF.toInt(), 0xFF47DFFF.toInt(), 0xFF55AAFF.toInt())
        }
        private val PLAIN = intArrayOf(0xFFF0A36B.toInt(), 0xFFFF7F8E.toInt(), 0xFFFFC46B.toInt())
        private fun unit(db: Int) = ((db + 21) / 31f).coerceIn(0f, 1f)

        /** The waves of a mode. For the custom mix they follow its levels: voice, music and background in dB. */
        fun mode(mode: Int, on: Boolean, voiceDb: Int = 0, musicDb: Int = CleanerPrefs.MUTE_DB, backgroundDb: Int = -10, advanced: Boolean = false): Look {
            val power = if (on) 1f else 0f
            // What a mode takes away lies flat: the music in all of them, and in Strict the background too.
            if (mode == CleanerPrefs.SOURCE_STRICT) return Look(1f, floatArrayOf(.86f, FLAT, FLAT), power, colors(mode))
            if (mode != CleanerPrefs.SOURCE_OPTIMIZED) return Look(0f, floatArrayOf(1.08f, FLAT, .95f), power, colors(mode))
            val mix = if (advanced) .24f * unit(voiceDb) + .32f * unit(musicDb) + .44f * unit(backgroundDb) else unit(backgroundDb)
            fun height(db: Int) = FLAT + 1.2f * unit(db)
            return Look(.25f + .36f * (1 - mix), floatArrayOf(height(if (advanced) voiceDb else 0), height(if (advanced) musicDb else CleanerPrefs.MUTE_DB), height(backgroundDb)), power, colors(mode))
        }
        /** Sound that Sukut has not touched, for the example in setup. */
        fun untouched() = Look(.12f, floatArrayOf(1f, 1f, 1f), 1f, PLAIN)
        private fun rest(mode: Int) = mode(mode, false)
    }
}

/** The waves on their own, following a sound that is playing. */
internal class WaveView(context: Context) : View(context) {
    private val waves = SoundWaves(resources.displayMetrics.density)
    private val level = FloatArray(3)
    private val wanted = FloatArray(3)
    private var look: SoundWaves.Look? = null
    private var playing = false
    /** How high the waves stand while nothing plays. */
    var rest = .10f
    private var last = 0L
    private val again = Runnable { invalidate() }
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO; waves.ready = { invalidate() } }
    fun show(next: SoundWaves.Look) { val first = look == null; look = next; waves.show(next, !first && android.animation.ValueAnimator.areAnimatorsEnabled()); invalidate() }
    fun playing(on: Boolean) { playing = on; last = 0; invalidate() }
    /** Fills in how loud voice, music and background are now, 0…1. */
    var source: ((FloatArray) -> Unit)? = null
    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis(); val dt = if (last == 0L) .016f else ((now - last) / 1000f).coerceIn(0f, .05f); last = now
        var busy = playing || waves.moving
        if (playing) source?.invoke(wanted)
        for (i in 0..2) {
            val goal = if (playing) wanted[i] else rest * (look?.levels?.get(i)?.coerceAtMost(1f) ?: 1f)
            level[i] += (goal - level[i]) * (1 - Math.exp((-dt / if (goal > level[i]) .05f else .16f).toDouble())).toFloat()
            if (abs(goal - level[i]) > .004f) busy = true else level[i] = goal
        }
        waves.follow(.06f + 1.25f * level[0], .05f + 1.25f * level[1], .05f + 1.25f * level[2])
        waves.draw(canvas, 0f, height / 2f, width.toFloat(), height.toFloat())
        // Sixty pictures a second are plenty to follow a voice, also on a faster screen.
        if (busy && isShown) { removeCallbacks(again); postOnAnimationDelayed(again, 11) }
    }
}
