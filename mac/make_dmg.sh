#!/usr/bin/env bash
# Builds dist/Mickey.dmg. Leaves build/Mickey.app (the copy you run) alone.
set -euo pipefail
cd "$(dirname "$0")"
export DEVELOPER_DIR="${DEVELOPER_DIR:-/Applications/Xcode.app/Contents/Developer}"

WORK="$(mktemp -d)"
APP_DIR="$WORK/Mickey.app" ./build_app.sh
# Seal the whole bundle. Without this a downloaded copy is reported as "damaged".
codesign --force --sign - --identifier com.pixmickey.mac "$WORK/Mickey.app"
codesign --verify --strict "$WORK/Mickey.app"

xcrun swift dmg/background.swift 1 "$WORK/bg.png"
xcrun swift dmg/background.swift 2 "$WORK/bg@2x.png"
tiffutil -cathidpicheck "$WORK/bg.png" "$WORK/bg@2x.png" -out "$WORK/bg.tiff"

VENV=build/dmg-venv
[ -x "$VENV/bin/dmgbuild" ] || { python3 -m venv "$VENV" && "$VENV/bin/pip" install -q dmgbuild==1.6.5; }

mkdir -p ../dist
rm -f ../dist/Mickey.dmg
"$VENV/bin/dmgbuild" -s dmg/settings.py -D app="$WORK/Mickey.app" -D background="$WORK/bg.tiff" Mickey ../dist/Mickey.dmg
echo "Built dist/Mickey.dmg"
