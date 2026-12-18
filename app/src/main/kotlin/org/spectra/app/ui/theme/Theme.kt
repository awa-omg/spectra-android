package org.spectra.app.ui.theme

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class Accent(val seed: Color) {
    SLATE(Color(0xFF4F5570)),
    FOREST(Color(0xFF3F6B4F)),
    CLAY(Color(0xFFA4553B)),
    SKY(Color(0xFF2F6DB5)),
    PLUM(Color(0xFF6B4FA0)),
    ROSE(Color(0xFFB03A6B)),
}

object Appearance {
    private const val FILE = "appearance"
    private const val KEY_MODE = "mode"
    private const val KEY_ACCENT = "accent"
    private const val KEY_DYNAMIC = "dynamic"

    private val mode = MutableStateFlow(ThemeMode.SYSTEM)
    private val accent = MutableStateFlow(Accent.SLATE)
    private val dynamic = MutableStateFlow(false)
    private var prefs: SharedPreferences? = null

    val themeMode: StateFlow<ThemeMode> = mode.asStateFlow()
    val accentColor: StateFlow<Accent> = accent.asStateFlow()
    val dynamicColor: StateFlow<Boolean> = dynamic.asStateFlow()

    fun load(context: Context) {
        val store = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        prefs = store
        mode.value = ThemeMode.entries.firstOrNull { it.name == store.getString(KEY_MODE, null) } ?: ThemeMode.SYSTEM
        accent.value = Accent.entries.firstOrNull { it.name == store.getString(KEY_ACCENT, null) } ?: Accent.SLATE
        dynamic.value = store.getBoolean(KEY_DYNAMIC, false)
    }

    fun setMode(value: ThemeMode) {
        mode.value = value
        prefs?.edit()?.putString(KEY_MODE, value.name)?.apply()
    }

    fun setAccent(value: Accent) {
        accent.value = value
        prefs?.edit()?.putString(KEY_ACCENT, value.name)?.apply()
    }

    fun setDynamic(value: Boolean) {
        dynamic.value = value
        prefs?.edit()?.putBoolean(KEY_DYNAMIC, value)?.apply()
    }
}

private fun lightScheme(seed: Color): ColorScheme = lightColorScheme(
    primary = seed,
    onPrimary = Color(0xFFFBFAF7),
    primaryContainer = lerp(seed, Color.White, 0.8f),
    onPrimaryContainer = lerp(seed, Color.Black, 0.6f),
    secondary = Color(0xFF66625B),
    onSecondary = Color(0xFFFBFAF7),
    secondaryContainer = Color(0xFFE7E3DA),
    onSecondaryContainer = Color(0xFF1F1E1B),
    tertiary = Color(0xFF3F6B4F),
    onTertiary = Color(0xFFFBFAF7),
    background = Color(0xFFF2F0EA),
    onBackground = Color(0xFF1F1E1B),
    surface = Color(0xFFFBFAF7),
    onSurface = Color(0xFF1F1E1B),
    surfaceVariant = Color(0xFFE7E3DA),
    onSurfaceVariant = Color(0xFF66625B),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F5F0),
    surfaceContainer = Color(0xFFFBFAF7),
    surfaceContainerHigh = Color(0xFFEBE8E0),
    surfaceContainerHighest = Color(0xFFE4E0D6),
    outline = Color(0xFFCBC6BB),
    outlineVariant = Color(0xFFDDD8CD),
    error = Color(0xFF9A3B32),
    onError = Color(0xFFFBFAF7),
)

private fun darkScheme(seed: Color): ColorScheme = darkColorScheme(
    primary = lerp(seed, Color.White, 0.45f),
    onPrimary = Color(0xFF1A1A18),
    primaryContainer = lerp(seed, Color.Black, 0.55f),
    onPrimaryContainer = lerp(seed, Color.White, 0.85f),
    secondary = Color(0xFFA39E93),
    onSecondary = Color(0xFF1A1A18),
    secondaryContainer = Color(0xFF2A2925),
    onSecondaryContainer = Color(0xFFEAE6DD),
    tertiary = Color(0xFF8FB89A),
    onTertiary = Color(0xFF1A1A18),
    background = Color(0xFF131312),
    onBackground = Color(0xFFEAE6DD),
    surface = Color(0xFF1C1C19),
    onSurface = Color(0xFFEAE6DD),
    surfaceVariant = Color(0xFF2A2925),
    onSurfaceVariant = Color(0xFFA39E93),
    surfaceContainerLowest = Color(0xFF0E0E0D),
    surfaceContainerLow = Color(0xFF171714),
    surfaceContainer = Color(0xFF1C1C19),
    surfaceContainerHigh = Color(0xFF242420),
    surfaceContainerHighest = Color(0xFF2E2D28),
    outline = Color(0xFF4A4840),
    outlineVariant = Color(0xFF3A3832),
    error = Color(0xFFD08A80),
    onError = Color(0xFF1A1A18),
)

private val SpectraShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun SpectraTheme(content: @Composable () -> Unit) {
    val mode by Appearance.themeMode.collectAsState()
    val accent by Appearance.accentColor.collectAsState()
    val dynamic by Appearance.dynamicColor.collectAsState()
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val context = LocalContext.current
    val scheme = when {
        dynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkScheme(accent.seed)
        else -> lightScheme(accent.seed)
    }
    val view = LocalView.current
    DisposableEffect(dark, view) {
        val window = (view.context as? Activity)?.window
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
        onDispose {}
    }
    MaterialTheme(colorScheme = scheme, shapes = SpectraShapes, content = content)
}
