# Releasing

FlashCode ships as one Android application:

| Channel | Package | GitHub release | APK asset |
| --- | --- | --- | --- |
| Production | `ai.flashcode.android` | latest stable `vX.Y.Z` | `flashcode-vX.Y.Z.apk` |

GitHub Releases are the direct-download channel. Google Play uses the production package and the
Play upload key. Because Play App Signing re-signs the published app, a GitHub APK and a Play
install are separate install channels.

## Branches

`main` is the stable branch. Feature work lands through a reviewed branch and a green CI run.
`dev` is the integration/release branch used by `ci.yml` and `release.yml`. Never commit
directly to a protected branch.

## Every pull request and push to dev

`.github/workflows/ci.yml` runs `scripts/check.sh`: translations, debug assembly, Android lint,
and JVM tests. It does not publish an APK. Debug builds use the DEV launcher icon and the
`.debug` application id suffix; they still check the production update channel.

## Cutting a production release

`release.yml` runs from `dev` at noon and 6 p.m. Central, or by hand:

```sh
gh workflow run release.yml --ref dev -f bump=patch   # or minor, major
```

Each run:

1. **plan** chooses `vX.Y.Z` and a monotonically increasing version code.
2. **build** creates the unsigned release bundle and APK:
   - `app/build/outputs/bundle/release/app-release.aab`
   - `app/build/outputs/apk/release/app-release-unsigned.apk`
   - R8 mapping from `app/build/outputs/mapping/release/mapping.txt`
3. **publish** verifies the build digest, signs both artifacts with the Play upload key, uploads
   the AAB to Google Play, and creates the GitHub release.
4. The GitHub release carries exactly one update asset: `flashcode-vX.Y.Z.apk`.

The in-app production updater reads the latest stable GitHub release, requires a `flashcode-v*`
APK with a SHA-256 digest and exact size, and verifies both before handing the file to Android's
installer.

## Versions

- Stable releases use Semantic Versioning tags: `v1.0.0`, `v1.1.0`, …
- Production `versionName` comes from the tag; `versionCode` comes from the release workflow.
- CI builds use `0.1.<run_number>`. There is no `-dev` version suffix.
- Never lower a version code. Play rejects a code it has already seen.

## Credentials

Release secrets live outside the repository in AWS Secrets Manager and are read only by the
`publish` job through GitHub OIDC. The current workflow expects:

- the `AWS_RELEASE_ROLE_ARN` repository variable (the OIDC role)
- `ANDROID_UPLOAD_KEYSTORE_BASE64`
- `ANDROID_UPLOAD_KEYSTORE_PASSWORD`
- `PLAY_SERVICE_ACCOUNT_JSON`
- the `ANDROID_UPLOAD_KEY_ALIAS` repository/environment variable

The release job treats downloaded artifacts as data: it signs them with `jarsigner`/`apksigner`
and uploads them, never executes repository code from the artifact. Changes under `.github/`
require review.

## Google Play

The Play app is production package `ai.flashcode.android`. Upload the signed AAB to internal
testing first; open testing requires the store listing, content rating, data-safety form and
privacy policy. Play App Signing holds the app-signing key; the upload key only authenticates
the upload.

## Manual fallback

If the automation is unavailable:

```powershell
.\gradlew.bat :app:bundleRelease :app:assembleRelease
apksigner sign --ks my-release.jks --out flashcode-v1.0.0.apk ^
  app\build\outputs\apk\release\app-release-unsigned.apk
```

Upload `flashcode-v1.0.0.apk` to the GitHub release and the AAB to Play. Record the SHA-256 of
both. GitHub-hosted APKs should be signed with the same key as the previous GitHub APK so
existing direct-download installs can update.
