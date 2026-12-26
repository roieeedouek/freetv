package com.douek.freetv.ui

import android.content.res.Resources
import android.graphics.Typeface
import android.graphics.fonts.FontStyle
import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.douek.freetv.R

/** [ink] is the background, [lit] the selected row. */
enum class Theme(@StringRes val label: Int, val ink: Color, val accent: Color, val lit: Color) {
    SUNSET(R.string.theme_sunset, Color(0xFF15101C), Color(0xFFFF7350), Color(0xFFFFE9E1)),
    EMBER(R.string.theme_ember, Color(0xFF0F1014), Color(0xFFFF7A33), Color(0xFFFFF1E4)),
    MAGENTA(R.string.theme_magenta, Color(0xFF190E18), Color(0xFFFF5C9A), Color(0xFFFFE6F0)),
    VIOLET(R.string.theme_violet, Color(0xFF120F1E), Color(0xFFA58BFF), Color(0xFFEFEAFF)),
    OCEAN(R.string.theme_ocean, Color(0xFF0A131D), Color(0xFF3DB8F5), Color(0xFFE3F4FD)),
    FOREST(R.string.theme_forest, Color(0xFF0C1612), Color(0xFF45CF92), Color(0xFFE3F8EE)),
    GOLD(R.string.theme_gold, Color(0xFF15120C), Color(0xFFF2C14E), Color(0xFFFFF6DC)),
    MONO(R.string.theme_mono, Color(0xFF111111), Color(0xFFFFFFFF), Color(0xFFF2F2F2)),
}

/** The colors in use. Compose state, so a new theme shows at once. */
object Tint {
    private var theme by mutableStateOf(Theme.SUNSET)
    private var black by mutableStateOf(false)
    private var colorful by mutableStateOf(false)

    fun use(theme: Theme, black: Boolean, colorful: Boolean) {
        this.theme = theme
        this.black = black
        this.colorful = colorful
    }

    private fun raised(by: Float) = lerp(if (black) lerp(theme.ink, Color.Black, .6f) else theme.ink, lerp(theme.accent, Color.White, .55f), by)

    val Ink get() = if (black) Color.Black else theme.ink
    val Panel get() = raised(.05f)
    val Raised get() = raised(.13f)
    val Text = Color(0xFFF4F0EE)
    val Quiet = Color(0xFFB0ACB5)
    val Faint = Color(0xFF85818C)
    val Accent get() = theme.accent
    /** The selected row stands out in light or in color, with dark writing, so it can't be missed from the sofa. */
    val Lit get() = if (colorful) theme.accent else theme.lit
    val OnLit = Color(0xFF1A1216)
    val OnLitQuiet get() = if (colorful) Color(0xFF2E2228) else Color(0xFF665660)
    val Scrim get() = Ink.copy(alpha = .9f)
    val Menu get() = lerp(Ink, Panel, .5f).copy(alpha = .97f)
}

val LocalWords = staticCompositionLocalOf<Words> { error("no words") }

@Composable
fun words(@StringRes id: Int, vararg args: Any): String = LocalWords.current.text(id, *args)

@OptIn(ExperimentalTextApi::class)
private fun figtree(weight: FontWeight) =
    Font(R.font.figtree, weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))

private val figtree = FontFamily(figtree(FontWeight.Normal), figtree(FontWeight.SemiBold), figtree(FontWeight.Bold))

/**
 * Figtree has no Hebrew, Arabic or Cyrillic letters. Built like this, it tells
 * Android how heavy the letters it borrows should be. Call before the first text.
 */
fun loadFonts(resources: Resources) {
    if (Build.VERSION.SDK_INT < 29) return
    fun face(weight: Int) = Typeface.CustomFallbackBuilder(
        android.graphics.fonts.FontFamily.Builder(
            android.graphics.fonts.Font.Builder(resources, R.font.figtree).setWeight(weight).setFontVariationSettings("'wght' $weight").build(),
        ).build(),
    ).setStyle(FontStyle(weight, FontStyle.FONT_SLANT_UPRIGHT)).setSystemFallback("sans-serif").build()
    faces = listOf(400, 600, 700).associateWith { FontFamily(face(it)) }
}

private var faces: Map<Int, FontFamily> = emptyMap()

object Type {
    private fun style(size: TextUnit, weight: FontWeight, line: TextUnit = size * 1.2f, digits: Boolean = false) =
        TextStyle(
            fontFamily = faces[weight.weight] ?: figtree, fontSize = size, fontWeight = weight, lineHeight = line,
            fontFeatureSettings = if (digits) "tnum" else null,
        )

    val Hero = style(34.sp, FontWeight.Bold)
    val Title = style(24.sp, FontWeight.Bold)
    val Heading = style(20.sp, FontWeight.SemiBold)
    val Row = style(18.sp, FontWeight.SemiBold)
    val Body = style(15.sp, FontWeight.Normal, 21.sp)
    val Small = style(13.sp, FontWeight.Normal)
    val SmallBold = style(13.sp, FontWeight.SemiBold)
    val Number = style(14.sp, FontWeight.Normal, digits = true)
    val Clock = style(22.sp, FontWeight.SemiBold, digits = true)
    val Typed = style(56.sp, FontWeight.Bold, digits = true)
}

/** [color] is read while drawing, so a change of selection never lays anything out again. */
@Composable
fun Label(text: String, style: TextStyle, modifier: Modifier = Modifier, lines: Int = 1, color: () -> Color) {
    // By the screen's side, not the text's: Latin channel names line up with Hebrew ones.
    val direction = LocalLayoutDirection.current
    val aligned = remember(style, direction) {
        if (style.textAlign != TextAlign.Unspecified) style
        else style.copy(textAlign = if (direction == LayoutDirection.Rtl) TextAlign.Right else TextAlign.Left)
    }
    BasicText(text, modifier, aligned, overflow = TextOverflow.Ellipsis, maxLines = lines, color = { color() })
}

@Composable
fun Label(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier, lines: Int = 1) =
    Label(text, style, modifier, lines) { color }
