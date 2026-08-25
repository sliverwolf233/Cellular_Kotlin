package com.cellular.rfinspector

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.cellular.rfinspector.ui.screens.DashboardScreen
import com.cellular.rfinspector.ui.theme.CellularRfTheme

/**
 * 单 Activity 架构 —— 全部 UI 由 Compose 承载。
 *
 * Manifest 中已声明 configChanges，旋转屏幕不重建本 Activity，
 * ViewModel 与采集管线在旋转全程存活（LIVE 徽标不闪烁、历史不丢失）。
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 沉浸式边到边：仪表盘延伸到状态栏/导航栏之下
        enableEdgeToEdge()
        setContent {
            CellularRfTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    DashboardScreen()
                }
            }
        }
    }
}
