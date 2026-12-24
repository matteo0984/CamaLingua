package com.geminiscreentranslator

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.geminiscreentranslator.ui.AppTheme
import com.geminiscreentranslator.ui.MainScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(dark, dark)
        super.onCreate(savedInstanceState)
        setContent { AppTheme { MainScreen() } }
    }
}
