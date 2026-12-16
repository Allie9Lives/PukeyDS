package app.gamenative.pukey

import android.content.Intent
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.gamenative.BuildConfig
import app.gamenative.PrefManager
import app.gamenative.R
import app.gamenative.enums.LoginResult
import app.gamenative.enums.LoginScreen
import app.gamenative.service.SteamService
import app.gamenative.service.download.SteamDownloadMode
import app.gamenative.ui.model.UserLoginViewModel
import app.gamenative.ui.screen.login.QrCodeImage
import app.gamenative.utils.CustomGameScanner
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

private val Night = Color(Art.NIGHT)
private val Panel = Color(0xFF1D141F)
private val Wine = Color(Art.CRIMSON)
private val Pink = Color(0xFFFF7DA0)
private val Mint = Color(Art.MINT)
private val Foam = Color(Art.PAPER)
private val Dim = Color(Art.SMOKE)

private enum class Page { START, STEAM }

/** The app's only screen of its own: pick where the game comes from, then play. */
class PukeyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.hideBars()
        // Some launchers stack a second setup screen on a running game instead of bringing the game back.
        if (!isTaskRoot) {
            finish()
            return
        }
        if (BuildConfig.DEBUG) {
            // am start ... --es wine_debug mfplat,quartz   (writes files/wine_logs/wine_debug.log)
            intent.getStringExtra("wine_debug").let {
                PrefManager.enableWineDebug = it != null
                if (it != null) PrefManager.wineDebugChannels = it
            }
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Wine, background = Night, surface = Panel, onSurface = Foam)) {
                Surface(Modifier.fillMaxSize(), color = Night, contentColor = Foam) { Setup() }
            }
        }
    }

    /** am start ... --es pretend no-access | no-game | signed-out | added   (debug builds: look at a screen without changing anything) */
    private val pretend get() = if (BuildConfig.DEBUG) intent.getStringExtra("pretend") else null

    @Composable
    private fun Setup() {
        val scope = rememberCoroutineScope()
        var page by remember { mutableStateOf(Page.START) }
        var folder by remember { mutableStateOf<File?>(null) }
        var added by remember { mutableStateOf(pretend == "added") }
        var access by remember { mutableStateOf(hasFileAccess()) }
        var message by remember { mutableStateOf<String?>(null) }
        var starting by remember { mutableStateOf(false) }
        val main = remember { FocusRequester() }

        fun adopt(found: File?) {
            if (found == null) {
                message = "The game isn't in that folder. Choose PUKEY_GODDESS_SHOT_TRICK."
            } else {
                PukeyGame.use(found)
                added = true
                folder = found
                message = null
                page = Page.START
            }
        }

        LifecycleResumeEffect(Unit) {
            access = hasFileAccess()
            starting = false
            if (!access) page = Page.START
            onPauseOrDispose { }
        }
        LaunchedEffect(access) {
            if (pretend != null && pretend != "added") return@LaunchedEffect
            folder = withContext(Dispatchers.IO) {
                PukeyGame.savedFolder()
                    ?: (PukeyGame.findInAppFolders(this@PukeyActivity) ?: if (access) PukeyGame.findOnDevice() else null)
                        ?.also(PukeyGame::use)?.also { added = true }
            }
        }

        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                scope.launch { adopt(withContext(Dispatchers.IO) { PukeyGame.pathOf(uri)?.let(PukeyGame::resolve) }) }
            }
        }

        fun play(target: File) {
            if (starting) return
            starting = true
            message = null
            scope.launch {
                try {
                    startActivity(withContext(Dispatchers.IO) { PukeyGame.prepare(this@PukeyActivity, target) })
                } catch (e: Exception) {
                    Timber.e(e, "Could not prepare the game")
                    message = "Couldn't start the game: ${e.message}"
                    starting = false
                }
            }
        }

        // Only once the game is there; a new random track each time the app is opened.
        val music = remember(folder) { folder?.let { GameMusic(it, greet = added) } }
        DisposableEffect(music) { onDispose { music?.close() } }
        LifecycleResumeEffect(music) {
            music?.play(true)
            onPauseOrDispose { music?.play(false) }
        }

        val time by clock()
        val frames by dance(folder, emotes = true)
        // The sound that goes with a newly added game comes with her first step.
        LaunchedEffect(music, frames != null) { if (frames != null) music?.begin() }
        Box(Modifier.fillMaxSize()) {
            Canvas(Modifier.fillMaxSize()) {
                drawIntoCanvas {
                    val c = it.nativeCanvas
                    val w = size.width
                    val h = size.height
                    Art.stage(c, w, h, time)
                    val dance = frames
                    if (dance != null) Art.dancer(c, dance, w, h * 1.02f, h * .96f, time)
                    else Art.glass(c, w * .77f, h * .84f, h * .62f, .7f, time)
                }
            }
            Column(
                Modifier.fillMaxHeight().fillMaxWidth(if (page == Page.STEAM) .50f else .47f).imePadding()
                    .verticalScroll(rememberScrollState()).padding(start = 40.dp, top = 24.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                when (page) {
                    Page.START -> {
                        Canvas(Modifier.fillMaxWidth().height(138.dp)) {
                            drawIntoCanvas {
                                val big = 84.dp.toPx()
                                Art.title(it.nativeCanvas, "PUKEY", 0f, 66.dp.toPx(), big)
                                Art.title(it.nativeCanvas, "DS", 0f, 134.dp.toPx(), big, front = Art.CRIMSON, back = Art.PAPER)
                            }
                        }
                        Spacer(Modifier.height(24.dp))
                        val current = folder
                        when {
                            current != null -> {
                                PrintButton(if (starting) "Starting" else "Play", first = true, focus = main) { play(current) }
                                Spacer(Modifier.height(12.dp))
                                PrintButton("Change game files", small = true) {
                                    PukeyGame.forget()
                                    folder = null
                                }
                            }
                            !access -> {
                                PrintButton("Allow file access", first = true, focus = main) {
                                    CustomGameScanner.requestManageExternalStoragePermission(this@PukeyActivity)
                                }
                                Spacer(Modifier.height(12.dp))
                                Line("Needed before you can add the game.", dim = true)
                            }
                            else -> {
                                PrintButton("Download from Steam", first = true, focus = main) {
                                    message = null
                                    page = Page.STEAM
                                }
                                Spacer(Modifier.height(12.dp))
                                PrintButton("Choose game folder") { picker.launch(null) }
                                Spacer(Modifier.height(12.dp))
                                Line("You need your own copy of the game.", dim = true)
                            }
                        }
                    }
                    Page.STEAM -> Steam(onReady = ::adopt, onBack = { page = Page.START })
                }
                message?.let {
                    Spacer(Modifier.height(14.dp))
                    Line(it, color = Pink)
                }
                if (page == Page.START) {
                    Spacer(Modifier.height(28.dp))
                    Line("Fan-made. Based on GameNative, GPL-3.0.", dim = true)
                }
            }
            if (page == Page.START) {
                // Nothing is below or straight left of it, so say where the controller goes from here.
                val way = Modifier.focusProperties {
                    down = main
                    left = main
                }
                Credit(Modifier.align(Alignment.TopEnd).padding(top = 22.dp, end = 26.dp).then(way)) {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Allie9Lives"))) }
                        .onFailure { message = "No browser to open github.com/Allie9Lives." }
                }
            }
        }
    }

    @Composable
    private fun Steam(onReady: (File?) -> Unit, onBack: () -> Unit) {
        BackHandler(onBack = onBack)
        val login: UserLoginViewModel = viewModel()
        val state by login.loginState.collectAsStateWithLifecycle()
        var connected by remember { mutableStateOf(false) }
        var signedIn by remember { mutableStateOf(false) }
        var owned by remember { mutableStateOf<Boolean?>(null) }
        var progress by remember { mutableStateOf<Float?>(null) }
        var problem by remember { mutableStateOf<String?>(null) }

        LaunchedEffect(Unit) {
            if (!SteamService.isConnected) startForegroundService(Intent(this@PukeyActivity, SteamService::class.java))
            while (true) {
                connected = SteamService.isConnected
                signedIn = SteamService.isLoggedIn && pretend != "signed-out"
                delay(500)
            }
        }
        LaunchedEffect(Unit) { login.snackEvents.collect { problem = it } }
        LaunchedEffect(signedIn) {
            if (!signedIn) return@LaunchedEffect
            problem = null
            // Licences arrive a moment after sign-in.
            repeat(40) {
                if (withContext(Dispatchers.IO) { SteamService.isAppInLibrary(PukeyGame.STEAM_APP_ID) }) {
                    owned = true
                    return@LaunchedEffect
                }
                delay(1_000)
            }
            owned = false
        }

        fun downloaded(): File? =
            if (!SteamService.isAppInstalled(PukeyGame.STEAM_APP_ID)) null
            else PukeyGame.resolve(File(SteamService.getAppDirPath(PukeyGame.STEAM_APP_ID)))

        fun download(info: app.gamenative.data.DownloadInfo) {
            info.addProgressListener { progress = it }
        }

        when {
            !connected -> Line("Connecting to Steam")
            signedIn && owned == null -> Line("Checking your library")
            signedIn && owned == false -> {
                Line("This account doesn't own the game.")
            }
            signedIn && progress != null -> {
                Line("Downloading ${(progress!! * 100).toInt()}%")
                Spacer(Modifier.height(16.dp))
                LinearProgressIndicator(progress = { progress ?: 0f }, modifier = Modifier.fillMaxWidth())
                LaunchedEffect(Unit) {
                    var idle = 0
                    while (true) {
                        val done = withContext(Dispatchers.IO) { downloaded() }
                        if (done != null) {
                            onReady(done)
                            break
                        }
                        idle = if (SteamService.getAppDownloadInfo(PukeyGame.STEAM_APP_ID)?.isActive() == true) 0 else idle + 1
                        if (idle > 3) {
                            problem = "The download stopped. Try again."
                            progress = null
                            break
                        }
                        delay(2_000)
                    }
                }
            }
            signedIn -> {
                val scope = rememberCoroutineScope()
                PrintButton("Download the game", first = true) {
                    scope.launch {
                        // Still there from an earlier download.
                        withContext(Dispatchers.IO) { downloaded() }?.let {
                            onReady(it)
                            return@launch
                        }
                        val info = withContext(Dispatchers.IO) {
                            repeat(20) {
                                if (SteamService.getAppInfoOf(PukeyGame.STEAM_APP_ID) != null) return@repeat
                                delay(500)
                            }
                            // An install skips what was downloaded before, even when those files are gone; an update fetches them.
                            SteamService.downloadApp(PukeyGame.STEAM_APP_ID, emptyList(), mode = SteamDownloadMode.INSTALL)
                                ?: SteamService.downloadApp(PukeyGame.STEAM_APP_ID, emptyList(), mode = SteamDownloadMode.UPDATE)
                        }
                        if (info == null) problem = "The download didn't start. Check your Wi-Fi."
                        else {
                            progress = info.getProgress()
                            download(info)
                        }
                    }
                }
            }
            state.loginScreen == LoginScreen.TWO_FACTOR -> {
                if (state.loginResult == LoginResult.DeviceConfirm) {
                    Line("Approve the sign-in in the Steam app.")
                } else {
                    Line(
                        when {
                            state.previousCodeIncorrect -> "Wrong code. Enter the new one."
                            state.loginResult == LoginResult.EmailAuth -> "Enter the code from your email."
                            else -> "Enter the code from the Steam app."
                        },
                    )
                    Spacer(Modifier.height(16.dp))
                    Entry("Code", state.twoFactorCode, login::setTwoFactorCode, last = true, onBack = onBack, onDone = login::submit)
                    Spacer(Modifier.height(16.dp))
                    PrintButton("Continue") { login.submit() }
                }
            }
            state.loginScreen == LoginScreen.QR -> {
                Line("Scan with the Steam app.")
                Spacer(Modifier.height(16.dp))
                val code = state.qrCode
                when {
                    state.isQrFailed -> PrintButton("New code", first = true) { login.onQrRetry() }
                    code == null -> Line("Getting a code", dim = true)
                    else -> Box(Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White).padding(12.dp)) {
                        QrCodeImage(content = code, size = 200.dp)
                    }
                }
                Spacer(Modifier.height(16.dp))
                PrintButton("Use a password", small = true) { login.onShowLoginScreen(LoginScreen.CREDENTIAL) }
            }
            state.isLoggingIn -> Line("Signing in")
            else -> {
                Line("Sign in to Steam")
                Spacer(Modifier.height(16.dp))
                PrintButton("Use a QR code", first = true) { login.onShowLoginScreen(LoginScreen.QR) }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Entry("Account name", state.username, login::setUsername, onBack = onBack)
                    Entry("Password", state.password, login::setPassword, secret = true, last = true, onBack = onBack, onDone = login::onCredentialLogin)
                }
                Spacer(Modifier.height(12.dp))
                PrintButton("Sign in", small = true) {
                    problem = null
                    login.onCredentialLogin()
                }
            }
        }
        problem?.let {
            Spacer(Modifier.height(16.dp))
            Line(it, color = Pink)
        }
        Spacer(Modifier.height(20.dp))
        PrintButton("Back", small = true) { onBack() }
    }

    private fun hasFileAccess(): Boolean =
        if (pretend == "no-access") {
            false
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            CustomGameScanner.hasStoragePermission(this, Environment.getExternalStorageDirectory().path)
        }
}

private val heavy = FontFamily(Art.heavy)

@Composable
private fun Line(text: String, dim: Boolean = false, color: Color = if (dim) Dim else Foam) = Text(
    text,
    color = color,
    fontSize = if (dim) 14.sp else 19.sp,
    lineHeight = if (dim) 19.sp else 25.sp,
    fontWeight = if (dim) FontWeight.Normal else FontWeight.Bold,
)

/** A torn paper strip. The one the controller is on is crimson with a mint edge. */
@Composable
fun PrintButton(
    label: String,
    first: Boolean = false,
    small: Boolean = false,
    focus: FocusRequester = remember { FocusRequester() },
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val touched by interaction.collectIsPressedAsState()
    // Out of touch mode, so the controller's first A press already activates this button.
    val input = LocalInputModeManager.current
    if (first) {
        LifecycleResumeEffect(Unit) {
            input.requestInputMode(InputMode.Keyboard)
            runCatching { focus.requestFocus() }
            onPauseOrDispose { }
        }
        // Right after a cold start Android can still hand the focus back.
        LaunchedEffect(Unit) {
            delay(400)
            input.requestInputMode(InputMode.Keyboard)
            runCatching { focus.requestFocus() }
        }
    }
    val on = focused || touched
    val slide by animateFloatAsState(if (on) 1f else 0f, spring(dampingRatio = .5f, stiffness = 700f), label = "slide")
    Text(
        label.uppercase(),
        Modifier
            .focusRequester(focus)
            .offset(x = (10 * slide).dp)
            .drawBehind {
                val shape = Art.strip(RectF(0f, 0f, size.width, size.height), label.length).asComposePath()
                if (on) translate(-5.dp.toPx() * slide, 5.dp.toPx() * slide) { drawPath(shape, Mint) }
                drawPath(shape, if (on) Wine else Panel)
                if (!on) drawPath(shape, Color(0xFF5A4658), style = Stroke(1.5.dp.toPx()))
            }
            .clickable(interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (small) 20.dp else 28.dp, vertical = if (small) 7.dp else 11.dp),
        color = Foam,
        maxLines = 1,
        style = TextStyle(
            fontFamily = heavy,
            fontSize = if (small) 17.sp else 27.sp,
            letterSpacing = .3.sp,
            textGeometricTransform = TextGeometricTransform(skewX = -.16f),
        ),
    )
}

/** Who made this. Opens their GitHub page. */
@Composable
private fun Credit(modifier: Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val touched by interaction.collectIsPressedAsState()
    val on = focused || touched
    Row(
        modifier
            .drawBehind {
                val shape = Art.strip(RectF(0f, 0f, size.width, size.height), 4).asComposePath()
                if (on) translate(-4.dp.toPx(), 4.dp.toPx()) { drawPath(shape, Mint) }
                drawPath(shape, Night)
            }
            .clickable(interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(start = 18.dp, end = 24.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painterResource(R.drawable.allie), contentDescription = null,
            modifier = Modifier.size(46.dp).clip(CircleShape).border(2.dp, if (on) Mint else Wine, CircleShape),
        )
        Column {
            Text("Allie Stark", color = Foam, fontSize = 18.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold)
            Text("GitHub: Allie9Lives", color = if (on) Mint else Dim, fontSize = 14.sp, lineHeight = 17.sp)
        }
    }
}

@Composable
private fun Entry(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    secret: Boolean = false,
    last: Boolean = false,
    onBack: () -> Unit,
    onDone: () -> Unit = {},
) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val touch = remember { MutableInteractionSource() }
    var typing by remember { mutableStateOf(false) }
    LaunchedEffect(touch) { touch.interactions.collect { if (it is PressInteraction.Press) typing = true } }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        interactionSource = touch,
        // The keyboard and the text field both keep the controller for themselves, so it is read before they see it:
        // up and down leave the field, A brings the keyboard and B puts it away.
        modifier = Modifier.width(190.dp).onPreInterceptKeyBeforeSoftKeyboard {
            val act: () -> Unit = when (it.key) {
                Key.DirectionUp -> ({ focus.moveFocus(FocusDirection.Up) })
                Key.DirectionDown -> ({ focus.moveFocus(FocusDirection.Down) })
                Key.DirectionLeft -> if (typing) return@onPreInterceptKeyBeforeSoftKeyboard false else ({ focus.moveFocus(FocusDirection.Left) })
                Key.DirectionRight -> if (typing) return@onPreInterceptKeyBeforeSoftKeyboard false else ({ focus.moveFocus(FocusDirection.Right) })
                Key.ButtonA, Key.DirectionCenter -> ({
                    typing = true
                    keyboard?.show()
                })
                Key.ButtonB, Key.Back -> ({
                    if (typing) keyboard?.hide() else onBack()
                    typing = false
                })
                else -> return@onPreInterceptKeyBeforeSoftKeyboard false
            }
            if (it.type == KeyEventType.KeyDown) act()
            true
        }.onFocusChanged { if (!it.isFocused) typing = false },
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text,
            imeAction = if (last) ImeAction.Done else ImeAction.Next,
            showKeyboardOnFocus = false,
        ),
        keyboardActions = KeyboardActions(
            onNext = {
                focus.moveFocus(FocusDirection.Next)
                keyboard?.show()
            },
            onDone = { onDone() },
        ),
    )
}
