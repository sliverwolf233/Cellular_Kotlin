package com.cellular.rfinspector.data.mapper

import com.cellular.rfinspector.data.model.QualityLevel

/**
 * 单指标阈值组：既定义质量分界线，也定义 0%~100% 线性映射的量程。
 *
 * 阈值设定依据（可在评审时逐条对照）：
 *  * LTE RSRP（3GPP TS 36.133 9.1.1 / 工程惯例）：
 *      ≥ -80 dBm 极佳（贴近 eNB）；-90 尚可；-100 边缘；<-100 掉话风险高。
 *  * NR SS-RSRP（TS 38.133）：SSB 波束扫描使 NR 整体比 LTE 放宽约 5 dB。
 *  * RSRQ（36.133 9.1.2）：≥ -10 dB 干净载波；-20 以下高干扰/高负载。
 *  * SINR（RS-SINR / SS-SINR）：≥ 20 dB 近乎无干扰；≈ 0 dB 解调极限；
 *      负值意味着噪声强于信号（仍可能维持连接，但吞吐极差）。
 *  * Wi-Fi RSSI（802.11 工程经验值）：-55 极佳；-66 良好；-75 可用；
 *      更低则 MCS 与漫游体验显著劣化。
 */
data class MetricThresholds(
    /** ≥ 此值 → EXCELLENT */
    val excellentBoundary: Int,
    /** ≥ 此值 → GOOD */
    val goodBoundary: Int,
    /** ≥ 此值 → FAIR，否则 POOR */
    val fairBoundary: Int,
    /** 0% 对应的原始值（量程下限） */
    val scaleFloor: Int,
    /** 100% 对应的原始值（量程上限） */
    val scaleCeiling: Int,
) {
    init {
        // 阈值有序性由构造期断言保证，避免配置错误静默传播到 UI
        require(excellentBoundary > goodBoundary && goodBoundary > fairBoundary) {
            "Thresholds must be strictly descending"
        }
        require(scaleCeiling > scaleFloor) { "scaleCeiling must be greater than scaleFloor" }
    }

    /** 阈值判断 —— 所有质量分级决策集中于此，UI 层零逻辑 */
    fun levelOf(value: Int): QualityLevel = when {
        value >= excellentBoundary -> QualityLevel.EXCELLENT
        value >= goodBoundary -> QualityLevel.GOOD
        value >= fairBoundary -> QualityLevel.FAIR
        else -> QualityLevel.POOR
    }

    /**
     * 百分比换算：把 [scaleFloor, scaleCeiling] 线性映射到 0..100 并截断越界值。
     * 该百分比用于进度条强度渲染，不代表任何标准协议值。
     */
    fun percentOf(value: Int): Int {
        val span = (scaleCeiling - scaleFloor).toFloat()
        return (((value - scaleFloor) / span) * 100f).toInt().coerceIn(0, 100)
    }
}

/**
 * 阈值配置接口 —— “清晰的阈值配置接口，方便后续调整”。
 *
 * 调用方（如未来的 Settings 模块、A/B 实验、运营商定制）只需提供一个新的
 * [ThresholdConfig] 实现注入 [SignalQualityMapper]，无需改动任何转换代码。
 */
interface ThresholdConfig {
    /** LTE RSRP（dBm） */
    val lteRsrp: MetricThresholds
    /** NR SS-RSRP（dBm），相对 LTE 放宽 5 dB */
    val nrSsRsrp: MetricThresholds
    /** RSRQ（dB，两代制式通用） */
    val rsrq: MetricThresholds
    /** SINR（dB，两代制式通用） */
    val sinr: MetricThresholds
    /** Wi-Fi RSSI（dBm） */
    val wifiRssi: MetricThresholds
    /** WCDMA RSCP（dBm，取自 CellSignalStrengthWcdma.dbm） */
    val wcdmaRscp: MetricThresholds
    /** GSM RSSI（dBm，取自 CellSignalStrengthGsm.dbm） */
    val gsmRssi: MetricThresholds
}

/** 默认配置：面向路测/调试场景的工程经验值（来源见 [MetricThresholds] KDoc） */
object DefaultThresholdConfig : ThresholdConfig {
    override val lteRsrp = MetricThresholds(
        excellentBoundary = -80, goodBoundary = -90, fairBoundary = -100,
        scaleFloor = -140, scaleCeiling = -44,   // -140: LTE RSRP 测量下限；-44: 协议峰值上限
    )
    override val nrSsRsrp = MetricThresholds(
        excellentBoundary = -85, goodBoundary = -95, fairBoundary = -105,
        scaleFloor = -140, scaleCeiling = -44,
    )
    override val rsrq = MetricThresholds(
        excellentBoundary = -10, goodBoundary = -15, fairBoundary = -20,
        scaleFloor = -30, scaleCeiling = -3,
    )
    override val sinr = MetricThresholds(
        excellentBoundary = 20, goodBoundary = 13, fairBoundary = 0,
        scaleFloor = -10, scaleCeiling = 40,
    )
    override val wifiRssi = MetricThresholds(
        excellentBoundary = -55, goodBoundary = -66, fairBoundary = -75,
        scaleFloor = -100, scaleCeiling = -30,
    )
    // WCDMA RSCP 工程分级（TS 25.133 测量范围 -115..-25）：
    // ≥-70 极好（近基站）/ -85 良 / -100 边缘（语音尚可、数据差）
    override val wcdmaRscp = MetricThresholds(
        excellentBoundary = -70, goodBoundary = -85, fairBoundary = -100,
        scaleFloor = -120, scaleCeiling = -25,
    )
    // GSM RSSI 工程分级：≥-70 优 / -85 良 / -100 一般（< -100 掉话风险）
    override val gsmRssi = MetricThresholds(
        excellentBoundary = -70, goodBoundary = -85, fairBoundary = -100,
        scaleFloor = -113, scaleCeiling = -49,
    )
}
