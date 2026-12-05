package com.homedeck.ui

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.homedeck.R

/** Inter (OFL, bundled variable font) — the app's single typeface. */
@OptIn(ExperimentalTextApi::class)
val Inter = FontFamily(
    listOf(300, 400, 500, 600, 700).map { w ->
        Font(R.font.inter, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
    },
)

/** Material typography with every style switched to Inter. */
val InterTypography: Typography = Typography().run {
    fun TextStyle.inter() = copy(fontFamily = Inter)
    Typography(
        displayLarge.inter(), displayMedium.inter(), displaySmall.inter(),
        headlineLarge.inter(), headlineMedium.inter(), headlineSmall.inter(),
        titleLarge.inter(), titleMedium.inter(), titleSmall.inter(),
        bodyLarge.inter(), bodyMedium.inter(), bodySmall.inter(),
        labelLarge.inter(), labelMedium.inter(), labelSmall.inter(),
    )
}
