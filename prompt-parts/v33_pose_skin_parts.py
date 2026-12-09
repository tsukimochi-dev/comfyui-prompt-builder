#!/usr/bin/env python3
"""v3.3: ポーズの「くわしく」用の枠（姿勢・動作・頭・首・右腕・右手・左腕・左手・脚）の部品と、
人物の「肌の色だけ」の部品を足す。merged.json と アプリ同梱の prompt_parts.json の両方をその場で更新する。
既存の部品はそのまま（ID も変わらない）。何度実行しても同じ結果（冪等）。
--public を付けると、寝そべり系（lying / reclining）の姿勢は足さない。
さらに、前からある寝そべり系の全身ポーズ（英語に lying / reclining）も外す（公開版用）。"""
import json, os, sys

HERE = os.path.dirname(os.path.abspath(__file__))
TARGETS = [
    (os.path.join(HERE, "merged.json"), dict(indent=2, ensure_ascii=False)),
    (os.path.join(HERE, "..", "android", "app", "src", "main", "assets", "prompt_parts.json"), dict(separators=(",", ":"), ensure_ascii=False)),
]
PUBLIC = "--public" in sys.argv

POSE_GROUPS = [
    ("姿勢", [
        ("立つ", "standing"),
        ("座る", "sitting"),
        ("歩く", "walking"),
        ("走る", "running"),
        ("寝転ぶ", "lying down"),
        ("ひざまずく", "kneeling"),
        ("しゃがむ", "squatting down"),
        ("片膝をつく", "down on one knee"),
        ("ジャンプする", "jumping in the air"),
        ("もたれて立つ", "leaning against a wall"),
        ("前かがみ", "leaning forward slightly"),
        ("振り返る", "turning around to look back"),
    ]),
    ("動作", [
        ("絵を描く", "drawing in a sketchbook with a pencil"),
        ("本を読む", "reading a book"),
        ("コーヒーを飲む", "drinking coffee from a mug"),
        ("スマホを使う", "using a smartphone"),
        ("写真を撮る", "taking a photo with a camera"),
        ("手紙を書く", "writing a letter with a pen"),
        ("音楽を聴く", "listening to music with headphones"),
        ("料理をする", "cooking, stirring a pot"),
        ("食事をする", "eating a meal with chopsticks"),
        ("ノートPCで作業する", "typing on a laptop"),
        ("ギターを弾く", "playing an acoustic guitar"),
        ("傘をさす", "holding an open umbrella"),
        ("花束を抱える", "holding a bouquet of flowers"),
        ("買い物袋を持つ", "carrying shopping bags"),
        ("犬の散歩をする", "walking a small dog on a leash"),
        ("花に水をやる", "watering plants with a watering can"),
        ("伸びをする", "stretching both arms overhead"),
        ("髪を結ぶ", "tying up her hair"),
        ("手を振る", "waving hello"),
        ("ピースをする", "making a peace sign"),
    ]),
    ("頭・首", [
        ("首をかしげる", "head tilted slightly to one side"),
        ("顔を上げる", "chin raised, looking upward"),
        ("うつむく", "head bowed slightly down"),
        ("横を向く", "head turned to the side"),
        ("肩越しに振り向く", "head turned back over the shoulder"),
        ("正面を向く", "head facing straight forward"),
        ("あごを引く", "chin slightly tucked in"),
        ("少し斜めを向く", "face turned slightly at a three-quarter angle"),
    ]),
    ("右腕・右手", [
        ("右手を下ろす", "right arm relaxed at her side"),
        ("右手を上げる", "raising her right hand"),
        ("右手を振る", "waving with her right hand"),
        ("右手を腰に当てる", "right hand on her hip"),
        ("右手でピース", "making a peace sign with her right hand"),
        ("右手を頬に添える", "right hand touching her cheek"),
        ("右手を胸に当てる", "right hand placed over her chest"),
        ("右手を前に伸ばす", "reaching forward with her right hand"),
        ("右手で髪に触れる", "right hand touching her hair"),
        ("右手をポケットに入れる", "right hand in her pocket"),
        ("右手で指さす", "pointing with her right index finger"),
        ("右手であごに触れる", "right hand resting on her chin"),
    ]),
    ("左腕・左手", [
        ("左手を下ろす", "left arm relaxed at her side"),
        ("左手を上げる", "raising her left hand"),
        ("左手を振る", "waving with her left hand"),
        ("左手を腰に当てる", "left hand on her hip"),
        ("左手でピース", "making a peace sign with her left hand"),
        ("左手を頬に添える", "left hand touching her cheek"),
        ("左手を胸に当てる", "left hand placed over her chest"),
        ("左手を前に伸ばす", "reaching forward with her left hand"),
        ("左手で髪に触れる", "left hand touching her hair"),
        ("左手をポケットに入れる", "left hand in her pocket"),
        ("左手で指さす", "pointing with her left index finger"),
        ("左手であごに触れる", "left hand resting on her chin"),
    ]),
    ("脚", [
        ("脚をそろえる", "legs together"),
        ("脚を肩幅に開く", "feet shoulder-width apart"),
        ("脚を組む", "legs crossed"),
        ("片足を上げる", "one leg raised, bent at the knee"),
        ("一歩踏み出す", "one foot stepping forward"),
        ("つま先立ちになる", "standing on tiptoes"),
        ("膝を軽く曲げる", "knees slightly bent"),
        ("脚をまっすぐ伸ばす", "legs stretched out straight"),
        ("片膝を立てる", "one knee raised"),
        ("足首を交差させる", "ankles crossed"),
    ]),
]
SKIN_GROUP = ("肌", [("肌の色だけ（🎨で選ぶ）", "skin")])
PUBLIC_SKIP = {"寝転ぶ"}

def add(cat, name, items):
    g = next((g for g in cat["groups"] if g["name_ja"] == name), None)
    if g is None:
        g = {"name_ja": name, "items": []}
        cat["groups"].append(g)
    have = {i["ja"] for i in g["items"]}
    n = 0
    for ja, en in items:
        if PUBLIC and ja in PUBLIC_SKIP:
            continue
        if ja not in have:
            g["items"].append({"ja": ja, "en": en}); n += 1
    return n

for path, fmt in TARGETS:
    with open(path, encoding="utf-8") as f:
        d = json.load(f)
    added = 0; removed = 0
    for c in d["categories"]:
        if c["id"] == "pose" and PUBLIC:
            for g in c["groups"]:
                if g["name_ja"] in {name for name, _ in POSE_GROUPS}:
                    continue
                keep = [i for i in g["items"] if not any(w in i["en"].lower() for w in ("lying", "reclining"))]
                removed += len(g["items"]) - len(keep); g["items"] = keep
        if c["id"] == "pose":
            for name, items in POSE_GROUPS:
                added += add(c, name, items)
        if c["id"] == "person":
            added += add(c, *SKIN_GROUP)
    with open(path, "w", encoding="utf-8") as f:
        f.write(json.dumps(d, **fmt))
    print(os.path.relpath(path, HERE), "added items:", added, "removed:", removed)
