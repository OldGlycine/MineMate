# Route 3 / Companion / bot teleport review — 2026-12-26

[Codex] Changes build on Antigravity's existing uncommitted work. No modpack identifiers, item-name heuristics, or pack-specific routes were introduced.

## Findings and implemented changes

- The proposed Bot GL capture clears the player's main framebuffer and recursively uses the shared GameRenderer. Restoring camera/options does not isolate renderer, frustum, shader or framebuffer state. **This unsafe GL path is disabled before touching GL; requests fall back to `bot_voxel`. This is not a completed isolated GL renderer.** Near/far (>128 blocks), missing client entities, headless and incompatible-client cases retain the voxel fallback. Gemini should review this architectural limitation before enabling GL capture again.
- Video requests now run on a dedicated eight-worker, zero-queue executor; MJPEG has its own six-stream quota, separate from SSE. Saturated video submissions close immediately, without occupying RPC workers. Voxel world access is limited to one outstanding server task with 750 ms cooldown, at 160×90 resolution. JPEG compression runs off the server thread. Excess fresh requests can receive 503; this is deliberate backpressure, not a guaranteed requested frame rate. Runtime server-tick cost still requires measurement.
- Voxel geometry uses generic outline shapes and occludes entity markers behind blocks. Cache epochs are invalidated when the primary bot changes or teleports. Timed-out GL requests are removed; late results cannot poison the cache.
- Console logs now load from `config_path.parent / "companion_logs.json"`, keep 120 entries, and save through a same-directory temporary file, flush/fsync and atomic replacement. Disk errors remain visible while retaining in-memory logs and the prior valid file.
- SSE no longer waits on stop/state/model HTTP calls when submitting chat or stop. A single coordinator processes the latest generation; superseded goals remain logged. Reconnection waits 0.5 seconds after errors or EOF, with a 15-second socket timeout and visible disconnect errors. Network outages can still lose events: the server has no replay cursor.
- Whole-turn initialization is covered by cleanup. Model calls have a 30-second socket timeout and a 35-second caller deadline, with at most two outstanding network workers. Cancellation releases the coordinator promptly. Providers that keep a socket alive indefinitely can consume these two slots; later requests report this explicitly instead of creating unbounded threads.
- Rolling video reads only the background buffer, never synchronously grabs a first frame. Rejected image payloads (400/415/422) and deadlines retry once as text for that turn. UI shows thinking/working, bounds status polling, preserves logs on transient failures and renders log text without HTML interpretation. Fixed task polling from `?task_id=` to the server's `?id=`. Cancelled tools are checked again after state retrieval, before mutation.
- `tp_to_player` and server aliases `teleport_to_player` / `tp` require world/shared cheats, BotTarget mode and an online `manager.real(...)` human. Unknown fields, including coordinates, are rejected. Blank player selects only a unique human. A generic standing spot beside the human is searched; otherwise the exact human position is used as requested. Active movement/tasks stop, riding/velocity/fall state reset, and native cross-dimension teleport runs on the server thread. `/state` includes `cheatsEnabled`; Companion and MCP expose the canonical tool. MCP supplies the required control generation.

## Verification results

1. Requested command:
   ```sh
   cd "/Users/a1234/Skydive Arena/MineMate/mateforge1201"
   JAVA_HOME="/Users/a1234/Skydive Arena/.tooling/jdk-17/Contents/Home" GRADLE_USER_HOME="/Users/a1234/Skydive Arena/.tooling/gradle-home" ./gradlew test build --offline --no-daemon
   ```
   Blocked before compilation: sandbox denies writing the wrapper lock in the requested Gradle cache. A writable copy at `/tmp/minemate-gradle-audit` also fails before compilation because Gradle's FileLockContentionHandler cannot create a socket (`Operation not permitted`). **No successful Gradle build or new release JAR is claimed.**

2. Supplementary Java validation: fresh JDK 17 `javac` compilation of all main/test sources against the exact dependency list recorded by the previous Forge 47.4.20 build, followed by JUnit Platform 1.11.4 package discovery: **82/82 tests passed, zero skipped/aborted/failed** (76 existing + four teleport policy tests + two frame timeout/cache tests). Local helper: `/tmp/minemate-audit-compile.py`; classpath: `/tmp/minemate-audit-classpath`; output classes: `/tmp/minemate-audit-java`; full JUnit output: `/tmp/minemate-audit-junit.txt`. The existing `build/cleanroom-v2/RunJavaTests.java` supplied the launcher. This does not validate ForgeGradle packaging/reobfuscation.

3. Requested `python3 -m unittest companion/test_minemate_app.py -v`: **17 tests run: 15 passed, 2 errors, zero skipped**. Both errors occur in unchanged existing network tests at `socket.bind`: sandbox `PermissionError: Operation not permitted` (`test_http_console_endpoints_never_leak_api_key`, `test_microphone_ui_and_voice_stop_interrupt`). All ten newly added Python tests passed. The suite is not reported as fully green.

4. Requested `node --check "/Users/a1234/Skydive Arena/MineMate/mcp/mcp_server.mjs"`: **passed (exit 0)**. Embedded console JavaScript syntax also passed. Four supplementary UI poll checks passed: HTTP error, fetch rejection, missing logs preserve prior rows; successful logs render as literal text. `git diff --check` passed.

## Local acceptance still required

Run the three requested commands outside the restricted execution sandbox. In a disposable Forge 1.20.1 world:

- Verify cheats off, takeover mode, unknown/fake/offline targets, coordinates, and ambiguous blank player all reject; cheats on + bot + one real human succeeds. Check beside-player collision placement, fallback position, active-task stop and cross-dimension arrival.
- Saturate MJPEG/frame clients while chatting, polling state and consuming SSE. Measure response latency and server tick cost. Verify bot voxel imagery near/far/across dimensions, while the host retains its own first-person view.
- Restart Companion and verify logs persist. Interrupt a slow provider, disconnect/reconnect the bridge, toggle video off, and use a text-only provider. Confirm busy/status recovery and visible errors.
- A genuine isolated `bot_gl` renderer is outstanding and needs design plus in-game/shader compatibility validation before reinstatement.

No commit, task branch or PR was created: `.git` is read-only in this execution environment. GitHub Issue creation was rejected by automatic approval because approval policy is `never`; no GitHub messages were posted. This document preserves the handoff evidence for Antigravity/Gemini.
