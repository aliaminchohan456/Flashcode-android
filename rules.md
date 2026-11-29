# Engineering Rules — OpenCode Android

## 1. Scope and source integrity

- This is a separate local-first fork. Do not modify `.research/` checkouts.
- Treat existing workspace files as user work until inspected.
- Preserve upstream MIT licences and third-party notices.
- Never commit secrets, API keys, `local.properties`, keystores, pairing codes, private logs, or project contents.
- Do not claim upstream affiliation or that a feature is official unless it is.

## 2. Kotlin and Compose

- Kotlin official code style; immutable data classes and sealed interfaces/types.
- State changes go through reducers/actions; no mutation from composables.
- No network, clipboard, file I/O, process launch, or other side effects directly in composables.
- One source of truth per state; avoid encoded boolean state machines.
- Use explicit state machines for lifecycle, connection, streaming, install, update, and retry.
- Stable list keys; bounded caches; no unbounded buffers.
- Prefer small focused files; extract when a concept is reused or a boundary needs a name.
- No wildcard imports, no `!!` on external data, no `any` unless a boundary genuinely requires it.
- Validate untrusted JSON/URI/path input once at the boundary and pass typed values inward.

## 3. Module boundaries

- `:core` has no feature dependencies.
- `:server` owns REST/SSE/auth/retry and must not know about UI.
- `:runtime` owns native process/install/toolbox and must not own screen state.
- Feature modules depend downward only.
- `:app` wires dependencies and navigation.
- Never edit the official module list casually; update architecture and tests with any graph change.

## 4. OpenCode compatibility

- OpenCode V2 is the target contract.
- Preserve request shapes, `location[directory]`, idempotency, correlation, redirect, auth, and SSE semantics.
- REST snapshots are authoritative; SSE invalidates/projects.
- Do not add a second retry layer around `OpenCodeClient`.
- Unknown server versions/capabilities are handled explicitly.
- Config editing preserves unrelated fields and `$schema`.
- Do not invent provider/model behavior. Catalogue data comes from the server/models database.

## 5. Local runtime

- Bind to loopback only.
- Generate a cryptographically random per-install credential.
- Verify every downloaded artifact with pinned SHA-256 and expected size.
- Extract to staging and atomically promote only after a successful probe.
- Keep the previous known-good runtime for rollback.
- One coordinator owns start/stop/restart.
- No duplicate runtime processes.
- Every failure has a typed reason, retry policy, and user-safe message.
- Never log prompts, file contents, credentials, auth headers, or full environment dumps.
- Runtime update is explicit and never silently changes the user's selected version.

## 6. Files and storage

- SAF is the default; app-private workspaces require no permission.
- Persist URI permissions correctly and handle revocation.
- Validate canonical paths, reject traversal, and prevent symlink escapes.
- Enforce file count/size limits before reading into memory.
- Do not request all-files access unless the user enters the optional power-user flow.
- Do not use root for normal operation.
- Cleanup is user initiated and scoped to app-owned directories.

## 7. UI/UX

- Wrap roots in `OpenCodeAppTheme`.
- Use `core/ui` tokens for color, type, spacing, shape, icons, and motion.
- No raw Material default capsules where the design system defines a control shape.
- No glass/blur imitation, generic gradient hero cards, decorative dashboards, or fake metrics.
- Primary action is obvious; navigation follows Android conventions.
- Touch targets ≥48 dp; code/text remains selectable where appropriate.
- Every screen implements loading, empty, error, offline, denied, success, and retry states as applicable.
- Direct manipulation is never animated behind the finger.
- Motion has a purpose and frequency; high-frequency actions stay instant.
- Respect Reduce Motion, font scale, RTL where supported, contrast, and TalkBack.
- IME insets and predictive back are mandatory test cases.

## 8. Design system

- Inter for UI; OpenMono for code/tool output; licences bundled.
- Desktop-derived neutral palette with a single functional accent.
- Flat surfaces, hairline borders, restrained shadows, 4–16 dp radii.
- No tonal-elevation soup.
- Errors: inline error text, content-unavailable state, dialog, or notice according to context.
- Buttons use design-system components; destructive red is reserved for destructive actions.

## 9. Networking and security

- HTTPS by default. Cleartext only for loopback and explicitly supported local development.
- Provider credentials use encrypted storage.
- Redact sensitive values before logging or copying diagnostics.
- Verify server identity after pairing and health checks.
- Do not follow redirects that weaken the official security policy.
- MCP/plugin installation is explicit and treated as executing user-selected code.

## 10. Testing

- Test actual implementation; do not duplicate production logic in tests.
- Every state-machine transition has a test.
- Every server payload parser has fixture coverage.
- Every critical user journey has a physical-phone check; complementary x86_64 regression uses the emulator.
- New UI requires rendered inspection, not compilation alone.
- Use physical ARM64 serial `1266925482000950` as the primary device and `emulator-5554` / `QuickPastePremiumQA` for x86_64 checks.
- Clean-install/offline/denied-permission/fault-injection journeys are release gates, not optional smoke tests.
- Record commands, results, screenshots, and defects under `test-results/`.
- A skipped live-model test is not a pass.

## 11. Verification gates

Before marking a task complete:

1. Format/compile the affected module.
2. Run focused tests.
3. Run lint for affected modules.
4. Install and exercise the change on the emulator when it affects UI/runtime.
5. Inspect screenshot/layout tree for clipping, overlap, contrast, and dead controls.
6. Update `tasks.md` and `memory.md` with evidence.
7. Run the full check suite before release.

## 12. Git and files

- Initialize Git in the workspace once implementation begins.
- Never commit `.research/`, build outputs, runtime binaries, local SDK paths, or generated secrets.
- Use `.gitignore` from the start.
- Make coherent commits with concise conventional messages.
- Do not delete unfamiliar files without inspecting them.

## 13. Performance

- No full transcript redraw per token.
- Parse/decode heavy payloads off the main thread.
- Coalesce SSE events and cap buffers.
- Avoid per-row service lookups and repeated measurements.
- Images use bounded memory/disk caches.
- Wake locks and foreground services exist only while needed.
- Test cold start, scroll, streaming, rotation, and process recreation.

## 14. Documentation

- Update the six root documents whenever architecture, scope, design, or status changes.
- `memory.md` records decisions and evidence, not speculation presented as fact.
- `tasks.md` uses explicit states: TODO, IN PROGRESS, BLOCKED, DONE with evidence.
- Public-facing copy is Title Case where the official client uses it and lives in string resources.
