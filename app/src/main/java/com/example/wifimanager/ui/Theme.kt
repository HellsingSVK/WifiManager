package com.example.wifimanager.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.example.wifimanager.model.Category

object Pal {
    val Bg = Color(0xFF080C18)
    val Surface = Color(0xFF121829)
    val Card = Color(0xFF182036)
    val Accent = Color(0xFF6C7BFF)
    val Accent2 = Color(0xFF22D3EE)
    val Good = Color(0xFF34D399)
    val Warn = Color(0xFFFB923C)
    val Bad = Color(0xFFF87171)
    val Hot = Color(0xFFA78BFA)
    val Bt = Color(0xFF60A5FA)
    val Text = Color(0xFFE8ECF8)
    val Muted = Color(0xFF8A94AD)
}

fun Category.color(): Color = when (this) {
    Category.SECURE_WIFI -> Pal.Good
    Category.WEAK_WIFI -> Pal.Warn
    Category.OPEN_WIFI -> Pal.Bad
    Category.HOTSPOT -> Pal.Hot
    Category.BT_PAIRED -> Pal.Good
    Category.BT_NEARBY -> Pal.Accent2
    Category.BLUETOOTH -> Pal.Bt
}

@Composable
fun PremiumTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Pal.Accent,
            background = Pal.Bg,
            surface = Pal.Surface,
            onBackground = Pal.Text,
            onSurface = Pal.Text,
            onPrimary = Color.White
        ),
        content = content
    )
}
