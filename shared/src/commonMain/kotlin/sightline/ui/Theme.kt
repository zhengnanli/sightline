package sightline.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.withSaveLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.jetbrains.compose.resources.Font
import sightline.camera.Setting
import sightline.language
import sightline.resources.Res
import sightline.resources.lens

/** The colors of the screens. The grays are almost neutral, so that the eye sees the colors of the picture as they are. */
class Tints(
    val back: Color, val panel: Color, val raised: Color, val line: Color,
    /** The choice in a row of choices. */
    val thumb: Color,
    val ink: Color, val dim: Color, val faint: Color,
    /** For words, lines and icons. [fill] is the ground of the main button, with black words on it. */
    val accent: Color, val fill: Color,
    val record: Color, val good: Color,
    /** Behind text on the picture, with a fine edge. */
    val glass: Color, val darkGlass: Color, val edge: Color, val dimOnGlass: Color,
    /** What floats above a screen: menus, notes and bars. */
    val bar: Color,
)

/** The dark colors of iOS. The photos, the editor and what lies on the live picture always have them: brightness beside a picture changes how the eye sees it. */
val darkTints = Tints(
    back = Color.Black, panel = Color(0xFF1C1C1E), raised = Color(0xFF2C2C2E), line = Color(0xFF38383A), thumb = Color(0xFF636366),
    ink = Color.White, dim = Color(0xFF98989F), faint = Color(0xFF636366), accent = Color(0xFFFFD60A), fill = Color(0xFFFFD60A),
    record = Color(0xFFFF453A), good = Color(0xFF30D158),
    glass = Color(0x8C000000), darkGlass = Color(0xAD000000), edge = Color(0x47FFFFFF), dimOnGlass = Color(0xCCFFFFFF), bar = Color(0xF52C2C2E),
)

/** The light colors of iOS. Words in yellow would be too pale on white, so they are brown. */
val lightTints = Tints(
    back = Color(0xFFF2F2F7), panel = Color.White, raised = Color(0xFFE5E5EA), line = Color(0xFFDCDCE0), thumb = Color.White,
    ink = Color.Black, dim = Color(0xFF636366), faint = Color(0xFFAEAEB2), accent = Color(0xFF855800), fill = Color(0xFFFFD60A),
    record = Color(0xFFD70015), good = Color(0xFF1E7A34),
    glass = Color(0xD9FFFFFF), darkGlass = Color(0xF2FFFFFF), edge = Color(0x29000000), dimOnGlass = Color(0xFF636366), bar = Color(0xFAFFFFFF),
)

/** For the night. [onlyRed] makes red of their brightness, and red is hard to read, so they differ less than the dark ones. */
val nightTints = Tints(
    back = Color.Black, panel = Color(0xFF242424), raised = Color(0xFF383838), line = Color(0xFF505050), thumb = Color(0xFF787878),
    ink = Color(0xFFE6E6E6), dim = Color(0xFFB4B4B4), faint = Color(0xFF8C8C8C), accent = Color.White, fill = Color(0xFFC8C8C8),
    record = Color(0xFF8C8C8C), good = Color(0xFFC8C8C8),
    glass = Color(0xA6000000), darkGlass = Color(0xBF000000), edge = Color(0x40FFFFFF), dimOnGlass = Color(0xFFC8C8C8), bar = Color(0xF52C2C2C),
)

/** Makes a dark red of all colors: what comes out has no green and no blue. */
private val red = Paint().apply {
    colorFilter = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(0.30f, 0.42f, 0.10f, 0f, 0f) + FloatArray(10) + floatArrayOf(0f, 0f, 0f, 1f, 0f)))
}

fun Modifier.onlyRed() = drawWithContent { drawContext.canvas.withSaveLayer(Rect(Offset.Zero, size), red) { drawContent() } }

val LocalTint = staticCompositionLocalOf { darkTints }
val Tint: Tints @Composable @ReadOnlyComposable get() = LocalTint.current

/** What lies on a picture. */
@Composable
fun OnPicture(content: @Composable () -> Unit) = CompositionLocalProvider(LocalTint provides if (Tint === nightTints) nightTints else darkTints, content = content)

/** The font is the one of the system, so it is San Francisco on an iPhone. With [shrink], long words get smaller letters. */
@Composable
fun Words(
    text: String, modifier: Modifier = Modifier, size: Int = 16, color: Color = Tint.ink, weight: FontWeight = FontWeight.Normal,
    lines: Int = Int.MAX_VALUE, align: TextAlign = TextAlign.Start, shrink: Boolean = false, font: FontFamily? = null,
) = BasicText(
    text, modifier, maxLines = lines, overflow = TextOverflow.Ellipsis, autoSize = if (shrink) TextAutoSize.StepBased(minOf(10f, size * 0.8f).sp, size.sp) else null,
    style = wordStyle(size, weight, font).copy(color = color, textAlign = align),
)

fun wordStyle(size: Int, weight: FontWeight, font: FontFamily?) = TextStyle(
    fontSize = size.sp, lineHeight = (size * 1.3f).sp, fontWeight = weight, fontFamily = font,
    fontSynthesis = if (font == null) null else FontSynthesis.None, // the engraved digits have one weight
    fontFeatureSettings = "tnum", // digits of one width, so that the numbers do not jump
    localeList = LocaleList(language.code), // Chinese and Japanese draw some characters in different ways
)

/** The aperture reads as on an old lens: an italic f, and digits as an engraver cuts them. Null is the font of the system. */
@Composable
fun fontOf(setting: Setting?): FontFamily? = if (setting == Setting.Aperture) FontFamily(Font(Res.font.lens)) else null

@Composable
fun Glyph(icon: ImageVector, name: String?, modifier: Modifier = Modifier, size: Dp = 24.dp, color: Color = Tint.ink) =
    Image(icon, name, modifier.size(size), colorFilter = ColorFilter.tint(color))

/** Icons as lines on a square of 24. */
object Icons {
    val connect = icon("M3.5 9.2a12.2 12.2 0 0 1 17 0 M6.7 12.7a7.5 7.5 0 0 1 10.6 0 M9.8 16a3.2 3.2 0 0 1 4.4 0 M12 19v.1")
    val view = icon("M3.5 8V6.5a2 2 0 0 1 2-2H7 M20.5 8V6.5a2 2 0 0 0-2-2H17 M3.5 16v1.5a2 2 0 0 0 2 2H7 M20.5 16v1.5a2 2 0 0 1-2 2H17 M12 8.8a3.2 3.2 0 1 0 0 6.4a3.2 3.2 0 1 0 0-6.4")
    val control = icon(
        "M3.5 7h8 M16.5 7h4 M14 4.5a2.5 2.5 0 1 0 0 5a2.5 2.5 0 1 0 0-5 " +
            "M3.5 17h4 M12.5 17h8 M10 14.5a2.5 2.5 0 1 0 0 5a2.5 2.5 0 1 0 0-5",
    )
    val recipes = icon("M12 3.5a8.5 8.5 0 0 0 0 17c1.7 0 2.1-1.1 1.6-2.3c-.6-1.5 .3-2.7 1.9-2.7h1.9a3.1 3.1 0 0 0 3.1-3.1C20.5 7.2 16.7 3.5 12 3.5z M7.7 12.5v.1 M9.3 8.6v.1 M13.2 7.3v.1 M16.6 9.9v.1")
    val gallery = icon("M6 5h12a2.5 2.5 0 0 1 2.5 2.5v9A2.5 2.5 0 0 1 18 19H6a2.5 2.5 0 0 1-2.5-2.5v-9A2.5 2.5 0 0 1 6 5z M4 16.5l4.6-4.4 4.2 4 2.6-2.3 4.6 3.9 M15.6 9.2v.1")
    val settings = icon(gear() + " M12 8.9a3.1 3.1 0 1 0 0 6.2a3.1 3.1 0 1 0 0-6.2")
    val eye = icon("M2.5 12S6 6 12 6s9.5 6 9.5 6S18 18 12 18s-9.5-6-9.5-6z M12 9.5a2.5 2.5 0 1 0 0 5a2.5 2.5 0 1 0 0-5")
    val eyeOff = icon("M2.5 12S6 6 12 6s9.5 6 9.5 6S18 18 12 18s-9.5-6-9.5-6z M4.5 19.5l15-15")
    val check = icon("M5 12.5l4.5 4.5L19 7.5", 2.4f)
    val play = icon("M8 5.5v13l10.5-6.5z")
    val back = icon("M14.5 5l-7 7 7 7", 2.2f)
    val forward = icon("M9.5 6l6 6-6 6", 2.2f)
    val trash = icon("M4.5 7h15 M9.5 7V5a1 1 0 0 1 1-1h3a1 1 0 0 1 1 1v2 M6.5 7l.8 11.6a1.5 1.5 0 0 0 1.5 1.4h6.4a1.5 1.5 0 0 0 1.5-1.4L17.5 7 M10.3 10.8v5.4 M13.7 10.8v5.4")
    val share = icon("M12 14.5V3.8 M8.3 7.3L12 3.6l3.7 3.7 M8 10.5H6.5V20h11v-9.5H16")
    val turn = icon("M7 10.5h8.5V20H7z M10 4.2L7.2 6.6 10 9 M7.6 6.6H14a5 5 0 0 1 5 5v.6")
    val timer = icon("M12 6.6a7 7 0 1 0 0 14a7 7 0 1 0 0-14 M12 13.6V9.8 M9.8 3.4h4.4")
    val close = icon("M6.5 6.5l11 11 M17.5 6.5l-11 11", 2.2f)
    val upDown = icon("M8 9.5l4-4 4 4 M8 14.5l4 4 4-4", 2f)

    /** Eight teeth: each one goes out, along, and in again. */
    private fun gear(): String {
        val points = (0 until 8).flatMap { tooth ->
            listOf(-0.27 to 7.0, -0.17 to 9.4, 0.17 to 9.4, 0.27 to 7.0).map { (turn, far) ->
                val angle = tooth * PI / 4 + turn
                "${(12 + far * sin(angle)).toFloat()} ${(12 - far * cos(angle)).toFloat()}"
            }
        }
        return "M" + points.joinToString("L") + "z"
    }

    private fun icon(path: String, width: Float = 1.7f) =
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(
                addPathNodes(path), stroke = SolidColor(Color.White), strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            ).build()
}
