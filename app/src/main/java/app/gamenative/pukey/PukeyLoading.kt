package app.gamenative.pukey

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamenative.utils.LaunchSkip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.random.Random

/** Seconds since this first appeared. */
@Composable
fun clock(): State<Float> {
    val time = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val start = withFrameMillis { it }
        // Steps with the dance: drawing the same picture again for every refresh only makes heat.
        while (true) withFrameMillis { time.floatValue = ((it - start) * GameClips.DANCE_FPS / 1000).toFloat() / GameClips.DANCE_FPS }
    }
    return time
}

/** What she is doing: [frames] from the player's own copy, beginning when they are first drawn. */
class Act(val frames: List<Bitmap>, val size: Float) {
    private var start = -1f
    fun at(time: Float): Float {
        if (start < 0f) start = time
        return time - start
    }
}

/** Her dance, or null while it loads or when there is no copy. With [emotes], now and then something else between. */
@Composable
fun dance(game: File?, emotes: Boolean = false): State<Act?> {
    val context = LocalContext.current.applicationContext
    return produceState<Act?>(null, game) {
        value = null
        if (game == null) return@produceState
        suspend fun load(e: GameClips.Emote) = withContext(Dispatchers.IO) { GameClips.emote(context, game, e) }
        val dance = load(GameClips.DANCE) ?: return@produceState
        value = Act(dance, 1f)
        var last: GameClips.Emote? = null
        while (emotes) {
            delay(Random.nextLong(5_000, 9_000))
            withFrameMillis { } // waits here while the screen is not shown
            val next = GameClips.EMOTES.filter { it !== last }.random()
            last = next
            val frames = load(next) ?: continue
            val all = List(next.times) { frames }.flatten() + List(next.hold) { frames.last() }
            value = Act(all, next.size)
            delay(all.size * 1000L / GameClips.DANCE_FPS)
            value = Act(dance, 1f)
        }
    }
}

/** True from Play until the game's first picture, which comes some seconds after the launch itself is done. */
object FirstPicture {
    val waiting = MutableStateFlow(false)

    fun look(probe: ByteArray) {
        if (waiting.value && probe.indices.step(64).count { it % 4 != 3 && probe[it].toInt() and 0xFF > 60 } > 10) waiting.value = false
    }
}

/**
 * The whole wait between pressing Play and the game's first picture: a glass that fills up.
 * [early] is the progress of what has to be fetched before the launch, [progress] that of the launch.
 */
@Composable
fun PukeyLoading(visible: Boolean, early: Float, progress: Float, onAbort: () -> Unit) {
    val waiting by FirstPicture.waiting.collectAsStateWithLifecycle()
    var launched by remember { mutableStateOf(false) }
    if (!waiting && !visible) launched = false
    val level = when {
        visible -> .35f + .65f * progress.coerceIn(0f, 1f)
        launched -> 1f
        else -> .35f * early.coerceIn(0f, 1f)
    }
    LaunchedEffect(visible) {
        if (visible) {
            launched = true
        } else if (launched) {
            // Without a second screen nobody looks for the picture, so don't wait for ever.
            delay(12_000)
            FirstPicture.waiting.value = false
        }
    }
    Loading(visible || waiting, level, if (!visible) null else ({
        FirstPicture.waiting.value = false
        onAbort()
    }))
}

@Composable
private fun Loading(visible: Boolean, progress: Float, onAbort: (() -> Unit)?) {
    AnimatedVisibility(visible, enter = fadeIn(tween(1)), exit = fadeOut(tween(350))) {
        BackHandler(onAbort != null) { onAbort?.invoke() }
        val time by clock()
        val frames by dance(remember { PukeyGame.savedFolder() })
        val level by animateFloatAsState(progress.coerceIn(0f, 1f), tween(700), label = "level")
        val skip = LaunchSkip.action.collectAsStateWithLifecycle().value
        Box(Modifier.fillMaxSize()) {
            Canvas(Modifier.fillMaxSize()) {
                drawIntoCanvas {
                    val c = it.nativeCanvas
                    val w = size.width
                    val h = size.height
                    Art.stage(c, w, h, time)
                    frames?.let { f -> Art.dancer(c, f, w, h * 1.02f, h * .96f, time) }
                    Art.glass(c, w * .25f, h * .64f, h * .42f, .06f + .94f * level, time)
                    val label = h * .10f
                    val half = Art.titleWidth("LOADING", label) / 2
                    Art.title(c, "LOADING", w * .25f - half, h * .82f, label)
                    Art.title(c, ".".repeat((time * 2).toInt() % 4), w * .25f + half + label * .1f, h * .82f, label)
                }
            }
            if (skip != null) {
                Box(Modifier.align(Alignment.BottomStart).padding(32.dp)) { PrintButton("Skip", small = true) { skip() } }
            }
        }
    }
}
