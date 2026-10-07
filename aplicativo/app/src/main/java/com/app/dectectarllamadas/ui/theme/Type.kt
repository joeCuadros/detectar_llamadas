package com.app.dectectarllamadas.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.googlefonts.Font
import androidx.compose.ui.text.googlefonts.GoogleFont
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.app.dectectarllamadas.R

private val provider = GoogleFont.Provider(
    providerAuthority = "com.google.android.gms.fonts",
    providerPackage = "com.google.android.gms",
    certificates = R.array.com_google_android_gms_fonts_certs,
)

private fun family(name: String, fallback: String, vararg weights: FontWeight): FontFamily {
    val google = GoogleFont(name)
    // Downloadable font first; the device family keeps text condensed/legible while offline.
    return FontFamily(weights.flatMap { w ->
        listOf(Font(googleFont = google, fontProvider = provider, weight = w),
            Font(DeviceFontFamilyName(fallback), weight = w))
    })
}

/** Display voice: bold condensed grotesque, like directory surnames. */
val DirectoryCondensed = family("Barlow Condensed", "sans-serif-condensed",
    FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold)

/** Body voice: regular grotesque, like directory listing details. */
val DirectoryBody = family("Barlow", "sans-serif",
    FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold)

private fun display(size: Int, line: Int, weight: FontWeight = FontWeight.Bold, tracking: Double = 0.0) = TextStyle(
    fontFamily = DirectoryCondensed, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp,
    letterSpacing = tracking.em)

private fun body(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontFamily = DirectoryBody, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, letterSpacing = 0.sp)

val Typography = Typography(
    displayLarge = display(56, 56, FontWeight.ExtraBold, -0.01),
    displayMedium = display(44, 46, FontWeight.ExtraBold, -0.005),
    displaySmall = display(36, 40),
    headlineLarge = display(32, 36),
    headlineMedium = display(28, 32),
    headlineSmall = display(24, 28, FontWeight.SemiBold),
    titleLarge = display(24, 28),
    titleMedium = display(20, 24, FontWeight.SemiBold, 0.01),
    titleSmall = display(17, 22, FontWeight.SemiBold, 0.02),
    bodyLarge = body(19, 28),
    bodyMedium = body(16, 23),
    bodySmall = body(14, 20),
    labelLarge = display(18, 22, FontWeight.Bold, 0.06),
    labelMedium = display(15, 18, FontWeight.SemiBold, 0.06),
    labelSmall = display(13, 16, FontWeight.SemiBold, 0.06),
)
