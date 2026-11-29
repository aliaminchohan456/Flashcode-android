# OpenCode Android — Local First

<p align="center">
  <img src="docs/images/qa-form-submitted.png" width="260" alt="OpenCode Android session with a native question form">
</p>

<p align="center">
  <strong>The real OpenCode V2 coding agent, running natively on Android.</strong><br>
  Kotlin · Jetpack Compose · Material 3 Expressive · On-device runtime
</p>

---

## Overview

OpenCode Android is a native Android client for [OpenCode](https://github.com/anomalyco/opencode). It does not wrap a web app and it is not a mock chat interface: the APK bundles the official OpenCode V2 server as a JNI executable, starts it on `127.0.0.1:4099` at launch, and drives it through the real REST/SSE API. Sessions, tools, providers, models, permissions, goals, skills, MCP and subagents are the server's — rendered with Android-native UI.

The UI follows the OpenCode desktop design system (Inter, OpenMono, flat surfaces, hairline borders, small radii) while behaving like an Android app: system back and predictive back, sheets, IME handling, TalkBack semantics, font scaling, and 48 dp touch targets.

> This is an independent local-first build based on the open-source [`anomalyco/opencode-android`](https://github.com/anomalyco/opencode-android) client. It is not an official upstream release.

## Highlights

| | |
|---|---|
| **Real engine** | Official OpenCode V2 runtime bundled for `arm64-v8a` and `x86_64`; SHA-256 verified at startup. |
| **Local-first** | Works offline, including airplane mode. No account or cloud relay is required. |
| **Full tool surface** | Reads, writes, edits, greps, globs, shell fallbacks, file-change cards with diffs, question forms, todos, skills, MCP and real `rpc.opencode.goal` APIs. |
| **Agent controls** | Agent and model pickers, slash palette, provider setup, custom providers, permission prompts, reasoning and tool disclosure. |
| **Subagents & background work** | Real `task` tool runs, a live background-work capsule, panel, and page stack. |
| **Android-native** | Edge-to-edge Compose, adaptive/tablet layouts, TalkBack, predictive back, share-sheet import, voice calls, in-app browser and media viewer. |
| **Release-ready** | R8-minified release APK, baseline profiles, locale filters for 50 languages, and a pinned runtime manifest. |

## Architecture

`mermaid
flowchart LR
  UI["Compose UI<br/>sessions · transcript · composer · drawer"] --> Store["TCA-style Store<br/>Reducer / Effect / scoped children"]
  Store --> Client["OpenCodeClient<br/>REST + SSE + retry"]
  Client --> Svc["Local server<br/>127.0.0.1:4099<br/>libopencode_server.so"]
  Svc --> Work["Workspace<br/>app-private or all-files"]
  Store --> Shared["Shared keys / DataStore<br/>settings · secrets"]
  Store --> Deps["Dependency clients<br/>Clock · Uuid · Haptics · AppLog"]
`

The module graph is acyclic: `:app` → feature modules → `:server` → `:core`. State is immutable, actions are sealed interfaces, durable state and cancellable I/O live in reducers, and composables receive immutable values plus action lambdas.

See [architecture.md](architecture.md) for the full design and [design.md](design.md) for the UI system.

## Feature tour

- **Sessions drawer** — Home, Archive, Search, Catch Up, pin/mute, rename, export, fork, compact, goal, session media and session info.
- **Transcript** — bottom-anchored streaming, reasoning disclosure, tool rows, file-change cards (`Created` / `Edited` / `Deleted`, `+added` / `−removed`, compact diff), question forms with selectable options.
- **Composer** — + attachments menu, agent/model chips, slash commands, skills and subagents, dictation, file/image import, keyboard-preserving menus.
- **Settings & onboarding** — providers, custom providers, MCP servers, skills CRUD, global skills, appearance, language, experimental flags, What's New.
- **Voice & media** — agent voice calls, call log, audio playback, in-app browser, full-screen media viewer with drag-to-dismiss.

## Build

Requirements: **JDK 17**, **Android SDK 35+**, and **Bun 1.4.5** if you want to rebuild the native runtime.

`powershell
# Debug APK
.\gradlew.bat :app:assembleDebug

# Release APK (unsigned; CI signs it with the Play upload key)
.\gradlew.bat :app:assembleRelease

# Rebuild both bundled runtimes from the pinned upstream commit
.\scripts\build-runtime.ps1
`

Outputs:

`text
app/build/outputs/apk/debug/app-debug.apk
app/build/outputs/apk/release/app-release-unsigned.apk
`

Runtime binaries live in `server/src/main/jniLibs/<abi>/libopencode_server.so` and are intentionally not committed. `server/src/main/assets/opencode-runtime.json` pins the version, ABI, size and SHA-256; startup verifies the binary and `/api/info` before connecting.

## Install

`powershell
adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5554 shell am start -n ai.opencode.mobilecode.debug/ai.opencode.app.MainActivity
`

The first launch starts the local engine. Grant all-files access only if you want OpenCode to work in shared storage; app-private workspaces need no storage permission.

## Verify

`powershell
# Canonical check (Git Bash on Windows)
& 'C:\Program Files\Git\bin\bash.exe' scripts/check.sh

# Runtime integrity
python3 scripts/verify-runtime.py

# Gradle directly
.\gradlew.bat assembleDebug lintDebug testDebugUnitTest
`

Full verification passed with `BUILD SUCCESSFUL` (735 tasks). Focused tests cover the unarchive PATCH body, drawer reducers, voice call-log replacement, runtime manifest and wire requests.

On-device evidence on `emulator-5554` (Android 35, 1080×2400, 420 dpi):

- Offline/airplane-mode startup with the local runtime alive.
- Notification permission, background revocation, process death and reconnect.
- Share-sheet import, archive/delete/unarchive, slash palette, + menu, agent switching.
- Free-model write producing a file-change card with `Created`, `+1`, diff, `Show change` and `Open QA.txt`.
- Live `question` form: Red/Blue options, selection, submit, agent reply.
- Live `task` subagent: result streamed into the transcript; background capsule and panel observed.
- TalkBack focus navigation, all clickable nodes ≥ 48 dp, speech audio-focus observed.
- Portrait, landscape (2400×1080) and font scale 1.3 visual review: no clipping or overlap.
- Cold start `TotalTime 4784 ms`; idle CPU ~3.1% (emulator software rendering, so not a device verdict).

More evidence and decisions are in [tasks.md](tasks.md) and [memory.md](memory.md).

## Releases

The current artifact is [v1.0.0](../../releases/tag/v1.0.0): `opencode-android-local-first-v1.0.0.apk` (156,525,798 bytes), SHA-256 `6CC369D9F0055F2D61EB0424C8E0ADF2C59D0BEBADB23651D3C07B8B4F237E57`. Both ABI runtime entries match the pinned manifest. The release APK is unsigned; sign it with your own key before distributing:

`powershell
apksigner sign --ks my-release.jks --out opencode-android-signed.apk app-release-unsigned.apk
`

## Current platform limits

- The emulator uses software rendering, so frame-time and idle-power numbers are environment-bound; a physical-device pass is still pending.
- Native PTY and a bundled git/ripgrep/Node/Python toolchain are not implemented. OpenCode's shell and glob/grep fallbacks work.
- SAF URI grants are not bridged into the native runtime. Private workspaces and optional all-files direct access are the supported modes.
- Runtime download/update/rollback is not implemented; APKs bundle checksummed runtimes.
- Remote-server parity needs a real remote server to exercise end to end.

## Documentation

- [prd.md](prd.md) — product requirements and acceptance criteria
- [architecture.md](architecture.md) — system design and data flow
- [rules.md](rules.md) — engineering rules
- [design.md](design.md) — UI/UX direction
- [tasks.md](tasks.md) — implementation and verification checklist
- [memory.md](memory.md) — decisions, evidence and current state

## Credits & licences

- [OpenCode](https://github.com/anomalyco/opencode) · [Android client](https://github.com/anomalyco/opencode-android) · [models.dev](https://github.com/anomalyco/models.dev) · [Bun](https://github.com/oven-sh/bun)
- OpenCode and the Android client are MIT-licensed. Bundled fonts, icons and runtime components retain their respective licences and notices.
