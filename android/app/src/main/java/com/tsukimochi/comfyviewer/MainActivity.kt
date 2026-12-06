package com.tsukimochi.comfyviewer

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import com.tsukimochi.comfyviewer.ui.App
import com.tsukimochi.comfyviewer.ui.AppTheme
import com.tsukimochi.comfyviewer.ui.AppViewModel

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            // 設定で「画面を隠す」がオンならスクショ・最近のアプリ一覧のサムネを禁止
            LaunchedEffect(vm.secureScreen) {
                if (vm.secureScreen) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            AppTheme { App(vm) }
        }
    }
}
