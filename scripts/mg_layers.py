# SPDX-License-Identifier: GPL-2.0-or-later
"""Derive the chosen Mercurygram patch stack without staging the developer's work."""
from contextlib import closing, contextmanager
from pathlib import Path
from hashlib import sha256
import os
import runpy
import importlib.util
import subprocess
import tempfile

PIN = "de8f1c5249ce884b834ccd611c411c0e8afc3dbf"
ROOT = Path(__file__).resolve().parents[1]
LAYERS = ROOT / "hosts/mercurygram"
BASE = ("privacy", "branding")
FIRST_CORE = ("nowidget-native", "nowidget-build", "nowidget-java", "tinylid")
CORE = FIRST_CORE + ("media-compat", "restore-protection", "intro-branding",
                     "system-icons", "login-feedback", "draft-lifecycle", "build-inputs",
                     "login-progress", "transport-privacy", "login-recovery", "map-permission",
                     "https-defaults", "app-labels", "device-rows", "qr-privacy", "private-recalls",
                     "download-speed", "http-external", "http-fallback", "download-followup",
                     "login-followup", "welcome-ui", "illgram-mark", "story-reply-drafts", "bilingual", "bilingual-usage",
                     "settings-hub", "login-zh", "transcription-icon", "stage-version", "login-hours",
                     "task-menu", "task-settings", "task-reminders", "task-launch",
                     "today-settings", "today-mentions", "download-integrity",
                     "b8-base", "b8-double", "b8-input", "b8-voicekey", "b8-menu",
                     "b8-fold", "b8-appearance", "b8-quality", "b8-backup",
                     "task-reminder-handoff",
                     "b8-settings",
                     "b8-seconds", "b8-servicetime", "b8-thumbs",
                     "b8-recipient", "b8-edges", "b8-recent", "b8-volume",
                     "b8-vibration", "b8-swipe", "b8-singlevoice",
                     "b8-upload", "b8-upload-owner",
                     "b8-accounts",
                     "recall-history", "recall-media", "recall-protection",
                     "b8-hide-repeat",
                     "settings-row-width",
                     "scroll-stretch",
                     "ux-settings", "ux-message-info",
                     "recall-tap", "voice-finish", "page-account",
                     "settings-pages",
                     "module-fixes", "b8-modules", "recall-red", "account-routes", "device-privacy",
                     "login-environment", "account-fixes",
                     "review-fixes", "feature-fixes", "scale-fixes", "login-first", "settings-names",
                     "airport-pool", "web-route",
                     "chat-modules", "b8-locate", "media-modules", "b8-mediaview", "save-safe", "media-refresh",
                     "login-resume",
                     "call-foreground",
                     "login-reselect",
                     "save-owner",
                     "release-fixes",
                     "edited-red",
                     "qr-retry",
                     "airport-reliability",
                     "b8-keepphotos",
                     "quiet-read",
                     "opt-chat",
                     "opt-media",
                     "opt-net",
                     "live-route",
                     "login-wait",
                     "private-translate",
                     "unfinished-gray",
                     "private-network",
                     "app-icon", "settings-footer", "illugram-name", "public-identity")
DIALOGS = "TMessagesProj/src/main/java/org/telegram/ui/DialogsActivity.java"
MENU_DIALOGS = "e4b87707c2eb03bbb47e04b86423617376490e98e29cce289728db30efa7a73a"


def _overlay():
    # 隔离模式下只从脚本同级加载，不能从被验收的宿主目录导入。
    path = Path(__file__).resolve().with_name("prompt_overlay.py")
    if not path.is_file() or path.is_symlink():
        raise SystemExit("缺少可信的首页重建脚本")
    spec = importlib.util.spec_from_file_location("prompt_overlay", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def _stage_home(git, data):
    oid = git("hash-object", "-w", "--stdin", input=data).decode().strip()
    git("update-index", "--cacheinfo", "100644", oid, DIALOGS)


def _apply_layer(repo, git, name):
    git("apply", "--cached", "--whitespace=error-all", str(LAYERS / (name + ".patch")))
    if name != "chat-modules":
        return
    entry = git("ls-files", "--stage", "--", DIALOGS)
    if not entry and not git("ls-tree", PIN, "--", DIALOGS):
        return  # 无首页的合成仓库。
    overlay = _overlay()
    if not entry.startswith(b"100644 ") or sha256(git("show", ":" + DIALOGS)).hexdigest() != overlay.CHAT_LAYER_DIALOGS:
        raise SystemExit("聊天补丁后的首页内容或模式不符 " + DIALOGS)
    _stage_home(git, overlay.render(repo)[1][DIALOGS])


def _prefix_tree(repo, git, update):
    """仅显式升级时以已核验的旧版首页为差异起点，后续补丁仍从纯补丁树构造。"""
    tree = git("write-tree").decode().strip()
    page = repo / DIALOGS
    if not update or "chat-modules" not in CORE or not page.is_file() or page.is_symlink() or page.resolve() != repo.resolve() / DIALOGS:
        return tree
    previous = page.read_bytes()
    if sha256(previous).hexdigest() not in (MENU_DIALOGS, *_overlay().PREVIOUS_PAGES[DIALOGS]):
        return tree
    _stage_home(git, previous)
    installed = git("write-tree").decode().strip()
    git("read-tree", tree)
    return installed


@contextmanager
def _layer_index(repo):
    with tempfile.TemporaryDirectory(prefix="flux-layer-") as d:
        env = dict(os.environ, GIT_INDEX_FILE=str(Path(d) / "index"))
        def git(*args, **kwargs):
            return subprocess.check_output(["git", "-C", str(repo), *args], env=env, **kwargs)
        if git("rev-parse", "HEAD").decode().strip() != PIN:
            raise SystemExit("Wrong Mercurygram revision")
        git("read-tree", PIN)
        yield git


def composite(repo, reduced, *, start=0, stop=None, update=False):
    """A single patch handles overlaps and protects against partial application."""
    with _layer_index(repo) as git:
        baseline = PIN
        layers = (BASE + (CORE if reduced else ()))[:stop]
        if not 0 <= start < len(layers):
            raise ValueError("out of range patch subset")
        for index, name in enumerate(layers, 1):
            _apply_layer(repo, git, name)
            if index == start:
                baseline = _prefix_tree(repo, git, update)
        if update and stop and stop < len(BASE + CORE):
            git("read-tree", _prefix_tree(repo, git, True))
        git("diff", "--cached", "--check", baseline)
        return git("diff", "--cached", "--binary", "--no-renames", baseline)


def stage_for_export(repo, reduced):
    """The exporter provides its own scratch index, independent of the developer's index."""
    if not os.environ.get("GIT_INDEX_FILE"):
        raise SystemExit("Export requires a separate temporary Git index")
    subprocess.run(["git", "-C", str(repo), "apply", "--cached", "--whitespace=error-all"],
                   check=True, input=composite(repo, reduced))


def check(repo, patch, reverse=False, install=False):
    command = ["git", "-C", str(repo), "apply", "--whitespace=error-all"]
    if not install:
        command.append("--check")
    if reverse:
        command.append("--reverse")
    result = subprocess.run(command + ["-"], input=patch, capture_output=True)
    if result.returncode and install:
        raise SystemExit(result.stderr.decode())
    return result.returncode == 0


def _upgrade_prefixes(repo, update):
    # 空白源码和标准安装先走原有快捷路径，不需要枚举历史版本。
    yield 0
    if check(repo, composite(repo, True, stop=len(BASE), update=update), reverse=True):
        yield len(BASE)
    # 只在本次倒查里复用精确的前缀树。旧首页仅供反查，不能进入下一层。
    with _layer_index(repo) as git:
        trees = []
        for index, name in enumerate((BASE + CORE)[:-1], 1):
            _apply_layer(repo, git, name)
            if index >= len(BASE + FIRST_CORE):
                trees.append((index, git("write-tree").decode().strip()))
        for index, tree in reversed(trees):
            git("read-tree", tree)
            if update:
                git("read-tree", _prefix_tree(repo, git, True))
            git("diff", "--cached", "--check", PIN)
            patch = git("diff", "--cached", "--binary", "--no-renames", PIN)
            if check(repo, patch, reverse=True):
                yield index


def install_core(repo, *, menu=None, update=False):
    full = composite(repo, True)
    if check(repo, full, reverse=True):
        verify_layer_files(repo, len(BASE + CORE))
        return
    # Upgrade only a known installed prefix. Concatenating patches is incorrect if they
    # touch the same file, so derive a single tree-to-tree delta in the temporary index.
    with closing(_upgrade_prefixes(repo, update)) as prefixes:
        for prefix in prefixes:
            candidate = composite(repo, True, start=prefix, update=update) if prefix else full
            if check(repo, candidate):
                verify_layer_files(repo, prefix, menu=menu, update=update)
                check(repo, candidate, install=True)
                break
        else:
            if (repo / "TMessagesProj/illgram-reserved.sha256").exists():
                verify_layer_files(repo, len(BASE + CORE))
            raise SystemExit("Conflicting Mercurygram changes. Use a clean or standard Fluxgram worktree.")
    if not check(repo, full, reverse=True):
        raise SystemExit("Core patch failed reverse check")


def verify_core(repo):
    if not check(repo, composite(repo, True), reverse=True):
        raise SystemExit("Reduced patch stack differs from sources")
    count = verify_layer_files(repo, len(BASE + CORE))
    print(f"PASS reduced patch, {count} exact files, {len(BASE)+len(CORE)} layers")


def verify_layer_files(repo, prefix, *, export_tree=None, menu=None, update=False):
    # A reverse --check tolerates unrelated edits. Match every affected byte as well.
    with tempfile.TemporaryDirectory(prefix="flux-layer-") as d:
        env = dict(os.environ, GIT_INDEX_FILE=str(Path(d) / "index"))
        def git(*args, **kwargs):
            return subprocess.check_output(["git", "-C", str(repo), *args], env=env, **kwargs)
        git("read-tree", PIN)
        expected = PIN
        # Upgrades also protect paths introduced after the installed prefix.
        # A standard export has only BASE, with no dependency on the core layers.
        layers = BASE + CORE
        if not 0 <= prefix <= len(layers):
            raise ValueError("out of range patch prefix")
        if export_tree is not None:
            layers = layers[:prefix]
        for index, name in enumerate(layers, 1):
            _apply_layer(repo, git, name)
            if index == prefix:
                expected = _prefix_tree(repo, git, update and export_tree is None and prefix < len(layers))
        # Include files changed by the prefix even if a later layer undoes that change.
        names = {name for base in {PIN, expected} for name in
                 git("diff", "--cached", "--no-renames", "--name-only", "-z", base).decode().split("\0")
                 if name}
        if not names:
            return 0
        # 同一首页有纯补丁版和叠加首页功能版。只允许当前前缀对应的精确字节。
        dialogs = DIALOGS
        home = None
        previous_digest = None
        # 聊天层已在隔离索引中重建完整首页，直接核对文件与模式。历史前缀仍按原层验收。
        if dialogs in names and "chat-modules" not in layers[:prefix]:
            overlay = runpy.run_path(str(Path(__file__).with_name("prompt_overlay.py")))
            raw = git("show", expected + ":" + dialogs)
            actual = overlay["checked"](repo, dialogs)
            if actual != raw or export_tree is not None:
                digest = sha256(raw).hexdigest()
                slots = digest == overlay["ACCOUNT_DIALOGS"]
                if not slots and digest != overlay["PIN_DIALOGS"]:
                    raise SystemExit("首页补丁层版本未知，请核对 " + dialogs)
                if not slots and export_tree is None:
                    # 仅升级前接受已登记的历史页。旧菜单还须独立核对固定摘要。
                    known = set(overlay["PREVIOUS_PAGES"][dialogs]) - {overlay["HOME_27B"], overlay["HOME_27C"], overlay["ACCOUNT_DIALOGS"]} if update else set()
                    if actual == menu:
                        known.add(overlay["MENU_DIALOGS"])
                    previous_digest = next((item for item in known if item == sha256(actual).hexdigest()), None)
                if previous_digest is None:
                    _, pages = overlay["render"](repo, slots=slots, chat=False)
                    home = pages[dialogs]
                    if actual != home:
                        raise SystemExit("Reduced patch differs from working file " + dialogs)
                if export_tree is not None:
                    if git("show", export_tree + ":" + dialogs) != home:
                        raise SystemExit("Export differs from patch layers: " + dialogs)
                    # 只替换隔离索引中的内容编号，原层文件模式仍由后续完整差异核对。
                    mode = git("ls-tree", expected, "--", dialogs).split()[0].decode()
                    blob = git("rev-parse", export_tree + ":" + dialogs).decode().strip()
                    git("update-index", "--cacheinfo", mode, blob, dialogs)
        if export_tree is not None:
            # The sparse checkout omits both deleted and unexported files. Compare the
            # reconstructed index to the actual export, including file modes.
            diff = git("--literal-pathspecs", "diff", "--cached", "--no-renames",
                       "--name-only", "-z", export_tree, "--", *sorted(names))
            if diff:
                raise SystemExit("Export differs from patch layers: " + os.fsdecode(diff.split(b"\0", 1)[0]))
        present = set(git("--literal-pathspecs", "ls-tree", "-r", "--name-only", "-z", expected, "--", *sorted(names))
                      .decode().split("\0"))
        for name in sorted(names):
            path=repo/name
            if name not in present:
                valid=not path.exists() and not path.is_symlink()
            elif name == dialogs and previous_digest is not None:
                valid = sha256(overlay["checked"](repo, name)).hexdigest() == previous_digest
            else:
                data = home if name == dialogs and home is not None else git("show", expected + ":" + name)
                valid=path.is_file() and not path.is_symlink() and path.read_bytes()==data
            if valid and name == dialogs and name in present:
                valid = path.resolve() == repo.resolve() / name and not path.stat().st_mode & 0o111
            if not valid:
                raise SystemExit("Reduced patch differs from working file " + name)
        return len(names)
