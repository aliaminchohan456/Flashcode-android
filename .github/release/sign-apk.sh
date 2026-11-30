#!/usr/bin/env bash
# sign-apk.sh <unsigned.apk> <signed.apk>: signs the direct-download APK with the
# Play upload key and verifies it. The GitHub APK and Play build are separate
# install channels because Play App Signing uses the app signing key.
#
# Environment: ANDROID_UPLOAD_KEYSTORE_BASE64 (a PKCS12 keystore),
# ANDROID_UPLOAD_KEYSTORE_PASSWORD (store and key), OC_UPLOAD_KEY_ALIAS,
# ANDROID_HOME (or ANDROID_SDK_ROOT).
. "$(dirname "$0")/lib.sh"

[ $# -eq 2 ] || die "Usage: sign-apk.sh <unsigned.apk> <signed.apk>"
: "${ANDROID_UPLOAD_KEYSTORE_BASE64:?}" "${ANDROID_UPLOAD_KEYSTORE_PASSWORD:?}" "${OC_UPLOAD_KEY_ALIAS:?}"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
[ -n "$sdk" ] || die "ANDROID_HOME or ANDROID_SDK_ROOT is not set."
apksigner="$sdk/build-tools/37.0.0/apksigner"
[ -x "$apksigner" ] || die "apksigner not found at $apksigner."

keystore=$(umask 077 && mktemp)
trap 'rm -f "$keystore"' EXIT
base64 -d <<< "$ANDROID_UPLOAD_KEYSTORE_BASE64" > "$keystore"
unset ANDROID_UPLOAD_KEYSTORE_BASE64

"$apksigner" sign \
  --ks "$keystore" --ks-type PKCS12 --ks-key-alias "$OC_UPLOAD_KEY_ALIAS" \
  --ks-pass env:ANDROID_UPLOAD_KEYSTORE_PASSWORD \
  --key-pass env:ANDROID_UPLOAD_KEYSTORE_PASSWORD \
  --out "$2" "$1" > /dev/null
"$apksigner" verify "$2" > /dev/null || die "The signed APK doesn't verify."
echo "Signed $2 with the upload key."
