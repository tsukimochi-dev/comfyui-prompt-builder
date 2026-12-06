# PLaMo 3 Translate をスマホ（Android）で動かせるか — 調べたこと（2026-12-05）

結論（先に）
- **動かせる。** 公式に GGUF（llama.cpp 用）があり、llama.cpp は PLaMo 3 に対応済み。最小の **0.8B（Q4_0 で 0.55GB）** ならスマホの CPU だけで実用的な速さ。
  PFN 自身も「機内モードのスマホで 0.8B を動かすデモ」を出している。
- ただし **アプリに入れるとアプリが大きくなる**（APK に同梱は 25MB 制限的に無理 → 初回にダウンロードしてアプリの中に置く形になる）、
  llama.cpp を JNI でビルドして組み込む手間がある、Snapdragon の NPU（Hexagon）では今は出力が壊れる不具合報告がある（CPU は正常）。
- **PC（自分の GPU）で 8B を動かして Tailscale 経由で呼ぶ** 方が、品質が一段上で、スマホの電池・容量も使わない。ComfyUI と同じく tailnet の中だけで待ち受ければ安全。
  PC が寝ているときだけ使えないのが弱点。

## 1. モデル（公式）
- 2026-11-05 公開。サイズは **0.8B / 2B / 8B / 31B**。53言語、前後の文脈・用語集の指定、日本語の常体／敬体の指定ができる。
  各サイズに BF16・FP8・W4A16・W4AFP8・NVFP4・**GGUF**・MLX-4bit がある。量子化しても精度はほぼ BF16 並み（Q2_K だけ少し落ちる）。
- GGUF のファイルサイズ（公式モデルカード）

| サイズ | Q4_K_M | Q4_0（スマホ向け） | Q3_K_M | Q2_K |
|---|---|---|---|---|
| 0.8B | 0.57 GB | **0.55 GB** | 0.49 GB | 0.41 GB |
| 2B | 1.81 GB | 1.70 GB | 1.50 GB | 1.23 GB |
| 8B | 5.28 GB | – | 4.31 GB | 3.45 GB |
| 31B | 19.53 GB | – | 15.86 GB | 12.61 GB |

  Q4_0 は「llama.cpp のモバイル向けバックエンド（Arm CPU・Adreno GPU・Hexagon NPU）に最適化カーネルがあるのでスマホ向け」と公式に書かれている。

## 2. 実行環境（ランタイム）
- **llama.cpp**：PLaMo 3 対応は PR #17304（2025-12-28 マージ）。PFN の CLI（plamo-translate-cli）は llama.cpp b11960 以降を指定。
  Android 用の公式ビルド（`llama-b12202-bin-android-arm64-snapdragon`）でも動作報告あり。
- 呼び方：`llama-server -m plamo-3-translate-…gguf --jinja --no-prefill-assistant` で OpenAI 互換の `/v1/chat/completions`、
  `chat_template_kwargs: {"target_lang": "en"}`。チャットテンプレートは GGUF に入っている。
- Android アプリに組み込むなら：llama.cpp を NDK でビルドして JNI で呼ぶ（arm64-v8a）。モデルは初回ダウンロードして `noBackupFilesDir` に置く（ギャラリー等とは無関係）。

## 3. 速さ（公開されている数字）
- スマホ（Xiaomi Pad 7 Pro / Snapdragon 8s Gen 3、**2B Q4_0、CPU 4スレッド**）：生成 **21.3 token/s**、プロンプト処理 102 token/s。
  Hexagon NPU だと 24 / 302 token/s だが **出力が空・文字化けになる不具合**（llama.cpp issue #31889、2026-11-08 時点で未解決）。→ 当面は CPU で。
- 0.8B は 2B の約 1/3 の重さなので、同じ端末の CPU ならもっと速い（推定。0.8B のスマホ実測値は見つからなかった）。
  プロンプト1本（英語で 50〜100 token 程度）なら 2B でも数秒、0.8B なら 1〜2 秒くらいの見込み。
- PC（GPU）側の参考：DGX Spark で 0.8B 343 / 2B 112 / **8B 42** / 31B 10 token/s、1文あたり中央値 0.20 / 0.58 / **1.70** / 6.51 秒。
  品質（COMET-22）は 0.8B 0.846 → 2B 0.855 → 8B 0.861 → 31B 0.864。M1 Max の llama.cpp で 2B が約 110〜140 token/s。

## 4. ライセンス（PLaMo Community License）
- **個人の趣味・学習など非商用は無料・登録不要**。売上10億円以下の商用は登録フォームを出せば無料、それ以上は別契約。
- 第三者に配る場合（アプリに同梱・ダウンロードで提供など）は「Built with PLaMo」の表示、ライセンスのコピー提供などの条件がある。
  自分のスマホで使うだけなら関係なし。人に配るなら UI に「Built with PLaMo」を出す必要あり。

## 5. スマホで動かす vs PC で動かして Tailscale 経由

| | スマホの中（0.8B / 2B） | PC（8B など）を Tailscale 経由 |
|---|---|---|
| 品質 | 0.8B でも既存の翻訳特化LLMより上（公式比較）。プロンプト翻訳なら十分 | 8B は一段上。固有名詞・言い回しに強い |
| 速さ | 2B CPU で約 21 token/s（1本数秒）、0.8B はさらに速い（推定） | GPU なら 8B でも 1 文 1〜2 秒 ＋ 通信 |
| 容量 | 0.55GB（0.8B Q4_0）〜1.7GB（2B Q4_0）をスマホに | スマホ側 0 |
| 電池・発熱 | 使うたびに CPU を数秒フルに使う | ほぼ無し |
| PCが寝ているとき | 使える（機内モードでも） | 使えない（ComfyUI と同じ） |
| アプリの手間 | llama.cpp を NDK でビルドして JNI、モデルのダウンロード管理。APK も数MB増える | `llama-server` を PC で起動して HTTP で呼ぶだけ（アプリは OkHttp で十分） |
| 安全 | 完全にスマホの中 | tailnet の中だけ。待ち受けは Tailscale の IP に限定（ComfyUI と同じ。全部のアドレスで待ち受ける設定にはしない） |

おすすめ：まず **PC で 8B（Q4_K_M 5.3GB）を `llama-server --host <TailscaleのIP>`** で立てて、アプリの「日→英」を
「ML Kit / PLaMo（PC）」から選べるようにするのが一番手軽で品質も高い。外出先で PC が寝ていても使いたくなったら、
スマホ内に 0.8B Q4_0 を入れる版を追加する（今の ML Kit 翻訳は小さく速いので、PC が使えないときの予備として残す）。

## 出典
- PFN ニュースリリース（2026-11-05）: https://www.preferred.jp/ja/news/pr20261105
- PFN Tech Blog（重み公開と開発の話）: https://www.preferred.jp/en/blog/tech/plamo-3-translate-weight-release
- Hugging Face コレクション: https://huggingface.co/collections/pfnet/plamo-3-translate
- 0.8B GGUF モデルカード（ファイルサイズ・Q4_0 はスマホ向け・ライセンス）: https://huggingface.co/pfnet/plamo-3-translate-0.8b-GGUF
- 2B GGUF モデルカード（llama-server の使い方・形式の選び方）: https://huggingface.co/pfnet/plamo-3-translate-2b-GGUF
- 8B GGUF: https://huggingface.co/pfnet/plamo-3-translate-8b-GGUF ／ 31B GGUF: https://huggingface.co/pfnet/plamo-3-translate-31b-GGUF
- llama.cpp PLaMo 3 対応 PR #17304: https://github.com/ggml-org/llama.cpp/pull/17304
- llama.cpp issue #31889（Android / Hexagon で出力が壊れる・CPU の速度）: https://github.com/ggml-org/llama.cpp/issues/31889
- plamo-translate-cli（llama.cpp の版・M1 Max の速度）: https://github.com/pfnet/plamo-translate-cli
- 4サイズの比較（DGX Spark、Unimon）: https://unimon.co.th/en/blog/plamo-3-translate-dgx-spark-benchmark
- PLaMo Community License: https://plamo.preferredai.jp/info/plamo-community-license-ja
