# Architecture — FlashCode

**Status:** Local-first client with shipped runtime, SAF mirror, toolchain and GitHub update flows
**Last updated:** 2026-11-30

## 1. Architectural decision

Use the official `anomalyco/opencode-android` client as the UI/transport foundation and add a local runtime subsystem that starts the real OpenCode V2 server on Android. Do not reimplement the agent in Kotlin and do not use a WebView as the application shell.

The result has two server sources behind one client contract:

```text
Compose UI / Stores
        |
OpenCodeClient + retry/auth/SSE
        |
ServerRouter
   /         \
Local server  Remote paired server
127.0.0.1   LAN / Tailscale / tunnel
   |
Native OpenCode V2 process
(Bun Android runtime + bundled native assets)
```

## 2. Technology stack

| Layer | Choice |
| --- | --- |
| UI | Kotlin, Jetpack Compose, Material 3 Expressive |
| State | Official Android TCA-style `Store`, immutable state, sealed actions, explicit effects |
| Navigation | Navigation 3, Android predictive back |
| Network | OkHttp, OkHttp SSE, official retry/route/pool logic |
| Serialization | kotlinx.serialization |
| Persistence | DataStore + app-private files + encrypted credential storage |
| Local engine | OpenCode V2 compiled for Android Bionic with Bun Android |
| Native process | Foreground service + child process + loopback server |
| Terminal | Shell fallback; optional util-linux/script toolchain; no terminal renderer or PRoot in the shipped build |
| Files | SAF/document tree, app-private workspaces, optional all-files mode |
| Models | OpenCode provider API + models.dev metadata |
| Testing | JUnit, Turbine, Robolectric, Compose UI tests, fixture server, emulator journeys |
| Build | Gradle/Kotlin DSL, JDK 17, Android SDK 35/36, AGP from official baseline |

## 3. Module plan

The official module graph is retained where practical:

```text
:app
 ├─ :core                 (store, design system, motion, sharing, logging)
 ├─ :server               (REST/SSE client, retry, auth, events, models)
 ├─ :server/runtime      (local process, health, credentials and runtime lifecycle)
 ├─ :feature:media
 ├─ :feature:voice
 ├─ :feature:system       (share, notifications, widgets, foreground services)
 ├─ :feature:transcript
 ├─ :feature:composer
 ├─ :feature:settings
 ├─ :feature:session
 ├─ :feature:drawer
 └─ :devtools
```

Dependency direction is downward. The local runtime lives in `:server` under the `runtime` package and may depend on `:core`; `:app` composes its foreground service and screens. Feature modules depend on the server contract, not process details. No business singleton is exposed directly; services are dependency-key clients.

## 4. Local runtime subsystem

### 4.1 Runtime artifact

A runtime bundle is ABI-specific and contains:

- `opencode` compiled for Android/Bionic.
- Required native libraries (`libopentui`, PTY helpers, watcher or polling fallback).
- Minimal shell/core tools when bundled.
- `server/src/main/assets/opencode-runtime.json` with OpenCode version, Bun version, ABI, SHA-256, size, and source commit. Startup verifies the matching ABI/size/hash and the `/api/info` version.

ARM64 is mandatory for production. x86_64 is included in the universal debug APK for `QuickPastePremiumQA`.

Bun `v1.4.5` provides official `bun-linux-x64-android.zip` and `bun-linux-aarch64-android.zip` assets. A minimal Android x64 executable was compiled and ran successfully on the supplied emulator:

```text
android-bun-smoke android x64 1.4.5
```

### 4.2 Runtime state and updates

```text
Bundled runtime -> Starting -> Healthy -> Stopping -> Stopped
        |                         \-> Crashed -> Failed
        +-> Staged update -> Verifying -> Applied -> Starting -> Healthy
                                      \-> Failed -> Rollback
```

The bundled runtime is always available. An optional newer runtime downloads to a `.part` file, is checked with streaming SHA-256 and an exact size, renamed atomically into a staged directory, and verified again before selection. Applying a runtime or installing/removing a toolchain restarts the local engine so the change takes effect.

### 4.3 Process launch

1. Allocate a free loopback port, reusing this install's last port while it remains available so dev and production builds do not fight over one fixed port.
2. Build a minimal Android-safe environment: `HOME`, `TMPDIR`, `PATH`, `XDG_*`, proxy/DNS settings, and runtime-specific variables.
3. Create canonical app-private home and config directories.
4. Launch the bundled executable from `nativeLibraryDir` directly, or launch a verified staged runtime through `/system/bin/linker64`.
5. Run `serve --hostname 127.0.0.1 --port <allocated>`.
6. Poll `/api/info` with the generated Basic credential until identity and version are valid.
7. Register an `OpenCodeServer` entry marked `local` and connect the existing client.

Android restricts direct `exec()` of app-data files. Bundled runtimes ship as extracted native libraries; staged updates are executed by the platform linker after size/hash verification. This path was verified on the connected ARM64 phone. The app does not use PRoot in the shipped build.

### 4.4 Runtime lifecycle

- A foreground service owns the process and publishes a persistent notification with Stop/Restart actions.
- A partial wake lock is held only during startup or active local session/background work, never for the idle service lifetime.
- The UI may leave while work continues; the foreground service and notification remain until the user stops it.
- A process watchdog distinguishes clean exit, crash, and health timeout.
- Only one runtime coordinator may start/stop the process.
- Shutdown terminates children gracefully, then forcefully after a timeout.

### 4.5 Local network proxy

Bionic networking differs from desktop Linux. If runtime DNS cannot use Android netd directly, a small loopback CONNECT proxy resolves names through Android and relays TCP. The proxy binds only to loopback, has no public listener, and stops with the runtime.

## 5. Server contract

The official client remains authoritative:

- REST snapshots establish state.
- SSE invalidates and projects changes.
- Reconnect refetches affected snapshots rather than trusting missed deltas.
- Requests carry `location[directory]`.
- Correlation headers, idempotency policy, redirect rules, auth, and retry budgets stay in `:server`.
- Local transport adds no second retry layer.

Important endpoints include:

- `/api/info`
- `/api/session`, `/api/session/{id}/message`, `/api/session/{id}/prompt`
- `/api/session/{id}/permission`, `/api/session/{id}/form`
- `/api/provider`, `/api/model`, `/api/agent`, `/api/skill`, `/api/command`
- `/api/config`, `/api/mcp`
- `/api/experimental/fs/*`, `/api/experimental/job`
- `/event` or the V2 event stream route implemented by the official transport

Version compatibility is checked at startup. Unsupported servers produce a precise error rather than partial failures.

PC-parity extensions use the same transport:

- Goals read through `POST /api/rpc/opencode.goal/get` and update through the real `/goal` session command; `rpc.opencode.goal.changed` keeps the UI live.
- Reasoning parts project into typed transcript items from REST and SSE; display mode is a phone-local shared setting, while tool-group default disclosure is independent per row.
- The composer `/` palette merges the server command catalog with skills/subagents; direct typed slash commands resolve through the same command-send path.
- Provider/MCP/Skill controls use the server's integration, config, MCP, and skill endpoints; secrets stay in Keystore-backed storage or the server's own credential store.

## 6. Project and storage model

### 6.1 Workspace types

```text
Workspace
 ├─ Private      File(path under filesDir/workspaces)
 ├─ SAF          WorkspaceDocument(uri, displayName, grantedPaths)
 └─ AllFiles     File(path)   optional explicit power-user mode
```

The implemented paths are app-private workspaces, optional all-files direct mode, and a SAF mirror. A granted SAF tree is copied into an app-private workspace with file-count and byte limits; the runtime edits that mirror. Writes do not flow back through SAF, so the mirror is a snapshot rather than a live filesystem bridge. Local browsing starts at `/storage/emulated/0` or the private workspace root and cannot climb above that boundary.

### 6.2 External folders without root

Supported paths:

1. **Native direct mode:** OpenCode accesses paths the app can access under the Android sandbox/all-files grant.
2. **SAF snapshot mode:** a granted tree is mirrored into an app-private workspace within file-count and byte limits, with canonical-path and filename validation.

PRoot is not part of the shipped build. The UI always shows the real user-facing folder name; internal paths are an implementation detail.

### 6.3 Session storage

OpenCode's database/config remain in canonical app-private paths. Client caches and composer drafts are app-private and excluded from cloud backup when they contain sensitive project content. Export/import is explicit and user initiated.

## 7. Data flow: send a prompt

```text
Composer action
  -> SessionFeature validates draft/attachments
  -> OpenCodeClient.sendPrompt(idempotent)
  -> local or remote HTTP transport
  -> OpenCode server durably admits prompt
  -> SSE message/tool/permission events
  -> EventBatcher + transcript projection
  -> Compose rows update
  -> user approves/denies request
  -> server resumes execution
  -> REST reconciliation after reconnect
```

## 8. Data flow: permission request

```text
Tool requests permission
  -> SSE pending request
  -> session shows request dock
  -> user sees exact command/path/diff
  -> approve/deny action
  -> official client sends response once
  -> ambiguous response is settled by read-back
  -> UI clears only after confirmation
```

## 9. Security boundaries

- Android app sandbox is the primary isolation boundary.
- Local server binds to `127.0.0.1` only and uses a random credential.
- Runtime/package downloads require HTTPS and SHA-256 verification.
- Provider keys are encrypted and never logged.
- Logs redact tokens, auth headers, prompts, file contents, and pairing codes.
- MCP/plugin code is user-installed code and requires explicit informed action.
- PRoot is not used by the shipped build.
- Optional all-files/root features are off by default and never required for the core SAF flow.

## 10. UI architecture

- One root `OpenCodeAppTheme`.
- Feature screens consume immutable state and send actions.
- Composables perform no network, clipboard, file I/O, or process side effects.
- Lists use stable keys, bounded caches, and bottom-anchored transcript behavior.
- Design tokens live in `core/ui`; no raw colors or ad-hoc dimensions in features.
- Motion uses semantic roles and respects Reduce Motion.

## 11. Testing architecture

### 11.1 Unit/contract tests

- Reducer/state-machine tests with `TestStore`.
- Wire fixtures for REST/SSE payloads, auth, retries, idempotency, and error mapping.
- Runtime installer tests for checksum, staging, rollback, and unsupported ABI.
- Workspace validation tests for traversal, symlink, URI grant, and size limits.

### 11.2 UI tests

- Compose tests for composer, permission dock, model picker, settings, drawer, connection, and runtime sheets.
- Snapshot/golden tests for critical light/dark states.
- Accessibility assertions for labels, touch targets, focus, and font scale.

### 11.3 Emulator tests

- Boot/runtime install/health.
- Local server auth and version.
- Create private workspace and SAF project.
- Read-only model prompt and safe tool call.
- File edit + diff + permission.
- Stop/retry/queue/steer.
- Background/foreground service recovery.
- Rotation, process death, keyboard, landscape, dark/light, 200% font, Reduce Motion.
- Remote pairing against a host fixture server.

### 11.4 Live model tests

Opt-in only. Require explicit environment credentials, record model/provider/version/result, and never commit secrets. Free models are tested when available; otherwise the test is reported as skipped, not passed.

## 12. Build and release architecture

- Debug universal APK: `arm64-v8a` + `x86_64`.
- Release APK/AAB: ABI splits or arm64-only as appropriate; the current verification target is an unsigned universal APK with both runtimes.
- Runtime catalog is versioned separately from the app.
- App update does not silently replace a user-selected runtime.
- Every artifact has a checksum and provenance manifest.
- Reproducible build scripts live under `scripts/`.

## 13. Known platform constraints

- Android cannot provide unrestricted desktop filesystem access without user grants.
- Native ARM64 runtime cannot run on the x86_64 emulator; a separate x86_64 build is required.
- Some Linux/glibc tools need a package built for Bionic.
- Android may kill background processes; foreground service and wake lock are required for active work.

- Model/provider availability and free-tier limits are external and may change.

## 14. Migration strategy

1. Import official Android source into the workspace without its Git history.
2. Build and run the unmodified client against a fixture server.
3. Add `:server/runtime` and local server registration.
4. Add local onboarding/runtime settings.
5. Add workspace/file integration.
6. Add terminal/toolbox.
7. Run full test matrix and polish.
8. Produce release candidate APK and verify checksum.
