# SPDX-License-Identifier: GPL-2.0-or-later
"""QA4 独立行为回归。25a 原检查仍由 qa_routes.py 运行，结果互不抵消。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import LAYERS, jdk_bin, patched_sources
from test_settings_hub import HOME, HUB, JAVA


HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
UI = ROOT / "android/src/org/fluxgram/ui"
HOST = ROOT / "integration/src/org/telegram/ui"
DIALOGS = HOME.replace("SettingsActivity", "DialogsActivity")

# B2 主设置替代旧双入口及普通版命令页。B3 收件箱只作搜索内部目标。
CASES = {
    "01": "community_archive_and_normal", "02": "one_settings_entry",
    "03": "b2_no_duplicate_legacy_menu", "04": "owner_and_pending_destination",
    "05": "preview_switch", "06": "b3_filters_replace_inbox",
    "07": "search", "08": "today_and_legacy_report", "09": "todo_account",
    "10": "local_export", "11": "account_filter", "12": "permissions",
    "13": "draft_review", "14": "confirm_notifications",
    "15": "unified_push_defaults", "20": "b2_commands_isolated_only",
    "21": "settings_home_section_pages_and_search",
    "22": "recall_notice_only_on_settings_home",
    "23": "quiet_read_confirmation_and_account_change",
}


def part(source, start, end):
    pos = source.index(start)
    return source[pos:source.index(end, pos + len(start))]


def fixture():
    """复用正式补丁链，裁掉无关 switch 分支和 Android 绘制代码。"""
    settings, hub, dialogs = patched_sources(HOME, HUB, DIALOGS)
    # 固定提交没有这个新增类，只在独立目录重放负责它的补丁。
    path = JAVA + "org/telegram/messenger/QuietRead.java"
    with tempfile.TemporaryDirectory(prefix="qa-quiet-") as tmp:
        subprocess.run(["git", "apply", "--no-index", "--whitespace=error-all", "--include=" + path,
                        LAYERS["LAYERS"] / "quiet-read.patch"], cwd=tmp, check=True, timeout=20)
        quiet = (Path(tmp) / path).read_text(encoding="utf-8")
        feature = JAVA + "org/telegram/ui/IllgramFeatureSettings.java"
        layers = [LAYERS["LAYERS"] / (name + ".patch") for name in LAYERS["BASE"] + LAYERS["CORE"]]
        subprocess.run(["git", "apply", "--no-index", "--whitespace=error-all", "--include=" + feature,
                        *layers], cwd=tmp, check=True, timeout=20)
        choices = (Path(tmp) / feature).read_text(encoding="utf-8")
    menu = (HOST / "IllgramMenuActivity.java").read_text(encoding="utf-8")
    background = (HOST / "BackgroundStatus.java").read_text(encoding="utf-8")
    activity = (HOST / "FluxgramActivity.java").read_text(encoding="utf-8")
    native = (UI / "NativeMenu.java").read_text(encoding="utf-8")
    board = (UI / "Board.java").read_text(encoding="utf-8")
    registry = (UI / "SettingsRegistry.java").read_text(encoding="utf-8")
    read = part(hub, "private SettingsHub.State read(", "private CharSequence pushValue(")
    click = part(hub, "private void onClick(UItem", "case HIDDEN_ACCOUNTS:")
    if settings.count("SettingCell.Factory.of(100,") != 1 or "IllgramMenuActivity.prepend(" in dialogs:
        raise AssertionError("QA4-02/03 统一入口重复或丢失")
    if "case COMMAND:" in hub or "NativeMenu.Target.COMMAND" in hub:
        raise AssertionError("QA4-20 普通宿主不应接入隔离命令")
    # 只给普通列表的主题动作换空回调，归档和社区分支原样执行。
    normal = part(dialogs, "void showItemOptions()", "if (switchingTheme) {")
    substitutions = {
        "doubleLabel": part(choices, "private static String[] doubleTapChoices(", "public static void open("),
        "quiet": part(quiet, "public final class QuietRead", "    static void track(").replace(
            "public final class QuietRead", "final class QuietRead", 1) + "\n}",
        "quietSettings": part(hub, "private static String quietReadNotice(", "private String defaultFolderLabel(")
                         .replace("android.widget.Toast", "Toast"),
        "dialogs": normal + "}); }",
        "row": part(settings, "boolean zh = MercurygramSettingsActivity.chinese();",
                    "items.add(SettingCell.Factory.of(1,"),
        "select": part(settings, "case 100:", "case 11:").replace(
            "it.belloworld.mercurygram.ui.MercurygramSettingsActivity", "MercurygramSettingsActivity"),
        "language": part(hub, "public static boolean chinese()", "\n    }") + "}",
        "local": part(hub, "@Override protected boolean openLocalPage(", "\n    }").replace(
            "org.telegram.ui.IllgramTasks.", "IllgramTasks.") + "}",
        "read": part(read, "private SettingsHub.State read(", "case HIDDEN_ACCOUNTS:") + read[read.index("case INBOX:"):],
        "click": click + "}}",
        "pages": part(hub, "public MercurygramSettingsActivity(org.telegram.ui.ActionBar.BaseFragment source)",
                      "public static boolean chinese()").replace("org.telegram.ui.ActionBar.BaseFragment", "BaseFragment"),
        "layout": part(hub, "private boolean closeSearch(", "// 系统文件选择器").replace(
            "org.telegram.ui.RecallNotice.", "RecallNotice."),
        "aliases": part(settings, "public static String sectionTitle(", "public static UItem heading("),
        "native": part(native, "public enum Area", "public static Runnable watchConsole"),
        "menu": menu[menu.index("public class IllgramMenuActivity"):].replace(
            "public class IllgramMenuActivity", "class IllgramMenuActivity").replace(
            "org.telegram.messenger.R.drawable.ic_ab_back", "R.drawable.ic_ab_back"),
        "background": part(background, "final class BackgroundStatus", "private static String notifications(")
                      + background[background.index("private static String setting("):],
        "resume": part(activity, "public void onResume()", "\n  }") + "}",
        "restore": part(board, "public void restoreSection(", "\n  }") + "}",
        "dispatch": part(board, "public void openSection(", "\n  }") + "}",
        "preview": part(board, "if (host.hideListPreviews())", "int n = c.unread;"),
        "owner": part(board, "boolean canToggleTodo(", "\n  }") + "}",
        "warning": part(board, "private final String SWITCH_FOR_TODO", ";") + ";",
        "toggle": part(board[board.index("} else if (i == 0) {", board.index("desk.changeLater(c,")):],
                       "if (!canToggleTodo(c))", "} else if (i == multiIndex)"),
    }
    if "B8_MENU(" in registry:
        substitutions["featureOwner"] = part(hub, "private boolean featureOwner()", "\n    }") + "}"
        substitutions["feature"] = '''
            click(B8_MENU, "长按消息菜单", "Message menu");
            eq(List.of(B8_MENU), page.features);
            eq(0, page.pages.size());
        '''
    else:
        substitutions.update(featureOwner="// 尚未登记插件", feature="// 尚未登记插件")
    code = (HERE / "qa_route_behavior/Routes.java.txt").read_text(encoding="utf-8")
    for key, source in substitutions.items():
        marker = "/*" + key + "*/"
        if code.count(marker) != 1 or not source.strip():
            raise AssertionError(key)
        code = code.replace(marker, source)
    return code


class RoutesBehavior(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        temp = tempfile.TemporaryDirectory(prefix="qa-routes-")
        cls.addClassCleanup(temp.cleanup)
        cls.root = Path(temp.name)
        probe = cls.root / "Routes.java"
        probe.write_text(fixture(), encoding="utf-8")
        # UiText 保留原系统语言分支，替换 Android 的两处依赖。
        resources = cls.root / "Resources.java"
        resources.write_text("""package android.content.res;
public class Resources {
    public static Resources getSystem() { return new Resources(); }
    public Resources getConfiguration() { return this; }
    public java.util.Locale locale = java.util.Locale.getDefault();
}""", encoding="utf-8")
        text = cls.root / "TextUtils.java"
        text.write_text("""package android.text;
public class TextUtils {
    public static String join(String separator, String[] values) { return String.join(separator, values); }
}""", encoding="utf-8")
        cls.jdk = jdk_bin()
        subprocess.run([cls.jdk / "javac", "--release", "17", "-encoding", "UTF-8", "-proc:none",
                        "-d", ".", "-sourcepath", ROOT / "core/src", probe, resources, text,
                        UI / "BoardSections.java", UI / "SettingsHub.java", UI / "SettingsRegistry.java",
                        UI / "UiText.java", UI / "HomeFilterTabs.java"], cwd=cls.root, check=True, timeout=45)

    def run_route(self, number):
        result = subprocess.run([self.jdk / "java", "-ea", "-cp", ".", "org.fluxgram.ui.Routes", number],
                                cwd=self.root, timeout=20, capture_output=True, text=True)
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertEqual(result.stdout.splitlines(), [number + " zh", number + " en"])


for number, label in CASES.items():
    setattr(RoutesBehavior, f"test_{number}_{label}", lambda self, n=number: self.run_route(n))
