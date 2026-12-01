package org.erbeenjoyers.drinkwater

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Colors
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Shapes
import androidx.compose.material.Typography
import androidx.compose.material.darkColors
import androidx.compose.material.lightColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.russhwolf.settings.Settings
import drinkwater.composeapp.generated.resources.*
import org.jetbrains.compose.resources.Font
import org.jetbrains.compose.resources.StringResource

/** Light or dark, as the user picked under Appearance; [System] follows the phone or computer, also when it changes. */
enum class ThemeChoice(val label: StringResource) {
    System(Res.string.theme_system),
    Light(Res.string.theme_light),
    Dark(Res.string.theme_dark),
}

/** Keeps the [ThemeChoice] on the device, like the reminder settings: it belongs to the device, not the account. */
class ThemeStore(private val settings: Settings) {
    fun load(): ThemeChoice =
        settings.getStringOrNull(KEY)?.let { stored -> ThemeChoice.entries.firstOrNull { it.name == stored } } ?: ThemeChoice.System

    fun save(choice: ThemeChoice) {
        settings.putString(KEY, choice.name)
    }

    private companion object {
        const val KEY = "theme"
    }
}

/*
 * Water is the one colour that means something: what you have drunk, what is selected, what you can press. Everything
 * else is the cool grey-blue of still water (light) or water at night (dark). The background colours are repeated in
 * index.html and Android's themes.xml, which show them before Compose draws.
 */
private val LightColors = lightColors(
    primary = Color(0xFF1A73C9),
    primaryVariant = Color(0xFF0E5A9E),
    onPrimary = Color.White,
    secondary = Color(0xFF1A73C9),
    onSecondary = Color.White,
    background = Color(0xFFEEF3F5),
    onBackground = Color(0xFF0F2E3A),
    surface = Color.White,
    onSurface = Color(0xFF0F2E3A),
    error = Color(0xFFC0303C),
)

private val DarkColors = darkColors(
    primary = Color(0xFF5AB0F5),
    primaryVariant = Color(0xFF2F8FDB),
    onPrimary = Color(0xFF04233A),
    secondary = Color(0xFF5AB0F5),
    onSecondary = Color(0xFF04233A),
    background = Color(0xFF0B1A22),
    onBackground = Color(0xFFDCEAF0),
    surface = Color(0xFF132630),
    onSurface = Color(0xFFDCEAF0),
    error = Color(0xFFFF8A8F),
)

/** Shallow water: the empty part of a progress track, quiet controls, the water still to drink. */
val Colors.shallow: Color get() = if (isLight) Color(0xFFD3E7F6) else Color(0xFF1C3A4C)

/** Water that is there but not the point, e.g. days in the week chart that didn't reach the goal. */
val Colors.midWater: Color get() = if (isLight) Color(0xFF8DC0EA) else Color(0xFF2E5F80)

/** The sun on the water, kept for streaks, so that a streak is the one warm thing on screen. */
val Colors.sun: Color get() = if (isLight) Color(0xFFE39B00) else Color(0xFFFFC145)

/**
 * Water on the inverted colours of a snackbar, which is light in the dark theme and dark in the light one: the other
 * theme's water, which is made for that background.
 */
val Colors.invertedWater: Color get() = if (isLight) DarkColors.primary else LightColors.primary

/** Text that explains rather than informs: units, times, hints. */
val Colors.muted: Color get() = onSurface.copy(alpha = if (isLight) 0.62f else 0.66f)

/** Three steps of roundness: controls, groups of rows, and the drink screen's tank. */
private val DrinkWaterShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
)

/**
 * Fredoka, round like a drop, for numbers and headings; Figtree, plain and readable, for everything else. The scale
 * steps by about a quarter: 12, 14, 16, 20, 24, 30, 40, 56.
 */
@Composable
private fun drinkWaterTypography(): Typography {
    val display = FontFamily(
        Font(Res.font.fredoka, FontWeight.Normal),
        Font(Res.font.fredoka, FontWeight.Medium),
        Font(Res.font.fredoka, FontWeight.SemiBold),
    )
    val text = FontFamily(
        Font(Res.font.figtree, FontWeight.Normal),
        Font(Res.font.figtree, FontWeight.Medium),
        Font(Res.font.figtree, FontWeight.SemiBold),
        Font(Res.font.figtree, FontWeight.Bold),
    )
    fun heading(size: Int, weight: FontWeight = FontWeight.SemiBold) =
        TextStyle(fontFamily = display, fontWeight = weight, fontSize = size.sp, lineHeight = (size * 1.15f).sp)
    return Typography(
        defaultFontFamily = text,
        h1 = heading(56),
        h2 = heading(40),
        h3 = heading(30),
        h4 = heading(24),
        h5 = heading(20),
        h6 = heading(17, FontWeight.Medium),
        subtitle1 = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
        subtitle2 = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
        body1 = TextStyle(fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 23.sp),
        body2 = TextStyle(fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
        button = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 15.sp, letterSpacing = 0.1.sp),
        caption = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.2.sp),
        overline = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 12.sp, letterSpacing = 0.4.sp),
    )
}

@Composable
fun DrinkWaterTheme(choice: ThemeChoice, content: @Composable () -> Unit) {
    val dark = when (choice) {
        ThemeChoice.System -> isSystemInDarkTheme()
        ThemeChoice.Light -> false
        ThemeChoice.Dark -> true
    }
    MaterialTheme(
        colors = if (dark) DarkColors else LightColors,
        typography = drinkWaterTypography(),
        shapes = DrinkWaterShapes,
        content = content,
    )
}
