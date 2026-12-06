package com.tsukimochi.comfyviewer

import com.tsukimochi.comfyviewer.core.ComfyEvent
import com.tsukimochi.comfyviewer.core.GenParams
import com.tsukimochi.comfyviewer.core.HistoryParser
import com.tsukimochi.comfyviewer.core.ImageRef
import com.tsukimochi.comfyviewer.core.ObjectInfo
import com.tsukimochi.comfyviewer.core.PreviewParser
import com.tsukimochi.comfyviewer.core.Workflow
import com.tsukimochi.comfyviewer.core.WorkflowFormatException
import com.tsukimochi.comfyviewer.core.WorkflowMapping
import org.json.JSONObject
import com.tsukimochi.comfyviewer.data.ComfyClient
import com.tsukimochi.comfyviewer.data.ComfyHttpException
import com.tsukimochi.comfyviewer.data.UnreachableException
import com.tsukimochi.comfyviewer.data.userMessage
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.time.Instant

class WorkflowTest {
    private val template = JSONObject(File("src/main/assets/workflow_txt2img_api.json").readText())
    private val mapping = WorkflowMapping.fromJson(JSONObject(File("src/main/assets/workflow_mapping.json").readText()))

    @Test fun prefixUsesJstDate() {
        // 2026-11-24 15:30 UTC = 2026-11-25 00:30 JST → 日付はJSTで翌日になる。プロンプトは名前に入れない
        val now = Instant.parse("2026-11-24T15:30:00Z")
        assertEquals("2026-11-25/app", Workflow.filenamePrefix(now))
        assertEquals("2026-11-24", Workflow.jstDate(Instant.parse("2026-11-24T14:59:59Z")))
    }

    @Test fun injectPlacesValues() {
        val p = GenParams("1girl, beach", "lowres", 123456789012L, 832, 1216, "anima.safetensors", 30, 6.5, "dpmpp_2m", "karras")
        val g = Workflow.inject(template, mapping, p, Instant.parse("2026-11-24T03:00:00Z"))
        val n = { id: String -> g.getJSONObject(id).getJSONObject("inputs") }
        assertEquals("1girl, beach", n("6").getString("text"))
        assertEquals("lowres", n("7").getString("text"))
        assertEquals(123456789012L, n("3").getLong("seed"))
        assertEquals(30, n("3").getInt("steps"))
        assertEquals(6.5, n("3").getDouble("cfg"), 1e-9)
        assertEquals("dpmpp_2m", n("3").getString("sampler_name"))
        assertEquals("karras", n("3").getString("scheduler"))
        assertEquals(832, n("5").getInt("width"))
        assertEquals(1216, n("5").getInt("height"))
        assertEquals("anima.safetensors", n("4").getString("ckpt_name"))
        assertEquals("2026-11-24/app", n("9").getString("filename_prefix"))
        // リンクは壊さない
        assertEquals("6", n("3").getJSONArray("positive").getString(0))
        // 元テンプレートは変更しない
        assertEquals("", template.getJSONObject("6").getJSONObject("inputs").getString("text"))
    }

    @Test fun detectMappingMatchesBundledMapping() {
        val m = Workflow.detectMapping(template)
        assertEquals(mapping, m)
    }

    @Test fun detectMappingOnCustomWorkflowWithLora() {
        val g = JSONObject("""
        {"10":{"class_type":"CheckpointLoaderSimple","inputs":{"ckpt_name":"x.safetensors"}},
         "11":{"class_type":"LoraLoader","inputs":{"model":["10",0],"clip":["10",1],"lora_name":"l.safetensors","strength_model":1,"strength_clip":1}},
         "12":{"class_type":"CLIPTextEncode","inputs":{"text":"pos","clip":["11",1]}},
         "13":{"class_type":"CLIPTextEncode","inputs":{"text":"neg","clip":["11",1]}},
         "14":{"class_type":"EmptyLatentImage","inputs":{"width":1024,"height":1024,"batch_size":1}},
         "15":{"class_type":"KSamplerAdvanced","inputs":{"noise_seed":5,"steps":20,"cfg":5,"sampler_name":"euler","scheduler":"normal","model":["11",0],"positive":["12",0],"negative":["13",0],"latent_image":["14",0],"add_noise":"enable","start_at_step":0,"end_at_step":10000,"return_with_leftover_noise":"disable"}},
         "16":{"class_type":"VAEDecode","inputs":{"samples":["15",0],"vae":["10",2]}},
         "17":{"class_type":"SaveImage","inputs":{"filename_prefix":"ComfyUI","images":["16",0]}}}
        """)
        val m = Workflow.detectMapping(g)
        assertEquals("12", m.positive!!.nodeId)
        assertEquals("13", m.negative!!.nodeId)
        assertEquals("noise_seed", m.seed!!.input)
        assertEquals("14", m.width!!.nodeId)
        assertEquals("10", m.ckpt!!.nodeId)
        assertEquals(listOf("17"), m.save.map { it.nodeId })
        val p = Workflow.extractParams(g, m)
        assertEquals("pos", p.prompt); assertEquals(5L, p.seed); assertEquals(1024, p.width); assertEquals("x.safetensors", p.ckpt)
    }

    @Test(expected = WorkflowFormatException::class)
    fun rejectsUiFormat() {
        Workflow.validateApiFormat(JSONObject("""{"nodes":[],"links":[],"version":0.4}"""))
    }

    @Test fun mappingJsonRoundTrip() {
        assertEquals(mapping, WorkflowMapping.fromJson(mapping.toJson()))
    }
}

class HistoryParserTest {
    // 実際の ComfyUI /history の形（prompt = [number, prompt_id, graph, extra_data, outputs_to_execute]）
    private val sample = """
    {
      "aaaa-1111": {
        "prompt": [3, "aaaa-1111", {
            "3": {"class_type":"KSampler","inputs":{"seed":42,"steps":20,"cfg":7,"sampler_name":"euler","scheduler":"normal","denoise":1,"model":["4",0],"positive":["6",0],"negative":["7",0],"latent_image":["5",0]}},
            "4": {"class_type":"CheckpointLoaderSimple","inputs":{"ckpt_name":"anima.safetensors"}},
            "5": {"class_type":"EmptyLatentImage","inputs":{"width":832,"height":1216,"batch_size":1}},
            "6": {"class_type":"CLIPTextEncode","inputs":{"text":"1girl, beach","clip":["4",1]}},
            "7": {"class_type":"CLIPTextEncode","inputs":{"text":"lowres","clip":["4",1]}},
            "8": {"class_type":"VAEDecode","inputs":{"samples":["3",0],"vae":["4",2]}},
            "9": {"class_type":"SaveImage","inputs":{"filename_prefix":"2026-11-24/app_1girl_beach","images":["8",0]}},
            "10": {"class_type":"PreviewImage","inputs":{"images":["8",0]}}
          }, {"client_id":"abc","create_time":1763956800000}, ["9"]],
        "outputs": {
          "9": {"images":[{"filename":"app_1girl_beach_00001_.png","subfolder":"2026-11-24","type":"output"}]},
          "10": {"images":[{"filename":"ComfyUI_temp_xyz_00001_.png","subfolder":"","type":"temp"}]}
        },
        "status": {"status_str":"success","completed":true,"messages":[["execution_start",{"prompt_id":"aaaa-1111","timestamp":1763956801000}],["execution_success",{"prompt_id":"aaaa-1111","timestamp":1763956810000}]]},
        "meta": {}
      },
      "bbbb-2222": {
        "prompt": [1, "bbbb-2222", {"9":{"class_type":"SaveImage","inputs":{"filename_prefix":"ComfyUI","images":["8",0]}}}, {"client_id":"web"}, ["9"]],
        "outputs": {"9": {"images":[{"filename":"ComfyUI_00001_.png","subfolder":"","type":"output"}]}},
        "status": {"status_str":"success","completed":true,"messages":[["execution_start",{"prompt_id":"bbbb-2222","timestamp":1763900000000}]]}
      }
    }"""

    @Test fun parsesEntries() {
        val list = HistoryParser.parse(JSONObject(sample))
        assertEquals(listOf("aaaa-1111", "bbbb-2222"), list.map { it.promptId })
        val a = list[0]
        assertEquals(1763956800000L, a.timestampMs) // create_time 優先
        assertEquals(listOf(ImageRef("app_1girl_beach_00001_.png", "2026-11-24", "output")), a.images) // temp は除外
        val p = a.params!!
        assertEquals("1girl, beach", p.prompt); assertEquals("lowres", p.negative); assertEquals(42L, p.seed)
        assertEquals(832, p.width); assertEquals(1216, p.height); assertEquals("anima.safetensors", p.ckpt)
        assertEquals(20, p.steps); assertEquals("euler", p.sampler)
        assertTrue(a.completed); assertEquals("success", a.statusStr)

        val b = list[1]
        assertEquals(1763900000000L, b.timestampMs) // execution_start から
        assertEquals("", b.params!!.prompt)
    }

    @Test fun dateKeyRules() {
        val fallback = Instant.parse("2026-01-01T00:00:00Z")
        assertEquals("2026-11-24", HistoryParser.dateKey(ImageRef("x.png", "2026-11-24", "output"), null, fallback))
        assertEquals("2026-11-24", HistoryParser.dateKey(ImageRef("x.png", "2026-11-24/sub", "output"), null, fallback))
        // 2025-11-23T15:30Z = JST 2025-11-24 00:30
        assertEquals("2025-11-24", HistoryParser.dateKey(ImageRef("x.png", "", "output"), Instant.parse("2025-11-23T15:30:00Z").toEpochMilli(), fallback))
        assertEquals("2026-01-01", HistoryParser.dateKey(ImageRef("x.png", "misc", "output"), null, fallback))
    }
}

class PreviewAndEventTest {
    private fun u32(v: Int) = ByteBuffer.allocate(4).putInt(v).array()

    @Test fun parsesLegacyPreview() {
        val img = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3)
        val f = PreviewParser.parse(u32(1) + u32(1) + img)!!
        assertEquals("image/jpeg", f.mime); assertArrayEquals(img, f.image); assertNull(f.promptId)
        assertEquals("image/png", PreviewParser.parse(u32(1) + u32(2) + img)!!.mime)
    }

    @Test fun parsesPreviewWithMetadata() {
        val meta = """{"node_id":"3","prompt_id":"p1","image_type":"image/png"}""".toByteArray()
        val img = byteArrayOf(9, 8, 7)
        val out = ByteArrayOutputStream().apply { write(u32(4)); write(u32(meta.size)); write(meta); write(img) }.toByteArray()
        val f = PreviewParser.parse(out)!!
        assertEquals("image/png", f.mime); assertEquals("p1", f.promptId); assertEquals("3", f.nodeId); assertArrayEquals(img, f.image)
    }

    @Test fun ignoresOtherBinary() {
        assertNull(PreviewParser.parse(u32(3) + u32(1) + byteArrayOf(1)))
        assertNull(PreviewParser.parse(byteArrayOf(0, 0, 0)))
    }

    @Test fun parsesEvents() {
        assertEquals(ComfyEvent.Progress("p", 5, 20, "3"),
            ComfyEvent.parse("""{"type":"progress","data":{"value":5,"max":20,"prompt_id":"p","node":"3"}}"""))
        assertEquals(ComfyEvent.Executing("p", null),
            ComfyEvent.parse("""{"type":"executing","data":{"node":null,"prompt_id":"p"}}"""))
        assertEquals(ComfyEvent.Executing("p", "9"),
            ComfyEvent.parse("""{"type":"executing","data":{"node":"9","display_node":"9","prompt_id":"p"}}"""))
        assertEquals(ComfyEvent.Status(2),
            ComfyEvent.parse("""{"type":"status","data":{"status":{"exec_info":{"queue_remaining":2}},"sid":"c"}}"""))
        val err = ComfyEvent.parse("""{"type":"execution_error","data":{"prompt_id":"p","node_id":"4","node_type":"CheckpointLoaderSimple","executed":[],"exception_message":"ckpt not found\n","exception_type":"FileNotFoundError","traceback":[],"current_inputs":{},"current_outputs":{},"timestamp":1}}""")
        assertEquals(ComfyEvent.Error("p", "4", "CheckpointLoaderSimple", "ckpt not found"), err)
        val ex = ComfyEvent.parse("""{"type":"executed","data":{"node":"9","display_node":"9","output":{"images":[{"filename":"a.png","subfolder":"2026-11-24","type":"output"}]},"prompt_id":"p"}}""") as ComfyEvent.Executed
        assertEquals(ImageRef("a.png", "2026-11-24", "output"), ex.images.single())
    }

    @Test fun parsesComboBothFormats() {
        val old = JSONObject("""{"CheckpointLoaderSimple":{"input":{"required":{"ckpt_name":[["a.safetensors","b.ckpt"],{"tooltip":"x"}]}}}}""")
        assertEquals(listOf("a.safetensors", "b.ckpt"), ObjectInfo.comboOptions(old, "CheckpointLoaderSimple", "ckpt_name"))
        val neu = JSONObject("""{"CheckpointLoaderSimple":{"input":{"required":{"ckpt_name":["COMBO",{"options":["c.safetensors"]}]}}}}""")
        assertEquals(listOf("c.safetensors"), ObjectInfo.comboOptions(neu, "CheckpointLoaderSimple", "ckpt_name"))
        assertNotNull(ObjectInfo.comboOptions(JSONObject("{}"), "X", "y"))
    }
}

class ErrorMessageTest {
    @Test fun validationErrorIsReadable() {
        val body = """{"error":{"type":"prompt_outputs_failed_validation","message":"Prompt outputs failed validation","details":"","extra_info":{}},
          "node_errors":{"4":{"errors":[{"type":"value_not_in_list","message":"Value not in list","details":"ckpt_name: 'x' not in [...]","extra_info":{}}],"dependent_outputs":["9"],"class_type":"CheckpointLoaderSimple"}}}"""
        val msg = ComfyHttpException(400, body).userMessage()
        assertTrue(msg, msg.contains("HTTP 400") && msg.contains("Prompt outputs failed validation") && msg.contains("#4 CheckpointLoaderSimple") && msg.contains("ckpt_name"))
    }

    @Test fun networkErrorsAreUnreachable() {
        assertTrue(ComfyClient.wrapNetwork(java.net.UnknownHostException("desktop.ts.net")) is UnreachableException)
        assertTrue(ComfyClient.wrapNetwork(java.net.ConnectException("refused")) is UnreachableException)
        assertTrue(ComfyClient.wrapNetwork(java.net.SocketTimeoutException()) is UnreachableException)
        assertTrue(ComfyClient.wrapNetwork(java.net.UnknownHostException("x")).userMessage().startsWith("サーバーに届かないよ。スマホのTailscaleをオンにしてね"))
    }
}
