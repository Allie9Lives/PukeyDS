package app.gamenative.pukey

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.LinearGradient
import android.graphics.Shader
import android.media.MediaMetadataRetriever
import timber.log.Timber
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/**
 * Reads a few of the game's own videos straight from the player's copy, so none of them have to be in this
 * app. Everything here returns null when the files look different from what is expected.
 */
object GameClips {
    private const val PAK = "PUKEY_GODDESS_SHOT_TRICK/Content/Paks/PUKEY_GODDESS_SHOT_TRICK-Windows.pak"
    private const val TITLE = "T_PRERENDER_TITLE.mp4"
    const val DANCE_FPS = 24

    private class Clip(val file: File, val offset: Long, val length: Long)

    /**
     * One of her animations. [left] and [wide] are the part of the picture she moves in, in percent; [size] is how
     * tall to draw her next to the dance. It runs [times] times, then stays on its last picture for [hold] frames.
     */
    class Emote(val name: String, val left: Int = 22, val wide: Int = 60, val size: Float = 1f, val times: Int = 1, val hold: Int = 0)

    val DANCE = Emote("STANDBY_A_TYPEB_02")
    val EMOTES = listOf(
        Emote("STANDBY_A_TYPEB", times = 3), // bouncing
        Emote("RESULT_A_TYPEB_02", times = 5), // swaying
        Emote("RESULT_A_TYPEC", left = 7, wide = 86, size = .84f, times = 3), // wild dance
        Emote("WIN_A_TYPEB", left = 17, times = 5), // laughing
        Emote("YES_A_TYPEB", left = 23, hold = 30), // finger guns
    )

    /** The frames of [emote], the green background removed. Frames that show the same drawing share one picture. */
    fun emote(context: Context, game: File, emote: Emote): List<Bitmap>? = cached(context, game, emote.name) {
        val clip = find(game, "T_FAM_${emote.name}.mp4") ?: return@cached null
        frames(clip) { video ->
            val count = video.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toInt() ?: 12
            val list = ArrayList<Bitmap>(count)
            for (i in 0 until count) {
                val full = checkNotNull(video.getFrameAtIndex(i)) { "no frame $i" }
                // The part of the picture she moves in.
                val cut = Rect(full.width * emote.left / 100, 0, full.width * (emote.left + emote.wide) / 100, full.height)
                val small = Bitmap.createBitmap(cut.width() * 720 / full.height, 720, Bitmap.Config.ARGB_8888)
                Canvas(small).drawBitmap(full, cut, Rect(0, 0, small.width, 720), Paint(Paint.FILTER_BITMAP_FLAG))
                full.recycle()
                removeGreen(small)
                list += list.lastOrNull()?.takeIf { same(it, small) } ?: small
            }
            list
        }
    }

    /** Pieces of the title screen's background without the menu on it, in the order of [areas]. Soft edges. */
    fun titleBackground(context: Context, game: File, areas: List<Rect>): List<Bitmap>? = cached(context, game, "title") {
        val clip = find(game, TITLE) ?: return@cached null
        frames(clip) { video ->
            val full = checkNotNull(video.getFrameAtTime(1_500_000, MediaMetadataRetriever.OPTION_CLOSEST)) { "no frame" }
            areas.map { r ->
                val piece = Bitmap.createBitmap(r.width(), r.height(), Bitmap.Config.ARGB_8888)
                val canvas = Canvas(piece)
                val from = Rect(
                    r.left * full.width / 1280, r.top * full.height / 720,
                    r.right * full.width / 1280, r.bottom * full.height / 720,
                )
                canvas.drawBitmap(full, from, Rect(0, 0, r.width(), r.height()), Paint(Paint.FILTER_BITMAP_FLAG))
                // Fades out on each side, except where the piece meets the picture frame.
                val out = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                val w = r.width().toFloat()
                val h = r.height().toFloat()
                fun fade(x0: Float, y0: Float, x1: Float, y1: Float) = canvas.drawRect(
                    0f, 0f, w, h,
                    Paint().apply {
                        xfermode = out
                        shader = LinearGradient(x0, y0, x1, y1, 0, 0xFF000000.toInt(), Shader.TileMode.CLAMP)
                    },
                )
                if (r.left > 92) fade(0f, 0f, FADE, 0f)
                if (r.right < 1188) fade(w, 0f, w - FADE, 0f)
                if (r.top > 97) fade(0f, 0f, 0f, min(FADE, 24f))
                if (r.bottom < 623) fade(0f, h, 0f, h - FADE)
                piece
            }
        }
    }

    private const val FADE = 44f

    /** Keeps the finished pictures in the app's cache on the player's own device. */
    private fun cached(context: Context, game: File, name: String, make: () -> List<Bitmap>?): List<Bitmap>? = try {
        val dir = File(context.cacheDir, "clips4/$name-${File(game, PAK).length()}")
        val kept = dir.listFiles().orEmpty().sortedBy { it.name }.flatMap { f ->
            // 003x2.png: frame 3, shown for 2 frames
            val times = f.nameWithoutExtension.substringAfter('x').toInt()
            android.graphics.BitmapFactory.decodeFile(f.path)?.let { b -> List(times) { b } }.orEmpty()
        }
        kept.ifEmpty {
            make()?.also { list ->
                val fresh = File(dir.path + ".tmp").apply { deleteRecursively(); mkdirs() }
                var i = 0
                while (i < list.size) {
                    val b = list[i]
                    var times = 1
                    while (i + times < list.size && list[i + times] === b) times++
                    File(fresh, "%03dx%d.png".format(i, times)).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    i += times
                }
                fresh.renameTo(dir)
            }
        }
    } catch (e: Exception) {
        Timber.w(e, "Could not read %s from the game", name)
        null
    }

    private fun <T> frames(clip: Clip, use: (MediaMetadataRetriever) -> T): T {
        val video = MediaMetadataRetriever()
        try {
            clip.file.inputStream().use { video.setDataSource(it.fd, clip.offset, clip.length) }
            return use(video)
        } finally {
            video.release()
        }
    }

    /** Whether two frames show the same drawing: she is drawn at fewer pictures per second than the video has. */
    private fun same(a: Bitmap, b: Bitmap): Boolean {
        var sum = 0L
        var n = 0
        for (y in 4 until a.height step 9) for (x in 4 until a.width step 9) {
            val p = a.getPixel(x, y)
            val q = b.getPixel(x, y)
            for (s in 0..24 step 8) sum += kotlin.math.abs((p ushr s and 255) - (q ushr s and 255))
            n += 4
        }
        return sum < n * SAME
    }

    private const val SAME = 1.5f

    private fun removeGreen(b: Bitmap) {
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        for (i in px.indices) {
            val c = px[i]
            val r = c shr 16 and 255
            val g = c shr 8 and 255
            val bl = c and 255
            val other = max(r, bl)
            val excess = g - other
            if (excess <= 8) continue
            val alpha = (255 - (excess - 8) * 255 / 190).coerceIn(0, 255)
            // Take the green out of half-covered edge pixels too, or they glow.
            fun own(v: Int) = if (alpha == 0) 0 else ((v - 18 * (255 - alpha) / 255) * 255 / alpha).coerceIn(0, 255)
            px[i] = alpha shl 24 or (own(r) shl 16) or (own(other) shl 8) or own(bl)
        }
        b.setPixels(px, 0, b.width, 0, 0, b.width, b.height)
    }

    /** Finds a stored (uncompressed) file in the game's Unreal pak. */
    private fun find(game: File, name: String): Clip? {
        val file = File(game, PAK)
        RandomAccessFile(file, "r").use { f ->
            fun read(at: Long, size: Int) = ByteBuffer.wrap(ByteArray(size).also { f.seek(at); f.readFully(it) }).order(ByteOrder.LITTLE_ENDIAN)
            val tailSize = 512
            val tail = read(f.length() - tailSize, tailSize)
            val footer = (tailSize - 48 downTo 1).firstOrNull { tail.getInt(it) == 0x5A6F12E1 } ?: return null
            if (tail.get(footer - 1).toInt() != 0) return null // encrypted
            val index = read(tail.getLong(footer + 8), tail.getLong(footer + 16).toInt())
            index.text() // mount point
            index.getInt()
            index.getLong()
            if (index.getInt() != 0) index.skip(36)
            if (index.getInt() == 0) return null
            val names = read(index.getLong(), index.getLong().toInt())
            index.skip(20)
            index.getInt()
            val entries = index.position()
            repeat(names.getInt()) {
                names.text()
                repeat(names.getInt()) {
                    val entry = names.text()
                    val at = names.getInt()
                    if (entry == name && at >= 0) {
                        index.position(entries + at)
                        val flags = index.getInt()
                        if (flags and 0x3f == 0x3f) index.getInt()
                        fun number(bit: Int) = if (flags ushr bit and 1 == 1) index.getInt().toLong() and 0xFFFFFFFFL else index.getLong()
                        val offset = number(31)
                        val length = number(30)
                        val packed = flags ushr 23 and 0x3f != 0 || flags ushr 22 and 1 != 0
                        return if (packed) null else Clip(file, offset + 53, length) // 53: the copy of the entry before the data
                    }
                }
            }
        }
        return null
    }

    private fun ByteBuffer.skip(n: Int) = position(position() + n)

    private fun ByteBuffer.text(): String {
        val n = getInt()
        val bytes = ByteArray(if (n < 0) -n * 2 else n).also(::get)
        return String(bytes, if (n < 0) Charsets.UTF_16LE else Charsets.ISO_8859_1).trimEnd('\u0000')
    }
}
