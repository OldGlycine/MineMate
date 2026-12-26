<p align="right">
  <strong>简体中文</strong> | <a href="README.en.md">English</a>
</p>

<p align="center">
  <img src="docs/media/minemate_logo.png" width="144" alt="MineMate Logo" />
</p>

<h1 align="center">🤝 MineMate — 基于全双工思想的本地非局域网 Minecraft AI 陪玩</h1>

<p align="center">
  🎮 把一个<strong>会聊天、能随时语音打断、无需局域网与双开客机、通吃原版与各类模组整合包</strong>的 AI 队友，直接请进你的本地单人世界！
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-green.svg" alt="License: MIT" /></a>
  <a href="mateforge1201/"><img src="https://img.shields.io/badge/MC-1.20.1%20Forge%2047.4-orange.svg" alt="MC 1.20.1 Forge" /></a>
  <a href="https://github.com/OldGlycine/MineMate/releases/tag/v0.2.0"><img src="https://img.shields.io/badge/Release-v0.2.0%20JAR-brightgreen.svg" alt="Release v0.2.0" /></a>
  <a href="docs/ARCHITECTURE.md"><img src="https://img.shields.io/badge/Mode-Local%20Non--LAN%201P-teal.svg" alt="Local Non-LAN 1P" /></a>
  <a href="mcp/mcp_server.mjs"><img src="https://img.shields.io/badge/Protocol-MCP%20%2B%20HTTP%2FSSE-blue.svg" alt="MCP + HTTP/SSE" /></a>
</p>

---

## 🎬 1 分钟官方宣传视频（含加速版真 1P + Bot 实时聊天实录）

> 💡 **说明**：MineMate 采用纯通用服务端自省底座，适用于原版与各类 Forge 1.20.1 模组整合包；以下演示视频均以 **GregTech Odyssey (GTO)** 整合包为例。

<p align="center">
  <a href="https://github.com/OldGlycine/MineMate/releases/download/v0.2.0/minemate_promo_zh_60s.mp4">
    <img src="docs/media/promo_cover_zh.png" width="840" alt="点击观看 MineMate 1 分钟官方宣传视频（中文版）" />
  </a>
</p>

<p align="center">
  🎥 <a href="https://github.com/OldGlycine/MineMate/releases/download/v0.2.0/minemate_promo_zh_60s.mp4"><strong>观看 / 下载中文版宣传片（1 分钟 · 1280×720 H.264）</strong></a> &nbsp;|&nbsp;
  🎥 <a href="https://github.com/OldGlycine/MineMate/releases/download/v0.2.0/minemate_promo_en_60s.mp4"><strong>Watch English Promo Video (1 Min)</strong></a> &nbsp;|&nbsp;
  📦 <a href="https://github.com/OldGlycine/MineMate/releases/download/v0.2.0/mateforge-1.20.1-forge-0.2.0.jar"><strong>下载 Mod JAR (v0.2.0)</strong></a>
</p>

> 视频重点收录了 **真 1P + MateBot 单机实时聊天交互**（零局域网、零双开客机：聊天打招呼 → 当面开箱摆工作台 → 插火把照亮营地 → 聊天挥手道别），以及 **1P 直接接管、模组机器 GUI 与 FTB 任务书** 实机加速片段。

---

## 🧸 傻瓜式 3 步开玩（免克隆仓库、不用配环境，6 岁小朋友也能学会！）

> 🙅 **不用 `git clone` 下载仓库、不用装 Python/Node、不用编译源码、不用开局域网、不用装第二个游戏！**（第一次玩建议先备份一下自己的宝贝存档哦～）

### 第 ① 步：放进 1 个 Mod 文件 📦
1. 点这里直接下载现成的 Mod：[mateforge-1.20.1-forge-0.2.0.jar](https://github.com/OldGlycine/MineMate/releases/download/v0.2.0/mateforge-1.20.1-forge-0.2.0.jar)
2. 打开你的 Minecraft 1.20.1 Forge 启动器（HMCL / PCL2 / Prism 等都行），打开 **`mods`** 文件夹，把刚下载的 `.jar` **直接拖进去**，完事！

### 第 ② 步：下载独立小软件，双击打开 🖱️
直接从 Release 下载对应系统的独立小工具（**免下载仓库、免装任何依赖**），双击自动弹出网页控制台：
- **Windows 电脑**：直接下载双击 👉 [**`MineMate-Windows-x64.exe`**](https://github.com/OldGlycine/MineMate/releases/download/v0.2.0/MineMate-Windows-x64.exe)
- **苹果电脑（macOS）**：下载解压后双击 👉 [**`MineMate-macOS-arm64.zip`**](https://github.com/OldGlycine/MineMate/releases/download/v0.2.0/MineMate-macOS-arm64.zip)
- *(或者一行命令行免下载直接启动：`curl -fsSL https://raw.githubusercontent.com/OldGlycine/MineMate/main/companion/minemate_app.py | python3`)*
- *(首次打开在网页里粘贴 1 次 API Key 点保存，以后永远双击秒开！如需完整本地实时语音识别，也可按下方说明接入 MiniSkydive。)*

### 第 ③ 步：进单人存档，喊一声就能玩！ 🎮
像平时一样进入你的 **单人游戏存档**（完全不用点“对局域网开放”），按 `T` 打开聊天栏输入下面任意一句：
- 输入 **`/mate spawn MateBot`** 👉 一个真实的 AI 小伙伴直接蹦到你面前！接下来直接在游戏聊天栏打字（或在网页控制台发消息），比如 *"帮我拿点木头做个工作台"*、*"先停一下过来插两根火把"*，它就会边聊边干活！
- 输入 **`/mate takeover on`** 👉 让 AI 直接帮你操作当前 1P 角色；你想自己玩时，**随便按一下 `WASD` 或 `Esc` 立刻抢回控制权**！

---

## ✨ 为什么玩家喜欢 MineMate？

| 特性 | 玩家视角体验 |
| --- | --- |
| 🪶 **纯本地非局域网 + 双模式切换** | 既能召唤独立 `MateBot` 站在你身边陪玩，也能 `/mate takeover on` 直接接管 1P；按 WASD / Esc 瞬间收回控制 |
| 🎙️ **全双工语音 + 桌面气泡回复** | 基于 MiniSkydive 本地流式语音随时交流打断，AI 回复可走右上角不抢焦桌面气泡弹窗 |
| 🧭 **3D A* 自主跑图** | 步行、跳跃、安全下落、爬梯、游泳与岩浆避让，平均控制耗时 `< 1 ms/tick` |
| ⚙️ **服务端活体配方 & 模组机器 GUI** | 动态扫描 `RecipeManager` / `RecipeType`（含模组机器配方）与 6 向 `ForgeCapabilities`，开箱通吃原版与模组机器 |
| 📖 **通用任务书 SPI（FTB Quests）** | 零硬编码反射读取任务章节、依赖链与奖励列表，支持按聊天要求只领实用奖励 |
| 🛑 **≤ 50 ms 喊停就停** | 异步任务立刻返回 `task_id`，聊天或语音喊停在 1 个游戏刻内干净打断 |
| 🌍 **严守通用底座原则** | 生产路径零整合包硬编码，原版与大型模组整合包同一份 JAR 直接开跑 |

---

## 🧭 架构一览 & 开发者自行构建

```text
  全双工 AI 大脑（MiG-NJU/MiniSkydive / Claude / Codex / 任意 MCP 宿主）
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

> 普通玩家直接使用上方 **免克隆 3 步开玩** 即可；如果你想基于 MineMate 做二次开发、扩展新工具、接入自定义 MCP 宿主或对接 MiniSkydive 全双工语音大脑，可按以下步骤克隆仓库：

```bash
git clone https://github.com/OldGlycine/MineMate.git
cd MineMate
```

1. **构建并测试 Forge 1.20.1 通用 Mod（需要 JDK 17）**：
   ```bash
   cd mateforge1201
   ./gradlew test build        # Windows: .\gradlew.bat test build
   # 产物路径：mateforge1201/build/libs/mateforge-1.20.1-forge-0.2.0.jar（74 / 74 Java 单测通过）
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

- **已知局限**：受限于当前大模型的实时多轮推理延迟与长程规划随机性，强慢模型在突发贴脸近战（如开箱遇袭）中易因反应延迟受创，而在多阶段长程开放任务中亦可能出现“达成全部目标后仍继续操作、未能及时停机”的过度执行问题。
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

<p align="center">
  ⭐ 如果 MineMate 让你的单人整合包之旅多了一份靠谱陪伴，欢迎点个 Star！
</p>
