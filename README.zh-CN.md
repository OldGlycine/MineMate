<p align="right">
  <a href="README.md">English</a> | <strong>简体中文</strong>
</p>

<p align="center">
  <img src="docs/media/minemate_logo.png" width="144" alt="MineMate Logo" />
</p>

<h1 align="center">🤝 MineMate — 基于全双工思想的本地非局域网 Minecraft AI 陪玩</h1>

<p align="center">
  🎮 一款<strong>支持实时聊天与语音打断、无需局域网与双开客机、通吃原版与各类模组整合包</strong>的本地单人 Minecraft AI 队友。
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-green.svg" alt="License: MIT" /></a>
  <a href="mateforge1201/"><img src="https://img.shields.io/badge/MC-1.20.1%20Forge%2047.4-orange.svg" alt="MC 1.20.1 Forge" /></a>
  <a href="https://github.com/OldGlycine/MineMate/releases/tag/v0.2.5"><img src="https://img.shields.io/badge/Release-v0.2.5-brightgreen.svg" alt="Release v0.2.5" /></a>
  <a href="docs/ARCHITECTURE.md"><img src="https://img.shields.io/badge/Mode-Local%20Non--LAN%201P-teal.svg" alt="Local Non-LAN 1P" /></a>
  <a href="mcp/mcp_server.mjs"><img src="https://img.shields.io/badge/Protocol-MCP%20%2B%20HTTP%2FSSE-blue.svg" alt="MCP + HTTP/SSE" /></a>
</p>

---

## 🎬 1 分钟官方演示视频（含加速版真 1P + Bot 实时聊天实录）

> 💡 **说明**：MineMate 采用纯通用服务端自省底座，适用于原版与各类 Forge 1.20.1 模组整合包；以下演示视频均以 **GregTech Odyssey (GTO)** 整合包为例。

<p align="center">
  <img src="docs/media/promo_preview_zh.webp" width="840" alt="MineMate 1 分钟官方演示" />
</p>

---

## 🚀 快速开始（免克隆仓库，3 步启动）

> ⚠️ 首次在大型整合包中使用前，建议先备份现有存档或新建测试存档。

### 第 1 步：放入 Forge Mod 文件 📦
下载 [**`mateforge-1.20.1-forge-0.2.5.jar`**](https://github.com/OldGlycine/MineMate/releases/download/v0.2.5/mateforge-1.20.1-forge-0.2.5.jar)（`SHA-256: 1c16a0a9...`），放入你的 Minecraft 1.20.1 Forge `mods/` 目录。

### 第 2 步：运行独立配套客户端 🖱️
直接从 [Releases v0.2.5](https://github.com/OldGlycine/MineMate/releases/tag/v0.2.5) 下载对应系统的独立程序（**免 `git clone`、免装 Python / Node**），启动后自动打开本地网页控制台：
- **Windows**：下载并运行 👉 [**`MineMate-Windows-x64.exe`**](https://github.com/OldGlycine/MineMate/releases/download/v0.2.5/MineMate-Windows-x64.exe)
- **macOS**：下载解压并打开 👉 [**`MineMate-macOS-arm64.zip`**](https://github.com/OldGlycine/MineMate/releases/download/v0.2.5/MineMate-macOS-arm64.zip)
- *(若本机已有 Python 3，也可单行命令行免下载启动：`curl -fsSL https://raw.githubusercontent.com/OldGlycine/MineMate/main/companion/minemate_app.py | python3`)*
- 首次在网页控制台填入 OpenRouter / OpenAI 兼容 API Key 并保存（仅本地保存在 `~/.minemate/companion_config.json`）。

### 第 3 步：进入单人存档开始对话 🎮
打开任意 **单人游戏存档**（无需开启局域网），按 `T` 打开聊天栏输入：
- **`/mate spawn MateBot`** — 在面前召唤原生 `ServerPlayer` AI 队友，可直接在游戏内聊天或控制台下达指令。
- **`/mate takeover on`** — 开启本地 1P 直接接管模式；按任意 **`WASD` 或 `Esc`** 键立即收回控制权。

---

## 💰 参考 API 消耗、快慢系统推理强度与多模型适配（`v0.2.5` 实测）

### 快慢系统推理强度说明
- **独立客户端模式（`companion/minemate_app.py`）**：
  - **快反射层（纯本地，`$0` 消耗，无推理开销）**：语音/聊天打断（`≤50ms`）、20 TPS 服务端移动/寻路预检/水中自动上浮/自动切输入法/FTB 连锁挖矿，以及 `1 fps` `bot_gl` 抓帧均 100% 本地完成。
  - **Agent 工具决策环**：在 OpenRouter 上默认发送 **`reasoning.enabled = false`**（关闭深度思考，保证 1.7–3.5s 实时响应）；遇到强制思考模型（如 `moonshotai/kimi-k2.7-code`）会**自动降级重试为 `reasoning.effort = "low"`**；遇到纯文本模型（OpenRouter 返回 `HTTP 404`）会**自动降级为纯文本工具调用**。
- **完整双系统模式（接入 `MiG-NJU/MiniSkydive`）**：
  - **快系统（System 1）**：`fast_reasoning_effort = "none"`（实时语音/聊天与短程高频动作）。
  - **慢系统（System 2 / Reflector）**：`reflect_reasoning_effort = "low"`（任务验收与多步工业规划；重度产线可按需调至 `medium` / `high`）。

### 实测参考消耗与多模型兼容性（口径：API 服务商 + 模型 + 推理强度）
以下数据基于 `v0.2.5` 完整系统提示词 + 21 个工具定义 + `512×288` `bot_gl` 实景帧实测（单步约 `2.7K` 输入 Token；常规 10 步任务与每小时活跃游玩约 120 步按实测单步折算，长对话会随上下文略增）：

| API 服务商 | 模型 | 推理强度 | 实测兼容模式 | 单步耗时 | 单步实测费用 | 约 10 步任务 | 约活跃 1 小时 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| OpenRouter | `deepseek/deepseek-v4.1-flash-1214` *（默认）* | `off` (`enabled=false`) | 视觉 + 工具 | `1.8s` | `~$0.00031` | `~$0.003` | `~$0.04/h` |
| OpenRouter | `mistralai/mistral-small-3.2-24b-instruct` | `off` (`enabled=false`) | 视觉 + 工具 | `2.6s` | `~$0.00021` | `~$0.002` | `~$0.03/h` |
| OpenRouter | `qwen/qwen3-vl-30b-a3b-instruct` | `off` (`enabled=false`) | 视觉 + 工具 | `2.9s` | `~$0.00042` | `~$0.004` | `~$0.05/h` |
| OpenRouter | `qwen/qwen3-vl-8b-instruct` | `off` (`enabled=false`) | 视觉 + 工具 | `1.9s` | `~$0.00071` | `~$0.007` | `~$0.09/h` |
| OpenRouter | `deepseek/deepseek-chat-v3-0324` | `off` (`enabled=false`) | 自动纯文本降级 (`404→text`) | `3.5s` | `~$0.00071` | `~$0.007` | `~$0.09/h` |
| OpenRouter | `z-ai/glm-4.6v` | `off` (`enabled=false`) | 视觉 + 工具 | `2.7s` | `~$0.00083` | `~$0.008` | `~$0.10/h` |
| OpenRouter | `meta-llama/llama-4-maverick` | `off` (`enabled=false`) | 视觉 + 工具 | `1.7s` | `~$0.00133` | `~$0.013` | `~$0.16/h` |
| OpenRouter | `moonshotai/kimi-k2.7-code` | `low` *（自动回退）* | 视觉 + 工具 | `7.6s` | `~$0.00206` | `~$0.021` | `~$0.25/h` |
| 本地（Ollama / vLLM） | 任意 OpenAI 兼容工具调用模型 | 模型默认 | 视觉 / 纯文本 + 工具 | 本地 | `$0` | `$0` | `$0` |

> 说明：标准 OpenAI / Anthropic / Gemini 直连接口（如 `gpt-4o-mini`、`gpt-4.1-mini`、`gemini-2.5-flash`、`claude-haiku-4.5`）同样支持；部分地区通过 OpenRouter 路由至直连美系厂商可能触发上游地区限制（`HTTP 403`），且极少数端点（如 OpenRouter 上的 `qwen/qwen2.5-vl-72b-instruct`）未开放 Tool Use。本地语音识别免费。

---

## 🧭 架构一览

```text
  全双工 AI 大脑（独立客户端 / MiG-NJU MiniSkydive / 任意 MCP 宿主）
        │
        ├── 标准 stdio MCP 适配层：mcp/mcp_server.mjs（18 个工具）
        │
        ▼  127.0.0.1:25680 纯本机回环 HTTP + SSE + Bearer 鉴权 (~/.minemate/mineflayer.json)
  MateForge 1.20.1 通用 Forge Mod (mateforge1201/, modId = "mateforge")
        ├─ 1P 本地接管 / 原生 ServerPlayer -> 无需局域网、无需 2P 客户端，兼容 Corpse/Curios/FTB
        ├─ 异步任务调度器 (TaskScheduler)  -> 立刻返回 task_id，支持自开 GUI 推进，≤ 1 tick 急停
        ├─ 服务端活体自省引擎              -> RecipeManager 机器配方 / 6 向 Capability / 原生箱盖阻挡 / FTB Quests
        └─ 实时 SSE 事件流 (/events)       -> 聊天、任务状态、受击、死亡毫秒级推送
```

---

## 🛠️ 开发者二次开发 & 源码构建指南（克隆仓库方式）

如需基于 MineMate 做二次开发、扩展工具原语、接入自定义 MCP 宿主或对接 `MiniSkydive` 完整本地流式语音大脑，可克隆本仓库：

```bash
git clone https://github.com/OldGlycine/MineMate.git
cd MineMate
```

1. **构建并测试 Forge 1.20.1 通用 Mod（需要 JDK 17）**：
   ```bash
   cd mateforge1201
   ./gradlew test build        # Windows: .\gradlew.bat test build
   # 产物路径：mateforge1201/build/libs/mateforge-1.20.1-forge-0.2.5.jar（91 / 91 Java 单测通过）
   ```
2. **本地运行与测试独立配套客户端（纯 Python 3.9+ 标准库，零外部依赖）**：
   ```bash
   python3 -m unittest companion/test_minemate_app.py -v
   python3 companion/minemate_app.py
   ```
3. **接入任意 MCP 宿主（Claude Desktop / Cursor / Codex / Skydive 等）**：
   ```bash
   cd mcp && npm install
   node mcp_server.mjs         # 自动读取 ~/.minemate/mineflayer.json，暴露 18 个标准 MCP 工具
   ```
4. **进阶：接入 `MiG-NJU/MiniSkydive` 完整本地流式语音大脑**：按下方修改清单与 [NOTICE.md](NOTICE.md) 适配后，以 `--target mineflayer` 启动即可获得本地 SenseVoice 实时语音 + 桌面悬浮气泡体验。
5. **完整 HTTP/SSE 协议与架构文档**：见 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)。

---

## ⚠️ 已知局限与展望

- **已知局限**：受限于当前大模型的实时多轮推理延迟与长程规划随机性，强慢模型在突发贴脸近战中易因反应延迟受创，而在多阶段长程开放任务中亦可能出现“达成全部目标后仍继续操作、未能及时停机”的过度执行问题。
- **未来展望**：探索延迟自适应的快慢双系统协同路由（快反射接管战斗与移动、慢推理负责复杂工业规划）以及显式目标完成自检，并逐步扩展至更多 Minecraft 版本与 Mod 加载器。

---

## 🙏 特别鸣谢 & MiniSkydive 详细修改清单（Apache-2.0 合规声明）

> ❤️ **重点致谢 [**MiG-NJU / MiniSkydive**](https://github.com/MiG-NJU/MiniSkydive)（南京大学 MIG 团队）！**
> MineMate 能够实现丝滑的**实时全双工语音对话、随时打断、流式 SenseVoice ASR 与快慢双系统调度**，核心大脑架构深度受益于南京大学 MIG 团队开源的 **MiniSkydive**（上游基线提交 `6d3d7d0`，基于 **Apache License 2.0** 协议发布）。谨向 MiniSkydive 全体作者与开源社区致以最诚挚的感谢！

严格遵循 **Apache License 2.0 第 4(b) 条** 要求，我们在保留上游全部原始版权与许可证声明的前提下，在此及 [NOTICE.md](NOTICE.md) 中**完整、逐文件公开**本地适配 `MiniSkydive` 时所做的每一处修改与新增（本仓库 `MineMate` 仅包含原创 MIT 代码，不含 MiniSkydive 源码副本）：

### 📋 本地 `MiniSkydive` 修改文件清单（共 17 个原有文件）

| 修改文件 | 具体改动内容 |
| --- | --- |
| `.gitignore` | 忽略本地 `.env.local`、录屏目录 `recordings/`、运行历史及发现文件 |
| `config.toml` | 新增 OpenAI 兼容 / OpenRouter 快慢双速模型配置项及 `device_target = "mineflayer"` 支持 |
| `src/skydive_agent/config.py` | 扩展 `AgentConfig` / `LLMConfig`（MateForge 目标、双速模型、推理档位与环境变量覆盖） |
| `src/skydive_agent/types.py` | 扩展事件与帧元数据字段以支持结构化工具链路追踪与世界纪元隔离 |
| `src/skydive_agent/llm/client.py` | 新增快慢双速路由、原生 `chat_with_tools` 函数调用、`response_model` 溯源记录、推理档位转发与畸形 JSON 容错 |
| `src/skydive_agent/actions/__init__.py` | 导出 `MineflayerExecutor`、`MineflayerEventBridge`、`MinecraftExecutor` 与 `VideoPipeWriter` |
| `src/skydive_agent/actions/executor.py` | 将 `device_target = "mineflayer"` / `"minecraft"` 路由至确定性游戏工具执行器而非桌面键鼠点击 |
| `src/skydive_agent/actions/bash_tool.py` | 允许慢规划器安全调用本地 `mf` CLI 进行游戏状态与配方探查 |
| `src/skydive_agent/agent/runtime.py` | 接入 `mineflayer` 目标初始化、原生工具循环派发、实时状态注入、严格白名单 LLM 溯源绑定与优雅停机 |
| `src/skydive_agent/agent/reflector.py` | 适配结构化游戏状态反思提示词，并透传 `response_model` 与脱敏 `usage` |
| `src/skydive_agent/api/server.py` | 新增 `MineflayerEventBridge` SSE 生命周期、`/v1/mineflayer/takeover`、`/v1/mineflayer/bubbles`、项目记忆与停机接口 |
| `src/skydive_agent/api/skydive_session.py` | 新增会话级急停、桌面气泡 WebSocket 镜像，以及 SenseVoice 语音转 1P 游戏聊天（防回声 `emit_event=false`） |
| `src/skydive_agent/api/console_ui.py` | 在 `/console` 控制台增加 1P 实时画面预览、思考与工具流、手动停止按钮、1P 接管开关、项目记忆侧栏与麦克风开关 |
| `src/skydive_agent/cli.py` | 新增 `--target mineflayer` 命令行入口参数 |
| `src/skydive_agent/context/__init__.py` | 导出项目隔离记忆与脱敏溯源工具 |
| `src/skydive_agent/context/history_store.py` | 新增运行历史落盘与严格白名单 `sanitize_usage` / `sanitize_llm_metadata` 模型溯源（零密钥泄露） |
| `tests/test_llm_dual_mode.py` | 补充双速路由与推理档位转发单元测试 |

### 🆕 本地 `MiniSkydive` 新增文件清单（共 13 个文件）

- `src/skydive_agent/agent/tool_loop.py` — 原生多模态函数调用循环（置顶目标、4.8K 截断、领域无关只读死循环熔断器、按需 `look_screen` 与白名单溯源）
- `src/skydive_agent/actions/tool_metadata.py` — 通用只读/写工具元数据分类表
- `src/skydive_agent/actions/mineflayer_executor.py` — `127.0.0.1` HTTP/SSE 客户端（含 `/frame`、`/takeover`、防回声聊天）、`!工具` 解析器、桌面气泡桥与全双工事件桥
- `src/skydive_agent/actions/desktop_bubble.py` — 非抢焦原生桌面悬浮气泡弹窗（macOS AppKit `NSPanel` + 跨平台事件监听）
- `src/skydive_agent/actions/minecraft_executor.py` & `duo_recorder.py` — 1P 预览帧读取与硬件加速 H.264 录屏管道
- `src/skydive_agent/context/project_memory.py` — 按项目隔离的记忆存储与自定义命名投影
- `mf.py`、`mc.py`、`watch_cost.py`、`record_duo.py`、`start_mateforge.sh`、`start_minecraft.{sh,bat}` — 本地 CLI、成本护栏与启动脚本
- `tests/test_mateforge_bridge.py`（67 项单测）& `tests/test_minecraft_target.py` — 全链路桥接、熔断与防泄露溯源测试

### 其他开源生态鸣谢

| 项目 | 开源协议 | 感谢他们带来的帮助 |
| --- | --- | --- |
| [**Minecraft Forge**](https://github.com/MinecraftForge/MinecraftForge) | LGPL-2.1 *(运行时依赖)* | Minecraft 1.20.1 模组加载与服务端运行环境 |
| [**Model Context Protocol (MCP)**](https://modelcontextprotocol.io/) | MIT / 开放规范 | 标准化 AI 工具调用协议（用于 `mcp/mcp_server.mjs`） |
| [**Voyager**](https://github.com/MineDojo/Voyager) · [**Mindcraft**](https://github.com/mindcraft-bots/mindcraft) · [**Mineflayer**](https://github.com/prismarinejs/mineflayer) | MIT | 启发了具身技能抽象与异步可打断高层生存原语接口设计 |
| [**Google Gson**](https://github.com/google/gson) & [**JUnit 5**](https://github.com/junit-team/junit5) | Apache-2.0 / EPL-2.0 | Java 端轻量 JSON 序列化与 74 项单元测试框架 |

---

## 📄 开源许可证 (License)

- 本仓库（`MineMate` 全部原创源码，含 `mateforge1201/`、`companion/` 与 `mcp/`）采用 [**MIT License**](LICENSE) 开源许可，允许自由使用、修改、分发及二次开发，保留版权声明即可。
- 第三方组件与 `MiG-NJU/MiniSkydive`（Apache-2.0）修改声明详见 [NOTICE.md](NOTICE.md)；使用 Minecraft 需遵守 [Minecraft EULA](https://www.minecraft.net/en/eula)。

---

## 📚 引用 (Citation)

如果 MineMate 对你的研究或项目有所帮助，欢迎使用以下 BibTeX 引用：

```bibtex
@software{minemate2026,
  author       = {OldGlycine and MineMate Contributors},
  title        = {MineMate: A Full-Duplex Local Non-LAN AI Companion for Minecraft},
  year         = {2026},
  version      = {0.2.5},
  publisher    = {GitHub},
  howpublished = {\url{https://github.com/OldGlycine/MineMate}}
}
```
