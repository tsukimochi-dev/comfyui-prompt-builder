package com.tsukimochi.comfyviewer

import android.content.ClipboardManager
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tsukimochi.comfyviewer.data.ImageExport
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import java.io.File

/**
 * v3.3：長押しの コピー / ダウンロード。
 * 本物の MediaProvider は Robolectric に無いので、"media" の偽プロバイダで
 * 「どこに insert したか（Downloads だけ・Images には入れない）」「保存先のパス」「.nomedia」を確かめる。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class V33ExportTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val png = ByteArray(300) { (it * 7).toByte() }
    private lateinit var src: File
    private lateinit var media: FakeMedia

    class FakeMedia : ContentProvider() {
        data class Row(val id: Long, val collection: Uri, val values: ContentValues, val file: File)
        val inserts = ArrayList<Pair<Uri, ContentValues>>()
        val updates = ArrayList<Pair<Uri, ContentValues>>()
        val rows = LinkedHashMap<Long, Row>()
        val deleted = ArrayList<Long>()
        /** true にすると、画像の MIME の行を Images にも載っている扱いにする（ギャラリーに出ちゃう端末のまね） */
        var imagesFollowMime = false
        private var next = 100L
        override fun onCreate() = true
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri {
            val v = ContentValues(values); inserts += uri to v
            val id = next++
            rows[id] = Row(id, uri, ContentValues(v), File.createTempFile("media$id", ".bin"))
            return ContentUris.withAppendedId(uri, id)
        }
        override fun update(uri: Uri, values: ContentValues?, s: String?, a: Array<out String>?): Int {
            updates += uri to ContentValues(values)
            rows[ContentUris.parseId(uri)]?.values?.putAll(values); return 1
        }
        override fun delete(uri: Uri, s: String?, a: Array<out String>?): Int {
            val id = ContentUris.parseId(uri); deleted += id; return if (rows.remove(id) != null) 1 else 0
        }
        override fun query(uri: Uri, p: Array<out String>?, sel: String?, args: Array<out String>?, sort: String?): Cursor {
            val c = MatrixCursor(arrayOf(MediaStore.MediaColumns._ID))
            val isImages = uri.pathSegments.contains("images")
            rows.values.filter { r ->
                if (isImages) imagesFollowMime && r.values.getAsString(MediaStore.MediaColumns.MIME_TYPE)?.startsWith("image/") == true && args?.getOrNull(0) == r.id.toString()
                else args?.let { a -> r.values.getAsString(MediaStore.MediaColumns.RELATIVE_PATH) == a.getOrNull(0) && r.values.getAsString(MediaStore.MediaColumns.DISPLAY_NAME) == a.getOrNull(1) } ?: true
            }.forEach { c.addRow(arrayOf(it.id)) }
            return c
        }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
            ParcelFileDescriptor.open(rows[ContentUris.parseId(uri)]!!.file, ParcelFileDescriptor.parseMode(mode))
    }

    companion object {
        /**
         * FileProvider はパスの設定を static に覚えている。Robolectric はテストごとにアプリのデータの場所が変わるので、
         * 前のテストの場所が残らないように消す（実機ではデータの場所は変わらないのでテストだけの手当て）。
         */
        fun resetFileProviderCache() {
            runCatching {
                val f = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
                (f.get(null) as MutableMap<*, *>).clear()
            }
        }
    }

    @Before fun setUp() {
        resetFileProviderCache()
        src = File(ctx.noBackupFilesDir, "comfy_cache/images/ComfyUI_00042_.png").apply { parentFile!!.mkdirs(); writeBytes(png) }
        media = Robolectric.buildContentProvider(FakeMedia::class.java).create("media").get()
    }

    @Suppress("DEPRECATION")
    private fun publicDir() = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "ComfyViewer")

    @Test fun downloadGoesToDownloadsWithNomediaAndNotImages() {
        val r = ImageExport.download(ctx, src, "ComfyUI_00042_.png")
        assertTrue(r.toString(), r is ImageExport.Result.Saved)
        assertEquals("Download/ComfyViewer/ComfyUI_00042_.png", (r as ImageExport.Result.Saved).where)
        // .nomedia がフォルダにある
        assertTrue(File(publicDir(), ".nomedia").exists())
        // insert は Downloads だけ。Images / Video / Files には入れていない
        assertEquals(1, media.inserts.size)
        val (uri, v) = media.inserts.single()
        assertEquals(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), uri)
        assertTrue(media.inserts.none { it.first.pathSegments.contains("images") || it.first.pathSegments.contains("video") })
        assertEquals("Download/ComfyViewer/", v.getAsString(MediaStore.MediaColumns.RELATIVE_PATH))
        assertEquals("ComfyUI_00042_.png", v.getAsString(MediaStore.MediaColumns.DISPLAY_NAME))
        assertEquals(1, v.getAsInteger(MediaStore.MediaColumns.IS_PENDING))
        // 書き終わったら pending を外す・中身は原寸そのまま
        assertEquals(0, media.updates.last().second.getAsInteger(MediaStore.MediaColumns.IS_PENDING))
        assertArrayEquals(png, media.rows.values.single().file.readBytes())
        // アプリ内の原寸はそのまま残る
        assertTrue(src.exists())
        assertFalse(ImageExport.inImages(ctx, r.uri!!))
    }

    @Test fun nomediaFallsBackToMediaStoreWhenFileApiFails() {
        // フォルダの場所にファイルがあって mkdirs できない → MediaStore で .nomedia を作る
        publicDir().deleteRecursively(); publicDir().parentFile!!.mkdirs(); publicDir().writeText("x")
        val r = ImageExport.download(ctx, src, "a.png")
        assertTrue(r.toString(), r is ImageExport.Result.Saved)
        assertEquals(listOf(".nomedia", "a.png"), media.inserts.map { it.second.getAsString(MediaStore.MediaColumns.DISPLAY_NAME) })
        assertTrue(media.inserts.all { it.first == MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) })
        assertEquals("application/octet-stream", media.inserts[0].second.getAsString(MediaStore.MediaColumns.MIME_TYPE))
        assertTrue(media.inserts.all { it.second.getAsString(MediaStore.MediaColumns.RELATIVE_PATH) == "Download/ComfyViewer/" })
        publicDir().delete()
    }

    @Test fun ifGalleryWouldShowItTheSaveIsUndone() {
        media.imagesFollowMime = true
        val r = ImageExport.download(ctx, src, "secret.png")
        assertTrue(r.toString(), r is ImageExport.Result.Failed)
        assertTrue(media.rows.values.none { it.values.getAsString(MediaStore.MediaColumns.DISPLAY_NAME) == "secret.png" })
        assertEquals(1, media.deleted.size)
    }

    @Test fun copyPutsFileProviderUriOnClipboard() {
        val uri = ImageExport.copyToClipboard(ctx, src, "ComfyUI_00042_.png")
        assertEquals("content", uri.scheme)
        assertEquals(ctx.packageName + ".fileprovider", uri.authority)
        val clip = (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip!!
        assertEquals(uri, clip.getItemAt(0).uri)
        // 写しはキャッシュの clip/ だけ（前の写しは消える）
        val clipDir = File(ctx.cacheDir, "clip")
        assertEquals(listOf("ComfyUI_00042_.png"), clipDir.list()!!.toList())
        ImageExport.copyToClipboard(ctx, src, "b.png")
        assertEquals(listOf("b.png"), clipDir.list()!!.toList())
        assertArrayEquals(png, File(clipDir, "b.png").readBytes())
        // MediaStore には何も入れない
        assertTrue(media.inserts.isEmpty())
    }

    @Test fun missingFullImageFails() {
        val r = ImageExport.download(ctx, File(ctx.cacheDir, "none.png"), "none.png")
        assertTrue(r is ImageExport.Result.Failed); assertTrue(media.inserts.isEmpty())
    }

    @Test @Config(sdk = [28]) fun legacyNeedsPermissionThenWritesFileWithNomedia() {
        assertTrue(ImageExport.needsLegacyPermission())
        assertEquals(ImageExport.Result.NeedsPermission, ImageExport.download(ctx, src, "x.png"))
        val r = ImageExport.download(ctx, src, "x.png", legacyGranted = true)
        assertTrue(r.toString(), r is ImageExport.Result.Saved)
        assertArrayEquals(png, File(publicDir(), "x.png").readBytes())
        assertTrue(File(publicDir(), ".nomedia").exists())
        // 2回目は名前を変えて上書きしない
        val r2 = ImageExport.download(ctx, src, "x.png", legacyGranted = true) as ImageExport.Result.Saved
        assertEquals("Download/ComfyViewer/x(1).png", r2.where)
        assertTrue(media.inserts.isEmpty()) // メディアスキャンも MediaStore も使わない
    }
}
