# ComfyUI Prompt Viewer (Android)

A native **Kotlin / Jetpack Compose** Android client for a **self-hosted [ComfyUI](https://github.com/comfyanonymous/ComfyUI)**, built around one idea: **assemble prompts from bilingual (Japanese / English) parts instead of typing them**, then generate, browse and re-run images straight from your phone.

> Personal project. Not affiliated with, endorsed by, or sponsored by Comfy Org / ComfyUI. Issues and pull requests are welcome, but I handle them when I can.

<p align="center">
  <img src="docs/screenshots/01_parts_outfit_layers.png" width="23%" alt="Outfit picker with body-part x layer slots">
  <img src="docs/screenshots/02_style_sheet.png" width="23%" alt="Per-part color / tone / pattern / material sheet">
  <img src="docs/screenshots/03_part_thumbnails.png" width="23%" alt="Parts shown as thumbnails">
  <img src="docs/screenshots/04_generate_done.png" width="23%" alt="Generate screen with result">
</p>
<p align="center">
  <img src="docs/screenshots/06_parts_person_chips.png" width="23%" alt="Character parts as chips">
  <img src="docs/screenshots/05_history_viewer.png" width="23%" alt="Date-grouped history viewer">
  <img src="docs/screenshots/07_style_sheet_materials.png" width="23%" alt="Per-part style sheet with new materials">
</p>
<p align="center">
  <img src="docs/screenshots/08_parts_person_slots.png" width="23%" alt="Character tab with hair / face / body slot buttons">
  <img src="docs/screenshots/09_outfit_slot_markers.png" width="23%" alt="Slot markers: hollow circle or a dot in the chosen color">
  <img src="docs/screenshots/11_pose_current_selection.png" width="23%" alt="Current selection shown at the top of a tab">
  <img src="docs/screenshots/10_jump_highlight.png" width="23%" alt="Jumping to a selected part and highlighting it">
</p>
<p align="center">
  <img src="docs/screenshots/12_pose_simple.png" width="23%" alt="Pose tab, simple mode: whole-body pose plus actions">
  <img src="docs/screenshots/13_pose_detail.png" width="23%" alt="Pose tab, detailed mode: posture, head, arms and legs">
  <img src="docs/screenshots/14_skin_palette.png" width="23%" alt="Skin color palette with human and fantasy colors">
  <img src="docs/screenshots/15_viewer_longpress_menu.png" width="23%" alt="Long-press menu in the viewer: copy or download">
</p>
<p align="center">
  <img src="docs/screenshots/16_action_merged.png" width="23%" alt="The old gesture tab merged into the pose tab's action slot">
  <img src="docs/screenshots/17_pose_arm_hand.png" width="23%" alt="Detailed pose mode with separate right arm / right hand / left arm / left hand slots">
  <img src="docs/screenshots/18_haircolor_marker.png" width="23%" alt="Hair color shows the selected circle marker">
</p>

(Screenshots are produced by the automated Robolectric end-to-end test against the bundled mock ComfyUI server, so all images are neutral placeholder images.)

## What's new in v3.4

- **The "Gesture" tab is merged into the Pose tab's Action slot** (13 categories now). Its groups (hand positions / holding & touching / other actions) stay as they were inside Action. Nothing was dropped: of the 51 bundled gesture parts only one exact duplicate (same English text, "carrying shopping bags") was folded into the existing action, and two parts were renamed so identical names don't sit side by side (the gesture "waving a hand" -> 小さく手を振る, "holding an umbrella" -> 傘を持つ). Action: 23 -> **73**. Old saves (selections, muted parts, colors, your own added / edited / deleted parts) are migrated automatically, and imported templates with a gesture category are merged too. The old gesture parts keep their upper-body thumbnail base.
- **More running poses**: posture gets running / jogging / full sprint / light trot / sprint start / marathon-style, and whole-body poses get riverside jogging, park running, sprinting past, running while looking back and marathon runner.
- **Hair color shows the circle marker again** when a part is selected (a "selected" mark). It still has no color button and takes no extra color.
- **Arms and hands are separate slots**: right arm, right hand, left arm, left hand (detailed mode shows 8 slots in 2 rows of 4). **Arm = position and bend / extend** (17 parts each: bent, straight, out to the side, behind the back, raised, hand on hip...), **hand = hand shape** (15 parts each: open palm, palm up, spread fingers, loosely curled, fist, peace sign, pointing, thumbs up, OK sign, index finger up, relaxed, holding something, finger heart, pinching, waving). The old 12 + 12 parts were redistributed (9 arm + 3 hand per side) and old ids are migrated.
- **Harmless lying / reclining poses are back** (lying down, looking at the sky, lying on grass, on the beach sand, reading while lying on her side, lying on her back). The other three removed in v3.3 (hugging a cushion, reclining sideways on a couch, looking at a smartphone while lying down) came back too after approval (2026-12-10); none of them mentions a bed or bedroom.
- 13 categories, 1,488 bundled parts, 1,556 with the outfit parts. Version 3.4 (versionCode 7); same debug signing key, so it installs over v3.3.

## What's new in v3.3

- **Pose tab rebuilt as a slot picker** with a **Simple / Detailed** switch. Simple: one **whole-body pose** plus any number of **actions** stacked on top. Detailed: **posture, action, head & neck, right arm & hand, left arm & hand, legs** (one item each, except actions). If any detailed part (posture / head / arms / legs) is chosen, the whole-body pose is left out of the prompt ("detailed wins") but stays selected, struck through in the current-selection strip, and comes back when you remove the detailed parts. No warnings or blocking.
- Existing poses keep their ids, so old saves still work. "Climbing stairs", "going down stairs" and "riding a bicycle" now live in the action slot. **73 new pose parts** (posture 11, action 20, head & neck 8, right arm 12, left arm 12, legs 10). Head and arm parts use an upper-body mannequin for thumbnails. (Harmless lying poses were removed in v3.3 and came back in v3.4.)
- **Hair color slot**: no circle / dot marker and no color button (the hair-color parts already are colors). Coloring a hairstyle or bangs works as before.
- **Skin slot gets its own palette**, separate from the clothing / hair colors: human skin tones (porcelain, fair, light, natural, olive, tan, brown, deep dark brown) and non-human colors (pale ashen, gray, red, blue, green, purple, gold, silver). The prompt reads `..., blue skin`; the new part "skin color only" gives just `blue skin`. Restoring from an image brings the color back.
- **Viewer long-press menu**: long-press a full-size image to **copy** it to the clipboard (shared through a FileProvider from a single temporary copy in the app cache) or **download** it to `Download/ComfyViewer/`. The folder gets a `.nomedia` file, the image is registered only in MediaStore *Downloads* (never in *Images*), and if a device would still list it in the gallery the save is undone. Android 8-9 asks for the write permission (maxSdkVersion 28) and writes the file directly without a media scan. Everything else stays in app-private storage.
- 14 categories, 1,429 bundled parts, 1,497 with the outfit parts. Version 3.3 (versionCode 6); same debug signing key, so it installs over v3.2.

## What's new in v3.2

- **Character tab rebuilt as a slot picker**, the same way the outfit picker works: the old "Character" and "Expression / gaze" tabs are merged into one **Character** tab with three rows of slot buttons - **Hair** (hairstyle, bangs, hair color), **Face** (face features, eyes, expression, gaze, makeup) and **Body** (age, body type, skin, mood). Bangs, expression, gaze and age take one item each (picking another replaces it); the rest take several. No parts were dropped (334 character parts). The dice only shuffles the current slot.
- **Hair and eye color from the color sheet** - give the chosen hairstyle or eyes any of the 29 colors (color + tone only), e.g. `a pastel pink high ponytail`. Restoring from an image brings the color back.
- **Slot markers** on the outfit and character buttons: a hollow circle when a part is chosen without a color, a dot filled with the chosen color when it has one, nothing when the slot is empty.
- **Every tab shows its current selection at the top** (pose, location, ...), and selected parts are check-marked in the list. Tapping a selected part (there or in the "Selected" tab) switches to its tab and slot, **scrolls to the part and briefly highlights it**.
- Old saves are migrated automatically: selections, muted parts, your own added / edited / deleted parts from the old expression tab (`expression|...` ids) move to `person|...`. Imported templates with an expression category are merged the same way.
- No conflict warnings or blocking between parts, on purpose. 14 categories, 1,431 parts in total (unchanged). Version 3.2 (versionCode 5); same debug signing key, so it installs over v3.1.

## What's new in v3.1

- The parts search hint is just "部品をさがす" so it fits on one line on a phone.
- Per-part style sheet: **11 new colors** (emerald green, sage green, mint green, mustard, terracotta, camel, milk-tea beige, bordeaux, charcoal gray, champagne gold, silver) and **9 new materials** (tweed, linen, suede, tulle, organza, mohair, fleece, ribbed knit, cashmere wool). The sheet grows up to 85% of the screen height and scrolls inside.
- The outfit category's separate "Color" and "Material" groups are gone (styling is per part now): 1,363 bundled parts, 1,431 with the outfit parts. Old saved selections that point at the removed parts load fine (ignored); restoring from an old image keeps those phrases as free text.
- Outfit slot picker compacted into **3 rows** that fit a 400 dp phone: head / legs / accessories / full outfit; upper body outer / inner / base; lower body outer / inner / base. Tap a layer to select that slot directly. Buttons show the chosen item (ellipsized) and a dot when something is selected.
- Version 3.1 (versionCode 4). Same debug signing key, so it installs over v3.

## Features

- **Bilingual prompt parts** - **1,488 built-in parts** (1,556 with the modular outfit parts) in 13 categories (art style, character incl. expression / gaze, outfit, pose incl. actions / gestures, location, season/time/weather, composition/camera, light/mood, color palette, props, interaction, effects, quality/negatives). Every part has a Japanese label and an English prompt fragment. Search, add, edit and delete your own, pick an aspect ratio and the image size follows, one-tap dice per category.
- **Outfit picker: body part x layer** - three compact rows of buttons next to a small tappable silhouette - head / legs / accessories / full outfit, then the **outer / inner / base** layers of the upper body, then the same three for the lower body - with one item per slot. Each button shows the item you picked. Outfits are ordered correctly in the final prompt.
- **Character picker: hair / face / body** (v3.2) - slot buttons for hairstyle, bangs, hair color, face, eyes, expression, gaze, makeup, age, body type, skin and mood, with hair and eye colors from the color sheet.
- **Per-part style** - color (29), tone (5), pattern (8), sheerness (2) and material (19) for each outfit part, merged into natural English word order (e.g. `wearing a pastel pink floral chiffon t-shirt`). Temporarily mute a part without losing it.
- **Part thumbnails** - show parts as chips or as medium / large thumbnails. Import thumbnail folders / zips, or **generate them in the app** through your own ComfyUI (stored small, inside the app only).
- **Templates** - load other parts sets (same JSON format as `prompt-parts/merged.json`), switch and delete them; selections are remembered per template.
- **Restore parts from an image** - open a generated image and rebuild the part selection (and styles) from its prompt.
- **Generate** - model / size / seed / steps / CFG / sampler / scheduler from your server's `object_info`, live progress and previews over WebSocket, interrupt, **queue** (xN), import your own API-format workflow (auto-detects the nodes to fill).
- **History, queue and cache** - date-grouped grid of the server history, incremental sync, pinch-zoom full-screen viewer, favorites, "regenerate with the same / a new seed", cache usage by day with selective cleanup. Images are kept **inside the app, not in the phone gallery**.
- **Offline JA <-> EN translation** - on-device Google ML Kit translation (about 30 MB model, downloaded once).
- **Tailscale-friendly** - plain `http://` is allowed for `*.ts.net` (the Tailscale tunnel is encrypted); no cloud, no account, no analytics.

## Requirements

- A running ComfyUI (recent version recommended) reachable from the phone.
- Android 8.0+ (minSdk 26), arm64 phone or x86_64 emulator.
- To build: JDK 17 and the Android SDK (platform 34). The Gradle wrapper is included.

## Server setup (ComfyUI side)

By default ComfyUI listens on `127.0.0.1` only. Make it reachable **only through your Tailscale address**:

```bash
python main.py --listen <your-tailscale-ip> --port 8188   # e.g. 100.x.y.z - do NOT use 0.0.0.0
```

- Allow TCP 8188 inbound for your private / Tailscale network in the PC firewall.
- `--enable-cors-header` is **not** needed (native app, no browser).
- In the app: Settings -> ComfyUI URL -> `http://<your-pc>.<your-tailnet>.ts.net:8188` (or `http://<your-tailscale-ip>:8188`) -> Save & connect.

### Security note

ComfyUI has no authentication. **Do not expose it to the internet** (no port forwarding, no `0.0.0.0` on a public network). Keep it inside a private network such as Tailscale. The app stores generated images in app-private storage (not the gallery), and has an optional "hide screen" mode (`FLAG_SECURE`). Only the v3.3 long-press "download" writes outside the app, to `Download/ComfyViewer/` with `.nomedia`, and not into the gallery.

## Build

```bash
cd android
./gradlew assembleDebug            # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest        # unit + Robolectric tests
```

Install the debug APK with `adb install -r app/build/outputs/apk/debug/app-debug.apk` (or copy it to the phone and allow "install unknown apps").

### End-to-end tests with a mock ComfyUI

`mock_server/mock_comfyui.py` (Python 3, `aiohttp`, `Pillow`) speaks the same REST / WebSocket protocol as ComfyUI (queue, progress, binary previews, history, `/view`, errors) so the whole app can be tested without a GPU:

```bash
pip install aiohttp pillow
python3 mock_server/mock_comfyui.py --output /tmp/mock_out --extra-history 60 --step-delay 0.2 &   # start fresh each run
cd android
./gradlew testDebugUnitTest -Pe2e --tests '*AppE2eTest*'      # screenshots -> app/build/e2e-screenshots/
# if port 8188 is busy: mock_comfyui.py --port 8288 ... and add -PmockPort=8288 (both stay on 127.0.0.1)
```

`python3 mock_server/protocol_check.py` is a quick protocol smoke test. It runs the app's real UI on the JVM (Robolectric + Compose test) against the mock and also takes the screenshots in `docs/screenshots/`.

## Project layout

```
android/app/src/main/java/com/tsukimochi/comfyviewer/
  core/   protocol, workflow patching, prompt parts, outfit slots / styles
  data/   ComfyUI client, image store / cache, settings, translator, parts & thumbnails, long-press copy / download (ImageExport)
  ui/     Compose screens (generate, viewer, parts picker, settings)
android/app/src/main/assets/   bundled parts (prompt_parts.json) and default workflow
android/app/src/test/          unit tests + Robolectric E2E
mock_server/                   mock ComfyUI + protocol check
prompt-parts/merged.json       the bundled parts in readable form
prompt-parts/v34_merge_arms_run.py   v3.4 data step: gesture -> action, arm/hand slots, running, harmless lying poses (run with --public, after the v3.3 step)
prompt-parts/v33_pose_skin_parts.py  v3.3 data step: pose slots and "skin color only" (run with --public)
docs/                          screenshots and research notes
```

## Built with Grok

This app was **designed, implemented, built and tested together with Grok Bot**, an AI assistant powered by Grok. Grok Bot wrote the Kotlin / Compose code, the mock server and the test suites (unit tests plus a Robolectric end-to-end suite), ran the Gradle builds and iterated on the UI from my feedback. I steered the product decisions and used the app on my own phone.

## Data note

The bundled parts set is intentionally **all-ages / family-friendly** (everyday and work fashion, uniforms, dresses, loungewear, plain base-layer items such as camisole tops and under-skirt leggings). You can load your own parts JSON as a template.

## License

[MIT](LICENSE) (c) 2026 tsukimochi-dev. Third-party libraries (Jetpack Compose, OkHttp, Coil, Google ML Kit, ...) keep their own licenses. "ComfyUI" is a project by its respective authors.

---

# 日本語

## ComfyUI プロンプトビューアー（Android）

自分のPCで動かしている **ComfyUI** に、スマホから直接つないで画像を作る **Kotlin / Jetpack Compose 製のネイティブ Android アプリ**です。いちばんの特徴は、**日本語・英語の両方がついた「部品」を選ぶだけでプロンプトを組み立てられる**ことです。

> 個人プロジェクトです。Comfy Org / ComfyUI とは関係ありません。IssueやPRは歓迎ですが、対応できるときに対応します。

### v3.5 の変更点
- タブ名を **「2人目・関わり」**（Second Person & Interaction）に。上に **「2人目を追加」スイッチ** を付けました。OFF のときは 2人目の枠を畳み、前からの「1人目の動き（with a companion）」18個だけ（ID もそのまま）。OFF なら 2人目の部品を選んでいてもプロンプトは今までと同じです
- ON にすると **2人目の9つの枠**（相手・体格・髪型 / 髪色・服装・表情 / 位置・関わり・小物）。枠ボタンは ◯/●、服装と小物は 🎨 で色（服装は柄・素材も）、髪色は ◯ だけ
- **Krea 2 / Qwen3-VL 向けの組み立て**：1人目はいつものカンマ区切り、そのあとに `Two people in the frame.` と、主語を毎回 `The second person` にしたピリオド区切りの文で 2人目を書きます（2人の動きは `The two of them`）。1人目に 2人目の髪色や服が混ざりにくくなります。2人目があるときは「1人だけ（solo…）」を自動で外します
- 2人目の部品 +325（相手44・体格24・髪型33・髪色22・服装36・表情36・位置31・関わり61・小物38）。重複（同じ名前・同じ英文）は外し、`with with` / `wearing wearing` にならないよう英文をそろえました。部品の合計 1556 → **1881**

### v3.4 の変更点
- **「仕草・動作」タブをポーズの「動作」の枠にまとめました**（分類は13に）。グループ（手の位置・仕草／持つ・触れる／その他の動作）は動作の中にそのまま並びます。部品は減らしていません：同梱の仕草51個のうち、英文まで同じだった「買い物袋を提げる」1個だけ重複として外し、同じ名前が並ぶ「手を振る」→「小さく手を振る」「傘をさす」→「傘を持つ」だけ名前を変更。動作は 23 → **73**。昔の保存（選択・一時OFF・色・自作／直した／消した部品）は自動で引っ越し、読み込んだテンプレートの仕草もまとまります
- **走るポーズを追加**：姿勢に ランニング・ジョギング・全力疾走・軽く小走り・スプリントのスタート・マラソン風、全身ポーズに 河川敷をジョギングする・公園をランニングする・全力で駆け抜ける・走りながら振り返る・マラソンランナーのように走る
- **髪色の ◯ を戻しました**（選んでる印。🎨は無し・追加の色は付けられません）
- **腕と手を別の枠に**：右腕・右手・左腕・左手（くわしくは8枠を4つ×2行）。**腕＝位置・曲げ伸ばし**（各17個）、**手＝手の形**（各15個：手のひらを開く・拳・ピース・指さし・サムズアップ・OK など）。昔の12個ずつは腕9＋手3 に振り分け、旧 ID は引っ越します
- **健全な寝そべり系のポーズを戻しました**（寝転ぶ・空を見る・芝生・砂浜・読書しながら横向き・仰向け）。v3.3 で外した残りの3つ（クッションを抱えて寝そべる・ソファに横になってくつろぐ・寝転んでスマホを見る）も、OK をもらって戻しました（2026-12-10）。どれも英文にベッド・寝室の語はありません
- 分類13・同梱1,488個（服の部位×レイヤー部品を含めて1,556個）。バージョン 3.4（versionCode 7）。署名は同じなので v3.3 の上から上書きインストールできます

### v3.3 の変更点
- **ポーズタブを枠ボタン式に**。**かんたん / くわしく** で切り替え。かんたん＝**全身ポーズ**（1つだけ）＋**動作**（いくつでも・全身ポーズに重ねられる）。くわしく＝**姿勢・動作・頭・首・右腕・右手・左腕・左手・脚**（動作以外は1つだけ）。くわしくの部品（姿勢・頭・腕・脚）があると全身ポーズはプロンプトから外れます（くわしく優先）。全身ポーズは選んだまま残り、外すと戻ります。警告・ブロックはしません
- 前からのポーズは ID もそのまま（昔の保存も使えます）。「階段を上る」「階段を下りる」「自転車に乗る」は動作の枠へ。新しく **73個**（姿勢11・動作20・頭・首8・右腕12・左腕12・脚10）。頭・腕のサムネは上半身のマネキン。寝そべり系は v3.3 で外し、v3.4 で健全なものだけ戻しました
- **髪色の枠は ◯/● と🎨なし**（髪色の部品が色そのもの）。髪型・前髪の色付けは今までどおり
- **肌の枠に専用の色パレット**（服・髪の色とは別）：人の肌色（陶器のような色白・色白・明るい肌・ナチュラル・オリーブ・小麦色・褐色・ダークブラウン）と人じゃない色（青白い・グレー・赤・青・緑・紫・金色・銀色）。プロンプトは `…, blue skin`、新しい部品「肌の色だけ（🎨で選ぶ）」なら `blue skin`
- **ビューアーで原寸を長押し → コピー / ダウンロード**。コピーはクリップボードへ（アプリのキャッシュの写し1枚を FileProvider で渡す）。ダウンロードは `Download/ComfyViewer/`（`.nomedia` 付き）。MediaStore の Downloads にだけ登録して Images には入れず、ギャラリーに出ちゃう端末なら保存を取り消します。Android 8〜9 は書き込み権限を聞いてからファイルで保存（メディアスキャンなし）
- 14分類・同梱1,429個（服の部位×レイヤー部品を含めて1,497個）。バージョン 3.3（versionCode 6）。署名は同じなので v3.2 の上から上書きインストールできます

### v3.2 の変更点

- **人物タブを服装と同じ「枠えらび」に**：「人物」と「表情・視線」のタブを1つの **人物** タブにまとめて、**髪**（髪型・前髪・髪色）／**顔**（顔立ち・目・表情・視線・メイク）／**体**（年齢・体型・肌・雰囲気）の3行のボタンで枠を選んでから部品を選びます。前髪・表情・視線・年齢は1つだけ（選び直すと入れ替わる）、ほかはいくつでも。部品は1つも減っていません（人物334個）。🎲は今の枠の中だけ
- **髪の色・瞳の色を色シートで**：選んでいる髪型や目に29色（色とトーン）を付けられます（`a pastel pink high ponytail` など）。画像から戻すと色も戻ります
- **枠ボタンの印**：色なしで選んでいると ◯、色を付けるとその色の ●、何も選んでいない枠は印なし
- **どのタブでも上に「えらんでる」**（ポーズや場所なども選んだものがすぐ分かる）。一覧の部品には ✓。選んだ部品をタップすると、そのタブ・枠に切り替えて **その部品までスクロールして少し光らせます**
- 昔の保存は自動で引っ越し（旧「表情・視線」の選択・一時OFF・自作／修正／削除した部品の ID `expression|…` → `person|…`）。読み込んだテンプレートの表情カテゴリもまとめます
- 部品どうしの矛盾チェック（警告・ブロック）はあえて入れていません。14分類・合計1,431個（変わらず）。バージョン 3.2（versionCode 5）。署名は同じなので v3.1 の上から上書きインストールできます

### v3.1 の変更点

- 部品の検索欄のヒントを「部品をさがす」だけにして、スマホで1行に収まるように
- 部品ごとのスタイルに **色を11色**（エメラルドグリーン・セージグリーン・ミントグリーン・マスタード・テラコッタ・キャメル・ミルクティーベージュ・ボルドー・チャコールグレー・シャンパンゴールド・シルバー）、**素材を9種**（ツイード・リネン・スエード・チュール・オーガンジー・モヘア・フリース・リブニット・カシミヤウール）追加。シートは画面の高さの85%まで伸びて、はみ出す分は中でスクロール
- 服装カテゴリの「色」「素材」グループを外しました（色・素材は部品ごとに選ぶため）。同梱1,363個、服の部位×レイヤー部品を含めて1,431個。昔の保存に消えた部品が入っていても落ちず、昔の画像から戻すと該当の文は「部品以外の文」に残ります
- 服装の部位ボタンとレイヤーを **3行** にまとめました（頭／脚／小物／全身 → 上半身のレイヤー → 下半身のレイヤー）。押すとその枠を直接えらべて、選んだ部品の名前と ● が出ます
- バージョン 3.1（versionCode 4）。署名は同じなので v3 の上から上書きインストールできます

### 主な機能

- **日英の部品**：**同梱1,488個**（服の部位×レイヤー部品を含めて1,556個）・13分類（v3.2 で表情・視線は人物にまとめた）。検索、自分での追加・修正・削除、縦横比を選ぶとサイズも決まる、カテゴリごとの🎲
- **服の 部位×レイヤー**：小さなシルエットと **3行のボタン**（頭／脚／小物／全身、上半身の アウター／インナー／ベース、下半身の同じ3つ）で枠を選択。選んだ部品の名前がボタンに出て、1枠に1つだけ
- **人物の 髪・顔・体の枠**（v3.2）：髪型・前髪・髪色・顔立ち・目・表情・視線・メイク・年齢・体型・肌・雰囲気のボタンで枠を選択。髪と瞳の色は色シートから
- **部品ごとの 色（29）・トーン・柄・透け感・素材（19）**（自然な英語の語順で挿入）と、選んだまま一時OFF
- **部品サムネ**：チップ／画像（中・大）表示。フォルダ・zip の取り込み、アプリの中での自動生成（ComfyUI 側の output に残さない設定あり）
- **テンプレート**：別の部品セット（JSON）の読み込み・切り替え・削除
- **画像から部品に戻す**：生成した画像のプロンプトから部品と色柄を復元
- **生成**：モデル・サイズ・シード・ステップ・CFG・サンプラー、WebSocket で進み具合と途中経過、中止、予約（キュー）、自前のAPI形式ワークフローの取り込み
- **履歴・予約・キャッシュ**：日付ごとのグリッド、差分同期、全画面ピンチズーム、お気に入り、同じ／新しいシードで描き直し。画像は **ギャラリーではなくアプリの中だけ** に保存
- **オフライン日英翻訳**（Google ML Kit、スマホの中で完結）
- **Tailscale 向け**：`*.ts.net` への http 接続を許可（通信路は Tailscale で暗号化）

### つかい方

1. PCで ComfyUI を **Tailscale のIPだけで待ち受け** て起動します（`0.0.0.0` は使わない）
   ```bash
   python main.py --listen <TailscaleのIP> --port 8188   # 例: 100.x.y.z
   ```
2. PCのファイアウォールで 8188/TCP の受信を、プライベートネットワークに対して許可
3. スマホにも Tailscale を入れて同じ tailnet に参加
4. アプリの 設定 →「ComfyUI のURL」に `http://<PC名>.<tailnet名>.ts.net:8188`（または `http://<TailscaleのIP>:8188`）を入れて「保存して接続」

### ビルド

```bash
cd android
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest
```

必要なもの：JDK 17、Android SDK（platform 34）、Android 8.0 以上の端末。

### セキュリティ

ComfyUI には認証がありません。**インターネットに公開しないでください**（ポート開放や公開ネットワークでの `0.0.0.0` 待ち受けは避ける）。Tailscale などの閉じたネットワークの中で使います。生成画像はアプリ専用領域に保存され、ギャラリーには出ません。アプリの外に書くのは v3.3 の長押し「ダウンロード」だけ（`Download/ComfyViewer/`・`.nomedia` 付き・ギャラリーには出さない）。

### Grok と作りました

このアプリは、Grok を搭載した AI アシスタント **Grok Bot** と一緒に、**設計・実装・ビルド・テストまで** 行って作りました。Kotlin / Compose のコード、モックサーバー、テスト（ユニットテストと Robolectric の E2E）は Grok Bot が書き、私が方針を決めて実機で使いながら改善しています。

### 部品データについて

同梱の部品は、公開用に **全年齢向け** に整えています（普段着・仕事着・制服風・ドレス・ルームウェアなど）。「ベース」レイヤーには、キャミソールやスカートの下のスパッツなど、ふつうのアイテムだけを入れています。自分用の部品は JSON のテンプレートとして読み込めます。

### ライセンス

[MIT](LICENSE) © 2026 tsukimochi-dev
