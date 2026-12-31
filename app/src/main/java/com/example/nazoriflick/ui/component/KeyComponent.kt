package com.example.nazoriflick.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** キー1個の表示。タッチ判定は TenkeyLayer 側で一括して行う。 */
@Composable
fun KeyComponent(
    label: String,
    hint: String,
    armed: Boolean,
    isFunction: Boolean,
    modifier: Modifier = Modifier,
) {
    val bg = when {
        armed -> Color(0xFFFFCC80)
        isFunction -> Color(0xFFECEFF1)
        else -> Color.White
    }
    Box(
        modifier = modifier
            .padding(2.dp)
            .background(bg)
            .border(1.dp, Color(0xFFB0BEC5)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    fontSize = if (isFunction) 15.sp else 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF263238),
                )
            }
            if (hint.isNotEmpty()) {
                Text(
                    text = hint,
                    fontSize = 11.sp,
                    color = Color(0xFF78909C),
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
        }
    }
}
