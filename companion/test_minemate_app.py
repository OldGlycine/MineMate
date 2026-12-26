import json
import tempfile
import threading
import unittest
import urllib.request
from pathlib import Path

from companion.minemate_app import (
    CompanionEngine,
    MateForgeClient,
    ProjectMemoryStore,
    TOOLS,
    _build_ssl_context,
    load_user_config,
    make_server,
    save_user_config,
)


class FakeMateForge(MateForgeClient):
    def __init__(self):
        self.stopped = []
        self.chats = []

    def state(self):
        return {"connected": True, "player": "MateBot", "controlMode": "bot", "health": 20.0, "controlGeneration": 3}

    def stop(self, reason="user_interrupt"):
        self.stopped.append(reason)
        return {"ok": True}

    def send_chat(self, text, *, sender="", emit_event=False):
        self.chats.append(text)
        return {"ok": True}

    def frame_jpeg(self, max_edge=720):
        return b"\xff\xd8\xff\xd9"


class MineMateAppTests(unittest.TestCase):
    def test_config_roundtrip_preserves_existing_key_on_blank_update(self):
        with tempfile.TemporaryDirectory() as td:
            p = Path(td) / "cfg.json"
            save_user_config({"api_key": "sk-test-123456", "model": "demo-model"}, p)
            save_user_config({"api_key": "", "model": "demo-model-2"}, p)
            cfg = load_user_config(p)
            self.assertEqual(cfg["api_key"], "sk-test-123456")
            self.assertEqual(cfg["model"], "demo-model-2")

    def test_tool_schema_and_full_duplex_interrupt(self):
        names = {t["function"]["name"] for t in TOOLS}
        self.assertTrue({"get_state", "say_to_user", "go_to", "mine_block", "search_recipes", "quests", "look_screen"}.issubset(names))
        fake = FakeMateForge()
        with tempfile.TemporaryDirectory() as td:
            eng = CompanionEngine(mf=fake, config_path=Path(td) / "cfg.json")
            g0 = eng.generation
            eng.stop_now("test_interrupt")
            self.assertEqual(eng.generation, g0 + 1)
            self.assertIn("test_interrupt", fake.stopped)

    def test_http_console_endpoints_never_leak_api_key(self):
        fake = FakeMateForge()
        with tempfile.TemporaryDirectory() as td:
            cfg_p = Path(td) / "cfg.json"
            save_user_config({"api_key": "sk-super-secret", "model": "m1"}, cfg_p)
            eng = CompanionEngine(mf=fake, config_path=cfg_p)
            srv = make_server(eng, "127.0.0.1", 0)
            port = srv.server_address[1]
            t = threading.Thread(target=srv.serve_forever, daemon=True)
            t.start()
            try:
                opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
                with opener.open(f"http://127.0.0.1:{port}/api/config", timeout=3) as r:
                    body = r.read().decode("utf-8")
                    self.assertNotIn("sk-super-secret", body)
                    data = json.loads(body)
                    self.assertTrue(data["has_key"])
                with opener.open(f"http://127.0.0.1:{port}/api/status", timeout=3) as r:
                    st = json.loads(r.read().decode("utf-8"))
                    self.assertTrue(st["connected"])
                    self.assertEqual(st["player"], "MateBot")
            finally:
                srv.shutdown()
                srv.server_close()

    def test_ssl_context_loads_ca_certificates(self):
        ctx = _build_ssl_context()
        stats = ctx.cert_store_stats()
        self.assertGreater(stats.get("x509_ca", 0), 0)

    def test_microphone_ui_and_voice_stop_interrupt(self):
        fake = FakeMateForge()
        with tempfile.TemporaryDirectory() as td:
            eng = CompanionEngine(mf=fake, config_path=Path(td) / "cfg.json")
            srv = make_server(eng, "127.0.0.1", 0)
            port = srv.server_address[1]
            t = threading.Thread(target=srv.serve_forever, daemon=True)
            t.start()
            try:
                opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
                with opener.open(f"http://127.0.0.1:{port}/", timeout=3) as r:
                    html = r.read().decode("utf-8")
                    self.assertIn("toggleMic()", html)
                    self.assertIn("SpeechRecognition", html)
                req = urllib.request.Request(
                    f"http://127.0.0.1:{port}/api/chat",
                    data=json.dumps({"text": "停下！", "source": "Voice"}).encode("utf-8"),
                    headers={"Content-Type": "application/json"},
                    method="POST",
                )
                with opener.open(req, timeout=3) as r:
                    self.assertEqual(r.status, 200)
                self.assertIn("Voice_stop", fake.stopped)
            finally:
                srv.shutdown()
                srv.server_close()

    def test_project_memory_isolation_projection_and_delete(self):
        with tempfile.TemporaryDirectory() as td:
            store = ProjectMemoryStore(Path(td) / "store")
            self.assertEqual(store.get_active_project_id(), "default")
            mid_def = store.record_turn("default", None, goal="教我烧蒸汽熔炉", summary="先加水再加煤", tools=["use_block"])
            self.assertTrue(mid_def.startswith("未选择项目_"))
            # Auto title projected in memory_names.json while filename stays timestamped
            mems = store.list_memories("default")
            self.assertEqual(mems[0]["title"], "教我烧蒸汽熔炉")
            self.assertEqual(mems[0]["title_source"], "auto")
            # User rename updates projection without renaming underlying file
            store.rename_memory("default", mid_def, "蒸汽炉教学笔记")
            mems2 = store.list_memories("default")
            self.assertEqual(mems2[0]["id"], mid_def)
            self.assertEqual(mems2[0]["title"], "蒸汽炉教学笔记")
            self.assertEqual(mems2[0]["title_source"], "user")
            # Project isolation: new project has zero cross-project memory leakage
            proj = store.create_project("GTO")
            self.assertEqual(store.list_memories(proj["id"]), [])
            self.assertEqual(store.build_prompt_context(proj["id"]), "")
            self.assertIn("蒸汽炉教学笔记", store.build_prompt_context("default"))
            # Delete memory cleans file & projection
            store.delete_memory("default", mid_def)
            self.assertEqual(store.list_memories("default"), [])


if __name__ == "__main__":
    unittest.main()
