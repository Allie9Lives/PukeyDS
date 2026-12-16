package app.gamenative.pukey

import app.gamenative.BuildConfig
import timber.log.Timber
import java.io.File

/**
 * GameNative's builds of Xwayland, xkbcomp and Wine have GameNative's own data folder compiled in.
 * Those open-source programs run from this app's folder instead, so the folder name is replaced when
 * they are installed. Extra slashes keep the text the same length, and paths ignore them.
 */
object Relocate {
    private const val FROM = "/app.gamenative/"
    private val to = "/" + BuildConfig.APPLICATION_ID + "/".repeat(FROM.length - 1 - BuildConfig.APPLICATION_ID.length)

    fun displayServer(gamescopeDir: File) {
        patch(File(gamescopeDir, "bin/Xwayland"))
        patch(File(gamescopeDir, "bin/xkbcomp"))
    }

    fun wine(filesDir: File) {
        File(filesDir, "imagefs_shared/proton").listFiles().orEmpty().forEach { proton ->
            patch(File(proton, "lib/wine/aarch64-unix/ntdll.so"))
            patch(File(proton, "lib/wine/aarch64-unix/lsteamclient.so"))
        }
    }

    private fun patch(file: File) {
        if (!file.isFile) return
        val bytes = file.readBytes()
        val count = replace(bytes, FROM.toByteArray(), to.toByteArray())
        if (count == 0) return
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeBytes(bytes)
        if (file.canExecute()) temp.setExecutable(true, false)
        check(temp.renameTo(file)) { "Could not update ${file.name}" }
        Timber.i("Relocated $count paths in ${file.name}")
    }

    internal fun replace(bytes: ByteArray, from: ByteArray, to: ByteArray): Int {
        require(from.size == to.size) { "Replacement must keep the length" }
        var count = 0
        var i = 0
        while (i <= bytes.size - from.size) {
            if (bytes[i] == from[0] && from.indices.all { bytes[i + it] == from[it] }) {
                to.copyInto(bytes, i)
                i += from.size
                count++
            } else {
                i++
            }
        }
        return count
    }
}
