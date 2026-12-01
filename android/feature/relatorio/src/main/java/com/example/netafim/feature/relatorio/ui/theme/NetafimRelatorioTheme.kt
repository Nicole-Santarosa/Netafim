package com.example.netafim.feature.relatorio.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object NetafimCoresOficiais {
    val AzulMeiaNoite = Color(0xFF181F4E)
    val AzulIrrigacao = Color(0xFF3B98FF)
    val Creme = Color(0xFFFFFBEB)

    val AmareloGraos = Color(0xFFFFBC03)
    val AzulVarejo = Color(0xFF89C1FF)
    val LaranjaCitros = Color(0xFFEF6C00)
    val VermelhoCacau = Color(0xFFC34121)
    val MarromCafe = Color(0xFF592724)
    val VerdeCana = Color(0xFF96CC2F)

    val SuperficieClara = Color(0xFFFFFFFF)
    val SuperficieVarianteClara = Color(0xFFF5F7FC)
    val BordaClara = Color(0xFFD0D7E6)
}

private val EsquemaClaroNetafim = lightColorScheme(
    primary = NetafimCoresOficiais.AzulIrrigacao,
    onPrimary = Color.White,
    primaryContainer = NetafimCoresOficiais.AzulVarejo,
    onPrimaryContainer = NetafimCoresOficiais.AzulMeiaNoite,
    secondary = NetafimCoresOficiais.AzulMeiaNoite,
    onSecondary = NetafimCoresOficiais.Creme,
    secondaryContainer = NetafimCoresOficiais.Creme,
    onSecondaryContainer = NetafimCoresOficiais.AzulMeiaNoite,
    tertiary = NetafimCoresOficiais.VerdeCana,
    onTertiary = NetafimCoresOficiais.AzulMeiaNoite,
    background = NetafimCoresOficiais.Creme,
    onBackground = NetafimCoresOficiais.AzulMeiaNoite,
    surface = NetafimCoresOficiais.SuperficieClara,
    onSurface = NetafimCoresOficiais.AzulMeiaNoite,
    surfaceVariant = NetafimCoresOficiais.SuperficieVarianteClara,
    onSurfaceVariant = NetafimCoresOficiais.MarromCafe,
    outline = NetafimCoresOficiais.BordaClara,
    error = NetafimCoresOficiais.VermelhoCacau,
    onError = Color.White,
    errorContainer = Color(0xFFFDECE8),
    onErrorContainer = NetafimCoresOficiais.VermelhoCacau
)

val TipografiaNetafim = Typography(
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        color = NetafimCoresOficiais.AzulMeiaNoite
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        color = NetafimCoresOficiais.AzulMeiaNoite
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 18.sp
    )
)

// Estilo auxiliar para citações ou relatos de campo (fonte secundária conceitual PF Reminder).
val EstiloRelatoCampo = TextStyle(
    fontFamily = FontFamily.Serif,
    fontWeight = FontWeight.Normal,
    fontSize = 13.sp,
    lineHeight = 18.sp,
    color = NetafimCoresOficiais.MarromCafe
)

@Composable
fun NetafimRelatorioTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = EsquemaClaroNetafim,
        typography = TipografiaNetafim,
        content = content
    )
}