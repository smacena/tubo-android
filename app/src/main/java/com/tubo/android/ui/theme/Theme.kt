package com.tubo.android.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.tubo.android.R
import androidx.compose.ui.unit.sp

/**
 * Visual inspirado no Windows Phone (Metro): fundo preto, uma cor de destaque,
 * títulos grandes e finos em minúsculas, cantos retos.
 */
@Composable
fun TuboTheme(dark: Boolean, accent: Color, content: @Composable () -> Unit) {
    val colors = if (dark) {
        darkColorScheme(
            primary = accent,
            onPrimary = Color.White,
            secondary = accent,
            background = Color.Black,
            onBackground = Color.White,
            surface = Color.Black,
            onSurface = Color.White,
            surfaceVariant = Color(0xFF1F1F1F),
            onSurfaceVariant = Color(0xFFA0A0A0),
            surfaceContainer = Color(0xFF1F1F1F),
            surfaceContainerHigh = Color(0xFF2A2A2A),
            outline = Color(0xFF555555),
        )
    } else {
        lightColorScheme(
            primary = accent,
            onPrimary = Color.White,
            secondary = accent,
            background = Color.White,
            onBackground = Color.Black,
            surface = Color.White,
            onSurface = Color.Black,
            surfaceVariant = Color(0xFFE8E8E8),
            onSurfaceVariant = Color(0xFF666666),
            surfaceContainer = Color(0xFFF0F0F0),
            surfaceContainerHigh = Color(0xFFE5E5E5),
            outline = Color(0xFFAAAAAA),
        )
    }
    MaterialTheme(colorScheme = colors, typography = MetroTypography, content = content)
}

/**
 * Tubo Sans: a Selawik (fonte livre da Microsoft que lembra a Segoe UI do Windows Phone)
 * com alguns símbolos acrescentados. Renomeada porque a licença reserva o nome "Selawik".
 */
val TuboSans = FontFamily(
    Font(R.font.tubo_sans_light, FontWeight.Light),
    Font(R.font.tubo_sans_semilight, FontWeight.ExtraLight),
    Font(R.font.tubo_sans_regular, FontWeight.Normal),
    Font(R.font.tubo_sans_semibold, FontWeight.SemiBold),
    Font(R.font.tubo_sans_bold, FontWeight.Bold),
)

private val MetroTypography = Typography(
    displayLarge = TextStyle(fontFamily = TuboSans, fontSize = 56.sp, fontWeight = FontWeight.Light, letterSpacing = (-1).sp),
    displayMedium = TextStyle(fontFamily = TuboSans, fontSize = 44.sp, fontWeight = FontWeight.Light, letterSpacing = (-0.5).sp),
    headlineLarge = TextStyle(fontFamily = TuboSans, fontSize = 34.sp, fontWeight = FontWeight.Light),
    headlineMedium = TextStyle(fontFamily = TuboSans, fontSize = 28.sp, fontWeight = FontWeight.Light),
    titleLarge = TextStyle(fontFamily = TuboSans, fontSize = 21.sp, fontWeight = FontWeight.Normal),
    titleMedium = TextStyle(fontFamily = TuboSans, fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontFamily = TuboSans, fontSize = 17.sp),
    bodyMedium = TextStyle(fontFamily = TuboSans, fontSize = 15.sp),
    bodySmall = TextStyle(fontFamily = TuboSans, fontSize = 13.sp),
    labelLarge = TextStyle(fontFamily = TuboSans, fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontFamily = TuboSans, fontSize = 13.sp),
    labelSmall = TextStyle(fontFamily = TuboSans, fontSize = 12.sp),
)
