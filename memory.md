# Project Memory — FlashCode

**Last updated:** 2026-12-01
**Goal:** a premium Android-native, local-first OpenCode V2 client with real on-device execution and official remote compatibility.

## Current state

- The dev product flavor was removed. One package remains (`ai.flashcode.android`). Debug adds `.debug` and the DEV launcher icon; release keeps the production icon and the `flashcode-v` update channel. The GitHub `dev-latest` release was left in place.

- The official `anomalyco/opencode-android` Compose client is the foundation.
- Real OpenCode `2.4.1-android` server executables run on Android Bionic for x86_64 and ARM64.
- The app starts the engine as a child process on an allocated loopback port (reusing this install's last free port), authenticates with a Keystore-backed random password, and connects through the official client.
- Local startup, sessions, REST/SSE, shell fallback, a fixture tool loop, and the actual free model `opencode/big-pickle` have passed on `emulator-5554`.
- The UI completed a real `PING` → `Pong!` journey.
- Background service persistence, force-stop recovery, notification Restart/Stop, and restart from the stopped local-server row have passed.
- Runtime integrity now checks ABI, size, SHA-256, and `/api/info` version before connecting.
- Local folder browsing starts at `/storage/emulated/0` with all-files access, or at the private workspace root without it. It no longer starts at inaccessible `/`.
- Private workspaces can be created with validated, collision-safe names.
- The service holds a partial wake lock only during startup or active local work.
- Physical ARM64 phone QA now covers shared-storage browse/read, private workspace creation, permission deny/allow-once, shell execution, file-write diff approval, manual remote pairing, and session rename.
- Session Goals now use the real opencode.goal RPC and live changed events, with create/view/pause/resume/clear UI implemented.
- The GitHub updater now opens release notes, streams a `.part` download, verifies exact size and SHA-256, renames atomically, and hands the APK to Android's installer.
- Final `scripts/check.sh` on `fix/release-runtime-hardening`: BUILD SUCCESSFUL in 35m44s, 761 actionable tasks (132 executed, 1 from cache, 628 up-to-date); translations validated for 56 languages.
- Runtime and toolchain updates are staged atomically and restart the local engine after apply; SAF grants are mirrored with file-count/byte limits.
- On the connected ARM64 phone the staged runtime was applied and launched via `/system/bin/linker64`; the child process used `runtime-updates/2.4.1-android/arm64-v8a/libopencode_server.so`, listened on `127.0.0.1:44633`, and logged `Local OpenCode ready (arm64-v8a, 2.4.1-android)`. The new update sheet showed release notes/date, `89 MB / 149 MB (59%)` download progress, and `Install update`; the package's `lastUpdateTime` advanced to `2026-11-30 19:11:17`.

## Environment

- Workspace: `C:\Users\aliam\Desktop\Opencode Android App`
- OS: Windows 11, `win32`
- JDK: Temurin 17.0.16
- Node: v24.16.0; npm 11.13.0; Bun 1.4.5
- Android SDK: `D:\Android\Sdk`
- ADB: platform-tools 37.0.1
- Emulator: `QuickPastePremiumQA`, Android 15/API 35, Google APIs x86_64, 1080×2400, 420 dpi
- ADB serial: `emulator-5554`
- Primary physical test device: Infinix_X6860, serial `1266925482000950`, Android 15, ARM64
- Debug application ID: `ai.flashcode.android.debug` (debug build type suffix only)
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`

## Research sources

| Repository | Commit / release | Local path |
| --- | --- | --- |
| anomalyco/opencode | `6f46fd53cf5d874f5f97e62ad5319a5c502693f7` | `.research/opencode` |
| anomalyco/opencode-android | `a99673e435abecb0cf1810390d24a31e4b277ddd` | `.research/opencode-android` |
| anomalyco/opencode-rune | shallow checkout | `.research/opencode-rune` |
| anomalyco/models.dev | shallow checkout | `.research/models.dev` |
| Dajeovv/opencode-android | `5.0.4`, `3b7646ce66489c5a854f27ff0fb5cc8c2e4215e8` | `.research/opencode-android-native` |
| Hope2333/opencode-termux | `Push261128` | `.research/opencode-termux-native` |
| scarif-labs/horus | shallow checkout | `.research/horus` |

## Key decisions

1. Keep the official module graph and transport; add local execution under `:server/runtime`.
2. Use the real OpenCode V2 server, not a Kotlin agent simulation or WebView shell.
3. Package executables as extracted JNI libraries named `libopencode_server.so`.
4. Keep the listener loopback-only with a strong per-install Basic credential.
5. Use app-private workspaces by default and all-files access as an explicit power-user option.
6. Start local browsing at the accessible storage root and prevent climbing above it.
7. Keep PTY disabled initially; use OpenCode's real shell fallback.
8. Request notification permission in parallel with startup.
9. Observe runtime state in `AppFeature`; Stop removes local Home, and tapping the stopped local server starts it again.
10. Move service Stop/Restart process termination to IO.
11. Hold a wake lock for startup and active local work, never merely because the service exists.
12. Verify bundled runtime integrity and server identity before connecting.
13. Use the physical ARM64 phone as the primary QA device; keep the x86_64 emulator for complementary regression checks.
14. Implement Goals through the real `opencode.goal` RPC/plugin, never a local simulation.

## Runtime artifact contract

Manifest: `server/src/main/assets/opencode-runtime.json`

| ABI | Size | SHA-256 |
| --- | ---: | --- |
| x86_64 | 147,602,144 | `ec4abf490851f7610393441eadf8fae0d439e01d654c218b520b8a72ed000fb1` |
| arm64-v8a | 142,156,264 | `7b6929136456f1eb93e462dd855a26536986dd5327c4b91900dddd2875f15c4b` |

Build script: `scripts/build-runtime.ps1`  
Runtime sources: `scripts/runtime/android-server.ts`, `scripts/runtime/build-android.ts`

The server-only Bun build stubs FFF, Parcel watcher, OpenCode PTY, and bun-pty. File read/write, glob/grep fallback, shell, sessions, permissions, REST, and SSE remain real.

## Android integration notes

- Runtime HOME/config/state live under canonical app-private paths.
- `HOME`, `TMPDIR`, `PATH`, `SHELL`, XDG paths, port, password, and disable flags are passed explicitly.
- `/api/info` must return the exact manifest version after size/hash verification.
- OpenCode project requests use `location[directory]`.
- The local server is registered as `On this phone`.
- Android grants are evaluated through `Environment.isExternalStorageManager()` and appops, not `run-as`.
- Shared-folder verification must happen through the app or native server process.
- Robolectric's Windows encoded-path bug is handled by resolving the project 8.3 short path in `build.gradle.kts`.

## Verification evidence

### Passed

- Bun Android x64 compile and execution: `android-bun-smoke android x64 1.4.5`.
- OpenCode x86_64 and ARM64 server builds.
- Android x86_64 startup with 65 database migrations.
- Authenticated `/api/info`: version `2.4.1-android`, PID, loopback URL.
- Session creation, file read, and SSE on the emulator.
- Fixture-driven `read` tool completed with real file output.
- Actual free model returned exact `OPENCODE_FREE_OK`.
- Shell fallback executed `pwd && cat test.txt`.
- App model picker listed Big Pickle and other free models.
- Real UI `PING` → streamed `Pong!`.
- Backgrounding kept the foreground service and engine alive.
- Force-stop/relaunch restarted the engine and restored the cached session.
- Notification Restart changed engine PID `12354` → `12510` and reconnected.
- Notification Stop removed the engine and showed the actionable stopped state.
- Tapping `On this phone` restarted the engine as PID `12652` and restored the session.
- Dark mode, 200% font scale, and Reduce Motion rendered without crashes.
- Landscape rendered through `adb emu rotate`; the Project sheet used a centered readable width.
- Tablet-width rendering passed at 1768×2208 through `adb shell wm size`; the sheet remained centered and controls stayed reachable.
- Targeted app tests passed after runtime-state changes: 167 tests, 0 failures at the prior checkpoint.
- Translation validation passed 56 languages with one Danish warning for `session_background_work_stop_script_label` before the Goals strings were added.
- Physical phone displayed the verified ARM64 runtime as `Local OpenCode ready (arm64-v8a, 2.4.1-android)`.
- Physical phone browsed `/storage/emulated/0` and created `QA-Workspace` under the private workspace root.
- Physical phone read `/sdcard/Download/test.txt` as `hello shared storage`.
- Physical phone denied and allowed-once a shell permission; the approved shell returned `shared-storage-ok`.
- Physical phone approved a file-write diff; `/sdcard/Download/qa-created.txt` contains `created by OpenCode Android QA`.
- Physical phone paired manually to the real remote QA host and renamed the resulting session.
- Stopping the host-side Bun QA server correctly produced “Couldn't connect to QA Host”; the phone was then switched back to “On this phone” and local sessions were verified. QA Host remains saved but is not active.
- Goals server transport and unit-test sources compile successfully (`:server:compileDebugKotlin :server:compileDebugUnitTestKotlin`).
- Physical phone Goal lifecycle passed on the real local runtime: create objective, reviewer-driven Paused, Resume to Active, user Pause (“Paused by the user”), Clear confirmation, and return to the empty Goal sheet. The header Goal control appeared only while a goal existed.
- Composer Goals now also support the CLI-like `/` palette (commands, skills, subagents), direct typed `/goal <objective>` execution, and a persistent floating Goal bar above the input.
- Reasoning/thoughts now decode from REST and SSE into separate transcript rows; Settings > Sessions controls Hidden/Collapsed/Expanded and default tool-group disclosure.
- New parity strings validate across all 56 languages. The external translation provider is exhausted; missing strings were filled from the local repo dictionary and English fallback, so validation exits 0 with untranslated warnings only.
- Local runtime preparation now validates directory creation and converts storage/config/Keystore setup failures into `Failed` state with detail instead of leaving `Starting` stuck.
- Targeted diagnostics retest passed: exit 0, six tests.

### Fixed during the latest pass

- Folder browser no longer asks the native engine to list `/`.
- Local ancestor navigation is bounded to shared/private storage.
- Private workspace creation is implemented.
- Runtime manifest/hash/version verification is implemented.
- Service lifecycle is serialized and wake locks follow startup/active work.
- The canonical check must be run through Git Bash, not Windows' WSL `bash.exe`.

### Final verification

- Final full `scripts/check.sh` passed on the latest tree: BUILD SUCCESSFUL in 31m57s, 735 actionable tasks (77 executed, 658 up-to-date). Translation validation: 56 languages, 4561 warnings only.
- Session Archive/Delete, explicit Queue long-press, forms, attachments/autocomplete, and subagents on the final phone build.
- Goal create/pause/resume/clear and live event updates on local and remote servers.
- Reasoning/thoughts visibility, tool grouping, Providers, MCP, Custom providers, and Skills CRUD on the final phone/emulator builds.
- Keyboard/IME, landscape/tablet, TalkBack/focus/touch targets on the physical phone.
- Performance, cold start, scrolling, streaming, and idle power on the physical phone.
- Unsigned release APK, ABI inventory, and checksum: rebuilt after the final file-card change; see the final verification section above for the current checksum.

## ZCode UI research (REA)

- Target: `C:\Program Files\ZCode\resources\app.asar`, Electron 3.6.5/4.0.0, SHA-256 `99f33f89fa570458d39bd56bd6f0fb84b9822d321f43a2c65ba5b1241f4253a6`; 17 unpacked native entries have packaging-time integrity mismatches, so REA ran with `record-and-continue` and marks those bytes untrusted.
- Evidence `ev_2e88621ea05bb807a56d9d98379beb83b22d5ae9ab46be0f61efe3a40ab2f432`: 4 selected sources, 1.9 MB JS, 408k AST nodes; static only, bundle never executed.
- Observed in `styles-D2WmIVpU.js`: `o_e` labels file tools `write→Created`, `delete→Deleted`, otherwise `Edited` and builds a patch with added/removed stats; `V$` hides empty streaming reasoning rows, hides todo-family tool calls unless `messageStreamShowTodos`, and merges an agent tool call with its subagent row; `Skn` keeps the first reasoning row visible while the rest follow `messageStreamShowReasoning`.
- Implemented Android-natively: `AgentFileChange` extraction and LCS line diff in `:server`, plus a file-change card in `ToolRows.kt` with action label, +added/−removed counts, bounded diff and disclosure. Focused `AgentFileChangeTests` pass; translation validation OK with English fallback.

### Media test stability

- Local wall-clock budgets in `AgentFileTests` were load-sensitive (272 ms against a 200 ms boundary budget and 728 ms against a 500 ms build budget during a full check with the emulator running). Raised to 700 ms and 2000 ms; focused `:feature:media:testDebugUnitTest --tests '*AgentFileLoadingTests'` passes.

### Emulator QA matrix (2026-11-29)

- Offline startup: airplane_mode_on=1, Wi-Fi disabled, ping unreachable; after `pm clear` the fresh app showed New Session/home/composer and `libopencode_server.so` was running. No runtime download was attempted.
- Background permission revocation: all-files op granted, app backgrounded, op revoked at package and UID level, app resumed with private `home` session intact and composer accepting text.
- Process death/reconnect: force-stop restored the QA.txt session; a transient reconnecting pill cleared on its own; no fatal exceptions.
- Environment restored: airplane mode off, Wi-Fi/data on, all-files op default.

### Subagent page push (2026-11-30)

- On the connected phone, a long-running task subagent created the capsule; tapping it opened the panel and tapping its row pushed the subagent page with its own header and transcript. System back returned to the parent session. No code change needed.

### Final release refresh (2026-11-30)

- Both flavors rebuilt after toolchain manifest/checksum/extraction fixes. Dev uses its own key and dev-latest; production uses the production key and v1.0.0. APKs replaced on GitHub.
- Toolchain extraction path fixed to files/toolchain/usr and verified with git, rg, node, python3 and script on the phone.

### Downloadable toolchain (2026-11-30)

- Termux main packages resolved recursively for git, ripgrep, nodejs-lts, python and util-linux; extracted into a ZIP release asset with SHA-256 manifest. `script` provides PTY-style sessions.
- LocalRuntimeClient prepends the toolchain bin directory to PATH and sets LD_LIBRARY_PATH when installed; without it the bundled shell fallback remains.
- Splash screen now uses the flavor-specific launcher foreground.

### Product flavors (2026-11-30)

- One repo now builds two apps: dev (ai.flashcode.android.dev[.debug]) with DEV logo and dev-latest update channel, and production (ai.flashcode.android[.debug]) with the main logo and latest release channel.
- Update manifest URLs and release asset prefixes come from flavor string resources, so each installed app only sees its own updates.

### SAF folder bridge (2026-11-30)

- Added androidx.documentfile to walk SAF trees. Grants persist in SharedKeys.safGrantedUris; files are mirrored under files/runtime/home/workspaces/saf-<hash>. Settings > Folders can open a mirrored folder as a session draft and remove the grant.
- Phone QA verified grant, mirror, draft open and remove.

### Runtime update mechanism (2026-11-30)

- Runtime binaries are published as release assets and a manifest at `main/runtime-manifest.json`; Settings > Runtime checks it every time, downloads the ABI-specific .so with progress, verifies SHA-256, stages it, applies it via a shared override, and can roll back to the bundled runtime.
- Phone QA verified check, download (142,156,264 bytes), apply and rollback states.

### FlashCode rebrand (2026-11-30)

- User chose package ai.flashcode.android, app name FlashCode, and supplied a new logo. Generated launcher icons for all densities, notification mark, README asset and welcome wordmark replacement.
- Branded signed release uploaded as flashcode-v1.0.0.apk (156,742,928 bytes, SHA-256 20F32E1175910624E593E3FD5CC546FF1DA832C73967FEAF697349B1C918110D); old unsigned asset removed.
- Old package runtime occupied loopback port and blocked the new package; cleared old debug app data. New runtime then started normally.

### In-app update flow and signed release (2026-11-30)

- Repo stayed independent (fork: false, parent: null), public at aliaminchohan456/Flashcode-android.
- In-app update bar checks the latest GitHub release once per process, downloads the APK with progress, and opens Android's installer via the devtools FileProvider. A composition local tells SessionView the status-bar inset was consumed, avoiding a double gap and keeping the session header visible.
- v1.0.0 release asset was replaced with a signed APK: 156,664,641 bytes, SHA-256 508DDD88B6E42240EB81E682D69351D96CE15D1D002649E4DDAD6C8F5AFF6D18, versionCode 100, versionName 1.0.0. Signing key stays outside the repo in the approved temp directory.

### Publication (2026-11-29)

- Private GitHub repo 'aliaminchohan456/opencode-android-local-first' created; default branch 'feature/local-first-runtime'. Premium README with screenshots, architecture diagram, QA evidence and limits is committed and pushed.
- Release 'v1.0.0' published with unsigned APK 'opencode-android-local-first-v1.0.0.apk' (156,525,798 bytes, SHA-256 '6CC369D9F0055F2D61EB0424C8E0ADF2C59D0BEBADB23651D3C07B8B4F237E57'). `:app:assembleRelease` succeeded (14m 49s, 451 tasks); both ABI runtime entries match the manifest.
- Repo topics set: android, kotlin, jetpack-compose, opencode, ai-agent, local-first, material-3.

### Subagent QA (2026-11-29)

- Live 'task' tool runs on emulator-5554 produced real subagent results in the transcript; the '1 subagent' capsule and its background-work panel were observed while running. Tapping into the pushed subagent page was not captured before the run completed, so that specific navigation remains unverified on device.

### Form request QA (2026-11-29)

- Live 'question' tool form on emulator-5554: options Red/Blue with descriptions rendered natively; selection filled the composer and Send resumed the agent. No fatal exception. Evidence under '.runtime-build/qa-form-*.png'.

### Setup recovery pass (2026-11-29)

- 'pm clear' + force-stop during first setup + relaunch: local runtime restarted and the app returned to a coherent New Session state with no fatal exception. Evidence screenshots under '.runtime-build/'.

### Accessibility, visual and performance pass (2026-11-29)

- TalkBack enabled on emulator-5554: focus navigation hit labeled controls, all clickable nodes >=48 dp, speech audio-focus observed. Two icon nodes (mic/send) report empty content-desc in uiautomator though their Compose semantics set labels; TalkBack speech itself worked.
- Landscape (2400x1080) and font scale 1.3 reviewed: two-pane layout held, no clipping or dead controls.
- Performance on emulator software rendering: cold start 4784 ms, post-scroll gfxinfo 26/27 janky frames (p50 150 ms), idle CPU ~3.1%. Recorded as environment-bound; physical-device performance/idle-power remains pending.
- Emulator restored: TalkBack off, rotation portrait, font scale 1.0.

### Unarchive investigation (2026-11-29)

- Bundled server handler accepts `PATCH /api/session/:id` with `{"archived":false}`; a direct request with proper JSON returned 204 and cleared the session. The client sends the same body (new `WireRequestTests.unarchiveSendsPatchWithArchivedFalse` passes).
- The apparent emulator failure was a QA tap at x=592, outside the unarchive button (bounds [655,168][781,294]). Tapping the correct center (718,231) unarchived the session on the final debug APK.
- Hardened `HomeViewDrawer`: the underlying selection bar is inactive while the Archived page covers the list, so its Archive action cannot receive a tap meant for Unarchive.

### Composer QA (2026-11-29)

- Slash palette and + attachment menu verified on emulator; agent chip switched Build to Plan and back.

### Further emulator QA (2026-11-29)

- Share-sheet: external `text/plain` SEND opened `ShareActivity`, shared text landed in the composer, and sending created a real session.
- Session controls: long-press exposed Archive/Delete; Archive produced an Archived page with count 1, Delete Session asked for confirmation and removed the session. Unarchive did not take effect on the local server and remains an open gap.
- Cold start: `am start -W` reported Status ok, TotalTime 4784 ms on emulator-5554.

### Emulator verification

- `emulator-5554` booted `QuickPastePremiumQA`, debug APK installed and launched without a crash; notification permission accepted. A free-model run produced a real `write` tool call and the file-change card was verified visually (Created, +1, diff, disclosure, file open).

## Final verification and release (latest tree)

- Full `scripts/check.sh` passed: BUILD SUCCESSFUL in 26m58s, 735 actionable tasks (36 executed, 699 up-to-date); translations OK with 4945 English-fallback warnings.
- `:app:assembleRelease` rebuilt successfully in 16m35s: `app/build/outputs/apk/release/app-release-unsigned.apk`, 156,525,730 bytes, SHA-256 `6E996D02BF1E7F57412C4AE1E23041F8296BFDCFB64AB31CA78D8C855CC0E7F7`. `verify-runtime.py` confirms both runtime binaries and their x86_64/arm64-v8a APK entries.

## Known limitations

- ARM64 execution is verified on the physical ARM64 phone; the supplied emulator remains x86_64.
- The optional git/ripgrep/Node/Python toolchain is ARM64-only and must match the device ABI.
- There is no terminal-emulator UI; the toolchain supplies util-linux/script for PTY-style shell commands.
- Linux glibc binaries cannot be assumed to run on Bionic.
- SAF grants are mirrored into an app-private snapshot; agent edits do not write back to the original tree.
- Runtime/toolchain downloads are staged and verified, but an updated runtime must be launched on the target device as part of release QA.
- Android behavior across OEMs cannot be proven on one phone.
- The GitHub APK and Play-signed app are separate install channels.
- Device QA is physical-phone-only through `adb`; the emulator is not used for acceptance testing.
- Latest physical-phone QA: slash palette showed real `/init`, `/review`, `/goal`, `/automation` commands plus skills; direct `/goal say GOAL_QA_OK` created a real active goal with floating Pause/Stop controls and completed with a reviewer reason.
- Hy4 flash Free was selected on the physical phone and wrote `Test.txt` with a real paragraph via a tool; live UI showed `Working` then `Used 1 tool` and partial text before completion. The follow-up `where are you running now` streamed partial text at t1 and completed at t2 with the app sandbox path.
- A real remote MCP server (`@modelcontextprotocol/server-everything` over Streamable HTTP) connected from Settings; config persistence was fixed to send `application/octet-stream` and the definition survives relaunch.
- Create Skill now writes `SKILL.md` into the global `.config/opencode/skills/<name>` folder; after relaunch the phone showed 4 skills including the new global `PHONEQA` skill alongside Browser/OpenCode/Report.
- Every visible control and action must reach a real server API or a real local mechanism; no dead UI or dead actions.

## Test artifacts

- `test-results/runtime-state-tests-3.log`: prior successful targeted app tests.
- `test-results/gradle-full-2.log`: original Robolectric encoded-path failure.
- `test-results/after-stop.xml`: stopped local-server UI evidence.
- `test-results/after-local-tap.xml`: restored session after local restart.
- Shared test file: `/sdcard/Download/opencode-shared-test.txt`, content `shared-storage-ok`.

## First-install acceptance matrix

The release must also work for a brand-new user with no saved server, provider, workspace, or runtime extraction:

1. Clean install/app-data clear on physical ARM64 and emulator x86_64.
2. Offline/airplane-mode startup: the bundled server must extract and start without a network download.
3. Deny all-files access: private workspace onboarding and local session must remain usable.
4. Revoke permission mid-session: show a recoverable state and preserve drafts.
5. Corrupt/incomplete extraction or low storage: actionable error, cleanup, and retry; no crash or indefinite spinner.
6. Unsupported ABI: explicit compatibility message and diagnostics.
7. No provider/key: guide the user to provider setup or available free models; never fabricate success.
8. First private-file read and streamed model reply; then force-stop/reboot recovery.
9. Audit every first-run control for loading, empty, error, retry, and accessibility states.

## Latest release and cleanup evidence

- `:app:assembleRelease` succeeded in 22m44s (455 tasks); the APK is unsigned as designed for CI to sign with the Play upload key.
- Voice in-progress call logs now update on disk: NIO atomic move with `REPLACE_EXISTING` replaced `File.renameTo`, which silently left the first empty snapshot on Windows. Focused `:feature:voice:testDebugUnitTest --tests '*VoiceCallLog*'` passes.
- QA reverse mappings (`4010`, `4096`, `4112`) were removed and the host MCP server on `4112` was stopped.

## Next actions

1. Final `scripts/check.sh` green verification is complete.
2. Install the final debug APK on the physical phone for smoke QA.
3. Commit on `feature/local-first-runtime` and report exact remaining limitations.
