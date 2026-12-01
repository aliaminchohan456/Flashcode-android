# Product Requirements Document — FlashCode

**Product:** FlashCode (local-first fork of OpenCode Android)
**Document status:** Approved for implementation  
**Last updated:** 2026-11-29  
**Primary device:** Android 15 / API 35, 1080 × 2400, 420 dpi, x86_64 emulator `QuickPastePremiumQA`  
**Production target:** Android 13+ (API 33), ARM64 phones; x86_64 build retained for emulator verification

## 1. Product summary

OpenCode Android is a native Android client for the real OpenCode V2 coding agent. It is not a chatbot wrapper and not a remote-only mirror. The app starts and owns an on-device OpenCode server, presents OpenCode's session model through a premium Android-native Compose interface, and lets the agent inspect, create, edit, search, and execute commands in user-selected project folders.

The client also supports the official remote-server workflow: pair with a desktop OpenCode instance over LAN, Tailscale, or a remote tunnel. Local mode is the default product differentiator; remote mode preserves official OpenCode compatibility.

## 2. Evidence base

The product and architecture are based on these checked-out sources:

| Source | Commit | What was learned |
| --- | --- | --- |
| `anomalyco/opencode` | `6f46fd53cf5d874f5f97e62ad5319a5c502693f7` | V2 server, CLI, protocol, session, permission, tool, provider, plugin, and SSE contracts |
| `anomalyco/opencode-android` | `a99673e435abecb0cf1810390d24a31e4b277ddd` | Production Kotlin/Compose client, TCA-style store, server transport, UI tokens, parity and tests |
| `anomalyco/opencode-rune` | current `dev` checkout | Current desktop interaction model, transcript, diff, terminal, generative UI and motion reference |
| `anomalyco/models.dev` | current checkout | Model/provider catalogue source and model metadata conventions |
| `Dajeovv/opencode-android` | release `5.0.4` / `3b7646c` | Proof of standalone native Android runtime, process launch, local server, toolbox and storage handling |
| `Hope2333/opencode-termux` | `Push261128` | Native Bionic OpenCode packages, Bun Android runtime, version compatibility and PTY/watcher caveats |
| `scarif-labs/horus` | current checkout | PRoot workspace model, foreground service, native terminal and project handling |
| Bun upstream | `v1.4.5` | Official Android x64 and ARM64 runtime assets; local smoke test passed on the supplied emulator |

Official OpenCode Android is a remote client. Its source explicitly pairs with a computer. The local runtime is therefore an added product capability, not something claimed to exist upstream.

## 3. Goals and non-goals

### 3.1 Goals

1. Run the actual OpenCode V2 engine on the phone without a PC, Termux, or root.
2. Start, stop, restart, update, and diagnose the local engine from the app.
3. Work in real user-selected folders, including shared storage where Android permissions allow.
4. Preserve OpenCode behavior: build/plan agents, tools, permissions, commands, skills, MCP, providers, sessions, subagents, queue/steer, diffs, shell jobs, and SSE updates.
5. Deliver a polished Android-native experience with predictable touch, keyboard, back, rotation, tablet, dark/light, font-scale, and accessibility behavior.
6. Retain official remote pairing as a first-class connection mode.
7. Verify every release-critical path with automated tests and real emulator runs.
8. Keep credentials and project data private; no analytics or telemetry.

### 3.2 Non-goals for the first release

- Root-only access to arbitrary protected Android system paths.
- Bypassing Android scoped storage or sandbox restrictions.
- Running x86_64-only development tools on ARM64 without an appropriate package.
- Claiming feature parity with desktop features that require unavailable OS services.
- Shipping a fake local agent or hard-coded model responses.
- Modifying upstream repositories; this workspace is a separate fork.

## 4. Personas and user stories

### 4.1 Mobile developer

- As a mobile developer, I can open a project folder and ask OpenCode to inspect and modify it on my phone.
- As a mobile developer, I can review a proposed diff before accepting it.
- As a mobile developer, I can approve or deny each privileged tool action.
- As a mobile developer, I can switch between Build and Plan agents.
- As a mobile developer, I can run a terminal command and see output while the screen is locked.

### 4.2 Existing OpenCode user

- As an existing user, I can pair with my desktop OpenCode server and continue the same workflow.
- As an existing user, I can configure my own provider and use OpenCode's available free models where offered.
- As an existing user, my sessions and configuration remain compatible with OpenCode V2.

### 4.3 Power user

- As a power user, I can edit `opencode.jsonc`, add MCP servers, install plugins, and manage agents/skills.
- As a power user, I can inspect runtime health, logs, version, ABI, and storage use.
- As a power user, I can import/export project data and clear runtime caches safely.

## 5. Functional requirements

### 5.1 Local runtime — Must

- **FR-LOCAL-01:** Detect supported ABI and install/verify the matching OpenCode runtime.
- **FR-LOCAL-02:** Launch the runtime as a child process bound only to `127.0.0.1` on an allocated loopback port.
- **FR-LOCAL-03:** Generate a strong per-install server credential; never expose the server to LAN by default.
- **FR-LOCAL-04:** Perform `/api/info` health and identity checks before connecting the client.
- **FR-LOCAL-05:** Keep the server in a foreground service while work is active, with a persistent notification and wake lock.
- **FR-LOCAL-06:** Recover cleanly after process death, app restart, low memory, and network changes.
- **FR-LOCAL-07:** Support graceful stop, force stop, restart, runtime update, checksum verification, and rollback.
- **FR-LOCAL-08:** Persist sessions/config under app-private canonical paths.
- **FR-LOCAL-09:** Provide install progress, actionable failures, logs, retry, and copyable diagnostics.

### 5.2 Projects and files — Must

- **FR-FILE-01:** Select folders through Android Storage Access Framework (SAF).
- **FR-FILE-02:** Persist URI permissions across restarts.
- **FR-FILE-03:** Browse, search, preview, create, rename, move, copy, and delete files within granted trees.
- **FR-FILE-04:** Support app-private workspaces without any storage permission.
- **FR-FILE-05:** Request `MANAGE_EXTERNAL_STORAGE` only as an optional power-user mode; SAF remains the default.
- **FR-FILE-06:** Never escape a granted tree through path traversal or symlink resolution.
- **FR-FILE-07:** Show clear copy when a requested path is outside the granted workspace.
- **FR-FILE-08:** Import shared files from the Android share sheet with size/type validation.

### 5.3 Agent experience — Must

- **FR-AGENT-01:** Render streaming assistant text, reasoning, tool calls, errors, compaction, and completion.
- **FR-AGENT-02:** Send, stop, retry, queue, steer, edit, copy, and quote messages.
- **FR-AGENT-03:** Display pending permission requests with exact tool, command, path, and diff context.
- **FR-AGENT-04:** Display and submit OpenCode form requests.
- **FR-AGENT-05:** Switch models/agents and show context usage and cost where the provider supplies it.
- **FR-AGENT-06:** Support attachments from camera, gallery, files, clipboard, and share sheet.
- **FR-AGENT-07:** Autocomplete files, agents, skills, and commands.
- **FR-AGENT-08:** Support subagent navigation and session family relationships.

### 5.4 Sessions — Must

- **FR-SESSION-01:** List, search, rename, archive, unarchive, and delete sessions.
- **FR-SESSION-02:** Group sessions by project and show running/unread state.
- **FR-SESSION-03:** Restore session state after process death.
- **FR-SESSION-04:** Export a session as Markdown or JSON.
- **FR-SESSION-05:** Reconnect SSE and reconcile from authoritative REST snapshots.

### 5.5 Configuration — Must

- **FR-CONFIG-01:** Provider connect/disconnect and API-key storage using Android Keystore-backed encrypted storage.
- **FR-CONFIG-02:** Model catalogue and defaults from the server/models database.
- **FR-CONFIG-03:** Global and project `opencode.jsonc` editing with schema-aware validation.
- **FR-CONFIG-04:** MCP server add/edit/remove/connect/auth status.
- **FR-CONFIG-05:** Agent, skill, command, plugin, permission, formatter, and LSP status screens.
- **FR-CONFIG-06:** Theme, font, language, motion, notification, and privacy settings.

### 5.6 Remote mode — Must

- **FR-REMOTE-01:** Pair by QR, pairing link, or manual server address.
- **FR-REMOTE-02:** Support Basic auth, custom headers, HTTPS, LAN, and supported overlay networks.
- **FR-REMOTE-03:** Verify server identity and preserve official redirect/security behavior.
- **FR-REMOTE-04:** Switch between local and remote servers without losing drafts.

### 5.7 Toolchain — Should

- **FR-TOOL-01:** Bundle or install a minimal shell, git, ripgrep, and core utilities.
- **FR-TOOL-02:** Support package installation through a controlled resolver.
- **FR-TOOL-03:** Route commands through an Android-aware shell wrapper.
- **FR-TOOL-04:** Provide a real PTY terminal view with key bar, scrollback, copy, and job control.
- **FR-TOOL-05:** Keep package operations resumable and verified.

### 5.8 PC-parity control plane — Must

- **FR-PC-01:** Provider management must support OpenCode Go/API-key sign-in, custom OpenAI-compatible providers, model definitions, enable/disable, and secure credential storage.
- **FR-PC-02:** Session Goals must support create, view, pause, resume, clear, status/reason/rounds, and live `rpc.opencode.goal.changed` updates through the real `opencode.goal` plugin.
- **FR-PC-03:** Reasoning/thoughts must render from real model output with user controls for show/hide, collapsed/expanded details, and live streaming.
- **FR-PC-04:** Tool activity must support PC-like grouping and per-category collapse/expand behavior.
- **FR-PC-05:** MCP servers must support list, add, edit, remove, connect/disconnect, OAuth/device sign-in, status, and error recovery.
- **FR-PC-06:** Skills must support browse, inspect, enable/disable where supported, and composer mention/attachment.
- **FR-PC-07:** Settings must expose Providers, MCPs, Skills, Goals, reasoning/thoughts, tool grouping, and advanced configuration directly rather than hiding them only in Developer tools.
- **FR-PC-08:** Every control must use real OpenCode V2 APIs and persist server-side where the PC client does.

### 5.8.1 First-install reliability — Must

- **FR-INSTALL-01:** A clean install must reach a usable local session without downloading the OpenCode server.
- **FR-INSTALL-02:** Offline startup, denied storage permission, revoked permission, low storage, corrupt extraction, and unsupported ABI must produce honest, actionable states.
- **FR-INSTALL-03:** First-run provider/model setup must explain missing credentials and available free models without shipping secrets or pretending a model is available.
- **FR-INSTALL-04:** Setup must survive force-stop/reboot and preserve user drafts and chosen workspace.
- **FR-INSTALL-05:** Every first-run journey must be tested on physical ARM64 and emulator x86_64 from clean data.

### 5.9 Premium quality — Must

- **FR-UX-01:** No dead controls, placeholder screens, fake data, or silent failures.
- **FR-UX-02:** Every primary flow has loading, empty, error, offline, denied, success, and retry states.
- **FR-UX-03:** All touch targets are at least 48 dp.
- **FR-UX-04:** Support font scaling to 200%, landscape, tablet/foldable, and dark/light themes.
- **FR-UX-05:** TalkBack labels, focus order, announcements, and contrast meet Android accessibility guidance.
- **FR-UX-06:** Motion respects Reduce Motion and never delays direct manipulation.
- **FR-UX-07:** Cold start shows useful content or an honest progress state within 2 seconds.

## 6. Non-functional requirements

- **Security:** loopback-only local server, random credential, no secrets in logs, encrypted credentials, validated URI grants, checksummed runtime/package downloads.
- **Reliability:** 99% successful cold starts in the test matrix after runtime installation; no duplicate server processes; state survives rotation/process recreation.
- **Performance:** streaming first token visible without full transcript redraw; smooth 60 fps scrolling on the target emulator; no ANR in the critical journey suite.
- **Battery:** no indefinite wake lock when idle; foreground service only while work requires it.
- **Storage:** clear runtime/cache accounting; user-initiated cleanup; no unbounded log or attachment growth.
- **Compatibility:** OpenCode V2 REST/SSE contract, documented server-version compatibility matrix.
- **Privacy:** prompts/code go only to configured providers; no analytics, ads, or telemetry.
- **Licensing:** preserve MIT and third-party notices for OpenCode, Bun, fonts, icons, PRoot, and bundled tools.

## 7. Free-model testing policy

The app must not ship credentials. Tests may use:

1. A deterministic local fixture server for unit/UI tests.
2. A real local OpenCode server with a user-authenticated provider for live smoke tests.
3. OpenCode free models when the currently configured account exposes them.

A live model test passes only when it creates a session, sends a prompt, receives streamed output, invokes at least one safe read tool, and completes without client/parser errors. Model availability is reported, never fabricated.

## 8. Release acceptance criteria

The release is acceptable only when all of the following are evidenced:

- `assembleDebug`, `lintDebug`, and all unit tests pass.
- ARM64 and x86_64 runtime smoke tests pass on Android.
- Clean-install, offline startup, denied/revoked storage permission, and runtime-preparation failure recovery pass on physical ARM64 and emulator x86_64.
- Local server starts on loopback, authenticates, streams, executes a safe file-read tool, and stops cleanly.
- SAF project browse/open/edit works and rejects paths outside the grant.
- Permission approve/deny, send/stop/retry, session restore, model switch, attachment, share, and reconnect journeys pass.
- Light/dark, font scale 200%, landscape, tablet width, Reduce Motion, TalkBack, and keyboard flows pass.
- No crash, ANR, dead button, clipped primary content, secret leak, or duplicate server process in the critical suite.
- A release APK is generated and its checksum recorded.

## 9. Success metrics

- First local session can be started in under 60 seconds after runtime installation on the target device.
- 100% of release-critical automated checks pass.
- Zero P0/P1 defects in the final emulator journey run.
- Runtime identity and version are always visible in Settings → Developer.
- Users can complete the core loop without a computer: choose folder → send prompt → review tool/diff → approve → receive result.
