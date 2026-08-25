package com.cellular.rfinspector.ui.screens

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cellular.rfinspector.data.mapper.DefaultThresholdConfig
import com.cellular.rfinspector.data.mapper.SignalQualityMapper
import com.cellular.rfinspector.data.model.ChartSample
import com.cellular.rfinspector.data.model.DashboardRawBundle
import com.cellular.rfinspector.data.model.DashboardUiState
import com.cellular.rfinspector.data.model.PermissionState
import com.cellular.rfinspector.data.repository.CellularMonitorRepository
import com.cellular.rfinspector.data.repository.RfDashboardRepository
import com.cellular.rfinspector.data.repository.WifiMonitorRepository
import com.cellular.rfinspector.util.RuntimePermissions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/**
 * 仪表盘 ViewModel：MVVM 中唯一的“状态所有者”。
 *
 * 流装配（数据只向上流动一次）：
 *
 *   CellularMonitorRepository ─┐
 *                              ├─ combine → rawShared(StateFlow) ─┬→ + permission → uiState
 *   WifiMonitorRepository ─────┘                                  └→ onEach 环形队列 → history
 *
 *  * rawShared 用 stateIn(WhileSubscribed 5s) 共享：无论 UI 订阅多少条派生流，
 *    系统回调都只注册一份（冷流 callbackFlow 只被收集一次）；
 *  * WhileSubscribed(5s)：屏幕旋转/短暂离开前台不拆管线，彻底退出 5 秒后
 *    自动注销监听器 —— 省电与响应速度的平衡点。
 *  * 阈值配置在此注入（DefaultThresholdConfig）—— 更换阈值零改动 Mapper/UI。
 */
class DashboardViewModel(application: Application) : AndroidViewModel(application) {

    private val cellularRepository = CellularMonitorRepository(application)
    private val wifiRepository = WifiMonitorRepository(application)
    private val dashboardRepository = RfDashboardRepository(cellularRepository, wifiRepository)

    private val mapper = SignalQualityMapper(DefaultThresholdConfig)

    /** 权限快照：UI 请求回调 / 从系统设置返回时刷新 */
    private val permissions = MutableStateFlow(snapshotPermissions())

    private val rawShared: StateFlow<DashboardRawBundle> =
        dashboardRepository.rawBundleFlow()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DashboardRawBundle())

    /** 主 UI 状态：原始包 + 权限 → Mapper 一次性装配成不可变渲染状态 */
    val uiState: StateFlow<DashboardUiState> =
        combine(rawShared, permissions) { raw, permission ->
            mapper.toDashboard(raw, permission)
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            mapper.toDashboard(DashboardRawBundle(), snapshotPermissions()),
        )

    /**
     * 图表历史。刻意暴露 StateFlow（由 Screen collect 成 State 对象原样传给图表），
     * 让 2Hz 更新止步于绘制层 —— 见 SignalChart 的性能注释。
     */
    val history: StateFlow<List<ChartSample>> =
        dashboardRepository.historyFlow(rawShared)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 权限变化入口（运行时请求回调 / ON_RESUME 时调用） */
    fun refreshPermissions() {
        permissions.value = snapshotPermissions()
    }

    fun clearHistory() = dashboardRepository.clearHistory()

    private fun snapshotPermissions() = PermissionState(
        fineLocation = RuntimePermissions.fineLocationGranted(getApplication()),
        readPhoneState = RuntimePermissions.phoneStateGranted(getApplication()),
    )
}
