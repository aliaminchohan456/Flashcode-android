# OpenCode Android — Local First

A native Android client for the real OpenCode V2 coding agent. The app starts an on-device OpenCode server, renders sessions in Kotlin/Jetpack Compose, and also supports pairing with a desktop OpenCode server.

This project is based on the open-source `anomalyco/opencode-android` client. It is an independent local-first build and is not an official upstream release.

## What works

- Real OpenCode V2 engine on Android, not a mock chat UI.
- ARM64 production runtime and x86_64 emulator runtime.
- Automatic local server startup, loopback authentication, health checks, SSE, sessions, tools, permissions, models and providers.
- Foreground service with Stop/Restart notification actions.
- App-private workspaces and optional Android all-files access for shared storage.
- Official OpenCode desktop-derived visual system, dark/light themes, adaptive layouts and accessibility support.
- Remote pairing/manual server support inherited from the official Android client.

## Build

Requirements: JDK 17, Android SDK 35+, and Bun 1.4.5 for runtime builds.

```powershell
# Build the Android app (runtime binaries must already be present)
.\gradlew.bat :app:assembleDebug

# Rebuild both OpenCode Android runtimes from the pinned upstream commit
.\scripts\build-runtime.ps1
```

The debug APK is written to:

```text
app/build/outputs/apk/debug/app-debug.apk
```

Runtime binaries are generated into `server/src/main/jniLibs/<abi>/libopencode_server.so` and are intentionally ignored by Git. `server/src/main/assets/opencode-runtime.json` records the pinned version, ABI, size, and SHA-256; startup verifies the matching binary and `/api/info` version before connecting.

## Install and test

```powershell
adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5554 shell am start -n ai.opencode.mobilecode.debug/ai.opencode.app.MainActivity
```

The first launch starts the local engine. Grant phone-folder access when you want OpenCode to work in shared storage; app-private workspaces work without it.

## Verification

```powershell
# Canonical check on Windows (Git Bash, not WSL bash)
& 'C:\Program Files\Git\bin\bash.exe' scripts/check.sh

# Verify both bundled runtime hashes independently
python3 scripts/verify-runtime.py

# Or run the Gradle tasks directly
.\gradlew.bat assembleDebug lintDebug testDebugUnitTest

# Optional host-fixture model checks
node scripts/test-agent-loop.mjs
node scripts/test-shell-loop.mjs
node scripts/test-free-model.mjs
```

The model fixture scripts expect a local OpenCode test server on `127.0.0.1:14099` with credentials `opencode:test-password`.

## Current platform limits

- The supplied x86_64 emulator cannot execute the ARM64 runtime; ARM64 needs a physical device check.
- Native PTY and a bundled git/ripgrep/Node/Python toolchain are not implemented. OpenCode’s shell and glob/grep fallbacks are real and functional.
- Shared folders use optional all-files direct mode. SAF URI grants are not yet bridged into the native runtime; private workspaces need no storage permission.
- Runtime download/update/rollback is not implemented. Current APKs bundle checksummed runtimes.

## Documentation

- `prd.md` — product requirements and acceptance criteria
- `architecture.md` — system design and data flow
- `rules.md` — engineering rules
- `design.md` — UI/UX direction
- `tasks.md` — implementation and verification checklist
- `memory.md` — decisions, evidence and current state

## Upstream and licences

- OpenCode: https://github.com/anomalyco/opencode
- Official Android client: https://github.com/anomalyco/opencode-android
- OpenCode Rune desktop: https://github.com/anomalyco/opencode-rune
- models.dev: https://github.com/anomalyco/models.dev
- Bun: https://github.com/oven-sh/bun

OpenCode and the Android client are MIT-licensed. Bundled fonts, icons and runtime components retain their respective licences and notices.
