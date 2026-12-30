package app.podcatcher.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import app.podcatcher.data.ThemeMode

/** The app's accent blue, also the launcher icon's background (res/values/colors.xml). */
val LightningBlue = Color(0xFF1E9BFF)

/** Text on [LightningBlue]: a very dark navy, which reads far better on it than white. */
val OnLightningBlue = Color(0xFF001A33)

/** Title and icons on Home's blue banner, in both themes. White is too faint on it to read easily. */
val OnBanner = Color.Black

/** Whether the app is showing its dark theme, which can differ from the phone's. */
val LocalDarkTheme = staticCompositionLocalOf { false }

@Composable
fun PodcatcherTheme(mode: ThemeMode = ThemeMode.SYSTEM, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val context = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme(primary = Color(0xFFC9B8FF))
        else -> lightColorScheme(primary = Color(0xFF5B3CC4))
    }
    CompositionLocalProvider(LocalDarkTheme provides dark) { MaterialTheme(colorScheme = scheme, content = content) }
}
