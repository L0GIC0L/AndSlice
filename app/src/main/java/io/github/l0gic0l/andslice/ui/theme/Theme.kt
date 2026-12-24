package io.github.l0gic0l.andslice.ui.theme

import android.content.Context
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import io.github.l0gic0l.andslice.data.AccentColor
import io.github.l0gic0l.andslice.data.Contrast
import io.github.l0gic0l.andslice.data.MotionStyle
import io.github.l0gic0l.andslice.data.PaletteStyle
import io.github.l0gic0l.andslice.data.ThemeMode
import io.github.l0gic0l.andslice.data.UiPrefs
import io.github.l0gic0l.andslice.ui.adaptive.Fold
import io.github.l0gic0l.andslice.ui.adaptive.LocalFold
import io.github.l0gic0l.andslice.ui.adaptive.rememberFold
import io.github.l0gic0l.andslice.ui.motion.AnimationSpeed

private val LightColors = lightColorScheme(
    primary = Color(0xFF3A5BA9),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDAE2FF),
    onPrimaryContainer = Color(0xFF001946),
    secondary = Color(0xFF575E71),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDBE2F9),
    onSecondaryContainer = Color(0xFF141B2C),
    tertiary = Color(0xFF8B5000),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFDCBE),
    onTertiaryContainer = Color(0xFF2C1600),
    background = Color(0xFFFAF8FF),
    surface = Color(0xFFFAF8FF),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFB1C5FF),
    onPrimary = Color(0xFF002C70),
    primaryContainer = Color(0xFF1D438F),
    onPrimaryContainer = Color(0xFFDAE2FF),
    secondary = Color(0xFFBFC6DC),
    onSecondary = Color(0xFF293041),
    secondaryContainer = Color(0xFF3F4759),
    onSecondaryContainer = Color(0xFFDBE2F9),
    tertiary = Color(0xFFFFB870),
    onTertiary = Color(0xFF4A2800),
    tertiaryContainer = Color(0xFF6A3B00),
    onTertiaryContainer = Color(0xFFFFDCBE),
    background = Color(0xFF121318),
    surface = Color(0xFF121318),
)

/** The whole app in the look chosen in Settings, with its animations at the speed chosen there. */
@Composable
fun AppLook(prefs: UiPrefs, fold: Fold = rememberFold(), content: @Composable () -> Unit) {
    SideEffect { AnimationSpeed.user = prefs.motionSpeed.factor }
    AndSliceTheme(prefs) {
        SystemBarIcons()
        CompositionLocalProvider(LocalFold provides fold, content = content)
    }
}

/** Android picks the color of the icons in its bars by its own theme, which is not always the app's. */
@Composable
private fun SystemBarIcons() {
    val view = LocalView.current
    val dark = LocalDark.current
    val activity = LocalActivity.current
    LaunchedEffect(activity, dark, LocalConfiguration.current) {
        val window = activity?.window ?: return@LaunchedEffect
        WindowCompat.getInsetsController(window, view).run { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
    }
}

/** The app's theme as set in Settings, for the whole app. */
@Composable
fun AndSliceTheme(prefs: UiPrefs, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalPrefs provides prefs) {
        AndSliceTheme(
            mode = prefs.theme, dynamicColor = prefs.dynamicColor, pureBlack = prefs.pureBlack, accentHue = prefs.accentHue, own = prefs.accent.own,
            palette = prefs.palette, contrast = prefs.contrast, corners = prefs.corners.factor, bouncy = prefs.motion == MotionStyle.BOUNCY,
            content = content,
        )
    }
}

@Composable
fun AndSliceTheme(
    mode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColor: Boolean = true,
    pureBlack: Boolean = false,
    /** Degrees to turn the built-in palette round the colour wheel; not used with wallpaper colours. */
    accentHue: Float = 0f,
    /** The app's own palette in place of the built-in one. */
    own: Boolean = false,
    palette: PaletteStyle = PaletteStyle.VIBRANT,
    contrast: Contrast = Contrast.NORMAL,
    /** Rounding of every card and button relative to the default. */
    corners: Float = 1f,
    /** Springs that overshoot (Material's expressive motion) or glide to a stop (its standard motion). */
    bouncy: Boolean = true,
    content: @Composable () -> Unit,
) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val context = LocalContext.current
    val wallpaper = remember(dark, dynamicColor, context, LocalConfiguration.current) { if (dynamicColor) wallpaperScheme(context, dark) else null }
    val scheme = remember(wallpaper, dark, pureBlack, accentHue, own, palette, contrast) {
        (wallpaper ?: builtInScheme(dark, accentHue, own)).styled(palette, dark).let { if (dark && pureBlack) it.blackened() else it }.contrasted(contrast, dark)
    }
    CompositionLocalProvider(LocalCorners provides corners, LocalDark provides dark) {
        MaterialTheme(
            colorScheme = animateColorScheme(scheme),
            motionScheme = if (bouncy) MotionScheme.expressive() else MotionScheme.standard(),
            shapes = remember(corners) { scaledShapes(corners) },
            content = content,
        )
    }
}

/** Null where the phone has no colours to give. */
private fun wallpaperScheme(context: Context, dark: Boolean): ColorScheme? =
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) null else if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)

/** The app's own colours, turned to an accent, for phones without wallpaper colours or with them switched off. */
fun builtInScheme(dark: Boolean, accentHue: Float, own: Boolean = false): ColorScheme =
    if (own) (if (dark) OwnDarkColors else OwnLightColors) else (if (dark) DarkColors else LightColors).rotateHue(accentHue)

/** Rounding set in Settings, as a factor on every corner; see [corner]. */
val LocalCorners = staticCompositionLocalOf { 1f }

/** Whether the dark theme is on, whoever chose it. */
val LocalDark = staticCompositionLocalOf { false }

/** The preferences, for parts far below the view model. */
val LocalPrefs = staticCompositionLocalOf { UiPrefs() }

/** A rounded corner of [size], scaled by the Corners setting. */
@Composable
@ReadOnlyComposable
fun corner(size: Dp): RoundedCornerShape = RoundedCornerShape(size * LocalCorners.current)

/** Material's corner sizes, scaled. */
private fun scaledShapes(factor: Float): Shapes {
    fun r(size: Int) = RoundedCornerShape((size * factor).dp)
    return Shapes(
        extraSmall = r(4), small = r(8), medium = r(12), large = r(16), extraLarge = r(28),
        largeIncreased = r(20), extraLargeIncreased = r(32), extraExtraLarge = r(48),
    )
}

/** The color of the swatch for [accent]. */
fun accentSwatch(accent: AccentColor): Color = if (accent.own) OwnLightColors.primary else accentSwatch(accent.hueShift)

/** The primary colour of the built-in palette turned by [hueShift], for colour swatches. */
fun accentSwatch(hueShift: Float): Color = LightColors.primary.tuned(hueShift, 1.7f)

/** Theme changes fade between colours instead of snapping. */
@Composable
private fun animateColorScheme(target: ColorScheme): ColorScheme {
    val spec = tween<Color>(400)
    @Composable
    fun a(c: Color) = animateColorAsState(c, spec, label = "scheme").value
    return target.copy(
        primary = a(target.primary),
        onPrimary = a(target.onPrimary),
        primaryContainer = a(target.primaryContainer),
        onPrimaryContainer = a(target.onPrimaryContainer),
        secondary = a(target.secondary),
        onSecondary = a(target.onSecondary),
        secondaryContainer = a(target.secondaryContainer),
        onSecondaryContainer = a(target.onSecondaryContainer),
        tertiary = a(target.tertiary),
        onTertiary = a(target.onTertiary),
        tertiaryContainer = a(target.tertiaryContainer),
        onTertiaryContainer = a(target.onTertiaryContainer),
        background = a(target.background),
        onBackground = a(target.onBackground),
        surface = a(target.surface),
        onSurface = a(target.onSurface),
        surfaceVariant = a(target.surfaceVariant),
        onSurfaceVariant = a(target.onSurfaceVariant),
        outline = a(target.outline),
        outlineVariant = a(target.outlineVariant),
        surfaceContainerLowest = a(target.surfaceContainerLowest),
        surfaceContainerLow = a(target.surfaceContainerLow),
        surfaceContainer = a(target.surfaceContainer),
        surfaceContainerHigh = a(target.surfaceContainerHigh),
        surfaceContainerHighest = a(target.surfaceContainerHighest),
        error = a(target.error),
        errorContainer = a(target.errorContainer),
        onErrorContainer = a(target.onErrorContainer),
    )
}
