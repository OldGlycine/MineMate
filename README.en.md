<p align="right">
  <a href="README.md">简体中文</a> | <strong>English</strong>
</p>

<p align="center">
  <img src="docs/media/minemate_logo.png" width="144" alt="MineMate Logo" />
</p>

<h1 align="center">🤝 MineMate — Full-Duplex Local Non-LAN AI Companion for Minecraft</h1>

<p align="center">
  🎮 Invite an AI teammate who <strong>listens via streaming voice, interrupts in milliseconds, needs zero LAN or 2nd client, and plays 168+ modded Forge worlds out of the box</strong>!
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-green.svg" alt="License: MIT" /></a>
  <a href="mateforge1201/"><img src="https://img.shields.io/badge/MC-1.20.1%20Forge%2047.4-orange.svg" alt="MC 1.20.1 Forge" /></a>
  <a href="https://github.com/OldGlycine/MineMate/releases/tag/v0.2.0"><img src="https://img.shields.io/badge/Release-v0.2.0%20JAR-brightgreen.svg" alt="Release v0.2.0" /></a>
  <a href="docs/ARCHITECTURE.md"><img src="https://img.shields.io/badge/Mode-Local%20Non--LAN%201P-teal.svg" alt="Local Non-LAN 1P" /></a>
  <a href="mcp/mcp_server.mjs"><img src="https://img.shields.io/badge/Protocol-MCP%20%2B%20HTTP%2FSSE-blue.svg" alt="MCP + HTTP/SSE" /></a>
</p>

---

## 🎬 1-Minute Promo Videos & Live 1P Showcase

- 🎥 **English 1-Min Promo Video (1280×720 H.264 + Narration & Synth Bed)**: [Download / Watch `minemate_promo_en_60s.mp4`](https://github.com/OldGlycine/MineMate/releases/download/v0.2.0/minemate_promo_en_60s.mp4)
- 🎥 **中文版 1 分钟官方宣传片（1280×720 H.264 + 中文配音与配乐）**：[下载 / 观看 `minemate_promo_zh_60s.mp4`](https://github.com/OldGlycine/MineMate/releases/download/v0.2.0/minemate_promo_zh_60s.mp4)
- 📦 **Official Ready-to-Drop Forge JAR (`v0.2.0`)**: [Download `mateforge-1.20.1-forge-0.2.0.jar`](https://github.com/OldGlycine/MineMate/releases/download/v0.2.0/mateforge-1.20.1-forge-0.2.0.jar) (`SHA-256: d898a66c01c9eb377397c2cd41a50f1e36bef2f21fb8cbb598a0511a47476413`)

### 🎛️ Direct 1P Local Takeover Showcase (GregTech Odyssey 0.5.6-beta · 168 Mods · Zero LAN · Zero 2P Client)

Drop **a single `mateforge-1.20.1-forge-0.2.0.jar`** into your singleplayer `mods/` folder — no LAN server, no second Minecraft window — and launch full-duplex companion play via `/mate takeover on` or `/mate spawn MateBot`:

![MineMate Case 2 Direct 1P Takeover Showcase GIF](docs/media/case2_demo.gif)

> **Full-Duplex 1P Highlights**:
> 1. **🎮 Direct Local 1P Takeover**: `POST /takeover` drives your live singleplayer entity natively inside the Forge JVM; press any WASD or Esc key to reclaim control instantaneously.
> 2. **🎙 Streaming Voice ASR → 1P Chat + 💬 Non-Focus Desktop Bubbles**: Powered by [**MiniSkydive**](https://github.com/MiG-NJU/MiniSkydive)'s local `SenseVoice-Small int8` streaming ASR, spoken commands sync cleanly into in-game chat while AI replies float in non-intrusive desktop speech bubbles.
> 3. **🔍 6-Face `ForgeCapabilities` + Live Modded GUIs**: Generic `inspect_block` and `menu_transfer` operate GTCEu boilers, alloy smelters, forge hammers, and custom `ModularUI` screens natively (automatically avoiding phantom slots).
> 4. **📖 Generic FTB Quests SPI + Live Server Recipes**: Dynamically indexes thousands of modded crafting/machine recipes and quest chapters with **zero modpack-specific hardcoding in production paths**.

<details>
<summary>🖼️ Expand Standalone MateBot Showcase GIF & High-Resolution Keyframes</summary>

![MineMate Real 1P GTO 168-Mod Full-Duplex Showcase GIF](docs/media/showcase_demo.gif)
![MineMate Case 2 4-Stage Real In-Game Keyframe Collage](docs/media/case2_overview.png)

</details>

---

**No second game window, no LAN setup, and zero hardcoded modpack hacks!**

MineMate pairs a **Universal In-JVM Body** with a **Pluggable Full-Duplex Brain**:
- 🧱 **MineMate / MateForge (Universal Body)**: Lives inside your local Forge 1.20.1 JVM, exposing deterministic, ≤ 1 tick interruptible primitives (3D A* pathfinding, native mining, live `RecipeManager` / `RecipeType` machine discovery, 6-face `ForgeCapabilities`, NBT-safe menus, real armor/shield slots, FTB Quests SPI, and real-time SSE events) — **zero modpack hardcoding in production**.
- 🧠 **MiniSkydive / Any MCP Host (Full-Duplex Brain)**: Handles streaming voice, on-demand 1P vision, instant interrupts, and high-level planning over loopback `127.0.0.1` HTTP/SSE or standard MCP (18 tools).

---

## ✨ Key Capabilities

| Capability | What It Feels Like In-Game |
| --- | --- |
| 🪶 **Local Non-LAN + Dual Mode** | Play alongside a native `ServerPlayer` `MateBot`, or toggle `/mate takeover on` for direct 1P control (reclaim on any WASD/Esc) |
| 🎙️ **Full-Duplex Voice & Desktop Bubbles** | Talk naturally mid-action via MiniSkydive SenseVoice ASR; AI answers appear in floating desktop bubbles without spamming chat |
| 🧭 **3D A* Navigation** | Walks, jumps, climbs, swims, and avoids lava/unsafe drops at `< 1 ms/tick` average overhead |
| ⚙️ **Live Mod Recipes & Machine GUIs** | Dynamically queries server `RecipeManager`/`RecipeType` and 6-face `ForgeCapabilities` across vanilla and 168+ modded machines |
| 📖 **Generic Quest SPI (FTB Quests)** | Zero-hardcoding reflection adapter reads chapters, dependencies, and rewards for selective claiming |
| 🛑 **≤ 50 ms Instant Stop** | Async tasks return `task_id` immediately and abort cleanly within 1 server tick on voice interrupt or `POST /stop` |
| 🌍 **Strictly Universal Core** | One JAR works across vanilla Forge and heavy industrial modpacks without pack-specific scripts |

---

## 🧭 Architecture Overview

```text
  Full-Duplex AI Brain (MiG-NJU/MiniSkydive / Claude / Codex / Any MCP Host)
        │
        ├── Standard stdio MCP adapter: mcp/mcp_server.mjs (18 tools)
        │
        ▼  Loopback 127.0.0.1:25680 HTTP + SSE + Bearer Auth (~/.minemate/mineflayer.json)
  MateForge 1.20.1 Universal Forge Mod (mateforge1201/, modId = "mateforge")
        ├─ Local 1P Takeover / Native ServerPlayer -> Zero LAN, zero 2nd client, Corpse/Curios/FTB friendly
        ├─ Async TaskScheduler                     -> Immediate task_id, self-GUI tickable tasks, ≤ 1 tick stop
        ├─ Live Server Introspection               -> RecipeManager machine recipes / Capabilities / Chest lid check / Quests
        └─ Real-Time SSE Event Stream (/events)    -> Instant chat, task lifecycle, damage & death push
```

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for the full HTTP/SSE/MCP protocol specification.

---

## 🚀 Quick Start (3 Minutes)

> ⚠️ **Back up first!** Always test on a fresh save or back up your world before adding mods to a large modpack.

### Step 1: Download the Release JAR or Build from Source (MC 1.20.1 · Forge 47.4.x)

- **Direct Download**: Grab `mateforge-1.20.1-forge-0.2.0.jar` from [Releases v0.2.0](https://github.com/OldGlycine/MineMate/releases/tag/v0.2.0) and drop it into your singleplayer `mods/` directory.
- **Build from Source** (JDK 17 required):
  ```bash
  cd mateforge1201
  ./gradlew test build        # Windows: .\gradlew.bat test build
  ```

### Step 2: Enable Companion Play in Singleplayer

Open any local singleplayer save and run in chat (no LAN required):

```text
/mate takeover on     # Direct local 1P takeover (press WASD/Esc anytime to reclaim)
/mate spawn MateBot   # Or spawn a standalone native companion entity
```

### Step 3: Connect Your Full-Duplex AI Brain

- 🪂 **MiniSkydive (Recommended — Full-Duplex Voice + Vision)**: Launch with `--target mineflayer`.
- 🔌 **Any MCP Host (Claude / Codex / Skydive, etc.)**:
  ```bash
  cd mcp && npm install
  node mcp_server.mjs
  ```

---

## 🧪 Verification Summary

- ☕ **Java Unit Tests**: `mateforge1201` (`./gradlew test build`) — **74 / 74 PASS**
- 🐍 **Python Bridge, Spin-Breaker & Provenance Tests**: `tests/test_mateforge_bridge.py` — **67 / 67 PASS**
- 🌍 **Live 168-Mod Forge Validation**: End-to-end local 1P gameplay verified on *GregTech Odyssey 0.5.6-beta* with zero modpack scripts—covering remote river hydration & safe steam-boiler bronze smelting, midnight 4-mob defense & outdoor torch lighting, wild gravel live-recipe flint axe + selective FTB Quests claiming, and two-stage GregTech steam automation.

---

## ⚠️ Known Limitations & Outlook

- **Known Limitations**: Real-time multi-turn LLM latency and single-rollout planning variance remain inherent bottlenecks—slower frontier models can lose reaction time in sudden close-quarters combat (e.g., while looting a chest), and long-horizon open tasks can suffer from over-execution (continuing extra work after all goals are already satisfied instead of stopping).
- **Outlook**: Latency-adaptive System-1/System-2 routing (sub-second reflexes for combat/movement paired with deliberate planning for multi-stage machines), explicit goal-completion self-verification, and broader Minecraft/modloader support.

---

## 🙏 Special Acknowledgements & MiniSkydive Modification Log (Apache-2.0 Compliance)

> ❤️ **Deepest Gratitude to [**MiG-NJU / MiniSkydive**](https://github.com/MiG-NJU/MiniSkydive) (Nanjing University MIG Team)!**
> MineMate's real-time **full-duplex voice interaction, mid-action interrupts, local streaming SenseVoice ASR, and fast/slow dual-system brain** are built directly upon **MiniSkydive** (upstream commit `6d3d7d0`, licensed under **Apache License 2.0**). We are genuinely grateful to the entire MiniSkydive team for open-sourcing such a clean, responsive real-time agent architecture.

In strict compliance with **Apache License 2.0, Section 4(b)**, all original copyright and Apache-2.0 headers are preserved verbatim, and every single modified and newly added file in our local `MiniSkydive` integration is explicitly itemized below and in [NOTICE.md](NOTICE.md) (this `MineMate` repository itself contains only original MIT code and does not redistribute MiniSkydive source files):

### 📋 Modified Files in Local `MiniSkydive` (17 Tracked Files)

| Modified File | Summary of Changes |
| --- | --- |
| `.gitignore` | Ignore local `.env.local`, `recordings/`, run histories, and loopback discovery files |
| `config.toml` | Added OpenAI-compatible / OpenRouter dual-speed (`fast` / `slow`) model keys and `device_target = "mineflayer"` support |
| `src/skydive_agent/config.py` | Extended `AgentConfig` / `LLMConfig` with MateForge target options, dual-speed models, reasoning effort, and env overrides |
| `src/skydive_agent/types.py` | Extended event/frame metadata types for structured tool-loop tracing and live capture epochs |
| `src/skydive_agent/llm/client.py` | Added dual-speed routing, native `chat_with_tools`, `response_model` provenance tracking, reasoning-effort forwarding, and malformed-JSON recovery |
| `src/skydive_agent/actions/__init__.py` | Exported `MineflayerExecutor`, `MineflayerEventBridge`, `MinecraftExecutor`, and `VideoPipeWriter` |
| `src/skydive_agent/actions/executor.py` | Routed `device_target = "mineflayer"` / `"minecraft"` to deterministic game tool execution instead of OS mouse/keyboard clicks |
| `src/skydive_agent/actions/bash_tool.py` | Allowed safe local `mf` CLI invocation for live state and recipe inspection |
| `src/skydive_agent/agent/runtime.py` | Wired `mineflayer` target init, native tool-loop dispatch, live state injection, strict allowlist LLM provenance, and clean shutdown |
| `src/skydive_agent/agent/reflector.py` | Adapted reflection prompts to structured game state and preserved `response_model` + sanitized usage |
| `src/skydive_agent/api/server.py` | Added `MineflayerEventBridge` SSE lifecycle, `/v1/mineflayer/takeover`, `/v1/mineflayer/bubbles`, project memory, and stop endpoints |
| `src/skydive_agent/api/skydive_session.py` | Added session-level stop hooks, desktop bubble WS mirroring, and SenseVoice ASR → 1P in-game chat sync (`emit_event=false` anti-echo) |
| `src/skydive_agent/api/console_ui.py` | Enhanced `/console` UI with live 1P preview, reasoning/tool feed, manual Stop button, 1P Takeover toggle, project memory sidebar, and Mic toggle |
| `src/skydive_agent/cli.py` | Added `--target mineflayer` CLI entrypoint flag |
| `src/skydive_agent/context/__init__.py` | Exported project-isolated memory & provenance helpers |
| `src/skydive_agent/context/history_store.py` | Added run-history persistence and strict allowlist `sanitize_usage` / `sanitize_llm_metadata` provenance logging (zero secret leakage) |
| `tests/test_llm_dual_mode.py` | Added unit tests covering dual-speed routing and reasoning parameters |

### 🆕 Newly Added Files in Local `MiniSkydive` (13 Files)

- `src/skydive_agent/agent/tool_loop.py` — Multimodal native JSON function-calling loop (pinned goal, 4.8K cap, domain-agnostic read-only spin circuit breaker, on-demand `look_screen`, and allowlisted model/usage provenance)
- `src/skydive_agent/actions/tool_metadata.py` — Universal read-only/write tool classification registry
- `src/skydive_agent/actions/mineflayer_executor.py` — Loopback HTTP/SSE client (`/frame`, `/takeover`, anti-echo chat), `!tool` parser, desktop bubble routing, and full-duplex event bridge
- `src/skydive_agent/actions/desktop_bubble.py` — Non-focus-stealing floating desktop speech bubble overlay (macOS AppKit `NSPanel` + cross-platform listener)
- `src/skydive_agent/actions/minecraft_executor.py` & `duo_recorder.py` — 1P preview frame reader & hardware-accelerated H.264 recorder pipe
- `src/skydive_agent/context/project_memory.py` — Per-project isolated memory storage & custom naming projection
- `mf.py`, `mc.py`, `watch_cost.py`, `record_duo.py`, `start_mateforge.sh`, `start_minecraft.{sh,bat}` — CLI helpers, cost guard, and launch scripts
- `tests/test_mateforge_bridge.py` (67 unit tests) & `tests/test_minecraft_target.py` — Full bridge, spin-breaker, and allowlist provenance test suite

### Additional Open-Source Credits

| Project | License | How It Helped |
| --- | --- | --- |
| [**Minecraft Forge**](https://github.com/MinecraftForge/MinecraftForge) | LGPL-2.1 *(runtime dependency)* | Minecraft 1.20.1 mod loader & server runtime |
| [**Model Context Protocol (MCP)**](https://modelcontextprotocol.io/) | MIT / Open Spec | Standardized tool protocol powering `mcp/mcp_server.mjs` |
| [**Voyager**](https://github.com/MineDojo/Voyager) · [**Mindcraft**](https://github.com/mindcraft-bots/mindcraft) · [**Mineflayer**](https://github.com/prismarinejs/mineflayer) | MIT | Architectural inspiration for embodied skill abstractions & async-interruptible survival primitives |
| [**Google Gson**](https://github.com/google/gson) & [**JUnit 5**](https://github.com/junit-team/junit5) | Apache-2.0 / EPL-2.0 | Lightweight Java JSON serialization & 74-test JUnit suite |

> ⚖️ **Compliance Note**: MineMate is open-sourced under the [MIT License](LICENSE) without copying any GPL/LGPL mod source code. Use of Minecraft requires complying with the [Minecraft EULA](https://www.minecraft.net/en/eula).

<p align="center">
  ⭐ If MineMate makes your modded singleplayer world feel less lonely, consider giving it a Star!
</p>
