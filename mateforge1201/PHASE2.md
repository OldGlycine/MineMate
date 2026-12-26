# MateForge 0.2.0 · Phase 2

沿用本机回环 HTTP 和 Bearer 鉴权。新工具通过 `POST /tool` 调用，参数放在 `args`。为每个写操作指定独立的 `request_id`，重试同一操作时复用。菜单和任务书工具同步返回结果，移动、采掘和 `use_block` 等长任务仍使用 `task_id` 和 `wait_s`。

## 控制目标

- `/mate takeover` 查询状态，`on` 接管发令玩家，`off` 释放，也可直接指定玩家名。仅允许单人房主、真实 OP（名单等级至少 2）或服务端控制台发起。接管对象必须是存活、在线的真人房主或上述 OP。LAN 共享作弊权限不计入 OP。
- `POST /takeover` 开启时接收 `{"enabled":true,"player":"Alex","expected_control_gen":<gen>}`，紧急释放时接收 `{"enabled":false}`（无条件允许，同时递增 `controlGeneration` 以作废在途接管请求）。省略玩家名时仅在恰有一位在线真人时自动选择，仍校验权限。切换时停止旧目标的任务。释放后优先回到已有 Bot，否则进入离线状态。
- `GET /takeover` 和 `GET /state` 返回 `controlMode`、`controlledPlayer`、`hostPlayers`（在线真人名列表）及 `movementAvailable`。无 Bot 时也可接管。专用服和远程 LAN 玩家无同进程输入桥，移动返回 `movement_bridge_unavailable`。可直接对当前位置能触及的方块和菜单操作。
- 手动方向键、跳跃、潜行、任务/移动执行期间按 Esc、死亡、断线或切维度会立即撤销本地接管，恢复后不会续跑，需重新授权。打开聊天/非容器 GUI 界面或空闲按 Esc 时输入桥自动暂停注入并冻结所有任务计时而不误撤销接管（若已打开容器菜单，`use_block` 不再因客户端屏幕挂起，而是在可达且满足权限与空光标前提下由 `MenuAccess.prepareOpen` 报告 `menu_busy`）；`pauseOnLostFocus=true` 时失焦同样暂停输入并冻结任务计时，`pauseOnLostFocus=false`（推荐并排使用 Console 时开启）则允许切往 Console 期间继续后台执行。`POST /stop` 与紧急释放接管（`POST /takeover {"enabled":false}`）始终无条件允许并递增 `controlGeneration`；所有变更类 `POST /tool`、`POST /chat` 与开启接管（`POST /takeover {"enabled":true}`）必须携带当前 `expected_control_gen`，缺失或过期一律返回 HTTP 409。
- `POST /chat` 示例为 `{"text":"我在这里","emit_event":false,"expected_control_gen":<gen>}`。消息照常广播，关闭本次 SSE 聊天事件。省略 `emit_event` 时默认推送。

## 方块与菜单

`inspect_block` 保留原有字段，增加 `blockEntityType`、`caps` 和当前打开的 `menu`。每类能力按无面、下、上、北、南、西、东查询。同一实例共享 `ref`，`faces` 中的字符串 `"null"` 表示无面。每个独立处理器最多读取 128 个物品槽或 32 个流体罐。流体单位为 mB，能量为处理器原始单位。

1. 用 `use_block` 打开菜单后读取任务结果中的 `menu`。对已经打开的菜单调用 `{"tool":"inspect_menu"}`。标题优先使用方块菜单提供者的显示名，缺失时回退到菜单类名。
2. 选择槽位，结合实际摘要替换示例中的编号。建议显式携带最近返回的两个版本字段。
   ```json
   {"tool":"menu_transfer","expected_control_gen":2,"args":{"direction":"to_container","container_id":3,"state_id":5,"from_slot":29,"to_slot":0,"item":"minecraft:stone","count":1}}
   ```
   `slot` 表示机器侧槽位。`to_container` 从玩家向机器转移，`to_player` 方向相反。未指定槽位或物品时按菜单顺序匹配，默认上限 64，结果以 `moved` 为准。写入依据最近的观察校验，遇到过期状态请重新观察。超过 512 槽的菜单只返回截断摘要并拒绝转移。禁止点击幽灵槽、从不可回填的输出槽部分取物或携带非空光标写入。
3. 使用 `{"tool":"close_menu","expected_control_gen":2,"args":{"container_id":3,"state_id":6}}` 显式关闭。普通技能遇到真人已打开的其他菜单会报告 `menu_busy`。

## 任务书

`{"tool":"list_quests","args":{"filter":"claimable","limit":20}}` 返回章节、依赖、直接后继数量、任务进度和奖励。筛选值支持 `all`、`claimable`、`in_progress`、`available` 和 `completed`。`chapter` 可填章节 ID 或完整标题，`limit` 范围为 1 至 100。FTB ID 必须按 16 位十六进制字符串传递。

- `claim_reward` 只接收单个 `reward_id`。选择奖励先读 `choices`，再传从零开始的 `choice_index`。未指明时返回 `choice_required`。若返回 `claimed=true` 且 `reward_inventory_unconfirmed`，原生记录已经领取，需检查背包、掉落物和模组奖励规则，勿盲目重试。
- `submit_quest` 使用 `args.task_id` 指定 FTB 子任务。核对 `progress_before`、`changed` 和最新任务进度。提交可能按原生规则消耗物品。
- 没有 FTB Quests 时查询原版进度，ID 为资源位置。领奖和提交返回 `unsupported`。

## 宿主机验收

在模块目录执行 `./gradlew --offline test build`。建议在测试存档验收下列路径。

1. 无 Bot 开启 1P 接管，检查状态、快捷栏、聊天静默、移动和停止。分别触发手动输入、暂停、切窗、死亡与切维度，确认无旧动作恢复。LAN 普通访客开启共享作弊后仍应被拒绝。
2. 专用服检查启动和无桥行为。用原版箱炉验证打开、转移、光标、关闭和过期版本拒绝，再验证采掘、装备与合成。检查已有 Bot 的登录、死亡重生和停止。
3. 对比有无 LDLib 的菜单、幽灵槽和已移除方块的 holder。核对多面能力去重、空罐和能量读数。
4. 对比有无 FTB Quests 的查询。分别验收普通物品奖励、选择奖励、重复领取、满背包和消耗型提交，核对原生任务书与库存。

## 文件清单

下表相对 `src/main/java/dev/minemate/mateforge/`，文件名省略 `.java`。

| 区域 | 新增 | 修改 |
| --- | --- | --- |
| 入口与调度 | | MateForgeMod、commands/MateCommands、lifecycle/MateManager、lifecycle/MateSession、task/TaskScheduler、test/Phase1SelfTestRunner |
| control 与 client | control/BotTarget、control/ControlFrame、control/ControlTarget、control/TakeoverTarget、client/TakeoverClientBridge | |
| movement | BotMovementDriver、ClientInputDriver、MovementDriver | NavigationService |
| bridge | | MateHttpServer、StateSnapshot |
| interaction | CapabilityScan、LdMenu | BlockInteraction、CombatAndNeeds、ContainerController、ItemsAccess、MenuAccess、MiningController |
| recipe | | CraftingExecutor |
| quest | QuestProvider、QuestProviderRegistry、VanillaAdvancementsProvider、compat/ftb/FtbQuestsProvider、compat/ftb/FtbReflection | |

新增测试位于 `src/test/java/dev/minemate/mateforge/`，包括 `bridge/ChatEmissionTest`、`control/ControlTargetTest`、`interaction/CapabilityScanTest`、`interaction/MenuAccessTest`、`lifecycle/TakeoverPermissionTest`、`quest/QuestProviderTest`、`quest/VanillaAdvancementsProviderTest` 和 `quest/compat/ftb/FtbQuestsProviderTest`。
