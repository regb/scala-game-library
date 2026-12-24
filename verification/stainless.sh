#!/usr/bin/env bash
# Runs the Stainless built in a checkout, from its compiled classes (read-only).
#   STAINLESS_HOME  the checkout (default ~/vcs/stainless), after `sbt stainless-dotty/compile`
#   STAINLESS_JAVA  a java 21 or later (default: java)
set -euo pipefail
home="${STAINLESS_HOME:-$HOME/vcs/stainless}"
cp="$(cat "$home/frontends/dotty/target/streams/runtime/dependencyClasspath/_global/streams/export")"
exec "${STAINLESS_JAVA:-java}" -Xss1G -Xmx6G -cp "$cp" stainless.Main "$@"
