package app.gamenative.pukey

import android.view.Surface

/** `libpukeyds.so`: draws live pieces of the game's picture on a second surface. */
object BottomPicture {
    const val PROBE_WIDTH = 640
    const val PROBE_HEIGHT = 360

    init {
        System.loadLibrary("pukeyds")
    }

    /** Call after `libgamenative_drm.so` is loaded and before its session starts. */
    @JvmStatic
    external fun nativeHook(): Boolean

    @JvmStatic
    external fun nativeSetSurface(surface: Surface?)

    /**
     * Ten numbers per piece: source x y w h and target x y w h (all 0..1), how far the edges fade (0..0.5),
     * and the kind: 0 picture, 1 main button, 2 small button, 3 the same for a greyed label.
     */
    @JvmStatic
    external fun nativeSetPieces(pieces: FloatArray)

    /** Copies a half-size RGBA version of the picture into [out]; false when there is no newer one. */
    @JvmStatic
    external fun nativeProbe(out: ByteArray): Boolean
}
