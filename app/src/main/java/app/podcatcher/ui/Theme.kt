package app.podcatcher.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/** The app's accent blue, also the launcher icon's background (res/values/colors.xml). */
val LightningBlue = Color(0xFF1E9BFF)

/** Text on [LightningBlue]: a very dark navy, which reads far better on it than white. */
val OnLightningBlue = Color(0xFF001A33)

@Composable
fun PodcatcherTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme(primary = Color(0xFFC9B8FF))
        else -> lightColorScheme(primary = Color(0xFF5B3CC4))
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
