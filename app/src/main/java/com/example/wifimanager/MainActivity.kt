package com.example.wifimanager

import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.example.wifimanager.ui.PremiumTheme
import com.example.wifimanager.ui.WifiManagerApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        // Upozornenie v debug režime: User-Agent pre mapu stále používa predvolený kontakt
        if (BuildConfig.DEBUG && BuildConfig.CONTACT.contains("tvojadomena")) {
            Log.w("WifiManager", "USER_AGENT používa predvolený kontakt (${BuildConfig.CONTACT}). Nastav appContact v gradle.properties.")
            Toast.makeText(this, "⚠️ Nastav appContact v gradle.properties (kontakt v User-Agent mapy)", Toast.LENGTH_LONG).show()
        }
        setContent { PremiumTheme { WifiManagerApp() } }
    }
}
