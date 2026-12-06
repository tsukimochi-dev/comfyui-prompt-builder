package com.tsukimochi.comfyviewer

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tsukimochi.comfyviewer.core.StyleMod
import com.tsukimochi.comfyviewer.core.ThumbStyle
import com.tsukimochi.comfyviewer.data.PartThumbs
import com.tsukimochi.comfyviewer.data.PartsSession
import com.tsukimochi.comfyviewer.data.TemplateRepo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** v3：サムネの取り込み（zip / Windows の並び）・テンプレートの保存（Android の上で） */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class V3RoboTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private fun jpg(w: Int = 280, h: Int = 373): ByteArray = ByteArrayOutputStream().also {
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF88AACC.toInt()) }.compress(Bitmap.CompressFormat.JPEG, 85, it)
    }.toByteArray()

    private fun zip(entries: List<Pair<String, ByteArray>>, cs: Charset): ByteArray = ByteArrayOutputStream().also { bo ->
        ZipOutputStream(bo, cs).use { z -> entries.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
    }.toByteArray()

    @Test fun thumbsZipImportWindowsLayoutUtf8AndSjis() {
        val root = File(ctx.cacheDir, "t_thumbs_" + System.nanoTime()).apply { mkdirs() }
        val t = PartThumbs(root)
        val img = jpg(800, 1000)
        val entries = listOf(
            "thumbs/白ブラウス.jpg" to img,
            "thumbs/mannequin/白ブラウス.jpg" to img,
            "thumbs/item/デニム_ショート.jpg" to img,
            "thumbs/mannequin/../../../evil.jpg" to img, // zip slip → 名前だけ使う
            "__MACOSX/thumbs/._白ブラウス.jpg" to img,
            "thumbs/readme.txt" to "x".toByteArray(),
        )
        val r = t.importZip({ ByteArrayInputStream(zip(entries, Charsets.UTF_8)) }, ctx.cacheDir)
        assertEquals(1, r.imported[ThumbStyle.PERSON]); assertEquals(2, r.imported[ThumbStyle.MANNEQUIN]); assertEquals(1, r.imported[ThumbStyle.ITEM])
        assertEquals(2, r.skipped)
        assertTrue(t.has(ThumbStyle.PERSON, "白ブラウス") && t.has(ThumbStyle.MANNEQUIN, "白ブラウス"))
        assertTrue(t.has(ThumbStyle.ITEM, "デニム/ショート")) // Windows と同じ名前の置き換え（/ → _）
        assertFalse(File(root, "evil.jpg").exists() || File(root.parentFile, "evil.jpg").exists())
        assertTrue(File(t.styleDir(ThumbStyle.MANNEQUIN), "evil.jpg").exists())
        // 小さく縮めて保存・ギャラリーに出さない
        val f = t.file(ThumbStyle.PERSON, "白ブラウス")
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(f.path, o)
        assertTrue("${o.outWidth}x${o.outHeight}", maxOf(o.outWidth, o.outHeight) <= PartThumbs.MAX)
        ThumbStyle.entries.forEach { assertTrue(File(t.styleDir(it), ".nomedia").exists()) }

        // Windows の「圧縮フォルダー」（Shift_JIS のファイル名）
        val sj = Charset.forName("MS932")
        val r2 = t.importZip({ ByteArrayInputStream(zip(listOf("thumbs/item/麦わら帽子.jpg" to img), sj)) }, ctx.cacheDir)
        assertEquals(1, r2.total)
        assertTrue(t.has(ThumbStyle.ITEM, "麦わら帽子"))

        // フォールバック：マネキンが無ければ人物 → 単体
        assertEquals(ThumbStyle.ITEM, t.resolve("麦わら帽子", ThumbStyle.MANNEQUIN)!!.second)
        assertEquals(ThumbStyle.MANNEQUIN, t.resolve("白ブラウス", ThumbStyle.MANNEQUIN)!!.second)
        assertEquals(ThumbStyle.PERSON, t.resolve("白ブラウス", ThumbStyle.ITEM)!!.second)
        assertNull(t.resolve("ない部品", ThumbStyle.PERSON))
        // 作り直したときと同じく、新しく開いても一覧が戻る
        val again = PartThumbs(root)
        assertEquals(t.total(), again.total())
        again.delete(ThumbStyle.ITEM, "麦わら帽子"); assertFalse(again.has(ThumbStyle.ITEM, "麦わら帽子"))
        again.clearAll(); assertEquals(0, again.total())
        assertEquals("a_b_c_d_e_f_g_h_i", PartThumbs.sanitize("a\\b/c:d*e?f\"g<h>i"))
    }

    @Test fun templatesImportSwitchDeleteAndSessions() {
        val root = File(ctx.cacheDir, "t_tpl_" + System.nanoTime()).apply { mkdirs() }
        val repo = TemplateRepo(ctx, root)
        assertEquals(1, repo.list().size)
        val text = """{"categories":[{"id":"outfit","name_ja":"服装","multi":true,"groups":[{"name_ja":"私服","items":[{"ja":"白ブラウス","en":"a white blouse"}]}]}]}"""
        val t = repo.import(text, "my_parts.json")
        assertEquals("my_parts", t.name)
        assertEquals(2, repo.list().size)
        assertTrue(repo.load(t.id).flatMap { it.allParts }.any { it.ja == "白ブラウス" })
        assertThrows(Exception::class.java) { repo.import("{}", "bad.json") }
        assertEquals(2, repo.list().size)
        // 途中経過はテンプレートごと
        val s = PartsSession(setOf("a", "b"), setOf("b"), mapOf("a" to StyleMod(color = "pink")), "free")
        repo.saveSession(t.id, s)
        assertEquals(s, repo.loadSession(t.id))
        assertNull(repo.loadSession(TemplateRepo.BUILTIN))
        repo.delete(t.id)
        assertEquals(1, repo.list().size)
        assertNull(repo.loadSession(t.id))
        repo.delete(TemplateRepo.BUILTIN) // 同梱は消せない
        assertEquals(1, repo.list().size)
        assertTrue(root.walk().none { it.name.endsWith(".json") && it.name.startsWith(t.id) })
    }
}
