package app.gamenative.pukey

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException
import android.view.WindowManager
import timber.log.Timber
import java.lang.ref.WeakReference

/**
 * An empty page behind the bottom picture. Without it the launcher's own page on the second screen stays
 * awake and keeps animating out of sight, which costs more than half a processor core.
 *
 * It has a process to itself: Android keeps only one page per process running, so here it would pause the game.
 */
class Backstage : Activity() {
    private var closer: BroadcastReceiver? = null
    private var game: IBinder? = null

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.hideBars()
        closer = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = close()
        }.also {
            val filter = IntentFilter(CLOSE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) registerReceiver(it, filter, RECEIVER_NOT_EXPORTED)
            else registerReceiver(it, filter)
        }
        game = intent.extras?.getBinder(GAME)
        if (!stillWanted()) close()
    }

    /** The controller belongs to the game: whenever this page gets it, it goes straight back. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) ask(TAKE_FOCUS)
    }

    /** Asks the game's process, and arranges to go away together with it. */
    private fun stillWanted(): Boolean = try {
        game?.linkToDeath({ runOnUiThread { close() } }, 0)
        ask(STILL_WANTED)
    } catch (e: RemoteException) {
        false
    }

    private fun ask(what: Int): Boolean {
        val question = Parcel.obtain()
        val answer = Parcel.obtain()
        return try {
            game?.transact(what, question, answer, 0) == true && answer.readInt() == 1
        } catch (e: RemoteException) {
            false
        } finally {
            question.recycle()
            answer.recycle()
        }
    }

    private fun close() = finishAndRemoveTask()

    override fun onDestroy() {
        closer?.let(::unregisterReceiver)
        super.onDestroy()
    }

    /** Lives in the game's process. */
    private object Game : Binder() {
        @Volatile
        var wanted = false
        var activity = WeakReference<Activity>(null)

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != STILL_WANTED && code != TAKE_FOCUS) return super.onTransact(code, data, reply, flags)
            if (code == TAKE_FOCUS && wanted) {
                activity.get()?.run {
                    Timber.i("Taking the controller back")
                    startActivity(
                        Intent(this, javaClass).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION),
                        ActivityOptions.makeBasic().setLaunchDisplayId(display?.displayId ?: 0).toBundle(),
                    )
                }
            }
            reply?.writeInt(if (wanted) 1 else 0)
            return true
        }
    }

    companion object {
        private const val GAME = "game"
        private const val STILL_WANTED = IBinder.FIRST_CALL_TRANSACTION
        private const val TAKE_FOCUS = IBinder.FIRST_CALL_TRANSACTION + 1
        private const val CLOSE = "app.pukeyds.CLOSE_BACKSTAGE"

        /** True in the page's own process, where nothing else of the app should start. */
        fun owns(process: String) = process.endsWith(":backstage")

        fun show(activity: Activity, display: Int) {
            if (Game.wanted) return
            Game.wanted = true
            Game.activity = WeakReference(activity)
            try {
                activity.startActivity(
                    Intent(activity, Backstage::class.java)
                        .putExtras(Bundle().apply { putBinder(GAME, Game) })
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
                    ActivityOptions.makeBasic().setLaunchDisplayId(display).toBundle(),
                )
            } catch (e: RuntimeException) {
                // Some devices don't allow pages on their second screen; the picture works without one.
                Timber.w(e, "No page behind the bottom picture")
            }
        }

        fun hide(context: Context) {
            if (!Game.wanted) return
            Game.wanted = false
            context.sendBroadcast(Intent(CLOSE).setPackage(context.packageName))
        }
    }
}
