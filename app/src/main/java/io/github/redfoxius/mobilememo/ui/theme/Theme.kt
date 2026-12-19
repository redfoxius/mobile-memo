package io.github.redfoxius.mobilememo.ui.theme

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

private val LightColors = lightColorScheme(
    primary = Color(0xFF7A5416),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDDB2),
    onPrimaryContainer = Color(0xFF291800),
    secondary = Color(0xFF6E5B40),
    tertiary = Color(0xFF2E7D32),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFF1BC73),
    onPrimary = Color(0xFF452B00),
    primaryContainer = Color(0xFF603F00),
    onPrimaryContainer = Color(0xFFFFDDB2),
    secondary = Color(0xFFDCC2A1),
    tertiary = Color(0xFF81C784),
)

@Composable
fun MobileMemoTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }
    MaterialTheme(colorScheme = colors, content = content)
}
