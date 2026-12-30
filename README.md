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
  <a href="../../releases/tag/v1.2.6"><img src="https://img.shields.io/badge/release-v1.2.6-blue" alt="Release"></a>
  <img src="https://img.shields.io/badge/license-MIT-green" alt="License">
</p>

---

## What this is

FlashCode is a native Android client for [OpenCode](https://github.com/anomalyco/opencode). It is **not** a web wrapper and **not** a mock chat UI: the APK bundles the official OpenCode V2 server as a JNI executable, starts it on `127.0.0.1:4099`, and talks to it through the real REST/SSE API. Sessions, tools, providers, models, permissions, goals, skills, MCP and subagents are the server's — rendered with an Android-native UI.

It starts offline, including in airplane mode. No account, cloud relay or companion desktop is required.

> This is an independent local-first build based on the open-source [`anomalyco/opencode-mobile`](https://github.com/anomalyco/opencode-mobile) Android client. It is not an official upstream release.

## Highlights

| | |
|---|---|
| **Real engine** | OpenCode V2 (`2.4.1-android`) bundled for `arm64-v8a` and `x86_64`; SHA-256 verified at startup. |
| **Local-first** | Works in airplane mode. No sign-in, no relay, no telemetry from the agent loop. |
| **Full tool surface** | Reads, writes, edits, greps, globs, shell fallbacks, inline diffs and file previews, question forms, todos, skills, MCP and MCP Apps, goals, and real `rpc.opencode.goal` APIs. |
| **Agent controls** | Agent/model pickers, slash palette, provider setup, custom providers, permission prompts, reasoning display controls, transcript verbosity with per-detail Expanded/Collapsed choices at High, and inline tool disclosure. |
| **Subagents** | Real `task` tool runs, live background-work capsule and panel, pushed subagent pages with predictive back. |
| **Android-native UI** | Antigravity-inspired dark visual refresh: near-black canvas, graphite rounded cards, Outfit display titles with airy Inter body copy at Antigravity’s lighter weight ladder, circular send/voice controls and blue accents. Empty New Session opens on Antigravity’s near-black-to-midnight-navy gradient with FlashCode’s new neon chevron-and-bars logo centred in a glow (also the launcher, splash, onboarding, notification, widget and connection-screen mark), a time-aware “Evening, Ali” Outfit greeting, “What should we work on?” subtitle, Antigravity-style project pills (`home` + `All Projects`), and a navy translucent, hairline-bordered “Ask anything, @ to mention, / for actions” composer. The model picker is a raised round capsule with a coloured sparkle, compact model name and reasoning level (for example “DeepSeek V4.1 Max”) and no chevron; the Build/Plan agent now lives in Settings › Agent rather than the prompt box. Settings uses Antigravity’s deeper #070708 canvas, #131317 graphite cards, compact 48 dp rows with centered titles and circular back/X controls; Resonance onboarding layers a midnight-blue backdrop, a 30 sp Outfit Bold heading, graphite numbered step cards, a bordered dark-glass capsule CTA and a top-right glass Cancel pill. Edge-to-edge Compose, phone-portrait layout, adaptive window layouts, TalkBack, system back, 48 dp targets, font scaling, share-sheet import, voice calls, in-app browser and media viewer all stay FlashCode-native. |
| **Release-ready** | R8-minified APK, baseline profiles, locale filters for 50 languages, pinned runtime manifest. |

## Architecture

```mermaid
flowchart LR
  UI["Compose UI<br/>sessions · transcript · composer · drawer"] --> Store["TCA-style Store<br/>Reducer / Effect / scoped children"]
  Store --> Client["OpenCodeClient<br/>REST + SSE + retry"]
  Client --> Svc["Local server<br/>127.0.0.1:4099<br/>libopencode_server.so"]
  Svc --> Work["Workspace<br/>app-private or all-files"]
  Store --> Shared["Shared keys / DataStore<br/>settings · secrets"]
  Store --> Deps["Dependency clients<br/>Clock · Uuid · Haptics · AppLog"]
```

The module graph is acyclic: `:app` → feature modules → `:server` → `:core`. State is immutable, actions are sealed interfaces, durable state and cancellable I/O live in reducers, and composables receive immutable values plus action lambdas. See [architecture.md](architecture.md) and [design.md](design.md).

## Feature tour

- **Sessions drawer** — Home, Archive, Search, Catch Up, pin/mute, rename, export, fork, compact, goal, session media, session info.
- **Transcript** - bottom-anchored streaming with live auto-follow when at the end (and no auto-scroll while reading higher up), expanded thinking between folded tool-run summaries with per-tool counts (for example “3 edits, 1 write, 1 shell, 3 searches”), inline viewed images at the exact tool that saw them, folded inline diffs, written-file and script previews, question forms with selectable options, verbosity levels (Low, Medium, High with separate Expanded/Collapsed selectors for Shell commands, Edits and Thoughts), and RTL layouts.
- **Simply** - a pill beside the composer's activity capsules opens a dedicated observer page with its own model-written plain-language updates every 30 seconds while work is active, plus a final update when the run settles. Simply calls the session's transient generate endpoint without a model override, so the bundled runtime uses the session's own selected model and agent. Its first update on an old, long session explains the user's goal, what is done, and what is happening now; later updates cover only new activity. Updates follow the user's own language/script (including Hinglish and Roman Urdu). While the session is idle Simply stays silent with no timer polling and wakes only for genuinely new work (a stable activity tail ignores row/tool IDs, transcript window size, thinking/display flags and reconnect noise); a settled active run gets one final update. Returning to an unchanged idle session never posts a duplicate "nothing new" message. Empty model replies are retried twice with a stricter plain-text prompt, and while work is still active an exhausted empty attempt stays ready for the next 30-second tick instead of leaving a dead error card. Simply remembers unread updates while its page is closed, and its settled history and unread count survive switching sessions and app relaunches, so returning shows the old updates and appends only new ones.
- **Composer** — + attachments, agent/model chips, slash commands, skills, subagents, dictation, image/file import, keyboard-preserving menus.
- **Settings** - Connections for provider accounts and API keys/OAuth (the duplicate Providers row is removed), custom providers (Experimental > Server Details), MCP servers, skills CRUD, global skills, themes, appearance, language, sessions options, experimental flags, What's New and **Check for Updates**. Runtime updates, command-line tools and shared folders live under **Developer › Runtime & tools › Local Engine** instead of cluttering the main Settings page.
- **Servers** — Resume or switch to the bundled server with **Use on This Phone**, even after removing its saved entry; switching to it starts or restarts the local engine before probing it.
- **Surfaces** - Resonance onboarding with a **Desktop / CLI / Phone** source picker (Phone shows its steps and **Use on This Phone** action), home-screen widgets (Ask, Needs You, Sessions), keyboard shortcuts, and tablet layouts.
- **Voice & media** — agent voice calls, call log, audio playback, in-app browser, full-screen media viewer with drag-to-dismiss, video first-frame previews.

## Quick start

Download the installable APK from [Releases](../../releases/tag/v1.2.6), or build from source.

```powershell
adb install -r flashcode-v1.2.6.apk
adb shell am start -n ai.flashcode.android/ai.opencode.app.MainActivity
```

The first launch extracts and starts the local engine. App-private workspaces need no permission; grant all-files access only if you want FlashCode to work in shared storage.

## Build from source

Requirements: **JDK 17**, **Android SDK 37**, and **Bun 1.4.5** to rebuild the bundled runtime.

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:assembleRelease

# Rebuild both bundled runtimes from the pinned upstream commit
.\scripts\build-runtime.ps1
```

Outputs: `app/build/outputs/apk/debug/app-debug.apk` and `app/build/outputs/apk/release/app-release-unsigned.apk`.

Runtime binaries are generated into `server/src/main/jniLibs/<abi>/libopencode_server.so` and are intentionally not committed. `server/src/main/assets/opencode-runtime.json` pins the version, ABI, size and SHA-256; startup verifies the binary and `/api/info` before connecting.

## Verification

```powershell
# Canonical check (Git Bash on Windows)
& 'C:\Program Files\Git\bin\bash.exe' scripts/check.sh

# Runtime integrity
python3 scripts/verify-runtime.py
```

All modules pass the JVM unit suite with `gradlew.bat testDebugUnitTest` (3,982 tests: 0 failures, 4 opt-in live-server checks skipped). Device evidence for the original local-first build is recorded below; the upstream-sync release is verified by unit tests and APK builds.

On-device evidence on `emulator-5554` (Android 35, 1080×2400, 420 dpi):

- Offline/airplane-mode startup with the local runtime alive.
- Notification permission, background revocation, process death and reconnect.
- Share-sheet import, archive/delete/unarchive, slash palette, + menu, agent switching.
- Free-model write producing a file-change card with `Created`, `+1`, diff, `Show change` and `Open QA.txt`.
- Live `question` form and live `task` subagent runs.
- TalkBack focus navigation, all clickable nodes ≥ 48 dp, landscape and 1.3× font-scale visual review.
- Cold start `TotalTime 4784 ms`; idle CPU ~3.1% (software-rendered emulator).

Full evidence and decisions live in [tasks.md](tasks.md) and [memory.md](memory.md).

## One production app

FlashCode ships as a single Android app: package `ai.flashcode.android`, label FlashCode, and the production launcher icon. There is no dev/beta flavor, no separate dev package, no DEV launcher icon and no rolling pre-release. Debug builds for local development use the same production application ID, icon and update channel; CI does not publish them.

The in-app updater checks the latest stable GitHub release on launch and accepts only a `flashcode-v*.apk` asset with a SHA-256 digest. Runtime updates read the single production `runtime-manifest.json`.

## Release artifact

**FlashCode v1.2.12** - `flashcode-v1.2.12.apk`, 160,044,592 bytes, SHA-256 `4F1C729976BD0D0BF76033D18850D43F7E69DD7953C2B9DD65BA0EA60D6A1310` (versionCode `128`, versionName `1.2.12`). **Settings › Connections › Add Provider** now offers **Add Custom Provider** and a Custom Providers section with saved providers (model count and edit on tap), reusing the Server Details editor and shared validation/payload builder; saving persists the OpenAI-compatible provider on the server and refreshes the list, and search filters custom providers alongside built-in ones. Includes all v1.2.11 AI Agent Groups, v1.2.10–v1.2.9 session polish and v1.2.8–v1.2.6 Antigravity work.

**FlashCode v1.2.11** - `flashcode-v1.2.11.apk`, 160,036,400 bytes, SHA-256 `68BAFABADA2087446E34CE7FCD1564B9D6C5D01EF3BBEF7B25C6407B9342D9F0` (versionCode `127`, versionName `1.2.11`). AI Agent Groups for any scenario, made human: one speaker at a time with a short natural gap before each reply, typing shown only as the room-header subtitle (“Ayesha is thinking…” / “Hamza is working…”) instead of rows, short in-character WhatsApp-style messages in the user’s language (Roman Urdu, English, Urdu…), distinct personas that avoid two-person ping-pong loops and bring quieter friends in, and a premium session-style pill composer (`+`, borderless input, round send). **Private member DMs:** tap any member in Group Info to open that agent’s own DM inbox; read the private 1:1 chats it has with teammates, pick a recipient and write as that agent — the message is stored and delivered as theirs, they own it completely, reply privately, and keep the conversation going between themselves while the user can chime in at any time. DM threads persist across restarts, never appear in the group room, and a ghostwritten DM resumes a turn-limit pause. New Group keeps the “What should the team do?” prompt, “Team Group” placeholder, optional **No project** folder and Full-Auto default with model pickers loaded from the server catalog; Group Info shows **Private Chats** and **Open Session** per member. Also fixes the session viewport: once the New divider has been seen and the reader is at the newest rows, later streamed messages or tool calls no longer pull the list back up to the divider. Includes v1.2.10 Agent Groups and all prior Antigravity session polish.

**FlashCode v1.2.6** - `flashcode-v1.2.6.apk`, 159,737,392 bytes, SHA-256 `6E6C095A41460D2611EE20C4BB3CD59B0E293E6D35B4DD5B1AE1B05806101BD8` (versionCode `116`, versionName `1.2.6`). New cyan→blue→violet→orange neon FlashCode logo applied across hero, onboarding, adaptive/themed launcher and splash icons, notifications, voice-call notification, widgets and connection screen; onboarding Cancel moved to the true top-right Skip position. Update banner now labels the action **Install**, shows a circular loading spinner on the button while the system installer is open, and stays visible until the user taps X or the app is actually updated (cancelling the installer returns to Ready/Install). Includes v1.2.5 Settings scrolling fix and all prior Antigravity UI work.

**v1.2.5** - `flashcode-v1.2.5.apk`, 159,327,568 bytes, SHA-256 `37AE7A44D85A96A718C500596D1FE07610DAFB689319237E97D17D1B368C814A` (versionCode `115`, versionName `1.2.5`). Restores scrolling on every compact-header Settings page by attaching Material's collapsible large-top-bar nested-scroll connection only where that bar is actually drawn; Settings root now scrolls down to Experimental/Developer/version and Sessions scrolls to its footer. Includes all v1.2.4 new-session UI and agent-setting changes.

**v1.2.4** - `flashcode-v1.2.4.apk`, 159,327,568 bytes, SHA-256 `7F24CD6F45B8A2712AFE8D2230626E5AF4B0A8966172BBE92BEEE401F8259069` (versionCode `114`, versionName `1.2.4`). Green build of the Antigravity new-session pass: FlashCode's own logo centred in a blue glow over the near-black-to-midnight-navy backdrop, time-aware “Evening, Ali” greeting with “What should we work on?”, navy-glass project capsules (`home` + `All Projects`), navy translucent composer with visible hairline and no black container behind it, round model capsule with coloured sparkle + compact model name + reasoning level (e.g. `DeepSeek V4.1 Max`) and no chevron, and the Build/Plan agent selector moved from the prompt box to Settings › Agent. Also fixes agent-list refresh after the chip removal (`AgentSelectionComposerTests`).

**v1.2.3** - `flashcode-v1.2.3.apk`, 159,327,568 bytes, SHA-256 `DA203104DEF722F1D8EE7E63CC860D88D61F7C4254B2832557364F6BCE678C04` (versionCode `113`, versionName `1.2.3`). Same UI changes as v1.2.4 before the `AgentSelectionComposerTests` regression fix; superseded by v1.2.4.

**v1.2.2** - `flashcode-v1.2.2.apk`, 159,327,512 bytes, SHA-256 `217C2044A15F75A05E2B1F1E396FC533E6BFEA03EA83BE5D2868A8B01E468101` (versionCode `112`, versionName `1.2.2`). Side-by-side Antigravity new-session pass: FlashCode's own logo centred in a blue glow over the near-black-to-midnight-navy backdrop, time-aware “Evening, Ali” greeting with “What should we work on?”, navy-glass project capsules (`home` + `All Projects`) replacing the full-width rows, navy translucent composer with visible hairline and no black container behind it, round model capsule with coloured sparkle + compact model name + reasoning level (e.g. `DeepSeek V4.1 Max`) and no chevron, and the Build/Plan agent selector moved from the prompt box to a new Settings › Agent page. Includes all v1.2.2 palette, Settings density, onboarding and test fixes.

**v1.2.2** - `flashcode-v1.2.2.apk`, 159,327,512 bytes, SHA-256 `217C2044A15F75A05E2B1F1E396FC533E6BFEA03EA83BE5D2868A8B01E468101` (versionCode `112`, versionName `1.2.2`). Antigravity deep comparison pass: sampled dark palette (#111115 home/session, #1D1E24 raised tiles, #070708 settings canvas with #131317 cards, zinc secondary type, #2F71E3 action blue), compact 48 dp Settings rows, new-session near-black-to-midnight-navy backdrop with softer blue bloom, and premium Resonance onboarding with midnight-blue backdrop, 30 sp Outfit Bold heading and bordered dark-glass CTA. Includes the OFL Outfit display font (v1.2.1) and fixes the stale floating-call sheet radius assertion exposed by v1.2.1’s CI.

**v1.2.1** - `flashcode-v1.2.1.apk`, 159,327,512 bytes, SHA-256 `C76227CF755A2A575FBD13A2B4DD0A36EFFEF9C0BDF23055E6F62FC27C9224FB` (versionCode `111`, versionName `1.2.1`). Antigravity comparison pass: OFL Outfit display font + lighter Inter weight ladder (280/350/450/550/650/780), compact centered Settings titles with circular back/X, darker graphite raised controls, and premium Resonance onboarding with graphite numbered step cards, capsule CTA and top-right Cancel pill. Restores the 13/18 footnote baseline for code blocks (fixes v1.2.0’s MarkdownBlockTests failure).

**v1.2.0** - `flashcode-v1.2.0.apk`, 159,270,036 bytes, SHA-256 `4E509DAAC1E322FA4A4940CC32CE08DEC26F6DE7C0A2235F91FCD5306088AECB` (versionCode `110`, versionName `1.2.0`). Antigravity-inspired visual refresh with all FlashCode functions unchanged: near-black canvas, graphite rounded cards, airy Inter typography, blue selection/links, circular composer controls, large 26 dp rounded “Ask anything, @ to mention, / for actions” composer, New Session welcome hero (“Good to see you. What’s next?”), rounded suggestion cards and restyled graphite Settings rows with chevrons. New installs default to dark; existing appearance options stay available.

**v1.1.8** - `flashcode-v1.1.8.apk`, 159,265,940 bytes, SHA-256 `D5EE187AFC0E9B53F255669ADF2925FCBC0B686683AF39C49E2CFEDBA06B3BB2` (canonical Simply activity detection stops repeated idle updates; bounded retries recover empty model replies).

**v1.1.7** - `flashcode-v1.1.7.apk`, 159,261,844 bytes, SHA-256 `D546F96D148181239E2DCCF9DBB4AC4A0220699A253A4AA43963D4E462FE243A` (Simply uses the session's own selected model and agent; update history, unread count and last settled state survive session switches and relaunches).

**v1.1.6** - `flashcode-v1.1.6.apk`, 159,257,748 bytes, SHA-256 `BC274328FCAD03BB8E9A2EEA86A63994B0E65A179C9E9A16C56DA7497A5DDD4A` (Simply observer pill/page with same-language updates, active-run cadence, idle silence and opening summary for old sessions; live transcript follow for streamed thoughts and growing rows).

**v1.1.5** - `flashcode-v1.1.5.apk`, 159,224,980 bytes, SHA-256 `8375339EAE2EA03A1D6E9E2F696F1AF434F3C7FCB4A314C98605FD760F557413` (bundled server renamed to **This Phone** with migration, and aligned Phone source tab layout).

**v1.1.4** - `flashcode-v1.1.4.apk`, 159,224,980 bytes, SHA-256 `C705871465CAC1F2F9D71379084B41380263E55E2547CA6F1CF3730E9C653DF2` (updater rechecks on foreground and Settings **Check for Updates** row).

**v1.1.3** - `flashcode-v1.1.3.apk`, 159,224,980 bytes, SHA-256 `CAFBEAACCCA74D58FA8B4058193AB136D35B5ED139EC7BAC86BCDB3B2B4B4AC4` (Desktop/CLI/**Phone** source picker with Phone steps and action; composer keyboard listener reliability).

**v1.1.2** - `flashcode-v1.1.2.apk`, 159,220,884 bytes, SHA-256 `078B9985C52E987D25E8C352F5FEF343ABC4041D4FD44B090826BA9B0AADCC8`. Folded tool-run summaries with per-tool counts after each thought, inline viewed images, removed the duplicate Providers row in favor of Connections, and made switching or re-adding **On this phone** start the local engine reliably.

**v1.1.1** - `flashcode-v1.1.1.apk`, 159,241,364 bytes, SHA-256 `C6BCBC2C0AC80E88C3040B83C277DE58DB9D9DC69A985F587FCF48CDBE6AF9DC` (Local Engine settings page, High-verbosity selectors, Show Thinking removed, portrait lock).

> **Signing key notice:** v1.0.0 was signed with the original local-first key, which is no longer available on the build machine. v1.1.1 is signed with a new FlashCode production key. Uninstall FlashCode v1.0.0 once before installing v1.1.1 or newer; future updates signed with the new key install in place.

To sign your own build instead:

```powershell
apksigner sign --ks my-release.jks --out flashcode-signed.apk app\build\outputs\apk\release\app-release-unsigned.apk
```

## Known limitations

- The full upstream-sync build is verified by unit tests and APK assembly; physical-device QA of the new features is still pending.
- Remote-server parity needs a real remote server.
- Frame-time and idle-power numbers from earlier builds are emulator-bound.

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
