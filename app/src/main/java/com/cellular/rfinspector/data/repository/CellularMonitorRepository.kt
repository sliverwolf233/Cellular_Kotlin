package com.cellular.rfinspector.data.repository

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.CellIdentityNr
import android.telephony.CellInfo
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellInfoWcdma
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.cellular.rfinspector.data.mapper.BandResolver
import com.cellular.rfinspector.data.model.CellularRawData
import com.cellular.rfinspector.data.model.RadioTechnology
import com.cellular.rfinspector.data.model.SimSlotInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.sample

/**
 * 蜂窝物理层数据仓库：把系统高频回调转成一条低频、去重、已校验的 Flow。
 *
 * API 合规性（Android 12+）：
 *  * 只使用 [TelephonyManager.registerTelephonyCallback]（API 31），
 *    严禁触碰已废弃的 PhoneStateListener；
 *  * 通过 CellInfoLte / CellInfoNr 读取 RSRP / RSRQ / RSSNR(SS-SINR) / PCI /
 *    EARFCN / NR-ARFCN，再由 BandResolver 推导频段。
 *
 * ─────────────────────────── Flow 节流策略（核心） ───────────────────────────
 * 回调 → callbackFlow → conflate → sample(500ms) → distinctUntilChangedBy → flowOn
 *
 *  * conflate：系统回调风暴（路测中每秒可触发多次 onCellInfoChanged）时只保留
 *    最新值，绝不背压阻塞系统回调线程；
 *  * sample(500)：固定 500ms 窗口取样。选 sample 而非 debounce 的原因：
 *    debounce 在信号静止（无回调）时永远不发射，折线图会“断流”；sample 保证
 *    图表以稳定 2Hz 节奏推进，同时把下游重组频率硬性封顶；
 *  * distinctUntilChangedBy(stableKey)：过滤“时间戳变了但信号没变”的重复帧 ——
 *    重复数据连 Compose 重组都不会触发（结构化相等短路），这是重组优化的第一道闸门；
 *  * flowOn(Default)：CellInfo 解析 / 频段查表全部移出主线程。
 */
// sample() 属 @FlowPreview API（kotlinx.coroutines 尚未稳定化），需显式 OptIn
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class CellularMonitorRepository(private val context: Context) {

    /** 采样窗口：500ms —— 2Hz 足够刻画信号趋势，且远低于 Compose 重组的经济频率 */
    fun cellularData(): Flow<CellularRawData> = callbackFlow {
        val telephony = context.getSystemService(TelephonyManager::class.java)
        if (telephony == null) {
            // 无电话硬件（纯 Wi-Fi 平板）：正常关闭流，由上层的空状态兜底
            close()
            return@callbackFlow
        }

        // 回调双通道：CellInfo（物理层）+ DisplayInfo（含 NSA 显示覆盖）。
        //
        // 权限模型（lint MissingPermission 合规 + 真实降级路径）：
        //  * CellInfoListener   → ACCESS_FINE_LOCATION（运行时）
        //  * DisplayInfoListener → READ_PHONE_STATE（运行时）
        // 两个接口拆成独立 callback，各自以 checkSelfPermission 前置守卫注册：
        // 未授权侧不注册、不调用 —— 无 SecurityException，同时构成数据降级
        // （无 FINE 时物理层静默缺失，UI 由权限横幅解释）。
        var latestDisplay: TelephonyDisplayInfo? = null
        var latestCells: List<CellInfo> = emptyList()

        fun emitNow() {
            trySend(parse(latestCells, latestDisplay, telephony))
        }

        val cellInfoCallback = object : TelephonyCallback(),
            TelephonyCallback.CellInfoListener {
            override fun onCellInfoChanged(cellInfoList: MutableList<CellInfo>) {
                latestCells = cellInfoList.toList()
                emitNow()
            }
        }

        val displayInfoCallback = object : TelephonyCallback(),
            TelephonyCallback.DisplayInfoListener {
            /** 覆盖网络类型：识别 EN-DC（LTE 锚点 + NR 辅节点）的 5G 显示 */
            override fun onDisplayInfoChanged(telephonyDisplayInfo: TelephonyDisplayInfo) {
                latestDisplay = telephonyDisplayInfo
                emitNow()
            }
        }

        val fineGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        val phoneStateGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.READ_PHONE_STATE,
        ) == PackageManager.PERMISSION_GRANTED

        // Android 12+ 官方注册方式（API 31）：仅 (Executor, TelephonyCallback) 两参。
        // flags 参数属于已废弃的 PhoneStateListener 体系，此 API 不存在该参数。
        if (fineGranted) {
            telephony.registerTelephonyCallback(context.mainExecutor, cellInfoCallback)
        }
        if (phoneStateGranted) {
            telephony.registerTelephonyCallback(context.mainExecutor, displayInfoCallback)
        }

        // 回调仅在“变化”时触发 —— 注册后立刻手动播报一次当前快照，
        // 否则 UI 要等到下一次信号变化才有首帧。
        if (fineGranted) {
            latestCells = runCatching { telephony.allCellInfo }.getOrDefault(emptyList())
        }
        emitNow()

        awaitClose {
            // awaitClose 保证协程取消时注销回调，杜绝泄漏（callbackFlow 的铁律）。
            // 对未注册侧调用 unregister 是无害 no-op，runCatching 双保险。
            runCatching {
                telephony.unregisterTelephonyCallback(cellInfoCallback)
                telephony.unregisterTelephonyCallback(displayInfoCallback)
            }
        }
    }
        .conflate()
        .sample(SAMPLE_INTERVAL_MS)
        .distinctUntilChangedBy { it.stableKey }
        .flowOn(Dispatchers.Default)

    // ------------------------------------------------------------------
    // 解析 + 校验
    // ------------------------------------------------------------------

    /** 中间快照：统一 LTE / NR / WCDMA / GSM 的字段形状，便于择优 */
    private data class CellSnapshot(
        val rat: RadioTechnology,
        val isRegistered: Boolean,
        val dbm: Int?,
        val rsrp: Int?,
        val rsrq: Int?,
        val sinr: Int?,
        val pci: Int?,
        val channel: Int?,
    )

    /** 卡槽聚合：订阅信息 + 该卡的物理层小区快照（双卡分离的载体） */
    private data class SlotData(
        val info: SimSlotInfo,
        val cells: List<CellSnapshot>,
    )

    private fun parse(
        cells: List<CellInfo>,
        display: TelephonyDisplayInfo?,
        telephony: TelephonyManager,
    ): CellularRawData {
        // 运营商名需要 READ_PHONE_STATE；未授权/无 SIM 时静默降级为 null
        val operator = runCatching { telephony.networkOperatorName }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }

        val slots = readSlotsWithCells(telephony)

        // 物理层择优池：per-subscription 小区（带卡槽归属）优先 —— 双卡下每个
        // 小区都知道自己属于哪张卡；无 READ_PHONE_STATE 时退回默认 TM 的列表
        // （归属未知，slotIndex = null）。两条路径互斥，避免同小区重复入池。
        val taggedPool: List<Pair<Int?, CellSnapshot>> = if (slots.isNotEmpty()) {
            slots.flatMap { sd -> sd.cells.map { sd.info.slotIndex to it } }
        } else {
            cells.mapNotNull { snapshotOf(it) }.map { null to it }
        }
        val best = chooseTagged(taggedPool) ?: return CellularRawData(
            timestampMillis = System.currentTimeMillis(),
            isRegistered = false,
            operatorName = operator,
            simSlots = slots.map { it.info },
        )
        val chosen = best.second

        // NSA 判定：物理层读自 LTE 锚点，但系统显示为 NR → 标记 NR_NSA
        val rat = when {
            chosen.rat == RadioTechnology.LTE && displayRat(display) == RadioTechnology.NR ->
                RadioTechnology.NR_NSA
            else -> chosen.rat
        }

        return CellularRawData(
            timestampMillis = System.currentTimeMillis(),
            rat = rat,
            isRegistered = chosen.isRegistered,
            operatorName = operator,
            rsrpDbm = chosen.rsrp,
            rsrqDb = chosen.rsrq,
            sinrDb = chosen.sinr,
            dbm = chosen.dbm,
            pci = chosen.pci,
            channelNumber = chosen.channel,
            band = when (rat) {
                RadioTechnology.NR, RadioTechnology.NR_NSA -> BandResolver.nrBandOf(chosen.channel)
                RadioTechnology.WCDMA -> BandResolver.wcdmaBandOf(chosen.channel)
                RadioTechnology.GSM -> null   // GSM 频段标签由 ARFCN 直接推导，无数值 band
                else -> BandResolver.lteBandOf(chosen.channel)
            },
            simSlots = slots.map { it.info },
            slotIndex = best.first,
        )
    }

    /**
     * 双卡订阅 + 按卡物理层装配（Cellular-Pro 逆向分析确认的同款路径）：
     *  * READ_PHONE_STATE → activeSubscriptionInfoList（订阅清单，显式守卫）；
     *  * ACCESS_FINE_LOCATION → 每张卡 createForSubscriptionId(subId).allCellInfo
     *    —— per-subscription 小区列表，双卡物理层分离的唯一公开通道；
     *  * 徽章强度 = 该卡最强小区（择优规则与全局一致）；
     *  * 任一权限缺失 → 对应部分降级（订阅空 / cells 空），绝不越权调用。
     */
    private fun readSlotsWithCells(telephony: TelephonyManager): List<SlotData> {
        val phoneGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.READ_PHONE_STATE,
        ) == PackageManager.PERMISSION_GRANTED
        if (!phoneGranted) return emptyList()

        val sm = context.getSystemService(SubscriptionManager::class.java) ?: return emptyList()
        val subs: List<SubscriptionInfo> =
            runCatching { sm.activeSubscriptionInfoList }.getOrNull() ?: return emptyList()
        val fineGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED

        return subs.sortedBy { it.simSlotIndex }.map { sub ->
            val perSubTelephony = runCatching {
                telephony.createForSubscriptionId(sub.subscriptionId)
            }.getOrNull() ?: telephony
            val cells = if (fineGranted) {
                runCatching { perSubTelephony.allCellInfo }
                    .getOrDefault(emptyList())
                    .mapNotNull(::snapshotOf)
            } else {
                emptyList()   // 无 FINE：徽章仍显示运营商/数据态，物理层留空
            }
            val best = chooseCell(cells)
            SlotData(
                info = SimSlotInfo(
                    slotIndex = sub.simSlotIndex + 1,
                    carrierName = sub.carrierName?.toString()?.takeIf { it.isNotBlank() },
                    isDataConnected = runCatching {
                        perSubTelephony.dataState == TelephonyManager.DATA_CONNECTED
                    }.getOrDefault(false),
                    rat = best?.rat,
                    rsrpDbm = best?.rsrp,
                    dbm = best?.dbm,
                    channelNumber = best?.channel,
                ),
                cells = cells,
            )
        }
    }

    /** 择优（带卡槽标签）：规则同 [chooseCell]，返回 <卡槽, 小区> 以保留归属 */
    private fun chooseTagged(
        pool: List<Pair<Int?, CellSnapshot>>,
    ): Pair<Int?, CellSnapshot>? {
        if (pool.isEmpty()) return null
        val priority = mapOf(
            RadioTechnology.NR to 0, RadioTechnology.LTE to 1,
            RadioTechnology.WCDMA to 2, RadioTechnology.GSM to 3,
        )
        return pool.sortedWith(
            compareByDescending<Pair<Int?, CellSnapshot>> { it.second.isRegistered }
                .thenBy { priority[it.second.rat] ?: 9 }
                .thenByDescending { it.second.dbm ?: Int.MIN_VALUE },
        ).first()
    }

    /** 择优：驻留小区优先；同级按制式现代化（NR > LTE > WCDMA > GSM），再比强度 */
    private fun chooseCell(candidates: List<CellSnapshot>): CellSnapshot? {
        if (candidates.isEmpty()) return null
        val priority = mapOf(
            RadioTechnology.NR to 0, RadioTechnology.LTE to 1,
            RadioTechnology.WCDMA to 2, RadioTechnology.GSM to 3,
        )
        return candidates
            .sortedWith(
                compareByDescending<CellSnapshot> { it.isRegistered }
                    .thenBy { priority[it.rat] ?: 9 }
                    .thenByDescending { it.dbm ?: Int.MIN_VALUE }
            )
            .first()
    }

    @Suppress("DEPRECATION") // NR_NSA_MMWAVE 自 API 31 废弃，但存量基站/老固件仍会上报，需兼容识别
    private fun displayRat(info: TelephonyDisplayInfo?): RadioTechnology? {
        info ?: return null
        return when (info.networkType) {
            TelephonyManager.NETWORK_TYPE_NR -> RadioTechnology.NR
            TelephonyManager.NETWORK_TYPE_LTE -> when (info.overrideNetworkType) {
                TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA,
                TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA_MMWAVE,
                TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED,   // API 31+ 官方替代（NR 载波聚合）
                -> RadioTechnology.NR
                else -> RadioTechnology.LTE
            }
            TelephonyManager.NETWORK_TYPE_UMTS,
            TelephonyManager.NETWORK_TYPE_HSDPA,
            TelephonyManager.NETWORK_TYPE_HSUPA,
            TelephonyManager.NETWORK_TYPE_HSPA,
            TelephonyManager.NETWORK_TYPE_HSPAP -> RadioTechnology.WCDMA
            TelephonyManager.NETWORK_TYPE_GPRS,
            TelephonyManager.NETWORK_TYPE_EDGE,
            TelephonyManager.NETWORK_TYPE_GSM -> RadioTechnology.GSM
            else -> null
        }
    }

    /**
     * CellInfo → CellSnapshot，内含逐字段校验：
     * 厂商实现常用 Int.MAX_VALUE / Int.MIN_VALUE / -1 表示“不可用”，
     * [Int.v] 同时过滤哨兵值与物理上不可能的取值（量程来自 3GPP 测量范围）。
     */
    private fun snapshotOf(info: CellInfo): CellSnapshot? = when (info) {
        is CellInfoLte -> {
            val id = info.cellIdentity
            val s = info.cellSignalStrength
            CellSnapshot(
                rat = RadioTechnology.LTE,
                isRegistered = info.isRegistered,
                dbm = s.dbm.v(-140..-44),
                rsrp = s.rsrp.v(-140..-44),
                rsrq = s.rsrq.v(-30..-3),
                sinr = s.rssnr.v(-20..43),
                pci = id.pci.v(0..1003),
                channel = id.earfcn.v(0..262_143),
            )
        }
        is CellInfoNr -> {
            val id = info.cellIdentity as CellIdentityNr
            val s = info.cellSignalStrength
            CellSnapshot(
                rat = RadioTechnology.NR,
                isRegistered = info.isRegistered,
                dbm = s.dbm.v(-140..-44),
                // SS-RSRP：CellSignalStrengthNr 的专用 getter（getSsRsrp 等）是
                // @SystemApi，公开 SDK 不可见（CI 编译已证实）。公开路径为 dbm ——
                // NR 制式下框架报告的 dbm 即 SS-RSRP 聚合值，数值等价。
                rsrp = s.dbm.v(-140..-44),
                // SS-RSRQ / SS-SINR：物理上存在，但公开 SDK 未暴露任何获取通道，
                // 诚实降级为 null（显示"无数据"），绝不以别的量冒充。
                rsrq = null,
                sinr = null,
                pci = id.pci.v(0..1007),
                channel = id.nrarfcn.v(0..3_279_165),
            )
        }
        is CellInfoWcdma -> {
            // getPsc/getUarfcn 为 API 29+ 公开方法，minSdk 31 下直接可用
            val id = info.cellIdentity
            CellSnapshot(
                rat = RadioTechnology.WCDMA,
                isRegistered = info.isRegistered,
                // WCDMA 的 dbm 即 RSCP（接收信号码功率），范围约 -120..-25 dBm
                dbm = info.cellSignalStrength.dbm.v(-120..-25),
                rsrp = null, rsrq = null, sinr = null,   // RSRP/RSRQ 是 LTE/NR 概念，物理不存在
                pci = id.psc.v(0..511),                  // 主扰码 PSC：0..511
                channel = id.uarfcn.v(0..16_383),        // UTRA 绝对射频信道号
            )
        }
        is CellInfoGsm -> {
            val id = info.cellIdentity
            CellSnapshot(
                rat = RadioTechnology.GSM,
                isRegistered = info.isRegistered,
                dbm = info.cellSignalStrength.dbm.v(-113..-49),   // RSSI
                rsrp = null, rsrq = null, sinr = null,
                pci = id.bsic.v(0..63),              // 基站识别码 BSIC（6 bit）
                channel = id.arfcn.v(0..1_023),      // 绝对射频信道号
            )
        }
        else -> null
    }

    /** 哨兵值 + 量程双重校验（“严谨的数据校验机制”的最小实现单元） */
    private fun Int.v(range: IntRange): Int? =
        takeIf { this != Int.MAX_VALUE && this != Int.MIN_VALUE && this != -1 && this in range }

    companion object {
        const val SAMPLE_INTERVAL_MS = 500L
    }
}
