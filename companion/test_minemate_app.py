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

    def test_run_tool_timeout_cancels_exact_task_and_returns_navigation_diagnostics(self):
        from companion.minemate_app import MateForgeClient

        mf = MateForgeClient()
        nav_diag = {"phase": "planning", "reason_code": "searching", "expanded_nodes": 320}
        calls = []

        def fake_req(method, path, body=None, timeout=15.0):
            calls.append((method, path, body))
            if path == "/state":
                return {"controlGeneration": 7}
            if path == "/tool":
                return {"ok": True, "task_id": "t_42", "status": "running", "task": {"task_id": "t_42", "status": "running"}}
            if path.startswith("/task?id=t_42"):
                return {"ok": True, "task": {"task_id": "t_42", "status": "running", "stage": "planning", "navigation": nav_diag}}
            if path == "/stop":
                self.assertEqual(body["task_id"], "t_42")
                self.assertEqual(body["expected_control_gen"], 7)
                return {
                    "ok": True,
                    "cancelled": True,
                    "stopped_task_id": "t_42",
                    "task": {"task_id": "t_42", "status": "stopped", "error": "client_timeout", "navigation": nav_diag},
                }
            raise AssertionError(f"Unexpected path {path}")

        mf._req = fake_req
        res = mf.run_tool("go_to", {"x": 131, "y": 75, "z": 16}, wait_s=0.55)
        self.assertFalse(res["ok"])
        self.assertEqual(res["status"], "timeout")
        self.assertTrue(res["cancelled"])
        self.assertEqual(res["navigation"]["expanded_nodes"], 320)
        self.assertTrue(any(p == "/stop" for _, p, _ in calls))

    def test_run_tool_timeout_race_preserves_completed_task(self):
        from companion.minemate_app import MateForgeClient

        mf = MateForgeClient()

        def fake_req(method, path, body=None, timeout=15.0):
            if path == "/state":
                return {"controlGeneration": 9}
            if path == "/tool":
                return {"ok": True, "task_id": "t_99", "status": "running"}
            if path.startswith("/task?id=t_99"):
                return {"ok": True, "task": {"task_id": "t_99", "status": "running"}}
            if path == "/stop":
                return {
                    "ok": True,
                    "cancelled": False,
                    "already_finished": True,
                    "task": {"task_id": "t_99", "status": "completed", "result": {"reached": True}},
                }
            raise AssertionError(f"Unexpected path {path}")

        mf._req = fake_req
        res = mf.run_tool("go_to", {"x": 10, "y": 64, "z": 10}, wait_s=0.52)
        self.assertTrue(res["ok"])
        self.assertEqual(res["status"], "completed")

    def test_run_tool_timeout_reports_unconfirmed_when_stop_fails(self):
        from companion.minemate_app import MateForgeClient

        mf = MateForgeClient()
        nav_diag = {"phase": "planning", "reason_code": "searching"}

        def fake_req(method, path, body=None, timeout=15.0):
            if path == "/state":
                return {"controlGeneration": 4}
            if path == "/tool":
                return {"ok": True, "task_id": "t_55", "status": "running"}
            if path.startswith("/task?id=t_55"):
                return {"ok": True, "task": {"task_id": "t_55", "status": "running", "navigation": nav_diag}}
            if path == "/stop":
                raise OSError("connection dropped")
            raise AssertionError(f"Unexpected path {path}")

        mf._req = fake_req
        res = mf.run_tool("go_to", {"x": 10, "y": 64, "z": 10}, wait_s=0.52)
        self.assertFalse(res["ok"])
        self.assertTrue(res["cancellation_unconfirmed"])
        self.assertEqual(res["navigation"], nav_diag)

    def test_summarize_tool_result_preserves_navigation_diagnostics_over_large_state(self):
        from companion.minemate_app import _summarize_tool_result

        huge_state = {"player": "MateBot", "nearbyBlocks": [{"id": f"mod:block_{i}", "x": i} for i in range(400)]}
        nav = {"phase": "preflight_failed", "reason_code": "no_admissible_endpoint", "suggested_surface": {"x": 131, "y": 68, "z": 16}}
        payload = {
            "ok": False,
            "status": "failed",
            "task_id": "t_14",
            "error": "java.lang.IllegalStateException: path_blocked",
            "state": huge_state,
            "task": {"task_id": "t_14", "status": "failed", "navigation": nav},
            "navigation": nav,
        }
        txt = _summarize_tool_result(payload, max_chars=1200)
        parsed = json.loads(txt)
        self.assertLessEqual(len(txt), 1200)
        self.assertEqual(parsed["navigation"]["reason_code"], "no_admissible_endpoint")
        self.assertEqual(parsed["navigation"]["suggested_surface"]["y"], 68)

    def test_summarize_tool_result_preserves_recipes_direct_state_and_valid_json_with_huge_error(self):
        from companion.minemate_app import _summarize_tool_result

        # 1) Large recipe payload keeps recipes list (never collapses to {"ok": true}!)
        recipes_payload = {
            "ok": True,
            "recipes": [{"id": f"mod:recipe_{i}", "ingredients": ["minecraft:iron_ingot"] * 4} for i in range(120)],
        }
        txt1 = _summarize_tool_result(recipes_payload, max_chars=1800)
        p1 = json.loads(txt1)
        self.assertLessEqual(len(txt1), 1800)
        self.assertTrue(p1["ok"])
        self.assertIn("recipes", p1)
        self.assertGreater(len(p1["recipes"]), 0)

        # 2) Direct get_state payload preserves pos/player/inventory
        direct_state = {
            "player": "MateBot",
            "pos": {"x": 131, "y": 75, "z": 13},
            "nearbyBlocks": [{"id": f"minecraft:stone_{i}", "x": i} for i in range(250)],
        }
        txt2 = _summarize_tool_result(direct_state, max_chars=1800)
        p2 = json.loads(txt2)
        self.assertLessEqual(len(txt2), 1800)
        self.assertEqual(p2["player"], "MateBot")
        self.assertEqual(p2["pos"]["y"], 75)

        # 3) Huge error string never breaks JSON or pushes out navigation diagnostics
        huge_err = {
            "ok": False,
            "status": "failed",
            "error": "E" * 5000,
            "navigation": {"phase": "planning_exhausted", "reason_code": "node_limit", "expanded_nodes": 1500},
        }
        txt3 = _summarize_tool_result(huge_err, max_chars=900)
        p3 = json.loads(txt3)
        self.assertLessEqual(len(txt3), 900)
        self.assertEqual(p3["navigation"]["reason_code"], "node_limit")

    def test_run_tool_poll_transport_timeout_triggers_targeted_cancel(self):
        from companion.minemate_app import MateForgeClient

        mf = MateForgeClient()
        stopped = []

        def fake_req(method, path, body=None, timeout=15.0):
            if path == "/state":
                return {"controlGeneration": 5}
            if path == "/tool":
                return {"ok": True, "task_id": "t_77", "status": "running"}
            if path.startswith("/task?id=t_77"):
                time.sleep(0.15)
                raise TimeoutError("poll socket timeout")
            if path == "/stop":
                stopped.append(body)
                return {"ok": True, "cancelled": True, "stopped_task_id": "t_77", "task": {"task_id": "t_77", "status": "stopped"}}
            raise AssertionError(f"Unexpected path {path}")

        mf._req = fake_req
        res = mf.run_tool("go_to", {"x": 10, "y": 64, "z": 10}, wait_s=0.30)
        self.assertFalse(res["ok"])
        self.assertEqual(res["status"], "timeout")
        self.assertTrue(res["cancelled"])
        self.assertEqual(len(stopped), 1)
        self.assertEqual(stopped[0]["task_id"], "t_77")
        self.assertEqual(stopped[0]["expected_control_gen"], 5)

    def test_run_tool_expired_deadline_does_not_submit(self):
        from companion.minemate_app import MateForgeClient

        mf = MateForgeClient()
        submitted = []

        def fake_req(method, path, body=None, timeout=15.0):
            if path == "/state":
                time.sleep(0.32)
                return {"controlGeneration": 2}
            submitted.append(path)
            return {"ok": True}

        mf._req = fake_req
        res = mf.run_tool("go_to", {"x": 1, "y": 64, "z": 1}, wait_s=0.25)
        self.assertFalse(res["ok"])
        self.assertEqual(res["status"], "timeout")
        self.assertEqual(submitted, [])

    def test_summarize_large_modded_inventory_and_quote_heavy_string_stay_bounded(self):
        from companion.minemate_app import _summarize_tool_result

        payload = {
            "player": "MateBot",
            "pos": {"x": 1, "y": 64, "z": 2},
            "inventory": {f"example:very_long_modded_item_identifier_{i}_" + "x" * 90: 64 for i in range(36)},
        }
        out = _summarize_tool_result(payload, max_chars=3800)
        parsed = json.loads(out)
        self.assertLessEqual(len(out), 3800)
        self.assertEqual(parsed["player"], "MateBot")
        self.assertEqual(parsed["pos"]["y"], 64)
        self.assertIn("inventory", parsed)
        self.assertGreater(len(parsed["inventory"]), 0)

        quote_out = _summarize_tool_result('"' * 5000, max_chars=3800)
        self.assertLessEqual(len(quote_out), 3800)
        self.assertTrue(json.loads(quote_out)["truncated"])

    def test_run_tool_submit_timeout_does_not_resubmit_tool(self):
        from companion.minemate_app import MateForgeClient

        mf = MateForgeClient()
        tool_posts = 0

        def fake_req(method, path, body=None, timeout=15.0):
            nonlocal tool_posts
            if path == "/state":
                return {"controlGeneration": 3}
            if path == "/tool":
                tool_posts += 1
                raise TimeoutError("submit timeout")
            raise AssertionError(f"Unexpected path {path}")

        mf._req = fake_req
        res = mf.run_tool("go_to", {"x": 1, "y": 64, "z": 1}, wait_s=1.0)
        self.assertFalse(res["ok"])
        self.assertTrue(res["submission_unconfirmed"])
        self.assertEqual(tool_posts, 1)

    def test_duplicate_quests_list_query_stops_before_step_limit(self):
        with tempfile.TemporaryDirectory() as td:
            fake = FakeMateForge()
            calls = []
            def run_tool(tool, args, **kwargs):
                calls.append((tool, args))
                return {"ok": True, "quests": []}
            fake.run_tool = run_tool
            eng = CompanionEngine(mf=fake, config_path=Path(td) / "cfg.json")
            # Simulate LLM calling the exact same quests(list) 3 times, then replying on turn 4
            responses = [
                {"choices": [{"message": {"content": "", "tool_calls": [{"id": "c1", "function": {"name": "quests", "arguments": '{"action":"list","chapter":"A"}'}}]}}]},
                {"choices": [{"message": {"content": "", "tool_calls": [{"id": "c2", "function": {"name": "quests", "arguments": '{"action":"list","chapter":"A"}'}}]}}]},
                {"choices": [{"message": {"content": "", "tool_calls": [{"id": "c3", "function": {"name": "quests", "arguments": '{"action":"list","chapter":"A"}'}}]}}]},
                {"choices": [{"message": {"content": "Stopped spinning."}}]},
            ]
            seen_tool_msgs = []
            def fake_model(cfg, msgs, gen):
                for m in msgs:
                    if m.get("role") == "tool" and m not in seen_tool_msgs:
                        seen_tool_msgs.append(m)
                return responses.pop(0)
            eng._call_model = fake_model
            eng._run_turn("find shovel", eng.generation)
            # Only 2 actual backend list_quests calls executed; 3rd identical query blocked with duplicate_read_only_query!
            self.assertEqual(len(calls), 2)
            self.assertTrue(any("duplicate_read_only_query" in str(m.get("content", "")) for m in seen_tool_msgs))

    def test_step_limit_reached_notifies_chat_with_stop_reason(self):
        with tempfile.TemporaryDirectory() as td:
            cfg_path = Path(td) / "cfg.json"
            cfg_path.write_text(json.dumps({"max_steps": 2, "reply_in_chat": True, "video_stream_enabled": False}), encoding="utf-8")
            fake = FakeMateForge()
            chats = []
            fake.send_chat = lambda text, **kw: (chats.append(text), {"ok": True})[1]
            fake.run_tool = lambda tool, args, **kw: {
                "ok": False,
                "status": "failed",
                "error": "path_blocked",
                "navigation": {"reason_code": "no_admissible_endpoint"},
            }
            eng = CompanionEngine(mf=fake, config_path=cfg_path)
            eng._call_model = lambda cfg, msgs, gen: {
                "choices": [{"message": {"content": "", "tool_calls": [
                    {"id": "t1", "function": {"name": "go_to", "arguments": '{"x":10,"y":90,"z":10}'}}
                ]}}]
            }
            eng._run_turn("go to cliff", eng.generation)
            self.assertEqual(len(chats), 1)
            self.assertIn("2步", chats[0])
            self.assertIn("go_to: no_admissible_endpoint", chats[0])
            self.assertTrue(any("Step limit reached (2 steps)" in row["text"] and "no_admissible_endpoint" in row["text"] for row in eng.logs))

    def test_quests_dispatch_promotes_keyword_filter_and_falls_back_across_chapters(self):
        with tempfile.TemporaryDirectory() as td:
            fake = FakeMateForge()
            seen = []
            def run_tool(tool, args, **kw):
                seen.append((tool, dict(args)))
                if args.get("chapter") == "WRONG_CH":
                    return {"ok": True, "provider": "ftbquests", "chapters": {"C1": "Welcome"}, "quests": []}
                return {
                    "ok": True,
                    "provider": "ftbquests",
                    "chapters": {"C1": "Welcome"},
                    "quests": [{
                        "id": "3BC9246D8FD4B649",
                        "title": "Hello World",
                        "chapter": "C1",
                        "status": "locked",
                        "tasks": [{"id": "T1", "title": "HW", "completed": False, "progress": 0, "max": 1}],
                        "rewards": [{"id": "R1", "title": "石锹", "item": "minecraft:stone_shovel", "claimable": False, "claimed": False}],
                        "unmet_dependencies": [{"id": "D1", "title": "WIKI", "status": "available", "tasks": [{"id": "DT1", "title": "Check", "completed": False}]}],
                    }],
                }
            fake.run_tool = run_tool
            eng = CompanionEngine(mf=fake, config_path=Path(td) / "cfg.json")
            res, _ = eng._dispatch_tool("quests", {"action": "list", "chapter": "WRONG_CH", "filter": "stone_shovel"})
            # 1) Promoted filter="stone_shovel" -> search="stone_shovel", filter="all"
            self.assertEqual(seen[0][1]["filter"], "all")
            self.assertEqual(seen[0][1]["search"], "stone_shovel")
            # 2) Retried without chapter when 0 hits in WRONG_CH
            self.assertEqual(len(seen), 2)
            self.assertNotIn("chapter", seen[1][1])
            self.assertTrue(res.get("fallback_all_chapters"))
            self.assertEqual(res["quests"][0]["id"], "3BC9246D8FD4B649")
            self.assertEqual(res["quests"][0]["unmet_deps"][0]["id"], "D1")

    def test_memory_prompt_context_keeps_newest_entries_not_oldest(self):
        import os
        with tempfile.TemporaryDirectory() as td:
            store = ProjectMemoryStore(Path(td) / "projects_store")
            for i in range(6):
                mid = store.record_turn("default", None, goal=f"old_goal_{i}", summary=f"old_sum_{i}", tools=["get_state"])
                # Bump mtime cleanly
                mf = store._mem_file("default", mid)
                os.utime(mf, (1700000000 + i * 10, 1700000000 + i * 10))
                store.record_turn("default", mid, goal=f"old_goal_{i}_b", summary=f"old_sum_{i}_b", tools=["get_state"])
                os.utime(mf, (1700000000 + i * 10, 1700000000 + i * 10))
            newest_mid = store.record_turn("default", None, goal="LATEST_QUEST_GOAL", summary="LATEST_QUEST_SUMMARY", tools=["quests"])
            os.utime(store._mem_file("default", newest_mid), (1800000000, 1800000000))
            ctx = store.build_prompt_context("default")
            self.assertIn("LATEST_QUEST_GOAL", ctx)
            self.assertTrue(ctx.splitlines()[0].find("LATEST_QUEST_GOAL") >= 0)

    def test_say_to_user_only_question_yields_turn_without_hitting_step_limit(self):
        with tempfile.TemporaryDirectory() as td:
            cfg_path = Path(td) / "cfg.json"
            cfg_path.write_text(json.dumps({"max_steps": 10, "reply_in_chat": True, "video_stream_enabled": False}), encoding="utf-8")
            fake = FakeMateForge()
            chats = []
            fake.send_chat = lambda text, **kw: (chats.append(text), {"ok": True})[1]
            fake.run_tool = lambda tool, args, **kw: {"ok": True}
            eng = CompanionEngine(mf=fake, config_path=cfg_path)
            turns = [
                {"choices": [{"message": {"content": "", "tool_calls": [{"id": "a1", "function": {"name": "inspect_block", "arguments": '{"x":1,"y":2,"z":3}'}}]}}]},
                {"choices": [{"message": {"content": "", "tool_calls": [{"id": "a2", "function": {"name": "say_to_user", "arguments": '{"text":"你能帮我看一下怎么摆吗？"}'}}]}}]},
                {"choices": [{"message": {"content": "", "tool_calls": [{"id": "a3", "function": {"name": "say_to_user", "arguments": '{"text":"不应该再继续循环"}'}}]}}]},
            ]
            call_count = 0
            def fake_model(cfg, msgs, gen):
                nonlocal call_count
                call_count += 1
                return turns[min(call_count - 1, len(turns) - 1)]
            eng._call_model = fake_model
            eng._run_turn("check boiler", eng.generation)
            self.assertEqual(call_count, 2)
            self.assertEqual(chats, ["你能帮我看一下怎么摆吗？"])
            self.assertFalse(any("Step limit reached" in row["text"] for row in eng.logs))

    def test_say_to_user_wait_for_user_ends_turn_immediately_on_step_zero(self):
        with tempfile.TemporaryDirectory() as td:
            cfg_path = Path(td) / "cfg.json"
            cfg_path.write_text(json.dumps({"max_steps": 10, "reply_in_chat": True, "video_stream_enabled": False}), encoding="utf-8")
            fake = FakeMateForge()
            chats = []
            fake.send_chat = lambda text, **kw: (chats.append(text), {"ok": True})[1]
            eng = CompanionEngine(mf=fake, config_path=cfg_path)
            calls = 0
            def fake_model(cfg, msgs, gen):
                nonlocal calls
                calls += 1
                return {"choices": [{"message": {"content": "", "tool_calls": [
                    {"id": "s1", "function": {"name": "say_to_user", "arguments": '{"text":"好的，等你下一步指示。","wait_for_user":true}'}}
                ]}}]}
            eng._call_model = fake_model
            eng._run_turn("wait here", eng.generation)
            self.assertEqual(calls, 1)
            self.assertEqual(chats, ["好的，等你下一步指示。"])

    def test_shutdown_endpoint_stops_server_and_ui_has_confirm_button(self):
        with tempfile.TemporaryDirectory() as td:
            fake = FakeMateForge()
            eng = CompanionEngine(mf=fake, config_path=Path(td) / "cfg.json")
            srv = make_server(eng, "127.0.0.1", 0)
            port = srv.server_address[1]
            t = threading.Thread(target=srv.serve_forever, daemon=True)
            t.start()
            try:
                opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
                with opener.open(f"http://127.0.0.1:{port}/", timeout=3) as r:
                    html = r.read().decode("utf-8")
                self.assertIn("shutdownApp()", html)
                self.assertIn("关闭服务", html)
                self.assertIn("confirm(", html)

                req = urllib.request.Request(f"http://127.0.0.1:{port}/api/shutdown", data=b"{}", method="POST")
                with opener.open(req, timeout=3) as r:
                    res = json.loads(r.read().decode("utf-8"))
                self.assertTrue(res.get("ok"))
                self.assertTrue(res.get("shutting_down"))
                t.join(timeout=3.0)
                self.assertFalse(t.is_alive(), "HTTP server should exit cleanly after /api/shutdown")
                self.assertTrue(eng._stop_sse.is_set())
                self.assertTrue(eng._stop_video.is_set())
            finally:
                srv.shutdown()
                srv.server_close()

    def test_openrouter_mandatory_reasoning_retries_with_low_effort(self):
        from companion.minemate_app import call_openai_compat

        seen_payloads = []
        class _Resp:
            def __init__(self, body):
                self._b = body
            def read(self):
                return self._b
            def __enter__(self):
                return self
            def __exit__(self, *a):
                return False

        def fake_urlopen(req, timeout=30.0, context=None):
            body = json.loads(req.data.decode("utf-8"))
            seen_payloads.append(body.get("reasoning"))
            if len(seen_payloads) == 1:
                raise urllib.error.HTTPError(
                    req.full_url, 400, "Bad Request", {},
                    io.BytesIO(b'{"error":{"message":"Reasoning is mandatory for this endpoint and cannot be disabled."}}')
                )
            return _Resp(b'{"choices":[{"message":{"content":"ok"}}]}')

        with patch("companion.minemate_app.urllib.request.urlopen", side_effect=fake_urlopen):
            res = call_openai_compat(
                {"api_base_url": "https://openrouter.ai/api/v1", "api_key": "sk-test", "model": "moonshotai/kimi-k2.7-code"},
                [{"role": "user", "content": "hi"}],
            )
        self.assertEqual(res["choices"][0]["message"]["content"], "ok")
        self.assertEqual(seen_payloads, [{"enabled": False}, {"effort": "low"}])


if __name__ == "__main__":
    unittest.main()
