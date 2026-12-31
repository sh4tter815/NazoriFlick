package com.example.nazoriflick

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import com.example.nazoriflick.controller.GestureController
import com.example.nazoriflick.ui.KeyboardMerge

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                val controller = remember { GestureController() }
                KeyboardMerge(controller)
            }
        }
    }
}
