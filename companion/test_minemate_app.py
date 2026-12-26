import json
import tempfile
import threading
import unittest
import time
import io
from unittest.mock import patch, Mock
import urllib.error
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

    def frame_with_meta(self, max_edge=512, *, pov="auto", quality=0.68):
        return b"\xff\xd8\xff\xe0\x00\x10JFIF" + b"\x00" * 220 + b"\xff\xd9", "bot_gl"

    def frame_jpeg(self, max_edge=720, *, pov="auto"):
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

    def test_rolling_video_stream_ring_and_pruning(self):
        fake = FakeMateForge()
        with tempfile.TemporaryDirectory() as td:
            eng = CompanionEngine(mf=fake, config_path=Path(td) / "cfg.json")
            now = __import__("time").monotonic()
            eng.video_ring.append((now - 3.0, "10:00:01", "bot_gl", b"\xff\xd8f1\xff\xd9"))
            eng.video_ring.append((now - 1.5, "10:00:02", "bot_gl", b"\xff\xd8f2\xff\xd9"))
            eng.video_ring.append((now - 0.1, "10:00:03", "bot_gl", b"\xff\xd8f3\xff\xd9"))
            eng.video_pov_source = "bot_gl"
            eng.video_last_ts = now
            clip = eng.get_video_clip(max_frames=3, min_gap_s=0.8)
            self.assertEqual(len(clip), 3)
            msg = eng._build_video_user_msg("Look around", max_frames=3)
            self.assertIsInstance(msg["content"], list)
            img_parts = [p for p in msg["content"] if p.get("type") == "image_url"]
            self.assertEqual(len(img_parts), 3)
            # Pruning retains only latest image messages
            msgs = [msg, dict(msg), dict(msg)]
            eng._prune_old_images(msgs, keep_last_image_msgs=1)
            self.assertIsInstance(msgs[0]["content"], str)
            self.assertIsInstance(msgs[2]["content"], list)

    def test_logs_survive_restart_and_are_bounded(self):
        with tempfile.TemporaryDirectory() as td:
            path = Path(td) / "cfg.json"
            eng = CompanionEngine(mf=FakeMateForge(), config_path=path)
            for n in range(125):
                eng.add_log("user", f"line {n}")
            restored = CompanionEngine(mf=FakeMateForge(), config_path=path)
            self.assertEqual(eng.logs, restored.logs)
            self.assertEqual(len(restored.logs), 120)
            self.assertEqual(restored.logs[0]["text"], "line 5")
            self.assertEqual(json.loads((Path(td)/"companion_logs.json").read_text()), eng.logs)
            self.assertFalse(list(Path(td).glob(".companion_logs-*")))

    def test_atomic_log_failure_preserves_previous_file_and_memory(self):
        with tempfile.TemporaryDirectory() as td:
            eng = CompanionEngine(mf=FakeMateForge(), config_path=Path(td)/"cfg.json")
            eng.add_log("sys", "before")
            with patch("companion.minemate_app.os.replace", side_effect=OSError("disk error")):
                eng.add_log("sys", "after")
            self.assertEqual(eng.logs[-1]["text"], "after")
            self.assertEqual(json.loads(eng.log_path.read_text())[-1]["text"], "before")
            self.assertIn("disk error", eng.log_error)
            self.assertFalse(list(Path(td).glob(".companion_logs-*")))

    def test_teleport_schema_dispatch_aliases_and_coordinates_rejected(self):
        schema = next(t["function"]["parameters"] for t in TOOLS if t["function"]["name"] == "tp_to_player")
        self.assertEqual(set(schema["properties"]), {"player"})
        self.assertFalse(schema["additionalProperties"])
        with tempfile.TemporaryDirectory() as td:
            fake = FakeMateForge()
            fake.run_tool = Mock(return_value={"ok": True, "teleported": True})
            eng = CompanionEngine(mf=fake, config_path=Path(td)/"cfg.json")
            for name in ("tp_to_player", "teleport_to_player", "tp"):
                self.assertTrue(eng._dispatch_tool(name, {"player": "Human"})[0]["ok"])
                fake.run_tool.assert_called_with("tp_to_player", {"player": "Human"}, cancel_check=None)
            fake.run_tool.reset_mock()
            self.assertFalse(eng._dispatch_tool("tp_to_player", {"x": 1})[0]["ok"])
            fake.run_tool.assert_not_called()

    def test_initialization_exception_always_clears_busy(self):
        with tempfile.TemporaryDirectory() as td:
            eng = CompanionEngine(mf=FakeMateForge(), config_path=Path(td)/"cfg.json")
            eng.busy = True
            with patch.object(eng.memory, "build_prompt_context", side_effect=ValueError("bad memory")):
                eng._run_loop("hello", eng.generation)
            self.assertFalse(eng.busy)
            self.assertEqual(eng.current_goal, "")
            self.assertTrue(any("bad memory" in row["text"] for row in eng.logs))

    def test_video_message_never_waits_for_capture(self):
        with tempfile.TemporaryDirectory() as td:
            fake = FakeMateForge()
            fake.frame_with_meta = Mock(side_effect=AssertionError("synchronous capture"))
            eng = CompanionEngine(mf=fake, config_path=Path(td)/"cfg.json")
            self.assertEqual(eng._build_video_user_msg("hello")["content"], "hello")
            fake.frame_with_meta.assert_not_called()

    def test_unsupported_video_retries_text_and_replies(self):
        with tempfile.TemporaryDirectory() as td:
            fake = FakeMateForge()
            eng = CompanionEngine(mf=fake, config_path=Path(td)/"cfg.json")
            eng.video_ring.append((time.monotonic(), "now", "bot_voxel", b"jpeg"))
            failure = urllib.error.HTTPError("https://example.invalid", 400, "unsupported image", {}, None)
            with patch("companion.minemate_app.call_openai_compat", side_effect=[failure,
                        {"choices": [{"message": {"content": "Hello"}}]}]) as call:
                eng._run_loop("hello", eng.generation)
                self.assertEqual(call.call_count, 2)
                self.assertTrue(all(isinstance(m["content"], str) for m in call.call_args.args[1]))
            self.assertIn("Hello", fake.chats)
            self.assertFalse(eng.busy)

    def test_model_deadline_and_cancel_do_not_hold_coordinator(self):
        with tempfile.TemporaryDirectory() as td:
            eng = CompanionEngine(mf=FakeMateForge(), config_path=Path(td)/"cfg.json")
            release = threading.Event()
            def blocked(*args):
                release.wait(2)
                return {"choices": [{"message": {"content": "late"}}]}
            with patch("companion.minemate_app.call_openai_compat", side_effect=blocked):
                try:
                    with self.assertRaises(TimeoutError):
                        eng._call_model({}, [], eng.generation, timeout_s=0.01)
                    eng.generation += 1
                    with self.assertRaises(InterruptedError):
                        eng._call_model({}, [], eng.generation-1)
                finally:
                    release.set()

    def test_submit_goal_does_not_block_sse_on_stop(self):
        with tempfile.TemporaryDirectory() as td:
            fake = FakeMateForge()
            entered, release = threading.Event(), threading.Event()
            def stop(reason):
                entered.set()
                release.wait(2)
            fake.stop = stop
            eng = CompanionEngine(mf=fake, config_path=Path(td)/"cfg.json")
            with patch.object(eng, "_run_loop") as run:
                eng.submit_goal("one")
                self.assertTrue(entered.wait(1))
                eng.submit_goal("two")
                eng.submit_goal("three")
                release.set()
                worker = eng._goal_thread
                if worker:
                    worker.join(2)
                    self.assertFalse(worker.is_alive())
                run.assert_called_once_with("three", eng.generation)

    def test_sse_eof_reconnects_with_backoff(self):
        with tempfile.TemporaryDirectory() as td:
            fake = FakeMateForge()
            fake.discover = Mock(return_value=("http://localhost", "token"))
            eng = CompanionEngine(mf=fake, config_path=Path(td)/"cfg.json")
            opener = Mock()
            opener.open.return_value = io.BytesIO(b"")
            def wait(delay):
                self.assertLessEqual(delay, 1)
                eng._stop_sse.set()
            with patch("companion.minemate_app.urllib.request.build_opener", return_value=opener), \
                 patch.object(eng._stop_sse, "wait", side_effect=wait) as paused:
                eng._sse_loop()
                paused.assert_called_once()


    def test_cancel_during_state_read_prevents_mutating_request(self):
        fake = FakeMateForge()
        cancelled = threading.Event()
        def state():
            cancelled.set()
            return {"controlGeneration": 3}
        fake.state = state
        fake._req = Mock()
        result = fake.run_tool("tp_to_player", {}, cancel_check=cancelled.is_set)
        self.assertEqual(result["status"], "cancelled")
        fake._req.assert_not_called()


if __name__ == "__main__":
    unittest.main()
