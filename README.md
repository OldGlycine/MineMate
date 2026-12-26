<p align="right">
  <strong>简体中文</strong> | <a href="README.en.md">English</a>
</p>

<p align="center">
  <img src="docs/media/minemate_logo.png" width="144" alt="MineMate Logo" />
</p>

<h1 align="center">🤝 MineMate — 基于全双工思想的本地非局域网 Minecraft AI 陪玩</h1>

<p align="center">
  🎮 把一个<strong>会语音交流、随时可打断、无需局域网与双开客机、懂 168+ 重型模组整合包</strong>的 AI 队友，直接请进你的本地单人世界！
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-green.svg" alt="License: MIT" /></a>
  <a href="mateforge1201/"><img src="https://img.shields.io/badge/MC-1.20.1%20Forge%2047.4-orange.svg" alt="MC 1.20.1 Forge" /></a>
  <a href="https://github.com/OldGlycine/MineMate/releases/tag/v0.2.0"><img src="https://img.shields.io/badge/Release-v0.2.0%20JAR-brightgreen.svg" alt="Release v0.2.0" /></a>
  <a href="docs/ARCHITECTURE.md"><img src="https://img.shields.io/badge/Mode-Local%20Non--LAN%201P-teal.svg" alt="Local Non-LAN 1P" /></a>
  <a href="mcp/mcp_server.mjs"><img src="https://img.shields.io/badge/Protocol-MCP%20%2B%20HTTP%2FSSE-blue.svg" alt="MCP + HTTP/SSE" /></a>
</p>

---

## 🎬 1 分钟官方宣传视频 & 实机演示

- 🎥 **中文版 1 分钟产品宣传片（1280×720 H.264 + 中文配音与配乐）**：[下载 / 观看 `minemate_promo_zh_60s.mp4`](https://github.com/OldGlycine/MineMate/releases/download/v0.2.0/minemate_promo_zh_60s.mp4)
- 🎥 **English 1-Min Promo Video (1280×720 H.264 + English Narration)**: [Download / Watch `minemate_promo_en_60s.mp4`](https://github.com/OldGlycine/MineMate/releases/download/v0.2.0/minemate_promo_en_60s.mp4)
- 📦 **官方编译直装 Mod JAR (`v0.2.0`)**：[下载 `mateforge-1.20.1-forge-0.2.0.jar`](https://github.com/OldGlycine/MineMate/releases/download/v0.2.0/mateforge-1.20.1-forge-0.2.0.jar)（`SHA-256: d898a66c01c9eb377397c2cd41a50f1e36bef2f21fb8cbb598a0511a47476413`）

### 🎛️ 真 1P 本地接管实录（GregTech Odyssey 0.5.6-beta · 168 Mod · 零局域网 · 零双开客机）

仅在单人客户端放入一个 `mateforge-1.20.1-forge-0.2.0.jar`，无需开启局域网或第二个游戏窗口，即可在单人存档中通过 `/mate takeover on` 或 `/mate spawn MateBot` 体验全双工本地陪玩：

![MineMate Case 2 真 1P 接管实录动图](docs/media/case2_demo.gif)

> **全双工真 1P 实录亮点**：
> 1. **🎮 真 1P 本地直接接管**：开启 `POST /takeover` 后无需生成第二客户端，直接驱动真实 1P 角色平滑走位与交互，玩家按任意 WASD / Esc 毫秒级收回控制权；
> 2. **🎙 流式语音 ASR → 1P 聊天 + 💬 非抢焦桌面气泡**：依托 [**MiniSkydive**](https://github.com/MiG-NJU/MiniSkydive) 的本地 `SenseVoice-Small int8` 流式语音识别，说话直接同步发入游戏聊天栏，AI 的回复与疑问改走右上角**桌面悬浮气泡弹窗**，绝不刷屏游戏聊天；
> 3. **🔍 6 向 `ForgeCapabilities` + 通用机器 GUI**：通用 `inspect_block` 与 `menu_transfer` 直接读写 GTCEu 蒸汽锅炉、合金炉、锻造锤等模组 `ModularUI` 界面（自动避开幽灵槽）；
> 4. **📖 通用 FTB Quests SPI + 万级活体配方**：无需为整合包写死一行脚本，启动自动索引服务端全部配方与任务树，自主按聊天原则筛选奖励并完成制作。

<details>
<summary>🖼️ 点击展开独立 MateBot 实机对话开荒动图与高清关键帧总览</summary>

![MineMate 真实 1P GTO 168-Mod 全双工陪玩实录动图](docs/media/showcase_demo.gif)
![MineMate Case 2 四阶段高清实机关键帧总览](docs/media/case2_overview.png)

</details>

---

**不用开第二个游戏窗口，不用折腾局域网联机，更不为单个整合包写死专属外挂脚本！**

你可以把 MineMate 想象成一套 **“通用身体 + 全双工可插拔大脑”黄金搭档**：
- 🧱 **MineMate / MateForge（通用身体）**：装在你的单人集成服 / 本地服中，提供确定性、≤ 1 tick 可打断的通用原语（3D A* 寻路、原生挖掘、服务端活体配方发现、6 向能力探测、真实菜单合成、护甲/盾牌槽、FTB 任务书与 SSE 事件推送），**生产代码零整合包硬编码**。
- 🧠 **MiniSkydive / 任意 MCP 宿主（全双工大脑）**：在游戏外监听实时语音与画面、随时支持打断、通过 `127.0.0.1` 回环 HTTP/SSE 或标准 MCP（18 个工具）无缝指挥游戏内行动。

---

## ✨ 核心特性一览

| 功能 | 玩家视角体验 |
| --- | --- |
| 🪶 **纯本地非局域网 + 双模式切换** | 既能召唤独立 `MateBot` 陪玩，也能 `/mate takeover on` 直接接管 1P 角色；按 WASD / Esc 瞬时收回控制权 |
| 🎙️ **全双工语音 + 桌面气泡回复** | 基于 MiniSkydive 本地 SenseVoice 流式语音随时交流打断，AI 回复走不抢焦桌面气泡弹窗 |
| 🧭 **3D A* 自主跑图** | 步行、跳跃、安全下落、爬梯、游泳与岩浆避让，单角色平均控制耗时 `< 1 ms/tick` |
| ⚙️ **服务端活体配方 & 模组机器 GUI** | 动态扫描 `RecipeManager` / `RecipeType`（含机器配方）与 6 向 `ForgeCapabilities`，通吃原版箱炉与 GTCEu/LDLib 机器 |
| 📖 **通用任务书 SPI（FTB Quests）** | 零硬编码反射读取任务章节、依赖链与奖励列表，支持按玩家要求选择性领奖 |
| 🛑 **≤ 50 ms 喊停就停** | 异步任务立刻返回 `task_id`，随时 `POST /stop` 或语音喊停，1 个游戏刻内干净中止 |
| 🌍 **严守生产通用性** | 生产路径零整合包/特定 Mod 硬编码，原版与 168+ 模组整合包同一份 JAR 直接开跑 |

---

## 🧭 架构一览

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

详细接口与协议文档见 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)。

---

## 🚀 3 分钟开玩

> ⚠️ **先备个份！** 首次在大型整合包体验建议先新建测试存档或备份原存档。

### 第 1 步：直接下载 Release JAR 或本地源码构建（MC 1.20.1 · Forge 47.4.x）

- **直接安装**：在 [Releases v0.2.0](https://github.com/OldGlycine/MineMate/releases/tag/v0.2.0) 下载 `mateforge-1.20.1-forge-0.2.0.jar`，放入你的单人客户端 `mods/` 目录即可。
- **或自行编译**（需要 JDK 17）：
  ```bash
  cd mateforge1201
  ./gradlew test build        # Windows 请用 .\gradlew.bat test build
  ```

### 第 2 步：进入单人世界启用陪玩

进入任意单人存档，在聊天栏输入以下任一指令（无需开放局域网）：

```text
/mate takeover on     # 1P 本地直接接管模式（按 WASD/Esc 随时接回）
/mate spawn MateBot   # 或召唤独立 AI 队友实体
```

### 第 3 步：连接全双工 AI 大脑（二选一）

- 🪂 **连接 MiniSkydive（推荐，全双工语音+视觉大脑）**：以 `--target mineflayer` 启动。
- 🔌 **连接任意 MCP 宿主（Claude / Codex / Skydive 等）**：
  ```bash
  cd mcp && npm install
  node mcp_server.mjs
  ```

---

## 🧪 测试与实机验证

- ☕ **Java 单元测试**：`mateforge1201` (`./gradlew test build`) — **74 / 74 全部通过**
- 🐍 **Python 桥接、熔断与溯源单测**：`tests/test_mateforge_bridge.py` — **67 / 67 全部通过**
- 🌍 **重型整合包实机验证**：在 168 模组 *GregTech Odyssey 0.5.6-beta* 单人 1P 环境下，零模组特化脚本跑通远程河道取水安全启炉炼青铜、午夜 4 怪实战自卫与露天照明、野生挖矿动态查配方造燧石斧+FTB 精选领奖、以及两级 GregTech 蒸汽自动化产线。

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

> ⚖️ **合规声明**：MineMate 采用 [MIT License](LICENSE) 开源，不复制任何 GPL/LGPL 模组源码；使用 Minecraft 需遵守 [Minecraft EULA](https://www.minecraft.net/en/eula)。

<p align="center">
  ⭐ 如果 MineMate 让你的单人整合包之旅多了一份靠谱陪伴，欢迎点个 Star！
</p>
