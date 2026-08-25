package com.cellular.rfinspector.data.mapper

/**
 * 信道号 → 频段解析器。
 *
 * 为什么自己算而不用 CellIdentityLte.getBand()？
 *  * 该 API 的公开版本碎片化（不同 Android 版本行为不一）；
 *  * 3GPP 的 EARFCN→Band 区间表（TS 36.101 Table 5.7.3-1）与 NR-ARFCN 换算公式
 *    （TS 38.104 Table 5.4.2.1-1）是完全确定性的，自建表可单测、可离线、可追溯。
 *
 * 覆盖策略：优先覆盖全球主流陆地移动频段；未命中返回空串（UI 显示“无数据”），
 * 绝不猜测 —— 工程工具宁可缺失，不可错误。
 */
object BandResolver {

    // ---------- LTE: EARFCN 区间 → Band（TS 36.101 Table 5.7.3-1，DL 主流频段） ----------
    private val lteBandTable: List<Pair<IntRange, Int>> = listOf(
        0..599 to 1,        // 2100 IMT
        600..1199 to 2,     // 1900 PCS
        1200..1949 to 3,    // 1800 DCS —— 亚欧最常见
        1950..2399 to 4,    // 1700/2100 AWS
        2400..2649 to 5,    // 850 CLR
        2750..3449 to 7,    // 2600 IMS
        3450..3799 to 8,    // 900 E-GSM
        5010..5179 to 12,   // 700 lower A/B
        5180..5279 to 13,   // 700 upper C
        5730..5849 to 17,   // 700
        5850..5999 to 18,
        6000..6149 to 19,
        6150..6449 to 20,   // 800 EUDD
        8040..8689 to 25,   // 1900+
        8690..9039 to 26,   // 850+
        9210..9659 to 28,   // 700 APT
        36200..36349 to 34, // TDD 2010
        37750..38249 to 38, // TDD 2600
        38250..38649 to 39, // TDD 1900
        38650..39649 to 40, // TDD 2300
        39650..41589 to 41, // TDD 2500 —— 全球动态频谱共享热点
        43590..45589 to 42,
        45590..46589 to 43,
    )

    /** LTE 主流频段标称频率（MHz），仅用于 "B3 · 1800 MHz" 这类展示标签 */
    private val lteBandNominalMHz: Map<Int, Int> = mapOf(
        1 to 2100, 2 to 1900, 3 to 1800, 4 to 1700, 5 to 850, 7 to 2600, 8 to 900,
        12 to 700, 13 to 700, 17 to 700, 18 to 850, 19 to 850, 20 to 800, 25 to 1900,
        26 to 850, 28 to 700, 34 to 2000, 38 to 2600, 39 to 1900, 40 to 2300,
        41 to 2500, 42 to 3500, 43 to 3700,
    )

    fun lteBandOf(earfcn: Int?): Int? =
        earfcn?.let { e -> lteBandTable.firstOrNull { e in it.first }?.second }

    fun lteBandLabel(earfcn: Int?): String {
        val band = lteBandOf(earfcn) ?: return ""
        val nominal = lteBandNominalMHz[band]
        return if (nominal != null) "B" + band + " · " + nominal + " MHz" else "B" + band
    }

    // ---------- NR: NR-ARFCN → 频率（TS 38.104 Table 5.4.2.1-1 全局栅格） ----------
    /** 返回中心频率（MHz）；不在任何全局栅格区间时返回 null */
    fun nrFrequencyMHz(arfcn: Int?): Double? = when {
        arfcn == null -> null
        // FR1 低段：ΔF=5kHz，F = 5N kHz
        arfcn in 0..599_999 -> arfcn * 0.005
        // FR1 高段：ΔF=15kHz，F = 3000MHz + 15(N-600000) kHz
        arfcn in 600_000..2_016_666 -> 3000.0 + (arfcn - 600_000) * 0.015
        // FR2：ΔF=60kHz，F = 24250.08MHz + 60(N-2016667) kHz
        arfcn in 2_016_667..3_279_165 -> 24250.08 + (arfcn - 2_016_667) * 0.06
        else -> null
    }

    /** NR 频段表：Band → DL 频率范围（MHz）。顺序即匹配优先级（子集/窄带在前） */
    private data class NrBand(val number: Int, val dlMHz: ClosedFloatingPointRange<Double>)

    private val nrBandTable = listOf(
        NrBand(28, 758.0..788.0),
        NrBand(5, 869.0..894.0),
        NrBand(8, 925.0..960.0),
        NrBand(20, 791.0..821.0),
        NrBand(71, 617.0..652.0),
        NrBand(12, 729.0..746.0),
        NrBand(3, 1805.0..1880.0),
        NrBand(66, 2110.0..2189.0),   // 在 n1 之前匹配（n66 是 n1 的超集扩展）
        NrBand(1, 2110.0..2170.0),
        NrBand(2, 1930.0..1990.0),
        NrBand(25, 1930.0..1995.0),
        NrBand(70, 1995.0..2020.0),
        NrBand(34, 2010.0..2025.0),
        NrBand(39, 1880.0..1920.0),
        NrBand(38, 2570.0..2620.0),
        NrBand(41, 2496.0..2690.0),   // 在 n90 前匹配（传统 C-Band 归属）
        NrBand(90, 2496.0..2690.0),
        NrBand(40, 2300.0..2400.0),
        NrBand(51, 1427.0..1432.0),
        NrBand(50, 1432.0..1517.0),
        NrBand(78, 3300.0..3800.0),   // 在 n77 前匹配：n78 是 n77 子集，应优先精确命中
        NrBand(77, 3300.0..4200.0),
        NrBand(79, 4400.0..5000.0),
        // FR2 尽力而为（毫米波频段重叠复杂，按常见部署顺序）
        NrBand(258, 24250.0..27500.0),
        NrBand(261, 27500.0..28350.0),
        NrBand(257, 26500.0..29500.0),
        NrBand(260, 37000.0..40000.0),
    )

    fun nrBandOf(arfcn: Int?): Int? {
        val freq = nrFrequencyMHz(arfcn) ?: return null
        return nrBandTable.firstOrNull { freq in it.dlMHz }?.number
    }

    fun nrBandLabel(arfcn: Int?): String {
        val band = nrBandOf(arfcn) ?: return ""
        val freq = nrFrequencyMHz(arfcn)?.toInt() ?: return "n" + band
        return "n" + band + " · " + freq + " MHz"
    }

    // ---------- WCDMA: DL UARFCN → Band（3GPP TS 25.101 频段号区间，主流频段） ----------
    private val wcdmaBandTable: List<Pair<IntRange, Int>> = listOf(
        2_937..3_088 to 8,     // 900 E-GSM 邻段 —— 亚欧最常见 WCDMA
        4_357..4_458 to 5,     // 850 CLR
        9_262..9_538 to 2,     // 1900 PCS
        10_562..10_838 to 1,   // 2100 IMT —— 全球最常见
        1_162..1_513 to 3,     // 1800 DCS
        1_537..1_738 to 4,     // 1700 AWS
    )

    fun wcdmaBandOf(uarfcn: Int?): Int? =
        uarfcn?.let { u -> wcdmaBandTable.firstOrNull { u in it.first }?.second }

    fun wcdmaBandLabel(uarfcn: Int?): String {
        val band = wcdmaBandOf(uarfcn) ?: return ""
        return "B" + band
    }

    // ---------- GSM: ARFCN → Band（TS 45.005；注意 DCS1800 与 PCS1900 区间重叠） ----------
    // GSM 的 ARFCN 命名空间在不同 band 间复用：512..810 同时落在 DCS1800(512..885)
    // 与 PCS1900(512..810) 内，仅凭 ARFCN 无法区分 —— 诚实标注双归属，绝不猜。
    fun gsmBandLabel(arfcn: Int?): String {
        val a = arfcn ?: return ""
        return when (a) {
            in 0..124, in 975..1_023 -> "GSM900"
            in 128..251 -> "GSM850"
            in 259..293 -> "GSM450"
            in 306..340 -> "GSM480"
            in 512..810 -> "DCS1800 / PCS1900"   // ARFCN 区间重叠，无法消歧
            in 811..885 -> "DCS1800"
            else -> ""
        }
    }

    // ---------- 双工模式推导（连接态通信标准的组成部分） ----------
    // LTE：TS 36.101 频段编号约定 —— 33..53 为非成对 TDD 频段，其余（1..32 等）为 FDD
    fun lteDuplexOf(band: Int?): String? =
        band?.let { if (it in 33..53) "TDD" else "FDD" }

    // NR：TDD 频段集合（TS 38.101-1/2；50/51/75/76 为 SDL/SUL 补充频段，按 FDD 侧显示）
    private val nrTddBands = setOf(
        34, 38, 39, 40, 41, 46, 47, 48, 53, 77, 78, 79, 90, 96,
        257, 258, 260, 261,   // FR2 毫米波全部 TDD
    )

    fun nrDuplexOf(band: Int?): String? =
        band?.let { if (it in nrTddBands) "TDD" else "FDD" }
}
