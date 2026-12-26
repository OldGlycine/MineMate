#!/usr/bin/env node
/**
 * Standard MCP (Model Context Protocol) Server exposing deterministic,
 * async-interruptible Mineflayer + Mindcraft skills to MiniSkydive or any MCP host.
 */
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { StdioServerTransport } from "@modelcontextprotocol/sdk/server/stdio.js";
import { z } from "zod";

const DISCOVERY_FILE = process.env.MINEMATE_MINEFLAYER_FILE
  || path.join(os.homedir(), ".minemate", "mineflayer.json");

function loadBridge() {
  if (!fs.existsSync(DISCOVERY_FILE)) {
    throw new Error(`Mineflayer bridge not running (${DISCOVERY_FILE} not found). Start bridge_server.mjs first.`);
  }
  const info = JSON.parse(fs.readFileSync(DISCOVERY_FILE, "utf8"));
  if (!info.baseUrl || !info.token) throw new Error("Invalid mineflayer.json discovery file");
  return info;
}

async function callBridge(method, route, body = null) {
  const { baseUrl, token } = loadBridge();
  const res = await fetch(`${baseUrl}${route}`, {
    method,
    headers: {
      Authorization: `Bearer ${token}`,
      "Content-Type": "application/json",
    },
    body: body ? JSON.stringify(body) : undefined,
  });
  const text = await res.text();
  try { return JSON.parse(text); } catch { return { ok: res.ok, raw: text }; }
}

function asText(data) {
  return { content: [{ type: "text", text: JSON.stringify(data) }] };
}

const server = new McpServer({
  name: "miniskydive-minecraft-bot",
  version: "0.1.0",
});

server.tool("get_state", "Get compact JSON state: position, health, food, time, inventory, craftable items, nearby blocks/entities, and active task.", {}, async () => {
  return asText(await callBridge("GET", "/state"));
});

server.tool("get_task_status", "Check live status and recent logs of the current or specified async task_id.", {
  task_id: z.string().optional().describe("Optional task_id returned by an async skill"),
}, async ({ task_id }) => {
  const q = task_id ? `?id=${encodeURIComponent(task_id)}` : "";
  return asText(await callBridge("GET", `/task${q}`));
});

server.tool("stop_current_task", "Immediately interrupt and stop the currently running bot task, pathfinder, digging, and combat.", {}, async () => {
  return asText(await callBridge("POST", "/stop", { reason: "mcp_stop" }));
});

server.tool("go_to", "Navigate the bot to coordinates (x, y, z). Returns task_id immediately.", {
  x: z.number(),
  y: z.number(),
  z: z.number(),
  range: z.number().optional().default(2),
  wait_s: z.number().optional().default(0),
}, async ({ x, y, z: zz, range, wait_s }) => {
  return asText(await callBridge("POST", "/tool", { tool: "go_to", args: { x, y, z: zz, range }, wait_s }));
});

server.tool("tp_to_player", "With cheats enabled, teleport only the bot beside an online real human, across dimensions. No coordinates. Omit player only if exactly one human is online.", {
  player: z.string().optional(),
}, async ({ player }) => {
  const state = await callBridge("GET", "/state");
  return asText(await callBridge("POST", "/tool", {
    tool: "tp_to_player", args: player ? { player } : {},
    expected_control_gen: state.controlGeneration,
    expected_target: state.controlledPlayer || state.player,
  }));
});

server.tool("follow_player", "Continuously follow a player by username. Returns task_id immediately.", {
  player: z.string(),
  distance: z.number().optional().default(3),
}, async ({ player, distance }) => {
  return asText(await callBridge("POST", "/tool", { tool: "follow_player", args: { player, distance }, wait_s: 0 }));
});

server.tool("mine_block", "Mine and collect blocks (e.g. 'log', 'stone', 'coal', 'iron', 'gravel', 'sand', 'oak_log'). Auto-equips best tool and picks up drops. Returns task_id immediately.", {
  block: z.string(),
  count: z.number().int().min(1).max(64).default(4),
  wait_s: z.number().optional().default(0),
}, async ({ block, count, wait_s }) => {
  return asText(await callBridge("POST", "/tool", { tool: "mine_block", args: { block, count }, wait_s }));
});

server.tool("craft_item", "Craft an item by Minecraft ID (e.g. 'planks', 'stick', 'crafting_table', 'wooden_pickaxe', 'stone_pickaxe', 'furnace', 'iron_pickaxe', 'torch'). Automatically places/uses crafting table when needed.", {
  item: z.string(),
  count: z.number().int().min(1).max(64).default(1),
  wait_s: z.number().optional().default(8),
}, async ({ item, count, wait_s }) => {
  return asText(await callBridge("POST", "/tool", { tool: "craft_item", args: { item, count }, wait_s }));
});

server.tool("smelt_item", "Smelt an item in a furnace (e.g. 'raw_iron', 'cobblestone', 'sand', 'beef'). Automatically places/fuels a furnace if available.", {
  item: z.string(),
  count: z.number().int().min(1).max(64).default(1),
  wait_s: z.number().optional().default(0),
}, async ({ item, count, wait_s }) => {
  return asText(await callBridge("POST", "/tool", { tool: "smelt_item", args: { item, count }, wait_s }));
});

server.tool("place_block", "Place a block from inventory at (x, y, z) or nearest free space if omitted.", {
  block: z.string(),
  x: z.number().optional(),
  y: z.number().optional(),
  z: z.number().optional(),
  wait_s: z.number().optional().default(5),
}, async ({ block, x, y, z: zz, wait_s }) => {
  return asText(await callBridge("POST", "/tool", { tool: "place_block", args: { block, x, y, z: zz }, wait_s }));
});

server.tool("store_in_chest", "Store items into the nearest chest.", {
  item: z.string(),
  count: z.number().int().optional().default(-1),
}, async ({ item, count }) => {
  return asText(await callBridge("POST", "/tool", { tool: "store_in_chest", args: { item, count }, wait_s: 5 }));
});

server.tool("take_from_chest", "Take items from the nearest chest.", {
  item: z.string(),
  count: z.number().int().optional().default(-1),
}, async ({ item, count }) => {
  return asText(await callBridge("POST", "/tool", { tool: "take_from_chest", args: { item, count }, wait_s: 5 }));
});

server.tool("attack_nearest", "Attack nearest mob (e.g. 'zombie', 'skeleton', 'sheep', 'cow', 'pig', or 'hostile'). Auto-equips best weapon.", {
  mob_type: z.string().default("hostile"),
  kill: z.boolean().optional().default(true),
  wait_s: z.number().optional().default(0),
}, async ({ mob_type, kill, wait_s }) => {
  return asText(await callBridge("POST", "/tool", { tool: "attack_nearest", args: { mob_type, kill }, wait_s }));
});

server.tool("eat_or_equip", "Eat food (mode='eat') or equip an item from inventory.", {
  item: z.string().optional().default(""),
  mode: z.enum(["auto", "eat", "equip"]).optional().default("auto"),
}, async ({ item, mode }) => {
  return asText(await callBridge("POST", "/tool", { tool: "eat_or_equip", args: { item, mode } }));
});

server.tool("explore", "Explore/walk away to discover new terrain, trees, animals, or stone outcrops.", {
  distance: z.number().optional().default(20),
}, async ({ distance }) => {
  return asText(await callBridge("POST", "/tool", { tool: "explore", args: { distance }, wait_s: 0 }));
});

server.tool("chat", "Send an in-game chat message.", {
  text: z.string(),
}, async ({ text }) => {
  return asText(await callBridge("POST", "/chat", { text }));
});

const coordinates = { x: z.number().int(), y: z.number().int(), z: z.number().int() };
for (const [tool, description, schema] of [
  ["search_recipes", "Find recipes, stations, missing materials and tools.", {
    item: z.string(), limit: z.number().int().min(1).max(32).optional(),
  }],
  ["inspect_block", "Inspect a loaded block, 6-face ForgeCapabilities (items, fluids, energy), block entity and open menu.", coordinates],
  ["use_block", "Approach and right-click a block (keeps opened container/machine menu open).", {
    ...coordinates, item: z.string().optional(), sneak: z.boolean().optional(),
    face: z.enum(["up", "down", "north", "south", "east", "west"]).optional(),
  }],
  ["inspect_menu", "Inspect the currently open container/machine AbstractContainerMenu (slots, ghost/filter flags, player slots).", {}],
  ["menu_transfer", "Safely transfer items between player inventory and any open container/machine menu (respects ghost slots & conservation).", {
    direction: z.enum(["to_container", "to_player"]),
    item: z.string().optional(),
    count: z.number().int().min(1).max(64).optional(),
    slot: z.number().int().optional(),
    from_slot: z.number().int().optional(),
    to_slot: z.number().int().optional(),
    container_id: z.number().int().optional(),
    state_id: z.number().int().optional(),
  }],
  ["close_menu", "Close the currently open container/machine menu cleanly.", {}],
  ["list_quests", "List quests/advancements, dependencies (for mainline vs side quest analysis), progress, and claimable rewards via generic Quest SPI.", {
    filter: z.enum(["all", "claimable", "in_progress", "available", "completed"]).optional().default("all"),
    chapter: z.string().optional(),
    limit: z.number().int().min(1).max(100).optional().default(20),
  }],
  ["claim_reward", "Selectively claim a specific completed quest reward by reward_id (respects choice_index for choice rewards).", {
    reward_id: z.string(),
    choice_index: z.number().int().min(0).optional(),
  }],
  ["submit_quest", "Submit a quest task by task_id via native quest provider API.", {
    task_id: z.string(),
  }],
]) {
  server.tool(tool, description, schema, async (args) =>
    asText(await callBridge("POST", "/tool", { tool, args, wait_s: 4 })));
}

server.tool("set_takeover", "Enable or disable direct 1P player takeover (player can reclaim control instantly via WASD/Esc).", {
  enabled: z.boolean(),
  player: z.string().optional(),
}, async ({ enabled, player }) => {
  return asText(await callBridge("POST", "/takeover", player ? { enabled, player } : { enabled }));
});

const transport = new StdioServerTransport();
await server.connect(transport);
