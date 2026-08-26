package com.cellular.rfinspector.data.mapper

import android.net.wifi.ScanResult
import android.os.Build
import com.cellular.rfinspector.R
import com.cellular.rfinspector.data.model.CellularPanelState
import com.cellular.rfinspector.data.model.CellularRawData
import com.cellular.rfinspector.data.model.DashboardRawBundle
import com.cellular.rfinspector.data.model.DashboardUiState
import com.cellular.rfinspector.data.model.QualityLevel
import com.cellular.rfinspector.data.model.RadioTechnology
import com.cellular.rfinspector.data.model.SignalMetric
import com.cellular.rfinspector.data.model.SimSlotState
import com.cellular.rfinspector.data.model.WifiPanelState
import com.cellular.rfinspector.data.model.WifiRawData

/**
 * 数据转换与业务映射核心：原始物理层数值 → 复合 UI 状态对象 [SignalMetric]。
 *
 * 设计约束：
 *  1. UI 层严禁出现任何阈值判断 / 单位拼接 / 颜色决策 —— 全部收敛于此；
 *  2. 阈值可通过注入 [ThresholdConfig] 整体替换（见 DefaultThresholdConfig 的依据注释）；
 *  3. 无状态、线程安全，Repository 的 flowOn(Dispatchers.Default) 中随意调用。
 */
class SignalQualityMapper(
    private val config: ThresholdConfig = DefaultThresholdConfig,
) {

    // ------------------------------------------------------------------
    // 单指标转换：rawValue → 信号质量评级 + 百分比 + 语义颜色角色
    // ------------------------------------------------------------------

    /** RSRP：NR 制式使用 SS-RSRP 阈值（SSB 波束扫描整体放宽 5 dB） */
    fun rsrpMetric(value: Int?, rat: RadioTechnology): SignalMetric {
        val thresholds = if (rat == RadioTechnology.NR || rat == RadioTechnology.NR_NSA) {
            config.nrSsRsrp
        } else {
            config.lteRsrp
        }
        return toMetric(value, "dBm", thresholds)
    }

    fun rsrqMetric(value: Int?): SignalMetric = toMetric(value, "dB", config.rsrq)

    fun sinrMetric(value: Int?): SignalMetric = toMetric(value, "dB", config.sinr)

    fun wifiRssiMetric(value: Int?): SignalMetric = toMetric(value, "dBm", config.wifiRssi)

    /**
     * 通用信号强度 dbm 的评级：按制式选阈值组 ——
     * WCDMA 的 dbm 是 RSCP、GSM 的是 RSSI、LTE/NR 与 RSRP 同源，
     * 三者物理含义不同，绝不能用同一组阈值。
     */
    fun signalDbmMetric(value: Int?, rat: RadioTechnology): SignalMetric {
        val thresholds = when (rat) {
            RadioTechnology.WCDMA -> config.wcdmaRscp
            RadioTechnology.GSM -> config.gsmRssi
            RadioTechnology.NR, RadioTechnology.NR_NSA -> config.nrSsRsrp
            else -> config.lteRsrp
        }
        return toMetric(value, "dBm", thresholds)
    }

    /** 频率 → Wi-Fi 频段标签（确定性计算，非猜测） */
    fun wifiBandLabel(frequencyMHz: Int?): String = when (frequencyMHz) {
        null -> ""
        in 2_412..2_484 -> "2.4 GHz"
        in 5_160..5_885 -> "5 GHz"
        in 5_955..7_115 -> "6 GHz"
        else -> ""
    }

    /** 转换模板：null → 不可用；有值 → 评级 + 百分比 + 格式化字符串一次成型 */
    private fun toMetric(value: Int?, unit: String, thresholds: MetricThresholds): SignalMetric {
        if (value == null) return SignalMetric.unavailable(unit)
        val level = thresholds.levelOf(value)
        return SignalMetric(
            rawValue = value,
            formattedValue = value.toString() + " " + unit,   // e.g. "-85 dBm"
            unitLabel = unit,
            qualityLevel = level,
            qualityTextRes = level.labelRes,
            qualityPercent = thresholds.percentOf(value),
            semanticColor = level.colorRole,
        )
    }

    // ------------------------------------------------------------------
    // 面板级转换：原始快照 → 完整渲染状态
    // ------------------------------------------------------------------

    fun toCellularPanel(raw: CellularRawData): CellularPanelState = CellularPanelState(
        rat = raw.rat,
        isRegistered = raw.isRegistered,
        operatorName = raw.operatorName,
        rsrp = rsrpMetric(raw.rsrpDbm, raw.rat),
        rsrq = rsrqMetric(raw.rsrqDb),
        sinr = sinrMetric(raw.sinrDb),
        signalDbm = signalDbmMetric(raw.dbm, raw.rat),
        pci = raw.pci?.toString().orEmpty(),
        channel = formatChannel(raw.rat, raw.channelNumber),
        band = formatBand(raw.rat, raw.channelNumber),
        commStandard = commStandardLabel(raw.rat, raw.band),
        simSlots = raw.simSlots.map { slot ->
            SimSlotState(
                slotIndex = slot.slotIndex,
                carrierName = slot.carrierName ?: "—",
                statusRes = if (slot.isDataConnected) {
                    R.string.sim_data_active
                } else {
                    R.string.sim_data_idle
                },
                isDataConnected = slot.isDataConnected,
                signalInfo = slotSignalInfo(slot),
            )
        },
        activeSlotIndex = raw.slotIndex,
    )

    /** 徽章物理层摘要："LTE · B3 · -85 dBm" / "5G NR · n78 · -92 dBm"；无服务 → "" */
    private fun slotSignalInfo(slot: com.cellular.rfinspector.data.model.SimSlotInfo): String {
        val rat = slot.rat ?: return ""
        val strength = slot.rsrpDbm ?: slot.dbm
            ?: return rat.displayLabel   // 有制式无强度：至少报制式
        val band = when (rat) {
            RadioTechnology.NR, RadioTechnology.NR_NSA -> BandResolver.nrBandLabel(slot.channelNumber)
            RadioTechnology.WCDMA -> BandResolver.wcdmaBandLabel(slot.channelNumber)
            RadioTechnology.GSM -> BandResolver.gsmBandLabel(slot.channelNumber)
            else -> BandResolver.lteBandLabel(slot.channelNumber)
        }
        val bandPart = if (band.isEmpty()) "" else " · " + band
        return rat.displayLabel + bandPart + " · " + strength + " dBm"
    }

    fun toWifiPanel(raw: WifiRawData): WifiPanelState = WifiPanelState(
        isAvailable = raw.isAvailable,
        // 并发 >1 时以 "×N" 标注链路数（技术记号，不参与 i18n）
        ssid = raw.ssid?.let { if (raw.concurrentLinks > 1) it + " ×" + raw.concurrentLinks else it }.orEmpty(),
        bssid = raw.bssid.orEmpty(),
        ssidMasked = raw.ssidMasked,
        rssi = wifiRssiMetric(raw.rssiDbm),
        frequency = raw.frequencyMHz?.let { it.toString() + " MHz" }.orEmpty(),
        bandLabel = wifiBandLabel(raw.frequencyMHz),
        channelWidth = raw.channelWidthMHz?.let { it.toString() + " MHz" }.orEmpty(),
        linkSpeed = raw.rxLinkSpeedMbps?.let { it.toString() + " Mbps" }.orEmpty(),
        wifiStandard = standardLabel(raw.wifiStandardCode, raw.frequencyMHz),
        concurrentLinks = raw.concurrentLinks,
    )

    /** 顶层装配：原始包 + 权限状态 → DashboardUiState */
    fun toDashboard(bundle: DashboardRawBundle, permission: com.cellular.rfinspector.data.model.PermissionState): DashboardUiState {
        val cellularPanel = toCellularPanel(bundle.cellular)
        val wifiPanel = toWifiPanel(bundle.wifi)

        // 概览主指标优先级：蜂窝 RSRP（LTE/NR）> 蜂窝 dbm（WCDMA RSCP / GSM RSSI）
        // > Wi-Fi RSSI —— 每一级都是该制式的真实强度值，绝无跳过驻留蜂窝直取 Wi-Fi
        val primary: SignalMetric
        val sourceLabel: String
        if (bundle.cellular.isRegistered && bundle.cellular.rsrpDbm != null) {
            primary = cellularPanel.rsrp
            sourceLabel = bundle.cellular.rat.displayLabel
        } else if (bundle.cellular.isRegistered && bundle.cellular.dbm != null) {
            primary = cellularPanel.signalDbm
            sourceLabel = bundle.cellular.rat.displayLabel
        } else if (bundle.wifi.isAvailable && bundle.wifi.rssiDbm != null) {
            primary = wifiPanel.rssi
            sourceLabel = "Wi-Fi"
        } else {
            primary = SignalMetric.unavailable("dBm")
            sourceLabel = ""
        }

        return DashboardUiState(
            permission = permission,
            cellular = cellularPanel,
            wifi = wifiPanel,
            primaryMetric = primary,
            primarySourceLabel = sourceLabel,
            liveIndicators = (if (bundle.cellular.isRegistered) 1 else 0) + (if (bundle.wifi.isAvailable) 1 else 0),
        )
    }

    // ------------------------------------------------------------------
    // 展示字符串装配（技术名词不参与 i18n，见 RadioTechnology 的说明）
    // ------------------------------------------------------------------

    private fun formatChannel(rat: RadioTechnology, channel: Int?): String {
        if (channel == null) return ""
        return when (rat) {
            RadioTechnology.NR, RadioTechnology.NR_NSA -> "NR-ARFCN " + channel
            RadioTechnology.WCDMA -> "UARFCN " + channel
            RadioTechnology.GSM -> "ARFCN " + channel
            else -> "EARFCN " + channel
        }
    }

    /**
     * 连接态通信标准：制式（含 SA/NSA 判定，已在 Repository 完成）+ 双工模式。
     * 双工由频段号确定性推导（BandResolver）；WCDMA/GSM 全部为 FDD 制式（先验知识，
     * 不依赖 band 是否解析成功）。
     */
    private fun commStandardLabel(rat: RadioTechnology, band: Int?): String {
        if (rat == RadioTechnology.UNKNOWN) return ""
        // when 穷举：即使上方已提前 return，编译器不做枚举排除的流敏感分析，
        // UNKNOWN 分支必须显式列出
        val duplex = when (rat) {
            RadioTechnology.NR, RadioTechnology.NR_NSA -> BandResolver.nrDuplexOf(band)
            RadioTechnology.LTE -> BandResolver.lteDuplexOf(band)
            RadioTechnology.WCDMA, RadioTechnology.GSM -> "FDD"
            RadioTechnology.UNKNOWN -> null
        }
        return rat.displayLabel + (duplex?.let { " · " + it } ?: "")
    }

    private fun formatBand(rat: RadioTechnology, channel: Int?): String = when (rat) {
        RadioTechnology.NR, RadioTechnology.NR_NSA -> BandResolver.nrBandLabel(channel)
        RadioTechnology.WCDMA -> BandResolver.wcdmaBandLabel(channel)
        RadioTechnology.GSM -> BandResolver.gsmBandLabel(channel)
        else -> BandResolver.lteBandLabel(channel)
    }

    /**
     * 通信标准全识别（含频率联判）：
     *  * Wi-Fi 6E：11ax + 6 GHz 频段（≥5925 MHz）—— 仅凭 standard code 无法区分 6/6E，
     *    必须联判频率（FCC/ETSI 将 6E 定义为"11ax + 6GHz"的组合）；
     *  * Wi-Fi 7 (11be)：常量 API 33 才进入 SDK，SDK_INT 守卫 + 编译期常量内联双保险；
     *  * 11ad（60GHz DMG）独立标准。
     */
    private fun standardLabel(code: Int?, frequencyMHz: Int?): String = when {
        Build.VERSION.SDK_INT >= 33 && code == ScanResult.WIFI_STANDARD_11BE ->
            "802.11be (Wi-Fi 7)"
        code == ScanResult.WIFI_STANDARD_LEGACY -> "802.11a/b/g"
        code == ScanResult.WIFI_STANDARD_11N -> "802.11n (Wi-Fi 4)"
        code == ScanResult.WIFI_STANDARD_11AC -> "802.11ac (Wi-Fi 5)"
        code == ScanResult.WIFI_STANDARD_11AX && frequencyMHz != null && frequencyMHz >= 5_925 ->
            "802.11ax (Wi-Fi 6E)"
        code == ScanResult.WIFI_STANDARD_11AX -> "802.11ax (Wi-Fi 6)"
        code == ScanResult.WIFI_STANDARD_11AD -> "802.11ad"
        else -> ""    // UNKNOWN / null → 由 UI 显示"无数据"
    }
}
