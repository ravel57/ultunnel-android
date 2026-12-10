package ru.ravel.ultunnel.compose.theme

import android.app.Activity
import android.content.Context
import android.os.Build
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import ru.ravel.ultunnel.R

enum class Appearance(val nightMode: Int, @StringRes val title: Int) {
    SYSTEM(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, R.string.appearance_system),
    LIGHT(AppCompatDelegate.MODE_NIGHT_NO, R.string.appearance_light),
    DARK(AppCompatDelegate.MODE_NIGHT_YES, R.string.appearance_dark);

    fun save(context: Context) {
        preferences(context).edit().putString(KEY, name).apply()
        AppCompatDelegate.setDefaultNightMode(nightMode)
    }

    companion object {
        private const val KEY = "appearance"

        fun load(context: Context): Appearance {
            val saved = preferences(context).getString(KEY, null)
            return entries.firstOrNull { it.name == saved } ?: SYSTEM
        }

        private fun preferences(context: Context) =
            context.getSharedPreferences("ui_preferences", Context.MODE_PRIVATE)
    }
}

private val DarkColorScheme =
    darkColorScheme(
        primary = SingBoxPrimary,
        secondary = SingBoxPrimaryLight,
        tertiary = LogBlue,
    )

private val LightColorScheme =
    lightColorScheme(
        primary = SingBoxPrimary,
        secondary = SingBoxPrimaryDark,
        tertiary = LogBlue,
    )

@Immutable
data class StatusColors(
    val good: Color,
    val medium: Color,
    val bad: Color,
    val info: Color,
)

private val DarkStatusColors =
    StatusColors(
        good = Color(0xFF7CB89E),
        medium = Color(0xFFD3A45E),
        bad = Color(0xFFDB8A62),
        info = Color(0xFF8FB4D6),
    )

private val LightStatusColors =
    StatusColors(
        good = Color(0xFF3D8168),
        medium = Color(0xFFA8742F),
        bad = Color(0xFFC25E32),
        info = Color(0xFF4A7BA6),
    )

val LocalStatusColors = staticCompositionLocalOf { LightStatusColors }

@Composable
fun Theme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    // Dynamic color is available on Android 12+
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme =
        when {
            dynamicColor && Build.VERSION.SDK_INT >= 31 -> {
                val context = LocalContext.current
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }

            darkTheme -> DarkColorScheme
            else -> LightColorScheme
        }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    CompositionLocalProvider(LocalStatusColors provides if (darkTheme) DarkStatusColors else LightStatusColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = Shapes,
            content = content,
        )
    }
}
