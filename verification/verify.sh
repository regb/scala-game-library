#!/usr/bin/env bash
# Verifies the GameObject engine, the desktop-awt, desktop-lwjgl and html5 backends and the examples with Stainless, against SGL as it is compiled for the regular builds.
#   verify.sh                the engine, the backends, and all of the examples
#   verify.sh NAME...        some of them: engine, awt, lwjgl, html5, snake, menu, comet-run...
#   verify.sh --build ...    builds what is needed first
# STAINLESS_OPTIONS are options of Stainless, such as --vacuity, for everything but the proofs of snake.
# See stainless.sh for the Stainless that runs. z3 must be on the PATH, and cvc5 for the engine and the backends.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$(dirname "$here")"
bin="$root/bazel-bin"
cd "$root"
examples="$(ls -d examples/{beacon-run,hello-atlas,hello-canvas,hello-fonts,hello-scalagl,live-config,snake} \
  engines/screen2d/examples/{board,menu,platformer} \
  engines/gameobject/examples/{asteroids,comet-run,glb-model,hello-ui,lit-tabletop,solar-system,standees})"
build=false
if [[ "${1:-}" == --build ]]; then build=true; shift; fi
engine=true
awt=true
lwjgl=true
html5=true
if [[ $# -gt 0 ]]; then
  chosen=""
  engine=false
  awt=false
  lwjgl=false
  html5=false
  for name in "$@"; do
    if [[ "$name" == engine ]]; then engine=true; continue; fi
    if [[ "$name" == awt ]]; then awt=true; continue; fi
    if [[ "$name" == lwjgl ]]; then lwjgl=true; continue; fi
    if [[ "$name" == html5 ]]; then html5=true; continue; fi
    dir="$(grep -E "/$name$" <<< "$examples")" || { echo "unknown example: $name" >&2; exit 2; }
    chosen="$chosen $dir"
  done
  examples="$chosen"
fi
command -v z3 > /dev/null || { echo "z3 is not on the PATH" >&2; exit 2; }
if $engine || $awt || $lwjgl || $html5; then command -v cvc5 > /dev/null || { echo "cvc5 is not on the PATH" >&2; exit 2; }; fi
$build && bazel build --remote_download_outputs=all //core:sgl-core //engines:all //modules/... //extensions:all \
  $($awt && echo //backends/desktop-awt:sgl-desktop-awt) $($lwjgl && echo //backends/desktop-lwjgl:sgl-desktop-lwjgl) $($html5 && echo //backends/html5:sgl-html5) $(printf '//%s:core ' $examples)
libraries="$(ls "$bin"/core/sgl-core.jar "$bin"/engines/sgl-{screen2d,gameobject}.jar "$bin"/modules/sgl-{scene2d,particles}.jar \
  "$bin"/modules/ui/ui.jar "$bin"/modules/live-config/live-config.jar "$bin"/extensions/sgl-{tiled,tiled-gameobject,glb-gameobject}.jar | paste -sd:)"
cache="${XDG_CACHE_HOME:-$HOME/.cache}/sgl-stainless"
common=(--no-colors --infer-measures=false)
failed=()

run() { # NAME OPTIONS...
  local name="$1" log; shift
  local proofs="${name%%-*}" # the runs of snake share theirs
  if [[ "$proofs" != snake ]]; then proofs="$name"; fi
  log="$(mktemp)"
  if "$here/stainless.sh" "${common[@]}" "--cache-dir=$cache/$proofs" "$@" > "$log" 2>&1; then
    echo "$name: $(grep '^total' "$log" | tail -1 | tr -s ' ')"
    rm "$log"
  else
    echo "$name: NOT PROVED, see $log"
    failed+=("$name")
  fi
}

# What Stainless supports is verified as usual, and the rest against the contracts.
unsupported() { # NAME CLASSPATH SOURCES...
  local name="$1" classpath="$2"; shift 2
  # shellcheck disable=SC2086
  run "$name" --allow-unsupported --timeout=60 --solvers="$solvers" --source-version=3.3 "--classpath=$classpath" ${STAINLESS_OPTIONS:-} "$@"
}

solvers=smt-z3
if command -v cvc5 > /dev/null; then solvers=smt-z3,smt-cvc5; fi
if $engine; then
  # The sources of the engine itself, in parts that each take less memory
  sources="$root/engines/gameobject/src/main/scala/sgl/engine/gameobject"
  unsupported engine-opengl "$libraries" "$sources"/opengl/*.scala
  # shellcheck disable=SC2046
  unsupported engine-render "$libraries" $(find "$sources"/{render2d,render3d,ui,spatial2d,spatial3d} -name '*.scala')
  unsupported engine-core "$libraries" "$sources"/*.scala "$sources"/extras/*.scala
  unsupported engine-batches "$libraries" "$root"/core/src/main/scala/sgl/{VertexBatch,GlyphCache}.scala
fi

if $awt; then
  # models/Awt.scala is what is trusted of AWT itself
  shared="$(ls "$bin"/backends/{desktop-jvm-shared/desktop-jvm-shared,desktop-shared/desktop-shared,jvm-shared/jvm-shared}.jar | paste -sd:)"
  unsupported awt "$libraries:$shared" "$root"/backends/desktop-awt/src/main/scala/sgl/awt/*.scala "$here/models/Awt.scala"
fi

if $lwjgl; then
  shared="$(ls "$bin"/backends/{desktop-jvm-shared/desktop-jvm-shared,desktop-shared/desktop-shared,jvm-shared/jvm-shared}.jar | paste -sd:)"
  jars="$(bazel cquery --output=files 'deps(//backends/desktop-lwjgl:sgl-desktop-lwjgl)' 2> /dev/null |
    grep -E '^external/.*/lwjgl(-[a-z]+)?-[0-9.]+\.jar$' | sed "s#^external/#$(bazel info output_base 2> /dev/null)/external/#" | paste -sd:)"
  # models/Lwjgl.scala is what is trusted of LWJGL, GLFW and OpenGL
  unsupported lwjgl "$libraries:$shared:$jars" "$root"/backends/{lwjgl-shared,desktop-lwjgl}/src/main/scala/sgl/lwjgl/*.scala "$here/models/Lwjgl.scala"
fi

if $html5; then
  # Scala.js has builds of its own of core and of the libraries
  jars="$(bazel cquery --output=files 'deps(//backends/html5:sgl-html5)' 2> /dev/null |
    grep -E '/(sgl-core|sgl-screen2d|scalajs-dom_sjs1_3-[^/]*|scalajs-library_2.13-[^/]*|scala3-library_sjs1_3-[^/]*)\.jar$' |
    grep -E '/sgl-|^external/' | grep -v k8-opt-exec | sed "s#^external/#$(bazel info output_base 2> /dev/null)/external/#")"
  # Stainless comes with the library of Scala: only what Scala.js adds to it is needed
  scalajs="$(mktemp -d)"
  trap 'rm -rf "$scalajs"' EXIT
  unzip -q "$(grep scala3-library_sjs1_3 <<< "$jars")" 'scala/scalajs/*' -d "$scalajs"
  # models/Html5.scala is what is trusted of the browser
  # shellcheck disable=SC2046
  unsupported html5 "$(grep -v scala3-library_sjs1_3 <<< "$jars" | paste -sd:):$scalajs" -scalajs \
    $(find "$root/backends/html5/src/main" -name '*.scala') "$here/models/Html5.scala"
fi

for dir in $examples; do
  name="$(basename "$dir")"
  if [[ "$name" == snake ]]; then
    # These are proofs about whole games, by induction, so they accept nothing that is not supported.
    # The rules need the native Z3; it has no floating point, which the canvas uses.
    snake="$root/$dir"
    # The slowest one takes a minute on a busy computer
    run snake-rules --timeout=180 --solvers=nativez3 --check-measures=true "--classpath=$libraries" "$snake/Snake.scala"
    run snake-view --timeout=180 --solvers=smt-z3 --check-measures=true "--classpath=$libraries" \
      --functions=drawFrame,currentField,drawSquare,drawSquares,renderGame,renderBackground,renderNoRoom \
      "$snake/Snake.scala" "$snake/SnakeView.scala"
    # What connects them to the platform is a cake, which is not supported
    run snake-app --allow-unsupported --timeout=180 --solvers=nativez3,smt-z3 --source-version=3.3 "--classpath=$libraries" \
      "$snake/Snake.scala" "$snake/SnakeView.scala" "$snake/App.scala"
  else
    # A development tool, on a backend: its class is trusted.
    files="$(find "$root/$dir" -name '*.scala' | grep -vE '/(android|desktop|html5)|Suite|BrowserTest|BeaconPlay')"
    # shellcheck disable=SC2086
    unsupported "$name" "$libraries:$bin/$dir/core.jar" $files
  fi
done
if [[ ${#failed[@]} -gt 0 ]]; then echo "not proved: ${failed[*]}" >&2; exit 1; fi
