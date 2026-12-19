#!/bin/sh
# Runs the platform-independent tests on any JDK 8+. JUNIT_CP can point at your own jars.
set -e
cd "$(dirname "$0")"
CP=${JUNIT_CP:-/usr/share/java/junit4.jar:/usr/share/java/hamcrest-core.jar}
rm -rf build/test && mkdir -p build/test
javac -nowarn -encoding UTF-8 -d build/test -cp "$CP" app/src/main/java/dev/stardive/core/*.java app/src/test/java/dev/stardive/core/*.java
java -cp "build/test:$CP" org.junit.runner.JUnitCore dev.stardive.core.CoreTest dev.stardive.core.AgentLoopTest dev.stardive.core.ProvidersTest
