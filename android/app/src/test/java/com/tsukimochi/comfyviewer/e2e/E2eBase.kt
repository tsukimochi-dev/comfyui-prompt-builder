package com.tsukimochi.comfyviewer.e2e

import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasAnyDescendant
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.tsukimochi.comfyviewer.MainActivity
import com.tsukimochi.comfyviewer.ui.AppViewModel
import com.github.takahirom.roborazzi.captureRoboImage
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.io.File

/**
 * E2E（Robolectric 上で本物のアプリを動かし、このマシンのローカルのモック ComfyUI に繋ぐ）。
 * 本物の ComfyUI（実機のPC / Tailscale）には絶対に繋がない：URL は 127.0.0.1 固定。
 */
abstract class E2eBase {
    companion object {
        val MOCK = "http://127.0.0.1:" + (System.getProperty("mock.port")?.toIntOrNull() ?: 8188)
        val SHOTS = File(System.getProperty("user.dir"), "build/e2e-screenshots").canonicalFile
        val http = OkHttpClient()

        fun mockGet(path: String): JSONObject =
            http.newCall(Request.Builder().url(MOCK + path).build()).execute().use { JSONObject(it.body!!.string()) }

        fun mockPost(path: String): JSONObject =
            http.newCall(Request.Builder().url(MOCK + path).post("{}".toRequestBody("application/json".toMediaType())).build())
                .execute().use { JSONObject(it.body!!.string()) }
    }

    /** アプリが起動する前に、接続先をローカルのモックにしておく */
    private val seed = object : TestRule {
        override fun apply(base: Statement, description: Description) = object : Statement() {
            override fun evaluate() {
                val ctx = ApplicationProvider.getApplicationContext<Context>()
                ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("server_url", MOCK).commit()
                // Robolectric ではハードウェアビットマップが描けないので、テストだけソフトウェア描画にする
                coil.Coil.setImageLoader(coil.ImageLoader.Builder(ctx).allowHardware(false).crossfade(false).build())
                beforeLaunch(ctx)
                base.evaluate()
            }
        }
    }

    open fun beforeLaunch(ctx: Context) {}

    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val chain: RuleChain = RuleChain.outerRule(seed).around(compose)

    val vm: AppViewModel get() = ViewModelProvider(compose.activity)[AppViewModel::class.java]

    fun waitFor(what: String, timeoutMs: Long = 30_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            compose.waitForIdle()
            if (cond()) return
            Thread.sleep(60)
            compose.mainClock.advanceTimeBy(100)
        }
        throw AssertionError("タイムアウト: $what")
    }

    fun shot(name: String) {
        SHOTS.mkdirs()
        compose.waitForIdle()
        // Coil のクロスフェードは SystemClock で進むので、Robolectric の時計も進める
        repeat(12) { Thread.sleep(120); org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(200)); compose.mainClock.advanceTimeBy(200); compose.waitForIdle() }
        // Robolectric ではダイアログが別ウィンドウになるので、全ウィンドウを重ねて1枚にする
        var out: android.graphics.Bitmap? = null
        compose.runOnUiThread {
            val g = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)
            @Suppress("UNCHECKED_CAST")
            val views = (g.javaClass.getDeclaredField("mViews").apply { isAccessible = true }.get(g) as List<android.view.View>)
                .filter { it.isShown && it.width > 0 && it.height > 0 }
            val base = views.first()
            val bmp = android.graphics.Bitmap.createBitmap(base.width, base.height, android.graphics.Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(bmp)
            base.draw(c)
            views.drop(1).forEach { v ->
                val lp = v.layoutParams as? android.view.WindowManager.LayoutParams
                if (lp != null && (lp.flags and android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0) c.drawColor(android.graphics.Color.argb((lp.dimAmount * 255).toInt().coerceIn(0, 255), 0, 0, 0))
                val loc = IntArray(2); v.getLocationOnScreen(loc)
                val x = if (loc[0] != 0 || v.width == base.width) loc[0] else (base.width - v.width) / 2
                val y = if (loc[1] != 0 || v.height == base.height) loc[1] else (base.height - v.height) / 2
                c.save(); c.translate(x.toFloat(), y.toFloat()); v.draw(c); c.restore()
            }
            out = bmp
        }
        File(SHOTS, name).outputStream().use { out!!.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
}
