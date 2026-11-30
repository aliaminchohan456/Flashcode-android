#!/usr/bin/env bash
# sign-release.sh <unsigned.aab> <unsigned.apk> <signed.aab> <signed.apk>
# Signs both release artifacts with the same upload key.
#
# Environment: ANDROID_UPLOAD_KEYSTORE_BASE64, ANDROID_UPLOAD_KEYSTORE_PASSWORD,
# OC_UPLOAD_KEY_ALIAS, ANDROID_HOME (or ANDROID_SDK_ROOT).
. "$(dirname "$0")/lib.sh"

[ $# -eq 4 ] || die "Usage: sign-release.sh <unsigned.aab> <unsigned.apk> <signed.aab> <signed.apk>"
here=$(dirname "$0")
bash "$here/sign-bundle.sh" "$1" "$3"
bash "$here/sign-apk.sh" "$2" "$4"
