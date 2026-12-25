#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
command -v java >/dev/null || { echo 'JDK 17 is required' >&2; exit 1; }
command -v gradle >/dev/null || { echo 'Gradle 8.9 is required (or run the GitHub Actions workflow)' >&2; exit 1; }
cd "$ROOT/android"
gradle --no-daemon :app:assembleDebug
printf '\nAPK: %s\n' "$ROOT/android/app/build/outputs/apk/debug/app-debug.apk"
