# MateForge 1.20.1 Architecture & Protocol Reference

## 1. Universal Base Principle (Strict Invariant)

**MateForge (`mateforge1201/`) is a universal Minecraft 1.20.1 Forge server-side AI companion base.**

- **Zero 2P Client**: The AI companion runs natively inside the integrated server (1P Singleplayer / LAN) or dedicated server as a genuine `ServerPlayer` backed by a lightweight virtual `MateConnection`. No second Minecraft window, no virtual mouse/keyboard hijacking, and no desktop OCR.
- **Zero Modpack Hardcoding**: Gameplay code inside `mateforge1201/` strictly uses universal vanilla/Forge APIs (block tags, `getCollisionShape` + `ClipContext.Block.OUTLINE/COLLIDER`, `ServerPlayerGameMode.handleBlockBreakAction`, real `InventoryMenu`/`CraftingMenu`/`AbstractContainerMenu` slots, `RecipeManager`, and `ForgeHooks.getBurnTime`). It NEVER hardcodes modpack-specific recipes, quests, or mod item names.
- **Brain-Body Separation**: Modpack knowledge, tool choice (`!equip` before `!mine`), and task planning belong strictly to the external AI brain (such as MiniSkydive, Skydive, or any MCP host) plus live player chat.

---

## 2. System Topology

```text
  External AI Brain (MiniSkydive / Skydive / Claude / Codex / Any MCP Host)
        │
        ├── Optional stdio MCP adapter: mcp/mcp_server.mjs (18 tools)
        │
        ▼  Loopback HTTP + SSE (127.0.0.1:25680, Bearer Token in ~/.minemate/mineflayer.json)
  MateForge 1.20.1 Server Mod (modId = "mateforge", runs inside 1P or Dedicated Server)
        ├─ HttpBridgeServer    -> /health, /state, /task, /voxels, /events (SSE), /tool, /chat, /stop
        ├─ TaskScheduler       -> Single active async task_id, idempotent request_id, <1 tick preemptive stop
        ├─ MateSession         -> Real ServerPlayer + MateConnection (EmbeddedChannel, pre-encode drop)
        ├─ NavigationService   -> Bounded 3D A* (walk, step, jump, safe drop, climb, swim, lava avoidance)
        ├─ MiningController    -> Native handleBlockBreakAction, outline raycast, slow-break guard, speed-tie hand preservation
        ├─ CraftingExecutor    -> Indexed RecipeManager (10k+ recipes, ~5 ms search) + real CraftingMenu clicks (FastWorkbench compatible)
        └─ ContainerController -> Real chest / furnace menus + ForgeHooks.getBurnTime + conservation checks
```

---

## 3. Loopback HTTP + SSE API (`mineflayer-mcp-v1`)

Discovery file (owner-only `0600`): `~/.minemate/mineflayer.json` (override with `MINEMATE_MINEFLAYER_FILE`, port via `MF_BRIDGE_PORT`, default `25680`).

| Endpoint | Auth | Purpose |
| --- | --- | --- |
| `GET /health` | No | Readiness, active control target, active task summary |
| `GET /state` | Bearer | `controlMode` (`bot`/`takeover`/`offline`), `controlledPlayer`, `hostPlayers`, position, HP, food, inventory, `craftableNow`, `nearbyBlocks`, `activeTask`, open `menu` summary, tick MSPT |
| `GET /takeover` / `POST /takeover` | Bearer | Inspect or toggle direct 1P Takeover (`{"enabled": true|false, "player": "..."}`) — human input (WASD/Esc/Pause) revokes instantaneously on the client thread |
| `GET /frame` | Bearer | On-demand 1P OpenGL JPEG capture (`max_edge`, `quality`) with zero idle overhead (`503` on dedicated `nogui` servers) |
| `GET /task[?id=...]` | Bearer | Inspect active or completed `task_id` |
| `GET /voxels` | Bearer | Local 15×11×15 block palette + A* path + target block + entities |
| `GET /events` | Bearer | Server-Sent Events stream: `chat`, `task_started`, `task_done`, `task_failed`, `task_stopped`, `damage`, `death`, `respawn`, `heartbeat` |
| `POST /tool` | Bearer | Execute any tool (`{"tool": "...", "args": {...}, "wait_s": 0, "request_id": "..."}`) — returns `task_id` immediately for async skills |
| `POST /chat` | Bearer | Broadcast chat as Bot or online player (`"sender"`, optional `"emit_event": false` for ASR→1P chat anti-echo) |
| `POST /stop` | Bearer | Preempt & cancel active task within 1 server tick (≤ 50 ms) |

### Supported Tools (29 Total: 25 MCP + 4 Fast-Path)

- **Observation & Planning**: `get_state`, `get_task_status`, `search_recipes`, `inspect_block` (6-face `ITEM_HANDLER` / `FLUID_HANDLER` / `ENERGY`), `stop_current_task`, `set_takeover`
- **Universal Container / Machine Menus**: `inspect_menu`, `menu_transfer` (vanilla `AbstractContainerMenu` + optional reflection LDLib `PhantomSlotWidget` & `holder.isInvalid()` safety), `close_menu`
- **Universal Quest SPI**: `list_quests`, `claim_reward`, `submit_quest` (built-in `VanillaAdvancementsProvider` + zero-hardcoding `MethodHandles` soft-adapter for `ftbquests`)
- **Navigation**: `go_to`, `follow_player`, `explore`, `dig_down`, `go_to_surface`
- **Interaction & Survival**: `mine_block`, `place_block`, `use_block`, `craft_item`, `smelt_item`, `store_in_chest`, `take_from_chest`, `attack_nearest`, `eat_or_equip`, `pickup`, `sleep`, `send_chat`

---

## 4. Verified Benchmarks

All benchmarks run with **zero 2P client** on Apple Silicon (`macOS`):

| Test Suite | Environment | Result | Avg Control Tick |
| --- | --- | --- | --- |
| JUnit 5 Unit Tests | `mateforge1201` (`./gradlew test`) | **61 / 61 PASS** | — |
| Phase 0 Lifecycle & Physics | Pure Forge 1.20.1 (`47.4.20`) | **11 / 11 PASS** | `0.13 ms` |
| Phase 0 Modpack Stress | GTO 0.5.6-beta (`149` server mods, `Corpse`, 20× spawn/despawn) | **11 / 11 PASS** | `0.133 ms` |
| Phase 1 Survival Loop | Pure Forge 1.20.1 (wood → stone → furnace → smelt → chest) | **8 / 8 PASS** | `0.116 ms` |
| Phase 1 Modpack Recipes | GTO 0.5.6-beta (`8,348` crafting + `694` smelting, `FastWorkbench` durability tool) | **6 / 6 PASS** | `0.344 ms` |
| Case 1 Live 1P Showcase | Real 1P GTO 0.5.6-beta (`168` mods) + MiniSkydive (`deepseek-v4.1-flash-1214`) | **5 / 5 Milestones (`$0.0106`)** | `0.73 ms` |
| Case 2 Direct 1P Takeover | Real 1P GTO 0.5.6-beta (`168` mods, single JAR, GTCEu GUI + FTB Quests + ASR + Bubble) | **5 / 5 Milestones (`$0.0138`)** | `< 0.7 ms` |
