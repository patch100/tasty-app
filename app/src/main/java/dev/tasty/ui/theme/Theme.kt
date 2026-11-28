package dev.tasty.ui.theme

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

val Nope = Color(0xFFE53935)
val Like = Color(0xFF43A047)
val Love = Color(0xFFE91E63)
val Meh = Color(0xFF78909C)

private val Light = lightColorScheme(
    primary = Color(0xFFE0474C),
    secondary = Color(0xFF00897B),
    background = Color(0xFFFFFBF7),
    surface = Color(0xFFFFFBF7),
)
private val Dark = darkColorScheme(
    primary = Color(0xFFFF8A80),
    secondary = Color(0xFF4DB6AC),
)

@Composable
fun TastyTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> Dark
        else -> Light
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
