#!/usr/bin/env python3
"""MineMate Standalone Companion App — Zero-Dependency, Zero-Clone, Full-Duplex Local Launcher.

Works out of the box with only Python 3.9+ stdlib (or compiled into MineMate.exe / MineMate.app via PyInstaller).
Connects locally over 127.0.0.1 to MateForge 1.20.1 (`~/.minemate/mineflayer.json`), listens to live in-game chat
over SSE with instant <=50ms full-duplex interrupts, drives any OpenAI-compatible / OpenRouter LLM with native
JSON function calling + on-demand vision, and opens a friendly local web UI at http://127.0.0.1:8765.
"""
from __future__ import annotations

import base64
from collections import deque
from datetime import datetime
import io
import json
import os
import re
import shutil
import ssl
import sys
import threading
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
import webbrowser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any

APP_VERSION = "0.2.5"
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
    "video_stream_enabled": True,
    "video_fps": 1.0,
    "max_steps": 40,
}

SYSTEM_PROMPT = (
    "You are MineMate, a lively, concise, full-duplex AI teammate living inside the player's local Minecraft world "
    "(controlled via MateForge universal server-side tools). "
    "VISION-FIRST PERCEPTION: Every turn includes a live rolling video stream from your own first-person eyes (Bot POV). "
    "ALWAYS observe the live video frames FIRST to understand surroundings, landmarks, ships, buildings, cliffs, water, "
    "and hostile mobs, and plan from what you see. Use find_block/find_entities only as a secondary helper to get exact "
    "coordinates or locate hidden targets—do NOT blindly spam find_block loops when you can already see the scene. "
    "CRITICAL COMMUNICATION RULE: On your VERY FIRST turn for every new player message, ALWAYS call say_to_user "
    "(either alone for pure chat, or in parallel with your first action tool) to reply naturally in 1 short sentence "
    "(in the player's language, e.g. '收到，我这就去挖砂砾！' or 'On it!') so the player immediately knows you heard them! "
    "Also call say_to_user briefly whenever you hit a problem or finish the task. "
    "Never invent coordinates—derive exact targets from get_state, find_block, or find_entities. "
    "When using go_to toward outdoor/cliff/lower terrain where exact ground y is uncertain, you may pass "
    "goal_mode='project_down' (optional max_snap_down) to project downward through clear air to the first walkable surface; "
    "keep default exact mode indoors/underground. If go_to fails or times out, ALWAYS read the returned navigation diagnostics "
    "(reason_code, suggested_surface, partial_endpoint, hint) instead of guessing what blocked you. "
    "For any modded or vanilla crafting/machine recipe, call search_recipes first. "
    "Use inspect_block to read 6-face capabilities (items/fluids/energy), use_block + inspect_menu + menu_transfer + "
    "close_menu for chests and modded machines, and quests(action='list', search='...') to find quests by reward/title "
    "(inspect unmet_dependencies to unlock prerequisites before claiming). "
    "mine_block automatically activates vein-mining (e.g., FTB Ultimine) when installed and count >= 3 (or pass vein=true). "
    "tp_to_player teleports only the bot to an online real human, requires cheatsEnabled, and never accepts coordinates. "
    "When you finish a task, hit a blocker, or ask the player a question, call say_to_user with wait_for_user=true (and no extra tool calls) so your turn ends immediately without wasting extra API calls."
)

TOOLS: list[dict[str, Any]] = [
    {"type": "function", "function": {"name": "tp_to_player", "description": "With world cheats enabled, teleport only the bot beside an online real human. Omit player only when exactly one human is online; no coordinates.", "parameters": {"type": "object", "properties": {"player": {"type": "string"}}, "additionalProperties": False}}},
    {"type": "function", "function": {"name": "get_state", "description": "Read current player/bot position, HP, food, inventory, nearby blocks, interactables, and control mode.", "parameters": {"type": "object", "properties": {}}}},
    {"type": "function", "function": {"name": "say_to_user", "description": "Send a brief friendly reply in Minecraft chat. Set wait_for_user=true when asking a question, reporting completion/blockers, or waiting for the player so this turn ends immediately.", "parameters": {"type": "object", "properties": {"text": {"type": "string"}, "wait_for_user": {"type": "boolean"}}, "required": ["text"]}}},
    {"type": "function", "function": {"name": "go_to", "description": "Navigate to integer block coordinates. Defaults to exact 3D radius; pass goal_mode='project_down' to project downward through clear air onto the nearest walkable surface (never tunnels through roofs/floors).", "parameters": {"type": "object", "properties": {"x": {"type": "integer"}, "y": {"type": "integer"}, "z": {"type": "integer"}, "range": {"type": "number"}, "goal_mode": {"type": "string", "enum": ["exact", "project_down"]}, "max_snap_down": {"type": "integer"}}, "required": ["x", "y", "z"]}}},
    {"type": "function", "function": {"name": "follow_player", "description": "Follow a player by name.", "parameters": {"type": "object", "properties": {"player": {"type": "string"}, "distance": {"type": "number"}}}}},
    {"type": "function", "function": {"name": "find_block", "description": "Find nearest matching block or fluid source coordinates.", "parameters": {"type": "object", "properties": {"block": {"type": "string"}, "radius": {"type": "integer"}, "limit": {"type": "integer"}}, "required": ["block"]}}},
    {"type": "function", "function": {"name": "find_entities", "description": "Find nearby mobs, players, or dropped items.", "parameters": {"type": "object", "properties": {"query": {"type": "string"}, "radius": {"type": "integer"}, "limit": {"type": "integer"}}}}},
    {"type": "function", "function": {"name": "mine_block", "description": "Mine matching blocks near you. Automatically uses vein-mining (FTB Ultimine) when installed and count >= 3.", "parameters": {"type": "object", "properties": {"block": {"type": "string"}, "count": {"type": "integer"}, "vein": {"type": "boolean"}}, "required": ["block"]}}},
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
    {"type": "function", "function": {"name": "quests", "description": "List/search, submit, or claim FTB Quests / vanilla advancements. Use search to find quests by title or reward item (e.g. 'stone_shovel' or '石锹'), and check unmet_dependencies on locked quests.", "parameters": {"type": "object", "properties": {"action": {"type": "string", "enum": ["list", "submit", "claim"]}, "filter": {"type": "string"}, "chapter": {"type": "string"}, "search": {"type": "string"}, "quest_id": {"type": "string"}, "limit": {"type": "integer"}, "task_id": {"type": "string"}, "reward_id": {"type": "string"}}, "required": ["action"]}}},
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

    def state(self, timeout: float = 4.0) -> dict[str, Any]:
        return self._req("GET", "/state", timeout=timeout)

    def frame_with_meta(self, max_edge: int = 512, *, pov: str = "auto", quality: float = 0.68) -> tuple[bytes, str]:
        base, token = self.discover()
        q = urllib.parse.urlencode({"pov": pov, "max_edge": max_edge, "quality": f"{quality:.2f}"})
        req = urllib.request.Request(f"{base}/frame?{q}", headers={"Authorization": f"Bearer {token}"})
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        with opener.open(req, timeout=3.5) as resp:
            raw = resp.read()
            src = str(resp.headers.get("X-Frame-Pov") or pov)
            return raw, src

    def frame_jpeg(self, max_edge: int = 720, *, pov: str = "auto") -> bytes:
        raw, _ = self.frame_with_meta(max_edge=max_edge, pov=pov, quality=0.75)
        return raw

    def stop(self, reason: str = "user_interrupt", *, task_id: str = "", expected_control_gen: int | None = None, timeout: float = 4.0) -> dict[str, Any]:
        payload: dict[str, Any] = {"reason": reason, "request_id": uuid.uuid4().hex[:12]}
        if task_id:
            payload["task_id"] = str(task_id)
        if expected_control_gen is not None:
            payload["expected_control_gen"] = int(expected_control_gen)
        return self._req("POST", "/stop", payload, timeout=timeout)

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

    def _cancel_submitted_task(
        self,
        task_id: str,
        gen: int,
        reason: str,
        status_label: str,
        last_snap: dict[str, Any] | None,
    ) -> dict[str, Any]:
        try:
            stop_res = self.stop(reason, task_id=str(task_id), expected_control_gen=gen, timeout=3.0)
        except Exception as exc:
            nav = last_snap.get("navigation") if isinstance(last_snap, dict) else None
            out: dict[str, Any] = {
                "ok": False,
                "status": status_label,
                "task_id": task_id,
                "cancellation_unconfirmed": True,
                "cancel_error": str(exc),
                "task": last_snap,
            }
            if nav is not None:
                out["navigation"] = nav
            return out

        t_snap = stop_res.get("task") if isinstance(stop_res, dict) and isinstance(stop_res.get("task"), dict) else last_snap
        nav = t_snap.get("navigation") if isinstance(t_snap, dict) else None
        if isinstance(t_snap, dict) and t_snap.get("status") == "completed":
            out = {"ok": True, "status": "completed", "task_id": task_id, "task": t_snap, "error": None}
            if nav is not None:
                out["navigation"] = nav
            return out
        if isinstance(t_snap, dict) and t_snap.get("status") == "failed":
            out = {"ok": False, "status": "failed", "task_id": task_id, "task": t_snap, "error": t_snap.get("error")}
            if nav is not None:
                out["navigation"] = nav
            return out
        confirmed = bool(isinstance(stop_res, dict) and (stop_res.get("cancelled") or stop_res.get("already_finished")))
        out = {
            "ok": False,
            "status": status_label,
            "task_id": task_id,
            "cancelled": confirmed,
            "task": t_snap,
            "error": (t_snap.get("error") if isinstance(t_snap, dict) and t_snap.get("error") else status_label),
        }
        if not confirmed:
            out["cancellation_unconfirmed"] = True
        if nav is not None:
            out["navigation"] = nav
        return out

    def run_tool(
        self,
        tool: str,
        args: dict[str, Any],
        wait_s: float = 25.0,
        cancel_check: Any = None,
        cancel_on_timeout: bool = True,
    ) -> dict[str, Any]:
        if cancel_check and cancel_check():
            return {"ok": False, "status": "cancelled"}
        deadline = time.monotonic() + max(0.25, float(wait_s)) if wait_s > 0 else 0.0
        state_timeout = min(4.0, max(0.05, deadline - time.monotonic())) if deadline > 0 else 4.0
        try:
            st = self.state(timeout=state_timeout)
        except TypeError:
            st = self.state()
        gen = int(st.get("controlGeneration") or 1)
        req_id = uuid.uuid4().hex[:12]
        payload = {"tool": tool, "args": args, "expected_control_gen": gen, "request_id": req_id}
        if cancel_check and cancel_check():
            return {"ok": False, "status": "cancelled"}
        if deadline > 0:
            rem_before_submit = deadline - time.monotonic()
            if rem_before_submit <= 0:
                return {"ok": False, "status": "timeout", "error": "deadline_expired_before_submit"}
            submit_timeout = min(15.0, max(0.05, rem_before_submit))
        else:
            submit_timeout = 15.0
        try:
            res = self._req("POST", "/tool", payload, timeout=submit_timeout)
        except Exception as exc:
            # Never resubmit POST /tool after a transport failure (could create a new task if the first never arrived).
            return {"ok": False, "status": "timeout", "submission_unconfirmed": True, "request_id": req_id, "error": str(exc)}
        if not isinstance(res, dict):
            return {"ok": False, "error": str(res)}
        task = res.get("task") if isinstance(res.get("task"), dict) else None
        task_id = res.get("task_id") or (task.get("task_id") if task else None)
        status = res.get("status") or (task.get("status") if task else "")
        last_snap: dict[str, Any] | None = task
        last_poll_error: str | None = None
        if task_id and status in ("queued", "running", "pending") and wait_s > 0:
            while True:
                if cancel_check and cancel_check():
                    return self._cancel_submitted_task(str(task_id), gen, "client_cancelled", "cancelled", last_snap)
                rem = deadline - time.monotonic()
                if rem <= 0:
                    break
                time.sleep(min(0.20, rem))
                rem = deadline - time.monotonic()
                if rem <= 0:
                    break
                try:
                    polled = self._req("GET", f"/task?id={urllib.parse.quote(str(task_id))}", timeout=min(5.0, max(0.05, rem)))
                    last_poll_error = None
                except Exception as exc:
                    last_poll_error = str(exc)
                    if time.monotonic() >= deadline:
                        break
                    continue
                t_obj = polled.get("task") if isinstance(polled, dict) else None
                if isinstance(t_obj, dict):
                    last_snap = t_obj
                    if t_obj.get("status") not in ("queued", "running", "pending"):
                        out: dict[str, Any] = {
                            "ok": t_obj.get("status") == "completed",
                            "status": t_obj.get("status"),
                            "task_id": task_id,
                            "task": t_obj,
                            "error": t_obj.get("error"),
                        }
                        if t_obj.get("navigation") is not None:
                            out["navigation"] = t_obj.get("navigation")
                        return out
            if cancel_on_timeout:
                res_cancel = self._cancel_submitted_task(str(task_id), gen, "client_timeout", "timeout", last_snap)
                if last_poll_error and "poll_error" not in res_cancel:
                    res_cancel["poll_error"] = last_poll_error
                return res_cancel
            out = {"ok": True, "status": "running", "background": True, "task_id": task_id, "task": last_snap}
            if last_poll_error:
                out["poll_error"] = last_poll_error
            if isinstance(last_snap, dict) and last_snap.get("navigation") is not None:
                out["navigation"] = last_snap.get("navigation")
            return out
        if isinstance(task, dict) and task.get("navigation") is not None and "navigation" not in res:
            res = dict(res)
            res["navigation"] = task.get("navigation")
        return res


def _compact_quest_result(res: dict[str, Any]) -> dict[str, Any]:
    """Return a concise, lossless summary of list_quests so 20-30 quests + chapters fit well under 3800 chars."""
    if not isinstance(res, dict) or not isinstance(res.get("quests"), list):
        return res
    out: dict[str, Any] = {"ok": res.get("ok", True), "provider": res.get("provider")}
    if isinstance(res.get("chapters"), dict):
        out["chapters"] = res["chapters"]
    if res.get("fallback_all_chapters"):
        out["fallback_all_chapters"] = True
    compact_q = []
    for q in res["quests"]:
        if not isinstance(q, dict):
            continue
        row: dict[str, Any] = {
            "id": q.get("id"),
            "title": q.get("title"),
            "chapter": q.get("chapter"),
            "status": q.get("status"),
        }
        tasks = []
        for t in (q.get("tasks") or [])[:6]:
            if isinstance(t, dict):
                tasks.append({
                    "id": t.get("id"),
                    "title": t.get("title"),
                    "done": bool(t.get("completed")),
                    "p": f"{t.get('progress', 0)}/{t.get('max', 1)}",
                })
        if tasks:
            row["tasks"] = tasks
        rewards = []
        for r in (q.get("rewards") or [])[:6]:
            if isinstance(r, dict):
                rw: dict[str, Any] = {"id": r.get("id"), "title": r.get("title")}
                if r.get("item"):
                    rw["item"] = r.get("item")
                if r.get("claimable"):
                    rw["claimable"] = True
                if r.get("claimed"):
                    rw["claimed"] = True
                rewards.append(rw)
        if rewards:
            row["rewards"] = rewards
        unmet = q.get("unmet_dependencies")
        if isinstance(unmet, list) and unmet:
            row["unmet_deps"] = [
                {
                    "id": u.get("id"),
                    "title": u.get("title"),
                    "status": u.get("status"),
                    "tasks": [{"id": ut.get("id"), "title": ut.get("title")} for ut in (u.get("tasks") or []) if isinstance(ut, dict) and not ut.get("completed")][:4],
                }
                for u in unmet[:6] if isinstance(u, dict)
            ]
        compact_q.append(row)
    out["quests"] = compact_q
    return out


QUEST_STATUS_FILTERS = {"all", "claimable", "available", "in_progress", "completed", "locked"}


def _compact_json_value(val: Any, *, max_str: int, max_list: int, max_keys: int = 24, depth: int = 0) -> Any:
    if depth >= 4:
        return str(val)[:max_str] if not isinstance(val, (int, float, bool, type(None))) else val
    if isinstance(val, str):
        return val if len(val) <= max_str else (val[: max(16, max_str - 3)] + "...")
    if isinstance(val, list):
        kept = [_compact_json_value(x, max_str=max_str, max_list=max_list, max_keys=max_keys, depth=depth + 1) for x in val[:max_list]]
        if len(val) > max_list:
            kept.append({"_truncated_items": len(val) - max_list})
        return kept
    if isinstance(val, dict):
        items = list(val.items())
        out_d: dict[str, Any] = {}
        for k, v in items[:max_keys]:
            ks = str(k)
            if len(ks) > max_str:
                ks = ks[: max(16, max_str - 3)] + "..."
            out_d[ks] = _compact_json_value(v, max_str=max_str, max_list=max_list, max_keys=max_keys, depth=depth + 1)
        if len(items) > max_keys:
            out_d["_truncated_keys"] = len(items) - max_keys
        return out_d
    return val


def _summarize_tool_result(res_obj: Any, max_chars: int = 3800) -> str:
    """Serialize tool output as valid JSON within max_chars, preserving tool payloads and navigation diagnostics."""
    raw = json.dumps(res_obj, ensure_ascii=False)
    if len(raw) <= max_chars:
        return raw
    if not isinstance(res_obj, dict):
        s = str(res_obj)
        lo, hi = 0, min(len(s), max_chars)
        best = json.dumps({"value": "", "truncated": True}, ensure_ascii=False)
        while lo <= hi:
            mid = (lo + hi) // 2
            cand = json.dumps({"value": s[:mid], "truncated": True}, ensure_ascii=False)
            if len(cand) <= max_chars:
                best = cand
                lo = mid + 1
            else:
                hi = mid - 1
        return best

    # First pass: deduplicate navigation + compact nested state on task results while preserving all tool-specific keys.
    work: dict[str, Any] = dict(res_obj)
    nav = work.get("navigation")
    task = work.get("task")
    if isinstance(task, dict):
        t_copy = dict(task)
        if nav is None and t_copy.get("navigation") is not None:
            nav = t_copy["navigation"]
            work["navigation"] = nav
        if nav is not None and "navigation" in t_copy:
            t_copy.pop("navigation", None)
        work["task"] = t_copy
    if "state" in work and isinstance(work["state"], dict) and len(work) > 1:
        st = work["state"]
        work["state"] = {
            k: st[k]
            for k in ("player", "controlMode", "pos", "health", "food", "cheatsEnabled", "activeTask")
            if k in st
        }

    # Iteratively tighten string/list/dict budgets before serialization so output is ALWAYS valid JSON with intact diagnostics.
    priority_keys = (
        "ok", "status", "task_id", "error", "cancelled", "cancellation_unconfirmed",
        "submission_unconfirmed", "cancel_error", "poll_error", "background", "navigation",
        "player", "pos", "health", "food", "controlMode", "cheatsEnabled",
    )
    for max_list, max_keys, max_str in ((24, 32, 280), (12, 20, 180), (6, 12, 120), (3, 8, 80)):
        candidate: dict[str, Any] = {}
        for k, v in work.items():
            if k == "navigation":
                candidate[k] = _compact_json_value(v, max_str=max(max_str, 200), max_list=8, max_keys=24, depth=0)
            else:
                candidate[k] = _compact_json_value(v, max_str=max_str, max_list=max_list, max_keys=max_keys, depth=0)
        encoded = json.dumps(candidate, ensure_ascii=False)
        if len(encoded) <= max_chars:
            return encoded

    # Final fallback: keep priority fields + compact non-priority payload preview as valid JSON.
    minimal: dict[str, Any] = {}
    for k in priority_keys:
        if k in work and work[k] is not None:
            minimal[k] = _compact_json_value(work[k], max_str=160, max_list=6, max_keys=16, depth=0)
    for k in ("result", "inventory", "recipes", "quests", "blocks", "entities"):
        if k in work and work[k] is not None:
            minimal[k] = _compact_json_value(work[k], max_str=80, max_list=4, max_keys=8, depth=0)
    minimal["truncated"] = True
    encoded = json.dumps(minimal, ensure_ascii=False)
    if len(encoded) <= max_chars:
        return encoded
    if isinstance(minimal.get("error"), str):
        minimal["error"] = minimal["error"][:100] + "..."
    for drop_k in ("entities", "blocks", "quests", "recipes", "inventory", "result"):
        minimal.pop(drop_k, None)
        encoded = json.dumps(minimal, ensure_ascii=False)
        if len(encoded) <= max_chars:
            return encoded
    return encoded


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
    is_openrouter = "openrouter.ai" in base_url.lower()
    headers = {
        "Authorization": f"Bearer {api_key}",
        "Content-Type": "application/json",
        "HTTP-Referer": "https://github.com/OldGlycine/MineMate",
        "X-Title": "MineMate Companion",
    }

    def _send(reasoning_cfg: dict[str, Any] | None) -> dict[str, Any]:
        payload: dict[str, Any] = {
            "model": model,
            "messages": messages,
            "tools": TOOLS,
            "tool_choice": "auto",
            "temperature": 0.2,
            "max_tokens": 768,
        }
        if is_openrouter and reasoning_cfg is not None:
            payload["reasoning"] = reasoning_cfg
        req = urllib.request.Request(
            f"{base_url}/chat/completions",
            data=json.dumps(payload, ensure_ascii=False).encode("utf-8"),
            headers=headers,
            method="POST",
        )
        with urllib.request.urlopen(req, timeout=30.0, context=_build_ssl_context()) as resp:
            return json.loads(resp.read().decode("utf-8"))

    if not is_openrouter:
        return _send(None)
    try:
        return _send({"enabled": False})
    except urllib.error.HTTPError as exc:
        if exc.code != 400:
            raise
        err_bytes = exc.read()
        err_txt = err_bytes.decode("utf-8", errors="replace").lower()
        if "reasoning" not in err_txt:
            raise urllib.error.HTTPError(exc.url, exc.code, exc.msg, exc.hdrs, io.BytesIO(err_bytes))
        try:
            return _send({"effort": "low"})
        except urllib.error.HTTPError as exc2:
            if exc2.code == 400:
                return _send(None)
            raise


DEFAULT_PROJECT_ID = "default"
DEFAULT_PROJECT_NAME = "未选择项目"
_UNSAFE_FS_RE = re.compile(r'[<>:"/\\|?*\x00-\x1f]+')
_SAFE_SLUG_RE = re.compile(r"[^A-Za-z0-9_-]+")


class ProjectMemoryStore:
    """Antigravity-style per-project memory store with timestamped files + display-name projection."""

    def __init__(self, root_dir: Path | None = None):
        self.root = (root_dir or (CONFIG_DIR / "projects_store")).expanduser().resolve()
        self.projects_root = self.root / "projects"
        self.registry_path = self.root / "projects.json"
        self._lock = threading.RLock()
        self.projects_root.mkdir(parents=True, exist_ok=True)
        self._ensure_registry()

    def _default_proj(self) -> dict[str, Any]:
        return {"id": DEFAULT_PROJECT_ID, "name": DEFAULT_PROJECT_NAME, "is_default": True, "created_at": datetime.now().strftime("%Y-%m-%d %H:%M:%S")}

    def _load_reg(self) -> dict[str, Any]:
        if self.registry_path.is_file():
            try:
                d = json.loads(self.registry_path.read_text(encoding="utf-8"))
                if isinstance(d, dict) and isinstance(d.get("projects"), list):
                    return d
            except Exception:
                pass
        return {"active_project_id": DEFAULT_PROJECT_ID, "projects": [self._default_proj()]}

    def _save_reg(self, data: dict[str, Any]) -> None:
        self.root.mkdir(parents=True, exist_ok=True)
        tmp = self.registry_path.with_suffix(".tmp")
        tmp.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")
        tmp.replace(self.registry_path)

    def _ensure_registry(self) -> dict[str, Any]:
        with self._lock:
            d = self._load_reg()
            projs = [p for p in d.get("projects", []) if isinstance(p, dict) and p.get("id")]
            if not any(p["id"] == DEFAULT_PROJECT_ID for p in projs):
                projs.insert(0, self._default_proj())
            active = str(d.get("active_project_id") or DEFAULT_PROJECT_ID)
            if not any(p["id"] == active for p in projs):
                active = DEFAULT_PROJECT_ID
            d["projects"] = projs
            d["active_project_id"] = active
            self._save_reg(d)
            self._mem_dir(active).mkdir(parents=True, exist_ok=True)
            return d

    def _safe_proj_dir(self, project_id: str) -> Path:
        pid = (project_id or DEFAULT_PROJECT_ID).strip()
        p = (self.projects_root / pid).resolve()
        p.relative_to(self.projects_root.resolve())
        return p

    def _mem_dir(self, project_id: str) -> Path:
        return self._safe_proj_dir(project_id) / "memories"

    def _names_path(self, project_id: str) -> Path:
        return self._safe_proj_dir(project_id) / "memory_names.json"

    def _load_names(self, project_id: str) -> dict[str, dict[str, Any]]:
        np = self._names_path(project_id)
        if np.is_file():
            try:
                raw = json.loads(np.read_text(encoding="utf-8"))
                if isinstance(raw, dict):
                    return {str(k): (v if isinstance(v, dict) else {"title": str(v), "source": "user"}) for k, v in raw.items()}
            except Exception:
                pass
        return {}

    def _save_names(self, project_id: str, mapping: dict[str, dict[str, Any]]) -> None:
        np = self._names_path(project_id)
        np.parent.mkdir(parents=True, exist_ok=True)
        tmp = np.with_suffix(".tmp")
        tmp.write_text(json.dumps(mapping, ensure_ascii=False, indent=2), encoding="utf-8")
        tmp.replace(np)

    def _project_name(self, project_id: str) -> str:
        reg = self._ensure_registry()
        for p in reg["projects"]:
            if p["id"] == project_id:
                return str(p.get("name") or project_id)
        return DEFAULT_PROJECT_NAME

    @staticmethod
    def _prefix(name: str) -> str:
        s = _UNSAFE_FS_RE.sub("_", (name or "").strip()).strip(". ")
        s = re.sub(r"\s+", "_", s)
        return (s or DEFAULT_PROJECT_NAME)[:40]

    @staticmethod
    def suggest_title(goal: str, fallback: str) -> str:
        s = re.sub(r"[\r\n\t]+", " ", (goal or "").strip()).strip(" \"'“”‘’。，！？,.!?")
        if not s:
            return fallback
        return s[:22] + ("…" if len(s) > 22 else "")

    def get_active_project_id(self) -> str:
        return str(self._ensure_registry()["active_project_id"])

    def create_project(self, name: str) -> dict[str, Any]:
        clean = (name or "").strip()[:48]
        if not clean:
            raise ValueError("Project name cannot be empty")
        with self._lock:
            reg = self._ensure_registry()
            existing = {p["id"] for p in reg["projects"]}
            slug = _SAFE_SLUG_RE.sub("_", clean.lower()).strip("_")[:24]
            pid = slug if (slug and slug != DEFAULT_PROJECT_ID and slug not in existing) else f"{slug or 'proj'}_{uuid.uuid4().hex[:6]}"
            entry = {"id": pid, "name": clean, "is_default": False, "created_at": datetime.now().strftime("%Y-%m-%d %H:%M:%S")}
            reg["projects"].append(entry)
            reg["active_project_id"] = pid
            self._save_reg(reg)
            self._mem_dir(pid).mkdir(parents=True, exist_ok=True)
            return entry

    def select_project(self, project_id: str) -> str:
        with self._lock:
            reg = self._ensure_registry()
            if not any(p["id"] == project_id for p in reg["projects"]):
                raise ValueError(f"Unknown project: {project_id}")
            reg["active_project_id"] = project_id
            self._save_reg(reg)
            self._mem_dir(project_id).mkdir(parents=True, exist_ok=True)
            return project_id

    def delete_project(self, project_id: str) -> None:
        if project_id == DEFAULT_PROJECT_ID:
            raise ValueError("Cannot delete default project")
        with self._lock:
            reg = self._ensure_registry()
            reg["projects"] = [p for p in reg["projects"] if p["id"] != project_id]
            if reg["active_project_id"] == project_id:
                reg["active_project_id"] = DEFAULT_PROJECT_ID
            self._save_reg(reg)
            pdir = self._safe_proj_dir(project_id)
            if pdir.exists():
                shutil.rmtree(pdir, ignore_errors=True)

    def _mem_file(self, project_id: str, memory_id: str) -> Path:
        mid = _UNSAFE_FS_RE.sub("_", (memory_id or "").strip())
        if not mid or "/" in mid or "\\" in mid or ".." in mid:
            raise ValueError(f"Invalid memory_id: {memory_id!r}")
        mdir = self._mem_dir(project_id)
        p = (mdir / f"{mid}.json").resolve()
        p.relative_to(mdir.resolve())
        return p

    def record_turn(self, project_id: str, memory_id: str | None, *, goal: str, summary: str, tools: list[str]) -> str:
        with self._lock:
            mdir = self._mem_dir(project_id)
            mdir.mkdir(parents=True, exist_ok=True)
            if not memory_id:
                prefix = self._prefix(self._project_name(project_id))
                ts = datetime.now().strftime("%Y%m%d_%H%M%S")
                cand = f"{prefix}_{ts}"
                idx = 1
                while (mdir / f"{cand}.json").exists():
                    idx += 1
                    cand = f"{prefix}_{ts}_{idx}"
                memory_id = cand
            mf = self._mem_file(project_id, memory_id)
            now_s = datetime.now().strftime("%Y-%m-%d %H:%M:%S")
            if mf.is_file():
                try:
                    doc = json.loads(mf.read_text(encoding="utf-8"))
                except Exception:
                    doc = {"id": memory_id, "created_at": now_s, "entries": []}
            else:
                doc = {"id": memory_id, "created_at": now_s, "entries": []}
            entries = doc.get("entries") if isinstance(doc.get("entries"), list) else []
            entries.append({
                "ts": now_s,
                "goal": goal[:300],
                "summary": (summary or "")[:500],
                "tools": tools[:12],
            })
            doc["entries"] = entries[-80:]
            doc["updated_at"] = now_s
            tmp = mf.with_suffix(".tmp")
            tmp.write_text(json.dumps(doc, ensure_ascii=False, indent=2), encoding="utf-8")
            tmp.replace(mf)

            names = self._load_names(project_id)
            cur = names.get(memory_id)
            if not cur or cur.get("source") != "user":
                title = self.suggest_title(goal, memory_id)
                if not cur:
                    names[memory_id] = {"title": title, "source": "auto", "updated_at": now_s}
                    self._save_names(project_id, names)
            return memory_id

    def rename_memory(self, project_id: str, memory_id: str, new_title: str) -> dict[str, Any]:
        clean = (new_title or "").strip()[:64]
        if not clean:
            raise ValueError("Title cannot be empty")
        with self._lock:
            mf = self._mem_file(project_id, memory_id)
            if not mf.is_file():
                raise FileNotFoundError(f"Memory not found: {memory_id}")
            names = self._load_names(project_id)
            names[memory_id] = {"title": clean, "source": "user", "updated_at": datetime.now().strftime("%Y-%m-%d %H:%M:%S")}
            self._save_names(project_id, names)
            return {"memory_id": memory_id, "title": clean, "source": "user"}

    def delete_memory(self, project_id: str, memory_id: str) -> None:
        with self._lock:
            mf = self._mem_file(project_id, memory_id)
            if mf.is_file():
                mf.unlink()
            names = self._load_names(project_id)
            if memory_id in names:
                names.pop(memory_id, None)
                self._save_names(project_id, names)

    def get_memory_detail(self, project_id: str, memory_id: str) -> dict[str, Any]:
        with self._lock:
            mf = self._mem_file(project_id, memory_id)
            if not mf.is_file():
                raise FileNotFoundError(f"Memory not found: {memory_id}")
            doc = json.loads(mf.read_text(encoding="utf-8"))
            names = self._load_names(project_id)
            meta = names.get(memory_id) or {}
            doc["title"] = meta.get("title") or memory_id
            doc["title_source"] = meta.get("source") or "auto"
            doc["project_id"] = project_id
            return doc

    def list_memories(self, project_id: str) -> list[dict[str, Any]]:
        with self._lock:
            mdir = self._mem_dir(project_id)
            if not mdir.is_dir():
                return []
            names = self._load_names(project_id)
            out: list[dict[str, Any]] = []
            for p in sorted(mdir.glob("*.json"), key=lambda x: x.stat().st_mtime, reverse=True):
                mid = p.stem
                try:
                    doc = json.loads(p.read_text(encoding="utf-8"))
                    entries = doc.get("entries") or []
                    last = entries[-1] if entries else {}
                    preview = str(last.get("summary") or last.get("goal") or "")[:90]
                    updated = str(doc.get("updated_at") or doc.get("created_at") or "")
                except Exception:
                    entries = []
                    preview = ""
                    updated = ""
                meta = names.get(mid) or {}
                out.append({
                    "id": mid,
                    "title": meta.get("title") or mid,
                    "title_source": meta.get("source") or "auto",
                    "entry_count": len(entries),
                    "updated_at": updated,
                    "preview": preview,
                })
            return out

    def build_prompt_context(self, project_id: str, limit_chars: int = 1600) -> str:
        """Compact per-project memory summary injected into the LLM system context."""
        with self._lock:
            mems = self.list_memories(project_id)[:6]
            if not mems:
                return ""
            lines: list[str] = []
            for m in mems:
                try:
                    detail = self.get_memory_detail(project_id, m["id"])
                    entries = detail.get("entries") or []
                    for e in reversed(entries[-3:]):
                        g = str(e.get("goal") or "").strip()
                        s = str(e.get("summary") or "").strip()
                        if g or s:
                            lines.append(f"- [{m['title']}] Q: {g[:120]} -> A: {s[:180]}")
                except Exception:
                    continue
            text = "\n".join(lines[:10])
            return text[:limit_chars]

    def overview(self, active_memory_id: str | None = None) -> dict[str, Any]:
        with self._lock:
            reg = self._ensure_registry()
            pid = str(reg["active_project_id"])
            return {
                "active_project_id": pid,
                "projects": reg["projects"],
                "active_memory_id": active_memory_id or "",
                "memories": self.list_memories(pid),
            }


class CompanionEngine:
    """Full-duplex controller with instant generation-based interruption and live SSE Minecraft chat listener."""

    def __init__(self, mf: MateForgeClient | None = None, config_path: Path = CONFIG_PATH, memory_store: ProjectMemoryStore | None = None):
        self.mf = mf or MateForgeClient()
        self.config_path = config_path
        self.memory = memory_store or ProjectMemoryStore(config_path.parent / "projects_store")
        self.lock = threading.Lock()
        self.log_path = config_path.parent / "companion_logs.json"
        self.logs: list[dict[str, Any]] = []
        self.log_error = ""
        try:
            saved = json.loads(self.log_path.read_text(encoding="utf-8"))
            if isinstance(saved, list):
                self.logs = [{k: str(row.get(k, ""))[:500] for k in ("ts", "kind", "text")}
                             for row in saved[-120:] if isinstance(row, dict)]
        except FileNotFoundError:
            pass
        except (OSError, ValueError) as exc:
            self.log_error = f"Cannot load console logs: {exc}"
        self._pending_goal = None
        self._goal_thread = None
        self._control_lock = threading.Lock()
        self._model_slots = threading.BoundedSemaphore(2)
        self.status = "idle"
        self.generation = 0
        self.busy = False
        self.current_goal = ""
        self.active_memory_id: str | None = None
        self._stop_sse = threading.Event()
        self._sse_thread: threading.Thread | None = None
        self._stop_video = threading.Event()
        self._video_thread: threading.Thread | None = None
        self.video_ring: deque[tuple[float, str, str, bytes]] = deque(maxlen=8)
        self.video_pov_source: str = ""
        self.video_last_ts: float = 0.0

    def add_log(self, kind: str, text: str) -> None:
        with self.lock:
            self.logs.append({"ts": time.strftime("%H:%M:%S"), "kind": kind, "text": text[:500]})
            if len(self.logs) > 120:
                self.logs = self.logs[-120:]
            tmp = None
            try:
                self.log_path.parent.mkdir(parents=True, exist_ok=True)
                with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", dir=self.log_path.parent,
                                                 prefix=".companion_logs-", delete=False) as f:
                    tmp = f.name
                    json.dump(self.logs, f, ensure_ascii=False)
                    f.flush()
                    os.fsync(f.fileno())
                os.replace(tmp, self.log_path)
                self.log_error = ""
            except OSError as exc:
                self.log_error = f"Cannot persist console logs: {exc}"
            finally:
                if tmp and os.path.exists(tmp):
                    try:
                        os.unlink(tmp)
                    except OSError:
                        pass

    def stop_now(self, reason: str = "user_stop", *, background: bool = False) -> None:
        with self.lock:
            self.generation += 1
            self.busy = False
            self.current_goal = ""
            self.status = "idle"
            self._pending_goal = None
            stop_gen = self.generation
            if background:
                self._pending_goal = ("", stop_gen, reason)
                if not self._goal_thread or not self._goal_thread.is_alive():
                    self._goal_thread = threading.Thread(target=self._goal_worker, daemon=True)
                    self._goal_thread.start()
        if background:
            self.add_log("stop", f"Stopped ({reason})")
            return
        try:
            with self._control_lock:
                if not self._is_cancelled(stop_gen):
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
            self.status = "queued"
            self._pending_goal = (goal, my_gen, "new_goal_interrupt")
        self.add_log("user", f"[{source}] {goal}")
        with self.lock:
            if not self._goal_thread or not self._goal_thread.is_alive():
                self._goal_thread = threading.Thread(target=self._goal_worker, daemon=True)
                self._goal_thread.start()

    def _goal_worker(self) -> None:
        # One coordinator; SSE never waits for stop/state/model HTTP requests.
        while True:
            with self.lock:
                work = self._pending_goal
                self._pending_goal = None
                if work is None:
                    self._goal_thread = None
                    return
            goal, gen, stop_reason = work
            try:
                with self._control_lock:
                    if self._is_cancelled(gen):
                        continue
                    self.mf.stop(stop_reason)
                if goal and not self._is_cancelled(gen):
                    self._run_loop(goal, gen)
            except Exception as exc:
                self.add_log("error", f"Cannot start request: {exc}")
                with self.lock:
                    if gen == self.generation:
                        self.busy = False
                        self.current_goal = ""
                        self.status = "error"

    def _set_status(self, gen: int, status: str) -> None:
        with self.lock:
            if gen == self.generation:
                self.status = status

    def _call_model(self, cfg, messages, gen, timeout_s=35.0):
        # urlopen's socket timeout is not a total deadline. Bound caller latency and
        # orphaned network workers as well, including providers that trickle bytes.
        if not self._model_slots.acquire(blocking=False):
            raise TimeoutError("Previous model requests are still closing; retry shortly")
        done = threading.Event()
        result = []
        def call():
            try:
                result.append((True, call_openai_compat(cfg, messages)))
            except Exception as exc:
                result.append((False, exc))
            finally:
                self._model_slots.release()
                done.set()
        threading.Thread(target=call, daemon=True).start()
        deadline = time.monotonic() + timeout_s
        while not done.wait(0.1):
            if self._is_cancelled(gen):
                raise InterruptedError("Request interrupted")
            if time.monotonic() >= deadline:
                raise TimeoutError("Model response deadline exceeded")
        ok, value = result[0]
        if not ok:
            raise value
        if not isinstance(value, dict) or not value.get("choices"):
            raise ValueError("Model returned no choices")
        return value

    def _is_cancelled(self, my_gen: int) -> bool:
        with self.lock:
            return my_gen != self.generation

    def start_video_stream(self) -> None:
        if self._video_thread and self._video_thread.is_alive():
            return
        self._stop_video.clear()
        self._video_thread = threading.Thread(target=self._video_loop, daemon=True)
        self._video_thread.start()

    def _video_loop(self) -> None:
        while not self._stop_video.is_set():
            cfg = load_user_config(self.config_path)
            if not cfg.get("video_stream_enabled", True):
                with self.lock:
                    self.video_ring.clear()
                self._stop_video.wait(0.5)
                continue
            try:
                fps = max(0.5, min(3.0, float(cfg.get("video_fps") or 1.0)))
            except (TypeError, ValueError):
                fps = 1.0
            interval = 1.0 / fps
            t0 = time.monotonic()
            try:
                jpg, pov_src = self.mf.frame_with_meta(max_edge=480, pov="auto", quality=0.65)
                if jpg and len(jpg) > 200:
                    now = time.monotonic()
                    with self.lock:
                        self.video_ring.append((now, time.strftime("%H:%M:%S"), pov_src, jpg))
                        self.video_pov_source = pov_src
                        self.video_last_ts = now
            except Exception:
                self._stop_video.wait(1.5)
                continue
            rem = interval - (time.monotonic() - t0)
            if rem > 0:
                self._stop_video.wait(rem)

    def get_video_clip(self, max_frames: int = 3, min_gap_s: float = 0.75) -> list[tuple[float, str, str, bytes]]:
        now = time.monotonic()
        with self.lock:
            items = [f for f in self.video_ring if (now - f[0]) <= 12.0]
        if not items:
            return []
        picked: list[tuple[float, str, str, bytes]] = [items[-1]]
        for item in reversed(items[:-1]):
            if len(picked) >= max_frames:
                break
            if (picked[-1][0] - item[0]) >= min_gap_s:
                picked.append(item)
        picked.reverse()
        return picked

    def video_status(self) -> dict[str, Any]:
        cfg = load_user_config(self.config_path)
        now = time.monotonic()
        with self.lock:
            n = len(self.video_ring)
            src = self.video_pov_source
            age_ms = int((now - self.video_last_ts) * 1000) if self.video_last_ts > 0 else -1
        return {
            "enabled": bool(cfg.get("video_stream_enabled", True)),
            "fps": float(cfg.get("video_fps") or 1.0),
            "buffered": n,
            "pov_source": src,
            "age_ms": age_ms,
        }

    @staticmethod
    def _prune_old_images(messages: list[dict[str, Any]], keep_last_image_msgs: int = 2) -> None:
        img_idxs = [i for i, m in enumerate(messages) if isinstance(m.get("content"), list)]
        for i in img_idxs[:-keep_last_image_msgs]:
            texts = [p.get("text", "") for p in messages[i]["content"] if isinstance(p, dict) and p.get("type") == "text"]
            messages[i] = {"role": messages[i]["role"], "content": " ".join(t for t in texts if t) or "[earlier video frames pruned]"}

    def _build_video_user_msg(self, header_text: str, max_frames: int = 3) -> dict[str, Any]:
        clip = self.get_video_clip(max_frames=max_frames)
        if not clip:
            return {"role": "user", "content": header_text}
        now = time.monotonic()
        parts: list[dict[str, Any]] = [{"type": "text", "text": header_text + f"\n[Live Rolling Video Stream ({clip[-1][2]}, {len(clip)} frames): oldest -> newest]"}]
        dts: list[str] = []
        for ts_m, wall, src, jpg in clip:
            dt = max(0.0, now - ts_m)
            dts.append(f"t-{dt:.1f}s")
            parts.append({"type": "text", "text": f"[Frame {wall}, t-{dt:.1f}s, pov={src}]"})
            parts.append({"type": "image_url", "image_url": {"url": f"data:image/jpeg;base64,{base64.b64encode(jpg).decode('ascii')}"}})
        self.add_log("vision", f"👁️ 视觉流输入: {len(clip)}帧 ({clip[-1][2]}, {' -> '.join(dts)})")
        return {"role": "user", "content": parts}

    def _dispatch_tool(self, name: str, args: dict[str, Any], cancel_check: Any = None) -> tuple[dict[str, Any], bytes | None]:
        if name in ("tp_to_player", "teleport_to_player", "tp"):
            if set(args) - {"player"}:
                return {"ok": False, "error": "target_player_not_found"}, None
            return self.mf.run_tool("tp_to_player", args, cancel_check=cancel_check), None
        if name == "get_state":
            return self.mf.state(), None
        if name == "say_to_user":
            txt = str(args.get("text") or "").strip()
            res = self.mf.send_chat(txt, emit_event=False)
            self.add_log("bot" if res.get("ok", True) else "error", txt if res.get("ok", True) else str(res.get("error", "Chat send failed")))
            return res, None
        if name == "look_screen":
            jpg, src = self.mf.frame_with_meta(max_edge=720, pov="auto", quality=0.78)
            return {"ok": True, "captured": True, "pov": src, "bytes": len(jpg)}, jpg
        if name == "chest_items":
            tool = "take_from_chest" if args.get("action") == "take" else "store_in_chest"
            return self.mf.run_tool(tool, {"item": args.get("item", ""), "count": args.get("count", 1)}, cancel_check=cancel_check), None
        if name == "equip_or_eat":
            return self.mf.run_tool("eat_or_equip", args, cancel_check=cancel_check), None
        if name == "quests":
            act = str(args.get("action") or "list").strip().lower()
            tname = {"list": "list_quests", "submit": "submit_quest", "claim": "claim_reward"}.get(act, "list_quests")
            qargs = {k: v for k, v in args.items() if k != "action"}
            if tname == "list_quests":
                # Promote non-enum filter strings (e.g. filter="stone_shovel") into keyword search automatically!
                raw_filter = str(qargs.get("filter") or "").strip()
                if raw_filter and raw_filter.lower() not in QUEST_STATUS_FILTERS:
                    if not str(qargs.get("search") or "").strip():
                        qargs["search"] = raw_filter
                    qargs["filter"] = "all"
                res = self.mf.run_tool(tname, qargs, cancel_check=cancel_check)
                # If a keyword search found 0 matches inside a specific chapter, fall back across ALL chapters automatically!
                if (
                    isinstance(res, dict)
                    and res.get("ok")
                    and isinstance(res.get("quests"), list)
                    and len(res["quests"]) == 0
                    and str(qargs.get("chapter") or "").strip()
                    and (str(qargs.get("search") or "").strip() or str(qargs.get("quest_id") or "").strip())
                ):
                    broad_args = {k: v for k, v in qargs.items() if k != "chapter"}
                    broad = self.mf.run_tool(tname, broad_args, cancel_check=cancel_check)
                    if isinstance(broad, dict) and broad.get("ok") and broad.get("quests"):
                        broad = dict(broad)
                        broad["fallback_all_chapters"] = True
                        res = broad
                return _compact_quest_result(res), None
            return self.mf.run_tool(tname, qargs, cancel_check=cancel_check), None
        if name == "attack":
            return self.mf.run_tool("attack_nearest", {"target": args.get("target", "")}, cancel_check=cancel_check), None
        if name == "smelt_item":
            return self.mf.run_tool(name, args, wait_s=60.0, cancel_check=cancel_check, cancel_on_timeout=False), None
        if name == "follow_player":
            has_sec = args.get("seconds") is not None
            try:
                wait_s = min(60.0, float(args.get("seconds")) + 5.0) if has_sec else 3.0
            except (TypeError, ValueError):
                wait_s = 3.0
            return self.mf.run_tool(name, args, wait_s=wait_s, cancel_check=cancel_check, cancel_on_timeout=False), None
        return self.mf.run_tool(name, args, cancel_check=cancel_check), None

    def _run_loop(self, goal: str, my_gen: int) -> None:
        try:
            self._set_status(my_gen, "working: reading state")
            self._run_turn(goal, my_gen)
        except Exception as exc:
            if not self._is_cancelled(my_gen):
                self.add_log("error", f"{type(exc).__name__}: {exc}")
        finally:
            with self.lock:
                if my_gen == self.generation:
                    self.busy = False
                    self.current_goal = ""
                    self.status = "idle"

    def _run_turn(self, goal: str, my_gen: int) -> None:
        cfg = load_user_config(self.config_path)
        max_steps = int(cfg.get("max_steps") or 40)
        try:
            st = self.mf.state()
            if not st.get("connected"):
                raise ConnectionError(st.get("error") or "No active Minecraft control target")
            compact_st = {k: st.get(k) for k in ("player", "controlMode", "cheatsEnabled", "hostPlayers", "pos", "health", "food", "inventory", "nearbyInteractables", "nearbyBlocks")}
        except Exception as exc:
            self.add_log("error", f"Cannot reach Minecraft (MateForge): {exc}")
            with self.lock:
                if my_gen == self.generation:
                    self.busy = False
            return

        pid = self.memory.get_active_project_id()
        mem_ctx = self.memory.build_prompt_context(pid)
        sys_prompt = SYSTEM_PROMPT + (f"\n\nRelevant memories from current project:\n{mem_ctx}" if mem_ctx else "")
        stream_on = bool(cfg.get("video_stream_enabled", True))
        init_text = f"Current state: {json.dumps(compact_st, ensure_ascii=False)[:2400]}\nPlayer request: {goal}"
        first_user_msg = self._build_video_user_msg(init_text, max_frames=3) if stream_on else {"role": "user", "content": init_text}
        messages: list[dict[str, Any]] = [
            {"role": "system", "content": sys_prompt},
            first_user_msg,
        ]
        ro_streak = 0
        last_ro_sig = ""
        dup_ro_count = 0
        say_only_streak = 0
        used_tools: list[str] = []
        bot_replies: list[str] = []
        last_tool_name = ""
        last_tool_reason = ""
        try:
            for step_idx in range(max_steps):
                if self._is_cancelled(my_gen):
                    return
                self._prune_old_images(messages, keep_last_image_msgs=2)
                self._set_status(my_gen, "thinking")
                try:
                    resp = self._call_model(cfg, messages, my_gen)
                except (urllib.error.HTTPError, TimeoutError) as exc:
                    has_images = any(isinstance(m.get("content"), list) for m in messages)
                    unsupported = isinstance(exc, TimeoutError) or getattr(exc, "code", 0) in (400, 404, 415, 422)
                    if self._is_cancelled(my_gen) or not (has_images and unsupported):
                        raise
                    self.add_log("sys", "Vision unavailable or timed out; retrying this turn as text only")
                    stream_on = False
                    # Copy: a timed-out network worker may still be serializing its input.
                    messages = [dict(m, content=" ".join(p.get("text", "") for p in m["content"]
                                if p.get("type") == "text")) if isinstance(m.get("content"), list)
                                else dict(m) for m in messages]
                    resp = self._call_model(cfg, messages, my_gen)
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
                    if content and (not bot_replies or content != bot_replies[-1]):
                        bot_replies.append(content)
                        self.add_log("bot", content)
                        if cfg.get("reply_in_chat", True):
                            try:
                                self.mf.send_chat(content, emit_event=False)
                            except Exception as exc:
                                self.add_log("error", f"Minecraft chat delivery failed: {exc}")
                    return

                pending_imgs: list[bytes] = []
                step_tool_names: list[str] = []
                last_say_text = ""
                explicit_wait_for_user = False
                for tc in tcalls:
                    if self._is_cancelled(my_gen):
                        return
                    fn = tc.get("function") or {}
                    tname = str(fn.get("name") or "")
                    step_tool_names.append(tname)
                    try:
                        targs = json.loads(fn.get("arguments") or "{}")
                    except Exception:
                        targs = {}
                    is_ro = tname in READ_ONLY_TOOLS or (tname == "quests" and str(targs.get("action") or "list") == "list")
                    ro_streak = ro_streak + 1 if is_ro else 0
                    cur_ro_sig = f"{tname}:{json.dumps(targs, sort_keys=True, ensure_ascii=False)}" if is_ro else ""
                    if is_ro and cur_ro_sig == last_ro_sig:
                        dup_ro_count += 1
                    else:
                        last_ro_sig = cur_ro_sig
                        dup_ro_count = 1 if is_ro else 0
                    if ro_streak >= 16:
                        res_obj: dict[str, Any] = {"ok": False, "error": "read_only_spin_limit — perform a world action or reply to the user."}
                        img_b = None
                    elif is_ro and dup_ro_count >= 3:
                        res_obj = {
                            "ok": False,
                            "error": "duplicate_read_only_query — you already ran this exact query. Use search/different parameters, take an action, or reply to the user.",
                        }
                        img_b = None
                    else:
                        used_tools.append(tname)
                        if tname == "say_to_user":
                            if targs.get("text"):
                                last_say_text = str(targs.get("text")).strip()
                                bot_replies.append(last_say_text)
                            if targs.get("wait_for_user") is True:
                                explicit_wait_for_user = True
                        self._set_status(my_gen, f"working: {tname}")
                        self.add_log("tool", f"{tname}({json.dumps(targs, ensure_ascii=False)[:140]})")
                        res_obj, img_b = self._dispatch_tool(tname, targs, cancel_check=lambda: self._is_cancelled(my_gen))
                    if img_b:
                        pending_imgs.append(img_b)
                    last_tool_name = tname
                    if isinstance(res_obj, dict):
                        nav_d = res_obj.get("navigation") if isinstance(res_obj.get("navigation"), dict) else {}
                        if nav_d.get("reason_code") and nav_d.get("reason_code") not in ("ok", "searching"):
                            last_tool_reason = f"{tname}: {nav_d.get('reason_code')}"
                        elif res_obj.get("error"):
                            last_tool_reason = f"{tname}: {str(res_obj.get('error'))[:90]}"
                        elif res_obj.get("ok") is False and res_obj.get("status"):
                            last_tool_reason = f"{tname}: {res_obj.get('status')}"
                        else:
                            last_tool_reason = f"last_tool={tname}"
                    messages.append({
                        "role": "tool",
                        "tool_call_id": str(tc.get("id") or uuid.uuid4().hex[:8]),
                        "content": _summarize_tool_result(res_obj),
                    })
                # Immediately end the turn whenever waiting for the player (saves API tokens & prevents spin loops):
                # 1) Explicit wait_for_user=true on say_to_user
                # 2) Any say_to_user-only step after step 0 (reporting results / asking / handing back control)
                # 3) Even on step 0 if say_to_user asks a direct question or repeats twice in a row
                if explicit_wait_for_user:
                    return
                if step_tool_names and all(n == "say_to_user" for n in step_tool_names):
                    say_only_streak += 1
                    asks_or_waits = any(tok in last_say_text for tok in ("?", "？", "等你", "告诉我", "要不要", "能不能"))
                    if step_idx > 0 or say_only_streak >= 2 or asks_or_waits:
                        return
                else:
                    say_only_streak = 0
                for jpg in pending_imgs:
                    b64 = base64.b64encode(jpg).decode("ascii")
                    messages.append({"role": "user", "content": [
                        {"type": "text", "text": "[Live High-Res POV Screenshot]"},
                        {"type": "image_url", "image_url": {"url": f"data:image/jpeg;base64,{b64}"}},
                    ]})
                if not pending_imgs and stream_on:
                    messages.append(self._build_video_user_msg("[Continuous Bot Video Stream Update]", max_frames=2))
            reason_detail = last_tool_reason or (f"last_tool={last_tool_name}" if last_tool_name else "unfinished multi-step task")
            sys_msg = f"Step limit reached ({max_steps} steps) — stopped: {reason_detail}"
            self.add_log("sys", sys_msg)
            if not self._is_cancelled(my_gen):
                chat_notice = f"本轮已达最大步数上限({max_steps}步)并暂停，原因：{reason_detail[:110]}。回复「继续」即可接着做。"
                bot_replies.append(chat_notice)
                self.add_log("bot", chat_notice)
                if cfg.get("reply_in_chat", True):
                    try:
                        self.mf.send_chat(chat_notice, emit_event=False)
                    except Exception as exc:
                        self.add_log("error", f"Minecraft chat delivery failed: {exc}")
        except Exception as exc:
            if not self._is_cancelled(my_gen):
                self.add_log("error", f"{type(exc).__name__}: {exc}")
        finally:
            try:
                summary = " | ".join(bot_replies[-2:]) if bot_replies else (f"Tools: {', '.join(used_tools[:6])}" if used_tools else "")
                if summary or used_tools:
                    cur_mid = self.active_memory_id if self.memory.get_active_project_id() == pid else None
                    saved_mid = self.memory.record_turn(pid, cur_mid, goal=goal, summary=summary, tools=used_tools)
                    if self.memory.get_active_project_id() == pid:
                        self.active_memory_id = saved_mid
            except Exception:
                pass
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
        last_err_log = 0.0
        was_connected = False
        while not self._stop_sse.is_set():
            try:
                base, token = self.mf.discover()
                req = urllib.request.Request(f"{base}/events", headers={"Authorization": f"Bearer {token}", "Accept": "text/event-stream"})
                with opener.open(req, timeout=15.0) as resp:
                    was_connected = True
                    last_err_log = 0.0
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
                                low = text.lower().strip("！!。. ")
                                if low in ("stop", "停", "停下", "停止"):
                                    self.stop_now("chat_stop", background=True)
                                else:
                                    self.submit_goal(text, source=f"MC:{sender}")
            except Exception as exc:
                now = time.monotonic()
                if was_connected or (now - last_err_log) >= 30.0:
                    self.add_log("sys", f"SSE disconnected ({type(exc).__name__}); reconnecting")
                    last_err_log = now
                was_connected = False
            self._stop_sse.wait(0.5)


HTML_UI = """<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>MineMate — 本地全双工 Minecraft AI 陪玩</title>
<style>
:root{--bg:#0b1120;--card:#141e34;--teal:#14b8a6;--blue:#3b82f6;--rose:#f43f5e;--text:#f8fafc;--muted:#94a3b8;--bd:#334155}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--text);font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif}
.wrap{max-width:1360px;margin:0 auto;padding:16px}
.top{display:flex;justify-content:space-between;align-items:center;padding:14px 20px;background:var(--card);border:1px solid var(--bd);border-radius:14px;margin-bottom:14px}
.badge{padding:6px 12px;border-radius:999px;font-size:13px;font-weight:700;background:#1e293b;color:var(--muted)}
.badge.ok{background:#0f766e;color:#fff}
.shell{display:grid;grid-template-columns:280px 1fr;gap:14px;align-items:start}
.sidebar{background:var(--card);border:1px solid var(--bd);border-radius:14px;padding:14px;display:flex;flex-direction:column;gap:10px}
.grid{display:grid;grid-template-columns:1.1fr 1fr;gap:14px}
.card{background:var(--card);border:1px solid var(--bd);border-radius:14px;padding:16px}
h3{margin:0 0 10px;font-size:15.5px}
label{display:block;font-size:12px;color:var(--muted);margin:8px 0 4px}
input{width:100%;padding:9px 11px;border-radius:8px;border:1px solid var(--bd);background:#0f172a;color:#fff;font-size:14px}
.row{display:flex;gap:8px;margin-top:10px;flex-wrap:wrap;align-items:center}
button{border:0;border-radius:9px;padding:8px 12px;font-weight:700;cursor:pointer;font-size:12.5px;color:#fff;background:var(--blue)}
button.teal{background:#0f766e}button.rose{background:var(--rose)}button.ghost{background:#1e293b;color:#cbd5e1}
button.sm{padding:4px 8px;font-size:11.5px;border-radius:7px}
button.mic-on{background:#e11d48;box-shadow:0 0 0 3px rgba(225,29,72,.35)}
select{padding:8px 10px;border-radius:9px;border:1px solid var(--bd);background:#0f172a;color:#fff;font-size:13px}
.mic-bar{margin-top:8px;padding:7px 10px;border-radius:8px;background:#0f172a;border:1px solid var(--bd);font-size:12.5px;color:var(--muted);min-height:32px;display:flex;align-items:center;gap:8px}
.mem-list{display:flex;flex-direction:column;gap:7px;max-height:340px;overflow-y:auto}
.mem-item{padding:9px 10px;border-radius:10px;background:#0f172a;border:1px solid var(--bd);cursor:pointer}
.mem-item.active{border-color:var(--teal);background:#0c1f2c}
.mem-title{font-size:13px;font-weight:700;color:var(--text);display:flex;justify-content:space-between;gap:6px;align-items:center}
.mem-tag{font-size:10px;padding:1px 6px;border-radius:999px;background:#1e293b;color:var(--muted);font-weight:600}
.mem-id{font-family:ui-monospace,monospace;font-size:10.5px;color:var(--muted);margin-top:2px;word-break:break-all}
.mem-prev{font-size:11.5px;color:#cbd5e1;margin-top:4px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.mem-ops{display:flex;gap:6px;margin-top:6px}
.mem-detail{background:#020617;border:1px solid var(--bd);border-radius:10px;padding:10px;font-size:12px;max-height:220px;overflow-y:auto;line-height:1.45}
.preview{width:100%;aspect-ratio:16/9;background:#020617;border-radius:10px;object-fit:cover;border:1px solid var(--bd)}
.log{height:240px;overflow-y:auto;background:#020617;border:1px solid var(--bd);border-radius:10px;padding:10px;font-family:ui-monospace,monospace;font-size:12.5px;line-height:1.5}
.l-user{color:#38bdf8}.l-bot{color:#2dd4bf}.l-tool{color:#a78bfa}.l-vision{color:#f59e0b}.l-error,.l-stop{color:#fb7185}.l-sys{color:#94a3b8}
.tip{font-size:12px;color:var(--muted);margin-top:8px;line-height:1.5}
@media(max-width:980px){.shell,.grid{grid-template-columns:1fr}}
</style></head><body><div class="wrap">
<div class="top">
  <div><strong style="font-size:19px">🤝 MineMate v0.2.5</strong> <span style="color:var(--muted);font-size:13px">零局域网 · 全双工本地 AI 陪玩</span></div>
  <div style="display:flex;align-items:center;gap:10px;flex-wrap:wrap">
    <div id="statusBadge" class="badge">等待连接 Minecraft...</div>
    <button id="shutdownBtn" class="rose sm" onclick="shutdownApp()" title="停止当前任务并安全关闭 MineMate 后台服务">⏻ 关闭服务</button>
  </div>
</div>
<div class="shell">
  <aside class="sidebar">
    <div style="display:flex;justify-content:space-between;align-items:center">
      <h3 style="margin:0">📁 Project & Memory</h3>
      <button class="ghost sm" onclick="newProject()" title="新建项目">+ 项目</button>
    </div>
    <div class="row" style="margin-top:0">
      <select id="projSelect" style="flex:1" onchange="selectProject(this.value)"></select>
      <button id="delProjBtn" class="ghost sm" onclick="deleteProject()" title="删除当前自定义项目">🗑️</button>
    </div>
    <div style="display:flex;justify-content:space-between;align-items:center;margin-top:4px">
      <span style="font-size:12px;color:var(--muted)">🧠 记忆列表（按项目隔离）</span>
      <button class="teal sm" onclick="newMemory()">+ 新记忆</button>
    </div>
    <div id="memList" class="mem-list"></div>
    <div id="memDetailBox" class="mem-detail" style="display:none"></div>
  </aside>
  <div class="grid">
  <div class="card">
    <div style="display:flex;justify-content:space-between;align-items:center;gap:8px;margin-bottom:8px;flex-wrap:wrap">
      <h3 style="margin:0">👁️ 假人实时视频流 & 一键控制</h3>
      <div style="display:flex;gap:6px;align-items:center">
        <span id="povBadge" class="mem-tag">Bot 视角</span>
        <button id="povBotBtn" class="teal sm" onclick="setPov('bot')">🤖 假人第一视角</button>
        <button id="pov1pBtn" class="ghost sm" onclick="setPov('1p')">👤 1P 视角</button>
      </div>
    </div>
    <img id="preview" class="preview" alt="MateBot Live Video Stream" />
    <div class="row">
      <button class="teal" onclick="toggleTakeover(true)">⚡ 开启 1P 接管</button>
      <button class="ghost" onclick="toggleTakeover(false)">↩️ 关闭接管 / 切回 Bot</button>
      <button class="rose" onclick="stopNow()">🛑 立刻急停 (≤50ms)</button>
      <button id="vidBtn" class="teal" onclick="toggleVideoStream()">🎥 视频流视觉: 开</button>
      <select id="vidFps" title="视频流采样帧率" onchange="updateVideoFps()">
        <option value="0.5">0.5 FPS</option>
        <option value="1" selected>1.0 FPS</option>
        <option value="2">2.0 FPS</option>
      </select>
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
      <button class="ghost" onclick="preset('https://openrouter.ai/api/v1','deepseek/deepseek-v4.1-flash-1214')">OpenRouter</button>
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
  </div>
</div></div>
<script>
const esc=s=>String(s||'').replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;');
let curProjId='default',curMemId='',viewingMemId='';
async function loadProjects(){
  try{
    const r=await fetch('/api/projects');const d=await r.json();
    curProjId=d.active_project_id||'default';curMemId=d.active_memory_id||'';
    const sel=document.getElementById('projSelect');
    sel.innerHTML=(d.projects||[]).map(p=>`<option value="${esc(p.id)}" ${p.id===curProjId?'selected':''}>${esc(p.name)}</option>`).join('');
    document.getElementById('delProjBtn').style.display=(curProjId==='default')?'none':'inline-block';
    const ml=document.getElementById('memList');
    const mems=d.memories||[];
    if(!mems.length){
      ml.innerHTML='<div style="font-size:12px;color:var(--muted);padding:8px">当前项目暂无记忆，开始对话后会自动生成。</div>';
      document.getElementById('memDetailBox').style.display='none';
      return;
    }
    ml.innerHTML=mems.map(m=>`<div class="mem-item ${m.id===curMemId?'active':''}" onclick="viewMemory('${esc(m.id)}')">
      <div class="mem-title"><span>${esc(m.title)}</span><span class="mem-tag">${m.title_source==='user'?'自定义':'auto'} · ${m.entry_count}条</span></div>
      <div class="mem-id">${esc(m.id)}</div>
      ${m.preview?`<div class="mem-prev">${esc(m.preview)}</div>`:''}
      <div class="mem-ops" onclick="event.stopPropagation()">
        <button class="ghost sm" onclick="viewMemory('${esc(m.id)}')">👁️ 查看</button>
        <button class="ghost sm" onclick="renameMemory('${esc(m.id)}','${esc(m.title).replace(/'/g,"&#39;")}')">✏️ 重命名</button>
        <button class="rose sm" onclick="deleteMemory('${esc(m.id)}')">🗑️ 删除</button>
      </div>
    </div>`).join('');
  }catch(e){}
}
async function newProject(){
  const name=prompt('输入新 Project 名称（如 GTO / 原版生存）：');if(!name||!name.trim())return;
  await fetch('/api/projects',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({name:name.trim()})});
  viewingMemId='';document.getElementById('memDetailBox').style.display='none';
  loadProjects();
}
async function selectProject(pid){
  await fetch('/api/projects/select',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({project_id:pid})});
  viewingMemId='';document.getElementById('memDetailBox').style.display='none';
  loadProjects();
}
async function deleteProject(){
  if(curProjId==='default'||!confirm('确认删除当前项目及其全部记忆？'))return;
  await fetch('/api/projects/delete',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({project_id:curProjId})});
  viewingMemId='';document.getElementById('memDetailBox').style.display='none';
  loadProjects();
}
async function newMemory(){
  await fetch('/api/memories/new',{method:'POST'});
  viewingMemId='';document.getElementById('memDetailBox').style.display='none';
  loadProjects();
}
async function viewMemory(mid){
  viewingMemId=mid;
  const r=await fetch('/api/memories/detail?project_id='+encodeURIComponent(curProjId)+'&memory_id='+encodeURIComponent(mid));
  if(!r.ok)return;
  const d=await r.json();const box=document.getElementById('memDetailBox');
  const rows=(d.entries||[]).map(e=>`<div style="margin-bottom:8px;border-bottom:1px solid #1e293b;padding-bottom:6px"><div style="color:#38bdf8">[${esc(e.ts)}] 玩家: ${esc(e.goal)}</div><div style="color:#2dd4bf">AI: ${esc(e.summary||'(工具执行)')}</div></div>`).join('');
  box.innerHTML=`<div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:6px"><strong>${esc(d.title)}</strong><button class="ghost sm" onclick="document.getElementById('memDetailBox').style.display='none'">关闭</button></div><div class="mem-id" style="margin-bottom:6px">${esc(d.id)}.json</div>${rows||'<div>暂无记录</div>'}`;
  box.style.display='block';
}
async function renameMemory(mid,oldTitle){
  const t=prompt('修改记忆显示名称（不会改底层时间戳文件名）：',oldTitle||'');if(!t||!t.trim())return;
  await fetch('/api/memories/rename',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({project_id:curProjId,memory_id:mid,title:t.trim()})});
  loadProjects();if(viewingMemId===mid)viewMemory(mid);
}
async function deleteMemory(mid){
  if(!confirm('确认删除该条记忆？'))return;
  await fetch('/api/memories/delete',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({project_id:curProjId,memory_id:mid})});
  if(viewingMemId===mid){viewingMemId='';document.getElementById('memDetailBox').style.display='none';}
  loadProjects();
}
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
let shuttingDown=false;
async function shutdownApp(){
  if(shuttingDown)return;
  if(!confirm('确定要关闭 MineMate 后台服务吗？\\n关闭后如需继续陪玩，重新打开 MineMate 即可。'))return;
  shuttingDown=true;
  clearInterval(pollTimer);clearInterval(projTimer);
  if(micOn){micOn=false;try{if(rec)rec.stop();}catch(e){}setMicUI(false,'🎙️ 麦克风已关闭');}
  const btn=document.getElementById('shutdownBtn');
  if(btn){btn.disabled=true;btn.textContent='⏻ 正在关闭...';}
  try{await fetch('/api/shutdown',{method:'POST'});}catch(e){}
  const b=document.getElementById('statusBadge');
  b.className='badge';b.textContent='⏻ 服务已安全关闭，可直接关闭此标签页';
  if(btn){btn.textContent='⏻ 已关闭';}
  const lb=document.getElementById('logBox');
  if(lb){const row=document.createElement('div');row.className='l-stop';row.textContent='[system] MineMate 后台服务已安全关闭，可直接关闭此浏览器标签页。';lb.appendChild(row);lb.scrollTop=lb.scrollHeight;}
}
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
let previewPov='bot',videoEnabled=true;
function setPov(p){
  previewPov=p;
  document.getElementById('povBotBtn').className=(p==='bot')?'teal sm':'ghost sm';
  document.getElementById('pov1pBtn').className=(p==='1p')?'teal sm':'ghost sm';
  document.getElementById('preview').src='/api/frame?pov='+p+'&t='+Date.now();
}
async function toggleVideoStream(){
  videoEnabled=!videoEnabled;
  await fetch('/api/video',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({enabled:videoEnabled,fps:parseFloat(document.getElementById('vidFps').value||'1')})});
  poll();
}
async function updateVideoFps(){
  await fetch('/api/video',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({enabled:videoEnabled,fps:parseFloat(document.getElementById('vidFps').value||'1')})});
}
let pollBusy=false;
async function poll(){
  if(pollBusy||shuttingDown)return;
  pollBusy=true;
  const ctl=new AbortController();const deadline=setTimeout(()=>ctl.abort(),5000);
  try{
    const r=await fetch('/api/status',{signal:ctl.signal});if(!r.ok)return;const d=await r.json();
    const b=document.getElementById('statusBadge');
    if(d.connected){b.className='badge ok';b.textContent=`✅ 已连接 ${d.player} (${d.mode}) | HP ${d.hp}`;}
    else{b.className='badge';b.textContent='⏳ 等待 Minecraft 进入存档...';}
    if(d.busy)b.textContent+=` | ⏳ ${d.status||'thinking / working'}`;
    if(d.log_error)b.textContent+=` | ${d.log_error}`;
    if(d.video){
      videoEnabled=!!d.video.enabled;
      const vb=document.getElementById('vidBtn');
      vb.className=videoEnabled?'teal':'ghost';
      vb.textContent=videoEnabled?`🎥 视频流视觉: 开 (${d.video.buffered}帧)`:'🎥 视频流视觉: 关';
      const pb=document.getElementById('povBadge');
      const src=d.video.pov_source||'waiting';
      const label=src==='bot_gl'?'🔴 LIVE Bot真视(GL)':(src==='bot_voxel'?'🟢 LIVE Bot体素视角':(src==='1p'?'🔵 LIVE 1P视角':src));
      pb.textContent=`${label} · ${d.video.fps}fps`;
    }
    const lb=document.getElementById('logBox');
    if(Array.isArray(d.logs)){
      const rows=d.logs.map(x=>{const row=document.createElement('div');row.className='l-'+x.kind;row.textContent=`[${x.ts}] ${x.text}`;return row;});
      lb.replaceChildren(...rows);
    }
    lb.scrollTop=lb.scrollHeight;
    if(d.connected){document.getElementById('preview').src='/api/frame?pov='+previewPov+'&t='+Date.now();}
  }catch(e){}finally{clearTimeout(deadline);pollBusy=false;}
}
loadCfg();loadProjects();const pollTimer=setInterval(poll,750);const projTimer=setInterval(loadProjects,3500);poll();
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
                self._json(200, {"connected": connected, "player": player, "mode": mode, "hp": hp, "busy": engine.busy, "status": engine.status, "log_error": engine.log_error, "video": engine.video_status(), "logs": logs})
                return
            if path == "/api/frame":
                qs = urllib.parse.parse_qs(urllib.parse.urlsplit(self.path).query)
                pov = (qs.get("pov") or ["bot"])[0]
                try:
                    jpg = b""
                    src = pov
                    if pov in ("bot", "auto"):
                        with engine.lock:
                            if engine.video_ring and (time.monotonic() - engine.video_ring[-1][0]) < 1.5:
                                _, _, src, jpg = engine.video_ring[-1]
                    if not jpg:
                        jpg, src = engine.mf.frame_with_meta(max_edge=560, pov=pov, quality=0.72)
                    self.send_response(200)
                    self.send_header("Content-Type", "image/jpeg")
                    self.send_header("X-Frame-Pov", src)
                    self.send_header("Content-Length", str(len(jpg)))
                    self.end_headers()
                    self.wfile.write(jpg)
                except Exception:
                    self.send_response(204); self.end_headers()
                return
            if path == "/api/projects":
                self._json(200, engine.memory.overview(engine.active_memory_id))
                return
            if path == "/api/memories/detail":
                qs = urllib.parse.parse_qs(urllib.parse.urlsplit(self.path).query)
                pid = (qs.get("project_id") or [engine.memory.get_active_project_id()])[0]
                mid = (qs.get("memory_id") or [""])[0]
                try:
                    detail = engine.memory.get_memory_detail(pid, mid)
                    if pid == engine.memory.get_active_project_id():
                        engine.active_memory_id = mid
                    self._json(200, detail)
                except Exception as exc:
                    self._json(404, {"error": str(exc)})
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
            if path == "/api/shutdown":
                engine.stop_now("app_shutdown", background=True)
                engine._stop_sse.set()
                engine._stop_video.set()
                engine.add_log("stop", "Service shutting down by user request")
                self._json(200, {"ok": True, "shutting_down": True})
                threading.Timer(0.15, self.server.shutdown).start()
                return
            if path == "/api/video":
                body = self._read_json()
                updates: dict[str, Any] = {}
                if "enabled" in body:
                    updates["video_stream_enabled"] = bool(body["enabled"])
                if "fps" in body:
                    try:
                        updates["video_fps"] = max(0.5, min(3.0, float(body["fps"])))
                    except Exception:
                        pass
                save_user_config(updates, engine.config_path)
                self._json(200, {"ok": True, "video": engine.video_status()})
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
            if path == "/api/projects":
                body = self._read_json()
                try:
                    proj = engine.memory.create_project(str(body.get("name") or ""))
                    engine.active_memory_id = None
                    self._json(200, {"ok": True, "project": proj})
                except Exception as exc:
                    self._json(400, {"ok": False, "error": str(exc)})
                return
            if path == "/api/projects/select":
                body = self._read_json()
                try:
                    engine.memory.select_project(str(body.get("project_id") or DEFAULT_PROJECT_ID))
                    engine.active_memory_id = None
                    self._json(200, {"ok": True})
                except Exception as exc:
                    self._json(400, {"ok": False, "error": str(exc)})
                return
            if path == "/api/projects/delete":
                body = self._read_json()
                try:
                    engine.memory.delete_project(str(body.get("project_id") or ""))
                    engine.active_memory_id = None
                    self._json(200, {"ok": True})
                except Exception as exc:
                    self._json(400, {"ok": False, "error": str(exc)})
                return
            if path == "/api/memories/new":
                engine.active_memory_id = None
                self._json(200, {"ok": True})
                return
            if path == "/api/memories/rename":
                body = self._read_json()
                try:
                    pid = str(body.get("project_id") or engine.memory.get_active_project_id())
                    res = engine.memory.rename_memory(pid, str(body.get("memory_id") or ""), str(body.get("title") or ""))
                    self._json(200, {"ok": True, **res})
                except Exception as exc:
                    self._json(400, {"ok": False, "error": str(exc)})
                return
            if path == "/api/memories/delete":
                body = self._read_json()
                try:
                    pid = str(body.get("project_id") or engine.memory.get_active_project_id())
                    mid = str(body.get("memory_id") or "")
                    engine.memory.delete_memory(pid, mid)
                    if engine.active_memory_id == mid:
                        engine.active_memory_id = None
                    self._json(200, {"ok": True})
                except Exception as exc:
                    self._json(400, {"ok": False, "error": str(exc)})
                return
            self._json(404, {"error": "not_found"})

    return ThreadingHTTPServer((host, port), Handler)


def main() -> None:
    engine = CompanionEngine()
    engine.start_sse_listener()
    engine.start_video_stream()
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
