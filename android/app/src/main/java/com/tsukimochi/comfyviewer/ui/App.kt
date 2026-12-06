package com.tsukimochi.comfyviewer.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.Surface
import androidx.compose.material3.NavigationRailItem

@Composable
fun App(vm: AppViewModel) {
    var tab by rememberSaveable { mutableStateOf(0) }
    var viewerKey by rememberSaveable { mutableStateOf<String?>(null) }
    // 全画面で左右にめくる範囲（開いたときの一覧。お気に入り絞り込み中ならその中だけ）
    var viewerKeys by remember { mutableStateOf<List<String>?>(null) }
    val images by vm.store.images.collectAsState()
    val ctx = LocalContext.current

    LaunchedEffect(vm.requestedTab) {
        vm.requestedTab?.let { tab = it; viewerKey = null; vm.requestedTab = null }
    }
    LaunchedEffect(vm.toast) {
        vm.toast?.let { Toast.makeText(ctx, it, Toast.LENGTH_SHORT).show(); vm.toast = null }
    }

    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val tabs = listOf(Triple("生成", Icons.Filled.Create, 0), Triple("ビューアー", Icons.Filled.Star, 1), Triple("設定", Icons.Filled.Settings, 2))
    val content: @Composable () -> Unit = {
        when (tab) {
            0 -> GenerateScreen(vm, onOpenImage = { viewerKeys = null; viewerKey = it.key })
            1 -> ViewerScreen(vm, images, onOpen = { img, list -> viewerKeys = list.map { it.key }; viewerKey = img.key })
            else -> SettingsScreen(vm)
        }
    }

    Box(Modifier.fillMaxSize()) {
        if (landscape) {
            // 横向きは左にナビゲーションレールを置いて縦の表示領域を広く
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Row(Modifier.fillMaxSize().systemBarsPadding()) {
                NavigationRail {
                    tabs.forEach { (label, icon, i) ->
                        NavigationRailItem(selected = tab == i, onClick = { tab = i }, icon = { Icon(icon, null) }, label = { Text(label) })
                    }
                }
                Box(Modifier.weight(1f).fillMaxSize()) { content() }
            } }
        } else Scaffold(
            bottomBar = {
                NavigationBar {
                    tabs.forEach { (label, icon, i) ->
                        NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Icon(icon, null) }, label = { Text(label) })
                    }
                }
            }
        ) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) { content() }
        }
        val pagerImages = remember(images, viewerKeys) {
            viewerKeys?.let { keys -> val m = images.associateBy { it.key }; keys.mapNotNull { m[it] } } ?: images
        }
        val start = viewerKey?.let { k -> pagerImages.indexOfFirst { it.key == k } }?.takeIf { it >= 0 }
        if (start != null) {
            BackHandler { viewerKey = null }
            FullscreenViewer(vm, pagerImages, start, onClose = { viewerKey = null })
        }
        if (vm.partsOpen) PartsPicker(vm, onClose = { vm.partsOpen = false; vm.pc.saveSession() })
    }
}
