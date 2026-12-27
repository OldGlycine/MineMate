# Route 3 / Companion / bot teleport review — 2026-12-26

[Codex] Changes build on Antigravity's existing uncommitted work. No modpack identifiers, item-name heuristics, or pack-specific routes were introduced.

## Findings and implemented changes

- Superseded on 2026-12-27: Bot GL now uses a separate depth TextureTarget, temporarily swapped into Minecraft.mainRenderTarget; it never deliberately draws Bot POV into the host target. See the follow-up below for guards, restoration and remaining live validation. GameRenderer/LevelRenderer are still shared, so framebuffer isolation is not a claim of complete mod-renderer isolation.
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
- Validate the new offscreen `bot_gl` path and shared-renderer restoration using the follow-up matrix below; runtime compatibility is not established by unit tests.

No commit, task branch or PR was created: `.git` is read-only in this execution environment. GitHub Issue creation was rejected by automatic approval because approval policy is `never`; no GitHub messages were posted. This document preserves the handoff evidence for Antigravity/Gemini.


## Water survival / offscreen Bot GL follow-up — 2026-12-27

- `MovementController.shouldAutoFloat` applies the requested universal water/ground/air/flying predicate on every input, including `stop()`. Explicit task jumping is OR-ed with survival buoyancy. Tests enumerate all boolean combinations and depleted/full/custom air supplies.
- At RenderTick START, an alive client-tracked bot within 112 blocks can render through a separate, depth-enabled TextureTarget scaled to the host aspect ratio and requested maximum edge. UUID lookup does not substitute a same-name player. No level/player, pause, open GUI, missing/out-of-range bot or absent client heartbeat uses the existing bounded voxel fallback.
- Minecraft's target field is resolved once using Forge's SRG name with a development-name fallback. Resolution/render failure disables GL until world reset and logs once. Both Iris API package names are probed reflectively; an active shader pack returns `bot_gl_shader_active` without permanently disabling GL. Installed Oculus with shaders OFF may render; failed API introspection fails closed.
- The pass saves/restores target, read/draw FBOs, viewport, projection, camera entity/type, GUI visibility, bobbing and graphics mode. Fabulous becomes Fancy during the pass. Hand/outline rendering is re-enabled; pick results and the main camera setup are restored too. Each restoration is attempted even if another throws. Re-entry is guarded, `levelRenderer.needsUpdate()` refreshes the shared frustum, and offscreen buffers are destroyed on logout/dimension change.
- Inspected the cached mapped Forge 47.4.20 bytecode: Camera.setup calls getViewYRot/getViewXRot; RemotePlayer inherits LivingEntity's interpolated yHeadRot/yHeadRotO yaw and Entity's xRot pitch. MovementController.look already updates the server head yaw. No client body/head overwrite is added; normal entity-tracking interpolation/latency remains.
- Both cache TTL and actual request polling are limited to 450 ms, including fresh and differently sized requests. JPEG encoding uses the bounded background encoder. HTTP GL wait is 1500 ms to accommodate the two-entry queue. Existing X-Frame-Pov propagation and Companion GL/voxel badges were inspected and need no changes.

Validation: `python3 /tmp/minemate-audit-compile.py` freshly compiled all main/test sources with JDK 17 against the existing Forge 47.4.20 dependency list. JUnit Platform package discovery via `RunJavaTests` passed **86/86**, zero skipped/aborted/failed; output `/tmp/minemate-water-gl-junit.txt`. `git diff --check` passed. `JAVA_HOME="/Users/a1234/Skydive Arena/.tooling/jdk-17/Contents/Home" GRADLE_USER_HOME=/tmp/minemate-gradle-audit ./gradlew test build --offline --no-daemon` was blocked at startup by `FileLockContentionHandler` socket creation (`Operation not permitted`). No reobfuscated release JAR was produced.

Live acceptance for Antigravity: run `./gradlew test build` with JDK 17 outside the sandbox, then test idle/stop in deep water, full-air grounded shallow water and flying; verify GL frames at <=112 blocks with distinct host/bot headings, modded textures/mobs/lighting, concurrent 1P captures and no host flicker; test Fancy/Fabulous with Embeddium, Oculus shaders OFF then ON then OFF, >112 blocks, dimension change, GUI/pause, logout/rejoin and headless fallback. Measure GL capture time and host frame-time impact at requested sizes. Shared renderer caches, third-party render hooks, exact camera eye height/effects and GPU failure recovery remain live-test risks; passing JUnit does not establish zero flicker or full 168-mod compatibility.

No commits, PRs, Issues or GitHub comments were created. The repository Issue list and latest comment were read; only the unrelated closed SSL Issue #1 exists. No task branch was created because this session exposes `.git` as read-only.
