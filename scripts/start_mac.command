#!/usr/bin/env bash
# MineMate — macOS One-Click Companion Launcher (double-click in Finder!)
set -euo pipefail
cd "$(dirname "$0")/.."

echo "============================================================"
echo "  🤝 MineMate — 本地非局域网全双工 AI 陪玩 一键启动器"
echo "============================================================"
echo ""

# 1. Check if Minecraft + MateForge bridge file is ready (friendly reminder, never blocks)
BRIDGE_FILE="${HOME}/.minemate/mineflayer.json"
if [[ ! -f "$BRIDGE_FILE" ]]; then
  echo "💡 小提示：请先打开你的 Minecraft 1.20.1 Forge 单人存档，并在聊天栏输入："
  echo "      /mate spawn MateBot   （召唤独立 AI 队友）"
  echo "   或 /mate takeover on     （直接接管 1P 角色，按 Esc/WASD 随时收回）"
  echo "   游戏启动后会自动生成连接文件，脚本会自动连上！"
  echo ""
fi

# 2. Prefer bundled/adjacent MiniSkydive if present, else launch built-in MCP server
if [[ -d "../MiniSkydive" && -x "../MiniSkydive/.venv/bin/python" ]]; then
  echo "✅ 检测到本地 MiniSkydive 全双工语音大脑，正在启动..."
  cd "../MiniSkydive"
  if [[ ! -f ".env.local" && -z "${SKYDIVE_API_TOKEN:-}" ]]; then
    echo ""
    read -r -p "🔑 首次使用请粘贴你的 OpenRouter / OpenAI API Key（回车保存）: " API_KEY
    if [[ -n "$API_KEY" ]]; then
      printf 'SKYDIVE_API_TOKEN="%s"\n' "$API_KEY" > .env.local
      chmod 600 .env.local
      echo "✅ 已保存到 MiniSkydive/.env.local（下次双击免填！）"
    fi
  fi
  echo "🌐 启动完成后浏览器会自动打开控制台：http://127.0.0.1:8765/console"
  exec ./.venv/bin/python -m skydive_agent.cli serve --target mineflayer
fi

# Fallback: Built-in zero-config stdio MCP bridge (works with Claude Desktop / Cursor / Codex / etc.)
if ! command -v node >/dev/null 2>&1; then
  echo "❌ 未检测到 Node.js（也未找到同级目录的 MiniSkydive）。"
  echo "👉 请先安装 Node.js (https://nodejs.org) 或下载 MiniSkydive 后重试。"
  read -r -p "按回车键退出..." _
  exit 1
fi

cd mcp
if [[ ! -d node_modules ]]; then
  echo "📦 首次运行正在自动安装 MCP 依赖（约 10 秒）..."
  npm install --no-audit --no-fund
fi
echo "✅ MineMate MCP 服务已就绪，正在等待你的 AI 宿主接入..."
exec node mcp_server.mjs
