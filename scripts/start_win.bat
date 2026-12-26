@echo off
chcp 65001 >nul
cd /d "%~dp0\.."

echo ============================================================
echo   MineMate - Full-Duplex Local Non-LAN AI Companion Launcher
echo ============================================================
echo.

if not exist "%USERPROFILE%\.minemate\mineflayer.json" (
    echo [Tip] Please launch your Minecraft 1.20.1 Forge singleplayer save and type in chat:
    echo       /mate spawn MateBot   ^(spawn standalone AI teammate^)
    echo    or /mate takeover on     ^(direct 1P takeover; press WASD/Esc anytime to reclaim^)
    echo.
)

if exist "..\MiniSkydive\.venv\Scripts\python.exe" (
    echo [OK] Found local MiniSkydive full-duplex brain. Launching...
    cd /d "..\MiniSkydive"
    if not exist ".env.local" if "%SKYDIVE_API_TOKEN%"=="" (
        set /p API_KEY="First-time setup - paste your OpenRouter/OpenAI API Key: "
        if not "%API_KEY%"=="" (
            echo SKYDIVE_API_TOKEN="%API_KEY%"> .env.local
            echo [OK] Saved to MiniSkydive\.env.local
        )
    )
    echo [OK] Console URL: http://127.0.0.1:8765/console
    .venv\Scripts\python.exe -m skydive_agent.cli serve --target mineflayer
    pause
    exit /b 0
)

where node >nul 2>nul
if errorlevel 1 (
    echo [!] Node.js not found and sibling MiniSkydive not found.
    echo     Install Node.js from https://nodejs.org or set up MiniSkydive first.
    pause
    exit /b 1
)

cd /d mcp
if not exist "node_modules" (
    echo [Setup] Installing MCP dependencies (first run only)...
    call npm install --no-audit --no-fund
)
echo [OK] Starting MineMate MCP server...
node mcp_server.mjs
pause
