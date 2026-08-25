package com.cellular.rfinspector.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.cellular.rfinspector.R
import androidx.compose.ui.res.stringResource

/** 键值行：labelRes 走 i18n；value 为 Mapper 预格式化的技术字符串（空串=不可用） */
@Immutable
data class InfoRow(
    @StringRes val labelRes: Int,
    val value: String,
    /** value 为空时显示的降级文案（如 Wi-Fi SSID 被权限屏蔽的特殊提示） */
    val emptyHintRes: Int = R.string.value_unavailable,
)

/**
 * 技术参数卡（PCI / 频段 / SSID 等键值对的容器）。
 * 行级 @Immutable 输入 + 无 lambda 参数 → Compose 可完全跳过未变化的行。
 */
@Composable
fun InfoCard(
    rows: List<InfoRow>,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        ),
    ) {
        Column(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            rows.forEach { row ->
                Row(Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(row.labelRes),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1.2f),
                    )
                    Text(
                        text = row.value.ifEmpty { stringResource(row.emptyHintRes) },
                        style = MaterialTheme.typography.labelMedium
                            .copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
        }
    }
}
