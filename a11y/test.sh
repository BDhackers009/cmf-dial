#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail
cd "$(dirname "$0")"

OUT=build/host-tests
rm -rf "$OUT"
mkdir -p "$OUT"

SOURCES=(
  src/com/cmf/scroll/GestureQueue.java
  src/com/cmf/scroll/SwipeProfiles.java
  src/com/cmf/scroll/CameraScoring.java
  src/com/cmf/scroll/ZoomPolicy.java
  src/com/cmf/scroll/ForegroundPackagePolicy.java
)
TESTS=(
  test/com/cmf/scroll/GestureQueueTest.java
  test/com/cmf/scroll/SwipeProfilesTest.java
  test/com/cmf/scroll/CameraScoringTest.java
  test/com/cmf/scroll/ZoomPolicyTest.java
  test/com/cmf/scroll/ForegroundPackagePolicyTest.java
)

for source in "${SOURCES[@]}"; do
  if grep -Eq '(^|[[:space:]])import[[:space:]]+android\.' "$source"; then
    echo "Android import in pure policy: $source" >&2
    exit 1
  fi
done

javac --release 8 -d "$OUT" "${SOURCES[@]}" "${TESTS[@]}"
for test in "${TESTS[@]}"; do
  class=${test#test/}
  class=${class%.java}
  class=${class//\//.}
  java -cp "$OUT" "$class"
done
