#!/usr/bin/env bash
set -euo pipefail

version=${1:-}
if [[ $# != 1 || "$version" == *SNAPSHOT* ]] ||
   [[ ! "$version" =~ ^v?[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.-]+)?$ ]]; then
    echo "Usage: $0 <immutable SemVer tag>" >&2
    exit 2
fi

sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
if [[ -z "$sdk" || ! -f "$sdk/platforms/android-36/android.jar" || ! -d "$sdk/build-tools/36.0.0" ]]; then
    echo "Set ANDROID_HOME to an Android SDK with platforms;android-36 and build-tools;36.0.0 installed." >&2
    exit 2
fi

repo=$(cd "$(dirname "$0")/.." && pwd)
temp=$(mktemp -d)
trap 'rm -rf "$temp"' EXIT
mkdir -p "$temp/consumer"
cp -R "$repo/samples/jitpack-consumer/." "$temp/consumer/"

run_consumer() {
    "$repo/gradlew" --project-dir "$temp/consumer" --gradle-user-home "$temp/gradle" \
        --no-daemon --configuration-cache --console=plain \
        -Dorg.gradle.internal.http.connectionTimeout=300000 \
        -Dorg.gradle.internal.http.socketTimeout=300000 \
        -PjitpackVersion="$version" "$@"
}

# JitPack builds a newly published Git tag on the first artifact request.
# Retry with refreshed dependency metadata while that build is being prepared.
for attempt in $(seq 1 12); do
    if run_consumer --refresh-dependencies compileKotlinJvm assembleDebug; then
        exit 0
    fi
    if [[ "$attempt" -eq 12 ]]; then
        echo "JitPack consumer resolution failed after $attempt attempts." >&2
        exit 1
    fi
    sleep 20
done
