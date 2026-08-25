package com.cellular.rfinspector.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.cellular.rfinspector.data.model.SemanticColorRole

/**
 * 语义颜色角色 → 真实 MD3 颜色的渲染期解析。
 *
 * 必须是 @Composable：读取的是“当前组合中的 MaterialTheme.colorScheme”，
 * 动态取色 / 明暗切换时随重组自动更新。
 * 映射策略：
 *  EXCELLENT → primary（品牌青碧 / 壁纸主色，视觉最强正面信号）
 *  GOOD      → tertiary（次级但依然正向）
 *  FAIR      → secondary（中性提醒）
 *  POOR      → error（红色预警，语义在任何壁纸下都成立）
 *  NEUTRAL   → onSurfaceVariant（不可用数据的灰阶表达）
 */
@Composable
fun SemanticColorRole.md3Color(): Color = when (this) {
    SemanticColorRole.PRIMARY -> MaterialTheme.colorScheme.primary
    SemanticColorRole.TERTIARY -> MaterialTheme.colorScheme.tertiary
    SemanticColorRole.SECONDARY -> MaterialTheme.colorScheme.secondary
    SemanticColorRole.ERROR -> MaterialTheme.colorScheme.error
    SemanticColorRole.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
}
