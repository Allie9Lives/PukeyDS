package app.gamenative.pukey

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * What the bottom screen shows when the game has nothing to touch: a drink and the two buttons a scene needs,
 * or a pad for looking around while walking.
 */
@SuppressLint("ViewConstructor")
class SceneView(
    context: Context,
    private val onLook: (Int, Int) -> Unit,
    private val onMenu: () -> Unit,
    private val onNext: () -> Unit,
    private val onSkip: () -> Unit,
    private val onPicture: () -> Unit,
) : View(context) {
    enum class Mode { PLAIN, STORY, WALK }

    var mode = Mode.PLAIN
        set(value) {
            if (field == value) return
            field = value
            pressed = null
            looking = false
            // A finger still down from the last screen must not turn the head or press anything.
            ignore = true
        }

    private var ignore = false
    private var looking = false
    private var fingerX = 0f
    private var fingerY = 0f
    private var puckX = 0f
    private var puckY = 0f
    private var owedX = 0f
    private var owedY = 0f

    /** Holding a finger down shows the live picture, in case a screen of the game was taken for a scene. */
    private val hold = Runnable { onPicture() }

    private var pressed: RectF? = null
    private val next = RectF()
    private val skip = RectF()
    private val menu = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        next.set(w * .05f, h * .74f, w * .61f, h * .94f)
        menu.set(w * .30f, h * .80f, w * .70f, h * .95f)
        skip.set(w * .66f, h * .74f, w * .95f, h * .94f)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) ignore = false
        if (ignore) return true
        if (mode == Mode.WALK) return walk(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> when {
                mode == Mode.PLAIN -> {
                    postDelayed(hold, 700)
                    onNext()
                }
                skip.contains(e.x, e.y) -> {
                    pressed = skip
                    onSkip()
                }
                else -> {
                    pressed = next
                    onNext()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(hold)
                pressed = null
            }
        }
        return true
    }

    private fun walk(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (menu.contains(e.x, e.y)) {
                    pressed = menu
                    onMenu()
                } else {
                    looking = true
                }
            }
            MotionEvent.ACTION_MOVE -> if (looking) {
                // Whole steps only; the rest is kept for the next move, so slow drags count too.
                owedX += (e.x - fingerX) * LOOK
                owedY += (e.y - fingerY) * LOOK
                val dx = owedX.toInt()
                val dy = owedY.toInt()
                owedX -= dx
                owedY -= dy
                if (dx != 0 || dy != 0) onLook(dx, dy)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                looking = false
                pressed = null
            }
        }
        fingerX = e.x
        fingerY = e.y
        return true
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val time = SystemClock.uptimeMillis() % 1_000_000 / 1000f
        c.drawColor(Art.NIGHT)
        if (mode == Mode.WALK) {
            drawPad(c, w, h, time)
        } else {
            val story = mode == Mode.STORY
            Art.dots(c, RectF(0f, 0f, w, h), h / 26f, 0xFF3A0C20.toInt(), time) { _, y -> y }
            Art.glass(c, w / 2, h * (if (story) .66f else .76f), h * .50f, .72f, time)
            if (story) {
                button(c, next, "NEXT", "A", 3)
                button(c, skip, "SKIP", "Y", 8)
            }
        }
        if (isShown) postInvalidateDelayed(33)
    }

    /** Printed dots that swell under the finger, around a ring with four arrows. */
    private fun drawPad(c: Canvas, w: Float, h: Float, time: Float) {
        val cx = w / 2
        val cy = h * .40f
        val ring = h * .24f
        puckX += ((if (looking) fingerX else cx) - puckX) * .45f
        puckY += ((if (looking) fingerY else cy) - puckY) * .45f
        Art.dots(c, RectF(0f, 0f, w, h), h / 30f, 0xFF5A1230.toInt(), 0f) { x, y ->
            val far = hypot(x * w - puckX, y * h - puckY) / h
            (.18f + 1.1f * (1f - far / .42f).coerceIn(0f, 1f)).coerceAtMost(1.15f)
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = h * .012f
        paint.color = Art.PAPER
        c.drawCircle(cx, cy, ring, paint)
        paint.style = Paint.Style.FILL
        paint.color = Art.MINT
        val out = ring * 1.16f + ring * .04f * sin(time * 3f)
        val size = ring * .17f
        for (turn in 0..3) {
            c.save()
            c.rotate(turn * 90f, cx, cy)
            arrow.rewind()
            arrow.moveTo(cx - size, cy - out)
            arrow.lineTo(cx + size, cy - out)
            arrow.lineTo(cx, cy - out - size)
            arrow.close()
            c.drawPath(arrow, paint)
            c.restore()
        }
        // The knob follows the finger but stays inside the ring.
        val dx = puckX - cx
        val dy = puckY - cy
        val pull = min(1f, ring * .62f / max(1f, hypot(dx, dy)))
        val label = ring * .30f
        paint.color = Art.CRIMSON
        c.drawCircle(cx + dx * pull, cy + dy * pull, ring * .52f, paint)
        Art.centred(c, "LOOK", cx + dx * pull, cy + dy * pull, label)
        button(c, menu, "MENU", "", 5)
    }

    private val arrow = Path()

    private fun button(c: Canvas, r: RectF, label: String, key: String, seed: Int) {
        val on = pressed === r
        val shape = Art.strip(r, seed)
        paint.style = Paint.Style.FILL
        paint.color = if (on || r === next) Art.CRIMSON else Art.NIGHT
        c.drawPath(shape, paint)
        if (r !== next && !on) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = r.height() * .025f
            paint.color = Art.CRIMSON
            c.drawPath(shape, paint)
            paint.style = Paint.Style.FILL
        }
        val size = minOf(r.height() * .46f, r.width() * .19f)
        val text = Art.titleWidth(label, size)
        if (key.isEmpty()) {
            Art.centred(c, label, r.centerX(), r.centerY(), size)
            return
        }
        val badge = size * .42f
        val left = r.centerX() - (badge * 2 + size * .25f + text) / 2
        paint.color = Art.PAPER
        c.drawCircle(left + badge, r.centerY(), badge, paint)
        paint.color = Art.NIGHT
        paint.typeface = Art.heavy
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = badge * 1.3f
        c.drawText(key, left + badge, r.centerY() + badge * .46f, paint)
        Art.title(c, label, left + badge * 2 + size * .25f, r.centerY() + size * .36f, size, back = 0)
    }

    private companion object {
        /** Steps of the mouse per pixel of the finger. */
        const val LOOK = .8f
    }
}
