package app.gamenative.pukey

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * What the bottom screen shows in each part of the game. Sources are in the game's 1280x720 picture,
 * targets on a 1240x1080 board that is scaled to fit the screen.
 */
enum class BottomLayout(private vararg val pieces: Piece) {
    /** Anything not recognised below: the whole picture, to be touched directly. */
    PICTURE(Piece(0, 0, 1280, 720, 0, 191, 1240, 0f)),

    /** A page of the menu without the frame around it. */
    MENU(
        Piece(450, 0, 380, 62, 300, 60, 640, .06f),
        Piece(92, 97, 1096, 527, 0, 230, 1240, .01f),
    ),

    /** A question or a message: only its panel and buttons. */
    POPUP(Piece(310, 200, 660, 320, 0, 240, 1240, .03f)),

    /** An answer in each hand. */
    ANSWER(
        Piece(0, 388, 320, 332, 0, 240, 600, .03f),
        Piece(964, 432, 316, 288, 640, 290, 600, .03f),
    ),

    /** The cards in hand, and going on to the glasses. */
    CARDS(
        Piece(110, 102, 86, 40, 30, 46, 190, .08f),
        Piece(958, 316, 230, 64, 790, 36, 420, .06f),
        Piece(230, 405, 735, 315, 0, 170, 1240, .03f),
        Piece(964, 432, 316, 288, 420, 702, 400, .04f),
    ),

    /** Too many cards: which one to throw away. */
    DISCARD(
        Piece(92, 165, 245, 76, 0, 24, 400, .08f),
        Piece(418, 318, 444, 70, 430, 30, 790, .06f),
        Piece(230, 405, 735, 315, 0, 170, 1240, .03f),
        Piece(964, 432, 316, 288, 420, 702, 400, .04f),
    ),

    /** Looking through the cards while choosing drinks. */
    HAND(
        Piece(230, 370, 740, 350, 0, 60, 1240, .03f),
        Piece(972, 574, 220, 48, 290, 830, 660, .06f),
    ),

    /** Which glass to use a card on. */
    TARGET(
        Piece(470, 440, 340, 180, 0, 60, 1240, .03f),
        Piece(1002, 562, 156, 50, 370, 830, 500, .04f),
    ),

    /** The drinks and the score, seen from the glasses. */
    STATUS(
        Piece(140, 165, 330, 280, 10, 40, 640, .04f),
        Piece(842, 200, 222, 280, 690, 40, 500, .04f),
        Piece(940, 638, 268, 48, 270, 830, 700, .06f),
    ),

    /** The knight's offer: its price, what it does, and a hand for yes and no. */
    OFFER(
        Piece(0, 173, 290, 84, 0, 24, 440, .10f),
        Piece(310, 400, 660, 164, 20, 190, 1200, .04f),
        Piece(0, 388, 320, 332, 0, 530, 530, .04f),
        Piece(964, 432, 316, 288, 654, 545, 586, .04f),
    ),

    /** What a level up brought. */
    LEVEL(Piece(420, 165, 490, 350, 0, 100, 1240, .03f)),

    /** Walking around: a pad to look with, and the menu. */
    WALK,

    /** The title menu, as buttons of its own. The top screen hides it meanwhile. */
    TITLE(
        Button(565, 417, 150, 28, 40, 60, 730, 222, 1),
        Button(565, 460, 150, 28, 40, 306, 730, 222, 1),
        Button(565, 503, 150, 28, 40, 552, 730, 222, 1),
        Button(565, 546, 150, 28, 40, 798, 730, 222, 1),
        Button(100, 336, 150, 27, 810, 60, 390, 136, 2),
        Button(100, 386, 150, 27, 810, 218, 390, 136, 2),
        Button(100, 437, 150, 27, 810, 376, 390, 136, 2),
        Button(100, 489, 150, 27, 810, 534, 390, 136, 2),
        Button(100, 560, 150, 27, 810, 692, 390, 136, 2),
        Button(1000, 117, 146, 30, 810, 884, 390, 136, 3),
    ),

    /** Changing the drinks or locking them in, and the same for a new rule. */
    BET(
        Piece(0, 258, 290, 84, 0, 24, 440, .10f),
        Piece(850, 205, 186, 254, 500, 10, 240, .05f),
        Piece(910, 134, 340, 70, 784, 24, 448, .10f),
        Piece(1036, 314, 244, 70, 820, 180, 420, .10f),
        Piece(30, 14, 92, 48, 30, 196, 170, .10f),
        Piece(310, 456, 660, 164, 70, 352, 1100, .04f),
        Piece(0, 388, 320, 332, 0, 600, 463, .04f),
        Piece(964, 432, 316, 288, 714, 600, 526, .04f),
    ),

    /** Picking one of the three glasses. */
    GLASSES(
        Piece(30, 14, 92, 48, 30, 60, 190, .10f),
        Piece(945, 84, 240, 190, 490, 6, 262, .05f),
        Piece(1036, 376, 244, 70, 790, 48, 450, .10f),
        Piece(370, 286, 540, 392, 20, 220, 1180, .03f),
    ),

    /** The one glass offered in the story. */
    GLASS(Piece(370, 286, 540, 392, 20, 112, 1200, .03f)),

    /** A scene that waits for the player after each line, with Skip in the picture's corner. */
    STORY,

    /** The opening film, which has Skip lower down. */
    FILM,

    /** A scene that plays by itself, or the game is still loading. */
    SCENE,
    ;

    /** Drawn by [SceneView] instead of from the game's picture. */
    val isScene get() = this == STORY || this == FILM || this == SCENE || this == WALK

    /** The middle of the game's Skip button in its picture (0..1), where there is one. */
    val skip: Pair<Float, Float>?
        get() = when (this) {
            STORY -> Pair(1080 / 1280f, 586 / 720f)
            FILM -> Pair(1171 / 1280f, 684 / 720f)
            else -> null
        }

    /** Where A clicks (0..1), in the places where the game's own A does nothing or the wrong thing. */
    val next: Pair<Float, Float>?
        get() = when (this) {
            STORY, FILM -> NOWHERE
            GLASS -> Pair(641 / 1280f, 490 / 720f)
            else -> null
        }

    /**
     * Buttons that leave this screen. The game often ignores the first click on them after the screen opened,
     * so they are pressed again for as long as the screen stays.
     */
    fun leaves(at: Pair<Float, Float>): Boolean {
        val x = at.first * 1280
        val y = at.second * 720
        return when (this) {
            BET -> x >= 1030 && y in 500f..590f
            HAND, TARGET -> x >= 972 && y in 560f..625f
            STATUS -> x >= 940 && y >= 638
            else -> false
        }
    }

    /** [toWidth] sets the size; the height follows so the picture is never stretched. */
    open class Piece(
        val x: Int, val y: Int, val w: Int, val h: Int,
        val toX: Int, val toY: Int, val toWidth: Int, val fade: Float,
    ) {
        open val kind = 0
        open val toHeight get() = toWidth.toFloat() * h / w
    }

    /** The source is the label inside one of the game's buttons. */
    class Button(
        x: Int, y: Int, w: Int, h: Int, toX: Int, toY: Int, toWidth: Int, height: Int, override val kind: Int,
    ) : Piece(x, y, w, h, toX, toY, toWidth, 0f) {
        override val toHeight = height.toFloat()
    }

    fun place(width: Int, height: Int): FloatArray {
        val s = scale(width, height)
        val left = (width - BOARD_WIDTH * s) / 2
        val top = (height - BOARD_HEIGHT * s) / 2
        return FloatArray(pieces.size * 10) { i ->
            val p = pieces[i / 10]
            when (i % 10) {
                0 -> p.x / 1280f
                1 -> p.y / 720f
                2 -> p.w / 1280f
                3 -> p.h / 720f
                4 -> (left + p.toX * s) / width
                5 -> (top + p.toY * s) / height
                6 -> p.toWidth * s / width
                7 -> p.toHeight * s / height
                8 -> p.fade
                else -> p.kind.toFloat()
            }
        }
    }

    /** The place in the game's picture (0..1) under a touch, or null between the pieces. */
    fun gamePoint(x: Float, y: Float, width: Int, height: Int): Pair<Float, Float>? {
        val s = scale(width, height)
        val bx = (x - (width - BOARD_WIDTH * s) / 2) / s
        val by = (y - (height - BOARD_HEIGHT * s) / 2) / s
        val p = pieces.lastOrNull {
            bx >= it.toX && by >= it.toY && bx < it.toX + it.toWidth && by < it.toY + it.toHeight
        } ?: return null
        return Pair(
            (p.x + (bx - p.toX) * p.w / p.toWidth) / 1280f,
            (p.y + (by - p.toY) * p.h / p.toHeight) / 720f,
        )
    }

    /** How long a new layout has to be there before it is shown. Scenes fade a lot, so they get longer. */
    fun settle(next: BottomLayout): Long = when {
        this == next -> 0
        next == SCENE -> 900
        // The film leads to the title, which looks like a scene while it fades in.
        this == FILM && next == STORY -> 2_500
        next == WALK -> 600
        // Between two scenes and before the hands come up the game is only getting ready.
        this == SCENE && next == PICTURE -> 2_500
        this == STORY && (next == PICTURE || next == POPUP) -> 500
        // Much of what isn't recognised is only one thing turning into another.
        next == PICTURE -> 900
        else -> 150
    }

    companion object {
        /** A spot in the game's picture with nothing to press on it, not even on the title menu. */
        val NOWHERE = Pair(400 / 1280f, 500 / 720f)

        /** Places in the title's logo and their colours. */
        private val LOGO = listOf(
            Triple(526, 298, 0xE96597), Triple(830, 198, 0xED0560), Triple(432, 256, 0xEF6699), Triple(454, 204, 0xE4095F),
            Triple(752, 296, 0xEA6497), Triple(818, 256, 0xEF6699), Triple(650, 188, 0xE6005C), Triple(656, 296, 0xF6699E),
            Triple(694, 260, 0xE12168), Triple(608, 256, 0xE01763),
        )

        private const val BOARD_WIDTH = 1240f
        private const val BOARD_HEIGHT = 1080f

        private fun scale(width: Int, height: Int) = min(width / BOARD_WIDTH, height / BOARD_HEIGHT)

        /** Tells the parts of the game apart by fixed colours in the half-size copy of the picture. */
        fun of(probe: ByteArray): BottomLayout = Look(probe).layout()
    }

    /** Points are in the game's 1280x720 picture. */
    private class Look(private val px: ByteArray) {
        private fun c(x: Int, y: Int, n: Int) = px[(y / 2 * BottomPicture.PROBE_WIDTH + x / 2) * 4 + n].toInt() and 0xFF

        private fun near(x: Int, y: Int, r: Int, g: Int, b: Int, off: Int) =
            abs(c(x, y, 0) - r) <= off && abs(c(x, y, 1) - g) <= off && abs(c(x, y, 2) - b) <= off

        private fun grey(x: Int, y: Int, from: Int, to: Int): Boolean {
            val high = max(c(x, y, 0), max(c(x, y, 1), c(x, y, 2)))
            val low = min(c(x, y, 0), min(c(x, y, 1), c(x, y, 2)))
            return low >= from && high <= to && high - low <= 8
        }

        /** The carved picture frame around menus and drawn scenes, at full brightness. */
        private val frame get() = near(30, 360, 50, 47, 51, 10) && near(1250, 360, 75, 72, 77, 10) && near(24, 40, 47, 45, 48, 10)

        /** Most of the logo's colours. Single spots can be off: the mouse pointer, a glow, a fade. */
        private val title: Boolean
            get() = LOGO.count { (x, y, colour) ->
                near(x, y, colour shr 16, colour shr 8 and 0xFF, colour and 0xFF, 45)
            } >= 7

        /** Skip: white letters on a flat black or pink box. */
        private fun skip(left: Int, top: Int): Boolean {
            var ink = 0
            var flat = 0
            var all = 0
            for (y in top + 10..top + 30 step 2) for (x in left + 12..left + 132 step 2) {
                all++
                val r = c(x, y, 0)
                val g = c(x, y, 1)
                val b = c(x, y, 2)
                if (r > 150 && g > 150 && b > 150) ink++
                else if ((r < 50 && g < 50 && b < 50) || (abs(r - 192) < 30 && abs(g - 72) < 45 && abs(b - 132) < 30)) flat++
            }
            return ink in all / 60..all / 3 && flat > all * 6 / 10 && ink + flat > all * 8 / 10
        }

        /** The three lines of the menu button in the corner: the player is in control. */
        private val menuButton get() = grey(66, 30, 190, 255) && grey(66, 36, 190, 255) && near(45, 36, 0, 0, 0, 20)

        /** A grey panel across the middle with everything else dimmed. */
        private val popUp
            get() = near(30, 360, 3, 3, 3, 12) && grey(350, 300, 24, 66) && grey(930, 300, 24, 66) &&
                grey(350, 340, 24, 66) && grey(930, 340, 24, 66)

        /** A taller panel would cover these places around the piece that [POPUP] shows; light through it pulses. */
        private val smallPopUp get() = !(grey(400, 540, 30, 70) && grey(880, 540, 30, 70) && grey(640, 190, 30, 70))

        /** The level's white banner, there all through a round. */
        private val banner get() = grey(1010, 144, 200, 255) || grey(1190, 144, 200, 255)

        /** "TURN 1" under the banner. It isn't there when the banner greets the player in the room. */
        private val turn: Boolean
            get() {
                val ink = (178..194 step 2).sumOf { y -> (1030..1118 step 2).count { x -> grey(x, y, 190, 255) } }
                return ink in 20..200
            }

        /** The thin line in the middle of the black scoreboard, in a row without digits. */
        private val board: Boolean
            get() {
                fun dark(x: Int) = c(x, 360, 0) in 4..30 && c(x, 360, 1) in 4..30
                return dark(928) && dark(934) && dark(952) && dark(958) && maxOf(c(938, 360, 0), c(940, 360, 0), c(942, 360, 0)) > max(24, c(952, 360, 0) * 2)
            }

        /** A stone button, or the pink one it turns into when selected. */
        private fun button(x1: Int, x2: Int, y: Int) =
            intArrayOf(x1, x2).all { grey(it, y, 125, 215) || near(it, y, 228, 0, 80, 24) }

        /** The message above the cards when there are too many. */
        private val tooMany
            get() = !near(500, 24, 0, 0, 0, 12) && grey(430, 355, 24, 66) && grey(450, 370, 24, 66) && grey(830, 370, 24, 66) &&
                !grey(400, 355, 22, 66)

        /** The panel between the hands, with its green heading. */
        private val offer
            get() = grey(340, 540, 22, 66) && grey(940, 540, 22, 66) &&
                c(500, 430, 1) > c(500, 430, 0) + 60 && c(800, 430, 1) > c(800, 430, 0) + 60

        private val bar get() = near(440, 632, 42, 39, 42, 8) && near(840, 632, 44, 41, 44, 8)

        private fun palm(x: Int, y: Int) = near(x, y, 151, 137, 151, 10) || near(x, y, 253, 246, 247, 10)

        private val hands get() = palm(60, 690) && palm(1215, 690)

        /** A glass in the middle and none on its right. */
        private val oneGlass get() = !menuButton && bar && c(640, 500, 0) > 200 && c(640, 500, 1) > 180 && c(820, 500, 0) < 100

        fun layout(): BottomLayout = when {
            // Both ends of the pink "Challenge Bonus" stripe, at full brightness (a pop-up dims it).
            near(500, 494, 240, 57, 135, 24) && near(790, 494, 240, 57, 135, 24) -> BET
            // The stripe with the name of a new rule is a little lower.
            hands && near(490, 514, 240, 57, 135, 24) && near(790, 514, 240, 57, 135, 24) -> BET
            // Both ends of the grey "Choose" bar, with the dark table beside it.
            menuButton && bar -> GLASSES
            oneGlass -> GLASS
            frame && title -> TITLE
            // Settings, by its row of tabs: the list of languages has the scoreboard's colours.
            frame && button(150, 1160, 204) -> MENU
            frame && board && button(1000, 1170, 595) -> HAND
            frame && board && skip(1008, 567) -> TARGET
            !frame && board && button(970, 1185, 655) -> STATUS
            frame && tooMany -> DISCARD
            hands -> if (frame) ANSWER else if (offer) OFFER else PICTURE
            frame && near(200, 360, 0, 0, 0, 8) && near(1080, 360, 0, 0, 0, 8) && button(530, 735, 491) -> LEVEL
            frame && palm(1215, 690) -> CARDS
            // The top of the frame is black behind the heading of a menu page.
            frame -> if (near(500, 24, 0, 0, 0, 12)) MENU else if (skip(1008, 567)) STORY else PICTURE
            // In the dark room something can look like Skip, but the film has no menu button.
            !menuButton && skip(1099, 665) -> FILM
            popUp -> if (smallPopUp) POPUP else PICTURE
            menuButton && !(banner && turn) -> WALK
            menuButton || bar -> PICTURE
            else -> SCENE
        }
    }
}
