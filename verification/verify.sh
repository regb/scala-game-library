#!/usr/bin/env bash
# Verifies the sources of SGL and of its examples that have Stainless contracts.
#   verify.sh rules [options]  the rules of snake and sgl.Insets
#   verify.sh view [options]   the drawing of snake, on spec/Providers.scala (needs z3 on the PATH)
# The options go to Stainless. See README.md.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$(dirname "$here")"
what="${1:-}"
[[ $# -gt 0 ]] && shift
options=(--no-colors --timeout=30 --infer-measures=false --check-measures=true)
rules=("$root/core/src/main/scala/sgl/Insets.scala" "$root/examples/snake/Snake.scala")
case "$what" in
  rules)
    exec "$here/stainless.sh" "${options[@]}" "$@" "${rules[@]}" ;;
  view)
    command -v z3 > /dev/null || { echo "z3 is not on the PATH" >&2; exit 2; }
    # The native Z3 has no floating point, which the canvas uses.
    exec "$here/stainless.sh" "${options[@]}" --solvers=smt-z3 \
      --functions=currentField,drawSquare,drawSquares,renderGame,renderBackground,renderNoRoom \
      "$@" "${rules[@]}" "$here/spec/Providers.scala" "$root/examples/snake/SnakeView.scala" ;;
  *)
    echo "usage: verify.sh rules|view [stainless options]" >&2; exit 2 ;;
esac
