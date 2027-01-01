# SPDX-License-Identifier: GPL-2.0-or-later
"""用合成宿主复现页面转场取消、账号变化和视图重建。"""
import subprocess
import tempfile
import unittest
from pathlib import Path

from mercury_sources import SCRIPTS, jdk_bin


class SectionLifecycleTest(unittest.TestCase):
    def test_pause_recreate_and_duplicate_callbacks(self):
        source = (SCRIPTS.parent / "integration/src/org/telegram/ui/FluxgramActivity.java").read_text()
        board = (SCRIPTS.parent / "android/src/org/fluxgram/ui/Board.java").read_text()

        def part(start, end):
            first = source.index(start)
            return source[first:source.index(end, first)]

        fields = part("  private Board board;", "  @Override public boolean hideListPreviews")
        create = part("    actionBar.setActionBarMenuOnItemClick(", "    return fragmentView = board;")
        create = create.split("        });", 1)[1].replace("    approvals = new ApprovalStorage(context);", "")
        create = create.replace(part("    desk =\n", ";"), "    desk = new Desk()")
        section = board[board.index("  public NativeMenu.Target currentSection()"):board.index("  public void restoreSection(")]
        check = board[board.index("    if (owner != 0 && !accounts.containsKey(owner))"):
                      board.index("    if (search != null && (searchGeneration")]
        resume = part("  public void onResume()", "  @Override\n  public void onPause()")
        pause = part("  public void onPause()", "    clearDetailsWait();") + "  }"
        code = (PROBE.replace("@FIELDS@", fields).replace("@CREATE@", create)
                .replace("@SECTION@", section).replace("@CHECK@", check)
                .replace("@RESUME@", resume).replace("@PAUSE@", pause))
        with tempfile.TemporaryDirectory() as tmp:
            probe = Path(tmp) / "FluxgramActivity.java"
            probe.write_text(code, encoding="utf-8")
            subprocess.run([jdk_bin() / "javac", "--release", "17", "-proc:none", str(probe)],
                           check=True, timeout=20)
            result = subprocess.run([jdk_bin() / "java", "-ea", "-cp", tmp, "FluxgramActivity"],
                                    capture_output=True, text=True, timeout=20)
            self.assertEqual(result.returncode, 0, result.stderr)


PROBE = """
class Parent {
  void onResume() {}
  void onPause() {}
}
class FluxgramActivity extends Parent {
  static class NativeMenu {
    enum Target { INBOX, ARCHIVE, PERMISSIONS, ACCOUNTS, SEARCH, REPORT, TODO, REVIEW }
    static boolean hidePreviews(Object context) { return false; }
  }
  static class Theme { static boolean isCurrentThemeDark() { return false; } }
  static class UserConfig { static int selectedAccount; }
  static class Desk {
    int releases;
    void release() { releases++; }
  }
  static class Board {
    Board(Object context, Object desk, FluxgramActivity host, boolean dark) {}
    Object getContext() { return this; }
    int opened, restored;
    NativeMenu.Target shown;
    long owner;
    final Board sections = this;
    NativeMenu.Target current() { return shown; }
    boolean waiting() { return shown == null; }
    void discardSearch() {}
    void changed(java.util.Map<Long, String> accounts) { @CHECK@ }
    @SECTION@
    void openSection(NativeMenu.Target target) { shown = target; opened++; }
    void restoreSection(NativeMenu.Target target) { shown = target; restored++; }
  }
  @FIELDS@
  final Object context = new Object();
  Desk desk;
  boolean resumed, moving;
  Runnable saved;
  int getCurrentAccount() { return 0; }
  FluxgramActivity getParentLayout() { return this; }
  boolean isTransitionAnimationInProgress() { return moving; }
  void whenFullyVisible(Runnable show) { saved = show; }
  void refresh() { board.changed(java.util.Map.of(7L, "正式", -7L, "测试")); }
  void showPendingArchive() {}
  void create() { @CREATE@ }
  @RESUME@
  @PAUSE@
  public static void main(String[] args) {
    for (NativeMenu.Target target : new NativeMenu.Target[]{NativeMenu.Target.ACCOUNTS,
        NativeMenu.Target.PERMISSIONS, NativeMenu.Target.REVIEW, NativeMenu.Target.SEARCH}) {
      for (long owner : new long[]{7, -7, 0, 9}) {
        FluxgramActivity page = new FluxgramActivity(target);
        page.create();
        page.onResume();
        page.board.owner = owner;
        page.onPause();
        Desk first = page.desk;
        page.create();
        Desk second = page.desk;
        page.moving = true;
        page.onResume();
        Runnable stale = page.saved;
        page.onPause();
        page.create();
        page.moving = false;
        page.onResume();
        stale.run();
        assert page.board.owner == (owner == 9 ? 0 : owner)
            : target + " 重建前后筛选 " + owner + " -> " + page.board.owner
                + "，两次释放计数 " + first.releases + "、" + second.releases;
        assert page.board.shown == target && page.board.restored == 1 && page.board.opened == 0;
        assert first.releases == 1 && second.releases == 1 && page.desk.releases == 0
            : "每个被替换的工作台都应且仅应释放一次";
      }
    }
    for (NativeMenu.Target target : new NativeMenu.Target[]{
        NativeMenu.Target.ARCHIVE, NativeMenu.Target.PERMISSIONS, NativeMenu.Target.ACCOUNTS}) {
      FluxgramActivity page = new FluxgramActivity(target);
      page.create();
      page.moving = true;
      page.onResume();
      Runnable stale = page.saved;
      page.onPause();
      stale.run();
      assert page.board.opened == 0;
      page.onResume();
      UserConfig.selectedAccount = 1;
      page.saved.run();
      assert page.board.opened == 0;
      UserConfig.selectedAccount = 0;
      page.onPause();
      page.onResume();
      stale.run();
      assert page.board.opened == 0 : "旧转场不能触发新一轮的打开动作";
      page.saved.run();
      page.saved.run();
      assert page.board.opened == 1 && page.board.shown == target : "转场取消后仍应打开一次";
      page.onPause();
      page.moving = false;
      page.onResume();
      assert page.board.opened == 1 && page.board.restored == 0;
      page.onPause();
      page.create();
      page.onResume();
      assert page.board.shown == target && page.board.restored == 1 && page.board.opened == 0
          : "重建仅恢复页面，不能重复调起文件选择器";
      page.board.openSection(NativeMenu.Target.REVIEW);
      page.onPause();
      page.create();
      page.onResume();
      assert page.board.shown == NativeMenu.Target.REVIEW : "已跳到待审批草稿，应恢复当前页面";
    }
  }
}
"""
