package com.cellular.rfinspector.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cellular.rfinspector.R
import com.cellular.rfinspector.data.model.SignalMetric
import com.cellular.rfinspector.ui.theme.md3Color

/**
 * 顶部状态概览卡：制式徽章 + 运营商 + 主指标质量 + LIVE 呼吸灯。
 * 参数刻意收窄为原始值（而不是整个 UiState），把重组范围压到最小：
 * 任何一个字段变化只重组本卡，不波及子内容。
 */
@Composable
fun OverviewCard(
    ratLabel: String,
    operatorName: String?,
    isCellularRegistered: Boolean,
    isWifiAvailable: Boolean,
    primaryMetric: SignalMetric,
    primarySourceLabel: String,
    modifier: Modifier = Modifier,
) {
    val qualityColor = primaryMetric.semanticColor.md3Color()
    val accent = MaterialTheme.colorScheme.primary

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f),
        ),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 制式图标徽章
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(qualityColor.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isCellularRegistered) Icons.Rounded.CellTower
                                      else Icons.Rounded.Wifi,
                        contentDescription = null,
                        tint = qualityColor,
                        modifier = Modifier.size(26.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = ratLabel.ifEmpty { stringResource(R.string.value_unavailable) },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    val operatorText = operatorName?.takeIf { it.isNotBlank() }
                        ?: stringResource(
                            if (isWifiAvailable) R.string.wifi_disconnected
                            else R.string.cell_not_registered
                        )
                    Text(
                        text = operatorText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (isCellularRegistered || isWifiAvailable) {
                    LiveBadge(color = accent)
                }
            }

            Spacer(Modifier.padding(6.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = primaryMetric.formattedValue
                        .ifEmpty { stringResource(R.string.value_unavailable) },
                    style = MaterialTheme.typography.headlineSmall,
                    color = if (primaryMetric.rawValue != null) qualityColor
                            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
                )
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(
                        text = primarySourceLabel.ifEmpty { stringResource(R.string.value_unavailable) },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(primaryMetric.qualityTextRes),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (primaryMetric.rawValue != null) qualityColor
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            if (primaryMetric.qualityPercent != null) {
                Spacer(Modifier.padding(6.dp))
                LinearProgressIndicator(
                    progress = { primaryMetric.qualityPercent / 100f },
                    modifier = Modifier.fillMaxWidth(),
                    color = qualityColor,
                    trackColor = qualityColor.copy(alpha = 0.15f),
                )
            }
        }
    }
}

/**
 * LIVE 呼吸徽标。
 *
 * 重组规避原理：动画进度（animateFloat 返回 State）只在 [Modifier.drawBehind] 的
 * 绘制 lambda 中读取。Compose 的状态订阅是分阶段的 —— 绘制阶段读取的 State 变化
 * 只使 draw layer 失效并重绘，完全绕过重组与布局。60fps 心跳的成本 = 每帧一次
 * drawCircle，无任何重组开销。
 */
@Composable
private fun LiveBadge(color: androidx.compose.ui.graphics.Color) {
    val transition = rememberInfiniteTransition(label = "live")
    val pulse by transition.animateFloat(
        initialValue = 0.4f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
        label = "live-pulse",
    )
    Surface(
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.12f),
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(10.dp)
                    .drawBehind {
                        // 绘制阶段读取动画 State：alpha 呼吸 + 半径脉动
                        drawCircle(
                            color = color.copy(alpha = pulse),
                            radius = size.minDimension / 2f * (0.6f + 0.4f * pulse),
                        )
                    },
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.live_badge),
                style = MaterialTheme.typography.labelSmall,
                color = color,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
