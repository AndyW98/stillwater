#!/usr/bin/env bash
# Renders the app's documentation screenshots (ShellRenderTest) into docs/assets/screens/.
#
# Robolectric's native graphics occasionally abort the test JVM during start-up
# ("JniConstants: Class not found: java/nio/...Buffer"), a race inside the native runtime.
# Each render therefore runs in its own Gradle invocation and is retried a few times.
set -uo pipefail
cd "$(dirname "$0")/.."

tests=$(grep -oE '@Test fun [a-zA-Z]+' app/src/test/java/app/stillwater/ui/ShellRenderTest.kt | awk '{print $3}')
mkdir -p docs/assets/screens
failed=()
for t in $tests; do
  ok=0
  for attempt in 1 2 3 4; do
    if ./gradlew -q :app:testDebugUnitTest --tests "*ShellRenderTest.$t" -Pstillwater.render=true --rerun >/dev/null 2>&1; then
      ok=1; break
    fi
    echo "  $t: attempt $attempt failed, retrying" >&2
  done
  if [ "$ok" = 1 ]; then echo "rendered $t"; else failed+=("$t"); fi
done
cp app/build/shell-renders/*.png docs/assets/screens/ 2>/dev/null || true
if [ ${#failed[@]} -gt 0 ]; then echo "FAILED: ${failed[*]}" >&2; exit 1; fi
