# Tasks and Milestones — OpenCode Android

**Legend:** TODO · IN PROGRESS · BLOCKED · DONE  
**Last updated:** 2026-11-29

## Milestone 0 — Research and planning

- [x] Inspect official OpenCode V2 docs and source.
- [x] Import and inspect the official Android client.
- [x] Inspect Rune, models.dev, native Android/Termux ports, and Horus.
- [x] Prove Bun Android x64 execution on `emulator-5554`.
- [x] Create `prd.md`, `architecture.md`, `rules.md`, `design.md`, `tasks.md`, and `memory.md`.

**Evidence:** research commits and Bun smoke output are recorded in `memory.md`.

## Milestone 1 — Official client baseline

- [x] Import official Android source without changing the fixed module graph.
- [x] Configure the local SDK/JDK without committing machine paths.
- [x] Build and install the debug APK.
- [x] Verify REST/SSE against the real local server.
- [x] Fix cold-start ANRs from synchronous tuning reads and Startup initializers.
- [x] Validate translations across 56 languages; only the pre-existing Danish warning remains.
- [ ] Complete the final full `scripts/check.sh` run after the latest runtime/UI changes.

## Milestone 2 — Native runtime foundation

- [x] Add local runtime code under `:server/runtime`.
- [x] Build OpenCode `2.4.1-android` for x86_64 and ARM64.
- [x] Package extracted JNI executables as `libopencode_server.so`.
- [x] Bind to `127.0.0.1:4099` with a Keystore-backed random password.
- [x] Implement process coordination, foreground service, watchdog, Stop/Restart, and retry UI.
- [x] Add runtime manifest with version, commit, Bun version, ABI, size, and SHA-256.
- [x] Verify bundled runtime size/hash and `/api/info` version before connecting.
- [x] Verify 65 migrations, auth, sessions, file reads, SSE, shell fallback, and a real free model.
- [x] Verify notification Restart/Stop and local-server restart from the UI.
- [x] Replace the lifetime wake lock with startup/active-work wakefulness.
- [ ] Implement downloadable runtime staging, promotion, and rollback.

## Milestone 3 — Workspaces and files

- [x] Start local browsing at shared storage or the private workspace root, never `/`.
- [x] Bound local ancestor navigation to the accessible root.
- [x] Add private workspace creation with validated, collision-safe names.
- [x] Keep app-private runtime/config/session storage.
- [x] Add the optional all-files power-user flow.
- [x] Verify shared-storage browse/open/read on the physical ARM64 phone.
- [x] Verify private workspace creation and selection on the physical ARM64 phone.
- [ ] Add SAF URI grants and a persisted workspace registry.
- [ ] Verify revoked permission and out-of-scope path handling.
- [ ] Verify share-sheet import and limits.

## Milestone 4 — Core agent loop

- [x] Verify session creation and restore after process death.
- [x] Verify streamed assistant text and error rows.
- [x] Verify model picker and actual `opencode/big-pickle` use.
- [x] Verify a real `PING` → `Pong!` UI journey.
- [x] Verify session creation and rename on the physical phone.
- [ ] Verify session Archive/Delete controls.
- [ ] Verify send/stop/retry and explicit Queue long-press controls.
- [x] Verify permission Deny and Allow Once with shell read-back on the physical phone.
- [ ] Verify form requests.
- [ ] Verify agent switching and catalogue controls.
- [ ] Verify attachments and autocomplete.
- [ ] Verify subagent navigation.
- [x] Verify file edit, diff, approval, and written-file read-back on the physical phone.
- [ ] Verify reconnect and authoritative REST reconciliation.

## Milestone 5 — Toolchain and terminal

- [x] Verify real shell fallback through `/system/bin/sh`.
- [x] Verify OpenCode glob/grep fallback without FFF/Parcel watcher.
- [ ] Bundle/install a minimal git, ripgrep, and core-tool set.
- [ ] Add an Android-aware command resolver and package manager.
- [ ] Implement native PTY terminal, key bar, and shell jobs.
- [ ] Test git, file search, and optional Node/Python packages.

## Milestone 6 — Configuration and remote parity

- [x] Preserve the official provider/model/settings client.
- [x] Verify an actual free model without shipping credentials.
- [x] Implement provider auth/credential removal against the real integration/credential API; device verification pending.
- [x] Implement MCP and config editing against the real runtime API; device verification pending.
- [x] Verify manual remote pairing to the real QA host from the physical phone.
- [x] Verify USB host-loopback access through `adb reverse` on the physical phone.
- [ ] Verify QR/link remote pairing.
- [ ] Verify server switching and draft preservation.

## Milestone 7 — Premium UI/UX and accessibility

- [x] Dark mode render review.
- [x] 200% font-scale render review.
- [x] Reduce Motion render review.
- [x] Landscape render review using `adb emu rotate`.
- [x] Tablet/foldable-width render review using `adb shell wm size 1768x2208`.
- [ ] Keyboard/IME review in portrait and landscape.
- [ ] TalkBack, focus order, announcements, and touch-target review.
- [ ] Full-screen audit for clipping, overlap, contrast, and dead controls.
- [ ] Final motion and cold-start performance polish.

## Milestone 8 — Full verification and release

- [x] Complete full Gradle assemble/lint/unit-test verification: `scripts/check.sh` BUILD SUCCESSFUL in 31m57s (735 tasks).
- [ ] Complete the critical emulator journey suite.
- [ ] Repeat background, process-death, notification, and reconnect tests on the final APK.
- [ ] Complete performance, scroll, streaming, and idle-power checks.
- [ ] Verify no secrets in logs or repository.
- [x] Build an unsigned release APK: `app/build/outputs/apk/release/app-release-unsigned.apk`, 156,506,406 bytes.
- [x] Verify APK ABI contents and record SHA-256: `2CB2B330D077384A336066DE8123BDE9ED44BD30849CFC46F7FEE26B422479B1`; x86_64 and arm64-v8a runtime entries match the manifest.
- [ ] Record final screenshots and test evidence.
- [ ] Update root documents and commit on a feature branch.

## Milestone 9 — PC-parity control plane

- [x] Add Goals model/API and live `rpc.opencode.goal.changed` projection.
- [x] Add Goal create/view/pause/resume/clear UI.
- [x] Verify Goal create/pause/resume/clear and live status updates on the physical phone's local runtime.
- [x] Add persistent composer Goal bar with Pause/Stop and Resume/Stop actions.
- [x] Expand slash autocomplete to commands, skills, and subagents; support direct typed slash commands.
- [x] Verify slash palette, direct `/goal`, and floating Goal bar on the physical phone.
- [x] Render reasoning/thoughts from REST and live deltas.
- [x] Add reasoning show/hide and collapsed/expanded settings.
- [x] Add tool grouping and per-category collapse settings.
- [x] Verify reasoning/thoughts and tool-group settings on the physical phone.
- [x] Surface Providers, MCPs, and Skills directly in Settings.
- [x] Add custom OpenAI-compatible provider create/edit/remove with durable config writes.
- [x] Add provider API-key/OpenCode Go sign-in and credential removal.
- [x] Add MCP add/edit/remove, connect/disconnect, status, and durable config writes.
- [x] Add Skills browse/inspect, skill-source add/remove, and Create Skill into the global OpenCode skills directory.
- [x] Validate all new parity strings across 56 languages (English fallback where the translation provider is unavailable).
- [ ] Verify every PC-parity control against local and remote servers.

## Milestone 10 — First-install and offline reliability

- [ ] Clear app data/reinstall on the physical phone and verify the complete first-run onboarding.
- [ ] Repeat first-run onboarding on the x86_64 emulator from a clean install.
- [ ] Verify startup with airplane mode/offline networking; bundled runtime must not require a download.
- [ ] Verify all-files permission denial still allows private workspaces and a local session.
- [ ] Verify permission revocation while the app is backgrounded and recovery on return.
- [x] Convert runtime storage/config/Keystore preparation failures into actionable Failed state; device fault injection still pending.
- [ ] Verify runtime extraction/integrity failure produces an actionable retry, not a crash or silent hang.
- [ ] Verify insufficient-storage and interrupted-extraction cleanup/retry behavior.
- [ ] Verify unsupported ABI/device handling and readable diagnostics.
- [ ] Verify first provider/model selection, missing-key guidance, and free-model availability without shipped credentials.
- [ ] Verify first local session can read a private file and complete a streamed reply.
- [ ] Verify reboot/force-stop during first setup restores to a coherent state.
- [ ] Verify no first-run screen promises features that are unavailable or blocked.

## Current blockers / risks

- Shared-storage and ARM64 runtime behavior are proven on the physical phone; the x86_64 emulator cannot execute ARM64.
- Translation generation cannot use the external provider (payment_required); missing strings were filled from the local repository dictionary with English fallback and validation now exits 0 with warnings only.
- Persistent PTY and a full third-party toolchain are not implemented; shell fallback is real.
- SAF is not yet a native-runtime filesystem bridge. All-files direct mode and private workspaces are the implemented paths.
- No Git remote is configured, so a PR cannot be opened from this checkout.
- Device QA is physical-phone-only through `adb`; the emulator is not used for acceptance testing.
- Every exposed control/action must reach a real server API or real local mechanism; dead UI and dead actions are rejected.

## Latest verification evidence

- Focused regressions are green after each fix: `WireRequestTests`, `ServerDetailsTests`, `AgentFileLoadingTests`, `TraceUploadsTests`, `SharedImageEncoderTests`, and `:app:assembleDebug`.
- Full `scripts/check.sh` failures found and fixed: devtools journal rotation on Windows, slow local media thresholds, sparse-file content-provider test on Windows, and two voice call-log live tests.
- Voice in-progress logs now use NIO atomic move with `REPLACE_EXISTING`; `File.renameTo` silently left the first (empty) snapshot on disk, so later spans and notes never reached a crash-recovery file. Verified by `:feature:voice:testDebugUnitTest --tests '*VoiceCallLog*'` (BUILD SUCCESSFUL).
- Translation validation exits 0 with 4225 untranslated warnings (English fallback).

## ZCode-inspired transcript polish

- [x] REA-analyzed ZCode's message streaming, reasoning disclosure, tool grouping and file-change presentation with retained evidence.
- [x] Added file-change cards (Created/Edited/Deleted, +added/−removed, compact unified diff, disclosure, file open).
- [x] Focused model tests and transcript compile pass; translations validate with English fallback.
- [x] Emulator smoke QA on the final debug build: free model created `QA.txt`; the card showed Created, +1, the unified diff, Show change, and the file open action.

## Next actions

1. Final `scripts/check.sh` green run is complete.
2. Install the final debug APK on the physical ARM64 phone for a short smoke QA; no emulator ADB QA.
3. Restore the phone config, remove QA reverse mappings, and stop the host MCP QA server. (Reverse mappings and MCP server are already cleaned.)
4. Update evidence in `memory.md` and commit on `feature/local-first-runtime`.
