# Design Direction — OpenCode Android

## 1. Design thesis

**A precision instrument, not a chat toy.**

The app should feel like a compact, native coding environment: calm monochrome surfaces, crisp typography, exact status, deliberate hairlines, and content-first hierarchy. OpenCode's identity comes from its wordmark, typography, terminal/code vocabulary, and functional accent—not from generic AI gradients or decorative cards.

The official Android client is the visual baseline because it already translates the desktop system into Compose. The local-runtime additions must feel like part of that same product.

## 2. References and decisions

- Official Android `core/ui`: Inter/OpenMono, desktop `oc-2` palette, flat surfaces, hairlines, 4–16 dp radii.
- Official Rune desktop: dense but readable session timeline, real diffs, terminal panes, restrained motion.
- Android platform: Material structure, predictive back, sheets, IME behavior, TalkBack, 48 dp targets.

Do not copy the desktop layout literally. Translate its hierarchy for touch.

## 3. Foundations

### 3.1 Color

- Default theme: OpenCode neutral light/dark palette.
- Functional accent: blue for links, selection, focus, and active model/provider status.
- Green: running/connected/success.
- Amber: warning/attention.
- Red: failure and destructive actions only.
- Surfaces differ by subtle neutral steps and hairlines, not heavy shadows.
- System/Material You theme remains available.

### 3.2 Typography

- UI: Inter.
- Code/tool output: OpenMono.
- Body: 15sp; secondary: 14sp; caption: 13sp; section headline: 16sp medium.
- Titles use tight tracking and medium weight.
- Support 200% font scale without clipping primary actions.
- Long paths, model IDs, and errors wrap or ellipsize with full-text accessibility labels.

### 3.3 Shape and spacing

- Controls: 8 dp radius.
- Cards/tiles: 10 dp.
- Panels: 12 dp.
- Sheets: 16 dp top radius.
- Spacing scale: 4, 8, 12, 16, 20, 24, 32.
- Hairlines: 1 dp, strengthened for high contrast.
- Use circular shapes only for true avatars, status dots, and icon buttons that call for them.

### 3.4 Icons

- Material Symbols Rounded, mapped consistently from OpenCode's SF Symbol vocabulary.
- 20–24 dp icons inside 48 dp targets.
- Back uses Android back arrow; overflow uses vertical more menu.

## 4. Application structure

### 4.1 First run

A focused connection screen with three clear choices:

1. **Start on this phone** — primary local-mode action.
2. **Pair a computer** — official remote workflow.
3. **Advanced setup** — manual server/runtime import for diagnostics.

Local mode explains only what matters: engine download/install, workspace access, and provider sign-in. No multi-page marketing carousel.

### 4.2 Local runtime setup

- OpenCode wordmark and one-line status.
- Deterministic progress: Download → Verify → Install → Start.
- Real byte progress and current step; never fake percentages.
- Runtime version/ABI/size shown before install.
- Cancel, Retry, and View Log actions.
- Failure state names the cause and next action.
- After health passes, transition directly to workspace selection.

### 4.3 Home / drawer

- Top bar: menu, current project/server, new session.
- Project section with active workspace and quick switch.
- Session list grouped by project; running and unread indicators.
- Search, Archived, New Session.
- Bottom navigation only when it reduces reach; otherwise use the drawer.
- Runtime status is a quiet pill, not a dashboard.

### 4.4 Session

- Flat top bar with project, model/agent selector, overflow.
- Bottom-anchored transcript with user bubbles, assistant Markdown, reasoning, tools, diffs, errors, and compaction.
- Tool rows expand to exact command/path/output; files open in a viewer.
- Permission requests dock above the composer with precise context and clear approve/deny.
- Composer supports attachments, autocomplete, quote reply, queue/steer, and send/stop.
- Keyboard never covers the composer or primary action.

### 4.5 Composer

- Hairline-bordered container, 8–12 dp radius.
- Multiline text, attachment previews, model/agent chips.
- Send is a distinct primary icon button; Stop replaces Send while running.
- Autocomplete appears above the composer without stealing keyboard focus.
- Direct typing/filtering applies immediately.
- Empty draft, attachment failure, offline queue, and send failure are explicit.

### 4.6 Files and diffs

- Two-pane on tablets; single pane with swipe/navigation on phones.
- Syntax-highlighted code, line numbers, search, wrap toggle.
- Diff uses restrained added/removed backgrounds and clear +/- markers.
- File actions are contextual; destructive actions require confirmation.

### 4.7 Terminal

- Dark terminal surface regardless of app theme unless the user chooses otherwise.
- Native PTY renderer, selectable scrollback, copy, search, key bar.
- Key bar: Esc, Tab, Ctrl, Alt, arrows, Home/End, PageUp/PageDown.
- Touch scrolling does not trigger keyboard hover states.
- Terminal resize follows pane size and rotation.

### 4.8 Settings

Grouped, flat list with clear hierarchy:

- Connection & runtime
- Workspaces & storage
- Models & providers
- Agents, skills, commands, MCP, plugins
- Appearance
- Notifications & background
- Privacy & security
- Developer / diagnostics
- About / licences

Developer mode exposes version, ABI, server URL redacted to loopback, health, logs, storage, and update channel.

## 5. Local-runtime UI components

### RuntimeStatusPill

States: Stopped, Installing, Starting, Healthy, Degraded, Failed. Each has icon, color, and text—not color alone.

### RuntimeSheet

Shows version, ABI, process state, uptime, memory/storage, Start/Stop/Restart, Update, Logs. Destructive stop uses red; routine restart is neutral.

### WorkspaceCard

Name, path/URI summary, type (Private/SAF/All files), last used, session count, overflow. Long names truncate visually but remain accessible in full.

### InstallProgress

Step list with current step, byte progress, ETA when reliable, and error details. Progress never moves backwards.

## 5.1 PC-parity surfaces

- Goals appear as a compact header status control and a persistent bar above the composer. Active goals offer Pause/Stop; paused goals offer Resume/Stop; tapping the bar opens the full Goal sheet.
- The composer `/` palette searches real commands, skills, and subagents. Directly typing `/goal <objective>` and sending executes the real command.
- Reasoning/thoughts render as quiet collapsible blocks; Settings controls whether they are hidden, collapsed, or expanded.
- Tool groups use stable headers and per-category disclosure, never animated on every streaming token.
- Providers, MCPs, and Skills get first-class Settings rows with real status, errors, and sign-in actions.

## 6. Motion

- Content present on open starts at rest.
- Typing, filtering, scrolling, selection, and direct dragging are immediate.
- Page pushes use Android shared-axis/predictive back.
- Sheets, menus, dialogs use Material motion.
- Send/stream updates do not fly across the screen.
- List entrance animations are prohibited.
- Only user-initiated archive/delete/pin may animate neighbor movement.
- Reduce Motion keeps short fades and removes travel/scale.

## 7. Interaction rules

- Every press has immediate visual feedback.
- Navigation and dismissal stay quiet; destructive confirmation may haptic.
- Long-press exposes contextual actions with a clear affordance.
- Back closes keyboard → dismiss sheet/popup → navigate back; never loses a draft silently.
- Rotation preserves draft, scroll position, expanded tools, and pending requests.
- Process death restores durable session state and labels unsent drafts clearly.

## 8. Accessibility

- Semantic labels describe action and target, not icon shape.
- Status uses icon + text + optional haptic; never color alone.
- Contrast targets WCAG AA.
- Touch targets ≥48 dp with adequate spacing.
- TalkBack focus follows navigation and returns correctly after sheets.
- Streaming announcements are throttled; no token-by-token speech.
- Code blocks support selectable text and horizontal scrolling controls.
- High contrast strengthens borders and focus rings.

## 9. Responsive behavior

- **Compact phone (<600dp):** single pane, drawer, bottom composer, full-width sheets.
- **Medium phone/small foldable (600–840dp):** optional compact side rail, two-pane session/detail when useful.
- **Tablet/foldable (>840dp):** persistent navigation area, list-detail or transcript-detail, resizable panes where supported.
- Landscape keeps composer visible and uses IME insets.
- Desktop window mode follows the same adaptive rules without desktop-only assumptions.

## 10. Content and copy

- Direct, technical, calm.
- Buttons: Start, Stop, Retry, Connect, Approve, Deny, Save.
- Errors say what failed, why, and what to do next.
- Do not say "Something went wrong" without context.
- Do not expose internal paths/secrets in normal copy; full details live in Developer.
- Loading copy describes real work: "Starting local engine", not "Loading magic".

## 11. Anti-slop checklist

Before shipping a screen:

- [ ] Main task is obvious in one glance.
- [ ] No generic gradient hero, decorative stats, or fake activity graph.
- [ ] No unnecessary card nesting.
- [ ] No rounded capsule for every control.
- [ ] No animation on load or high-frequency interaction.
- [ ] Real data and real states only.
- [ ] Loading/empty/error/success are designed.
- [ ] Long text, large font, landscape, and keyboard do not break layout.
- [ ] Every visible control works.
- [ ] Screenshot inspected on the target emulator.

## 12. Visual verification matrix

Capture and inspect:

1. Connection / local setup.
2. Runtime install progress and failure.
3. Home empty and populated.
4. Session idle, streaming, tool running, permission pending, error.
5. Composer with keyboard, attachments, autocomplete, quote.
6. File viewer and diff.
7. Terminal.
8. Settings and Developer.
9. Light/dark.
10. 200% font, landscape, tablet width, Reduce Motion.
