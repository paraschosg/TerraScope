#!/usr/bin/env bash
# Renders snapshot shots to .snapshots/<shot>@<scale>x.png without ever showing a window.
#
#   tools/snap.sh list              every registered shot
#   tools/snap.sh kit 2             a group: every shot named kit-*, at scale 2
#   tools/snap.sh shell-scanner     one shot
#   tools/snap.sh all               everything
#
# Exit code 0 = all written and none blank; 2 = a shot failed or is blank; 64 = bad arguments.
# Shots are registered in com.terrascope.dev.Shots (see its Javadoc for adding your own).
set -euo pipefail
cd "$(dirname "$0")/.."

if [ $# -lt 1 ]; then
  echo "usage: tools/snap.sh <shot|group|all|list> [scale]" >&2
  exit 64
fi

tools/mvn.sh -q -o compile >&2 || tools/mvn.sh -q compile >&2
if [ ! -s target/cp.txt ] || [ pom.xml -nt target/cp.txt ]; then
  tools/mvn.sh -q -o dependency:build-classpath -Dmdep.outputFile=target/cp.txt >&2 \
    || tools/mvn.sh -q dependency:build-classpath -Dmdep.outputFile=target/cp.txt >&2
fi

JAVA=""
if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java.exe" ]; then JAVA="$JAVA_HOME/bin/java.exe"; fi
if [ -z "$JAVA" ]; then
  for candidate in "$HOME"/.jdks/*25*; do
    if [ -x "$candidate/bin/java.exe" ]; then JAVA="$candidate/bin/java.exe"; fi
  done
fi
if [ -z "$JAVA" ]; then
  echo "No JDK 25 found. Set JAVA_HOME." >&2
  exit 1
fi

exec "$JAVA" --enable-native-access=ALL-UNNAMED -Djava.awt.headless=true -Dprism.lcdtext=false \
  -cp "target/classes;$(cat target/cp.txt)" com.terrascope.dev.SnapshotHarness "$@"
