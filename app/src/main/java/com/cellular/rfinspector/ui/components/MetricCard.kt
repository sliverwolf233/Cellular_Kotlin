package com.cellular.rfinspector.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.cellular.rfinspector.R
import com.cellular.rfinspector.data.model.SignalMetric
import com.cellular.rfinspector.data.model.QualityLevel
import com.cellular.rfinspector.data.model.SemanticColorRole
import com.cellular.rfinspector.ui.theme.CellularRfTheme
import com.cellular.rfinspector.ui.theme.md3Color
import androidx.compose.ui.res.stringResource

/**
 * 信号质量驱动的数据卡片：边框、背景色调、数值、进度条全部由
 * [SignalMetric.semanticColor]（Mapper 决策的 MD3 语义角色）渲染 ——
 * Composable 内零阈值逻辑，视觉即数据。
 *
 * 重组经济学：SignalMetric 标注 @Immutable（全字段 val + 不可变类型），
 * 参数经结构化相等比较未变化时整卡跳过重组；
 * Repository 的 distinctUntilChanged 已保证“信号不变则不发射”，
 * 因此本卡片的重组频率 == 真实信号变化频率（≤2Hz 封顶）。
 */
@Composable
fun MetricCard(
    @StringRes labelRes: Int,
    metric: SignalMetric,
    modifier: Modifier = Modifier,
) {
    val qualityColor = metric.semanticColor.md3Color()
    val hasValue = metric.rawValue != null

    Card(
        modifier = modifier,
        // 语义色 8% 透明度铺底 —— 质量预警的“底色”，随动态取色自动协调
        colors = CardDefaults.cardColors(
            containerColor = qualityColor.copy(alpha = 0.08f),
        ),
        border = BorderStroke(1.5.dp, qualityColor.copy(alpha = 0.45f)),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(
                text = stringResource(labelRes),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                // 值由 Mapper 预格式化；空串代表不可用 → 现场取多语言占位文本
                text = metric.formattedValue.ifEmpty { stringResource(R.string.value_unavailable) },
                style = MaterialTheme.typography.headlineSmall.copy(fontFamily = FontFamily.Monospace),
                color = if (hasValue) qualityColor
                        else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(8.dp)
                        .background(qualityColor, CircleShape),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(metric.qualityTextRes),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (hasValue) qualityColor
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                if (metric.qualityPercent != null) {
                    Text(
                        text = metric.qualityPercent.toString() + "%",
                        style = MaterialTheme.typography.labelMedium
                            .copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (metric.qualityPercent != null) {
                Spacer(Modifier.height(10.dp))
                // progress 用 lambda 版本：读取延迟到绘制阶段，避免额外重组
                LinearProgressIndicator(
                    progress = { metric.qualityPercent / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = qualityColor,
                    trackColor = qualityColor.copy(alpha = 0.15f),
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun MetricCardPreview() {
    CellularRfTheme {
        MetricCard(
            labelRes = R.string.metric_rsrp,
            metric = SignalMetric(
                rawValue = -85,
                formattedValue = "-85 dBm",
                unitLabel = "dBm",
                qualityLevel = QualityLevel.GOOD,
                qualityTextRes = R.string.quality_good,
                qualityPercent = 68,
                semanticColor = SemanticColorRole.TERTIARY,
            ),
        )
    }
}
