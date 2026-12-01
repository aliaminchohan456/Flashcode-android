# FlashCode — Local First

<p align="center">
  <img src="docs/images/flashcode-logo.png" width="120" alt="FlashCode logo">
</p>

<p align="center">
  <img src="docs/images/qa-form-submitted.png" width="240" alt="Native question form in a session">
  <img src="docs/images/qa-landscape.png" width="360" alt="Adaptive two-pane landscape layout">
</p>

<p align="center">
  <strong>The real OpenCode V2 coding agent, running natively on Android.</strong><br>
  Kotlin · Jetpack Compose · Material 3 Expressive · Bundled on-device server
</p>

<p align="center">
  <img src="https://img.shields.io/badge/platform-Android%2013%2B-3DDC84?logo=android" alt="Android">
  <img src="https://img.shields.io/badge/language-Kotlin-7F52FF?logo=kotlin" alt="Kotlin">
  <img src="https://img.shields.io/badge/UI-Jetpack%20Compose-4285F4?logo=android" alt="Compose">
  <a href="../../releases/tag/v1.0.0"><img src="https://img.shields.io/badge/release-v1.0.0-blue" alt="Release"></a>
  <img src="https://img.shields.io/badge/license-MIT-green" alt="License">
</p>

---

## What this is

FlashCode is a native Android client for [OpenCode](https://github.com/anomalyco/opencode). It is **not** a web wrapper and **not** a mock chat UI: the APK bundles the official OpenCode V2 server as a JNI executable, starts it on an allocated loopback port, and talks to it through the real REST/SSE API. Sessions, tools, providers, models, permissions, goals, skills, MCP and subagents are the server's — rendered with an Android-native UI.

It starts offline, including in airplane mode. No account, cloud relay or companion desktop is required.

> This is an independent local-first build based on the open-source [`anomalyco/opencode-android`](https://github.com/anomalyco/opencode-android) client. It is not an official upstream release.

## Highlights

| | |
|---|---|
| **Real engine** | OpenCode V2 (`2.4.1-android`) bundled for `arm64-v8a` and `x86_64`; SHA-256 verified at startup. |
| **Local-first** | Works in airplane mode. No sign-in, no relay, no telemetry from the agent loop. |
| **Full tool surface** | Reads, writes, edits, greps, globs, shell fallbacks, file-change cards with diffs, question forms, todos, skills, MCP and real `rpc.opencode.goal` APIs. |
| **Agent controls** | Agent/model pickers, slash palette, provider setup, custom providers, permission prompts, reasoning and tool disclosure. |
| **Subagents** | Real `task` tool runs, live background-work capsule and panel, pushed subagent pages with predictive back. |
| **Android-native UI** | Edge-to-edge Compose, adaptive/tablet layouts, TalkBack, system back, 48 dp targets, font scaling, share-sheet import, voice calls, in-app browser, media viewer. |
| **Release-ready** | R8-minified APK, baseline profiles, 56 configured locales, pinned runtime manifest and signed GitHub update channel. |

## Architecture

```mermaid
flowchart LR
  UI["Compose UI<br/>sessions · transcript · composer · drawer"] --> Store["TCA-style Store<br/>Reducer / Effect / scoped children"]
  Store --> Client["OpenCodeClient<br/>REST + SSE + retry"]
  Client --> Svc["Local server<br/>127.0.0.1:&lt;allocated port&gt;<br/>libopencode_server.so"]
  Svc --> Work["Workspace<br/>app-private or all-files"]
  Store --> Shared["Shared keys / DataStore<br/>settings · secrets"]
  Store --> Deps["Dependency clients<br/>Clock · Uuid · Haptics · AppLog"]
```

The module graph is acyclic: `:app` → feature modules → `:server` → `:core`. State is immutable, actions are sealed interfaces, durable state and cancellable I/O live in reducers, and composables receive immutable values plus action lambdas. See [architecture.md](architecture.md) and [design.md](design.md).

## Feature tour

- **Sessions drawer** — Home, Archive, Search, Catch Up, pin/mute, rename, export, fork, compact, goal, session media, session info.
- **Transcript** — bottom-anchored streaming, reasoning disclosure, tool rows, file-change cards (`Created` / `Edited` / `Deleted`, `+added` / `−removed`, compact diff), question forms with selectable options.
- **Composer** — + attachments, agent/model chips, slash commands, skills, subagents, dictation, image/file import, keyboard-preserving menus.
- **Settings** — providers, custom providers, MCP servers, skills CRUD, global skills, appearance, language, experimental flags, What's New.
- **Voice & media** — agent voice calls, call log, audio playback, in-app browser, full-screen media viewer with drag-to-dismiss.

## Quick start

Download the installable APK from [Releases](../../releases/tag/v1.0.0), or build from source.

```powershell
adb install -r flashcode-v1.0.0.apk
adb shell am start -n ai.flashcode.android/ai.opencode.app.MainActivity
```

The first launch extracts and starts the local engine. App-private workspaces need no permission; grant all-files access only if you want FlashCode to work in shared storage.

## Build from source

Requirements: **JDK 17**, **Android SDK 37**, and **Bun 1.4.5** to rebuild the bundled runtime.

```powershell
.\gradlew.bat :app:assembleDevDebug
.\gradlew.bat :app:assembleProdDebug
.\gradlew.bat :app:bundleProdRelease

# Rebuild both bundled runtimes from the pinned upstream commit
.\scripts\build-runtime.ps1
```

Outputs are flavored:

```text
app/build/outputs/apk/dev/debug/app-dev-debug.apk
app/build/outputs/apk/prod/debug/app-prod-debug.apk
app/build/outputs/apk/prod/release/app-prod-release-unsigned.apk
app/build/outputs/bundle/prodRelease/app-prod-release.aab
```

Runtime binaries are generated into `server/src/main/jniLibs/<abi>/libopencode_server.so` and are intentionally not committed. `server/src/main/assets/opencode-runtime.json` pins the version, ABI, size and SHA-256; startup verifies the binary and `/api/info` before connecting. The local server chooses a free loopback port per install and reuses it while available, so dev and production builds can run side by side.

## Verification

```powershell
# Canonical check (Git Bash on Windows)
& 'C:\Program Files\Git\bin\bash.exe' scripts/check.sh

# Runtime integrity
python3 scripts/verify-runtime.py
```

Full verification passed with `BUILD SUCCESSFUL` (761 tasks, 35m 44s). Focused tests cover unarchive, drawer reducers, voice call log, wire requests, the runtime manifest, file hashing, toolchain ABI compatibility and SAF mirror names.

On-device evidence on `emulator-5554` (Android 35, 1080×2400, 420 dpi):

- Offline/airplane-mode startup with the local runtime alive.
- Notification permission, background revocation, process death and reconnect.
- Share-sheet import, archive/delete/unarchive, slash palette, + menu, agent switching.
- Free-model write producing a file-change card with `Created`, `+1`, diff, `Show change` and `Open QA.txt`.
- Live `question` form and live `task` subagent runs.
- TalkBack focus navigation, all clickable nodes ≥ 48 dp, landscape and 1.3× font-scale visual review.
- Cold start `TotalTime 4784 ms`; idle CPU ~3.1% (software-rendered emulator).

On the connected ARM64 phone:

- The existing dev runtime stayed on `127.0.0.1:4099` while the production build allocated `127.0.0.1:44633`.
- A staged `2.4.1-android` runtime was applied and launched through `/system/bin/linker64`; the child process path was under `files/runtime-updates`, and the app logged `Local OpenCode ready (arm64-v8a, 2.4.1-android)`.
- The GitHub update sheet rendered release notes and date, showed `89 MB / 149 MB (59%)`, reached `Install update`, opened Android's installer, and advanced the package's `lastUpdateTime` to `2026-11-30 19:11:17`.

Full evidence and decisions live in [tasks.md](tasks.md) and [memory.md](memory.md).

## Dev and production variants

One repository builds two independent Android apps from the same codebase: dev (`ai.flashcode.android.dev`, FlashCode Dev, DEV icon, dev-latest channel) and production (`ai.flashcode.android`, FlashCode, main icon, latest stable channel). Both apps can be installed side by side and only see their own updates. Their local engines use separate allocated loopback ports. Build with `assembleDevDebug`, `assembleDevRelease`, `assembleProdDebug`, `bundleProdRelease`, or `assembleProdRelease`.

The in-app updater checks GitHub Releases on launch, opens release notes for a newer build, downloads the APK atomically with size and SHA-256 verification, then hands it to Android's package installer. The **dev** channel follows the rolling `dev-latest` release and `flashcode-dev-*.apk`; production follows the latest stable release and `flashcode-v*.apk`.

### Published channels

- Production: `flashcode-v1.0.0.apk`, 156,808,408 bytes, SHA-256 `0D5D1CB6C885E0FA48BDF73A4F7FC461DE569976086934667BFE9478FCA6F567`.
- Dev: `flashcode-dev-v1.0.0.apk`, 156,824,792 bytes, SHA-256 `3E381957F67E38144C7AE7A131917D614C70A1F5A1E41596D76578C1DF675B47`.

## Release artifact

[v1.0.0](../../releases/tag/v1.0.0) — `flashcode-v1.0.0.apk`, 156,808,408 bytes, SHA-256 `0D5D1CB6C885E0FA48BDF73A4F7FC461DE569976086934667BFE9478FCA6F567`. It is signed and directly installable (versionCode `100`, versionName `1.0.0`); both ABI runtime entries match the pinned manifest. To sign your own build instead:

```powershell
apksigner sign --ks my-release.jks --out flashcode-signed.apk app\build\outputs\apk\prod\release\app-prod-release-unsigned.apk
```

## Known limitations

- There is no terminal emulator UI. The optional toolchain supplies git, ripgrep, Node, Python and util-linux/script for shell commands; the bundled runtime keeps its shell and glob/grep fallbacks.
- SAF folders are mirrored into app-private storage as a snapshot. Agent edits stay in the mirror and do not write back to the original SAF tree.
- Runtime and toolchain updates are verified and staged atomically. The local engine restarts after an update is applied; a staged runtime is launched through Android's linker on the target device (verified on the connected ARM64 phone).
- Frame-time and idle-power numbers are emulator-bound; real-device sign-off varies by phone and OEM.
- A full remote-server parity matrix still needs a real remote OpenCode server.
- The GitHub APK and Google Play build are separate install channels because Play App Signing uses a different certificate.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md) for the full workflow. In short: keep `main` stable, work on a `feat/`, `fix/`, `chore/` or `docs/` branch, make atomic Conventional Commits, run the focused tests (and `scripts/check.sh` for shared changes), and never commit secrets or generated artifacts. Bugs and follow-up work belong in GitHub Issues; stable milestones get SemVer tags and GitHub Releases.

## Documentation

- [prd.md](prd.md) — product requirements
- [architecture.md](architecture.md) — design and data flow
- [rules.md](rules.md) — engineering conventions
- [design.md](design.md) — UI/UX direction
- [tasks.md](tasks.md) — checklist and progress
- [memory.md](memory.md) — decisions and evidence

## Credits & licences

[OpenCode](https://github.com/anomalyco/opencode) · [Android client](https://github.com/anomalyco/opencode-android) · [models.dev](https://github.com/anomalyco/models.dev) · [Bun](https://github.com/oven-sh/bun). OpenCode and the Android client are MIT-licensed. Bundled fonts, icons and runtime components retain their respective licences and notices.
