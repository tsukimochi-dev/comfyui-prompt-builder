#!/usr/bin/env python3
"""v3.5: 「2人目・関わり」(interaction) に 2人目の 9 グループを入れる（何回流しても同じ結果）

- 既存の 18 部品（with a companion・1人目の動き）はグループ「すべて」のまま残す（ID そのまま＝移行なし）
- v35-sources/ の muse / chatgpt / gemini の3つの案をまとめる
- 英文は 2人目の説明文として組み立てやすい形にそろえる（先頭の with / having / being を外す・main subject → the first person など）
  * 相手・髪型・髪色 … 名詞句（"her boyfriend, …" / "a short bob cut" / "dark brown hair"）
  * それ以外 … -ing で始まる動詞句（is を付ける）、a/an/the/their で始まる名詞句（has を付ける）、それ以外の形容詞句（is を付ける）
  * 服装は wearing から（1回だけ）
"""
import json, os, re, sys

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, "v35-sources")
TARGETS = [
    (os.path.join(HERE, "merged.json"), dict(indent=2, ensure_ascii=False)),
    (os.path.join(HERE, "..", "android", "app", "src", "main", "assets", "prompt_parts.json"), dict(separators=(",", ":"), ensure_ascii=False)),
]
GROUPS = ["相手（性別・関係性）", "体格・身長差", "髪型", "髪色", "服装", "表情・視線", "立ち位置・構図", "関わり・行動", "特徴・小物"]
NP_GROUPS = {"相手（性別・関係性）", "髪型", "髪色"}
LEGACY = "すべて"

# 文ごとの手直し（公開OK の部品だけ。英文 → 英文）
OVERRIDE = {
    # 髪型（muse は形容詞だけのものがある）
    "short and neatly trimmed": "short, neatly trimmed hair",
    "in a short bob cut": "a short bob cut",
    "long and straight": "long, straight hair",
    "tied up in a ponytail": "hair tied up in a ponytail",
    "in twin tails": "hair in twin tails",
    "tied up in a bun": "hair tied up in a bun",
    "long and softly wavy": "long, softly wavy hair",
    "in a braid": "hair in a braid",
    "with a clean undercut": "a clean undercut",
    "with straight blunt bangs": "straight blunt bangs",
    "parted in the middle": "hair parted in the middle",
    "tied in a side ponytail": "hair tied in a side ponytail",
    "in a half-up hairstyle": "a half-up hairstyle",
    "short and tousled": "short, tousled hair",
    # 相手（「adult woman」は 成人女性 だけに使う決まり＝V3Test）
    "a second person, a noticeably older adult man": "a noticeably older man",
    "a second person, a noticeably older adult woman": "a noticeably older woman",
    # 体格
    "having broad shoulders": "broad-shouldered",
    # 立ち位置・関わり
    "a little apart, watching over her": "standing a little apart, watching over the first person",
    "with an arm around her shoulder": "putting an arm around the first person's shoulder",
    "carrying her bag for her": "carrying the first person's bag",
    # 小物
    "with small earrings": "wearing small earrings",
    "with light freckles": "a light dusting of freckles",
}
# 色を付けられる小物（服装は全部 colorable）
COLOR_FEATURE = {"帽子", "ニット帽", "マフラー", "ショルダーバッグ", "リュック", "ハンドバッグ", "紙袋", "手袋", "トートバッグ", "キャップ", "ネクタイ",
                 "首掛けヘッドホン", "髪リボン", "チョーカー", "ヘッドホン", "ヘッドホンを首にかける"}
NO_COLOR_OUTFIT_RE = re.compile(r"(?!x)x")  # 色を付けない服（公開版には無し）
BODY_PARTS = r"head|bag|scarf|shoulder|shoulders|left side|right side|legs|hips|hair|neck|body|cheek|ear|hand|waist|back|face"


def norm_en(group, en, override):
    s = re.sub(r"\s+", " ", en.strip().rstrip(".,")).strip()
    if s in override: s = override[s]
    s = s.replace("the main subject", "the first person")
    if group == "相手（性別・関係性）":
        s = re.sub(r"^(with|a second person,)\s+", "", s)
        return s
    if group in ("髪型", "髪色"):
        s = re.sub(r"^(with|having)\s+", "", s)
        s = re.sub(r"^wearing the hair in ", "hair in ", s)
        return s
    s = re.sub(rf"\bher ({BODY_PARTS})\b", r"the first person's \1", s)
    s = re.sub(r"\bher\b", "the first person", s)
    s = re.sub(r"^(with|having|being|who is)\s+", "", s)
    if group == "服装" and not re.match(r"^(still )?wearing\b", s) and not NO_COLOR_OUTFIT_RE.search(s):
        s = "wearing " + s
    return s


def load(name):
    p = os.path.join(SRC, name)
    return json.load(open(p, encoding="utf-8")) if os.path.exists(p) else None


def build(public):
    sources = [load("muse.json"), load("chatgpt.json"), load("gemini.json")]
    override = dict(OVERRIDE)
    out = {g: [] for g in GROUPS}
    seen_ja = {g: set() for g in GROUPS}; seen_en = {g: set() for g in GROUPS}
    for src in sources:
        if not src: continue
        for g in src:
            gname = g["group"]
            assert gname in out, gname
            for it in g["items"]:
                ja = it["ja"].strip(); en = norm_en(gname, it["en"], override)
                if ja in seen_ja[gname] or en.lower() in seen_en[gname]: continue
                seen_ja[gname].add(ja); seen_en[gname].add(en.lower())
                item = {"ja": ja, "en": en}
                if gname == "服装" and not NO_COLOR_OUTFIT_RE.search(en): item["colorable"] = True
                if gname == "特徴・小物" and (it.get("colorable") or ja in COLOR_FEATURE): item["colorable"] = True
                out[gname].append(item)
    return out


def apply(path, fmt, groups):
    d = json.load(open(path, encoding="utf-8"))
    cat = next(c for c in d["categories"] if c["id"] == "interaction")
    legacy = next(g for g in cat["groups"] if g["name_ja"] == LEGACY)
    cat["name_ja"] = "2人目・関わり"; cat["name_en"] = "Second Person & Interaction"; cat["multi"] = True
    cat["groups"] = [legacy] + [{"name_ja": g, "items": groups[g]} for g in GROUPS]
    with open(path, "w", encoding="utf-8") as f:
        json.dump(d, f, **fmt)
        if fmt.get("indent"): f.write("\n")


if __name__ == "__main__":
    pub = "--public" in sys.argv
    groups = build(pub)
    for p, fmt in TARGETS: apply(p, fmt, groups)
    for g in GROUPS: print(g, len(groups[g]))
    print("total new", sum(len(v) for v in groups.values()))
