package app.gamenative.pukey

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import app.gamenative.MainActivity
import app.gamenative.PrefManager
import app.gamenative.data.GameSource
import app.gamenative.utils.ContainerUtils
import app.gamenative.utils.CustomGameScanner
import com.winlator.container.Container
import com.winlator.core.GPUInformation
import com.winlator.core.KeyValueSet
import timber.log.Timber
import java.io.File

/** Everything the app knows about the one game it runs. The game itself is never part of the app. */
object PukeyGame {
    const val STEAM_APP_ID = 4150720
    const val EXE = "PUKEY_GODDESS_SHOT_TRICK/Binaries/Win64/PUKEY_GODDESS_SHOT_TRICK-Win64-Shipping.exe"
    private const val PAKS = "PUKEY_GODDESS_SHOT_TRICK/Content/Paks"
    private const val FOLDER = "PUKEY_GODDESS_SHOT_TRICK"

    /** Bump when [configure] changes, so existing installs pick the new settings up. */
    private const val CONFIG_VERSION = 3

    /** Of 10; the game's own value is 3. */
    private const val LOOK_SPEED = 6

    private const val PROTON = "proton-11.0-2-arm64ec-9"
    private const val TURNIP = "Turnip v26.2.0 R4"

    /** DXVK 3.1.1 with our keyed-mutex patch; stock builds show the game's videos as solid green. */
    private const val DXVK = "3.1.1-pukey"

    /** The folder the user already chose, if the game is still there. */
    fun savedFolder(): File? = PrefManager.customGameManualFolders.map(::File).firstOrNull(::isGame)

    fun isGame(folder: File): Boolean =
        File(folder, EXE).isFile && File(folder, PAKS).list().orEmpty().any { it.endsWith(".pak", true) || it.endsWith(".ucas", true) }

    /** Accepts the game folder itself, its parent, or any folder inside it. */
    fun resolve(picked: File): File? =
        generateSequence(picked) { it.parentFile }.take(5).firstOrNull(::isGame)
            ?: picked.listFiles { f -> f.isDirectory }?.firstOrNull(::isGame)

    /** The app's own folders (Android/data/app.pukeyds/files), which it can read without any permission. */
    fun findInAppFolders(context: Context): File? =
        context.getExternalFilesDirs(null).filterNotNull().firstNotNullOfOrNull(::resolve)

    /** Looks in the places people usually copy games to, on internal storage and SD cards. */
    fun findOnDevice(): File? {
        val volumes = listOf(Environment.getExternalStorageDirectory()) +
            File("/storage").listFiles().orEmpty().filter { it.name.matches(Regex("[0-9A-F]{4}-[0-9A-F]{4}")) }
        for (volume in volumes) {
            resolve(File(volume, FOLDER))?.let { return it }
            for (dir in volume.listFiles { f -> f.isDirectory && f.name != "Android" }.orEmpty()) {
                resolve(dir)?.let { return it }
            }
        }
        return null
    }

    /** Turns a folder from Android's picker into a real path, which Windows programs need. */
    fun pathOf(tree: Uri): File? {
        if (tree.authority != "com.android.externalstorage.documents") return null
        val id = DocumentsContract.getTreeDocumentId(tree)
        val volume = id.substringBefore(':')
        val root = if (volume == "primary") Environment.getExternalStorageDirectory() else File("/storage/$volume")
        return File(root, id.substringAfter(':', ""))
    }

    fun use(folder: File) {
        PrefManager.customGameManualFolders = setOf(folder.absolutePath)
        CustomGameScanner.invalidateCache()
    }

    fun forget() {
        PrefManager.customGameManualFolders = emptySet()
        CustomGameScanner.invalidateCache()
    }

    /** Creates or updates the Windows environment for [folder] and returns the intent that starts it. */
    fun prepare(context: Context, folder: File): Intent {
        // Set by MainActivity in upstream; needed before the first container exists.
        ContainerUtils.setContainerDefaults(context.applicationContext)
        PrefManager.verboseBootProgress = true // fills the glass on the loading screen
        val item = checkNotNull(CustomGameScanner.createLibraryItemFromFolder(folder.absolutePath)) { "Game folder is gone" }
        configure(context, item.appId)
        tune(context, item.appId)
        FirstPicture.waiting.value = true
        return Intent(context, MainActivity::class.java)
            .setAction("app.gamenative.LAUNCH_GAME")
            .putExtra("app_id", ContainerUtils.extractGameIdFromContainerId(item.appId))
            .putExtra("game_source", GameSource.CUSTOM_GAME.name)
    }

    /**
     * Draws the 3D bar at 75 % of its size and scales it up; menus, text and videos stay sharp. It is behind almost
     * every screen, so this saves about a fifth of the graphics chip's work, and the fan with it.
     * The game removes the file again after reading it, so it is written before every start.
     */
    private fun tune(context: Context, appId: String) {
        val home = ContainerUtils.getOrCreateContainer(context, appId).rootDir ?: return
        val config = File(home, ".wine/drive_c/users/xuser/AppData/Local/PUKEY_GODDESS_SHOT_TRICK/Saved/Config/Windows")
        // Not there before the very first start; that one runs at full size.
        if (!config.isDirectory) return
        runCatching { File(config, "Engine.ini").writeText("[SystemSettings]\r\nr.ScreenPercentage=75\r\n") }
            .onFailure { Timber.w(it, "Could not set the size of the 3D room") }
        quickenLook(config)
    }

    /**
     * The game starts with a right stick that turns very slowly. This raises it once, and only if it still has the
     * game's own value, so whatever the player picks in the settings afterwards stays.
     */
    private fun quickenLook(config: File) {
        val done = File(config, "pukeyds-look")
        val settings = File(config, "GameUserSettings.ini")
        if (done.exists() || !settings.isFile) return
        runCatching {
            val text = settings.readText()
            settings.writeText(text.replace(Regex("(?m)^LookSensitivityGamepad=3(\\.0+)?(?=\\r?$)"), "LookSensitivityGamepad=$LOOK_SPEED"))
            done.createNewFile()
        }.onFailure { Timber.w(it, "Could not set the stick's speed") }
    }

    private fun configure(context: Context, appId: String) {
        val container = ContainerUtils.getOrCreateContainer(context, appId)
        if (container.getExtra("pukeyConfig") == CONFIG_VERSION.toString()) return
        val data = ContainerUtils.toContainerData(container)
        val driver = KeyValueSet(data.graphicsDriverConfig.ifEmpty { Container.DEFAULT_GRAPHICSDRIVERCONFIG })
        if (GPUInformation.isTurnipCapable(context)) driver.put("version", TURNIP)
        val dxvk = KeyValueSet(data.dxwrapperConfig.ifEmpty { Container.DEFAULT_DXWRAPPERCONFIG })
        dxvk.put("version", DXVK)
        ContainerUtils.applyToContainer(
            context,
            container,
            data.copy(
                screenSize = "1280x720",
                containerVariant = Container.BIONIC,
                wineVersion = PROTON,
                graphicsDriver = "Wrapper",
                graphicsDriverConfig = driver.toString(),
                displayServer = Container.DISPLAY_SERVER_GAMESCOPE,
                dxwrapper = "dxvk",
                dxwrapperConfig = dxvk.toString(),
                executablePath = EXE,
                // Wine's own versions: Microsoft's are not ours to pass on.
                wincomponents = data.wincomponents.replace("=1", "=0"),
                execArgs = "-d3d11",
                useLegacyDRM = true,
                suspendPolicy = Container.SUSPEND_POLICY_AUTO,
            ),
        )
        container.putExtra("pukeyConfig", CONFIG_VERSION.toString())
        container.saveData()
    }
}
