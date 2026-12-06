package com.tsukimochi.comfyviewer.data

import com.tsukimochi.comfyviewer.core.IncrementalHistory

/**
 * ビューアーの画像の出どころ。いまは ComfyUI の生成履歴(/history)だけ。
 * 将来: PCの指定フォルダ（カスタムノードの /viewer/list・/viewer/file）を FolderImageSource として足す。
 */
interface ImageSource {
    val id: String
    val label: String
    /** サーバーから新しいものを取り込み、追加した枚数を返す */
    suspend fun sync(client: ComfyClient, store: ImageStore, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): Int
}

class HistoryImageSource : ImageSource {
    override val id = "history"
    override val label = "ComfyUIの生成履歴"

    /** 直近の同期で何回 /history を呼んだか（確認用） */
    var lastRequests = 0; private set
    /** 取り込めなかった履歴の数（PCで消された等） */
    var skipped = 0; private set

    override suspend fun sync(client: ComfyClient, store: ImageStore, onProgress: (Int, Int) -> Unit): Int {
        val r = IncrementalHistory.fetchNew({ client.history(maxItems = it) }, { store.isSeen(it) })
        lastRequests = r.requests
        val entries = r.newEntries
        val total = entries.sumOf { e -> e.images.count { !store.contains(com.tsukimochi.comfyviewer.core.ImageKeys.key(id, e.promptId, it)) } }
        var done = 0
        skipped = 0
        onProgress(0, total)
        // 新しい方から取り込む（一覧の上から埋まっていく）。
        // 「取り込み済み」の印は最後にまとめて付ける：途中で切れたら次回また全部見直す（落とし済みの画像は飛ばすので軽い）
        val finished = ArrayList<String>()
        for (e in entries) {
            try {
                store.ingest(e, id, FetchMode.THUMB, client) { done++; onProgress(done, total) }
            } catch (ex: ComfyHttpException) {
                // PC側で画像が消されている(404)など。ずっと引っかからないように「見た」ことにして先へ
                skipped++
            }
            if (e.finished) finished += e.promptId
        }
        store.markSeen(finished)
        return done
    }
}
