package com.cellular.rfinspector.data.model

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import com.cellular.rfinspector.R

/**
 * 信号质量四级评级。
 *
 * 每级自带两样“渲染素材”：
 *  1. [labelRes]  —— 多语言文本资源 ID（UI 层 stringResource 取用）；
 *  2. [colorRole] —— MD3 语义颜色角色。
 *
 * 为什么 colorRole 是“角色”而不是 Compose Color？
 * ─────────────────────────────────────────────
 * Clean Architecture 要求 data 层不依赖 UI 框架。更重要的是：Material You 动态取色
 * 下，真实颜色随壁纸在运行时变化，只有“语义角色”（primary/tertiary/secondary/error）
 * 是稳定的。角色在 Compose 渲染期由 [com.cellular.rfinspector.ui.theme.md3Color]
 * 解析为当前主题的真实 Color —— 这样动态取色切换时语义映射依然正确。
 */
enum class QualityLevel(
    @StringRes val labelRes: Int,
    val colorRole: SemanticColorRole,
) {
    EXCELLENT(R.string.quality_excellent, SemanticColorRole.PRIMARY),
    GOOD(R.string.quality_good, SemanticColorRole.TERTIARY),
    FAIR(R.string.quality_fair, SemanticColorRole.SECONDARY),
    POOR(R.string.quality_poor, SemanticColorRole.ERROR),
}

/** MD3 语义颜色角色（枚举值与 MaterialTheme.colorScheme 的键一一对应） */
enum class SemanticColorRole { PRIMARY, TERTIARY, SECONDARY, ERROR, NEUTRAL }

/**
 * 复合 UI 状态对象：一次数据转换的完整产物。
 *
 * UI 层拿到它即可直接渲染 —— 禁止在 Composable 中出现任何阈值判断或单位拼接。
 * 标注 [@Immutable][Immutable] 后，Compose 将其视为完全不可变：
 * 参数未变（结构化相等）时整个 MetricCard 会被跳过重组（skippable）。
 */
@Immutable
data class SignalMetric(
    /** 原始数值，如 -85；null = 不可用 */
    val rawValue: Int?,
    /** 格式化后的值，如 "-85 dBm"；不可用时为空串，由 UI 显示“无数据” */
    val formattedValue: String,
    /** 物理单位（dBm/dB），国际单位不翻译 */
    val unitLabel: String,
    val qualityLevel: QualityLevel?,
    /** 质量评级的多语言文本资源 ID（不可用时指向 value_unavailable） */
    @StringRes val qualityTextRes: Int,
    /** 线性映射到 0..100 的质量百分比；null = 不可用 */
    val qualityPercent: Int?,
    /** 语义颜色角色（渲染期解析为真实 MD3 颜色） */
    val semanticColor: SemanticColorRole,
) {
    companion object {
        /** 不可用占位（例如该 RAT 不提供此指标，或数据被过滤） */
        fun unavailable(unit: String) = SignalMetric(
            rawValue = null,
            formattedValue = "",
            unitLabel = unit,
            qualityLevel = null,
            qualityTextRes = R.string.value_unavailable,
            qualityPercent = null,
            semanticColor = SemanticColorRole.NEUTRAL,
        )
    }
}

/** 单张 SIM 卡的渲染状态（徽章数据，statusRes 走 i18n） */
@Immutable
data class SimSlotState(
    val slotIndex: Int,
    val carrierName: String,
    @StringRes val statusRes: Int,
    /** 数据卡以主题色高亮 —— 语义角色由 UI 侧按 isData 选取 */
    val isDataConnected: Boolean,
    /** 该卡物理层摘要（Mapper 装配）："LTE · B3 · -85 dBm"；无服务/降级时空串 */
    val signalInfo: String = "",
)

/** 蜂窝面板的完整渲染状态 */
@Immutable
data class CellularPanelState(
    val rat: RadioTechnology = RadioTechnology.UNKNOWN,
    val isRegistered: Boolean = false,
    val operatorName: String? = null,
    val rsrp: SignalMetric = SignalMetric.unavailable("dBm"),
    val rsrq: SignalMetric = SignalMetric.unavailable("dB"),
    val sinr: SignalMetric = SignalMetric.unavailable("dB"),
    /**
     * 通用信号强度（CellSignalStrength.dbm 聚合值）：
     * LTE/NR 下与 RSRP 同源冗余（UI 不展示）；WCDMA（RSCP）/GSM（RSSI）下
     * 是该制式唯一真实强度指标 —— UI 以它替代 RSRP 卡片。
     */
    val signalDbm: SignalMetric = SignalMetric.unavailable("dBm"),
    /** 以下为预格式化字符串："518" / "EARFCN 1300" / "B3 · 1800 MHz" */
    val pci: String = "",
    val channel: String = "",
    val band: String = "",
    /**
     * 连接态通信标准标签（Mapper 装配，UI 直读）：
     * "LTE · FDD" / "5G NR SA · TDD" / "5G NR NSA (EN-DC) · TDD" / "WCDMA · FDD"。
     * rat 未知 → 空串（UI 显示"无数据"）。
     */
    val commStandard: String = "",
    /** 双卡：每张卡的徽章状态（空列表 = 无订阅或权限降级） */
    val simSlots: List<SimSlotState> = emptyList(),
    /** 当前展示小区所属卡槽（1 基；null = 未归属，如无 READ_PHONE_STATE 降级） */
    val activeSlotIndex: Int? = null,
)

/** Wi-Fi 面板的完整渲染状态 */
@Immutable
data class WifiPanelState(
    val isAvailable: Boolean = false,
    val ssid: String = "",
    val bssid: String = "",
    /** SSID 被系统因权限屏蔽（UI 显示“已隐藏”提示而非空白） */
    val ssidMasked: Boolean = false,
    /** STA+STA 并发链路数（>1 时 SSID 由 Mapper 追加 "×N" 标注） */
    val concurrentLinks: Int = 1,
    val rssi: SignalMetric = SignalMetric.unavailable("dBm"),
    val frequency: String = "",
    /** 频段标签（"2.4 GHz"/"5 GHz"/"6 GHz"），由频率确定性推导 */
    val bandLabel: String = "",
    val channelWidth: String = "",
    val linkSpeed: String = "",
    val wifiStandard: String = "",
)

/** 运行时权限快照 */
@Immutable
data class PermissionState(
    val fineLocation: Boolean = false,
    val readPhoneState: Boolean = false,
) {
    /** 蜂窝物理层数据可用所需的完整授权（CellInfo 需精确定位 + 运营商名需电话状态） */
    val cellularReady: Boolean get() = fineLocation && readPhoneState
}

/** 顶层 UI 状态 */
@Immutable
data class DashboardUiState(
    val permission: PermissionState = PermissionState(),
    val cellular: CellularPanelState = CellularPanelState(),
    val wifi: WifiPanelState = WifiPanelState(),
    /** 概览卡展示的主指标：驻留蜂窝时取 RSRP，否则回落 Wi-Fi RSSI */
    val primaryMetric: SignalMetric = SignalMetric.unavailable("dBm"),
    /** 概览卡主指标对应的来源标签（如 "LTE"/"5G NR NSA"/"Wi-Fi"） */
    val primarySourceLabel: String = "",
    val liveIndicators: Int = 0,   // >0 表示至少有一路数据在流动，驱动 LIVE 徽标
)
