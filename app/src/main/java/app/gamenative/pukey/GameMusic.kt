package app.gamenative.pukey

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import timber.log.Timber
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Plays the game's own music on the setup screen, read straight from the player's copy: a random track each
 * time the app is opened, then another one. With [greet], a jingle first, as soon as [begin] says so. Stays silent when the files look different from what is expected.
 */
class GameMusic(private val game: File, greet: Boolean = false) {
    private val lock = Object()
    private var playing = false
    private var closed = false
    private val begun = CountDownLatch(1)

    init {
        thread(name = "GameMusic", isDaemon = true) {
            try {
                val shelf = Shelf(game)
                if (greet) {
                    begun.await(10, TimeUnit.SECONDS)
                    try {
                        play(GREETING, shelf.read("$GREETING.uasset"), shelf.read("$GREETING.ubulk"), LOUD)
                    } catch (e: Exception) {
                        Timber.i("Can't play %s: %s", GREETING, e.message)
                    }
                }
                // Some tracks may use packing that Kraken doesn't cover; those are passed over.
                for (name in generateSequence { shelf.tracks.shuffled() }.flatten()) {
                    if (closed) break
                    try {
                        play(name, shelf.read("$name.uasset"), shelf.read("$name.ubulk"))
                    } catch (e: java.io.IOException) {
                        Timber.i("Can't play %s: %s", name, e.message)
                        Thread.sleep(50)
                    }
                }
            } catch (e: Exception) {
                Timber.w(e, "No music from the game")
            }
        }
    }

    fun begin() = begun.countDown()

    fun play(on: Boolean) = synchronized(lock) {
        playing = on
        lock.notifyAll()
    }

    fun close() = synchronized(lock) {
        closed = true
        begun.countDown()
        lock.notifyAll()
    }

    private fun play(name: String, head: ByteArray, data: ByteArray, from: Float = 0f) {
        val info = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
        val at = (0..head.size - 28).firstOrNull { info.getInt(it) == 0x55454241 } ?: throw java.io.IOException("no sound header")
        val channels = head[at + 5].toInt()
        val rate = info.getInt(at + 8)
        if (channels !in 1..2 || rate !in 8_000..48_000) throw java.io.IOException("unexpected sound")
        val sound = BinkSound(rate, channels)
        val samples = ShortArray(sound.step * channels)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(),
            )
            .setAudioFormat(
                AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate)
                    .setChannelMask(if (channels == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO).build(),
            )
            .setBufferSizeInBytes(rate * channels * 2 / 4)
            .build()
        try {
            Timber.i("Playing %s", name)
            val blocks = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            var volume = from
            track.setVolume(volume)
            var pos = 0
            while (pos + 4 <= data.size) {
                if (blocks.getShort(pos) != BLOCK) {
                    pos++ // the seek table between blocks
                    continue
                }
                var size = blocks.getShort(pos + 2).toInt() and 0xFFFF
                pos += 4
                if (size == 0xFFFF) {
                    size = blocks.getShort(pos).toInt() and 0xFFFF
                    pos += 4
                }
                if (pos + size > data.size) break
                sound.decode(data.copyOfRange(pos, pos + size), samples)
                pos += size
                track.write(samples, 0, samples.size)
                if (!wanted()) {
                    // Fade out, so leaving the screen doesn't cut the music off.
                    while (volume > 0f) {
                        volume = (volume - .1f).coerceAtLeast(0f)
                        track.setVolume(volume)
                        Thread.sleep(20)
                    }
                    track.pause()
                    synchronized(lock) { while (!playing && !closed) lock.wait() }
                    if (closed) return
                }
                if (volume < LOUD) {
                    volume = (volume + .04f).coerceAtMost(LOUD)
                    track.setVolume(volume)
                }
                if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play()
            }
            track.stop()
            Thread.sleep(300)
        } finally {
            track.release()
        }
    }

    private fun wanted() = synchronized(lock) { playing && !closed }

    /** The game's Unreal container: which files there are and where their blocks lie. */
    private class Shelf(game: File) {
        private val packed = File(game, "$PAKS.ucas")
        private val toc = ByteBuffer.wrap(File(game, "$PAKS.utoc").readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        private val count = toc.getInt(24)
        private val blockSize = toc.getInt(44)
        private val places = toc.getInt(20) + 12 * count
        private val blocks = places + 10 * count + 4 * toc.getInt(84) + 4 * toc.getInt(96)
        private val files = HashMap<String, Int>()
        val tracks: List<String>

        init {
            val methods = toc.getInt(36)
            toc.position(blocks + 12 * toc.getInt(28) + methods * toc.getInt(40))
            text() // mount point
            val folders = toc.getInt()
            toc.position(toc.position() + folders * 16)
            val entries = List(toc.getInt()) { Triple(toc.getInt(), toc.getInt(), toc.getInt()) }
            val names = List(toc.getInt()) { text() }
            for ((name, _, index) in entries) names[name].let { if (it.startsWith("bgm") || it.startsWith("$GREETING.")) files[it] = index }
            tracks = files.keys.filter { it.startsWith("bgm") && it.endsWith(".ubulk") }.map { it.removeSuffix(".ubulk") }.filter { "$it.uasset" in files }
            if (tracks.isEmpty()) throw java.io.IOException("no tracks")
        }

        fun read(name: String): ByteArray {
            val at = places + 10 * files.getValue(name)
            fun number(from: Int, size: Int) = (0 until size).fold(0L) { n, i -> n shl 8 or (toc.get(from + i).toLong() and 255) }
            fun little(from: Int, size: Int) = (size - 1 downTo 0).fold(0L) { n, i -> n shl 8 or (toc.get(from + i).toLong() and 255) }
            val offset = number(at, 5)
            val length = number(at + 5, 5).toInt()
            val first = (offset / blockSize).toInt()
            val last = ((offset + length - 1) / blockSize).toInt()
            val all = java.io.ByteArrayOutputStream((last - first + 1) * blockSize)
            RandomAccessFile(packed, "r").use { f ->
                for (b in first..last) {
                    val e = blocks + 12 * b
                    val raw = ByteArray(little(e + 5, 3).toInt())
                    val size = little(e + 8, 3).toInt()
                    f.seek(little(e, 5))
                    f.readFully(raw)
                    all.write(if (toc.get(e + 11).toInt() == 0) raw else Kraken.unpack(raw, size), 0, size)
                }
            }
            val skip = (offset % blockSize).toInt()
            return all.toByteArray().copyOfRange(skip, skip + length)
        }

        private fun text(): String {
            val n = toc.getInt()
            val bytes = ByteArray(if (n < 0) -n * 2 else n).also(toc::get)
            return String(bytes, if (n < 0) Charsets.UTF_16LE else Charsets.ISO_8859_1).trimEnd('\u0000')
        }
    }

    private companion object {
        const val PAKS = "PUKEY_GODDESS_SHOT_TRICK/Content/Paks/PUKEY_GODDESS_SHOT_TRICK-Windows"
        const val GREETING = "LevelUp"
        const val BLOCK = 0x9999.toShort()
        const val LOUD = .8f
    }
}
