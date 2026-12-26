#!/usr/bin/env python3
"""MineMate Standalone Companion App — Zero-Dependency, Zero-Clone, Full-Duplex Local Launcher.

Works out of the box with only Python 3.9+ stdlib (or compiled into MineMate.exe / MineMate.app via PyInstaller).
Connects locally over 127.0.0.1 to MateForge 1.20.1 (`~/.minemate/mineflayer.json`), listens to live in-game chat
over SSE with instant <=50ms full-duplex interrupts, drives any OpenAI-compatible / OpenRouter LLM with native
JSON function calling + on-demand vision, and opens a friendly local web UI at http://127.0.0.1:8765.
"""
from __future__ import annotations

import base64
import json
import os
import ssl
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
import webbrowser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any

APP_VERSION = "0.2.0"
DEFAULT_UI_PORT = int(os.environ.get("MINEMATE_UI_PORT", "8765"))
CONFIG_DIR = Path.home() / ".minemate"
CONFIG_PATH = CONFIG_DIR / "companion_config.json"
DEFAULT_BRIDGE_FILE = CONFIG_DIR / "mineflayer.json"

DEFAULT_CONFIG: dict[str, Any] = {
    "api_base_url": "https://openrouter.ai/api/v1",
    "api_key": "",
    "model": "deepseek/deepseek-v4.1-flash-1214",
    "reply_in_chat": True,
    "auto_listen_chat": True,
    "max_steps": 40,
}

SYSTEM_PROMPT = (
    "You are MineMate, a helpful, concise, full-duplex AI teammate living inside the player's local Minecraft world "
    "(controlled via MateForge universal server-side tools). Never invent coordinates—always read them from get_state, "
    "find_block, or find_entities. For any modded or vanilla crafting/machine recipe, call search_recipes first. "
    "Use inspect_block to read 6-face capabilities (items/fluids/energy), use_block + inspect_menu + menu_transfer + "
    "close_menu for chests and modded machines, and quests for FTB Quests/advancements. Always reply briefly and "
    "naturally to the player via say_to_user when greeting, clarifying, or finishing a task."
)

TOOLS: list[dict[str, Any]] = [
    {"type": "function", "function": {"name": "get_state", "description": "Read current player/bot position, HP, food, inventory, nearby blocks, interactables, and control mode.", "parameters": {"type": "object", "properties": {}}}},
    {"type": "function", "function": {"name": "say_to_user", "description": "Send a brief friendly reply in Minecraft chat.", "parameters": {"type": "object", "properties": {"text": {"type": "string"}}, "required": ["text"]}}},
    {"type": "function", "function": {"name": "go_to", "description": "Navigate to exact integer block coordinates.", "parameters": {"type": "object", "properties": {"x": {"type": "integer"}, "y": {"type": "integer"}, "z": {"type": "integer"}, "range": {"type": "number"}}, "required": ["x", "y", "z"]}}},
    {"type": "function", "function": {"name": "follow_player", "description": "Follow a player by name.", "parameters": {"type": "object", "properties": {"player": {"type": "string"}, "distance": {"type": "number"}}}}},
    {"type": "function", "function": {"name": "find_block", "description": "Find nearest matching block or fluid source coordinates.", "parameters": {"type": "object", "properties": {"block": {"type": "string"}, "radius": {"type": "integer"}, "limit": {"type": "integer"}}, "required": ["block"]}}},
    {"type": "function", "function": {"name": "find_entities", "description": "Find nearby mobs, players, or dropped items.", "parameters": {"type": "object", "properties": {"query": {"type": "string"}, "radius": {"type": "integer"}, "limit": {"type": "integer"}}}}},
    {"type": "function", "function": {"name": "mine_block", "description": "Mine matching blocks near you.", "parameters": {"type": "object", "properties": {"block": {"type": "string"}, "count": {"type": "integer"}}, "required": ["block"]}}},
    {"type": "function", "function": {"name": "place_block", "description": "Place a block from inventory at optional (x,y,z).", "parameters": {"type": "object", "properties": {"block": {"type": "string"}, "x": {"type": "integer"}, "y": {"type": "integer"}, "z": {"type": "integer"}}, "required": ["block"]}}},
    {"type": "function", "function": {"name": "search_recipes", "description": "Query live server vanilla & modded crafting/machine recipes.", "parameters": {"type": "object", "properties": {"item": {"type": "string"}, "limit": {"type": "integer"}}, "required": ["item"]}}},
    {"type": "function", "function": {"name": "craft_item", "description": "Craft an item using real server crafting menus.", "parameters": {"type": "object", "properties": {"item": {"type": "string"}, "count": {"type": "integer"}, "recipe_id": {"type": "string"}}, "required": ["item"]}}},
    {"type": "function", "function": {"name": "smelt_item", "description": "Smelt an item in a nearby furnace.", "parameters": {"type": "object", "properties": {"item": {"type": "string"}, "count": {"type": "integer"}}, "required": ["item"]}}},
    {"type": "function", "function": {"name": "inspect_block", "description": "Inspect block ID, properties, and 6-face item/fluid/energy capabilities.", "parameters": {"type": "object", "properties": {"x": {"type": "integer"}, "y": {"type": "integer"}, "z": {"type": "integer"}}, "required": ["x", "y", "z"]}}},
    {"type": "function", "function": {"name": "use_block", "description": "Right-click/use a block (chests, modded machines, fluid pickup with bucket).", "parameters": {"type": "object", "properties": {"x": {"type": "integer"}, "y": {"type": "integer"}, "z": {"type": "integer"}, "item": {"type": "string"}, "face": {"type": "string"}, "sneak": {"type": "boolean"}}, "required": ["x", "y", "z"]}}},
    {"type": "function", "function": {"name": "inspect_menu", "description": "Read slots of the currently open container/machine menu.", "parameters": {"type": "object", "properties": {}}}},
    {"type": "function", "function": {"name": "menu_transfer", "description": "Move items between player inventory and open container/machine menu.", "parameters": {"type": "object", "properties": {"direction": {"type": "string", "enum": ["to_container", "to_player"]}, "item": {"type": "string"}, "count": {"type": "integer"}, "slot": {"type": "integer"}}, "required": ["direction", "item"]}}},
    {"type": "function", "function": {"name": "close_menu", "description": "Close any open container or client screen.", "parameters": {"type": "object", "properties": {}}}},
    {"type": "function", "function": {"name": "chest_items", "description": "Take from or store items in the nearest chest.", "parameters": {"type": "object", "properties": {"action": {"type": "string", "enum": ["take", "store"]}, "item": {"type": "string"}, "count": {"type": "integer"}}, "required": ["action", "item"]}}},
    {"type": "function", "function": {"name": "equip_or_eat", "description": "Equip armor/shield/tool or eat food.", "parameters": {"type": "object", "properties": {"mode": {"type": "string", "enum": ["equip", "eat"]}, "item": {"type": "string"}}, "required": ["mode"]}}},
    {"type": "function", "function": {"name": "attack", "description": "Attack nearest hostile mob or entity matching query.", "parameters": {"type": "object", "properties": {"target": {"type": "string"}}}}},
    {"type": "function", "function": {"name": "quests", "description": "List, submit, or claim FTB Quests / vanilla advancements.", "parameters": {"type": "object", "properties": {"action": {"type": "string", "enum": ["list", "submit", "claim"]}, "filter": {"type": "string"}, "chapter": {"type": "string"}, "task_id": {"type": "string"}, "reward_id": {"type": "string"}}, "required": ["action"]}}},
    {"type": "function", "function": {"name": "look_screen", "description": "Capture a live first-person JPEG view of the Minecraft window.", "parameters": {"type": "object", "properties": {"reason": {"type": "string"}}}}},
]

READ_ONLY_TOOLS = {"get_state", "find_block", "find_entities", "search_recipes", "inspect_block", "inspect_menu", "look_screen"}


def load_user_config(path: Path = CONFIG_PATH) -> dict[str, Any]:
    cfg = dict(DEFAULT_CONFIG)
    if path.is_file():
        try:
            raw = json.loads(path.read_text(encoding="utf-8"))
            if isinstance(raw, dict):
                for k in DEFAULT_CONFIG:
                    if k in raw:
                        cfg[k] = raw[k]
        except Exception:
            pass
    if env_key := (os.environ.get("SKYDIVE_API_TOKEN") or os.environ.get("OPENAI_API_KEY") or os.environ.get("OPENROUTER_API_KEY")):
        if not cfg.get("api_key"):
            cfg["api_key"] = env_key.strip()
    if env_url := (os.environ.get("SKYDIVE_API_BASE_URL") or os.environ.get("OPENAI_BASE_URL")):
        cfg["api_base_url"] = env_url.strip().rstrip("/")
    if env_model := os.environ.get("SKYDIVE_MODEL"):
        cfg["model"] = env_model.strip()
    return cfg


def save_user_config(updates: dict[str, Any], path: Path = CONFIG_PATH) -> dict[str, Any]:
    cfg = load_user_config(path)
    for k in DEFAULT_CONFIG:
        if k in updates:
            val = updates[k]
            if k == "api_key" and (val is None or str(val).strip() == ""):
                continue
            cfg[k] = val.strip().rstrip("/") if k == "api_base_url" and isinstance(val, str) else val
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(cfg, ensure_ascii=False, indent=2), encoding="utf-8")
    try:
        os.chmod(path, 0o600)
    except OSError:
        pass
    return cfg


class MateForgeClient:
    """Zero-dependency loopback HTTP client for MateForge 1.20.1."""

    def __init__(self, bridge_file: Path | None = None):
        env_bf = os.environ.get("MINEMATE_MINEFLAYER_FILE") or os.environ.get("SKYDIVE_MINECRAFT_BRIDGE_FILE")
        self.bridge_file = Path(env_bf) if env_bf else (bridge_file or DEFAULT_BRIDGE_FILE)

    def discover(self) -> tuple[str, str]:
        if not self.bridge_file.is_file():
            raise ConnectionError(f"MateForge bridge file not found: {self.bridge_file}")
        data = json.loads(self.bridge_file.read_text(encoding="utf-8"))
        url = str(data.get("url") or f"http://127.0.0.1:{int(data.get('port', 25680))}").rstrip("/")
        token = str(data.get("token") or "")
        return url, token

    def _req(self, method: str, path: str, body: dict[str, Any] | None = None, timeout: float = 15.0) -> Any:
        base, token = self.discover()
        headers = {"Authorization": f"Bearer {token}", "Accept": "application/json"}
        data_bytes = None
        if body is not None:
            data_bytes = json.dumps(body, ensure_ascii=False).encode("utf-8")
            headers["Content-Type"] = "application/json"
        req = urllib.request.Request(f"{base}{path}", data=data_bytes, headers=headers, method=method)
        # Bypass system HTTP proxies for loopback 127.0.0.1
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        try:
            with opener.open(req, timeout=timeout) as resp:
                raw = resp.read()
                if path.startswith("/frame"):
                    return raw
                return json.loads(raw.decode("utf-8")) if raw else {}
        except urllib.error.HTTPError as exc:
            detail = exc.read().decode("utf-8", errors="replace")[:300]
            try:
                return json.loads(detail)
            except Exception:
                return {"ok": False, "error": f"HTTP {exc.code}: {detail}"}

    def state(self) -> dict[str, Any]:
        return self._req("GET", "/state", timeout=4.0)

    def frame_jpeg(self, max_edge: int = 720) -> bytes:
        return self._req("GET", f"/frame?max_edge={max_edge}", timeout=3.0)

    def stop(self, reason: str = "user_interrupt") -> dict[str, Any]:
        return self._req("POST", "/stop", {"reason": reason, "request_id": uuid.uuid4().hex[:12]}, timeout=4.0)

    def set_takeover(self, enabled: bool, player: str = "") -> dict[str, Any]:
        st = self.state()
        gen = int(st.get("controlGeneration") or 1)
        if enabled and not player:
            hosts = st.get("hostPlayers") or []
            player = str(hosts[0]) if hosts else ""
        return self._req("POST", "/takeover", {"enabled": enabled, "player": player, "expected_control_gen": gen, "request_id": uuid.uuid4().hex[:12]}, timeout=5.0)

    def send_chat(self, text: str, *, sender: str = "", emit_event: bool = False) -> dict[str, Any]:
        st = self.state()
        gen = int(st.get("controlGeneration") or 1)
        payload: dict[str, Any] = {"text": text[:220], "emit_event": emit_event, "expected_control_gen": gen, "request_id": uuid.uuid4().hex[:12]}
        if sender:
            payload["sender"] = sender
        return self._req("POST", "/chat", payload, timeout=5.0)

    def run_tool(self, tool: str, args: dict[str, Any], wait_s: float = 25.0) -> dict[str, Any]:
        st = self.state()
        gen = int(st.get("controlGeneration") or 1)
        payload = {"tool": tool, "args": args, "expected_control_gen": gen, "request_id": uuid.uuid4().hex[:12]}
        res = self._req("POST", "/tool", payload, timeout=15.0)
        if not isinstance(res, dict):
            return {"ok": False, "error": str(res)}
        task = res.get("task") if isinstance(res.get("task"), dict) else None
        task_id = res.get("task_id") or (task.get("task_id") if task else None)
        status = res.get("status") or (task.get("status") if task else "")
        if task_id and status in ("queued", "running", "pending") and wait_s > 0:
            deadline = time.monotonic() + wait_s
            while time.monotonic() < deadline:
                time.sleep(0.35)
                polled = self._req("GET", f"/task?task_id={urllib.parse.quote(str(task_id))}", timeout=5.0)
                t_obj = polled.get("task") if isinstance(polled, dict) else None
                if isinstance(t_obj, dict) and t_obj.get("status") not in ("queued", "running", "pending"):
                    return {"ok": t_obj.get("status") == "completed", "status": t_obj.get("status"), "task": t_obj, "error": t_obj.get("error")}
            return {"ok": False, "status": "timeout", "task_id": task_id}
        return res


def _build_ssl_context() -> ssl.SSLContext:
    """Build an SSLContext that reliably finds CA certificates inside frozen macOS/Windows bundles."""
    candidates: list[str] = []
    try:
        import certifi  # type: ignore

        candidates.append(str(certifi.where()))
    except Exception:
        pass
    env_ca = os.environ.get("SSL_CERT_FILE")
    if env_ca:
        candidates.append(env_ca)
    candidates.extend([
        "/etc/ssl/cert.pem",
        "/private/etc/ssl/cert.pem",
        "/etc/ssl/certs/ca-certificates.crt",
        "/etc/pki/tls/certs/ca-bundle.crt",
    ])
    for ca in candidates:
        if ca and os.path.isfile(ca):
            try:
                return ssl.create_default_context(cafile=ca)
            except Exception:
                continue
    return ssl.create_default_context()


def call_openai_compat(cfg: dict[str, Any], messages: list[dict[str, Any]]) -> dict[str, Any]:
    api_key = str(cfg.get("api_key") or "").strip()
    if not api_key:
        raise ValueError("Please enter your API Key in the MineMate Console first!")
    base_url = str(cfg.get("api_base_url") or DEFAULT_CONFIG["api_base_url"]).rstrip("/")
    model = str(cfg.get("model") or DEFAULT_CONFIG["model"]).strip()
    payload: dict[str, Any] = {
        "model": model,
        "messages": messages,
        "tools": TOOLS,
        "tool_choice": "auto",
        "temperature": 0.2,
        "max_tokens": 768,
    }
    if "openrouter.ai" in base_url.lower():
        payload["reasoning"] = {"enabled": False}
    req = urllib.request.Request(
        f"{base_url}/chat/completions",
        data=json.dumps(payload, ensure_ascii=False).encode("utf-8"),
        headers={
            "Authorization": f"Bearer {api_key}",
            "Content-Type": "application/json",
            "HTTP-Referer": "https://github.com/OldGlycine/MineMate",
            "X-Title": "MineMate Companion",
        },
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=60.0, context=_build_ssl_context()) as resp:
        return json.loads(resp.read().decode("utf-8"))


class CompanionEngine:
    """Full-duplex controller with instant generation-based interruption and live SSE Minecraft chat listener."""

    def __init__(self, mf: MateForgeClient | None = None, config_path: Path = CONFIG_PATH):
        self.mf = mf or MateForgeClient()
        self.config_path = config_path
        self.lock = threading.Lock()
        self.logs: list[dict[str, Any]] = []
        self.generation = 0
        self.busy = False
        self.current_goal = ""
        self._stop_sse = threading.Event()
        self._sse_thread: threading.Thread | None = None

    def add_log(self, kind: str, text: str) -> None:
        with self.lock:
            self.logs.append({"ts": time.strftime("%H:%M:%S"), "kind": kind, "text": text[:500]})
            if len(self.logs) > 120:
                self.logs = self.logs[-120:]

    def stop_now(self, reason: str = "user_stop") -> None:
        with self.lock:
            self.generation += 1
            self.busy = False
            self.current_goal = ""
        try:
            self.mf.stop(reason)
        except Exception:
            pass
        self.add_log("stop", f"Stopped ({reason})")

    def submit_goal(self, goal: str, source: str = "console") -> None:
        goal = goal.strip()
        if not goal:
            return
        with self.lock:
            self.generation += 1
            my_gen = self.generation
            self.busy = True
            self.current_goal = goal
        try:
            self.mf.stop("new_goal_interrupt")
        except Exception:
            pass
        self.add_log("user", f"[{source}] {goal}")
        t = threading.Thread(target=self._run_loop, args=(goal, my_gen), daemon=True)
        t.start()

    def _is_cancelled(self, my_gen: int) -> bool:
        with self.lock:
            return my_gen != self.generation

    def _dispatch_tool(self, name: str, args: dict[str, Any]) -> tuple[dict[str, Any], bytes | None]:
        if name == "get_state":
            return self.mf.state(), None
        if name == "say_to_user":
            txt = str(args.get("text") or "").strip()
            res = self.mf.send_chat(txt, emit_event=False)
            self.add_log("bot", txt)
            return res, None
        if name == "look_screen":
            jpg = self.mf.frame_jpeg(max_edge=720)
            return {"ok": True, "captured": True, "bytes": len(jpg)}, jpg
        if name == "chest_items":
            tool = "take_from_chest" if args.get("action") == "take" else "store_in_chest"
            return self.mf.run_tool(tool, {"item": args.get("item", ""), "count": args.get("count", 1)}), None
        if name == "equip_or_eat":
            return self.mf.run_tool("eat_or_equip", args), None
        if name == "quests":
            act = args.get("action", "list")
            tname = {"list": "list_quests", "submit": "submit_quest", "claim": "claim_reward"}.get(act, "list_quests")
            return self.mf.run_tool(tname, {k: v for k, v in args.items() if k != "action"}), None
        if name == "attack":
            return self.mf.run_tool("attack_nearest", {"target": args.get("target", "")}), None
        return self.mf.run_tool(name, args), None

    def _run_loop(self, goal: str, my_gen: int) -> None:
        cfg = load_user_config(self.config_path)
        max_steps = int(cfg.get("max_steps") or 40)
        try:
            st = self.mf.state()
            compact_st = {k: st.get(k) for k in ("player", "controlMode", "pos", "health", "food", "inventory", "nearbyInteractables", "nearbyBlocks")}
        except Exception as exc:
            self.add_log("error", f"Cannot reach Minecraft (MateForge): {exc}")
            with self.lock:
                if my_gen == self.generation:
                    self.busy = False
            return

        messages: list[dict[str, Any]] = [
            {"role": "system", "content": SYSTEM_PROMPT},
            {"role": "user", "content": f"Current state: {json.dumps(compact_st, ensure_ascii=False)[:2400]}\nPlayer request: {goal}"},
        ]
        ro_streak = 0
        try:
            for _ in range(max_steps):
                if self._is_cancelled(my_gen):
                    return
                resp = call_openai_compat(cfg, messages)
                if self._is_cancelled(my_gen):
                    return
                msg = ((resp.get("choices") or [{}])[0]).get("message") or {}
                content = str(msg.get("content") or "").strip()
                tcalls = msg.get("tool_calls") or []
                assistant_entry: dict[str, Any] = {"role": "assistant", "content": content}
                if tcalls:
                    assistant_entry["tool_calls"] = tcalls
                messages.append(assistant_entry)

                if not tcalls:
                    if content:
                        self.add_log("bot", content)
                        if cfg.get("reply_in_chat", True):
                            try:
                                self.mf.send_chat(content, emit_event=False)
                            except Exception:
                                pass
                    return

                pending_imgs: list[bytes] = []
                for tc in tcalls:
                    if self._is_cancelled(my_gen):
                        return
                    fn = tc.get("function") or {}
                    tname = str(fn.get("name") or "")
                    try:
                        targs = json.loads(fn.get("arguments") or "{}")
                    except Exception:
                        targs = {}
                    ro_streak = ro_streak + 1 if tname in READ_ONLY_TOOLS else 0
                    if ro_streak >= 16:
                        res_obj: dict[str, Any] = {"ok": False, "error": "read_only_spin_limit — perform a world action or reply to the user."}
                        img_b = None
                    else:
                        self.add_log("tool", f"{tname}({json.dumps(targs, ensure_ascii=False)[:140]})")
                        res_obj, img_b = self._dispatch_tool(tname, targs)
                    if img_b:
                        pending_imgs.append(img_b)
                    messages.append({
                        "role": "tool",
                        "tool_call_id": str(tc.get("id") or uuid.uuid4().hex[:8]),
                        "content": json.dumps(res_obj, ensure_ascii=False)[:3800],
                    })
                for jpg in pending_imgs:
                    b64 = base64.b64encode(jpg).decode("ascii")
                    messages.append({"role": "user", "content": [
                        {"type": "text", "text": "[1P Live Screenshot]"},
                        {"type": "image_url", "image_url": {"url": f"data:image/jpeg;base64,{b64}"}},
                    ]})
                if len(messages) > 48:
                    messages = messages[:2] + messages[-44:]
        except Exception as exc:
            self.add_log("error", f"{type(exc).__name__}: {exc}")
        finally:
            with self.lock:
                if my_gen == self.generation:
                    self.busy = False
                    self.current_goal = ""

    def start_sse_listener(self) -> None:
        if self._sse_thread and self._sse_thread.is_alive():
            return
        self._stop_sse.clear()
        self._sse_thread = threading.Thread(target=self._sse_loop, daemon=True)
        self._sse_thread.start()

    def _sse_loop(self) -> None:
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        while not self._stop_sse.is_set():
            try:
                base, token = self.mf.discover()
                req = urllib.request.Request(f"{base}/events", headers={"Authorization": f"Bearer {token}", "Accept": "text/event-stream"})
                with opener.open(req, timeout=65.0) as resp:
                    self.add_log("sys", f"Connected to MateForge SSE ({base})")
                    for raw in resp:
                        if self._stop_sse.is_set():
                            return
                        line = raw.decode("utf-8", errors="replace").strip()
                        if not line.startswith("data:"):
                            continue
                        try:
                            ev = json.loads(line[5:].strip())
                        except Exception:
                            continue
                        etype = ev.get("type") or ev.get("event")
                        if etype == "chat" and not ev.get("self"):
                            text = str(ev.get("text") or ev.get("message") or "").strip()
                            sender = str(ev.get("player") or ev.get("sender") or "Player")
                            cfg = load_user_config(self.config_path)
                            if text and cfg.get("auto_listen_chat", True):
                                low = text.lower()
                                if low in ("stop", "停", "停下", "停止"):
                                    self.stop_now("chat_stop")
                                    try:
                                        self.mf.send_chat("好，停下啦！", emit_event=False)
                                    except Exception:
                                        pass
                                else:
                                    self.submit_goal(text, source=f"MC:{sender}")
            except Exception:
                self._stop_sse.wait(2.0)


HTML_UI = """<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>MineMate — 本地全双工 Minecraft AI 陪玩</title>
<style>
:root{--bg:#0b1120;--card:#141e34;--teal:#14b8a6;--blue:#3b82f6;--rose:#f43f5e;--text:#f8fafc;--muted:#94a3b8;--bd:#334155}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--text);font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif}
.wrap{max-width:1080px;margin:0 auto;padding:20px}
.top{display:flex;justify-content:space-between;align-items:center;padding:14px 20px;background:var(--card);border:1px solid var(--bd);border-radius:14px;margin-bottom:16px}
.badge{padding:6px 12px;border-radius:999px;font-size:13px;font-weight:700;background:#1e293b;color:var(--muted)}
.badge.ok{background:#0f766e;color:#fff}
.grid{display:grid;grid-template-columns:1.1fr 1fr;gap:16px}
.card{background:var(--card);border:1px solid var(--bd);border-radius:14px;padding:16px}
h3{margin:0 0 12px;font-size:16px}
label{display:block;font-size:12px;color:var(--muted);margin:8px 0 4px}
input{width:100%;padding:9px 11px;border-radius:8px;border:1px solid var(--bd);background:#0f172a;color:#fff;font-size:14px}
.row{display:flex;gap:8px;margin-top:10px;flex-wrap:wrap}
button{border:0;border-radius:9px;padding:9px 14px;font-weight:700;cursor:pointer;font-size:13px;color:#fff;background:var(--blue)}
button.teal{background:#0f766e}button.rose{background:var(--rose)}button.ghost{background:#1e293b;color:#cbd5e1}
button.mic-on{background:#e11d48;box-shadow:0 0 0 3px rgba(225,29,72,.35)}
select{padding:8px 10px;border-radius:9px;border:1px solid var(--bd);background:#0f172a;color:#fff;font-size:13px}
.mic-bar{margin-top:8px;padding:7px 10px;border-radius:8px;background:#0f172a;border:1px solid var(--bd);font-size:12.5px;color:var(--muted);min-height:32px;display:flex;align-items:center;gap:8px}
.preview{width:100%;aspect-ratio:16/9;background:#020617;border-radius:10px;object-fit:cover;border:1px solid var(--bd)}
.log{height:240px;overflow-y:auto;background:#020617;border:1px solid var(--bd);border-radius:10px;padding:10px;font-family:ui-monospace,monospace;font-size:12.5px;line-height:1.5}
.l-user{color:#38bdf8}.l-bot{color:#2dd4bf}.l-tool{color:#a78bfa}.l-error,.l-stop{color:#fb7185}.l-sys{color:#94a3b8}
.tip{font-size:12px;color:var(--muted);margin-top:8px;line-height:1.5}
@media(max-width:800px){.grid{grid-template-columns:1fr}}
</style></head><body><div class="wrap">
<div class="top">
  <div><strong style="font-size:19px">🤝 MineMate v0.2.0</strong> <span style="color:var(--muted);font-size:13px">零局域网 · 全双工本地 AI 陪玩</span></div>
  <div id="statusBadge" class="badge">等待连接 Minecraft...</div>
</div>
<div class="grid">
  <div class="card">
    <h3>🎮 1P 实时画面 & 一键控制</h3>
    <img id="preview" class="preview" alt="Minecraft 1P Live Preview" />
    <div class="row">
      <button class="teal" onclick="toggleTakeover(true)">⚡ 开启 1P 接管</button>
      <button class="ghost" onclick="toggleTakeover(false)">↩️ 关闭接管 / 切回 Bot</button>
      <button class="rose" onclick="stopNow()">🛑 立刻急停 (≤50ms)</button>
      <button id="micBtn" class="ghost" onclick="toggleMic()">🎙️ 开启麦克风</button>
      <select id="micLang" title="语音识别语言">
        <option value="zh-CN">中文语音</option>
        <option value="en-US">English</option>
      </select>
    </div>
    <div id="micStatus" class="mic-bar">🎙️ 麦克风未开启（支持 Chrome / Edge / Safari 实时语音直发游戏并随时打断）</div>
    <div class="row" style="margin-top:12px">
      <input id="goalInput" placeholder="在这里给 AI 发指令（也可以直接在 Minecraft 聊天栏打字！）" onkeydown="if(event.key==='Enter')sendGoal()"/>
      <button onclick="sendGoal()">发送</button>
    </div>
    <div class="tip">💡 提示：进入单人存档后，在游戏聊天栏输入 <code>/mate spawn MateBot</code> 或 <code>/mate takeover on</code>，无需开局域网即可直接聊天！</div>
  </div>
  <div class="card">
    <h3>🔑 极简配置（只需填 1 次 API Key）</h3>
    <div class="row" style="margin-top:0">
      <button class="ghost" onclick="preset('https://openrouter.ai/api/v1','deepseek/deepseek-v4.1-flash-1214')">OpenRouter (推荐)</button>
      <button class="ghost" onclick="preset('https://api.deepseek.com/v1','deepseek-chat')">DeepSeek 官方</button>
      <button class="ghost" onclick="preset('https://api.openai.com/v1','gpt-4o-mini')">OpenAI</button>
    </div>
    <label>API Base URL</label><input id="apiUrl" />
    <label>API Key（留空表示保持已保存密钥不变）</label><input id="apiKey" type="password" placeholder="粘贴 sk-... 密钥" />
    <label>模型名称 (Model)</label><input id="model" />
    <div class="row"><button class="teal" onclick="saveCfg()">💾 保存配置</button><span id="saveMsg" style="font-size:12px;color:var(--teal);align-self:center"></span></div>
    <h3 style="margin-top:16px">📜 实时全双工对话 & 工具日志</h3>
    <div id="logBox" class="log"></div>
  </div>
</div></div>
<script>
function preset(u,m){document.getElementById('apiUrl').value=u;document.getElementById('model').value=m;}
async function loadCfg(){
  const r=await fetch('/api/config');const d=await r.json();
  document.getElementById('apiUrl').value=d.api_base_url||'';
  document.getElementById('model').value=d.model||'';
  document.getElementById('apiKey').placeholder=d.has_key?'✅ 已保存密钥（如需更换再粘贴）':'粘贴 sk-... 密钥';
}
async function saveCfg(){
  const r=await fetch('/api/config',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({
    api_base_url:document.getElementById('apiUrl').value,
    api_key:document.getElementById('apiKey').value,
    model:document.getElementById('model').value
  })});
  if(r.ok){document.getElementById('apiKey').value='';document.getElementById('saveMsg').textContent='✅ 已安全保存到 ~/.minemate/companion_config.json';loadCfg();}
}
async function sendGoal(){
  const el=document.getElementById('goalInput');const g=el.value.trim();if(!g)return;el.value='';
  await fetch('/api/chat',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({text:g,source:'console'})});
}
async function stopNow(){await fetch('/api/stop',{method:'POST'});}
async function toggleTakeover(en){await fetch('/api/takeover',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({enabled:en})});}
let micOn=false,rec=null;
function setMicUI(on,msg){
  const btn=document.getElementById('micBtn'),st=document.getElementById('micStatus');
  btn.className=on?'mic-on':'ghost';
  btn.textContent=on?'🔴 麦克风监听中（点击关闭）':'🎙️ 开启麦克风';
  if(msg!==undefined)st.textContent=msg;
}
function toggleMic(){
  const SR=window.SpeechRecognition||window.webkitSpeechRecognition;
  if(!SR){setMicUI(false,'⚠️ 当前浏览器不支持 Web Speech 语音识别，请改用 Chrome / Edge / Safari 打开本页。');return;}
  if(micOn){micOn=false;try{if(rec)rec.stop();}catch(e){}setMicUI(false,'🎙️ 麦克风已关闭');return;}
  micOn=true;setMicUI(true,'🎙️ 正在启动麦克风监听...');
  const startRec=()=>{
    if(!micOn)return;
    rec=new SR();
    rec.lang=document.getElementById('micLang').value||'zh-CN';
    rec.continuous=true;rec.interimResults=true;
    rec.onstart=()=>setMicUI(true,'🟢 正在听你说话...（说“停下 / stop”可立刻打断）');
    rec.onresult=async(ev)=>{
      let interim='',finalTxt='';
      for(let i=ev.resultIndex;i<ev.results.length;i++){
        const t=(ev.results[i][0]&&ev.results[i][0].transcript||'').trim();
        if(ev.results[i].isFinal)finalTxt+=t; else interim+=t;
      }
      if(interim)setMicUI(true,'🎙️ 识别中: '+interim);
      if(finalTxt){
        setMicUI(true,'📤 已发送语音指令: '+finalTxt);
        await fetch('/api/chat',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({text:finalTxt,source:'Voice',mirror_mc:true})});
      }
    };
    rec.onerror=(e)=>{
      if(e.error==='not-allowed'||e.error==='service-not-allowed'){
        micOn=false;setMicUI(false,'⚠️ 麦克风权限被拒绝，请在浏览器地址栏允许麦克风访问后重试。');
      }else if(e.error!=='no-speech'&&e.error!=='aborted'){
        setMicUI(micOn,'⚠️ 语音识别状态: '+e.error);
      }
    };
    rec.onend=()=>{if(micOn)setTimeout(startRec,250);};
    try{rec.start();}catch(e){}
  };
  startRec();
}
document.getElementById('micLang').addEventListener('change',()=>{if(micOn&&rec){try{rec.stop();}catch(e){}}});
async function poll(){
  try{
    const r=await fetch('/api/status');const d=await r.json();
    const b=document.getElementById('statusBadge');
    if(d.connected){b.className='badge ok';b.textContent=`✅ 已连接 ${d.player} (${d.mode}) | HP ${d.hp}`;}
    else{b.className='badge';b.textContent='⏳ 等待 Minecraft 进入存档...';}
    const lb=document.getElementById('logBox');
    lb.innerHTML=(d.logs||[]).map(x=>`<div class="l-${x.kind}">[${x.ts}] ${x.text.replace(/</g,'&lt;')}</div>`).join('');
    lb.scrollTop=lb.scrollHeight;
    if(d.connected){document.getElementById('preview').src='/api/frame?t='+Date.now();}
  }catch(e){}
}
loadCfg();setInterval(poll,1200);poll();
</script></body></html>"""


def make_server(engine: CompanionEngine, host: str = "127.0.0.1", port: int = DEFAULT_UI_PORT) -> ThreadingHTTPServer:
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, fmt: str, *args: Any) -> None:
            pass

        def _json(self, code: int, obj: Any) -> None:
            raw = json.dumps(obj, ensure_ascii=False).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)

        def _read_json(self) -> dict[str, Any]:
            n = int(self.headers.get("Content-Length") or "0")
            if n <= 0:
                return {}
            return json.loads(self.rfile.read(n).decode("utf-8"))

        def do_GET(self) -> None:
            path = urllib.parse.urlsplit(self.path).path
            if path in ("/", "/console"):
                raw = HTML_UI.encode("utf-8")
                self.send_response(200)
                self.send_header("Content-Type", "text/html; charset=utf-8")
                self.send_header("Content-Length", str(len(raw)))
                self.end_headers()
                self.wfile.write(raw)
                return
            if path == "/api/config":
                cfg = load_user_config(engine.config_path)
                self._json(200, {
                    "api_base_url": cfg["api_base_url"],
                    "model": cfg["model"],
                    "has_key": bool(cfg.get("api_key")),
                })
                return
            if path == "/api/status":
                connected = False; player = ""; mode = ""; hp = 0
                try:
                    st = engine.mf.state()
                    connected = bool(st.get("connected"))
                    player = str(st.get("player") or "")
                    mode = str(st.get("controlMode") or "")
                    hp = round(float(st.get("health") or 0), 1)
                except Exception:
                    pass
                with engine.lock:
                    logs = list(engine.logs[-40:])
                self._json(200, {"connected": connected, "player": player, "mode": mode, "hp": hp, "busy": engine.busy, "logs": logs})
                return
            if path == "/api/frame":
                try:
                    jpg = engine.mf.frame_jpeg(max_edge=640)
                    self.send_response(200)
                    self.send_header("Content-Type", "image/jpeg")
                    self.send_header("Content-Length", str(len(jpg)))
                    self.end_headers()
                    self.wfile.write(jpg)
                except Exception:
                    self.send_response(204); self.end_headers()
                return
            self._json(404, {"error": "not_found"})

        def do_POST(self) -> None:
            path = urllib.parse.urlsplit(self.path).path
            if path == "/api/config":
                save_user_config(self._read_json(), engine.config_path)
                self._json(200, {"ok": True})
                return
            if path == "/api/chat":
                body = self._read_json()
                text = str(body.get("text") or "").strip()
                source = str(body.get("source") or "console").strip() or "console"
                mirror_mc = bool(body.get("mirror_mc"))
                if text:
                    low = text.lower().strip("。！!?.，, ")
                    if low in ("stop", "停", "停下", "停止"):
                        engine.stop_now(f"{source}_stop")
                        try:
                            engine.mf.send_chat("好，停下啦！", emit_event=False)
                        except Exception:
                            pass
                    else:
                        if mirror_mc:
                            try:
                                st = engine.mf.state()
                                hosts = st.get("hostPlayers") or []
                                sender_name = str(hosts[0]) if hosts else ""
                                engine.mf.send_chat(text, sender=sender_name, emit_event=False)
                            except Exception:
                                pass
                        engine.submit_goal(text, source=source)
                self._json(200, {"ok": True})
                return
            if path == "/api/stop":
                engine.stop_now("console_stop")
                self._json(200, {"ok": True})
                return
            if path == "/api/takeover":
                body = self._read_json()
                try:
                    res = engine.mf.set_takeover(bool(body.get("enabled")))
                    engine.add_log("sys", f"Takeover -> {res.get('controlMode')}")
                    self._json(200, res)
                except Exception as exc:
                    self._json(500, {"ok": False, "error": str(exc)})
                return
            self._json(404, {"error": "not_found"})

    return ThreadingHTTPServer((host, port), Handler)


def main() -> None:
    engine = CompanionEngine()
    engine.start_sse_listener()
    port = DEFAULT_UI_PORT
    srv = None
    for cand in (port, port + 1, port + 2, 0):
        try:
            srv = make_server(engine, "127.0.0.1", cand)
            port = srv.server_address[1]
            break
        except OSError:
            continue
    assert srv is not None
    url = f"http://127.0.0.1:{port}/"
    print(f"🤝 MineMate v{APP_VERSION} running at {url}")
    print("💡 Leave this window open while playing Minecraft. Press Ctrl+C to quit.")
    if os.environ.get("MINEMATE_NO_BROWSER") != "1":
        threading.Timer(0.6, lambda: webbrowser.open(url)).start()
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        print("\nBye!")
    finally:
        srv.server_close()


if __name__ == "__main__":
    main()
