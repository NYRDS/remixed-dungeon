#!/bin/bash
DIR="$( cd "$( dirname "${BASH_SOURCE[0]}" )" && pwd )"
export JAVA_HOME="$DIR/jdk"
# default heap on big-RAM boxes plateaus the desktop build at ~630MB RSS
# macOS ships the window/event loop on the first thread only; without this
# flag GLFW aborts with "may only be used on the main thread"
"$JAVA_HOME/bin/java" -XstartOnFirstThread -Xms64m -Xmx512m -XX:+UseSerialGC --add-opens java.base/java.util=ALL-UNNAMED -Dassets.dir=assets -jar "$DIR/RemixedDungeon.jar"
