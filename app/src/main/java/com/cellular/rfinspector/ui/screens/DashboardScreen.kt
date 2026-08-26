package com.cellular.rfinspector.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.cellular.rfinspector.R
import com.cellular.rfinspector.data.repository.CellularMonitorRepository
import com.cellular.rfinspector.data.repository.RfDashboardRepository
import com.cellular.rfinspector.ui.components.InfoCard
import com.cellular.rfinspector.ui.components.InfoRow
import com.cellular.rfinspector.ui.components.MetricCard
import com.cellular.rfinspector.ui.components.OverviewCard
import com.cellular.rfinspector.ui.components.PermissionBanner
import com.cellular.rfinspector.ui.components.SignalChart
import com.cellular.rfinspector.util.RuntimePermissions

/**
 * 主界面：顶部概览 → 中部物理层卡片 → 底部实时折线图。
 *
 * ───────────────── 重组优化策略（本文全部落实） ─────────────────
 * 1. 延迟读取：history 的 State 对象（不委托解包！）原样传给 SignalChart，
 *    2Hz 历史更新只触发图表重绘，不触发任何 Composable 重组；
 * 2. derivedStateOf：chartEmpty 把 2Hz 的列表变化折叠成罕见的布尔翻转，
 *    空态提示的重组次数 == 空态真实变化的次数；
 * 3. LaunchedEffect / DisposableEffect 副作用：
 *    - LaunchedEffect(Unit)：进场刷新一次权限；
 *    - DisposableEffect + LifecycleEventObserver：从系统设置返回（ON_RESUME）
 *      时重新校验权限 —— 用户可能刚在设置里改了授权；
 *    - rememberLauncherForActivityResult：运行时请求的结果回调里只刷新
 *      ViewModel 的权限快照，不直接操作 UI 状态。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    // 注意：不加 by —— 保留 State 对象给图表做绘制期延迟读取
    val historyState = viewModel.history.collectAsStateWithLifecycle()

    // 上下文只在 Composable 作用域解析一次，回调 lambda 中捕获使用
    // （LocalContext.current 是 @Composable 函数，禁止在 onClick 等 lambda 内调用）
    val context = LocalContext.current

    // 权限请求（一次性请求三组权限；用户可部分拒绝 → 进入对应降级）
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        // 无论结果如何，让 VM 重新读系统真实状态（比信任回调结果更可靠）
        viewModel.refreshPermissions()
    }

    LaunchedEffect(Unit) {
        viewModel.refreshPermissions()
        val missing = RuntimePermissions.missing(context)
        if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
    }

    // 从系统设置返回时重新校验（ON_RESUME 观察者随组合销毁自动移除）
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshPermissions()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.title_dashboard)) },
                actions = {
                    // 清空图表历史（重置环形队列）
                    IconButton(onClick = viewModel::clearHistory) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.section_chart),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            color = MaterialTheme.colorScheme.background,
        ) {
            DashboardContent(
                uiState = uiState,
                historyState = historyState,
                onGrantPermission = {
                    val missing = RuntimePermissions.missing(context)
                    if (missing.isEmpty()) {
                        // 已授权却仍显示横幅（如刚从设置返回）→ 直接刷新快照
                        viewModel.refreshPermissions()
                    } else {
                        permissionLauncher.launch(missing.toTypedArray())
                    }
                },
                onOpenSettings = {
                    context.startActivity(RuntimePermissions.appSettingsIntent(context))
                },
            )
        }
    }
}

@Composable
private fun DashboardContent(
    uiState: com.cellular.rfinspector.data.model.DashboardUiState,
    historyState: androidx.compose.runtime.State<List<com.cellular.rfinspector.data.model.ChartSample>>,
    onGrantPermission: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    // 2Hz 列表流 → 罕尔变化的布尔：空态 UI 只在真实跨越空/非空边界时重组一次
    val chartEmpty by remember(historyState) {
        derivedStateOf { historyState.value.isEmpty() }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // ---------- 权限降级横幅（仅精确位置缺失时） ----------
        if (!uiState.permission.fineLocation) {
            item(key = "banner") {
                PermissionBanner(
                    onGrantClick = onGrantPermission,
                    onSettingsClick = onOpenSettings,
                )
            }
        }

        // ---------- 顶部概览 ----------
        item(key = "overview") {
            OverviewCard(
                ratLabel = uiState.cellular.rat.displayLabel,
                operatorName = uiState.cellular.operatorName,
                isCellularRegistered = uiState.cellular.isRegistered,
                isWifiAvailable = uiState.wifi.isAvailable,
                primaryMetric = uiState.primaryMetric,
                primarySourceLabel = uiState.primarySourceLabel,
            )
        }

        // ---------- 蜂窝物理层 ----------
        item(key = "cellular-header") { SectionHeader(R.string.section_cellular) }
        item(key = "cellular-metrics") {
            // 卡片组由数据驱动按制式切换（阈值/评级逻辑始终在 Mapper）：
            //  * LTE / NR(NSA)：RSRP + RSRQ + SINR —— 该制式的物理层三要素
            //  * WCDMA / GSM：通用信号强度（RSCP / RSSI）—— RSRP 等指标物理不存在，
            //    以真实存在的 dbm 指标替代，绝不展示空壳卡片
            val rat = uiState.cellular.rat
            val isLteOrNr = rat == com.cellular.rfinspector.data.model.RadioTechnology.LTE ||
                rat == com.cellular.rfinspector.data.model.RadioTechnology.NR ||
                rat == com.cellular.rfinspector.data.model.RadioTechnology.NR_NSA
            if (isLteOrNr) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricCard(
                        labelRes = R.string.metric_rsrp,
                        metric = uiState.cellular.rsrp,
                        modifier = Modifier.weight(1f),
                    )
                    MetricCard(
                        labelRes = R.string.metric_rsrq,
                        metric = uiState.cellular.rsrq,
                        modifier = Modifier.weight(1f),
                    )
                    MetricCard(
                        labelRes = R.string.metric_sinr,
                        metric = uiState.cellular.sinr,
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                MetricCard(
                    labelRes = R.string.metric_signal_strength,
                    metric = uiState.cellular.signalDbm,
                )
            }
        }
        item(key = "sim-slots") {
            // 双卡徽章：每张卡一枚，数据卡以主题色高亮（状态文案走 i18n）
            if (uiState.cellular.simSlots.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    uiState.cellular.simSlots.forEach { sim ->
                        androidx.compose.material3.Surface(
                            shape = MaterialTheme.shapes.small,
                            color = if (sim.isDataConnected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                            },
                        ) {
                            Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                                Text(
                                    text = "SIM " + sim.slotIndex +
                                        (sim.carrierName.takeIf { it != "—" }?.let { " · " + it } ?: ""),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                                Text(
                                    text = stringResource(sim.statusRes),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (sim.isDataConnected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                                // 该卡物理层摘要（Mapper 装配，如 "LTE · B3 · -85 dBm"）
                                if (sim.signalInfo.isNotEmpty()) {
                                    Text(
                                        text = sim.signalInfo,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        item(key = "cellular-info") {
            InfoCard(
                listOf(
                    // 连接态通信标准：制式（含 SA/NSA）+ 双工，如 "5G NR NSA · TDD"
                    InfoRow(R.string.metric_comm_standard, uiState.cellular.commStandard),
                    // 当前展示小区所属卡槽（双卡定位：面板数据来自哪张卡）
                    InfoRow(
                        R.string.metric_active_slot,
                        uiState.cellular.activeSlotIndex?.let { "SIM " + it } ?: "",
                    ),
                    InfoRow(R.string.metric_pci, uiState.cellular.pci),
                    InfoRow(R.string.metric_channel, uiState.cellular.channel),
                    InfoRow(R.string.metric_band, uiState.cellular.band),
                ),
            )
        }

        // ---------- Wi-Fi 链路 ----------
        item(key = "wifi-header") { SectionHeader(R.string.section_wifi) }
        item(key = "wifi-metric") {
            MetricCard(
                labelRes = R.string.metric_wifi_rssi,
                metric = uiState.wifi.rssi,
            )
        }
        item(key = "wifi-info") {
            InfoCard(
                listOf(
                    // SSID 被权限屏蔽时展示专用降级文案，而不是笼统的“无数据”
                    InfoRow(
                        R.string.metric_ssid,
                        uiState.wifi.ssid,
                        emptyHintRes = R.string.wifi_ssid_hidden,
                    ),
                    InfoRow(R.string.metric_bssid, uiState.wifi.bssid),
                    InfoRow(R.string.metric_frequency, uiState.wifi.frequency),
                    InfoRow(R.string.metric_wifi_band, uiState.wifi.bandLabel),
                    InfoRow(R.string.metric_channel_width, uiState.wifi.channelWidth),
                    InfoRow(R.string.metric_link_speed, uiState.wifi.linkSpeed),
                    InfoRow(R.string.metric_wifi_standard, uiState.wifi.wifiStandard),
                ),
            )
        }

        // ---------- 实时折线图 ----------
        item(key = "chart-header") { SectionHeader(R.string.section_chart) }
        item(key = "chart") {
            val windowMinutes = (
                RfDashboardRepository.HISTORY_CAPACITY *
                    CellularMonitorRepository.SAMPLE_INTERVAL_MS / 60_000
                ).toInt()
            Text(
                text = stringResource(R.string.chart_window_fmt, windowMinutes),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            // 空态与图表互斥：条件读取的是 derivedStateOf 的布尔，
            // 2Hz 数据到达不会重走这两个分支的重组
            if (chartEmpty) {
                Text(
                    text = stringResource(R.string.chart_empty_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 32.dp),
                )
            } else {
                SignalChart(
                    samplesState = historyState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(230.dp),
                )
            }
        }
    }
}

@Composable
private fun SectionHeader(titleRes: Int) {
    Text(
        text = stringResource(titleRes),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}
