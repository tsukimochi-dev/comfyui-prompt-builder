#!/usr/bin/env python3
"""
ComfyUI のモック（テスト用）。GPUなしで、アプリが使うAPIを本物と同じ形で返す。
  GET  /object_info/{class}   (CheckpointLoaderSimple, KSampler)
  GET  /system_stats
  POST /prompt                {prompt, client_id} -> {prompt_id, number, node_errors}
  POST /interrupt
  GET  /ws?clientId=...       status / execution_start / execution_cached / executing / progress /
                              executed / execution_success / execution_error / executing(node=None)
                              + バイナリのプレビュー [u32 event=1][u32 format=1(JPEG)][jpeg]
  GET  /history, /history/{id}  {id: {prompt:[number,id,graph,extra_data,outputs], outputs, status, meta}}
  GET  /view?filename=&subfolder=&type=
メッセージの形は comfyanonymous/ComfyUI の server.py / execution.py / main.py に合わせてある。
ckpt_name に "broken" を含めると execution_error を返す（エラー表示のテスト用）。
"""
import argparse, asyncio, io, json, os, random, struct, time, uuid, colorsys
from aiohttp import web, WSMsgType
from PIL import Image, ImageDraw, ImageFont
from PIL.PngImagePlugin import PngInfo

CKPTS = ["animagine-xl-4.0.safetensors", "anima_v1.safetensors", "sd_xl_base_1.0.safetensors", "broken_model.safetensors"]
SAMPLERS = ["euler", "euler_ancestral", "dpmpp_2m", "dpmpp_2m_sde", "dpmpp_sde", "ddim", "uni_pc"]
SCHEDULERS = ["normal", "karras", "exponential", "sgm_uniform", "simple", "beta"]
RES4LYF_SAMPLERS = ["multistep/res_2m", "exponential/res_2s", "exponential/res_3s", "exponential/res_4s_munthe-kaas", "linear/euler", "linear/heun", "linear/ralston_2s"]

class State:
    def __init__(self, outdir, step_delay):
        self.outdir = outdir
        self.tempdir = os.path.join(os.path.dirname(os.path.abspath(outdir)), os.path.basename(os.path.abspath(outdir)) + "_temp")
        os.makedirs(self.tempdir, exist_ok=True)
        self.temp_counter = 0
        self.step_delay = step_delay
        self.sockets = {}          # sid -> ws
        self.queue = asyncio.Queue()
        self.history = {}          # 挿入順 = 古い順（本物と同じ）
        self.number = 0
        self.pending = 0
        self.interrupt = False
        self.stats = {"binary_frames_sent": 0, "view_full_bytes": 0, "view_preview_bytes": 0, "view_head": 0,
                      "history_requests": [], "prompts": [], "preview_methods": [],
                      "temp_images": 0, "output_images": 0}

    async def send(self, event, data, sid=None):
        targets = [self.sockets[sid]] if sid in self.sockets else (list(self.sockets.values()) if sid is None else [])
        for ws in targets:
            try:
                if isinstance(data, (bytes, bytearray)):
                    await ws.send_bytes(struct.pack(">I", event) + bytes(data))
                    self.stats["binary_frames_sent"] += 1
                else:
                    await ws.send_json({"type": event, "data": data})
            except Exception:
                pass

    def queue_info(self):
        return {"exec_info": {"queue_remaining": self.pending}}

def font(size):
    import glob
    for p in sorted(glob.glob("/usr/share/fonts/opentype/noto/*CJK*Regular*.ttc")) + sorted(glob.glob("/usr/share/fonts/opentype/noto/*CJK*.ttc")) + ["/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc", "/usr/share/fonts/truetype/noto/NotoSansCJK-Regular.ttc",
              "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"]:
        if os.path.exists(p):
            return ImageFont.truetype(p, size)
    return ImageFont.load_default()

GRAIN = True

def add_grain(img, seed):
    """本物っぽいファイルサイズ（数MB）にするための粒状ノイズ"""
    try:
        noise = Image.effect_noise(img.size, 28).convert("RGB")
        return Image.blend(img, noise, 0.12)
    except Exception:
        return img

def render(prompt, seed, w, h, progress=1.0):
    rnd = random.Random(seed)
    hue = rnd.random()
    img = Image.new("RGB", (w, h))
    d = ImageDraw.Draw(img)
    for y in range(0, h, 4):
        t = y / h
        r, g, b = colorsys.hsv_to_rgb((hue + t * 0.25) % 1, 0.55, 0.35 + 0.5 * t)
        d.rectangle([0, y, w, y + 4], fill=(int(r * 255), int(g * 255), int(b * 255)))
    for _ in range(int(24 * progress) + 1):
        x, y, s = rnd.randrange(w), rnd.randrange(h), rnd.randrange(20, max(21, w // 4))
        r, g, b = colorsys.hsv_to_rgb((hue + rnd.random() * 0.4) % 1, 0.6, 0.95)
        d.ellipse([x - s, y - s, x + s, y + s], outline=(int(r * 255), int(g * 255), int(b * 255)), width=max(2, w // 200))
    if progress >= 1.0:
        f = font(max(18, w // 22))
        text = (prompt or "(no prompt)")[:60]
        d.text((w // 20, h // 2 - w // 10), "MOCK ComfyUI", font=f, fill=(255, 255, 255))
        d.text((w // 20, h // 2), text, font=f, fill=(255, 240, 200))
        d.text((w // 20, h // 2 + w // 10), f"seed {seed}  {w}x{h}", font=f, fill=(220, 220, 255))
        if GRAIN: img = add_grain(img, seed)
    return img

def find(graph, cls):
    return [(k, v) for k, v in graph.items() if isinstance(v, dict) and v.get("class_type") == cls]

def resolve(graph, v):
    return v

def validate(graph):
    """本物の validate_prompt と同じ形のエラーを返す"""
    if not isinstance(graph, dict) or not graph:
        return {"type": "prompt_no_outputs", "message": "Prompt has no outputs", "details": "", "extra_info": {}}, {}
    node_errors = {}
    for nid, n in graph.items():
        if n.get("class_type") == "CheckpointLoaderSimple":
            ck = n.get("inputs", {}).get("ckpt_name")
            if ck not in CKPTS:
                node_errors[nid] = {"errors": [{"type": "value_not_in_list", "message": "Value not in list",
                    "details": f"ckpt_name: '{ck}' not in {CKPTS}", "extra_info": {"input_name": "ckpt_name"}}],
                    "dependent_outputs": [], "class_type": "CheckpointLoaderSimple"}
    if not find(graph, "SaveImage") and not find(graph, "PreviewImage"):
        return {"type": "prompt_no_outputs", "message": "Prompt has no outputs", "details": "", "extra_info": {}}, {}
    if node_errors:
        return {"type": "prompt_outputs_failed_validation", "message": "Prompt outputs failed validation", "details": "", "extra_info": {}}, node_errors
    return None, {}

def _sampler_text(graph, key):
    try:
        ks_id, ks = find_sampler(graph)
        tid = upstream(graph, link_src(ks["inputs"].get(key)), lambda i: isinstance(i.get("text"), str))
        return graph.get(tid or "", {}).get("inputs", {}).get("text", "")
    except Exception:
        return None

def positive_text(graph): return _sampler_text(graph, "positive")
def negative_text(graph): return _sampler_text(graph, "negative")

def latent_size(graph):
    for k, v in graph.items():
        i = v.get("inputs", {}) if isinstance(v, dict) else {}
        if isinstance(i.get("width"), int) and isinstance(i.get("height"), int) and "batch_size" in i:
            return [i["width"], i["height"]]
    return None

def link_src(v):
    return v[0] if isinstance(v, list) and len(v) == 2 else None

def upstream(graph, start, pred, depth=8):
    """リンクをたどって pred(inputs) を満たすノードを探す（本物のアプリと同じ幅優先）"""
    seen, frontier = set(), [start] if start else []
    for _ in range(depth):
        nxt = []
        for nid in frontier:
            if nid in seen or nid not in graph: continue
            seen.add(nid)
            inp = graph[nid].get("inputs", {})
            if pred(inp): return nid
            for v in inp.values():
                s = link_src(v)
                if s: nxt.append(s)
        frontier = nxt
    return None

def id_key(k):
    return (0, int(k), "") if k.isdigit() else (1, 0, k)

def find_sampler(graph):
    for cls in ("KSampler", "KSamplerAdvanced"):
        f = find(graph, cls)
        if f: return f[0]
    for k in sorted(graph.keys(), key=id_key):
        inp = graph[k].get("inputs", {})
        if "positive" in inp and "negative" in inp and "steps" in inp: return k, graph[k]
    return None, {"inputs": {}}

async def worker(st: State):
    while True:
        number, pid, graph, extra, outputs_to_execute = await st.queue.get()
        sid = extra.get("client_id")
        st.interrupt = False
        msgs = []
        def ts(): return int(time.time() * 1000)
        async def add_message(ev, data):
            data = {**data, "timestamp": ts()}
            msgs.append([ev, data])
            await st.send(ev, data, sid)

        await add_message("execution_start", {"prompt_id": pid})
        await add_message("execution_cached", {"nodes": [], "prompt_id": pid})
        outputs = {}
        status_str = "success"
        try:
            ks_id, ks_node = find_sampler(graph)
            ki = ks_node["inputs"]
            seed = ki.get("seed", ki.get("noise_seed", 0))
            steps = int(ki.get("steps", 20))
            lat_id = upstream(graph, link_src(ki.get("latent_image")), lambda i: "width" in i and "height" in i)
            lat = graph.get(lat_id or "", {}).get("inputs", {})
            w, h = int(lat.get("width", 512)), int(lat.get("height", 512))
            pos_id = upstream(graph, link_src(ki.get("positive")), lambda i: isinstance(i.get("text"), str))
            pos = graph.get(pos_id or "", {}).get("inputs", {}).get("text", "")
            want_preview = extra.get("preview_method", "default") != "none"
            st.stats["preview_methods"].append(extra.get("preview_method", "default"))
            ckpt_nodes = find(graph, "CheckpointLoaderSimple")
            order = sorted(graph.keys(), key=lambda k: (0 if graph[k]["class_type"].startswith("Checkpoint") else
                                                         1 if graph[k]["class_type"] in ("CLIPTextEncode", "EmptyLatentImage") else
                                                         2 if k == ks_id else 3 if graph[k]["class_type"] == "VAEDecode" else 4, id_key(k)))
            final = None
            for nid in order:
                node = graph[nid]
                ct = node["class_type"]
                await st.send("executing", {"node": nid, "display_node": nid, "prompt_id": pid}, sid)
                await asyncio.sleep(0.05)
                if ct == "CheckpointLoaderSimple" and "broken" in node["inputs"].get("ckpt_name", ""):
                    raise RuntimeError(("CheckpointLoaderSimple", nid, "Error while deserializing header: MetadataIncompleteBuffer"))
                if nid == ks_id:
                    for i in range(1, steps + 1):
                        if st.interrupt:
                            raise InterruptedError()
                        await asyncio.sleep(st.step_delay)
                        await st.send("progress", {"value": i, "max": steps, "prompt_id": pid, "node": nid}, sid)
                        # 新しめの ComfyUI が送る progress_state（アプリは無視してOK）
                        await st.send("progress_state", {"prompt_id": pid, "nodes": {nid: {"value": i, "max": steps, "state": "running",
                                      "node_id": nid, "prompt_id": pid, "display_node_id": nid, "parent_node_id": None, "real_node_id": nid}}}, sid)
                        if want_preview and (i % 2 == 0 or i == steps):
                            pv = render(pos, seed, w, h, progress=i / steps)
                            pv.thumbnail((512, 512))
                            b = io.BytesIO(); b.write(struct.pack(">I", 1)); pv.save(b, format="JPEG", quality=80)
                            await st.send(1, b.getvalue(), sid)  # BinaryEventTypes.PREVIEW_IMAGE
                    final = render(pos, seed, w, h)
                if ct == "PreviewImage":
                    # 本物と同じく temp フォルダへ（output は汚さない）
                    st.temp_counter += 1
                    fn = f"ComfyUI_temp_mock_{st.temp_counter:05}_.png"
                    (final or render(pos, seed, w, h)).save(os.path.join(st.tempdir, fn), compress_level=4)
                    st.stats["temp_images"] += 1
                    ui = {"images": [{"filename": fn, "subfolder": "", "type": "temp"}]}
                    outputs[nid] = ui
                    await st.send("executed", {"node": nid, "display_node": nid, "output": ui, "prompt_id": pid}, sid)
                if ct == "SaveImage":
                    st.stats["output_images"] += 1
                    prefix = node["inputs"].get("filename_prefix", "ComfyUI")
                    subfolder = os.path.dirname(os.path.normpath(prefix))
                    base = os.path.basename(os.path.normpath(prefix))
                    full = os.path.join(st.outdir, subfolder)
                    os.makedirs(full, exist_ok=True)
                    counter = 1
                    existing = [f for f in os.listdir(full) if f.startswith(base + "_") and f.endswith("_.png")]
                    for f in existing:
                        try: counter = max(counter, int(f[len(base) + 1:-5]) + 1)
                        except ValueError: pass
                    fn = f"{base}_{counter:05}_.png"
                    meta = PngInfo(); meta.add_text("prompt", json.dumps(graph))
                    (final or render(pos, seed, w, h)).save(os.path.join(full, fn), pnginfo=meta, compress_level=4)
                    ui = {"images": [{"filename": fn, "subfolder": subfolder, "type": "output"}]}
                    outputs[nid] = ui
                    await st.send("executed", {"node": nid, "display_node": nid, "output": ui, "prompt_id": pid}, sid)
            await add_message("execution_success", {"prompt_id": pid})
        except InterruptedError:
            status_str = "error"
            await add_message("execution_interrupted", {"prompt_id": pid, "node_id": ks_id, "node_type": "KSampler", "executed": []})
        except RuntimeError as e:
            status_str = "error"
            ct, nid, msg = e.args[0]
            await add_message("execution_error", {"prompt_id": pid, "node_id": nid, "node_type": ct, "executed": [],
                "exception_message": msg + "\n", "exception_type": "safetensors_rust.SafetensorError",
                "traceback": ["  File \"execution.py\", line 1, in execute\n"], "current_inputs": {}, "current_outputs": {}})
        st.history[pid] = {"prompt": [number, pid, graph, extra, outputs_to_execute], "outputs": outputs,
                           "status": {"status_str": status_str, "completed": status_str == "success", "messages": msgs},
                           "meta": {k: {"node_id": k, "display_node": k, "parent_node": None, "real_node_id": k} for k in outputs}}
        st.pending -= 1
        await st.send("executing", {"node": None, "prompt_id": pid}, sid)
        await st.send("status", {"status": st.queue_info()})

def make_app(st: State):
    routes = web.RouteTableDef()

    @routes.get("/ws")
    async def ws_handler(request):
        ws = web.WebSocketResponse()
        await ws.prepare(request)
        sid = request.rel_url.query.get("clientId") or uuid.uuid4().hex
        st.sockets[sid] = ws
        try:
            await ws.send_json({"type": "status", "data": {"status": st.queue_info(), "sid": sid}})
            async for msg in ws:
                if msg.type == WSMsgType.ERROR:
                    break
        finally:
            st.sockets.pop(sid, None)
        return ws

    @routes.get("/system_stats")
    async def stats(request):
        return web.json_response({"system": {"os": "posix", "comfyui_version": "mock", "python_version": "3"}, "devices": []})

    @routes.get("/object_info/{cls}")
    async def object_info(request):
        cls = request.match_info["cls"]
        if cls == "CheckpointLoaderSimple":
            inp = {"required": {"ckpt_name": [CKPTS, {"tooltip": "The name of the checkpoint (model) to load."}]}}
        elif cls == "KSampler":
            inp = {"required": {"model": ["MODEL", {}], "seed": ["INT", {"default": 0, "min": 0, "max": 18446744073709551615, "control_after_generate": True}],
                                "steps": ["INT", {"default": 20, "min": 1, "max": 10000}], "cfg": ["FLOAT", {"default": 8.0}],
                                "sampler_name": [SAMPLERS, {}], "scheduler": [SCHEDULERS, {}],
                                "positive": ["CONDITIONING", {}], "negative": ["CONDITIONING", {}], "latent_image": ["LATENT", {}],
                                "denoise": ["FLOAT", {"default": 1.0}]}}
        elif cls == "ClownsharKSampler_Beta":
            inp = {"required": {"eta": ["FLOAT", {"default": 0.5}], "sampler_name": [RES4LYF_SAMPLERS, {"default": "exponential/res_2s"}],
                                "scheduler": [SCHEDULERS + ["beta57", "kl_optimal", "bong_tangent"], {"default": "beta57"}],
                                "steps": ["INT", {"default": 30}], "steps_to_run": ["INT", {"default": -1}], "denoise": ["FLOAT", {"default": 1.0}],
                                "cfg": ["FLOAT", {"default": 5.5}], "seed": ["INT", {"default": 0}], "sampler_mode": [["unsample", "standard", "resample"], {}],
                                "bongmath": ["BOOLEAN", {"default": True}]},
                   "optional": {"model": ["MODEL", {}], "positive": ["CONDITIONING", {}], "negative": ["CONDITIONING", {}], "latent_image": ["LATENT", {}]}}
        elif cls == "UNETLoader":
            inp = {"required": {"unet_name": [["redcraft23INT8INT4FP8_2Krea2Edition.safetensors", "flux1-dev.safetensors"], {}],
                                "weight_dtype": [["default", "fp8_e4m3fn", "fp8_e5m2"], {}]}}
        else:
            return web.json_response({})
        return web.json_response({cls: {"input": inp, "input_order": {"required": list(inp["required"].keys())}, "name": cls,
                                        "display_name": cls, "category": "sampling" if "Sampler" in cls else "loaders", "output_node": False}})

    @routes.post("/prompt")
    async def post_prompt(request):
        data = await request.json()
        if "prompt" not in data:
            return web.json_response({"error": {"type": "no_prompt", "message": "No prompt provided", "details": "No prompt provided", "extra_info": {}}, "node_errors": {}}, status=400)
        graph = data["prompt"]
        err, node_errors = validate(graph)
        if err:
            return web.json_response({"error": err, "node_errors": node_errors}, status=400)
        number = st.number; st.number += 1
        pid = str(uuid.uuid4())
        extra = dict(data.get("extra_data", {}))
        if "client_id" in data: extra["client_id"] = data["client_id"]
        extra["create_time"] = int(time.time() * 1000)
        st.stats["prompts"].append({"prompt_id": pid, "extra_data": data.get("extra_data", {}),
                                    "save_prefix": [v["inputs"].get("filename_prefix") for v in graph.values() if v.get("class_type") == "SaveImage"],
                                    "preview_nodes": [k for k, v in graph.items() if v.get("class_type") == "PreviewImage"],
                                    "positive": positive_text(graph), "negative": negative_text(graph),
                                    "size": latent_size(graph)})
        outputs = [k for k, v in graph.items() if v.get("class_type") in ("SaveImage", "PreviewImage")]
        st.pending += 1
        await st.queue.put((number, pid, graph, extra, outputs))
        await st.send("status", {"status": st.queue_info()})
        return web.json_response({"prompt_id": pid, "number": number, "node_errors": {}})

    @routes.post("/interrupt")
    async def interrupt(request):
        st.interrupt = True
        return web.Response(status=200)

    @routes.get("/history")
    async def history(request):
        # 本物の PromptQueue.get_history と同じ: offset 省略時は「新しい方から max_items 件」
        mi = request.rel_url.query.get("max_items")
        off = int(request.rel_url.query.get("offset", -1))
        st.stats["history_requests"].append(mi)
        items = list(st.history.items())
        if mi is not None:
            mi = int(mi)
            if off < 0: off = max(0, len(items) - mi)
            items = items[off:off + mi]
        return web.json_response(dict(items))

    @routes.get("/history/{pid}")
    async def history_one(request):
        pid = request.match_info["pid"]
        return web.json_response({pid: st.history[pid]} if pid in st.history else {})

    @routes.get("/view")
    async def view(request):
        q = request.rel_url.query
        fn = q.get("filename", "")
        if not fn or fn[0] == "/" or ".." in fn:
            return web.Response(status=400)
        base = {"output": st.outdir, "temp": st.tempdir}.get(q.get("type", "output"))
        if base is None: return web.Response(status=400)
        full_dir = os.path.abspath(os.path.join(base, q.get("subfolder", "")))
        if os.path.commonpath([full_dir, os.path.abspath(base)]) != os.path.abspath(base):
            return web.Response(status=403)
        path = os.path.join(full_dir, fn)
        if not os.path.isfile(path): return web.Response(status=404)
        if request.method == "HEAD": st.stats["view_head"] += 1
        if "preview" in q:
            # 本物の server.py と同じ: preview=webp;90 / jpeg;80 → 画質を落として再エンコード（縮小はしない）
            info = q["preview"].split(";")
            fmt = info[0] if info[0] in ("webp", "jpeg") else "webp"
            quality = int(info[-1]) if info[-1].isdigit() else 90
            with Image.open(path) as img:
                buf = io.BytesIO()
                if fmt == "jpeg": img = img.convert("RGB")
                img.save(buf, format=fmt, quality=quality)
            body = buf.getvalue()
            if request.method != "HEAD": st.stats["view_preview_bytes"] += len(body)
            return web.Response(body=body, content_type=f"image/{fmt}", headers={"Content-Disposition": f'filename="{fn}"'})
        if request.method != "HEAD": st.stats["view_full_bytes"] += os.path.getsize(path)
        return web.FileResponse(path, headers={"Content-Disposition": f'filename="{fn}"'})

    @routes.get("/mock/stats")
    async def mock_stats(request):
        return web.json_response(st.stats)

    @routes.post("/mock/reset_stats")
    async def mock_reset(request):
        for k, v in st.stats.items(): st.stats[k] = 0 if isinstance(v, int) else []
        return web.json_response(st.stats)

    @routes.post("/mock/delete_outputs")
    async def mock_delete_outputs(request):
        """PC側で出力フォルダを掃除した想定。連番が 00001 に戻り、同じファイル名が使い回される"""
        n = 0
        for root, _, files in os.walk(st.outdir):
            for f in files:
                if f.startswith("app_") and f.endswith(".png"):
                    os.remove(os.path.join(root, f)); n += 1
        return web.json_response({"deleted": n})

    app = web.Application(client_max_size=1024 ** 2 * 20)
    app.add_routes(routes)
    async def start_worker(app): app["worker"] = asyncio.create_task(worker(st))
    app.on_startup.append(start_worker)
    return app

def seed_history(st: State, n_days=2, extra=0):
    """起動時に過去の履歴をいくつか作る（ビューアーの日付グループ確認用）"""
    now = time.time()
    samples = [("1girl, silver hair, starry night sky, city lights", 1), ("猫耳の少女、桜並木、春の午後", 1),
               ("landscape, mountain lake, sunrise, mist", 0), ("cyberpunk street, neon, rain", 0)]
    for i, (prompt, days_ago) in enumerate(samples):
        t = now - days_ago * 86400 - i * 600
        date = time.strftime("%Y-%m-%d", time.gmtime(t + 9 * 3600))
        pid = str(uuid.uuid4())
        seed = 1000 + i
        w, h = (832, 1216) if i % 2 == 0 else (1216, 832)
        from_graph = json.load(open(os.path.join(os.path.dirname(__file__), "..", "android", "app", "src", "main", "assets", "workflow_txt2img_api.json")))
        g = json.loads(json.dumps(from_graph))
        g["6"]["inputs"]["text"] = prompt; g["7"]["inputs"]["text"] = "lowres, bad anatomy"
        g["3"]["inputs"]["seed"] = seed; g["5"]["inputs"]["width"] = w; g["5"]["inputs"]["height"] = h
        g["4"]["inputs"]["ckpt_name"] = CKPTS[i % 2]
        slug = "_".join(prompt.replace(",", " ").replace("、", " ").split()[:3])[:24]
        g["9"]["inputs"]["filename_prefix"] = f"{date}/app_{slug}"
        os.makedirs(os.path.join(st.outdir, date), exist_ok=True)
        fn = f"app_{slug}_00001_.png"
        render(prompt, seed, w, h).save(os.path.join(st.outdir, date, fn))
        msgs = [["execution_start", {"prompt_id": pid, "timestamp": int(t * 1000)}],
                ["execution_cached", {"nodes": [], "prompt_id": pid, "timestamp": int(t * 1000)}],
                ["execution_success", {"prompt_id": pid, "timestamp": int(t * 1000) + 8000}]]
        st.history[pid] = {"prompt": [st.number, pid, g, {"client_id": "web", "create_time": int(t * 1000)}, ["9"]],
                           "outputs": {"9": {"images": [{"filename": fn, "subfolder": date, "type": "output"}]}},
                           "status": {"status_str": "success", "completed": True, "messages": msgs}, "meta": {}}
        st.number += 1
    # 差分同期の確認用：もっと古い履歴（5日前〜）
    for j in range(extra):
        t = now - 5 * 86400 - j * 300
        date = time.strftime("%Y-%m-%d", time.gmtime(t + 9 * 3600))
        pid = str(uuid.uuid4())
        fn = f"old_{j:05}_.png"
        os.makedirs(os.path.join(st.outdir, date), exist_ok=True)
        p = os.path.join(st.outdir, date, fn)
        if not os.path.exists(p): render(f"old history #{j}", 5000 + j, 512, 640).save(p)
        st.history = {pid: {"prompt": [0, pid, {"9": {"class_type": "SaveImage", "inputs": {"filename_prefix": f"{date}/old", "images": ["8", 0]}}},
                                         {"client_id": "web", "create_time": int(t * 1000)}, ["9"]],
                           "outputs": {"9": {"images": [{"filename": fn, "subfolder": date, "type": "output"}]}},
                           "status": {"status_str": "success", "completed": True, "messages": []}, "meta": {}}, **st.history}
    # ブラウザから普通に作った（日付フォルダなし）ぶんも1件
    pid = str(uuid.uuid4()); t = now - 3 * 86400
    render("plain ComfyUI output", 7, 768, 768).save(os.path.join(st.outdir, "ComfyUI_00001_.png"))
    st.history = {pid: {"prompt": [0, pid, {"9": {"class_type": "SaveImage", "inputs": {"filename_prefix": "ComfyUI", "images": ["8", 0]}}},
                                      {"client_id": "web"}, ["9"]],
                        "outputs": {"9": {"images": [{"filename": "ComfyUI_00001_.png", "subfolder": "", "type": "output"}]}},
                        "status": {"status_str": "success", "completed": True, "messages": [["execution_start", {"prompt_id": pid, "timestamp": int(t * 1000)}]]},
                        "meta": {}}, **st.history}

if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=8188)
    ap.add_argument("--listen", default="127.0.0.1")  # テスト用。エミュレータからは 10.0.2.2 で届く
    ap.add_argument("--output", default=os.path.join(os.path.dirname(os.path.abspath(__file__)), "output"))
    ap.add_argument("--step-delay", type=float, default=0.25)
    ap.add_argument("--no-seed-history", action="store_true")
    ap.add_argument("--extra-history", type=int, default=0, help="差分同期の確認用に、古い履歴をN件ふやす")
    ap.add_argument("--no-grain", action="store_true")
    a = ap.parse_args()
    os.makedirs(a.output, exist_ok=True)
    st = State(a.output, a.step_delay)
    if a.no_grain: GRAIN = False
    if not a.no_seed_history: seed_history(st, extra=a.extra_history)
    web.run_app(make_app(st), host=a.listen, port=a.port)
