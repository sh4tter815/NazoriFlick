package com.example.nazoriflick.ui.layer

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.nazoriflick.controller.GestureController

/**
 * パラメータ調整スライダー＋ライセンス表示。
 * 変更は GestureController.params へ即時反映される。
 */
@Composable
fun SettingsLayer(controller: GestureController) {
    val params = controller.params
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Text("判定パラメータ", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF37474F))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "AI解析（ONNXモデル）",
                fontSize = 12.sp,
                color = Color(0xFF37474F),
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = controller.useAi,
                onCheckedChange = { controller.updateUseAi(it) },
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "回転ア段確定（一回転でア段）",
                fontSize = 12.sp,
                color = Color(0xFF37474F),
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = params.rotationEnabled,
                onCheckedChange = { controller.updateParams(params.copy(rotationEnabled = it)) },
            )
        }
        ParamSlider(
            label = "回転必要角度",
            valueText = params.rotationAngleDeg.toInt().toString(),
            value = params.rotationAngleDeg,
            range = 180f..360f,
            onChange = { controller.updateParams(params.copy(rotationAngleDeg = it)) },
        )
        ParamSlider(
            label = "回転半径上限",
            valueText = String.format("%.2f", params.rotationRadiusRatio),
            value = params.rotationRadiusRatio,
            range = 0.35f..0.75f,
            onChange = { controller.updateParams(params.copy(rotationRadiusRatio = it)) },
        )

        ParamSlider(
            label = "武装半径",
            valueText = String.format("%.2f", params.armRadiusRatio),
            value = params.armRadiusRatio,
            range = 0.25f..0.50f,
            onChange = { controller.updateParams(params.copy(armRadiusRatio = it)) },
        )
        ParamSlider(
            label = "フリック閾値",
            valueText = String.format("%.2f", params.flickThresholdRatio),
            value = params.flickThresholdRatio,
            range = 0.20f..0.50f,
            onChange = { controller.updateParams(params.copy(flickThresholdRatio = it)) },
        )
        ParamSlider(
            label = "滞留ms",
            valueText = params.dwellMs.toString(),
            value = params.dwellMs.toFloat(),
            range = 20f..120f,
            onChange = { controller.updateParams(params.copy(dwellMs = it.toLong())) },
        )
        ParamSlider(
            label = "速度の谷倍率",
            valueText = String.format("%.2f", params.speedDipRatio),
            value = params.speedDipRatio,
            range = 0.30f..0.80f,
            onChange = { controller.updateParams(params.copy(speedDipRatio = it)) },
        )
        ParamSlider(
            label = "不応期ms",
            valueText = params.refractoryMs.toString(),
            value = params.refractoryMs.toFloat(),
            range = 0f..150f,
            onChange = { controller.updateParams(params.copy(refractoryMs = it.toLong())) },
        )

        Text(
            text = "読み辞書: Mozc OSS dictionary (google/mozc) から抽出。" +
                "IPAdic (NAIST) / ICOT Free Software / Okinawa dictionary 由来。" +
                "Copyright 2010-2018 Google Inc. / Copyright 2000-2003 Nara Institute of Science and Technology." +
                "AI解析: 合成データで学習した小型モデルを同梱し端末内で推論（完全オフライン）。" +
                "推論エンジンは ONNX Runtime (Microsoft, MIT License)。" +
                "詳細はリポジトリの THIRD_PARTY_LICENSES.md",
            fontSize = 10.sp,
            color = Color(0xFF78909C),
            modifier = Modifier.padding(vertical = 6.dp),
        )
    }
}

@Composable
private fun ParamSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 12.sp, color = Color(0xFF37474F), modifier = Modifier.weight(1.2f))
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.weight(2.4f),
        )
        Text(valueText, fontSize = 12.sp, color = Color(0xFF37474F), modifier = Modifier.weight(0.6f))
    }
}
