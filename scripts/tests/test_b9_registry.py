# SPDX-License-Identifier: GPL-2.0-or-later
"""对真实登记表做隔离反证，不改工作树，也不导入被检查的测试模块。"""
import importlib.util
from pathlib import Path
import shutil
import tempfile
import unittest


SPEC = importlib.util.spec_from_file_location(
    "registry_check", Path(__file__).resolve().parents[1] / "check_b8_registry.py")
registry = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(registry)

LAYERS = Path("scripts/mg_layers.py")
ROUTES = registry.PATCHES / "account-routes.patch"
CONFIG = "TMessagesProj/src/main/java/org/telegram/messenger/UserConfig.java"
OLD_CALL = '        return org.telegram.ui.IllgramFeatures.on("moreaccounts") ? MAX_ACCOUNT_COUNT : MAX_ACCOUNT_DEFAULT_COUNT;'


class RegistryTest(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory(prefix="b9-registry-")
        self.addCleanup(work.cleanup)
        self.root = Path(work.name)
        files = [registry.REGISTRY, registry.HUB, registry.OLD_TEST, LAYERS]
        for folder, pattern in ((registry.PATCHES, "*.patch"), (registry.TESTS, "test_b8_*.py")):
            files.extend(path.relative_to(registry.ROOT) for path in (registry.ROOT / folder).glob(pattern))
        for file in files:
            (self.root / file).parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(registry.ROOT / file, self.root / file)

    def reject(self, file, change, reason):
        path = self.root / file
        original = path.read_text(encoding="utf-8")
        altered = change(original)
        self.assertNotEqual(original, altered, file)
        path.write_text(altered, encoding="utf-8")
        try:
            with self.assertRaisesRegex(ValueError, reason):
                registry.check(self.root)
        finally:
            path.write_text(original, encoding="utf-8")

    def test_real_registry(self):
        count, switches, tests = registry.check(self.root)
        self.assertGreater(count, switches)
        self.assertGreaterEqual(switches, 10)
        self.assertIn(registry.TESTS / "test_b8_menu.py", tests)
        self.assertIn(registry.TESTS / "test_b8_backup.py", tests)

        self.assertEqual((91, 38, 24), (count, switches, len(tests)))
        for module in ("chat_modules", "locate", "media", "mediaview"):
            self.assertIn(registry.TESTS / f"test_b8_{module}.py", tests)

    def test_chat_switches_have_independent_owners(self):
        entries, _ = registry.catalog((self.root / registry.REGISTRY).read_text(encoding="utf-8"))
        for key, owner in (("swipeedit", "ChatActivity.java"), ("quicksaved", "DialogsActivity.java")):
            with self.subTest(key=key):
                self.assertEqual(("chat_modules", owner), entries.get(key))

    def test_chat_switches_require_production_calls(self):
        patch = registry.PATCHES / "chat-modules.patch"
        self.assertTrue((self.root / patch).is_file(), "缺少聊天增强补丁")
        for key in ("swipeedit", "quicksaved"):
            with self.subTest(key=key):
                self.reject(patch, lambda text: text.replace(f'IllgramFeatures.on("{key}")', 'false'),
                            f"{key} 未在 chat-modules 的生产代码")

    def test_retired_account_switch_requires_exact_ordered_removal(self):
        account = registry.PATCHES / "b8-accounts.patch"
        routes = registry.PATCHES / "account-routes.patch"
        error = "moreaccounts 未登记"
        self.reject(routes, lambda s: s.replace('on("moreaccounts")', 'on("other")'), error)
        self.reject(routes, lambda s: s.replace("/UserConfig.java", "/Other.java"), error)
        self.reject(account, lambda s: s.replace('on("moreaccounts")', 'on( "moreaccounts" )'), error)
        self.reject(routes, lambda s: s + '\n+++ b/TMessagesProj/src/main/java/org/telegram/ui/Other.java\n'
                    '+if (IllgramFeatures.on("moreaccounts")) return;\n', error)
        self.reject(LAYERS, lambda s: s.replace('"b8-accounts"', '"swap"').replace(
            '"account-routes"', '"b8-accounts"').replace('"swap"', '"account-routes"'), error)

    def test_media_switch_requires_its_host(self):
        for key in ("hiderecentfiles", "downloadpercent", "seekfive"):
            with self.subTest(key=key):
                self.reject(registry.PATCHES / "media-modules.patch",
                            lambda s: s.replace(f'IllgramFeatures.on("{key}")', "false"),
                            f"{key} 未在 media-modules")

    def test_removed_switch_requires_matching_later_deletion(self):
        earlier = registry.PATCHES / "b8-accounts.patch"
        later = registry.PATCHES / "account-routes.patch"
        # 换名后仍须通过，防止检查器按开关名放行。
        for file in (earlier, later):
            target = self.root / file
            target.write_text(target.read_text(encoding="utf-8").replace('"moreaccounts"', '"retired"'),
                              encoding="utf-8")
        registry.check(self.root)
        deleted = next(line for line in (self.root / later).read_text(encoding="utf-8").splitlines()
                       if line.startswith("-") and 'on("retired")' in line)
        for replacement in ("", deleted.replace("MAX_ACCOUNT_COUNT", "8"), deleted + "\n+" + deleted[1:]):
            with self.subTest(replacement=replacement):
                self.reject(later, lambda s: s.replace(deleted, replacement), "retired 未登记")
        self.reject(later, lambda s: s.replace("messenger/UserConfig.java", "other/UserConfig.java"),
                    "retired 未登记")
        for header in ("@@ -129,23 +134,23 @@", "@@ -128,3 +133,3 @@"):
            with self.subTest(header=header):
                self.reject(later, lambda s: s.replace("@@ -128,23 +133,23 @@", header), "retired 未登记")

    def test_earlier_or_unlisted_patch_cannot_remove_switch(self):
        deletion = self.root / registry.PATCHES / "account-routes.patch"
        for name in ("privacy.patch", "unlisted.patch"):
            with self.subTest(name=name):
                other = deletion.with_name(name)
                prior = other.read_bytes() if other.exists() else None
                deletion.rename(other)
                try:
                    with self.assertRaisesRegex(ValueError, "moreaccounts 未登记"):
                        registry.check(self.root)
                finally:
                    other.rename(deletion)
                    if prior is not None:
                        other.write_bytes(prior)

    def test_later_removal_is_not_a_key_exception(self):
        # 保持真实增删位置不动，改成另一个未登记键，防止给旧键单独放行。
        for file, sign in ((registry.PATCHES / "b8-accounts.patch", "+"), (ROUTES, "-")):
            path = self.root / file
            text = path.read_text(encoding="utf-8")
            self.assertIn(sign + OLD_CALL, text)
            path.write_text(text.replace('"moreaccounts"', '"retired"'), encoding="utf-8")
        self.assertEqual(registry.check(self.root), registry.check(registry.ROOT))

    def test_removal_requires_a_present_ordered_layer(self):
        def reverse_order(text):
            return text.replace('"b8-accounts"', '"swap"').replace(
                '"account-routes"', '"b8-accounts"').replace('"swap"', '"account-routes"')

        self.reject(LAYERS, lambda s: s.replace('"account-routes",', ''), "moreaccounts 未登记")
        self.reject(LAYERS, reverse_order, "moreaccounts 未登记")
        (self.root / ROUTES).rename((self.root / ROUTES).with_suffix(".absent"))
        with self.assertRaisesRegex(ValueError, "moreaccounts 未登记"):
            registry.check(self.root)

    def test_unrelated_deletion_cannot_hide_a_live_call(self):
        for old, new in (
            (CONFIG, CONFIG.replace("/messenger/", "/other/")),
            ("@@ -128,23 +133,23 @@", "@@ -129,23 +134,23 @@"),
            ("public static int getMaxAccountCount() {", "public static int unrelated() {"),
            ("-" + OLD_CALL, "-" + OLD_CALL.replace("MAX_ACCOUNT_DEFAULT_COUNT", "8")),
        ):
            with self.subTest(old=old):
                self.reject(ROUTES, lambda s: s.replace(old, new), "moreaccounts 未登记")

    def test_reintroduced_call_in_same_or_different_file(self):
        # 在已删除旧调用之后的正式层重新加入原行。同名异路径也要单独检查。
        later = registry.PATCHES / "device-privacy.patch"
        for path in (CONFIG, CONFIG.replace("/messenger/", "/other/")):
            with self.subTest(path=path):
                change = f"""diff --git a/{path} b/{path}
--- a/{path}
+++ b/{path}
@@ -135,3 +135,3 @@
     public static int getMaxAccountCount() {{
-        return Integer.MAX_VALUE;
+{OLD_CALL}
     }}
"""
                self.reject(later, lambda s: s + change, "moreaccounts 未登记")
        direct = self.root / "integration/src/org/telegram/messenger/UserConfig.java"
        direct.parent.mkdir(parents=True)
        direct.write_text("class UserConfig {}", encoding="utf-8")
        self.reject(direct, lambda _: 'class UserConfig { boolean old = IllgramFeatures.on("moreaccounts"); }',
                    "moreaccounts 未登记")

    def test_duplicate_across_old_and_new(self):
        from b8_sources import compile_run
        compile_run(self.root, {
            "SettingsRegistry.java": (self.root / registry.REGISTRY).read_text(encoding="utf-8"),
            "FormerMenu.java": """
                import org.fluxgram.ui.SettingsRegistry;
                public class FormerMenu {
                    public static void main(String[] args) {
                        assert SettingsRegistry.B8_MENU.matches("自定义长按菜单");
                        assert SettingsRegistry.B8_MENU.matches("Long-press actions");
                    }
                }
            """,
        }, "FormerMenu")
        for old, new in (("自定义消息菜单", "自选翻译引擎"), ("Customize message menu", "pick a translator"),
                         ("hideChatKeyboard", "on.menu")):
            with self.subTest(old=old):
                self.reject(registry.REGISTRY, lambda s: s.replace(old, new, 1), "重复")

    def test_missing_chinese(self):
        for label in ("自定义双击动作", "双击消息可回复、复制、编辑或翻译，也可关闭", "逐个授权聊天", "查看本机聊天列表"):
            with self.subTest(label=label):
                self.reject(registry.REGISTRY, lambda s: s.replace(label, "No translation", 1), "缺中文")

    def test_unregistered_production_toggle(self):
        self.reject(registry.REGISTRY, lambda s: "\n".join(
            line for line in s.splitlines() if not line.lstrip().startswith("B8_MENU(")), "menu 未登记")
        self.reject(registry.PATCHES / "b8-double.patch",
                    lambda s: s + '\n+        if (IllgramFeatures.on("missing")) return;\n',
                    "missing 未登记")

    def test_toggles_outside_b8_and_indirect_keys(self):
        # 以后追加的非 B8 补丁也不能绕过登记。
        source = self.root / registry.PATCHES / "extra.patch"
        source.write_text("+++ b/TMessagesProj/src/main/java/org/telegram/ui/Extra.java\n", encoding="utf-8")
        for key in ('"orphan"', 'KEY', '"orp" + "han"'):
            with self.subTest(key=key):
                self.reject(source, lambda text: text + f'+if (IllgramFeatures.on({key})) return;\n',
                            "未登记|字面量")
        direct = self.root / "integration/src/org/telegram/ui/Extra.java"
        direct.parent.mkdir(parents=True)
        direct.write_text("class Extra {}", encoding="utf-8")
        self.reject(direct, lambda _: 'class Extra { boolean enabled = IllgramFeatures.on("extra"); }',
                    "extra 未登记")

    def test_preference_storage_must_match_registry(self):
        base = registry.PATCHES / "b8-base.patch"
        for bad in ('"other." + key, false', '"on." + key, true', '"on." + key, false'):
            with self.subTest(bad=bad):
                self.reject(base, lambda src: src.replace('"on." + key, SettingsRegistry.featureDefault(key)', bad), "存储键或默认值")

    def test_different_settings_actions_cannot_silently_fall_back_to_boolean(self):
        self.reject(registry.PATCHES / "b8-settings.patch",
                    lambda src: src.replace("case B8_DOUBLE:\n+", "case B8_UNKNOWN:\n+"),
                    "B8_UNKNOWN 未登记|B8_DOUBLE 缺少")
        self.reject(registry.PATCHES / "b8-settings.patch",
                    lambda src: src.replace("+            case B8_DOUBLE:\n", ""),
                    "B8_DOUBLE 缺少")

    def test_comments_deleted_lines_and_preview_are_not_production(self):
        def disconnect(text):
            return text.replace('IllgramFeatures.on("density")', 'false') + """
-return IllgramFeatures.on("density");
+// return IllgramFeatures.on("density");
+/* IllgramFeatures.on("density") */
+String sample = "IllgramFeatures.on(\\"density\\")";
+++ b/TMessagesProj/src/main/java/org/telegram/ui/SettingsActivity.java
+if (IllgramFeatures.on("density")) preview();
"""
        self.reject(registry.PATCHES / "b8-appearance.patch", disconnect, "density 未在.*生产代码")

    def test_old_and_new_tests_must_be_runnable(self):
        self.reject(registry.OLD_TEST, lambda s: s.replace("@Test", "// @Test"), "逐项测试")
        for body in ("", "def test_broken(", "class Empty:\n    def test_fake(self): pass",
                     "class Empty(unittest.TestCase):\n    def test_fake(self): pass",
                     "class Empty(unittest.TestCase):\n    def test_fake(self): self.assertTrue(True)",
                     "class Empty(unittest.TestCase):\n    @unittest.skip('no')\n"
                     "    def test_fake(self): self.assertTrue(False)"):
            with self.subTest(body=body):
                self.reject(registry.TESTS / "test_b8_menu.py",
                            lambda _: "import unittest\nLAYER='b8-menu'\n" + body, "缺少可运行测试")
        unrelated = (self.root / registry.TESTS / "test_b8_input.py").read_text(encoding="utf-8")
        self.reject(registry.TESTS / "test_b8_menu.py", lambda _: unrelated, "缺少可运行测试")

    def test_settings_and_ownership(self):
        self.reject(registry.HUB, lambda s: s.replace("item.matches(query)", "false"), "共用登记表")
        self.reject(registry.PATCHES / "b8-settings.patch",
                    lambda s: s.replace("IllgramFeatureSettings.open(", "openRemoved("), "点击接线")
        self.reject(registry.REGISTRY, lambda s: s.replace('"ChatActivity.java", "menu"',
                    '"Other.java", "menu"'), "找不到负责文件")
        self.reject(registry.REGISTRY, lambda s: s.replace('"on." + feature, featureDefault(feature)',
                    '"on." + feature, true'), "默认关闭")
        self.reject(registry.REGISTRY, lambda s: s.replace('"recent".equals(feature)',
                    '"voice".equals(feature)'), "默认关闭")
