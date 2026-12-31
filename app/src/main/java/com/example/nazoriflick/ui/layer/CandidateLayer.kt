package com.example.nazoriflick.ui.layer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 仮名候補バー。
 * なぞり中はライブ候補、確定後は直前セグメントの代替候補を出す。
 * チップをタップすると直前セグメントを置換する。
 */
@Composable
fun CandidateLayer(
    candidates: List<String>,
    live: Boolean,
    onCandidateTap: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .background(Color(0xFF37474F)),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (candidates.isEmpty()) {
            Text(
                text = "候補はここに出る",
                color = Color(0xFFB0BEC5),
                fontSize = 14.sp,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        } else {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(horizontal = 8.dp),
            ) {
                items(candidates) { candidate ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (live) Color(0xFF546E7A) else Color.White)
                            .clickable { onCandidateTap(candidate) }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = candidate,
                            fontSize = 17.sp,
                            color = if (live) Color.White else Color(0xFF263238),
                        )
                    }
                }
            }
        }
    }
}
