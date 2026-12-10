package dev.rwilco.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Single spacing scale; screens never use loose magic dp values. */
data class Spacing(
    val xs: Dp = 4.dp,
    val sm: Dp = 8.dp,
    val md: Dp = 12.dp,
    val lg: Dp = 16.dp,
    val xl: Dp = 24.dp,
    val xxl: Dp = 32.dp,
    val screen: Dp = 20.dp,
)

/**
 * Motion tokens for the app's own transitions. Short and purposeful: nothing exceeds ~250ms.
 * Material components animate with the theme's expressive MotionScheme instead.
 */
data class Motion(
    val fast: Int = 140,
    val medium: Int = 220,
    val emphasized: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f),
    /** A held stepper waits this long before it starts repeating: long enough that a tap is a tap. */
    val holdRepeatDelay: Int = 400,
    /** The first repeat's interval; every one after is [holdRepeatQuicken] of the last, to [holdRepeatFloor]. */
    val holdRepeatStart: Int = 220,
    val holdRepeatFloor: Int = 60,
    val holdRepeatQuicken: Float = 0.82f,
    /**
     * The alert screen's press guard ([dev.rwilco.ui.components.PressGuard]): nothing but
     * Silence answers for [guardArm] after the screen shows; after that every answer is a
     * finger kept on its button for [guardHold], and a hold let go early says how for
     * [guardHint]. [guardHold] is the same 500 ms as [dev.rwilco.ui.components.HOLD_MILLIS]
     * (0.74.0; it was 700, and a full second before that): one length of hold in the app, so a
     * hand learns it once. Half a second is still a hold and not a tap — and the guard's point
     * is that no answer can be given by a finger that was already moving, which 500 ms buys
     * exactly as well as 700 did.
     *
     * [guardArm] is one second (0.70.0; it was two). The countdown is there to outlast the
     * thumb that is already moving when the screen arrives, and that thumb lands in a few
     * hundred milliseconds — the rest of it was spent by somebody awake, reading, waiting to
     * be let in. The hold behind it is what actually guards the answer.
     */
    val guardArm: Int = 1000,
    val guardHold: Int = 500,
    val guardHint: Int = 1500,
)

/**
 * How far a colour steps back when it is beside the thing it belongs to and must not compete
 * with it: a tag's ring around its own wash, a preset's edge, the glass under a swipe (0.94.0
 * — it was the number 0.55 in six places).
 */
const val MUTED_ALPHA = 0.55f

/**
 * Line weights. Two, because they say different things: [edge] is what makes a card a card, and
 * [control] is what says "this responds to a thumb". A single hairline for both is what makes a
 * screen read as flat — every surface equally quiet, nothing asking to be pressed.
 */
data class Strokes(
    val edge: Dp = 1.dp,
    val control: Dp = 1.5.dp,
    /** A control that is on, or otherwise wants to be the loudest line on the screen. */
    val strong: Dp = 2.dp,
    /**
     * A progress track that is *the* thing on its card rather than furniture under it: the
     * routines folded away are their words and this bar, and a 2dp hairline read down a list of
     * them says nothing about which one has run out.
     */
    val track: Dp = 5.dp,
)

/**
 * Touch sizes. [touch] is the Material floor; [control] is what a control a thumb reaches for
 * gets; [primary] is the one button a screen is about (Save, Done).
 */
data class Sizes(
    val touch: Dp = 48.dp,
    val control: Dp = 56.dp,
    val primary: Dp = 64.dp,
    /**
     * The map in the place sheet: this share of the window's height, and never less than
     * [mapMinHeight]. It was a fixed 260dp, which on a tall phone is a letterbox the circle
     * has to be aimed through; a share of the screen is what "generous" means on every phone.
     */
    val mapShare: Float = 0.42f,
    val mapMinHeight: Dp = 260.dp,
    /** The stamp column of a history line ("ayer 09:04"), so the verbs line up down the card. */
    val historyStamp: Dp = 112.dp,
    val keycap: Dp = 36.dp,
    /** The small square that carries a section's icon. */
    val badge: Dp = 28.dp,
    /** A read-only mark: an action glyph, a compact card's row of them, the fold-away icon. */
    val glyph: Dp = 16.dp,
    /** A glyph beside a word in a control: the (i), a chip's leading icon, a row's pencil. */
    val glyphSmall: Dp = 18.dp,
    /** A glyph that stands for a state at the head of a card: the check of "all good". */
    val glyphMedium: Dp = 20.dp,
    /** An icon that stands on its own in a control or a menu tile: Material's own 24. */
    val glyphLarge: Dp = 24.dp,
    /** A colour dot beside a name — a preset's, a tag's — where the colour is the handle. */
    val dot: Dp = 12.dp,
    /** A tile with a glyph over a word: a menu's three answers, an action, a preset row. */
    val tile: Dp = 72.dp,
    /** One of two big answers to a question ("en blanco" / "un preset"): thumb-sized. */
    val choice: Dp = 128.dp,
    /** The most a dialog in the middle of the screen grows to before its list scrolls. */
    val dialogMax: Dp = 560.dp,
    /**
     * The cog beside the wordmark on Home: the one glyph on the screen drawn larger than the
     * ordinary 24dp, because it and the name are a single control and it has to look like the
     * way in rather than like the fourth icon in a row of four.
     */
    val cog: Dp = 32.dp,
    /** The clock column down the left of the location log, so every row's numbers line up. */
    val logTime: Dp = 52.dp,
    /** One bar of the covered words on the alert (the privacy guard): about a line of them at full size. */
    val veilBar: Dp = 28.dp,
)

/**
 * Haptics behind one switch. Every toggle, tick and confirm in the app goes through here so the
 * "vibration on touch" setting is honoured without each call site checking it.
 */
class Haptics(private val delegate: HapticFeedback, val enabled: Boolean) {
    fun perform(type: HapticFeedbackType) {
        if (enabled) delegate.performHapticFeedback(type)
    }
}

val LocalSpacing = staticCompositionLocalOf { Spacing() }
val LocalMotion = staticCompositionLocalOf { Motion() }
val LocalSizes = staticCompositionLocalOf { Sizes() }
val LocalStrokes = staticCompositionLocalOf { Strokes() }

/**
 * Whether the app is rendering dark right now. The colour scheme cannot answer this: the trigger
 * family colours are not Material roles, and `isSystemInDarkTheme()` at the point of use would
 * ignore the person's own Light/Dark choice.
 */
val LocalDarkTheme = staticCompositionLocalOf { false }

val LocalHaptics = staticCompositionLocalOf<Haptics> {
    error("No Haptics in scope: the composable is not inside RwilcoTheme")
}

/** Convenient token access from any composable. */
object Tokens {
    val spacing: Spacing
        @Composable get() = LocalSpacing.current
    val motion: Motion
        @Composable get() = LocalMotion.current
    val sizes: Sizes
        @Composable get() = LocalSizes.current
    val strokes: Strokes
        @Composable get() = LocalStrokes.current
    val haptics: Haptics
        @Composable get() = LocalHaptics.current
}
