"""モックに対して、アプリと同じ順番でAPIを叩くスモークテスト"""
import asyncio, json, struct, uuid, sys, aiohttp
BASE = sys.argv[1] if len(sys.argv) > 1 else "http://127.0.0.1:8188"
async def main():
    async with aiohttp.ClientSession() as s:
        oi = await (await s.get(f"{BASE}/object_info/CheckpointLoaderSimple")).json()
        ckpts = oi["CheckpointLoaderSimple"]["input"]["required"]["ckpt_name"][0]
        g = json.load(open("../android/app/src/main/assets/workflow_txt2img_api.json"))
        g["6"]["inputs"]["text"] = "test prompt"; g["4"]["inputs"]["ckpt_name"] = ckpts[0]
        g["5"]["inputs"].update(width=512, height=512); g["3"]["inputs"]["steps"] = 6
        g["9"]["inputs"]["filename_prefix"] = "2026-11-24/app_test_prompt"
        cid = str(uuid.uuid4())
        ws = await s.ws_connect(f"{BASE.replace('http','ws')}/ws?clientId={cid}")
        r = await (await s.post(f"{BASE}/prompt", json={"prompt": g, "client_id": cid})).json()
        pid = r["prompt_id"]; types = []; previews = 0
        async for m in ws:
            if m.type == aiohttp.WSMsgType.BINARY:
                ev, fmt = struct.unpack(">II", m.data[:8]); assert ev == 1 and fmt == 1 and m.data[8:10] == b"\xff\xd8"; previews += 1
            else:
                d = json.loads(m.data); types.append(d["type"])
                if d["type"] == "executing" and d["data"]["node"] is None and d["data"]["prompt_id"] == pid: break
        h = await (await s.get(f"{BASE}/history/{pid}")).json()
        im = h[pid]["outputs"]["9"]["images"][0]
        v = await s.get(f"{BASE}/view", params=im)
        body = await v.read()
        assert v.status == 200 and body[:4] == b"\x89PNG"
        bad = await s.post(f"{BASE}/prompt", json={"prompt": {**g, "4": {"class_type": "CheckpointLoaderSimple", "inputs": {"ckpt_name": "nope"}}}})
        print("events:", sorted(set(types)), "previews:", previews, "image:", im, "bad prompt status:", bad.status)
        allh = await (await s.get(f"{BASE}/history")).json(); print("history entries:", len(allh))
asyncio.run(main())
