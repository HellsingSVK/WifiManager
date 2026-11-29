package com.example.wifimanager.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.wifimanager.model.TwinRisk

@Composable
fun AlertCard(title: String, text: String, color: Color) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(color.copy(alpha = 0.16f))
            .border(1.dp, color.copy(alpha = 0.7f), shape).padding(14.dp)
    ) {
        Text(title, color = color, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        Spacer(Modifier.height(4.dp))
        Text(text, color = Pal.Text, fontSize = 12.sp)
    }
}

/** Varovanie pri sieťach s rovnakým názvom, ale rôznou ochranou (možný Evil Twin). */
@Composable
fun TwinBox(risk: TwinRisk) {
    val (text, color) = when (risk) {
        TwinRisk.HIGH -> "🚨 MOŽNÝ EVIL TWIN – otvorená sieť má rovnaký názov ako zabezpečená a podozrivo silný signál. Nepripájaj sa a nezadávaj heslá." to Pal.Bad
        TwinRisk.SUSPECT -> "⚠️ V okolí je aj zabezpečená sieť s rovnakým názvom. Over, že je táto otvorená sieť legitímna." to Pal.Warn
        TwinRisk.HAS_OPEN_TWIN -> "ℹ️ V okolí je aj otvorená sieť s rovnakým názvom – môže ísť o falošný prístupový bod. Pripájaj sa len k tejto zabezpečenej." to Pal.Warn
        TwinRisk.NONE -> return
    }
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(color.copy(alpha = 0.16f))
            .border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(12.dp)).padding(10.dp)
    ) { Text(text, color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
}
