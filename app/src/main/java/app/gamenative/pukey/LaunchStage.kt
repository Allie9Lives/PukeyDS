package app.gamenative.pukey

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.delay

/** Blank stage under the loading screen. Goes back to the setup screen when a launch ends without a game. */
@Composable
fun LaunchStage(busy: Boolean, onAbandoned: () -> Unit) {
    fun leave() {
        FirstPicture.waiting.value = false
        onAbandoned()
    }
    BackHandler { leave() }
    LaunchedEffect(busy) {
        if (!busy) {
            delay(8_000)
            leave()
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black))
}
