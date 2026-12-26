<p align="right">
  <a href="README.md">简体中文</a> | <strong>English</strong>
</p>

<p align="center">
  <img src="docs/media/minemate_logo.png" width="144" alt="MineMate Logo" />
</p>

<h1 align="center">🤝 MineMate — Full-Duplex Local Non-LAN AI Companion for Minecraft</h1>

<p align="center">
  🎮 Invite an AI teammate who <strong>chats & listens via streaming voice, interrupts in milliseconds, needs zero LAN or 2nd client, and plays both vanilla and modded Minecraft packs out of the box</strong>!
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-green.svg" alt="License: MIT" /></a>
  <a href="mateforge1201/"><img src="https://img.shields.io/badge/MC-1.20.1%20Forge%2047.4-orange.svg" alt="MC 1.20.1 Forge" /></a>
  <a href="https://github.com/OldGlycine/MineMate/releases/tag/v0.2.0"><img src="https://img.shields.io/badge/Release-v0.2.0%20JAR-brightgreen.svg" alt="Release v0.2.0" /></a>
  <a href="docs/ARCHITECTURE.md"><img src="https://img.shields.io/badge/Mode-Local%20Non--LAN%201P-teal.svg" alt="Local Non-LAN 1P" /></a>
  <a href="mcp/mcp_server.mjs"><img src="https://img.shields.io/badge/Protocol-MCP%20%2B%20HTTP%2FSSE-blue.svg" alt="MCP + HTTP/SSE" /></a>
</p>

---

## 🎬 1-Minute Official Promo Video (Featuring Sped-Up Live 1P + Bot Chat)

> 💡 **Modpack-Agnostic Note**: MineMate works universally across vanilla Forge 1.20.1 and modded packs via live server introspection. All demos in the video use **GregTech Odyssey (GTO)** purely as an illustrative example.

<p align="center">
  <a href="https://github.com/OldGlycine/MineMate/releases/download/v0.2.0/minemate_promo_en_60s.mp4">
    <img src="docs/media/promo_cover_en.png" width="840" alt="Watch MineMate 1-Minute Official Promo Video (English)" />
  </a>
</p>

<p align="center">
  🎥 <a href="https://github.com/OldGlycine/MineMate/releases/download/v0.2.0/minemate_promo_en_60s.mp4"><strong>Watch / Download English Promo Video (1 Min · 1280×720 H.264)</strong></a> &nbsp;|&nbsp;
  🎥 <a href="https://github.com/OldGlycine/MineMate/releases/download/v0.2.0/minemate_promo_zh_60s.mp4"><strong>中文版宣传片 (1 分钟)</strong></a> &nbsp;|&nbsp;
  📦 <a href="https://github.com/OldGlycine/MineMate/releases/download/v0.2.0/mateforge-1.20.1-forge-0.2.0.jar"><strong>Download Mod JAR (v0.2.0)</strong></a>
</p>

> Spotlights **live singleplayer 1P + MateBot chat interaction** (zero LAN, zero 2nd client: live greeting → opening the chest right beside you → placing a crafting table & two torches → waving goodbye in chat), plus sped-up **1P direct takeover, modded machine GUIs & FTB Quests** footage.

---

## 🧸 Foolproof 3-Step Setup (Zero Repo Clone, Zero Dev Config!)

> 🙅 **No `git clone`, no installing Python or Node, no compiling, no LAN servers, and no second Minecraft window!** *(Tip: back up your favorite save before trying any new mod.)*

### Step 1: Drop 1 Mod File into `mods/` 📦
1. Download the ready-made JAR: [mateforge-1.20.1-forge-0.2.0.jar](https://github.com/OldGlycine/MineMate/releases/download/v0.2.0/mateforge-1.20.1-forge-0.2.0.jar)
2. Open your Minecraft 1.20.1 Forge launcher (Prism / CurseForge / HMCL / PCL2), open the **`mods`** folder, and **drag the `.jar` inside**. Done!

### Step 2: Download the Standalone App & Double-Click 🖱️
Grab the single-file companion app from Releases (**zero repo download, zero dependencies**) — double-clicking opens a friendly local web console automatically:
- **Windows**: Download & double-click 👉 [**`MineMate-Windows-x64.exe`**](https://github.com/OldGlycine/MineMate/releases/download/v0.2.0/MineMate-Windows-x64.exe)
- **macOS**: Download, unzip & double-click 👉 [**`MineMate-macOS-arm64.zip`**](https://github.com/OldGlycine/MineMate/releases/download/v0.2.0/MineMate-macOS-arm64.zip)
- *(Or run zero-download from terminal: `curl -fsSL https://raw.githubusercontent.com/OldGlycine/MineMate/main/companion/minemate_app.py | python3`)*
- *(On first launch, paste your API key once and click Save — remembered forever! For full local streaming voice ASR, pair with MiniSkydive below.)*

### Step 3: Enter Singleplayer & Say Hi! 🎮
Open any **Singleplayer** save (no need to click *Open to LAN*), press `T` to open chat, and type either command:
- **`/mate spawn MateBot`** 👉 Spawns your real AI teammate right in front of you! Type in game chat (or in the web console) — e.g. *"grab some planks and place a crafting table here"* or *"stop and place two torches"* — and watch it reply & act live!
- **`/mate takeover on`** 👉 Lets the AI temporarily control your 1P character directly; press **any `WASD` or `Esc` key** to reclaim control instantly!

---

## ✨ Why Players Love MineMate

| Capability | What It Feels Like In-Game |
| --- | --- |
| 🪶 **Local Non-LAN + Dual Mode** | Play alongside a native `ServerPlayer` `MateBot`, or toggle `/mate takeover on` for direct 1P control (reclaim on any WASD/Esc) |
| 🎙️ **Full-Duplex Voice & Desktop Bubbles** | Talk naturally mid-action via MiniSkydive SenseVoice ASR; AI answers float in desktop bubbles without spamming chat |
| 🧭 **3D A* Navigation** | Walks, jumps, climbs, swims, and avoids lava/unsafe drops at `< 1 ms/tick` average overhead |
| ⚙️ **Live Mod Recipes & Machine GUIs** | Dynamically queries server `RecipeManager`/`RecipeType` and 6-face `ForgeCapabilities` across vanilla and modded machines |
| 📖 **Generic Quest SPI (FTB Quests)** | Zero-hardcoding reflection adapter reads chapters, dependencies, and rewards for selective claiming |
| 🛑 **≤ 50 ms Instant Stop** | Async tasks return `task_id` immediately and abort cleanly within 1 server tick on voice/chat interrupt |
| 🌍 **Strictly Universal Core** | One JAR works across vanilla Forge and heavy modpacks with zero pack-specific scripts in production |

---

## 🧭 Architecture & Developer Build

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

---

## 🛠️ Developer Guide (Clone, Build & Secondary Development)

> Regular players should use the **Zero-Clone 3-Step Setup** above. If you'd like to extend MineMate, add custom tools, build from source, or connect custom MCP / MiniSkydive brains, clone the repo below:

```bash
git clone https://github.com/OldGlycine/MineMate.git
cd MineMate
```

1. **Build & Test the Forge 1.20.1 Universal Mod (JDK 17 required)**:
   ```bash
   cd mateforge1201
   ./gradlew test build        # Windows: .\gradlew.bat test build
   # Output: mateforge1201/build/libs/mateforge-1.20.1-forge-0.2.0.jar (74 / 74 Java unit tests PASS)
   ```
2. **Run & Test the Zero-Dependency Standalone Companion (Python 3.9+ stdlib only)**:
   ```bash
   python3 -m unittest companion/test_minemate_app.py -v
   python3 companion/minemate_app.py
   ```
3. **Connect Any MCP Host (Claude Desktop / Cursor / Codex / Skydive, etc.)**:
   ```bash
   cd mcp && npm install
   node mcp_server.mjs         # Auto-reads ~/.minemate/mineflayer.json & exposes 18 MCP tools
   ```
4. **Advanced: Pair with `MiG-NJU/MiniSkydive` Full-Duplex Voice Brain**: Launch MiniSkydive with `--target mineflayer` for local SenseVoice streaming ASR + floating desktop bubbles (all modifications itemized below & in [NOTICE.md](NOTICE.md)).
5. **Full HTTP/SSE & Protocol Docs**: See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

---

## ⚠️ Known Limitations & Outlook

- **Known Limitations**: Real-time multi-turn LLM latency and single-rollout planning variance remain inherent bottlenecks—slower frontier models can lose reaction speed in sudden close-quarters combat (e.g., while looting a chest), and long-horizon open tasks can suffer from over-execution (continuing extra work after all goals are already satisfied instead of stopping).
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

---

## 📄 License

- This repository (`MineMate`: `mateforge1201/`, `companion/`, and `mcp/`) is open-sourced under the [**MIT License**](LICENSE). You are welcome to use, modify, redistribute, and build upon it with copyright notice preserved.
- Third-party licenses and Apache-2.0 Section 4(b) modification disclosures for `MiG-NJU/MiniSkydive` are detailed in [NOTICE.md](NOTICE.md). Use of Minecraft is subject to the [Minecraft EULA](https://www.minecraft.net/en/eula).

<p align="center">
  ⭐ If MineMate makes your modded singleplayer world feel less lonely, consider giving it a Star!
</p>
