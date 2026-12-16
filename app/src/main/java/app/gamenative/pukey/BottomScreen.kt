package app.gamenative.pukey

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.app.Presentation
import android.content.Context
import android.content.ContextWrapper
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import com.winlator.xserver.Pointer
import com.winlator.xserver.XKeycode
import com.winlator.xserver.XServer
import timber.log.Timber

internal fun Window.hideBars() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
    decorView.post {
        insetsController?.run {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsets.Type.systemBars())
        }
    }
}

/** Keeps the live, touchable picture on the second screen while the game is in front. */
class BottomScreen(context: Context, private val xServer: XServer, private val cover: TitleCover) : DisplayManager.DisplayListener {
    private val activity = generateSequence(context) { (it as? ContextWrapper)?.baseContext }.firstNotNullOf { it as? Activity }
    private val displays = activity.getSystemService(DisplayManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var shown: BottomWindow? = null
    private var visible = true

    private val lifecycle = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(a: Activity) = change(a, true)
        override fun onActivityStopped(a: Activity) = change(a, false)
        override fun onActivityCreated(a: Activity, state: Bundle?) = Unit
        override fun onActivityResumed(a: Activity) {
            if (a === activity) a.window.hideBars()
        }

        override fun onActivityPaused(a: Activity) = Unit
        override fun onActivitySaveInstanceState(a: Activity, state: Bundle) = Unit
        override fun onActivityDestroyed(a: Activity) = Unit

        private fun change(a: Activity, now: Boolean) {
            if (a !== activity) return
            visible = now
            update()
        }
    }

    fun start() {
        displays.registerDisplayListener(this, main)
        activity.application.registerActivityLifecycleCallbacks(lifecycle)
        current = this
        update()
    }

    fun stop() {
        if (current === this) current = null
        displays.unregisterDisplayListener(this)
        activity.application.unregisterActivityLifecycleCallbacks(lifecycle)
        visible = false
        update()
    }

    override fun onDisplayAdded(id: Int) = update()
    override fun onDisplayRemoved(id: Int) = update()
    override fun onDisplayChanged(id: Int) = update()

    private fun update() {
        val here = activity.display?.displayId
        val target = if (visible) {
            displays.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
                .firstOrNull { it.displayId != here && it.name != "HiddenDisplay" }
        } else {
            null
        }
        if (shown != null && shown?.display?.displayId == target?.displayId && shown?.isShowing == true) return
        shown?.dismiss()
        cover.show(false)
        if (target != null) Backstage.show(activity, target.displayId) else Backstage.hide(activity)
        shown = target?.let { BottomWindow(activity, it, xServer, cover) }
        try {
            shown?.show()
        } catch (e: WindowManager.InvalidDisplayException) {
            Timber.w(e, "The second screen went away")
            shown = null
        }
    }

    companion object {
        private var current: BottomScreen? = null

        /** Scenes: A always goes on and Y skips. The game itself mixes the two up once the stick was moved. */
        @JvmStatic
        fun onKey(event: KeyEvent): Boolean = current?.shown?.onKey(event) == true
    }
}

private class BottomWindow(context: Context, display: Display, private val xServer: XServer, private val cover: TitleCover) :
    Presentation(context, display), SurfaceHolder.Callback {

    private val handler = Handler(Looper.getMainLooper())
    private val probe = ByteArray(BottomPicture.PROBE_WIDTH * BottomPicture.PROBE_HEIGHT * 4)
    private var layout = BottomLayout.SCENE
    private var candidate = BottomLayout.SCENE
    private var candidateSince = 0L
    private var forcePicture = false
    private lateinit var scene: SceneView
    private var width = 0
    private var height = 0
    private var touching = false
    private var lastTouch = 0L
    private var hover = HOVER_MS

    /** Counts touches and controller buttons, so a repeated press is dropped once the player does something else. */
    private var inputs = 0
    private var touched: Pair<Float, Float>? = null

    private val watch = object : Runnable {
        override fun run() {
            if (BottomPicture.nativeProbe(probe)) {
                FirstPicture.look(probe)
                val now = BottomLayout.of(probe)
                val time = SystemClock.uptimeMillis()
                if (now != candidate) {
                    candidate = now
                    candidateSince = time
                    // The cover goes at once, or it would hang over whatever comes next.
                    if (now != BottomLayout.TITLE) cover.show(false)
                    else if (layout == BottomLayout.TITLE) cover.show(true)
                } else if (now != layout && !touching && time - candidateSince >= layout.settle(now)) {
                    layout = now
                    forcePicture = false
                    Timber.i("Bottom screen: %s", now)
                    place()
                    cover.show(now == BottomLayout.TITLE)
                }
            }
            handler.postDelayed(this, if (layout == BottomLayout.TITLE) 33 else 100)
        }
    }

    private val press = Runnable { xServer.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT) }
    private val release = Runnable {
        xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_LEFT)
        touching = false
        handler.postDelayed(tuckAway, 400)
    }

    /** Leaves the mouse pointer just below the picture, so a touch doesn't leave an arrow on the top screen. */
    private val tuckAway = Runnable {
        // While walking, moving the pointer turns the head.
        if (layout != BottomLayout.WALK) xServer.injectPointerMove(xServer.screenInfo.width / 2, xServer.screenInfo.height - 1)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // The controller must keep talking to the game, so this window never takes focus.
        window?.addFlags(
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        )
        window?.setBackgroundDrawableResource(android.R.color.black)
        val view = SurfaceView(context)
        view.holder.addCallback(this)
        view.setOnTouchListener { _, e -> touch(e) }
        scene = SceneView(
            context,
            onLook = { dx, dy -> xServer.injectPointerMoveDelta(dx, dy) },
            onMenu = {
                xServer.injectKeyPress(XKeycode.KEY_ESC)
                handler.postDelayed({ xServer.injectKeyRelease(XKeycode.KEY_ESC) }, HOLD_MS)
            },
            onNext = { BottomLayout.NOWHERE.let { (x, y) -> click(x, y) } },
            onSkip = { skip(2) },
            onPicture = {
                forcePicture = true
                place()
            },
        )
        setContentView(
            FrameLayout(context).apply {
                addView(view)
                addView(scene)
            },
        )
        place()
        @Suppress("DEPRECATION")
        view.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        window?.hideBars()
    }

    fun onKey(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN) inputs++
        val (x, y) = when (e.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> layout.next
            KeyEvent.KEYCODE_BUTTON_Y -> {
                if (layout.skip == null) return false
                if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) skip(2)
                return true
            }
            else -> null
        } ?: return false
        if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) click(x, y)
        return true
    }

    /**
     * How long the pointer rests before the press. After the controller the game first has to switch over to the
     * mouse, and it drops a press that comes too early, so the first touch gets a second small move and more time.
     */
    private fun hover(): Long {
        val now = SystemClock.uptimeMillis()
        val fresh = now - lastTouch > 1_000
        lastTouch = now
        if (!fresh) return HOVER_MS
        handler.postDelayed({ xServer.injectPointerMoveDelta(2, 0) }, 80)
        return 180
    }

    /** The game uses the first click to finish a line that is still being written, so this looks again. */
    private fun skip(retries: Int) {
        val (x, y) = layout.skip ?: return
        click(x, y)
        if (retries > 0) handler.postDelayed({ if (layout.skip != null && candidate == layout) skip(retries - 1) }, 900)
    }

    /** See [BottomLayout.leaves]. */
    private fun pressAgain(at: Pair<Float, Float>, on: BottomLayout, input: Int, retries: Int) {
        handler.postDelayed({
            val still = { input == inputs && layout == on && candidate == on }
            if (still() && !touching) {
                click(at.first, at.second, still)
                if (retries > 1) pressAgain(at, on, input, retries - 1)
            }
        }, 1_000)
    }

    /** A whole click at a place in the game's picture (0..1). */
    private fun click(x: Float, y: Float, still: () -> Boolean = { true }) {
        if (touching) return
        touching = true
        handler.removeCallbacks(tuckAway)
        movePointer(x, y, true)
        val hover = hover()
        handler.postDelayed({ if (still()) press.run() }, hover)
        handler.postDelayed(release, hover + HOLD_MS)
    }

    private fun movePointer(x: Float, y: Float, fresh: Boolean) {
        // Moves are sent as distances, and the game puts the pointer somewhere else by itself when the
        // controller is used. Going to the corner first makes the distance right again.
        if (fresh) xServer.injectPointerMoveDelta(-4000, -4000)
        xServer.injectPointerMove((x * xServer.screenInfo.width).toInt(), (y * xServer.screenInfo.height).toInt())
    }

    private fun touch(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (touching || !point(e)) return true
                touching = true
                inputs++
                touched = drawn.gamePoint(e.x, e.y, width, height)
                handler.removeCallbacks(tuckAway)
                // The game runs at 30 frames a second and has to see the pointer arrive before the press.
                hover = hover()
                handler.postDelayed(press, hover)
            }
            MotionEvent.ACTION_MOVE -> if (touching) point(e)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (touching) {
                handler.removeCallbacks(release)
                handler.postDelayed(release, hover + HOLD_MS)
                val at = touched
                if (at != null && e.actionMasked == MotionEvent.ACTION_UP && layout.leaves(at)) pressAgain(at, layout, inputs, 2)
            }
        }
        return true
    }

    private fun point(e: MotionEvent): Boolean {
        val (x, y) = drawn.gamePoint(e.x, e.y, width, height) ?: return false
        movePointer(x, y, e.actionMasked == MotionEvent.ACTION_DOWN)
        return true
    }

    private val drawn get() = if (layout.isScene && forcePicture) BottomLayout.PICTURE else layout

    private fun place() {
        scene.mode = when {
            drawn == BottomLayout.WALK -> SceneView.Mode.WALK
            drawn.skip != null -> SceneView.Mode.STORY
            else -> SceneView.Mode.PLAIN
        }
        scene.visibility = if (drawn.isScene) View.VISIBLE else View.GONE
        if (width > 0) BottomPicture.nativeSetPieces(drawn.place(width, height))
    }

    override fun surfaceCreated(holder: SurfaceHolder) = Unit

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
        width = w
        height = h
        place()
        BottomPicture.nativeSetSurface(holder.surface)
        handler.removeCallbacks(watch)
        handler.post(watch)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        handler.removeCallbacks(watch)
        handler.removeCallbacks(press)
        if (touching) {
            handler.removeCallbacks(release)
            release.run()
        }
        BottomPicture.nativeSetSurface(null)
    }

    private companion object {
        const val HOVER_MS = 70L
        // The game drops some presses that last only two of its frames.
        const val HOLD_MS = 160L
    }
}
