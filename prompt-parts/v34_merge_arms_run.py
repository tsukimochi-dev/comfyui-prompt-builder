#!/usr/bin/env python3
"""v3.4 のデータ更新（merged.json と アプリ同梱の prompt_parts.json を両方その場で更新。何回流しても同じ結果）

1. 「仕草・動作」(gesture) を ポーズの 動作 の枠へ（グループ名は そのまま）。英文まで同じ部品だけ重複として外す
2. 「右腕・右手」「左腕・左手」を 右腕 / 右手 / 左腕 / 左手 に分ける（腕＝位置・曲げ伸ばし、手＝手の形）＋新しい部品
3. 走るポーズを増やす（姿勢・全身ポーズ）
4. --public：公開版に戻す健全な寝そべり系のポーズ（ベッド・寝室っぽいものは入れない）

v33_pose_skin_parts.py のあとに流すこと（v33 を v34 のあとに流すと 右腕・右手 が復活する）。
"""
import json, os, sys

HERE = os.path.dirname(os.path.abspath(__file__))
TARGETS = [
    (os.path.join(HERE, "merged.json"), dict(indent=2, ensure_ascii=False)),
    (os.path.join(HERE, "..", "android", "app", "src", "main", "assets", "prompt_parts.json"), dict(separators=(",", ":"), ensure_ascii=False)),
]
PUBLIC = "--public" in sys.argv

# ---- 1. 仕草・動作 → 動作 -------------------------------------------------
# 名前が同じで別の部品（英文がちがう）は残す。同じ枠（動作）に同名が並ばないよう、新しく入る方だけ名前を少し変える
RENAME = {("手の位置・仕草", "手を振る"): "小さく手を振る", ("持つ・触れる", "傘をさす"): "傘を持つ"}

# ---- 2. 腕と手 --------------------------------------------------------------
HAND_JA = {"手を振る", "手でピース", "手で指さす"}  # 旧部品のうち「手の形・仕草」に入れるもの（右/左 のあとの語）

def side_items(s, o):
    """s = 右/左, o = right/left"""
    arm = [
        (f"{s}腕を曲げる", f"her {o} arm bent at the elbow"),
        (f"{s}腕をまっすぐ伸ばす", f"her {o} arm stretched out straight"),
        (f"{s}腕を横に広げる", f"her {o} arm extended out to the side"),
        (f"{s}腕を背中に回す", f"her {o} arm behind her back"),
        (f"{s}腕を高く上げる", f"her {o} arm raised high above her head"),
        (f"{s}肘を曲げて上げる", f"her {o} elbow bent with the forearm raised"),
        (f"{s}腕を斜め下に伸ばす", f"her {o} arm extended diagonally downward"),
        (f"{s}腕を胸の前で曲げる", f"her {o} arm bent in front of her chest"),
    ]
    hand = [
        (f"{s}手のひらを開く", f"her {o} hand open with the palm facing forward"),
        (f"{s}手のひらを上に向ける", f"her {o} hand open with the palm facing up"),
        (f"{s}手の指を広げる", f"her {o} hand with the fingers spread wide"),
        (f"{s}手を軽く握る", f"her {o} hand loosely curled"),
        (f"{s}手で拳を握る", f"her {o} hand clenched in a fist"),
        (f"{s}手でサムズアップ", f"giving a thumbs up with her {o} hand"),
        (f"{s}手でOKサイン", f"making an OK sign with her {o} hand"),
        (f"{s}手で人差し指を立てる", f"her {o} index finger raised"),
        (f"{s}手の力を抜く", f"her {o} hand relaxed and loose"),
        (f"{s}手で何かを持つ", f"holding a small object in her {o} hand"),
        (f"{s}手で指ハート", f"making a finger heart with her {o} hand"),
        (f"{s}手でものをつまむ", f"pinching something small between the thumb and index finger of her {o} hand"),
    ]
    return arm, hand

# ---- 3. 走る ------------------------------------------------------------
POSTURE_ADD = [
    ("ランニング", "running at a steady pace"),
    ("ジョギング", "jogging at a relaxed pace"),
    ("全力疾走", "sprinting at full speed"),
    ("軽く小走り", "trotting lightly with short quick steps"),
    ("スプリントのスタート", "in a crouched sprint start position at the starting line"),
    ("マラソン風", "running a marathon with a steady stride and swinging arms"),
]
WHOLE_ADD = [
    ("河川敷をジョギングする", "jogging along a riverside path"),
    ("公園をランニングする", "running along a tree-lined park path"),
    ("全力で駆け抜ける", "sprinting forward at full speed with hair streaming behind"),
    ("走りながら振り返る", "running while glancing back over her shoulder"),
    ("マラソンランナーのように走る", "running like a marathon runner with a focused look"),
]

# ---- 4. 公開版に戻す（健全なものだけ）-----------------------------------------
PUBLIC_RESTORE = [
    ("姿勢", "寝転ぶ", "lying down"),
    ("寝そべる・もたれる", "仰向けで空を見る", "lying on her back looking at the sky"),
    ("寝そべる・もたれる", "仰向けに寝転ぶ", "lying on her back with a relaxed natural posture"),
    ("寝そべる・もたれる", "芝生の上に寝転がる", "lying back on green grass surrounded by wildflowers"),
    ("寝そべる・もたれる", "浜辺の砂浜に寝そべる", "reclining on warm coastal sand near the water's edge"),
    ("寝そべる・もたれる", "読書しながら寝そべる", "lying comfortably on her side reading an open book"),
    # 2026-12-10 あっくん OK：v3.3 で外した残りの3つも戻す（英文にベッド・寝室の語はない）
    ("寝そべる・もたれる", "クッションを抱えて寝そべる", "lying relaxed while hugging a soft throw pillow"),
    ("寝そべる・もたれる", "ソファに横になってくつろぐ", "reclining sideways along a comfortable couch"),
    ("寝そべる・もたれる", "寝転んでスマホを見る", "lying down looking at her smartphone"),
]

def norm(s): return " ".join(s.lower().strip(" .,").split())

def group(cat, name):
    g = next((g for g in cat["groups"] if g["name_ja"] == name), None)
    if g is None:
        g = {"name_ja": name, "items": []}; cat["groups"].append(g)
    return g

def add(g, items):
    have = {i["ja"] for i in g["items"]}; n = 0
    for ja, en in items:
        if ja not in have:
            g["items"].append({"ja": ja, "en": en}); n += 1
    return n

for path, fmt in TARGETS:
    d = json.load(open(path, encoding="utf-8"))
    cats = d["categories"]
    pose = next(c for c in cats if c["id"] == "pose")
    stat = dict(gesture_moved=0, gesture_dup=0, arms=0, running=0, restored=0)

    # 1
    ges = next((c for c in cats if c["id"] == "gesture"), None)
    if ges:
        action_en = {norm(i["en"]) for g in pose["groups"] if g["name_ja"] == "動作" for i in g["items"]}
        for gg in ges["groups"]:
            dst = group(pose, gg["name_ja"])
            have = {i["ja"] for i in dst["items"]}
            for it in gg["items"]:
                if norm(it["en"]) in action_en:      # 英文まで同じ → 重複
                    stat["gesture_dup"] += 1; continue
                ja = RENAME.get((gg["name_ja"], it["ja"]), it["ja"])
                if ja in have: continue
                dst["items"].append(dict(it, ja=ja)); have.add(ja); stat["gesture_moved"] += 1
        d["categories"] = cats = [c for c in cats if c["id"] != "gesture"]

    # 2
    for s, o, old in (("右", "right", "右腕・右手"), ("左", "left", "左腕・左手")):
        og = next((g for g in pose["groups"] if g["name_ja"] == old), None)
        arm_g, hand_g = group(pose, s + "腕"), group(pose, s + "手")
        if og:
            for it in og["items"]:
                tail = it["ja"][1:]  # 右/左 をはずした名前
                (hand_g if tail in HAND_JA else arm_g)["items"].append(it)
            pose["groups"] = [g for g in pose["groups"] if g is not og]
            stat["arms"] += len(og["items"])
        a, h = side_items(s, o)
        stat["arms"] += add(arm_g, a) + add(hand_g, h)

    # 3
    stat["running"] += add(group(pose, "姿勢"), POSTURE_ADD) + add(group(pose, "歩く・動く"), WHOLE_ADD)

    # 4
    if PUBLIC:
        for gname, ja, en in PUBLIC_RESTORE:
            stat["restored"] += add(group(pose, gname), [(ja, en)])

    with open(path, "w", encoding="utf-8") as f:
        f.write(json.dumps(d, **fmt))
    print(os.path.relpath(path, HERE), stat)
