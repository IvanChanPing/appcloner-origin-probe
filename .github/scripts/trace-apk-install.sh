#!/bin/sh
# Purpose: share native APK identity checks with the passive egress workflow.
# Invocation: source this module and call install_trace_apks in one shell command.
# Contract: definitions alone perform no I/O; no hooks, app builds, or cleanup.
# Verification: shell/YAML checks and real APK signature checks; CI installs separate.

# Purpose: retain a real SDK verification result and every signing certificate.
# Invocation: install_trace_apks, or native verification of existing APK artifacts.
# Contract: fail on invalid/absent signatures; retain raw logs and complete hash lists.
# Verification: exercised with the actual manager and box uploader APKs.
record_trace_signature() (
  set -eu
  trace_signer=$1
  trace_apk=$2
  trace_label=$3
  trace_dir=$4
  mkdir -p "$trace_dir"
  "$trace_signer" verify --verbose --print-certs "$trace_apk" > "$trace_dir/$trace_label-signature.txt" 2>&1
  sed -n 's/^Signer #[0-9][0-9]* certificate SHA-256 digest: \([0-9a-f]\{64\}\)$/\1/p' "$trace_dir/$trace_label-signature.txt" > "$trace_dir/$trace_label-certificates-unsorted.txt"
  sort "$trace_dir/$trace_label-certificates-unsorted.txt" > "$trace_dir/$trace_label-certificates.sha256"
  test -s "$trace_dir/$trace_label-certificates.sha256"
  sha256sum "$trace_apk" > "$trace_dir/$trace_label-input.sha256"
  cat "$trace_dir/$trace_label-certificates.sha256" "$trace_dir/$trace_label-input.sha256"
)

# Purpose: prove the installed single APK is exactly the downloaded input.
# Invocation: install_trace_apks after native signature admission.
# Contract: package input contains only identifier characters; require the full one
# expected base APK, pull it back, retain all evidence, and fail on any byte mismatch.
# Verification: documented native ADB contract; real device execution belongs to CI.
install_and_record_trace_apk() (
  set -eu
  trace_apk=$1
  trace_package=$2
  trace_label=$3
  trace_dir=$4
  case "$trace_package" in
    ""|*[!A-Za-z0-9_.]*) printf '%s\n' "Invalid package identifier" >&2; exit 1 ;;
  esac
  adb install -r -g --no-incremental "$trace_apk" || adb install -r "$trace_apk"
  adb shell pm path "$trace_package" > "$trace_dir/$trace_label-pm-path-raw.txt"
  tr -d '\r' < "$trace_dir/$trace_label-pm-path-raw.txt" > "$trace_dir/$trace_label-pm-path.txt"
  sed -n 's/^package://p' "$trace_dir/$trace_label-pm-path.txt" > "$trace_dir/$trace_label-apk-paths.txt"
  trace_count=$(wc -l < "$trace_dir/$trace_label-apk-paths.txt")
  if [ "$trace_count" -ne 1 ]; then
    printf '%s\n' "Expected one complete installed APK for $trace_package; received $trace_count" >&2
    exit 1
  fi
  IFS= read -r trace_installed_path < "$trace_dir/$trace_label-apk-paths.txt"
  adb pull "$trace_installed_path" "$trace_dir/$trace_label-installed.apk"
  sha256sum "$trace_apk" "$trace_dir/$trace_label-installed.apk" > "$trace_dir/$trace_label-installed.sha256"
  cat "$trace_dir/$trace_label-installed.sha256"
  cmp "$trace_apk" "$trace_dir/$trace_label-installed.apk"
  adb shell dumpsys package "$trace_package" > "$trace_dir/$trace_label-package.txt"
)

# Purpose: admit the signed pair, install the helper first, and retain exact inputs.
# Invocation: existing egress workflow; an empty helper URL keeps single-APK use.
# Contract: native signer and all downloads must succeed before installation; signer
# sets must match for signature-protected IPC. Preserve files on every failure, and
# never infer successful binding or zero egress from installation alone.
# Verification: real APK signer function tested locally; install/IPC/capture need CI.
install_trace_apks() (
  set -eu
  : "${TRACE_MANAGER_APK_URL:?Missing manager APK URL}"
  : "${TRACE_MANAGER_PACKAGE:?Missing manager package}"
  : "${ANDROID_HOME:?Missing Android SDK}"
  trace_dir=captures/apks
  mkdir -p "$trace_dir"
  find "$ANDROID_HOME/build-tools" -type f -name apksigner > "$trace_dir/signers.txt"
  sort -V "$trace_dir/signers.txt" > "$trace_dir/signers-sorted.txt"
  trace_signer=$(tail -n 1 "$trace_dir/signers-sorted.txt")
  test -x "$trace_signer"
  "$trace_signer" version > "$trace_dir/signer-version.txt"
  if [ -n "${TRACE_HELPER_APK_URL:-}" ]; then
    curl -fL -o "$trace_dir/helper-input.apk" -- "$TRACE_HELPER_APK_URL"
    record_trace_signature "$trace_signer" "$trace_dir/helper-input.apk" helper "$trace_dir"
  fi
  curl -fL -o "$trace_dir/manager-input.apk" -- "$TRACE_MANAGER_APK_URL"
  record_trace_signature "$trace_signer" "$trace_dir/manager-input.apk" manager "$trace_dir"
  if [ -n "${TRACE_HELPER_APK_URL:-}" ]; then
    cmp "$trace_dir/helper-certificates.sha256" "$trace_dir/manager-certificates.sha256"
    install_and_record_trace_apk "$trace_dir/helper-input.apk" com.applisto.appclonez.boxuploader helper "$trace_dir"
  fi
  install_and_record_trace_apk "$trace_dir/manager-input.apk" "$TRACE_MANAGER_PACKAGE" manager "$trace_dir"
)
