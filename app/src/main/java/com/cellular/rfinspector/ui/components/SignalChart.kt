package com.cellular.rfinspector.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cellular.rfinspector.R
import com.cellular.rfinspector.data.model.ChartSample

/**
 * 实时折线图：RSRP / SINR / Wi-Fi RSSI 三条贝塞尔平滑曲线。
 *
 * ──────────────────────── 性能设计（重点） ────────────────────────
 * 1. 参数是 [State]<List<[ChartSample]>> 而不是裸 List —— 这是有意的“延迟读取”：
 *    DashboardScreen 只把 State 对象传下来（本身不触发重组），本组件在
 *    Canvas 的绘制 lambda 里才读取 .value。于是 2Hz 的历史更新只让绘制层
 *    失效重绘，整个组件树零重组 —— 这是 Compose 分阶段订阅的教科书用法。
 * 2. Canvas 自带抗锯齿；文本用 android.graphics.Paint(ANTI_ALIAS_FLAG) 绘制。
 * 3. 平滑算法为“水平中点三次贝塞尔”：控制点取相邻数据点水平中点，
 *    数学上保证曲线过每个真实数据点、切线水平不出峰 —— 相比 Catmull-Rom
 *    （可能过冲出量程）更适合测量仪表场景。
 */
@Composable
fun SignalChart(
    samplesState: State<List<ChartSample>>,
    modifier: Modifier = Modifier,
) {
    // 绘制 lambda 不能调用 @Composable API —— 所有主题色/文案在此刻解析后捕获
    val rsrpColor = Color(0xFF00897B)          // 图表固定色：需跨主题保持辨识度
    val sinrColor = Color(0xFF5C6BC0)
    val wifiColor = Color(0xFF8D6E63)
    val gridColor = Color(0x668A8A8A)
    val nowLabel = stringResource(R.string.chart_time_now)

    val density = LocalDensity.current
    val labelTextPx = with(density) { 10.sp.toPx() }

    Canvas(modifier = modifier) {
        val samples = samplesState.value          // ← 绘制阶段读取：更新只重绘
        if (samples.size < 2) return@Canvas

        // ---------- 1. 动态 Y 轴量程：可见样本的全域 min/max + 10% 呼吸空间 ----------
        var minY = Int.MAX_VALUE
        var maxY = Int.MIN_VALUE
        for (s in samples) {
            s.rsrpDbm?.let { if (it < minY) minY = it; if (it > maxY) maxY = it }
            s.sinrDb?.let { if (it < minY) minY = it; if (it > maxY) maxY = it }
            s.wifiRssiDbm?.let { if (it < minY) minY = it; if (it > maxY) maxY = it }
        }
        if (minY > maxY) return@Canvas
        val pad = ((maxY - minY).coerceAtLeast(6) * 0.12f).toInt().coerceAtLeast(1)
        val yFloor = (minY - pad).toFloat()
        val yCeil = (maxY + pad).toFloat()

        val labelWidth = labelTextPx * 4f        // 左侧 Y 轴标签区预留
        val chartLeft = labelWidth + 8f
        val chartRight = size.width - 8f
        val chartTop = 12f
        val chartBottom = size.height - labelTextPx * 1.8f   // 底部留给时间标签
        val chartW = (chartRight - chartLeft).coerceAtLeast(1f)
        val chartH = (chartBottom - chartTop).coerceAtLeast(1f)

        fun yOf(v: Float): Float = chartBottom - (v - yFloor) / (yCeil - yFloor) * chartH

        // ---------- 2. 网格 + “漂亮刻度” ----------
        val textPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textSize = labelTextPx
            color = android.graphics.Color.argb(0xFF, 0x66, 0x66, 0x66)
            textAlign = android.graphics.Paint.Align.RIGHT
        }
        val steps = 4
        for (i in 0..steps) {
            val v = yFloor + (yCeil - yFloor) * i / steps
            val y = yOf(v)
            drawLine(gridColor, Offset(chartLeft, y), Offset(chartRight, y), 1f)
            // 四舍五入到整数 dB 值：测量仪表的可读性优先于连续精度
            drawContext.canvas.nativeCanvas.drawText(
                v.toInt().toString(), chartLeft - 8f, y + labelTextPx / 3f, textPaint,
            )
        }

        // ---------- 3. X 映射：按时间戳归一（窗口 = 首尾样本跨度） ----------
        val t0 = samples.first().timestampMillis.toFloat()
        val t1 = samples.last().timestampMillis.toFloat()
        val span = (t1 - t0).coerceAtLeast(1f)
        fun xOf(ts: Long): Float = chartLeft + (ts - t0) / span * chartW

        // ---------- 4. 逐序列构建平滑路径 ----------
        data class SeriesSpec(
            val extract: (ChartSample) -> Int?,
            val color: Color,
            val fill: Boolean,      // 仅 RSRP 主序列做渐变填充
        )
        val series = listOf(
            SeriesSpec({ it.rsrpDbm }, rsrpColor, true),
            SeriesSpec({ it.sinrDb }, sinrColor, false),
            SeriesSpec({ it.wifiRssiDbm }, wifiColor, false),
        )

        for (spec in series) {
            // null 会打断曲线：把连续非空段切分为独立 Path
            val segments = ArrayList<ArrayList<Offset>>()
            var current: ArrayList<Offset>? = null
            for (s in samples) {
                val v = spec.extract(s)
                if (v != null) {
                    (current ?: ArrayList<Offset>().also { segments.add(it) })
                        .add(Offset(xOf(s.timestampMillis), yOf(v.toFloat())))
                    current = segments.last()
                } else {
                    current = null
                }
            }

            segments.forEach { pts ->
                if (pts.size < 2) return@forEach
                val path = smoothBezierPath(pts)

                if (spec.fill) {
                    // 主序列下方渐变填充：视觉锚定“面积≈能量”
                    val fillPath = Path().apply {
                        addPath(path)
                        lineTo(pts.last().x, chartBottom)
                        lineTo(pts.first().x, chartBottom)
                        close()
                    }
                    drawPath(
                        fillPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(spec.color.copy(alpha = 0.22f), Color.Transparent),
                            startY = chartTop,
                            endY = chartBottom,
                        ),
                    )
                }
                drawPath(
                    path,
                    color = spec.color,
                    style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )

                // 最新点高亮：外晕 + 实心点（仪表“当前值”指针）
                val last = pts.last()
                drawCircle(spec.color.copy(alpha = 0.25f), radius = 7.dp.toPx(), center = last)
                drawCircle(spec.color, radius = 3.2.dp.toPx(), center = last)
            }
        }

        // ---------- 5. 时间轴标记（“now”） ----------
        textPaint.textAlign = android.graphics.Paint.Align.RIGHT
        drawContext.canvas.nativeCanvas.drawText(
            nowLabel, chartRight, chartBottom + labelTextPx * 1.4f, textPaint,
        )
    }
}

/**
 * 水平中点三次贝塞尔平滑。
 *
 * 对点列 p0..pn，段 i→i+1 的两个控制点取：
 *   C0 = (p[i].x + dx/2, p[i].y)   —— 从 p[i] 水平出发
 *   C1 = (p[i+1].x - dx/2, p[i+1].y) —— 水平进入 p[i+1]
 * 效果：曲线严格穿过所有数据点（测量值不被美化妆改），拐点处切线连续，
 * 且永远不会像 Catmull-Rom 那样在陡变处冲出真实值域。
 */
private fun smoothBezierPath(points: List<Offset>): Path {
    val path = Path()
    path.moveTo(points.first().x, points.first().y)
    for (i in 0 until points.size - 1) {
        val a = points[i]
        val b = points[i + 1]
        val halfDx = (b.x - a.x) / 2f
        path.cubicTo(
            a.x + halfDx, a.y,
            b.x - halfDx, b.y,
            b.x, b.y,
        )
    }
    return path
}
