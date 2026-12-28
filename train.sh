#!/usr/bin/env bash
# The players learn from whole matches: ./train.sh folder, with match.xml, events.xml and positions.xml of each match in a folder of its own.
# ./train.sh folder check: learns from all but one, and tests on that one.
set -euo pipefail
cd "$(dirname "$0")"
unset TORNADOVM_HOME
./mvnw -q -B package -DskipTests
exec "${JAVA_HOME:+$JAVA_HOME/bin/}java" --enable-native-access=ALL-UNNAMED -Xmx12g ${JAVA_OPTS:-} -cp "target/freeze-the-goal-1.0.0.jar:target/quarkus-app/lib/main/*:target/quarkus-app/lib/boot/*" demo.whatif.Training "$@"
