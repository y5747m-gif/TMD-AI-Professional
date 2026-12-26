#!/usr/bin/env bash
# Downloads the MediaPipe hand-landmarker model used by HandMotion AI.
# The model is a binary and is git-ignored. Recognition never downloads it
# at runtime — it must be packaged into the APK assets.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DEST="$ROOT/app/src/main/assets/hand_landmarker.task"
URLS=(
  "https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/1/hand_landmarker.task"
  "https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/latest/hand_landmarker.task"
)

mkdir -p "$(dirname "$DEST")"
if [[ -f "$DEST" ]]; then
  echo "Model already present: $DEST ($(wc -c < "$DEST") bytes)"
  exit 0
fi

for url in "${URLS[@]}"; do
  echo "Fetching $url"
  if curl -L --fail --retry 3 --retry-delay 2 -o "$DEST.partial" "$url"; then
    mv "$DEST.partial" "$DEST"
    echo "Saved $DEST ($(wc -c < "$DEST") bytes)"
    exit 0
  fi
  rm -f "$DEST.partial"
  echo "Failed: $url"
done

echo "Could not download hand_landmarker.task. Check your network and re-run." >&2
exit 1
