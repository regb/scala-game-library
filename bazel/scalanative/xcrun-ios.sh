#!/usr/bin/env bash
set -euo pipefail

: "${SGL_IOS_SDK:?SGL_IOS_SDK must be iphoneos or iphonesimulator}"
: "${SGL_IOS_MINIMUM_VERSION:?SGL_IOS_MINIMUM_VERSION must be set}"

case "$(basename "$0")" in
  *clangxx) compiler=clang++ ;;
  *) compiler=clang ;;
esac

case "$SGL_IOS_SDK" in
  iphoneos)
    target="arm64-apple-ios${SGL_IOS_MINIMUM_VERSION}"
    ;;
  iphonesimulator)
    target="arm64-apple-ios${SGL_IOS_MINIMUM_VERSION}-simulator"
    ;;
  *)
    echo "unsupported iOS SDK: $SGL_IOS_SDK" >&2
    exit 2
    ;;
esac

filtered=()
for argument in "$@"; do
  case "$argument" in
    --emit-static-lib)
      # Scala Native 0.5.12 uses this as an internal marker for its static
      # library build. Apple clang does not recognize it; Scala Native creates
      # the archive after compilation, so the marker must not reach clang.
      ;;
    *)
      filtered+=("$argument")
      ;;
  esac
done

exec /usr/bin/xcrun --sdk "$SGL_IOS_SDK" "$compiler" -target "$target" "${filtered[@]}"
