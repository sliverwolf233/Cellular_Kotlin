package com.cellular.rfinspector.data.model

/**
 * 无线接入技术（Radio Access Technology）。
 *
 * 注意：[displayLabel] 是 3GPP 技术标识（"LTE"、"5G NR" 等），属于全球通用的技术名词，
 * 不随系统语言变化 —— 这是 i18n 的惯例边界：只有“自然语言语义”文本才进 strings.xml。
 */
enum class RadioTechnology(val displayLabel: String) {
    LTE("LTE"),
    NR("5G NR"),           // SA 独立组网 / NR 锚点
    NR_NSA("5G NR NSA"),   // EN-DC：LTE 锚点 + NR 辅节点
    WCDMA("WCDMA"),
    GSM("GSM"),
    UNKNOWN("—");
}

/**
 * 蜂窝物理层原始快照。
 *
 * 契约：本类中的每个可空字段都代表“来源层已完成校验的有效值”。
 * Android 以 [Int.MAX_VALUE] / -1 表示“不可用”，DataSource 已将其过滤为 null，
 * 因此 Mapper 与 UI 层无需再猜测哨兵值 —— 这就是“严谨数据校验”的分层含义。
 */
data class CellularRawData(
    val timestampMillis: Long,
    val rat: RadioTechnology = RadioTechnology.UNKNOWN,
    /** 是否驻留在小区（CellInfo.isRegistered） */
    val isRegistered: Boolean = false,
    val operatorName: String? = null,
    /** LTE RSRP / NR SS-RSRP，单位 dBm */
    val rsrpDbm: Int? = null,
    /** 单位 dB，负值 */
    val rsrqDb: Int? = null,
    /** LTE RSSNR / NR SS-SINR，单位 dB */
    val sinrDb: Int? = null,
    /** 聚合信号强度（CellSignalStrengthgetDbm），单位 dBm */
    val dbm: Int? = null,
    /** 物理小区标识：LTE 0..1003 / NR 0..1007 */
    val pci: Int? = null,
    /** 信道号：LTE 为 EARFCN，NR 为 NR-ARFCN */
    val channelNumber: Int? = null,
    /** 由 BandResolver 从信道号推导的频段号 */
    val band: Int? = null,
    /** 双卡：当前展示小区所属卡槽（1 基；null = 未归属，如无 READ_PHONE_STATE 降级） */
    val slotIndex: Int? = null,
    /** 双卡：全部活动订阅的卡槽状态（无 READ_PHONE_STATE 时为空列表） */
    val simSlots: List<SimSlotInfo> = emptyList(),
) {
    /**
     * “信号指纹”：剔除时间戳后的副本。
     * 供 Flow 的 distinctUntilChangedBy 判断两次采样之间信号是否真正变化
     * （时间戳必然不同，若不去掉，去重将永远失效）。
     */
    val stableKey: CellularRawData get() = copy(timestampMillis = 0L)

    companion object {
        /** 无数据/权限缺失时的空快照 */
        val NONE = CellularRawData(timestampMillis = 0L)
    }
}

/**
 * 单张 SIM 卡的订阅状态（双卡场景）。
 * carrierName 为运营商名（系统返回，原样展示，不翻译）。
 */
data class SimSlotInfo(
    /** 1 基卡槽号（simSlotIndex + 1，面向工程师的 1 基显示） */
    val slotIndex: Int,
    val carrierName: String?,
    /** 该卡是否持有活跃数据连接（DATA_CONNECTED，双卡数据切换的实时判据） */
    val isDataConnected: Boolean,
    /** 该卡最强小区的制式（无服务 / 无 FINE 权限时 null） */
    val rat: RadioTechnology? = null,
    /** 该卡最强小区的 RSRP（WCDMA/GSM 物理上无此概念，为 null） */
    val rsrpDbm: Int? = null,
    /** 该卡最强小区的通用 dbm（WCDMA 即 RSCP、GSM 即 RSSI） */
    val dbm: Int? = null,
    /** 该卡最强小区的信道号（EARFCN/NR-ARFCN/UARFCN/ARFCN） */
    val channelNumber: Int? = null,
)

/**
 * Wi-Fi 链路原始快照（来自 ConnectivityManager 回调中的 WifiInfo）。
 */
data class WifiRawData(
    val timestampMillis: Long,
    /** 是否已连接 Wi-Fi 网络 */
    val isAvailable: Boolean = false,
    /** null = 未连接；masked = true 时表示系统因缺少精确定位权限隐藏了 SSID */
    val ssid: String? = null,
    val bssid: String? = null,
    val rssiDbm: Int? = null,
    /** 2.4G: 2412..2484 / 5G: 5160..5885 / 6G: 5955..7115 */
    val frequencyMHz: Int? = null,
    val channelWidthMHz: Int? = null,
    val rxLinkSpeedMbps: Int? = null,
    /** WifiInfo.WIFI_STANDARD_* 常量原始值，由 Mapper 翻译成人类可读标准 */
    val wifiStandardCode: Int? = null,
    /** 系统因缺少 ACCESS_FINE_LOCATION 而屏蔽 SSID/BSSID 时为 true（降级标志） */
    val ssidMasked: Boolean = false,
    /** STA+STA 并发链路总数（双 Wi-Fi 设备上 >1；本快照代表其中最强链路） */
    val concurrentLinks: Int = 1,
) {
    val stableKey: WifiRawData get() = copy(timestampMillis = 0L)

    companion object {
        val NONE = WifiRawData(timestampMillis = 0L)
    }
}

/**
 * 折线图采样点：同一时间片内蜂窝与 Wi-Fi 的联合快照。
 * 三路指标允许独立缺失（null = 该时间点无数据，图表自动断线）。
 */
data class ChartSample(
    val timestampMillis: Long,
    val rsrpDbm: Int? = null,
    val sinrDb: Int? = null,
    val wifiRssiDbm: Int? = null,
)

/** 仪表盘的原始数据包：Repository 聚合两路流后的产物，等待 Mapper 转换 */
data class DashboardRawBundle(
    val cellular: CellularRawData = CellularRawData.NONE,
    val wifi: WifiRawData = WifiRawData.NONE,
)
