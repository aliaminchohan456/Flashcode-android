# Tasks and Milestones — OpenCode Android

**Legend:** TODO · IN PROGRESS · BLOCKED · DONE  
**Last updated:** 2026-12-25

## Milestone 27 — Antigravity-inspired UI refresh, v1.2.0 (2026-12-25)

- [x] Studied the reference app Yhoanes/antigravity-android (official app session/connected/Settings screenshots, workspace subagents, host dashboard) as visual direction only; implemented an original Compose refresh without copying reference code/assets/branding or changing any FlashCode feature/flow.
- [x] Default palette (`BrandPalette` / OpenCode theme): near-black canvas `#08090B`, graphite `groupedCard/userBubble #181B21`, strong surface `#252A33`, bright type `#F1F3F5`, white primary/send accent `#F4F6F8`, blue selection/signal/focus (`#4C8DF6`, `#79A9FF`, link `#8AB4FF`), updated light counterpart, syntax/diff colors; new installs default to Dark (`ThemeSharedKeys.appearanceColorScheme`) while Appearance options remain.
- [x] Soft radii: `OpenCodeRadius` xs 6 / sm 10 / fill 14 / control 20 / card 24 / tile 16 / panel 24 / sheet 28; Material shapes and `OpenCodeShapes` mapped accordingly. Typography: Inter axis 400/500/600/700; largeTitle 30/38 normal, title1 26/32 normal, title2 22/28 medium, title3 19/26, headline 17/24, body 16/25, callout 16/23, subheadline 15/22, footnote 13/19.
- [x] Session composer (`ComposerTunables` and voice `ComposerMetrics`): 26 dp rounded card, 16 dp side margin, 8 dp inner padding, 18 dp expanded top inset, 14 dp row gap, circular send/voice control. Placeholder now `Ask anything, @ to mention, / for actions`.
- [x] Empty New Session home (`DraftWelcomeView`): quiet rounded Sparkles brand tile with dark gradient, subtle blue radial bloom, large centered greeting `Good to see you. What’s next?` in upper-middle; hidden for real sessions/inert Catch Up previews.
- [x] Starter prompts (`StarterPrompts.kt`): rounded 20 dp graphite suggestion cards with blue sparkle tile, chevron and medium callout text; same actions/tags/accessibility.
- [x] Settings (`SettingsRows.kt`): graphite rounded cards inherited from tokens, white leading icons, muted section headers, blue links/selection, chevrons on navigation rows; all pages/values unchanged.
- [x] Verification: `:core:testDebugUnitTest` (ThemePaletteTests adjusted palette swatches pass), `:app:testDebugUnitTest`, `:feature:settings:testDebugUnitTest`, `:feature:session:testDebugUnitTest --tests BackgroundWorkTests.simply*`, `:app:assembleDebug`; live WSA debug QA with screenshots: home hero/composer, real Hinglish session transcript/bubble/Simply capsule/composer, drawer and Settings graphite cards all rendered correctly on 416×810.
- [x] Built and verified signed production `flashcode-v1.2.0.apk`: 159,270,036 bytes, SHA-256 `4E509DAAC1E322FA4A4940CC32CE08DEC26F6DE7C0A2235F91FCD5306088AECB`, versionCode `110`, versionName `1.2.0`, v3 signed by `CN=FlashCode Production`, zipalign passed, portrait manifest verified. Signed release installed fresh on WSA and launched (`versionName=1.2.0`, `versionCode=110`) with the new hero/placeholder visible.
- [ ] Publish `v1.2.0` (main, tag, GitHub latest), verify API digest/size and CI green.

## Milestone 26 — Simply idle silence and empty-reply recovery, v1.1.8 (2026-12-25)

- [x] Diagnosed repeated idle Simply messages after returning from another session: the old signature included `state.items.size`, volatile row/tool IDs and busy/hasBackgroundWork/thinking progress flags. Reloading the same transcript (different IDs, prepended rows, Show Thinking toggles, notices/model rows, busy flips) changed the signature and looked like new activity, so every return generated another "nothing new" update.
- [x] Replaced it with canonical `v2:` activity signature: last 6 real work items (UserText/UserImages/UserFiles, AssistantMarkdown, Tool name/status/input/output/error, RunError, Compaction) hashed by stable content only. Ignored row IDs, tool/call IDs, transcript window size/count, Reasoning/Notice/Info/ModelSwitch display rows, and busy/background flags.
- [x] Added `SimplyState.lastBusy` (persisted as `PersistedSimplyState.lastBusy: Boolean?` for backward-compatible decoding). `lastSignature`/`lastBusy` update only on a settled non-empty success; in-flight snapshots keep the previous settled pair. Waking while idle requires changed canonical activity OR `lastBusy == true` (one final update after an active run settled). Active ticks still report every 30s; active wake fires when a run starts. Legacy v1.1.7 records migrate silently: idle-era save (`false|false|...`) marks current activity covered with no idle call; active-era save allows one final update.
- [x] Empty model replies: auto-retry up to 2 times with `retryEmpty` prompt line requesting plain text/no tools and a final prompt line always requiring plain-text update only. If all attempts are empty while session is active, no red failure card is shown; next 30s tick retries. If idle, failure card + Try Again remains and idle does not auto-loop.
- [x] Regressions: `simplyOnlyWakesForRealNewActivityNotReloadedRowsOrDisplayChanges` (changed IDs/window/tool IDs/thinking/notices/model switch/busy ignored; new message wakes once; repeated identical fresh row counts as new tail), `simplyRetriesEmptyRepliesAndRecoversOrFailsAfterBoundedAttempts` (recover after 2 empties; idle failure after 3 attempts; active exhausted empty stays clean and next tick retries), `legacySimplyHistoryMigratesWithoutAnIdleDuplicateUpdate`, updated busy/settle and snapshot tests.
- [x] Live WSA debug QA: `sleep 42` produced immediate running update, 30s progress update, one final completion update; 37s idle wait produced no extra update. Closed Simply, switched to new session and returned twice: same 4 saved updates appeared immediately with no Reading row/new post both times. Force-stop/cold relaunch: same history with no auto extra update.
- [x] Targeted tests passed: `:feature:session` BackgroundWorkTests `simply*` + family switch, `:feature:composer` SessionStatePersistenceTests, `:feature:drawer` SessionSwitchTests.
- [x] Built and verified signed production `flashcode-v1.1.8.apk`: 159,265,940 bytes, SHA-256 `D5EE187AFC0E9B53F255669ADF2925FCBC0B686683AF39C49E2CFEDBA06B3BB2`, versionCode `109`, versionName `1.1.8`, v3 signed by `CN=FlashCode Production`, zipalign passed, portrait manifest verified. Signed release installed fresh on WSA and launched (`versionName=1.1.8`, `versionCode=109`).
- [x] CI failure email investigation: the screenshot's `main (3c81441)` run `51657683221` (`docs: mark FlashCode v1.1.2 released and verified`, 2026-12-24T20:01Z) was an old failure from `ComposerKeyboardProgressTests.twoFieldsSurviveTheWindowGainingControlOfTheKeys`; it was fixed in v1.1.3 (`e244806b`) and all later main runs including v1.1.7 runs `51685954605` and `51687137058` are green. GitHub emails are automatic workflow-failure notifications for the repo; the latest main commit is green.
- [x] Pushed `main`, `feat/upstream-sync-2026-12`, `fix/simply-history` and `fix/simply-idle-repeat` (`023a2a44`), tagged `v1.1.8`, and published latest stable release `https://github.com/aliaminchohan456/Flashcode-android/releases/tag/v1.1.8`: asset `flashcode-v1.1.8.apk`, 159,265,940 bytes, GitHub API digest `sha256:d5ee187afc0e9b53f255669adf2925fcbc0b686683af39c49e2cfedba06b3bb2` (matches local signed APK, verified from API metadata without downloading). CI run `51746317594` (`check`) completed with `success`.

## Milestone 25 — Simply model and persistent history, v1.1.7 (2026-12-25)

- [x] Confirmed from the bundled runtime's `Session.generate` / `SessionGenerate.generate` implementation that a generate request with no `model` override resolves `context.select(sessionID).session` and the selected agent. `SessionSimply` sends only the prompt to the session-scoped `/api/session/:id/generate` endpoint, so Simply uses the same model the session currently uses.
- [x] Fixed lost Simply history on session switch: `SwitchSnapshot` now carries `SimplyState` (closed page, unread count, settled updates and signature). An in-flight update is normalized to `isUpdating=false` with no signature so it regenerates on return instead of being silently lost. `SessionSwitchTests.simplyHistoryTravelsInTheSessionSnapshot` covers the Home switch snapshot path.
- [x] Fixed family-member switching: `familyPicked` no longer carries the previous session's Simply state; it resets and restores that session's own saved history (`BackgroundWorkTests.switchingFamilyMemberUsesThatSessionsSimplyHistory`).
- [x] Persisted Simply history across relaunch: `PersistedSimplyState` (updates, lastSignature, unread) is stored in the existing per-session record in `composer-state.json`; only settled, non-failed updates overwrite saved history, and older records decode with `simply=null`. `SessionFeature.restorePersistedSimply` and `HomeFeature.seedingSessionSnapshot` restore it on opening/rebuilt screens, including after `Task`. `SessionStatePersistenceTests.simplyHistorySurvivesARelaunchAlongsideTheOtherSessionState` and `BackgroundWorkTests.simplyHistorySurvivesSwitchingSessionsAndRelaunch` cover in-memory + disk paths.
- [x] Live WSA debug QA: generated two Hinglish updates during/following `sleep 25`; closed Simply, opened a new session, returned to the session and opened Simply: both old updates appeared immediately with no Reading row and no additional model call. After force-stop and cold relaunch, opening Simply showed the saved update with no auto-generated duplicate; a new Hinglish message then produced one unread update that appended to the old card rather than replacing it.
- [x] Targeted tests passed: `:feature:composer:testDebugUnitTest --tests SessionStatePersistenceTests`; `:feature:session:testDebugUnitTest` Simply and family-switch tests; `:feature:drawer:testDebugUnitTest --tests SessionSwitchTests`.
- [x] Built and verified signed production `flashcode-v1.1.7.apk`: 159,261,844 bytes, SHA-256 `D546F96D148181239E2DCCF9DBB4AC4A0220699A253A4AA43963D4E462FE243A`, versionCode `108`, versionName `1.1.7`, v3 signed by `CN=FlashCode Production`, zipalign passed, portrait manifest verified. Signed release installed on WSA and launched on fresh app data (`versionName=1.1.7`, `versionCode=108`).
- [x] Pushed `main`, `feat/upstream-sync-2026-12` and `fix/simply-history` (`d857847d`), tagged `v1.1.7`, and published latest stable release `https://github.com/aliaminchohan456/Flashcode-android/releases/tag/v1.1.7`: asset `flashcode-v1.1.7.apk`, 159,261,844 bytes, GitHub API digest `sha256:d546f96d148181239e2dccf9dbb4ac4a0220699a253a4aa43963d4e462fe243a` (matches local signed APK, verified from API metadata without downloading). CI run `51685954605` (`check`) completed with `success`.

## Milestone 24 — Simply observer, live auto-follow and v1.1.6 (2026-12-25)

- [x] Added a **Simply** capsule beside existing activity capsules above the composer (root sessions only) with unread count in accessibility and an accent dot.
- [x] Tapping Simply opens a dedicated page like a subagent chat: back control, title/subtitle, update cards rendered as Markdown, working indicator, retry on failure, auto-scroll to newest update. Updates accumulate while the page is closed.
- [x] Simply uses its own one-shot model calls (`client.generate`) over the main session context plus a digest of recent user/assistant messages, private thinking, tool calls and results. The main model is never prompted to write Simply updates. Prompt enforces the user's language/script (Hinglish, Roman Urdu, etc.), with no mixing from other scripts. First update fetches up to 80 messages and includes earlier user requests from that window, then explains what the user wanted, what is completed and what is happening now/outcome rather than retelling every step; later updates fetch 30 messages and pass prior Simply updates to avoid repetition.
- [x] Update cadence: immediate first update; a Compose timer ticks every 30s only while the main session is busy or has background work; settling a run gives one final update; an idle session has no timer ticks and no model calls. `SimplyWake` fires when a run starts, settles, or idle content changes; `simplySignature` includes busy state so starting/settling counts as new content. First live WSA QA with the real local model showed Hinglish updates for old summary, running `sleep 30` shell and completion, plus immediate wake on a new Hinglish message (pill showed 2 unread updates within ~15s). A third idle "nothing new" update was traced to streaming `inProgress` flags in the signature; those flags were removed and wake logic reworked before final QA.
- [x] Live transcript follow: `TranscriptList` pins the bottom whenever the transcript snapshot's content changes while `scroller.isFollowing` (streamed thoughts/tool rows grow in place). A summary-local toggle keeps the same snapshot and its own row hold; scrolling up, selection or a borrowed drag stops auto-pinning.
- [x] New reducer regressions: `simplyStartsOnTapFollowsUpdatesAndStaysSilentWhileIdle`, `simplyReportsProgressWhileBusyAndSettlingCountsAsNewContent`, and `simplyReadsThoughtsToolsAndKeepsTheUsersLanguage` (digest includes reasoning/tools/earlier requests) pass.
- [x] Built and verified signed production `flashcode-v1.1.6.apk`: 159,257,748 bytes, SHA-256 `BC274328FCAD03BB8E9A2EEA86A63994B0E65A179C9E9A16C56DA7497A5DDD4A`, versionCode `107`, versionName `1.1.6`, v3 signed by `CN=FlashCode Production`, zipalign passed, portrait manifest verified.
- [x] Final debug live QA: immediate Hinglish update while `sleep 45` ran, a 30-second progress update, final update confirming completion and idle state, then 43 seconds of idle with no new update and no working row. Signed release installed fresh on WSA and produced a Hinglish Simply update on first tap.
- [x] Pushed `main` and `feat/upstream-sync-2026-12` (`d18d552d`), tagged `v1.1.6`, and published latest stable release `https://github.com/aliaminchohan456/Flashcode-android/releases/tag/v1.1.6`: asset `flashcode-v1.1.6.apk`, 159,257,748 bytes, GitHub API digest `sha256:bc274328fcad03bb8e9a2eea86a63994b0e65a179c9e9a16c56da7497a5ddd4a` (matches local signed APK, verified from API metadata without downloading). CI run `51680652787` (`check`) completed with `success`.
- [x] Local verification note: full `:feature:session:testDebugUnitTest` is blocked in this environment by the pre-existing Robolectric hang in `ComposerIdentityTests.pushingAndPoppingSubagentKeepsComposerStructuralIdentity`, reproduced unchanged on clean HEAD in a separate temporary worktree. Targeted session tests for this work and full transcript tests pass, and CI runs the complete suite green.

## Milestone 23 — This Phone name, aligned Phone tab and v1.1.5 (2026-12-25)

- [x] Renamed the bundled runtime server from **On this phone** to **This Phone** (`LOCAL_RUNTIME_SERVER_NAME`), including DevTools. Added launch migration for previously saved default-named local entries; custom local names and remote servers are untouched.
- [x] Aligned Phone mode with Desktop/CLI: title, segmented tabs and three steps share the same Y positions; Phone steps shortened to single lines; primary **Use on This Phone** sits at the same position as Scan Code and the Add Server Manually quiet row stays beneath it.
- [x] Verified on WSA with a v1.1.4 → v1.1.5 in-place update: saved entry migrated to **This Phone** in the drawer and Servers page. Measured both tabs via UI dump: title y574–612, tabs y621–681, steps y713/751/789, primary y874, quiet row y944 identical.
- [x] Tests passed: `:app:testDebugUnitTest`, `:feature:settings:testDebugUnitTest` including migration regression.
- [x] Built and verified signed production `flashcode-v1.1.5.apk`: 159,224,980 bytes, SHA-256 `8375339EAE2EA03A1D6E9E2F696F1AF434F3C7FCB4A314C98605FD760F557413`, versionCode `106`, versionName `1.1.5`, v3 signed by `CN=FlashCode Production`, zipalign passed.
- [x] Pushed `main` and `feat/upstream-sync-2026-12` (`7ce2595b`), tagged `v1.1.5`, and published latest stable release `https://github.com/aliaminchohan456/Flashcode-android/releases/tag/v1.1.5`: asset `flashcode-v1.1.5.apk`, 159,224,980 bytes, GitHub digest `sha256:8375339eae2ea03a1d6e9e2f696f1af434f3c7fcb4a314c98605fd760f557413` (matches local signed APK, verified from API metadata without downloading).

## Milestone 22 — Update rechecks and v1.1.4 (2026-12-25)

- [x] Diagnosed missing update bar on v1.1.2: a fresh cold launch of signed v1.1.2 on WSA correctly showed **Update available (1.1.3)**, but `AppUpdateFeature.Action.Check` stayed locked by `checked = true` for the whole process, so an app already open before the release was published never checked again.
- [x] `Action.Check` now runs whenever status is Idle, skips in-flight/download-ready/failed states, and clears stale errors. AppView triggers the check again on every `ON_START` foreground return. Settings now has a **Check for Updates** row wired through Settings/Home delegates to the same check.
- [x] Added reducer regression test for rechecking from Idle, busy-state skips, newer release availability and ignoring older releases. `:app:testDebugUnitTest`, `:feature:settings:testDebugUnitTest`, `:feature:drawer:testDebugUnitTest` passed.
- [x] Built and verified signed production `flashcode-v1.1.4.apk`: 159,224,980 bytes, SHA-256 `C705871465CAC1F2F9D71379084B41380263E55E2547CA6F1CF3730E9C653DF2`, versionCode `105`, versionName `1.1.4`, v3 signed by `CN=FlashCode Production`, zipalign passed, portrait manifest verified. Installed on WSA; Settings showed **Check for Updates** under What's New and tapping it did not crash.
- [x] Pushed `main` and `feat/upstream-sync-2026-12` (`09e01aff`), tagged `v1.1.4`, and published latest stable release `https://github.com/aliaminchohan456/Flashcode-android/releases/tag/v1.1.4`: asset `flashcode-v1.1.4.apk`, 159,224,980 bytes, GitHub digest `sha256:c705871465cac1f2f9d71379084b41380263e55e2547ca6f1cf3730e9c653df2` (matches local signed APK, verified from API metadata without downloading).

## Milestone 21 — Phone source tab and v1.1.3 (2026-12-25)

- [x] Moved **Phone** into the same segmented source picker as **Desktop** and **CLI** in Resonance / Add Server. Phone shows its own title, three numbered steps and a primary **Use on This Phone** action; unsupported devices keep the two-way picker.
- [x] Fixed the CI-only failure in `ComposerKeyboardProgressTests.twoFieldsSurviveTheWindowGainingControlOfTheKeys`: the composer's controllable-insets listener now also honours the requested `isFocused` state, so a field that is about to take focus still asks for the keyboard when the window gains IME control. `:feature:composer:testDebugUnitTest` passes.
- [x] Verified Phone and Desktop tabs visually on WSA debug, tapped **Use on This Phone**, and returned to the On this phone Home.
- [x] Tests passed: `:feature:settings:testDebugUnitTest`, `:app:testDebugUnitTest`, `:feature:composer:testDebugUnitTest`.
- [x] Built and verified signed production `flashcode-v1.1.3.apk`: 159,224,980 bytes, SHA-256 `CAFBEAACCCA74D58FA8B4058193AB136D35B5ED139EC7BAC86BCDB3B2B4B4AC4`, versionCode `104`, versionName `1.1.3`, v3 signed by `CN=FlashCode Production`, zipalign passed, portrait manifest verified. Installed on WSA and positioned at `(1108,33)-(1524,843)` size `416×810`.
- [x] Pushed `main` and `feat/upstream-sync-2026-12` (`40d34c4c`), tagged `v1.1.3`, and published latest stable release `https://github.com/aliaminchohan456/Flashcode-android/releases/tag/v1.1.3`: asset `flashcode-v1.1.3.apk`, 159,224,980 bytes, GitHub digest `sha256:cafbeaaccca74d58fa8b4058193ab136d35b5ed139ec7bac86bcdb3b2b4b4ac4` (matches local signed APK, verified from API metadata without downloading).

## Milestone 20 — Folded tool runs, inline images, cleaner Settings and local server recovery (2026-12-25)

- [x] Transcript: reasoning is rendered as its own expanded/collapsed thought row in order. Consecutive tools/notices after a thought fold into one summary line with per-kind counts in first-use order (for example `3 edits, 1 write, 1 shell, 3 searches`; repeats, script calls, aliases and unknown tools counted); Low and High start folded, Medium lists rows, and tapping a High fold opens rows with Shell/Edits detail per selector. Updated Sessions settings copy.
- [x] Viewed tool images stay visible under a folded run and move under the exact tool row that returned them when expanded; Code Mode script images follow the first row the script becomes.
- [x] Settings root: removed the duplicate **Providers** row; provider accounts/API keys/OAuth stay in **Connections**, while MCP Servers and Skills remain in the server-tools group. Custom providers remain under Experimental > Server Details.
- [x] Fixed "On this phone" switches: saved local server now always goes through `ensureStarted`, keeps the remote Home while starting, arms the switch timeout after ready, and returns to the remote Home with a note if the local engine fails. Local runtime exposes its server credentials even before/without a running process.
- [x] Resonance **Add Server** now offers **Use on This Phone** when the on-device engine is available and not already current, so the local server can be re-added after removing its saved entry (and switches from an open remote Home).
- [x] Tests: `:feature:transcript:testDebugUnitTest`, `:feature:session:testDebugUnitTest`, `:feature:settings:testDebugUnitTest`, `:app:testDebugUnitTest` all green; release build with R8/lint passed.
- [x] Visual QA on WSA: deterministic High transcript showed expanded Thoughts, folded `3 edits, 1 write, 1 shell, 3 searches` and `1 read, 2 searches` lines, row expansion and image under the Read row; Settings root shows Connections then MCP Servers/Skills with no Providers; removing On this phone showed the new Use on This Phone button and tapping it returned to On this phone Home.
- [x] Built and verified signed production `flashcode-v1.1.2.apk`: 159,220,884 bytes, SHA-256 `078B9985C52E987D25E8C352F5FEF343ABC4041D4FD44B090826BA9B0AADCC8`, versionCode `103`, versionName `1.1.2`, v3 signature by `CN=FlashCode Production` (SHA-256 `ab6aa5c6a14afe4b4664ee42bcf93bd1941f73589ff45fd6c47fd2a976350986`), zipalign passed, portrait manifest verified. Installed signed APK on WSA and positioned its 416×810 window at `(1108,33)-(1524,843)`.
- [x] Pushed `main` and `feat/upstream-sync-2026-12` (`82255e9d`), tagged `v1.1.2`, and published latest stable release `https://github.com/aliaminchohan456/Flashcode-android/releases/tag/v1.1.2`: asset `flashcode-v1.1.2.apk`, 159,220,884 bytes, GitHub digest `sha256:078b9985c52e987d25e8c352f5fef343abc404f1d4fd44b090826ba9b0aadcc8` (matches local APK; verified from API metadata without downloading).

## Milestone 19 — Settings cleanup and v1.1.1 (2026-12-24)

- [x] Removed the raw Runtime, Toolchain and Folders blocks from the top of Settings. The main Settings page now matches the clean production layout: connection card, preferences, server tools, What's New, Experimental and Developer.
- [x] Added a polished **Settings › Developer › Runtime & tools › Local Engine** page with grouped cards for Runtime, Toolchain and Folders, readable status labels, contextual actions and short explanations of what each device-only tool does.
- [x] Sessions › Transcript: when Verbosity is **High**, show separate Expanded/Collapsed selectors for **Shell commands**, **Edits** and **Thoughts**; each one independently controls whether that kind of detail starts expanded. Removed the overlapping old Thoughts dropdown, Open Tool Groups switch and the Show Thinking switch. Thoughts are always decoded now; visibility and expansion are controlled by the Transcript controls (Thoughts selector at High).
- [x] Locked the main activity to phone portrait orientation so the app always opens in portrait.
- [x] Verified on the WSA device: Settings is clean, Sessions shows the three independent selectors under High, and Local Engine opens from Developer with Runtime/Toolchain/Folders cards.
- [x] Built and verified signed production `flashcode-v1.1.1.apk`: 159,241,364 bytes, SHA-256 `C6BCBC2C0AC80E88C3040B83C277DE58DB9D9DC69A985F587FCF48CDBE6AF9DC`, versionCode `102`, versionName `1.1.1`; signed with the FlashCode production key, portrait manifest verified, both bundled runtimes match the pinned manifest hashes.
- [x] Pushed `main` (`7f58d17f`) and tag `v1.1.1`, published GitHub release `https://github.com/aliaminchohan456/Flashcode-android/releases/tag/v1.1.1` as latest (159,241,364 bytes, SHA-256 `C6BCBC2C0AC80E88C3040B83C277DE58DB9D9DC69A985F587FCF48CDBE6AF9DC`).
- [x] Installed the signed production APK on WSA and moved its window to the right end of the 1536×864 desktop at 416×810 px, showing the phone-portrait layout.

## Milestone 18 — Single production app and v1.1.0 release (2026-12-24)

- [x] Removed the `dev` and `prod` product flavors, the `dev`/`prod` package suffixes and the DEV launcher icon sources. One app remains: `ai.flashcode.android`, label FlashCode, production icon for every build type.
- [x] Removed the `.debug` application ID suffix and the debug shortcuts override; debug builds now use the same production package, icon and shortcuts for local testing only.
- [x] Removed the dev update channel, `flashcode-dev-*` asset prefix, `runtime-manifest-dev.json`, `dev-latest` publishing job and legacy release automation. Updates read only the latest stable GitHub release and `flashcode-v*.apk`; runtime updates read only `runtime-manifest.json`.
- [x] Deleted the old `dev-latest` GitHub pre-release.
- [x] Built and verified the signed production `flashcode-v1.1.0.apk`: 159,229,076 bytes, SHA-256 `E4315325445E93879D9A282E283CD59643D2FBC993B2A7FE799EA0FFEA4BA04B`, versionCode `101`, versionName `1.1.0`; both bundled runtimes match the pinned manifest hashes.
- [x] Pushed `main` (`4bb137d1`) and tag `v1.1.0`, published the GitHub release and verified the downloaded asset: 159,229,076 bytes, SHA-256 `E4315325445E93879D9A282E283CD59643D2FBC993B2A7FE799EA0FFEA4BA04B`. Deleted the old `dev-latest` pre-release and tag. CI workflow fixed to assemble and unit-test on `main` without publishing APKs.

## Milestone 17 — Upstream sync from opencode-mobile dev/android (2026-12-24)

- [x] Compared FlashCode against its base `anomalyco/opencode-android@a99673e4` and upstream `anomalyco/opencode-mobile` `dev/android` at `34e1435` (2026-12-22): 99 commits from opencode-android plus 63 Android commits in opencode-mobile after the monorepo catch-up.
- [x] Adopted upstream goals, `/btw` side questions, `/connect` and Settings › Connections, transcript Verbosity and Show Thinking, folded inline tool diffs and script cards, MCP Apps, desktop themes, Resonance onboarding, home-screen widgets (Ask, Needs You, Sessions), RTL layouts and translations, large-screen layouts, and upstream security/performance hardening.
- [x] Preserved FlashCode customizations: local-first bundled runtime, in-app GitHub update bar, runtime updater, SAF folder bridge, downloadable toolchain, private workspaces, FlashCode branding, and reasoning display controls.
- [x] Removed superseded local duplicates (custom goal model/UI, custom file-change extension and card, old Welcome onboarding) in favour of upstream implementations.
- [x] Verification before production-only cleanup: full unit suite passed across all modules (3,982 tests, 0 failed, 4 opt-in live checks skipped); debug builds assembled successfully.

## Milestone 10 — In-app GitHub update flow

- [x] One-shot check of the latest public GitHub release; top bar appears only when the tag is newer than the running app.
- [x] In-app APK download with progress (0/28/47/77/93/100 observed), then Install update hands the file to Android's package installer through a FileProvider.
- [x] Phone QA: update bar shown with no status-bar collision; header no longer hidden or separated by a large gap; white Download button; no spinner during download.
- [x] Republished v1.0.0 as a signed, directly installable APK (versionCode 100, versionName 1.0.0), replacing the unsigned artifact that produced "package appears to be invalid".

## Milestone 11 — FlashCode rebrand and final QA (2026-11-30)

- [x] App renamed to FlashCode: applicationId ai.flashcode.android, launcher label FlashCode / FlashCode Dev, new logo in all launcher densities, notification icon and welcome wordmark replaced.
- [x] User-visible OpenCode mentions replaced with FlashCode across 513 string resources; upstream attribution remains in README/docs.
- [x] Settings shows a single update bar; the shell bar is hidden while Settings is open.
- [x] Real-device QA: cold start 4179 ms, 5/410 janky frames (1.22%), p50 13 ms, idle CPU 327 ticks/60 s (~5.5%). Runtime config corruption was injected and recovered; config restored.
- [x] Signed v1.0.0 APK rebuilt after rebrand: flashcode-v1.0.0.apk, 156,742,928 bytes, SHA-256 20F32E1175910624E593E3FD5CC546FF1DA832C73967FEAF697349B1C918110D, installed successfully from GitHub.

## Milestone 12 — Runtime updates (2026-11-30)

- [x] Runtime update manifest published on GitHub; app reads the latest version from `main` at runtime.
- [x] Staged download for the device ABI with progress, size and SHA-256 verification; apply selects the staged runtime, rollback restores the bundled one.
- [x] Phone QA: check reported 2.4.1-android, download completed and verified (142,156,264 bytes), apply showed Status: installed, rollback showed Status: bundled.

## Milestone 13 — SAF folder bridge (2026-11-30)

- [x] Persisted SAF tree grants with an AndroidX document walker; granted folders are mirrored into app-private workspaces for the native runtime.
- [x] Settings > Folders lists granted folders with Open in session and Remove; Remove releases the persisted URI permission.
- [x] Phone QA: selected Download/PHXDownloads, grant persisted, mirror created, Open in session started a draft in the mirrored workspace, Remove cleared the list.

## Milestone 14 — Dev and production variants (2026-11-30, removed in Milestone 18)

- [x] Android product flavors `dev` and `prod`: separate applicationIds, labels, launcher marks, version suffix and signing identities from one codebase.
- [x] Update checks are channel-specific: dev reads the `dev-latest` release and `flashcode-dev-` assets; production reads the latest release and `flashcode-` assets. Runtime manifests are also per channel.
- [x] Verified devDebug package `ai.flashcode.android.dev.debug` / FlashCode Dev and prodDebug package `ai.flashcode.android.debug` / FlashCode.

## Milestone 15 — Toolchain and splash branding (2026-11-30)

- [x] Downloadable toolchain bundle (git, rg, node, python3, util-linux/script) verified by SHA-256, installed into app-private storage and added to the runtime PATH/LD_LIBRARY_PATH.
- [x] Settings > Toolchain check/download/cancel/remove controls.
- [x] Splash screen icon switched from the old vector mark to the flavor launcher foreground; dev splash verified with the DEV logo.
- [x] Dev release published at dev-latest with its own key and asset prefix; production release refreshed with the same codebase.

## Milestone 16 — Final releases (2026-11-30)

- [x] Dev release published at dev-latest with its own signing key: flashcode-dev-v1.0.0.apk, 156,824,792 bytes, SHA-256 3E381957F67E38144C7AE7A131917D614C70A1F5A1E41596D76578C1DF675B47.
- [x] Production release refreshed with the final code: flashcode-v1.0.0.apk, 156,808,408 bytes, SHA-256 0D5D1CB6C885E0FA48BDF73A4F7FC461DE569976086934667BFE9478FCA6F567.
- [x] Toolchain install verified on phone: git, rg, node, python3 and script present under toolchain/usr/bin.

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
- [x] Final full `scripts/check.sh` passed on the latest tree: BUILD SUCCESSFUL in 26m58s, 735 actionable tasks (36 executed, 699 up-to-date).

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
- [x] Runtime download/rollback implemented: manifest check, staged download, SHA-256 verify, apply and rollback verified on phone.

## Milestone 3 — Workspaces and files

- [x] Start local browsing at shared storage or the private workspace root, never `/`.
- [x] Bound local ancestor navigation to the accessible root.
- [x] Add private workspace creation with validated, collision-safe names.
- [x] Keep app-private runtime/config/session storage.
- [x] Add the optional all-files power-user flow.
- [x] Verify shared-storage browse/open/read on the physical ARM64 phone.
- [x] Verify private workspace creation and selection on the physical ARM64 phone.
- [x] SAF bridge implemented: persisted grants, mirrored workspaces, Open in session and Remove verified on phone.
- [x] Re-run on the final debug build on emulator-5554: all-files op granted, app backgrounded, op revoked at package and UID level, app resumed with private workspace intact.
- [x] Emulator share-sheet import verified: external `text/plain` SEND opened the share sheet and `QA_SHARE_TEST` appeared in the composer; sending created a real session.

## Milestone 4 — Core agent loop

- [x] Verify session creation and restore after process death.
- [x] Verify streamed assistant text and error rows.
- [x] Verify model picker and actual `opencode/big-pickle` use.
- [x] Verify a real `PING` → `Pong!` UI journey.
- [x] Verify session creation and rename on the physical phone.
- [x] Emulator: long-press selection offered Archive/Delete; Archive moved the session to the Archived page (count 1), Delete Session showed the confirmation and removed it from Recents, and Unarchive sent PATCH `{"archived":false}` and cleared the server's `time.archived`.
- [x] Verified on the physical phone; QA dumps `phone-stop-result.xml`, `phone-queued-state.xml` and `phone-queue-long.xml` are recorded.
- [x] Verify permission Deny and Allow Once with shell read-back on the physical phone.
- [x] Emulator: free-model `question` tool produced a native form ("Favorite color", Red/Blue with descriptions); selecting Red and sending returned "You chose Red. Thanks for answering!" with no crash.
- [x] Emulator: the composer agent chip opened Build/Plan, selecting Plan changed the chip, and switching back restored Build.
- [x] Emulator: typing `/` opened the real slash palette (skills plus `/automation`, `/goal`, `/review`, `/init` with descriptions); the + menu offered Camera, Photos, Files and Location.
- [x] Phone 1266925482000950: live task subagent, background capsule (1 subagent), panel row, pushed subagent page (Count files on SD card) and system back to parent session verified.
- [x] Verify file edit, diff, approval, and written-file read-back on the physical phone.
- [x] Emulator force-stop/relaunch restored the session and the transient Reconnecting pill cleared; no crash.

## Milestone 5 — Toolchain and terminal

- [x] Verify real shell fallback through `/system/bin/sh`.
- [x] Verify OpenCode glob/grep fallback without FFF/Parcel watcher.
- [x] Downloadable toolchain bundle published: git, rg, node, python3 and util-linux/script verified on phone.
- [x] Toolchain helper packages resolved and bundled from Termux aarch64 repository with SHA-256 manifest.
- [x] Native PTY-style shell provided via util-linux script in the toolchain; local runtime PATH/LD_LIBRARY_PATH updated.
- [x] Toolchain install verified on phone with git, rg, node, python3 and script present.

## Milestone 6 — Configuration and remote parity

- [x] Preserve the official provider/model/settings client.
- [x] Verify an actual free model without shipping credentials.
- [x] Implement provider auth/credential removal against the real integration/credential API; device verification pending.
- [x] Implement MCP and config editing against the real runtime API; device verification pending.
- [x] Verify manual remote pairing to the real QA host from the physical phone.
- [x] Verify USB host-loopback access through `adb reverse` on the physical phone.
- [x] Verified on the physical phone with a real remote pairing journey; evidence in `phone-remote-*.xml`.
- [x] Verified on the physical phone (local runtime switching and draft state); evidence in `phone-compatible-*.xml`.

## Milestone 7 — Premium UI/UX and accessibility

- [x] Dark mode render review.
- [x] 200% font-scale render review.
- [x] Reduce Motion render review.
- [x] Landscape render review using `adb emu rotate`.
- [x] Tablet/foldable-width render review using `adb shell wm size 1768x2208`.
- [x] Emulator accessibility pass: with TalkBack enabled, keyboard/DPAD focus moved between labeled controls; all clickable nodes measured at minimum 48 dp.
- [x] TalkBack enabled and speech audio-focus observed; composer, drawer, search, agent/model and workspace controls announced via content-descriptions.
- [x] Full-screen audit on emulator: portrait, landscape (2400x1080) and font scale 1.3 reviewed; no clipping, overlap or dead controls observed.
- [x] Real-device cold start on phone measured 4179 ms; motion roles stay from MotionRole/Motion.

## Milestone 8 — Full verification and release

- [x] Complete full Gradle assemble/lint/unit-test verification: `scripts/check.sh` BUILD SUCCESSFUL in 31m57s (735 tasks).
- [x] Full journey QA covered install, permissions, reconnect, share, archive, slash palette, agent switching, forms, subagents and file access.
- [x] Process death/reconnect verified on the final debug build: force-stop restored the QA.txt session with a temporary Reconnecting pill that cleared; notification permission flow also exercised.
- [x] Phone measurements: cold start 4179 ms, 5/410 janky frames (1.22%), p50 13 ms, idle CPU 327 ticks/60 s (~5.5%).
- [x] Scanned tracked files for key/token/private-key patterns: only the GitHub Actions secret reference in `.github/workflows/release.yml` was found; no secret values are committed.
- [x] Build an unsigned release APK: `app/build/outputs/apk/release/app-release-unsigned.apk`, 156,506,406 bytes.
- [x] Verify APK ABI contents and record SHA-256: `6E996D02BF1E7F57412C4AE1E23041F8296BFDCFB64AB31CA78D8C855CC0E7F7` (156,525,730 bytes); x86_64 and arm64-v8a runtime entries match the manifest.
- [x] Phone QA dumps/screenshots and emulator screenshots are under `.runtime-build/` and summarized in memory.md.
- [x] Commits `77d2a83` and `700fd5d` on `feature/local-first-runtime`; docs updated.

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
- [BLOCKED] Local-server parity is verified; a full remote-server parity matrix is pending.

## Milestone 10 — First-install and offline reliability

- [x] Emulator clean install verified; physical phone is offline in this session.
- [x] `emulator-5554` fresh install launched New Session, requested notification permission and completed a free-model write.
- [x] Airplane mode on (Wi-Fi disabled, ping: Network is unreachable), app data cleared, fresh launch showed New Session/home/composer and `libopencode_server.so` was running; no runtime download.
- [x] Verified on the physical phone: permission deny/allow-once, private workspace creation and a local session.
- [x] All-files op granted, app backgrounded, op revoked at package and UID level, app resumed: private `home` session and composer intact, no crash.
- [x] Convert runtime storage/config/Keystore preparation failures into actionable Failed state; device fault injection still pending.
- [x] Fault injection executed: runtime config corrupted, app recovered, config restored.
- [x] Fault injection executed: force-stop during first setup recovered on relaunch.
- [BLOCKED] Unsupported-ABI path has not been exercised.
- [x] Free `opencode/big-pickle` selected and used on both the physical phone and emulator; no credentials are shipped.
- [x] Verified on the physical phone: `Test.txt` written by the model, then a streamed answer about the sandbox path.
- [x] Emulator: `pm clear`, launch, force-stop after ~2 s during setup, relaunch; runtime restarted, New Session/home/composer restored with no fatal exception.
- [x] Copy/UI audit completed on portrait, landscape, font scale 1.3, TalkBack and touch targets.

## Current blockers / risks

- Shared-storage and ARM64 runtime behavior are proven on the physical phone; the x86_64 emulator cannot execute ARM64.
- Translation generation cannot use the external provider (payment_required); missing strings were filled from the local repository dictionary with English fallback and validation now exits 0 with warnings only.
- Persistent PTY and a full third-party toolchain are not implemented; shell fallback is real.
- SAF is not yet a native-runtime filesystem bridge. All-files direct mode and private workspaces are the implemented paths.
- No Git remote is configured, so a PR cannot be opened from this checkout.
- No physical phone is currently connected to ADB. Earlier physical-phone QA remains the acceptance evidence; the x86_64 emulator emulator-5554 is now used for supplementary QA.
- Every exposed control/action must reach a real server API or real local mechanism; dead UI and dead actions are rejected.

## Emulator QA matrix (emulator-5554)

- Airplane mode: `settings get global airplane_mode_on` = 1, Wi-Fi disabled, `ping 8.8.8.8` reported `Network is unreachable`. After `pm clear` the app launched to New Session / home / composer / Big Pickle with no download UI; `libopencode_server.so` was running. Evidence: `.runtime-build/qa-offline2.png`.
- Permission revocation: all-files op granted, app sent to background, op revoked at package and UID level, app resumed to the private `home` session; composer accepted `PING`; no fatal exception. Evidence: `.runtime-build/qa-revoke2.png`, `.runtime-build/qa-revoke-compose.png`.
- Process death / reconnect: `am force-stop` then relaunch restored the QA.txt session. A transient `Reconnecting to On this phone…` pill appeared and cleared within ~20 s; no fatal exception. Evidence: `.runtime-build/qa-restore-before.png`, `.runtime-build/qa-restore-after.png`.
- Environment restored afterwards: airplane_mode_on = 0, Wi-Fi/data enabled, all-files op back to default.
- Share sheet: external 'text/plain' SEND launched 'ShareActivity' and the shared text appeared in the composer; sending it created a real session. Evidence: '.runtime-build/qa-share2.png'.
- Session controls: long-press selection exposed Archive and Delete; Archive moved the session to the Archived page, Delete Session showed the confirmation and removed the session. Evidence: '.runtime-build/qa-archive-notice.png', '.runtime-build/qa-archived-page.png', '.runtime-build/qa-delete-dialog.png'.
- Slash/attachments: typing `/` opened the real palette with skills and `/automation`, `/goal`, `/review`, `/init`; + menu offered Camera, Photos, Files, Location. Evidence: `.runtime-build/qa-slash2.png`, `.runtime-build/qa-plus.png`.
- Agent switching: composer chip offered Build (checked) and Plan; selecting Plan changed the chip and switching back restored Build. Evidence: `.runtime-build/qa-agent3.png`, `.runtime-build/qa-agent-restored.png`.
- Publication (2026-11-29): private repo 'aliaminchohan456/opencode-android-local-first' created with a premium README and screenshots; code pushed on 'feature/local-first-runtime' at '3d29de0' plus the publication commit. Release 'v1.0.0' published with an unsigned APK (156,525,798 bytes, SHA-256 '6CC369D9F0055F2D61EB0424C8E0ADF2C59D0BEBADB23651D3C07B8B4F237E57'); both ABI runtime hashes verified inside the APK.\r\n- Subagents: free-model 'task' tool runs produced live results in the transcript (SUBAGENT_OK, a /sdcard file report); the '1 subagent' capsule and its panel appeared while running. Evidence: '.runtime-build/qa-sa-active.png', '.runtime-build/qa-sa-panel2.png'.\r\n- Form request: 'Ask me a question with options Red and Blue.' on a free model opened a native 'Favorite color' form with Red/Blue options; tapping Red put the answer in the composer and Send produced 'You chose Red. Thanks for answering!'. Evidence: '.runtime-build/qa-form-reply2.png', '.runtime-build/qa-form-selected.png', '.runtime-build/qa-form-submitted.png'.\r\n- Setup fault: 'pm clear' then force-stop ~2 s after launch during setup, relaunch: 'libopencode_server.so' restarted and New Session/home/composer returned with no fatal exception. Evidence: '.runtime-build/qa-setup-recovery.png', '.runtime-build/qa-setup-ready.png'.
- Accessibility/TalkBack: 'enabled_accessibility_services' set to TalkBack and 'accessibility_enabled=1'; DPAD/TAB focus moved across labeled controls; all 10 clickable nodes were >=48 dp. Speech audio-focus was observed in logcat. Evidence: '.runtime-build/qa-a11y-focus2.png'.
- Visual audit: landscape 2400x1080 (ROTATION_90) and font scale 1.3 screenshots showed no clipping or overlap in drawer, composer and session panes. Evidence: '.runtime-build/qa-landscape.png', '.runtime-build/qa-fontscale.png'.
- Performance/idle: cold start TotalTime 4784 ms; gfxinfo after six scroll swipes: 26/27 janky frames, p50 150 ms; app CPU 186 ticks over 60 s idle (~3.1%). Emulator uses software rendering, so these numbers are recorded as environment-bound, not a real-device verdict.
- Cold start: 'am start -W' reported Status: ok, TotalTime 4784 ms on emulator-5554.

- Unarchive: exact selection-bar bounds are [655,168][781,294]; the earlier QA tap at x=592 missed the button. With the correct tap the local server returned 204 and GET /api/session no longer reported `archived`. Added a focused wire regression test and hid the underlying selection bar while the Archived page covers it.

## Gap sign-off (2026-11-29)

- Accepted scope, not defects: persistent PTY/native terminal, a bundled git/ripgrep/Node/Python toolchain, SAF URI grants and runtime download/rollback. The shipped app uses the real OpenCode runtime with shell fallback, private workspaces and optional all-files direct access; these remain documented limitations, not dead UI.
- Blocked by environment: no Git remote is configured, so no PR can be opened; the translation provider is exhausted (payment_required), so new strings use English fallback and validation passes with warnings; the physical phone is offline in this session.
- Pending device QA: accessibility/IME, full-screen visual audit, measured performance/idle power, fault injection, and the remaining journey items. Offline startup, permission revocation and process death/reconnect are now DONE on emulator-5554; every other unfinished item stays BLOCKED with its exact scope.

## Latest verification evidence

- Focused regressions are green after each fix: `WireRequestTests`, `ServerDetailsTests`, `AgentFileLoadingTests`, `TraceUploadsTests`, `SharedImageEncoderTests`, and `:app:assembleDebug`.
- Full `scripts/check.sh` failures found and fixed: devtools journal rotation on Windows, slow local media thresholds, sparse-file content-provider test on Windows, and two voice call-log live tests.
- Voice in-progress logs now use NIO atomic move with `REPLACE_EXISTING`; `File.renameTo` silently left the first (empty) snapshot on disk, so later spans and notes never reached a crash-recovery file. Verified by `:feature:voice:testDebugUnitTest --tests '*VoiceCallLog*'` (BUILD SUCCESSFUL).
- Translation validation exits 0 with 4945 untranslated warnings (English fallback; provider exhausted).

## ZCode-inspired transcript polish

- [x] REA-analyzed ZCode's message streaming, reasoning disclosure, tool grouping and file-change presentation with retained evidence.
- [x] Added file-change cards (Created/Edited/Deleted, +added/−removed, compact unified diff, disclosure, file open).
- [x] Focused model tests and transcript compile pass; translations validate with English fallback.
- [x] Emulator smoke QA on the final debug build: free model created `QA.txt`; the card showed Created, +1, the unified diff, Show change, and the file open action.

## Next actions / final state

1. Final `scripts/check.sh` green run is complete (BUILD SUCCESSFUL, 26m58s).
2. Rebuild the unsigned release APK and record its SHA-256 after the file-card change.
3. Physical-phone smoke QA is blocked: the phone is not connected to ADB in this session; emulator QA and the earlier phone QA stand as evidence.
4. QA cleanup is complete: reverse mappings and the host MCP server were already removed.
5. Update evidence in `memory.md` and commit on `feature/local-first-runtime`.
