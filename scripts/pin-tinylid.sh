#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-2.0-or-later
# Run in a newly created, clean Mercurygram checkout, before building the reduced variant.
set -euo pipefail
root="$(realpath "$1")"
test "$(git -C "$root" rev-parse HEAD)" = de8f1c5249ce884b834ccd611c411c0e8afc3dbf
old=5fea3f090665ecec763589a5b1c5af43595e3e6d
pin=64739ceb84a49d2b57bf2b017ac5a70cb6659a4f
src="$root/TMessagesProj/jni/tinylid"
if [[ ! -e "$src/.git" ]]; then
  git -C "$root" submodule update --init --depth 1 -- TMessagesProj/jni/tinylid
fi
test "$(realpath "$(git -C "$src" rev-parse --show-toplevel)")" = "$src"
actual="$(git -C "$src" rev-parse HEAD)"
if [[ "$actual" != "$old" && "$actual" != "$pin" ]]; then
  echo 'Unexpected tinylid revision. Use a clean worktree.' >&2
  exit 2
fi
test -z "$(git -C "$src" status --porcelain --untracked-files=all)"
if ! git -C "$src" cat-file -e "$pin^{commit}" 2>/dev/null; then
  git -C "$src" fetch --depth 3 https://github.com/dkaraush/tinylid.git "$pin"
fi
if ! git -C "$src" cat-file -e "$old^{commit}" 2>/dev/null; then
  git -C "$src" fetch --depth 1 https://github.com/dkaraush/tinylid.git "$old"
fi
test "$(git -C "$src" diff --name-only "$old" "$pin")" = $'Cargo.toml\nLICENSE'
git -C "$src" diff --exit-code "$old" "$pin" -- src include tinylid.bin.gz
if [[ "$actual" != "$pin" ]]; then git -C "$src" checkout --detach "$pin"; fi
grep -Fxq 'license = "GPL-3.0-or-later"' "$src/Cargo.toml"
test -s "$src/LICENSE"
echo "tinylid $pin, GPL-3.0-or-later, sources and model match $old"
git -C "$src" diff --stat "$old" "$pin"
