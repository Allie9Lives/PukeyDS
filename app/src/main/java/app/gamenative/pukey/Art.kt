package app.gamenative.pukey

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.sin

/** The app's own drawings: flat crimson, mint and black print shapes. Shared by every screen. */
object Art {
    const val NIGHT = 0xFF0C080E.toInt()
    const val CRIMSON = 0xFFE01E54.toInt()
    const val MINT = 0xFF7FE3A8.toInt()
    const val PAPER = 0xFFF8F1EC.toInt()
    const val SMOKE = 0xFF9C8F9D.toInt()

    val heavy: Typeface = Typeface.create(Typeface.create("sans-serif-condensed", Typeface.NORMAL), 900, false)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val picture = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val mint = PorterDuffColorFilter(MINT, PorterDuff.Mode.SRC_IN)
    private val black = PorterDuffColorFilter(NIGHT, PorterDuff.Mode.SRC_IN)

    /** Dark left half, slanted crimson right half with a dot screen. [time] in seconds. */
    fun stage(c: Canvas, w: Float, h: Float, time: Float) {
        c.drawColor(NIGHT)
        val top = w * .60f
        val foot = w * .46f
        // Pale sliver behind the slant, like a second sheet of paper.
        fill.shader = null
        fill.color = MINT
        c.drawPath(slab(top - w * .022f, foot - w * .010f, w, h), fill)
        fill.color = NIGHT
        c.drawPath(slab(top - w * .012f, foot - w * .004f, w, h), fill)
        fill.color = CRIMSON
        val panel = slab(top, foot, w, h)
        c.drawPath(panel, fill)
        c.save()
        c.clipPath(panel)
        dots(c, RectF(foot, 0f, w, h), h / 30f, 0xFF8E0E37.toInt(), time) { _, y -> .15f + .85f * y }
        c.restore()
    }

    private fun slab(top: Float, foot: Float, w: Float, h: Float) = Path().apply {
        moveTo(top, 0f)
        lineTo(w, 0f)
        lineTo(w, h)
        lineTo(foot, h)
        close()
    }

    /** Printed dots on a 45 degree grid, drifting slowly. [size] gives 0..1 for a place (0..1, 0..1). */
    fun dots(c: Canvas, area: RectF, step: Float, color: Int, time: Float, size: (Float, Float) -> Float) {
        fill.shader = null
        fill.color = color
        val shift = (time * step * .25f) % (step * 2)
        var row = 0
        var y = area.top - step * 2 + shift
        while (y < area.bottom + step) {
            var x = area.left + if (row % 2 == 0) 0f else step
            while (x < area.right + step) {
                val s = size((x - area.left) / area.width(), ((y - area.top) / area.height()).coerceIn(0f, 1f))
                if (s > .05f) c.drawCircle(x, y, step * .72f * s, fill)
                x += step * 2
            }
            y += step
            row++
        }
    }

    /** Her, standing on the bottom edge: a mint and a black print a few frames behind, then herself. */
    fun dancer(c: Canvas, act: Act, right: Float, bottom: Float, full: Float, time: Float) {
        val frames = act.frames
        val height = full * act.size
        val n = frames.size
        val i = (act.at(time) * GameClips.DANCE_FPS + .5f).toInt()
        val b = frames[i % n]
        val width = height * b.width / b.height
        fun draw(frame: Bitmap, dx: Float, dy: Float, filter: PorterDuffColorFilter?, alpha: Int) {
            picture.colorFilter = filter
            picture.alpha = alpha
            c.drawBitmap(frame, null, RectF(right - width + dx, bottom - height + dy, right + dx, bottom + dy), picture)
        }
        draw(frames[(i + n - 4) % n], -height * .13f, height * .02f, mint, 235)
        draw(frames[(i + n - 2) % n], -height * .055f, height * .01f, black, 255)
        draw(b, 0f, 0f, null, 225)
        picture.colorFilter = null
        picture.alpha = 255
    }

    /** A shot glass. [level] 0..1 is how full it is; the drink rocks with [time]. */
    fun glass(c: Canvas, cx: Float, bottom: Float, height: Float, level: Float, time: Float, line: Int = PAPER) {
        val topHalf = height * .36f
        val footHalf = height * .27f
        val top = bottom - height
        fun half(y: Float) = footHalf + (topHalf - footHalf) * ((bottom - y) / height)
        val body = Path().apply {
            moveTo(cx - topHalf, top)
            lineTo(cx + topHalf, top)
            lineTo(cx + footHalf, bottom)
            lineTo(cx - footHalf, bottom)
            close()
        }
        fill.shader = null
        fill.color = NIGHT
        c.drawPath(body, fill)
        val floor = bottom - height * .13f
        if (level > 0f) {
            c.save()
            c.clipPath(body)
            val surface = floor - (floor - top - height * .10f) * level.coerceIn(0f, 1f)
            for (layer in 0..1) {
                val wave = Path()
                val swing = height * (if (layer == 0) .030f else .022f)
                wave.moveTo(cx - topHalf, floor)
                var x = -1f
                while (x <= 1.01f) {
                    val y = surface + swing * sin(x * 2.6f + time * (if (layer == 0) 2.1f else 2.9f)) + x * swing * sin(time * 1.3f)
                    wave.lineTo(cx + topHalf * x, y + if (layer == 0) -height * .018f else 0f)
                    x += .1f
                }
                wave.lineTo(cx + topHalf, floor)
                wave.close()
                fill.shader = null
                fill.color = if (layer == 0) 0xFFFF7DA0.toInt() else CRIMSON
                c.drawPath(wave, fill)
            }
            // Bubbles
            fill.color = 0x66FFFFFF
            for (k in 0..6) {
                val p = (time * (.16f + k * .02f) + k * .37f) % 1f
                val y = floor - (floor - surface) * p
                c.drawCircle(cx + half(y) * .7f * sin(k * 2.4f + time * .6f), y, height * (.006f + k % 3 * .004f), fill)
            }
            c.restore()
        }
        fill.shader = null
        fill.style = Paint.Style.STROKE
        fill.strokeJoin = Paint.Join.ROUND
        fill.strokeWidth = height * .026f
        fill.color = line
        c.drawPath(body, fill)
        c.drawLine(cx - half(floor), floor, cx + half(floor), floor, fill)
        fill.strokeWidth = height * .018f
        c.drawLine(cx - topHalf * .72f, top + height * .14f, cx - half(floor) * .76f, floor - height * .12f, fill)
        fill.style = Paint.Style.FILL
    }

    private val letters = Path()

    /** Draws outlines, so Android's high-contrast text setting can't repaint the logo. */
    fun word(c: Canvas, text: String, x: Float, y: Float, color: Int) {
        fill.getTextPath(text, 0, text.length, x, y, letters)
        fill.color = color
        c.drawPath(letters, fill)
    }

    /** Big slanted letters with a misprinted second colour behind them. */
    fun title(c: Canvas, text: String, x: Float, baseline: Float, size: Float, front: Int = PAPER, back: Int = CRIMSON) {
        fill.shader = null
        fill.typeface = heavy
        fill.textSize = size
        fill.textSkewX = -.16f
        fill.letterSpacing = -.03f
        if (back != 0) word(c, text, x + size * .055f, baseline + size * .055f, back)
        word(c, text, x, baseline, front)
        fill.textSkewX = 0f
        fill.letterSpacing = 0f
    }

    private val ink = RectF()

    /** [title] with the middle of its visible letters at ([cx], [cy]). The slant would put it off centre otherwise. */
    fun centred(c: Canvas, text: String, cx: Float, cy: Float, size: Float) {
        fill.typeface = heavy
        fill.textSize = size
        fill.textSkewX = -.16f
        fill.letterSpacing = -.03f
        fill.getTextPath(text, 0, text.length, 0f, 0f, letters)
        fill.textSkewX = 0f
        fill.letterSpacing = 0f
        letters.computeBounds(ink, true)
        title(c, text, cx - ink.centerX(), cy - ink.centerY(), size, back = 0)
    }

    fun titleWidth(text: String, size: Float): Float {
        fill.typeface = heavy
        fill.textSize = size
        fill.letterSpacing = -.03f
        return fill.measureText(text).also { fill.letterSpacing = 0f }
    }

    /** A strip torn at both ends, for buttons. The tear is fixed by [seed], so it doesn't flicker. */
    fun strip(r: RectF, seed: Int): Path = Path().apply {
        val teeth = 7
        fun tear(k: Int, side: Int) = kotlin.math.abs(sin(seed * 12.9898f + k * 78.233f + side * 37.719f) * 43758.547f % 1f) * r.height() * .17f
        val slant = r.height() * .12f
        moveTo(r.left + slant + tear(0, 0), r.top)
        lineTo(r.right - tear(0, 1), r.top)
        for (k in 1..teeth) lineTo(r.right - slant * k / teeth - tear(k, 1), r.top + r.height() * k / teeth)
        for (k in teeth downTo 0) lineTo(r.left + slant * (1 - k / teeth.toFloat()) + tear(k, 0), r.top + r.height() * k / teeth)
        close()
    }
}
