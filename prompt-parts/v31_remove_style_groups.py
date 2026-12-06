#!/usr/bin/env python3
"""v3.1: 服装カテゴリの「色」「素材」グループを外す（色・素材は部品ごとの色・柄シートで選ぶようにしたため）。
merged.json と アプリ同梱の prompt_parts.json の両方をその場で更新する。何度実行しても同じ結果（冪等）。"""
import json, os, sys

HERE = os.path.dirname(os.path.abspath(__file__))
TARGETS = [
    (os.path.join(HERE, "merged.json"), dict(indent=2, ensure_ascii=False)),
    (os.path.join(HERE, "..", "android", "app", "src", "main", "assets", "prompt_parts.json"), dict(separators=(",", ":"), ensure_ascii=False)),
]
DROP = {"色", "素材"}

for path, fmt in TARGETS:
    with open(path, encoding="utf-8") as f:
        d = json.load(f)
    removed = 0
    for c in d["categories"]:
        if c["id"] == "outfit":
            keep = [g for g in c["groups"] if g["name_ja"] not in DROP]
            removed += sum(len(g["items"]) for g in c["groups"] if g["name_ja"] in DROP)
            c["groups"] = keep
    with open(path, "w", encoding="utf-8") as f:
        f.write(json.dumps(d, **fmt))
    print(os.path.relpath(path, HERE), "removed items:", removed)
