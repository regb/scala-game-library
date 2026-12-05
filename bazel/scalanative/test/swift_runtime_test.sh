#!/usr/bin/env bash
set -euo pipefail

workspace="${TEST_SRCDIR}/_main"
if [[ ! -d "$workspace" ]]; then
  workspace="${TEST_SRCDIR}/${TEST_WORKSPACE}"
fi
archive="$workspace/bazel/scalanative/test/ios_simulator.a"
header="$workspace/bazel/scalanative/test/sgl_ios.h"
source="$workspace/bazel/scalanative/test/IOSSmoke.swift"
out="${TEST_TMPDIR}/sgl-ios-smoke"
sdk="$(/usr/bin/xcrun --sdk iphonesimulator --show-sdk-path)"

/usr/bin/xcrun --sdk iphonesimulator swiftc \
  -target arm64-apple-ios15.0-simulator \
  -sdk "$sdk" \
  -import-objc-header "$header" \
  "$source" "$archive" \
  -o "$out"

/usr/bin/file "$out" >"${TEST_TMPDIR}/file.txt"
/usr/bin/xcrun nm -gU "$out" >"${TEST_TMPDIR}/symbols.txt"
/usr/bin/grep -q 'Mach-O 64-bit executable arm64' "${TEST_TMPDIR}/file.txt"
/usr/bin/grep -q '_ScalaNativeInit' "${TEST_TMPDIR}/symbols.txt"
/usr/bin/grep -q '_sgl_add' "${TEST_TMPDIR}/symbols.txt"

read -r runtime device_type < <(
  /usr/bin/xcrun simctl list runtimes -j | /usr/bin/python3 -c '
import json
import sys

runtimes = [
    runtime
    for runtime in json.load(sys.stdin)["runtimes"]
    if runtime.get("isAvailable")
    and runtime["identifier"].startswith("com.apple.CoreSimulator.SimRuntime.iOS")
    and any(device.get("productFamily") == "iPhone" for device in runtime.get("supportedDeviceTypes", []))
]
if not runtimes:
    raise SystemExit("no available iOS Simulator runtime")
runtime = runtimes[-1]
device = next(device for device in runtime["supportedDeviceTypes"] if device.get("productFamily") == "iPhone")
print(runtime["identifier"], device["identifier"])
'
)

udid="$(/usr/bin/xcrun simctl create "sgl-static-library-test-$$" "$device_type" "$runtime")"
cleanup() {
  /usr/bin/xcrun simctl shutdown "$udid" >/dev/null 2>&1 || true
  /usr/bin/xcrun simctl delete "$udid" >/dev/null 2>&1 || true
}
trap cleanup EXIT

/usr/bin/xcrun simctl boot "$udid"
/usr/bin/xcrun simctl bootstatus "$udid" -b >/dev/null
/usr/bin/xcrun simctl spawn "$udid" "$out"
echo "ran Swift executable linked with Scala Native static library"
