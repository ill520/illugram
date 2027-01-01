# SPDX-License-Identifier: GPL-2.0-or-later
"""复跑固定的 25a 路由检查，再独立核对 p1 的源码接线。原版失败仍返回非零。"""
import argparse
import hashlib
from pathlib import Path
import runpy
import subprocess
import sys


ROOT = Path(__file__).resolve().parents[2]
CHECKER_SHA = "4137ec3c8f0c881a8dce614e9152a222761234fe83c80f46909746d8c39c79cd"

# 每组按文件内先后顺序给出必要片段。第一组末项用于在内存副本中模拟断路。
CASES = {
    "入口/归档和社区分支": [
        ("DialogsActivity", "void showItemOptions()", "if (communityId != 0)", "if (isArchive()) {",
         "new ArchiveSettingsActivity()", "this::showArchiveHelp"),
        ("DialogsActivity", "this::showArchiveHelp", "io.show();", "return; } final boolean isCurrentThemeDark;",
         "io.add(isCurrentThemeDark ? R.drawable.menu_day_mode_24")],
    "设置/宿主设置": [
        ("SettingsActivity", "case 100:", "presentSettingFragment(new it.belloworld.mercurygram.ui.MercurygramSettingsActivity(this));"),
        ("SettingsActivity", "SettingCell.Factory.of(100,", "SettingsRegistry.pageTitle(zh)", "SettingCell.Factory.of(1,"),
        ("SettingsRegistry", 'return chinese ? "illugram 设置" : "illugram Settings";')],
    "工作台/双入口": [
        ("MercurygramSettingsActivity", "hub.rows(query)", "SettingsActivity.SettingCell.Factory.illgram(entry, zh, row.state)"),
        ("IllgramMenuActivity", "if (context.getApplicationContext() instanceof PrivateCopies) return;",
         "NativeMenu.entries(", "if (handled[0]) return;", "handled[0] = true;"),
        ("NativeMenu", 'EXTRAS("增强功能", "Extras"), AI("AI", "AI")', "return UiText.pick(title, english);")],
    "工作台/路由分发": [
        ("IllgramMenuActivity", "if (!sameOwner(context) || getVisibleDialog() != null) return;",
         "else openWorkspace(target);", "if (target == null || target == NativeMenu.Target.COMMAND || target == NativeMenu.Target.BACKGROUND) return;",
         "presentFragment(new FluxgramActivity(target));"),
        ("FluxgramActivity", "pendingSection = null;", "resumed && board == current && getCurrentAccount() == UserConfig.selectedAccount",
         "current.openSection(section);")],
    "工作台/隐藏摘要": [
        ("Board", 'if (host.hideListPreviews()) detail.setText(UiText.pick("已隐藏预览", "Preview hidden"));'),
        ("SettingsRegistry", 'HIDE_PREVIEWS(PRIVACY, DEVICE, "hidePreviews", false'),
        ("NativeMenu", "return enabled(context, SettingsRegistry.HIDE_PREVIEWS);"),
        ("FluxgramActivity", "hideListPreviews = NativeMenu.hidePreviews(board.getContext());")],
    "工作台/收件箱": [
        ("DialogsActivity", "HomeFilterTabs.bind(filters.size(), all, filterTabsView.showAllChatsTab, quick,"),
        ("HomeFilterTabs", '"全部", "未读", "提到我", "群组", "私聊", "未静音"', "target.add(UNREAD + i - 1, labels[i], false);"),
        ("SettingsHub", "if (item == SettingsRegistry.INBOX) continue;"),
        ("Board", "host.hasNativeChatList() ? 1 : 0;", "j < 4;")],
    "工作台/搜索工作台": [
        ("Board", "case SEARCH: navigate(INBOX, 0); openSearch(); break;"),
        ("SettingsRegistry", 'SEARCH(CHAT, TOOL, "本机快搜聊天", "Local chat search"')],
    "工作台/每日简报": [
        ("Board", "case REPORT: navigate(REPORT, 0); break;"),
        ("SettingsRegistry", 'REPORT(CHAT, TOOL, "今日待回复汇总", "Today’s follow-ups"')],
    "工作台/待办与稍后看": [
        ("Board", "boolean canToggleTodo(Chat c)", "return desk.inActiveAccount(c) && host.currentAccount(c);"),
        ("Board", 'private final String SWITCH_FOR_TODO = UiText.pick("请先在客户端切换到此账号，再整理待办"',
         "case TODO: case REVIEW: navigate(TODO, 0);", "if (canToggleTodo(c)) owners.put(c.owner, c.account);",
         "boolean differentAccount = desk.current(c) && !canToggleTodo(c);", "if (marks.selected(c) && !canToggleTodo(c))",
         "marks.apply(mark)", "if (!marks.canUndo())", "marks.undo()"),
        ("Board", "if (!canToggleTodo(c)) { toast(SWITCH_FOR_TODO); return; } desk.toggle(c);")],
    "工作台/打开本地导出文件": [
        ("Board", "case ARCHIVE: host.extra(); break;"),
        ("SettingsRegistry", 'LOCAL_EXPORT(DATA, MODULE, "localExport", true', "ARCHIVE(DATA, TOOL,"),
        ("MercurygramSettingsActivity", "case ARCHIVE: return NativeMenu.enabled(getParentActivity(), SettingsRegistry.LOCAL_EXPORT) ? action() : null;")],
    "工作台/筛选账号": [
        ("Board", "case ACCOUNTS: chooseAccount(); break;"),
        ("SettingsRegistry", "ACCOUNTS(ACCOUNTS_GROUP, TOOL,")],
    "工作台/聊天授权": [
        ("Board", "case PERMISSIONS: navigate(LOCK, 0); break;"),
        ("SettingsRegistry", "PERMISSIONS(PRIVACY, TOOL,")],
    "工作台/待审批草稿": [
        ("MercurygramSettingsActivity", "case DRAFTS: return NativeMenu.enabled(getParentActivity(), SettingsRegistry.REVIEW) ? action() : null;",
         "case DRAFTS: openSection(getParentActivity(), NativeMenu.Target.REVIEW);"),
        ("SettingsRegistry", 'REVIEW(MESSAGES, MODULE, "draftReview", true', "DRAFTS(MESSAGES, TOOL,"),
        ("Board", "case REVIEW: navigate(TODO, 0); break;")],
    "增强功能/确认前往通知页": [
        ("IllgramMenuActivity", 'setPositiveButton(UiText.pick("打开应用内通知设置"', "if (dialog != this || !active() || !focused) return;",
         "CommandDestinations.page(CommandRoute.NOTIFICATIONS, slot)", "if (!allowed || !sameOwner(context)) return;", "presentFragment(next)")],
    "增强功能/按宿主显示推送默认值": [
        ("BackgroundStatus", 'if (!FluxHost.HAS_UNIFIED_PUSH) return UiText.pick("不适用", "Not applicable");',
         'if (!prefs.contains("mg_disableUnifiedPush")) return UiText.pick("关（默认）", "Off (default)");')],
    "工作台/仅点击加载资料": [
        ("Board", "canToggleTodo(c) && desk.enabled(c);", 'opts.add(UiText.pick("加载此人资料"', "i == detailsIndex",
         "!canLoadDetails(c)", "hasWindowFocus()", "host.loadDetails(c);")],
    "工作台/新近导入": [
        ("LocalArchive", 'thread.truncated ? UiText.pick("本聊天已截断'),
        ("Board", "isPartial(c)", 'flag.isEmpty() ? UiText.pick("已截断"'),
        ("ExportReader", "while (recent.size() > MAX_CHATS || reservedChars > MAX_CHARS)", "largest.dropOldest()")],
    "工作台/草稿存储切换": [
        ("Board", 'setPositiveButton(UiText.pick("保留原件并启用新库"', "if (request.confirm())", 'setTitle(UiText.pick("确认删除旧草稿？"',
         'setPositiveButton(UiText.pick("确认删除"', "onRecovery(confirm, DialogInterface.BUTTON_POSITIVE, valid,",
         "deleteDrafts(c, request, form != null, false)")],
    "工作台/再次确认": [
        ("Board", 'setTitle(UiText.pick("填入 Telegram 输入框？"', 'setNegativeButton(UiText.pick("暂不填入"',
         'setPositiveButton(UiText.pick("填入编辑器"', "if (dd == modal && modal.isShowing()) handoff(draft);"),
        ("Board", "host.existingDraft(draft.target)", "desk.handoff(draft, host::open)")],
    "指令/独立入口": [
        ("IllgramMenuActivity", "area == NativeMenu.Area.AI && CommandPanel.isolatedAvailable(context)",
         "source instanceof DialogsActivity ? (DialogsActivity) source : null;", "if (!isolated || !NativeMenu.consoleEnabled(context)) return;",
         "from.getCurrentAccount() != getCurrentAccount()", "!FluxHost.account(getCurrentAccount())", "new IllgramCommandActivity(from)"),
        ("NativeMenu", "if (target == Target.COMMAND && !isolated) continue;", "target.displayLabel()", "!settings.getBoolean(CONSOLE, false)"),
        ("CommandPanel", "IsolatedEndpoint.sample(UiText.exampleSource(value(command), IsolatedEndpoint.examples()))"),
        ("UiText", "if (exampleLabel(source).equals(label)) return source; return label;")],
}


def sources(java, code):
    result = {}
    for name in sorted({edge[0] for edges in CASES.values() for edge in edges}):
        if name == "MercurygramSettingsActivity":
            package = "it/belloworld/mercurygram/ui"
        elif name in {"DialogsActivity", "SettingsActivity", "IllgramMenuActivity", "FluxgramActivity", "BackgroundStatus"}:
            package = "org/telegram/ui"
        else:
            package = "org/fluxgram/ui" + ("/command" if name == "CommandPanel" else "")
        path = Path(package, name + ".java")
        data = (java / path).read_bytes()
        if package.startswith("org/fluxgram") and data != (ROOT / "android/src" / path).read_bytes():
            raise ValueError(f"宿主副本不符 {name}")
        result[name] = code(data.decode("utf-8"))
    return result


def check_edges(src, edges):
    for key, *parts in edges:
        offset = 0
        for part in parts:
            index = src[key].find(part, offset)
            if index < 0:
                return f"{key} 缺少或错序 {part}"
            offset = index + len(part)
    return ""


def diagnose(src):
    errors = []
    for key, part, count in (
        ("DialogsActivity", "IllgramMenuActivity.prepend(", 0),
        ("SettingsActivity", "SettingCell.Factory.of(100,", 1),
        ("IllgramMenuActivity", "new FluxgramActivity(", 1),
        ("IllgramMenuActivity", "new IllgramCommandActivity(", 1),
        ("IllgramMenuActivity", "openWorkspace(target);", 2),
        ("Board", "host.loadDetails(c);", 1),
    ):
        if src[key].count(part) != count:
            errors.append(f"{key} {part} 调用数量应为 {count}")
    common = check_edges(src, [
        ("UiText", "return locale() == Locale.ENGLISH ? en : zh;"),
        ("NativeMenu", "String displayLabel() { return UiText.pick(label, english); }"),
        ("MercurygramSettingsActivity", "this::fillItems, this::onClick", "!sameOwner(getParentActivity())",
         "if (read(entry) == null) return;", "case INBOX: case SEARCH: case REPORT: case TODO: case ARCHIVE: case ACCOUNTS:",
         "case PERMISSIONS: case BACKGROUND:", "openSection(getParentActivity(), NativeMenu.Target.valueOf(entry.name()));"),
    ])
    if common:
        errors.append(common)
    for name, edges in CASES.items():
        failure = check_edges(src, edges)
        if failure:
            errors.append(f"{name} {failure}")
            continue
        key, *parts = edges[0]
        broken = src.copy()
        broken[key] = src[key].replace(parts[-1], "/* 断路 */")
        if not check_edges(broken, edges):
            errors.append(f"{name} 未发现断路")
            continue
        print(f"{name} 静态片段齐全，已识别内存负例 {key} 删除 {parts[-1]}")
    return errors


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--host", type=Path, required=True, help="已叠加同一版补丁的宿主")
    parser.add_argument("--checker", type=Path, required=True, help="25a 原版 check_routes.py")
    args = parser.parse_args()
    if hashlib.sha256(args.checker.read_bytes()).hexdigest() != CHECKER_SHA:
        raise ValueError("检查器摘要不符，请使用 25a 历史回归指定的副本")
    result = subprocess.run([sys.executable, "-IB", args.checker, "--source", ROOT, "--host", args.host],
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, encoding="utf-8")
    print(result.stdout, end="")
    print(f"原版退出码 {result.returncode}。以下静态诊断单独计数。")
    names = [line.split(" 缺少 ")[0] for line in result.stdout.splitlines() if " 缺少 " in line]
    if names != list(CASES):
        print("原版差异清单与 p1 不一致，需重新逐条复核。")
    # 只复用固定脚本的 Java 去注释和空白整理函数，不改写源文件或历史断言。
    src = sources(args.host / "TMessagesProj/src/main/java", runpy.run_path(str(args.checker))["code"])
    errors = diagnose(src)
    for error in errors:
        print("诊断失败", error)
    print(f"p1 静态诊断共 {len(CASES)} 组，异常 {len(errors)}。未启动应用。")
    return result.returncode or int(bool(errors))


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, ValueError) as exc:
        sys.exit(f"请核对检查器、源码与宿主版本（{exc}）")
