# Contributing

Thanks for helping improve OpenCode Android. This project is a native Android client for the real OpenCode V2 agent; keep changes small, verified and easy to review.

## Branches

- `main` is the stable branch: it must always build and run. Never push experimental, partial or untested work to it.
- The upstream Play release flow uses `dev` (see [docs/releasing.md](docs/releasing.md)). It is protected too: no direct pushes.
- Create a branch per change: `feat/<short-name>`, `fix/<short-name>`, `chore/<short-name>`, `docs/<short-name>`.
- Open a PR into the correct target and make sure CI is green before requesting review. Do not bypass a failing check without explicit approval.

## Commits

- One logical change per commit.
- Use Conventional Commit messages: `feat: add search bar`, `fix: resolve login button crash`, `docs: update build steps`. Avoid vague messages such as `fix`, `update`, `wip` or `final`.
- Explain the why in the commit body, include what you verified (commands, emulator/device checks), and call out removed or replaced behaviour.
- Reference issues when relevant: `Closes #12`.

## Before you commit

```sh
git status
git diff
git add <explicit-paths>
git diff --cached
```

- Never use `git add -A`. Do not amend, rebase, stash or reset someone else's work.
- Never commit secrets, API keys, tokens, `.env` files, signing keystores, local credentials, generated build/cache artifacts, private screenshots or logs. `.gitignore` excludes these; add new generated paths there first.

## Build and verify

See [README.md](README.md#build-from-source) for JDK/SDK requirements and the exact Gradle commands. Run `scripts/check.sh` before opening a PR when you touch shared code, and always run the focused tests for the area you changed. If setup requirements, dependencies or commands change, update `README.md` in the same commit.

## Issues and releases

- Track bugs, enhancements and follow-up work as GitHub Issues.
- Stable milestones are tagged with Semantic Versioning (`v1.0.0`, `v1.1.0`, ...) and published as GitHub Releases, giving a clean rollback point. Rolling pre-releases are not stable versions.

## Visual changes

Include screenshots or videos in the PR for UI changes, and keep accessibility in mind (labels, 48 dp targets, font scaling).
