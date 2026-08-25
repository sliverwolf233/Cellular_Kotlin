package com.cellular.rfinspector.data.repository

import com.cellular.rfinspector.data.model.ChartSample
import com.cellular.rfinspector.data.model.DashboardRawBundle
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.sample

/**
 * 仪表盘聚合仓库（Repository 门面）：
 *  1. 把蜂窝 / Wi-Fi 两条流 zip 成一个原始数据包 [DashboardRawBundle]；
 *  2. 维护折线图历史的固定容量环形队列（规格要求：环形队列位于 Repository 层）。
 *
 * 为什么历史不放在 ViewModel？环形队列是“对物理世界的采样缓存”，属于数据层资产；
 * ViewModel 只负责把它投影成 UI 状态。旋转屏幕重建 VM 时队列不丢数据。
 */
@OptIn(FlowPreview::class)
class RfDashboardRepository(
    private val cellular: CellularMonitorRepository,
    private val wifi: WifiMonitorRepository,
) {

    private val historyBuffer = RingBuffer<ChartSample>(HISTORY_CAPACITY)

    /**
     * 冷流：combine 是“最新配对”语义 —— 任一来源更新即产出新包。
     * 由 ViewModel 负责唯一一次 stateIn 共享，保证系统回调只注册一份。
     */
    fun rawBundleFlow(): Flow<DashboardRawBundle> =
        combine(cellular.cellularData(), wifi.wifiData()) { c, w ->
            DashboardRawBundle(cellular = c, wifi = w)
        }
            // 两条 2Hz 支流交错发射时 combine 最高可达 4Hz ——
            // 统一再压回 2Hz，保证下游（面板 + 图表历史）节拍恒定，
            // 兑现"500ms 节流"的架构承诺。
            .sample(CellularMonitorRepository.SAMPLE_INTERVAL_MS)

    /**
     * 把已共享的原始流转录成图表历史。
     * 关键点：入参是上游的 StateFlow 投影，因此历史与面板消费同一份数据流，
     * 绝不会出现两份回调注册；onEach 追加 + map 快照都在上游节拍(2Hz)内完成。
     */
    fun historyFlow(sharedRaw: Flow<DashboardRawBundle>): Flow<List<ChartSample>> =
        sharedRaw
            .onEach { bundle ->
                historyBuffer.add(
                    ChartSample(
                        timestampMillis = System.currentTimeMillis(),
                        rsrpDbm = bundle.cellular.rsrpDbm,
                        sinrDb = bundle.cellular.sinrDb,
                        wifiRssiDbm = bundle.wifi.rssiDbm,
                    )
                )
            }
            .map { historyBuffer.snapshot() }

    fun clearHistory() = historyBuffer.clear()

    companion object {
        /** 240 点 × 500ms = 2 分钟滑动窗口 */
        const val HISTORY_CAPACITY = 240
    }
}
