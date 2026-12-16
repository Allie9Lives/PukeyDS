package app.gamenative.pukey

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import kotlin.math.min

/** Lies over the game on the top screen and hides the title menu while the bottom screen has its buttons. */
@SuppressLint("ViewConstructor")
class TitleCover(context: Context) : View(context) {
    private var pieces: List<Bitmap>? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    init {
        alpha = 0f
        isClickable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        PukeyGame.savedFolder()?.let { game ->
            Thread {
                val made = GameClips.titleBackground(context.applicationContext, game, AREAS)
                post {
                    pieces = made
                    invalidate()
                }
            }.start()
        }
    }

    fun show(on: Boolean) {
        animate().cancel()
        if (on) animate().alpha(1f).setDuration(120).start() else alpha = 0f
    }

    override fun onDraw(canvas: Canvas) {
        val made = pieces ?: return
        val s = min(width / 1280f, height / 720f)
        val left = (width - 1280 * s) / 2
        val top = (height - 720 * s) / 2
        AREAS.forEachIndexed { i, r ->
            canvas.drawBitmap(made[i], null, RectF(left + r.left * s, top + r.top * s, left + r.right * s, top + r.bottom * s), paint)
        }
    }

    private companion object {
        /** Main menu, links on the left, Delete Save Data. In the game's 1280x720 picture. */
        val AREAS = listOf(Rect(486, 389, 794, 623), Rect(92, 296, 312, 623), Rect(926, 97, 1188, 200))
    }
}
