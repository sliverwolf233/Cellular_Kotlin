package com.cellular.rfinspector.data.repository

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import java.util.concurrent.ConcurrentHashMap
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.ScanResult
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.cellular.rfinspector.data.model.WifiRawData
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
 * Wi-Fi 链路数据仓库。
 *
 * API 选型说明：WifiManager.getConnectionInfo() 自 API 31 起废弃，本仓库改用
 * ConnectivityManager.registerNetworkCallback(TRANSPORT_WIFI)，在
 * onCapabilitiesChanged 中通过 NetworkCapabilities.transportInfo 拿到系统持续
 * 刷新的 WifiInfo —— 同一份数据的现代非废弃通道，且注册即回放当前状态（天然首帧）。
 *
 * 权限降级行为：缺少 ACCESS_FINE_LOCATION 时系统自动屏蔽 SSID/BSSID
 * （transportInfo 返回 "<unknown ssid>"），RSSI/频率/速率不受影响 —— 捕获该状态
 * 打上 ssidMasked 标记，由 UI 显示“已隐藏（需精确定位权限）”。
 *
 * 节流管线与 [CellularMonitorRepository] 一致（conflate → sample → distinct），
 * 两条流在同一节拍下推进，图表时间轴严格对齐。
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class WifiMonitorRepository(private val context: Context) {

    fun wifiData(): Flow<WifiRawData> = callbackFlow {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        if (connectivity == null) {
            close()
            return@callbackFlow
        }

        // 只监听 Wi-Fi 传输网络；不指定 capability，避免错过无 Internet 的本地网络
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()

        // ---------- STA+STA 并发（双 Wi-Fi）正确性处理 ----------
        // 关键修复：单回调会对每条 Wi-Fi network 各自回调 onCapabilitiesChanged，
        // 直接 trySend 会导致双链路数据交替闪现（conflate 下互相覆盖）；
        // onLost 也会误清主链路。改为按 Network 维护链路表：
        //  * onCapabilitiesChanged 更新对应链路
        //  * onLost 仅移除该链路（主链路不受影响）
        //  * 每次变化后发射"最强链路"作为面板主数据，concurrentLinks 标注总数
        val links = ConcurrentHashMap<Network, WifiRawData>()

        fun emitStrongest() {
            if (links.isEmpty()) {
                trySend(WifiRawData(timestampMillis = System.currentTimeMillis()))
                return
            }
            val strongest = links.values.maxByOrNull { it.rssiDbm ?: Int.MIN_VALUE }
                ?.copy(
                    timestampMillis = System.currentTimeMillis(),
                    concurrentLinks = links.size,
                ) ?: return
            trySend(strongest)
        }

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(
                network: Network,
                networkCapabilities: NetworkCapabilities,
            ) {
                val info = networkCapabilities.transportInfo as? WifiInfo ?: return
                links[network] = parse(info)
                emitStrongest()
            }

            override fun onLost(network: Network) {
                links.remove(network)
                emitStrongest()
            }
        }

        connectivity.registerNetworkCallback(request, callback)
        // 注册即同步回放当前 Wi-Fi 状态（系统行为），无需手动补首帧

        awaitClose { runCatching { connectivity.unregisterNetworkCallback(callback) } }
    }
        .conflate()
        .sample(CellularMonitorRepository.SAMPLE_INTERVAL_MS)
        .distinctUntilChangedBy { it.stableKey }
        .flowOn(Dispatchers.Default)

    /** WifiInfo 校验 + 归一化（哨兵值与非法量程一律过滤为 null） */
    private fun parse(info: WifiInfo): WifiRawData {
        val rawSsid = info.ssid                       // 屏蔽时为 "<unknown ssid>"
        val masked = rawSsid == null || rawSsid.isBlank() || rawSsid.contains("unknown", ignoreCase = true)
        val rssi = info.rssi.takeIf { it != 127 && it in -127..0 }   // 127 = INVALID_RSSI
        val frequency = info.frequency.takeIf { it in 2_400..7_125 } // 2.4G/5G/6G 全量程

        // ---------- 真实值增强层：按 BSSID 匹配系统扫描缓存 ----------
        // WifiInfo 不公开 per-link 信道宽度（AOSP 中为 @SystemApi），但
        // ScanResult.channelWidth 是公开字段（API 21+）、ScanResult.getWifiStandard()
        // 为 API 31+ —— 与 minSdk 恰好对齐。系统扫描缓存由平台后台自动刷新，
        // 信道宽度/标准是 AP 静态属性，缓存时效（分钟级）完全够用。
        // 前提：ACCESS_FINE_LOCATION + 位置服务开启（权限横幅已覆盖该降级）。
        val scan = matchCurrentScanResult(info.bssid)
        val rxSpeed = info.rxLinkSpeedMbps.takeIf { it in 1..20_000 }

        return WifiRawData(
            timestampMillis = System.currentTimeMillis(),
            isAvailable = true,
            ssid = rawSsid?.takeIf { !masked },
            bssid = info.bssid?.takeIf { it.contains(":") && !masked },
            rssiDbm = rssi,
            frequencyMHz = frequency,
            channelWidthMHz = scan?.let(::channelWidthMHz),
            rxLinkSpeedMbps = rxSpeed,
            // 标准来源优先级：扫描匹配（API 31+ 全版本）> WifiInfo getter（API 33+）
            wifiStandardCode = scan?.wifiStandard
                ?: if (Build.VERSION.SDK_INT >= 33) info.wifiStandard else null,
            ssidMasked = masked,
        )
    }

    /** 在系统扫描缓存中定位当前关联 AP（BSSID 精确匹配，大小写归一） */
    private fun matchCurrentScanResult(bssid: String?): ScanResult? {
        if (bssid == null) return null
        // scanResults 标注 @RequiresPermission(ACCESS_FINE_LOCATION) ——
        // 显式守卫（lint MissingPermission 合规）：未授权时直接返回 null，
        // 与 SSID 被屏蔽同属权限降级路径，由权限横幅统一解释。
        val fineGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        if (!fineGranted) return null
        val wifiManager = context.getSystemService(WifiManager::class.java) ?: return null
        // 位置服务关闭时系统返回空列表 —— 同属权限降级
        val results = runCatching { wifiManager.scanResults }.getOrDefault(emptyList())
        // 注意：ScanResult 的 BSSID 是公有字段（大写 BSSID），不是 getter 方法
        // （对比 WifiInfo.getBssid() 是方法）—— 二者 API 形态不同
        return results.firstOrNull { it.BSSID.equals(bssid, ignoreCase = true) }
    }

    /** ScanResult 信道宽度常量（公开 API）→ MHz */
    private fun channelWidthMHz(result: ScanResult): Int? = when (result.channelWidth) {
        ScanResult.CHANNEL_WIDTH_20MHZ -> 20
        ScanResult.CHANNEL_WIDTH_40MHZ -> 40
        ScanResult.CHANNEL_WIDTH_80MHZ -> 80
        ScanResult.CHANNEL_WIDTH_160MHZ -> 160
        ScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ -> 160   // 80+80 聚合信道，等效 160 MHz
        else -> null
    }

}
