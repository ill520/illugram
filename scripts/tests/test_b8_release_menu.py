# SPDX-License-Identifier: GPL-2.0-or-later
"""正式层菜单不露出复读，原 10 项的顺序和隐藏位仍可往返。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from b8_sources import PACKAGE, compile_run
from mercury_sources import LAYERS
from test_b8_menu import HOST, release_menu_sources


class ReleaseMenuTest(unittest.TestCase):
    def test_release_order_and_editor(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = PACKAGE + "IllgramMenuOptions.java"
            for layer in LAYERS["CORE"]:
                patch = LAYERS["LAYERS"] / (layer + ".patch")
                if ("diff --git a/" + path + " ") in patch.read_text():
                    subprocess.run(["git", "apply", "--whitespace=error-all", "--include=" + path, patch],
                                   cwd=tmp, check=True)
            menu = (Path(tmp) / path).read_text()
            compile_run(tmp, {
                **release_menu_sources(menu),
                "ChatActivity.java": HOST[:HOST.index("class TLRPC")] + PROBE,
            }, "ChatActivity")


PROBE = """
class ChatActivity extends BaseFragment {
    static final int OPTION_REPLY=1, OPTION_COPY=2, OPTION_FORWARD=3,
            OPTION_EDIT=4, OPTION_TRANSLATE=5, OPTION_DELETE=6;
    TextView field(int i, int j) { return ((LinearLayout)dialog.list.rows.get(i)).rows.get(j); }

    static void combinedActions() {
        final int details = IllgramMenuOptions.DETAILS, history = 201;
        for (int order : new int[]{0, 593, 1775932, 3628799}) {
            for (int hidden : new int[]{0, 8, 16, 32, 64, 1023}) {
                for (int mask = 0; mask < 4; mask++) {
                    IllgramFeatures.order = order;
                    IllgramFeatures.hidden = hidden;
                    ArrayList<Integer> ids = new ArrayList<>(List.of(1, 2, 99, 708822, 708823, 20741));
                    if ((mask & 1) != 0) ids.add(details);
                    if ((mask & 2) != 0) ids.add(history);
                    ids.add(777);
                    ArrayList<Integer> icons = new ArrayList<>();
                    ArrayList<CharSequence> labels = new ArrayList<>();
                    for (Integer id : ids) { icons.add(id + 100); labels.add("action-" + id); }
                    IllgramMenuOptions.arrange(icons, labels, ids);
                    List<Integer> before = new ArrayList<>(ids);
                    boolean both = before.contains(details) && before.contains(history);
                    IllgramMenuOptions.groupInfo(icons, labels, ids, history, "消息信息");
                    assert !ids.contains(708822);
                    assert ids.contains(IllgramMenuOptions.INFO) == both;
                    assert ids.size() == before.size() - (both ? 1 : 0);
                    assert ids.size() == labels.size() && ids.size() == icons.size();
                    if (both) {
                        before.set(before.indexOf(details), IllgramMenuOptions.INFO);
                        before.remove(Integer.valueOf(history));
                    }
                    assert before.equals(ids) : "原生项顺序改变或单项被合并";
                    for (int i = 0; i < ids.size(); ++i) {
                        int id = ids.get(i);
                        boolean merged = id == IllgramMenuOptions.INFO;
                        assert icons.get(i) == (merged ? details : id) + 100;
                        assert labels.get(i).equals(merged ? "消息信息" : "action-" + id);
                    }
                    assert IllgramFeatures.hidden == hidden && IllgramFeatures.order == order;
                }
            }
        }
    }

    public static void main(String[] args) {
        combinedActions();
        ChatActivity owner = new ChatActivity();
        for (int order : new int[]{0, 1, 593, 1775932, 3628799}) {
            for (int hidden : new int[]{0, 8, 32, 1023}) {
                IllgramFeatures.order=order;
                IllgramFeatures.hidden=hidden;
                ArrayList<Integer> ids = new ArrayList<>(List.of(708822, 708823, 20741, 99));
                ArrayList<Integer> icons = new ArrayList<>(ids);
                ArrayList<CharSequence> names = new ArrayList<>(List.of("Repeat", "Forward", "Task", "Other"));
                IllgramMenuOptions.arrange(icons, names, ids);
                assert !ids.contains(708822) && !names.contains("Repeat") : "repeat entry visible";
                assert ids.equals(icons) && ids.contains(99) && names.size()==ids.size();
                assert ids.contains(708823)==((hidden & 16)==0);
                assert ids.contains(20741)==((hidden & 32)==0);
                for (boolean zh : new boolean[]{true,false}) {
                    IllgramMenuOptions.show(owner, zh);
                    assert owner.dialog.title.equals(org.fluxgram.ui.SettingsRegistry.B8_MENU.title(zh));
                    assert owner.dialog.list.rows.size()==9;
                    for (int i=0; i<9; i++) {
                        String text=owner.field(i,0).text;
                        assert !text.equals("复读") && !text.equals("Repeat");
                    }
                    String before=owner.field(2,0).text;
                    owner.field(2,2).click();
                    assert before.equals(owner.field(3,0).text);
                    owner.field(3,1).click();
                    owner.dialog.save.click(null,0);
                    assert IllgramFeatures.order==order && IllgramFeatures.hidden==hidden;
                }
            }
        }
    }
}
"""
