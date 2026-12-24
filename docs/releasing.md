# Releasing

FlashCode ships as one Android application:

| Channel | Package | Launcher | GitHub release | APK asset |
| --- | --- | --- | --- | --- |
| Production | `ai.flashcode.android` | FlashCode (production icon) | latest stable `vX.Y.Z` | `flashcode-vX.Y.Z.apk` |

There is no dev or beta flavor, no separate dev package, no DEV launcher icon and no rolling
pre-release. Debug and release builds use the same production application ID and icon; debug
builds are only for local development and tests and are never published.

GitHub Releases are the direct-download channel. The in-app updater reads the latest stable GitHub
release, accepts only a `flashcode-vX.Y.Z.apk` asset, and verifies its SHA-256 digest before
handing it to Android's package installer.

## Branches and CI

`main` is the stable branch. `.github/workflows/ci.yml` verifies the pinned native runtimes,
assembles the debug app and runs the JVM unit tests for every module on pull requests and pushes
to `main`. CI does not run the translation audit or Android lint and does not publish an APK.

## Cutting a production release

Release builds are R8-minified and built unsigned by Gradle, then aligned and signed outside the
repository with the production keystore.

```powershell
$env:OC_VERSION_NAME = "1.1.0"
$env:OC_VERSION_CODE = "101"   # always higher than every published version code
.\gradlew.bat :app:assembleRelease
```

The unsigned output is `app/build/outputs/apk/release/app-release-unsigned.apk`. Align and sign it:

```powershell
zipalign -f -p 4 app\build\outputs\apk\release\app-release-unsigned.apk flashcode-v1.1.0-aligned.apk
apksigner sign --ks <production-keystore> --out flashcode-v1.1.0.apk flashcode-v1.1.0-aligned.apk
apksigner verify --verbose --print-certs flashcode-v1.1.0.apk
```

Never put the keystore or its password inside the repository. Upload only the signed APK, named
`flashcode-vX.Y.Z.apk`, to the GitHub release `vX.Y.Z` marked as latest. Record its byte size and
SHA-256 in the release notes and README.

```powershell
git tag -a v1.1.0 -m "FlashCode v1.1.0"
git push origin main v1.1.0
gh release create v1.1.0 flashcode-v1.1.0.apk --repo aliaminchohan456/Flashcode-android `
  --title "FlashCode v1.1.0" --notes-file release-notes.md --latest
```

## Versions and update assets

- Stable releases use Semantic Versioning tags: `v1.0.0`, `v1.1.0`, ...
- Pass the tag without `v` as `OC_VERSION_NAME` and a strictly increasing integer as
  `OC_VERSION_CODE`.
- The GitHub APK asset is always `flashcode-v<version>.apk`; the updater ignores any other name.
- `runtime-manifest.json` is the only runtime update manifest. It follows the bundled runtime
  version and points at the runtime assets in a production release.

## Signing key

- v1.0.0 was signed with the original local-first production key (`CN=OpenCode Android`, certificate
  SHA-256 `bd2432fba229d33bc7d087069d51987c1cd1cb1564ef137b7b74da2cec1c4e4d`). That keystore was
  kept only in the temporary directory and is no longer present on the build machine.
- Starting with v1.1.0 the production release is signed with a new FlashCode production key
  (`CN=FlashCode Production`, certificate SHA-256 `ab6aa5c6a14afe4b4664ee42bcf93bd1941f73589ff45fd6c47fd2a976350986`).
  The local keystore and password are kept outside the repository under the approved temp
  directory. Because Android requires the same signing certificate for in-place updates, users
  who installed the old v1.0.0 APK must uninstall it once before installing v1.1.0 or newer. New
  installs and future updates signed with the new key work normally.
- Back up the new production keystore and its password in a secure location outside this
  repository. Losing it again would require another key rotation.
