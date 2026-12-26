# Third-Party Licenses & Modification Notice (Apache-2.0 Compliance)

MineMate (`mateforge1201/` and `mcp/`) is original code licensed under the [MIT License](LICENSE).

## Modifications to MiG-NJU/MiniSkydive (Apache License 2.0)

In our companion runtime integration with [**MiG-NJU/MiniSkydive**](https://github.com/MiG-NJU/MiniSkydive) (upstream commit `6d3d7d0`, licensed under the **Apache License, Version 2.0**), we made local modifications to connect MiniSkydive natively to MineMate / MateForge without restricting MiniSkydive's full-duplex dual-system brain or persistent memory.

In compliance with **Apache License 2.0, Section 4(b)** (*"You must cause any modified files to carry prominent notices stating that You changed the files"*), all original copyright and Apache-2.0 license notices in `MiniSkydive` are retained verbatim, and the exact set of modified and newly added files in our local `MiniSkydive` fork is disclosed below.

### Modified Files in `MiniSkydive` (17 tracked files)

| File | Summary of Changes |
| --- | --- |
| `.gitignore` | Ignore local `.env.local`, recordings, and runtime discovery files |
| `config.toml` | Added OpenAI-compatible / OpenRouter dual-speed (`fast` / `slow`) model configuration keys and `device_target = "mineflayer"` support |
| `src/skydive_agent/config.py` | Extended `AgentConfig` / `LLMConfig` with Minecraft/MateForge target options, dual-speed fast/slow endpoints, reasoning effort controls, and token-window settings |
| `src/skydive_agent/types.py` | Extended event/frame metadata types for structured tool-loop tracing and live capture epochs |
| `src/skydive_agent/llm/client.py` | Added dual-speed (`fast` action / `slow` reflection) OpenAI-compatible Responses & Chat Completions routing, native `chat_with_tools`, `response_model` provenance tracking, reasoning-effort forwarding, and malformed-JSON recovery |
| `src/skydive_agent/actions/__init__.py` | Exported `MineflayerExecutor`, `MineflayerEventBridge`, `MinecraftExecutor`, and `VideoPipeWriter` |
| `src/skydive_agent/actions/executor.py` | Routed `device_target = "mineflayer"` (and `"minecraft"`) to deterministic tool execution instead of OS desktop mouse/keyboard clicks |
| `src/skydive_agent/actions/bash_tool.py` | Allowed safe local CLI invocation (`mf ...`) from the slow planner for live state/recipe/task inspection |
| `src/skydive_agent/agent/runtime.py` | Wired `mineflayer` target initialization, native tool-loop dispatch, live state injection, console tracing hooks, strict allowlist LLM provenance attachment, and clean shutdown task cancellation |
| `src/skydive_agent/agent/reflector.py` | Adapted slow-system reflection prompts to consume structured game state (`inventory`, `craftableNow`, `nearbyBlocks`, `activeTask`) and preserve `response_model` + sanitized usage |
| `src/skydive_agent/api/server.py` | Added `MineflayerEventBridge` SSE lifecycle management, device-target switching, `/v1/mineflayer/takeover`, `/v1/mineflayer/bubbles`, `/v1/asr/prewarm`, project-memory endpoints, and clean stop/shutdown endpoints |
| `src/skydive_agent/api/skydive_session.py` | Added session-level stop/abort hooks, desktop bubble WS mirroring, and SenseVoice ASR → 1P in-game chat sync (`emit_event=false` anti-echo) |
| `src/skydive_agent/api/console_ui.py` | Enhanced `/console` web UI with live 1P OpenGL preview, real-time reasoning/tool trace feed, manual Stop button, 1P Takeover toggle, project memory sidebar, and Mic ASR→1P chat switch |
| `src/skydive_agent/cli.py` | Added `--target mineflayer` CLI entrypoint flag |
| `src/skydive_agent/context/__init__.py` | Exported project-isolated memory & provenance helpers |
| `src/skydive_agent/context/history_store.py` | Added clean run-history persistence, strict allowlist `sanitize_usage` / `sanitize_llm_metadata` provenance logging (`meta.json` & `events.jsonl`), and local memory export compatibility |
| `tests/test_llm_dual_mode.py` | Added unit tests covering dual-speed fast/slow LLM routing and reasoning parameters |

### Newly Added Files in `MiniSkydive` (our additions)

- `src/skydive_agent/agent/tool_loop.py` — Multimodal native JSON function-calling loop with pinned active goal, 4,800-char tool output cap, domain-agnostic read-only spin circuit breaker, on-demand `look_screen`, and allowlisted model/usage provenance
- `src/skydive_agent/actions/tool_metadata.py` — Universal tool metadata & read-only classification registry
- `src/skydive_agent/context/project_memory.py` — Per-project isolated memory storage & custom naming projection
- `src/skydive_agent/actions/desktop_bubble.py` — Native non-focus-stealing desktop floating speech bubble overlay (macOS AppKit `NSPanel nonactivatingPanel` + cross-platform listener) so bot replies/questions appear on screen without cluttering Minecraft chat
- `src/skydive_agent/actions/mineflayer_executor.py` — Loopback HTTP/SSE client (`MineflayerClient` incl. `GET /frame`, `POST /takeover`, anti-echo `send_chat`), fast-path `!tool` parser (`!menu`/`!mtransfer`/`!mclose`/`!quests`/`!claim`/`!submit`/`!takeover`), Desktop Bubble routing, `MineflayerExecutor`, and full-duplex `MineflayerEventBridge`
- `src/skydive_agent/actions/minecraft_executor.py` — Loopback preview frame reader & console event tracer
- `src/skydive_agent/actions/duo_recorder.py` — Hardware-accelerated `VideoPipeWriter` (macOS VideoToolbox H.264 / ffmpeg pipe)
- `mf.py`, `mc.py`, `watch_cost.py`, `record_duo.py`, `start_mateforge.sh`, `start_minecraft.sh`, `start_minecraft.bat` — CLI helpers, OpenRouter cost guard, and launch scripts
- `tests/test_mateforge_bridge.py`, `tests/test_minecraft_target.py` — Unit tests (67 tests in `test_mateforge_bridge.py`) covering MateForge HTTP/SSE bridging, spin breaker, strict allowlist provenance, idempotent `request_id` retries, and recorder pipelines

---

## Other Upstream Projects & Licenses

| Project | License | Role |
| --- | --- | --- |
| [Minecraft Forge (1.20.1 / 47.4.x)](https://github.com/MinecraftForge/MinecraftForge) | LGPL-2.1 (runtime dependency, no Forge source copied) | Minecraft 1.20.1 mod loader & server runtime |
| [Model Context Protocol (MCP) TypeScript SDK](https://github.com/modelcontextprotocol/typescript-sdk) | MIT | Used by `mcp/mcp_server.mjs` for standard stdio MCP tool exposure |
| [Google Gson](https://github.com/google/gson) | Apache-2.0 | JSON serialization in Java (provided by Minecraft/Forge runtime) |
| [JUnit 5](https://github.com/junit-team/junit5) | EPL-2.0 | Unit testing framework for `mateforge1201/` |
| [Mindcraft](https://github.com/mindcraft-bots/mindcraft) & [Mineflayer](https://github.com/prismarinejs/mineflayer) | MIT | Architectural inspiration for deterministic high-level async survival primitives (`mineflayer-mcp-v1`) |

Minecraft is a trademark of Mojang Synergies AB. Use of Minecraft is subject to the [Minecraft EULA](https://www.minecraft.net/en/eula).
