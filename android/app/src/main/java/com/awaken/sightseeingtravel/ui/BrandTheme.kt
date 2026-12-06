package com.awaken.sightseeingtravel.ui

import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Shared colors sampled from the Dấu Viễn Du cream-and-rust app mark. */
object BrandColors {
    val Primary = Color(0xFF622821)
    val PrimaryDeep = Color(0xFF3F1D18)
    val Terracotta = Color(0xFF9A4333)
    val Cream = Color(0xFFF6DCAD)
    val Paper = Color(0xFFFFF9F0)
    val Surface = Color(0xFFFFFCF7)
    val Sand = Color(0xFFF1E4CD)
    val Border = Color(0xFFE3D1B8)
    val Text = Color(0xFF2D211D)
    val MutedText = Color(0xFF75655C)
    val Error = Color(0xFF9A352B)
    val CameraPanel = Color(0xF23F1D18)
}

private val systemTypography = Typography()
internal val SightseeingTypography = Typography(
    titleLarge = systemTypography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = systemTypography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    bodyLarge = systemTypography.bodyLarge.copy(fontSize = 17.sp, lineHeight = 24.sp),
    bodyMedium = systemTypography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 21.sp),
    labelLarge = systemTypography.labelLarge.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
)

internal val SightseeingShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

val SightseeingColorScheme = lightColorScheme(
    primary = BrandColors.Primary,
    onPrimary = BrandColors.Paper,
    primaryContainer = BrandColors.Cream,
    onPrimaryContainer = BrandColors.PrimaryDeep,
    secondary = BrandColors.Terracotta,
    onSecondary = BrandColors.Paper,
    secondaryContainer = BrandColors.Sand,
    onSecondaryContainer = BrandColors.PrimaryDeep,
    tertiary = BrandColors.Cream,
    onTertiary = BrandColors.PrimaryDeep,
    background = BrandColors.Paper,
    onBackground = BrandColors.Text,
    surface = BrandColors.Surface,
    onSurface = BrandColors.Text,
    surfaceVariant = BrandColors.Sand,
    surfaceContainerLowest = BrandColors.Surface,
    surfaceContainerLow = BrandColors.Paper,
    surfaceContainer = BrandColors.Paper,
    surfaceContainerHigh = BrandColors.Sand,
    surfaceContainerHighest = BrandColors.Sand,
    onSurfaceVariant = BrandColors.MutedText,
    outline = BrandColors.Border,
    outlineVariant = BrandColors.Border,
    error = BrandColors.Error,
    onError = BrandColors.Paper
)
