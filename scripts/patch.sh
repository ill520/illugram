#!/usr/bin/env bash
# Build a patch without staging anything in the developer's index.
set -eu -o pipefail
CDPATH= cd -P "$(dirname "$0")/.."
root="$PWD"
repo="$(CDPATH= cd -P -- "${1:?Expected host directory}" && pwd -P)"
target="${2:?Expected patch path}"
if [[ -e "$target" || -L "$target" || "$target" = */ || "$target" = */. || "$target" = */.. ]]; then
  echo 'Choose a new patch filename. Existing paths and links are refused.' >&2
  exit 2
fi
pinned=$(git -C "$repo" rev-parse HEAD)
case "$pinned" in
  4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7|de8f1c5249ce884b834ccd611c411c0e8afc3dbf) ;;
  *) echo "Unexpected upstream" >&2; exit 1 ;;
esac
if [[ -L build ]]; then
  echo 'The temporary index requires a local build directory without links.' >&2
  exit 2
fi
mkdir -p build
stage="$(mktemp -d "$root/build/staging.XXXXXX")"
trap 'rm -f -- "$stage/index" "$stage/index.lock" "$stage/verified.patch"; rmdir "$stage"' EXIT
trap 'exit 1' HUP INT TERM
export GIT_INDEX_FILE="$stage/index"
reduced=no
cd "$repo"
git read-tree HEAD
if [ "$pinned" = de8f1c5249ce884b834ccd611c411c0e8afc3dbf ]; then
  if [[ "${3:-}" = --without-widgets ]]; then
    reduced=yes
  fi
  # Export the same patch stack selected by the installer, including overlapping files.
  python3 -IB - "$root/scripts" "$reduced" <<'PY'
from pathlib import Path
import sys
sys.path.insert(0, sys.argv[1])
from mg_layers import stage_for_export
stage_for_export(Path.cwd(), sys.argv[2] == "yes")
PY
  if [[ "$reduced" = yes ]]; then
    git add -- TMessagesProj_Modules/fluxmp4/isoparser-1.0.6.src.zip
  fi
fi
python3 -IB - "$root/scripts" "$reduced" "$pinned" <<'PY'
import runpy
import sys
sys.path.insert(0, sys.argv[1])
checks = runpy.run_path(sys.argv[1] + "/verify-patch.py")
checks["stage_integration"](sys.argv[3], sys.argv[2] == "yes")
checks["stage_managed"](sys.argv[2] == "yes")
PY
git diff --cached --check
git diff --cached --binary > "$stage/verified.patch"
git apply --check -R "$stage/verified.patch"
git read-tree HEAD
git apply --cached --check "$stage/verified.patch"
git diff --cached --quiet
cd "$root"
# Use a same-directory temporary file even when the output is on another volume.
# link(2) atomically refuses any existing entry, including a dangling symlink.
python3 - "$stage/verified.patch" "$target" <<'PY'
import os
from pathlib import Path
import shutil
import sys
import tempfile

target = Path(sys.argv[2])
try:
    with open(sys.argv[1], 'rb') as source:
        # Walk from the script root (or /) without following directory links.
        for part in target.parent.parts:
            try:
                fd = os.open(part, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
            except FileNotFoundError:
                try:
                    os.mkdir(part)
                except FileExistsError:
                    pass  # A concurrent publisher may have created this directory.
                fd = os.open(part, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
            try:
                os.fchdir(fd)
            finally:
                os.close(fd)
        with tempfile.NamedTemporaryFile(dir='.', prefix='.patch-') as output:
            shutil.copyfileobj(source, output)
            output.flush()
            os.fsync(output.fileno())
            os.link(output.name, target.name)
except OSError as error:
    sys.exit(f'Cannot publish patch. Choose a new path without links. {error}')
PY
echo "Verified patch for $pinned"
