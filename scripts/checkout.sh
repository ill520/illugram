#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
variant="${2:-core}"
case "$variant" in
  core|mercurygram)
    pin=de8f1c5249ce884b834ccd611c411c0e8afc3dbf
    url=https://github.com/Mercurygram/Mercurygram.git ;;
  official)
    pin=4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7
    url=https://github.com/DrKLO/Telegram.git ;;
  *) echo "Use core, mercurygram or official" >&2; exit 2 ;;
esac
dir="${1:-$PWD/build/Telegram}"
if [[ -e "$dir" ]]; then
  echo "Destination exists. For a pinned checkout, use python3 scripts/apply.py PATH instead." >&2
  exit 2
fi
git init --quiet "$dir"
git -C "$dir" remote add origin "$url"
git -C "$dir" fetch --depth 1 origin "$pin"
git -C "$dir" checkout --detach "$pin"
modules=(TMessagesProj TMessagesProj_Modules)
flags=()
if [[ "$variant" == core ]]; then
  modules+=(':(exclude)TMessagesProj/jni/twidget/**')
  flags+=(--without-widgets)
fi
git -C "$dir" submodule update --init --recursive --depth 1 --jobs 3 -- "${modules[@]}"
if [[ "$variant" == core ]]; then
  ./scripts/pin-tinylid.sh "$dir"
  for name in nova-safe twidget widget-sandbox; do
    test ! -e "$dir/TMessagesProj/jni/twidget/$name/.git"
  done
fi
python3 scripts/apply.py "$dir" "${flags[@]}"
