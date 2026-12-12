#!/bin/sh
# Builds Efira Viewer from this checkout (the first time a few minutes: Gradle fetches what the app needs) and starts it
# on http://127.0.0.1:8792/viewer. ./run.sh --rebuild builds it again after the code changed; other arguments go to the
# viewer (--no-browser).
set -eu
here=$(cd "$(dirname "$0")" && pwd)
java="${JAVA_HOME:+$JAVA_HOME/bin/}java"
rebuild=
if [ "${1:-}" = "--rebuild" ]; then rebuild=1; shift; fi
if [ ! -f "$here/build/efira-mlog.jar" ] || [ -n "$rebuild" ]; then
  (cd "$here/../android" && ./gradlew --quiet :app:compileDebugKotlin -PnoModemd=true)
  "$here/build.sh"
fi
exec "$java" -jar "$here/build/efira-mlog.jar" "$@"
