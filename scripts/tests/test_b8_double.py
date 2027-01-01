# SPDX-License-Identifier: GPL-2.0-or-later
"""编译实际双击入口与处理器，以合成消息替代 Android 界面和网络。"""
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

from b8_sources import added_java
from mercury_sources import LAYERS, jdk_bin, patched_sources


CHAT = "TMessagesProj/src/main/java/org/telegram/ui/ChatActivity.java"


def run(root, *args):
    process = subprocess.run(args, cwd=root, capture_output=True, text=True, timeout=30)
    if process.returncode:
        raise AssertionError(process.stdout + process.stderr)


class DoubleTapTest(unittest.TestCase):
    def test_dispatch(self):
        with tempfile.TemporaryDirectory(prefix="double-tap-") as tmp:
            root = Path(tmp)
            java = root / CHAT
            java.parent.mkdir(parents=True)
            java.write_text(patched_sources(CHAT)[0], encoding="utf-8")
            if "b8-double" not in LAYERS["CORE"]:
                run(root, "git", "apply", "--whitespace=error-all", LAYERS["LAYERS"] / "b8-double.patch")
            source = java.read_text(encoding="utf-8")
            start = source.index("public boolean hasDoubleTap(View view, int position)")
            has = source[start:source.index("String reactionStringSetting =", start)]
            start = source.index("public void onDoubleTap(View view, int position, float x, float y)", start)
            tap = source[start:source.index("MessageObject messageObject;", start)]
            start = source.index("private int illgramDoubleAction()")
            actions = source[start:source.index("private int getMessageType(", start)]
            ids = re.findall(r"public final static int OPTION_(?:COPY|EDIT|TRANSLATE|REPLY) = \d+;", source)
            self.assertEqual(len(ids), 4)
            # 同时执行轻点菜单的真实显隐逻辑，核对双击提示与菜单是否一致。
            menu = added_java(root, "menu", "IllgramMenuOptions")
            menu = menu[menu.index("public final class IllgramMenuOptions"):menu.index("public static void show(")]
            menu_ids = re.findall(r"public final static int OPTION_(?:FORWARD|DELETE) = \d+;", source)
            self.assertEqual(len(menu_ids), 2)
            # 只在原生回应分支起点插入观察计数器，其他分支保持实际代码。
            probe = (STUB + "\n".join(ids + menu_ids) + "\nstatic " + menu + "}\n"
                     + has + "return true; }\n" + tap
                     + "result = 100; }\n" + actions + CASES)
            (root / "Probe.java").write_text(probe, encoding="utf-8")
            jdk = jdk_bin()
            registry = Path(__file__).resolve().parents[2] / "android/src/org/fluxgram/ui/SettingsRegistry.java"
            (root / "UiText.java").write_text(UI_TEXT, encoding="utf-8")
            run(root, jdk / "javac", "-encoding", "UTF-8", "-d", ".", "Probe.java", "UiText.java", registry)
            run(root, jdk / "java", "-ea", "Probe")


STUB = """
import java.util.*;
class Probe {
    static class ChatActivity extends Probe {}
    static class IllgramFeatures {
        static boolean enabled, menu;
        static int selected, hidden;
        static boolean on(String k) {
            if (k.equals("menu")) return menu;
            assert k.equals("double"); return enabled;
        }
        static int value(String k, int f) {
            if (k.equals("menu_hidden") || k.equals("menu_order")) {
                assert menu && f == 0;
                return k.equals("menu_hidden") ? hidden : 3628799;
            }
            assert enabled && k.equals("double") && f == 0; return selected;
        }
    }
    static class View {}
    static class ChatMessageCell extends View {
        MessageObject m = new MessageObject();
        boolean widget;
        boolean isWidgetPress() { return widget; }
        MessageObject getPrimaryMessageObject() { return m; }
    }
    static class MessageObject {
        static class GroupedMessages { List<MessageObject> messages = new ArrayList<>(); }
        static final int TYPE_PAID_MEDIA = 9, TYPE_JOINED_CHANNEL = 10, TYPE_ARTICLE = 11;
        int type;
        boolean isDateObject, mgDeletedGhost, isMediaSpoilersRevealed, summarized, locked, ephemeral;
        MessageObject messageOwner = this;
        String originalLanguage = "de", entities, rich_message;
        int getId() { return 7; }
        boolean isEphemeral() { return ephemeral; }
        boolean isSending() { return false; } boolean isEditing() { return false; }
        boolean isSecret() { return false; } boolean isSecretMedia() { return false; }
        boolean isSponsored() { return false; } boolean isExpiredStory() { return false; }
        boolean isHiddenSensitive() { return false; } boolean isPoll() { return false; }
        boolean isVoiceTranscriptionOpen() { return false; }
        String text = "synthetic";
        String getMessageTextToTranslate(GroupedMessages g, int[] id) { return text; }
    }
    static class TLRPC { static class InputPeer {} }
    static class Utilities { interface CallbackReturn<T,R> { R call(T t); } }
    static class URLSpan {}
    static class LocaleController {
        static LocaleController getInstance() { return new LocaleController(); }
        Locale getCurrentLocale() { return Locale.ENGLISH; }
    }
    static class RestrictedLanguagesSelectActivity {
        static Set<String> restricted = Set.of("fr");
        static Set<String> getRestrictedLanguages() { return restricted; }
    }
    static class UserConfig { static int selectedAccount; }
    static class TranslateController { static final String UNKNOWN_LANGUAGE = "und"; }
    static class AndroidUtilities { static void runOnUIThread(Runnable task) { task.run(); } }
    static class LanguageDetector {
        interface StringCallback { void run(String lang); }
        interface ExceptionCallback { void run(Exception e); }
        static boolean supported = true, defer, fail;
        static String language = "de";
        static StringCallback pending;
        static boolean hasSupport() { return supported; }
        static void detectLanguage(String text, StringCallback success, ExceptionCallback error) {
            assert supported && text.equals("synthetic");
            if (defer) pending = success;
            else if (fail) error.run(new Exception());
            else success.run(language);
        }
    }
    static class TextUtils { static boolean isEmpty(CharSequence t) { return t == null || t.length() == 0; } }
    static class TranslateAlert2 {
        static String target = "zh";
        static String getToLanguage() { return target; }
        static void showAlert(Object activity, Probe p, int account, TLRPC.InputPeer peer, int id, Object... args) {
            assert id == 7 && peer != null && Arrays.asList(args).contains("synthetic");
            assert !p.secret && !p.selectedObject.locked;
            p.result = OPTION_TRANSLATE;
        }
    }
    static class BulletinFactory { static Probe of(Probe p) { return p; } }
    String warning;
    Probe createErrorBulletin(String text) { warning = text; return this; }
    void show() { warnings++; }
    void didPressMessageUrl(URLSpan url, boolean b, MessageObject m, ChatMessageCell c) {}
    int currentAccount, dialog_id, chatMode, result, warnings;
    static final int MODE_DEFAULT = 0;
    boolean secret, translating = true, denied, paused;
    boolean isPaused() { return paused; }
    boolean isFinishing() { return false; }
    Probe actionBar = this;
    Object scrimPopupWindow, editingMessageObject, chatActivityEnterView = this;
    MessageObject selectedObject, selectedObjectToEditCaption;
    MessageObject.GroupedMessages selectedObjectGroup, album;
    boolean isSecretChat() { return secret; } boolean isInScheduleMode() { return false; }
    boolean isQuickRepliesOrWelcomeMessagesMode() { return false; }
    boolean isInPreviewMode() { return false; } boolean isActionModeShowed() { return false; }
    Object getParentActivity() { return this; }
    Probe getMessagesController() { return this; } Probe getTranslateController() { return this; }
    boolean isContextTranslateEnabled() { return translating; }
    TLRPC.InputPeer getInputPeer(int id) { return new TLRPC.InputPeer(); }
    int getMessageType(MessageObject m) { return m.type; }
    MessageObject.GroupedMessages getValidGroupedMessage(MessageObject m) { return album; }
    boolean canSaveSelectedMessage(MessageObject m) { return !m.locked; }
    void fillMessageMenu(MessageObject m, ArrayList<Integer> icons, ArrayList<CharSequence> items, ArrayList<Integer> options) {
        assert selectedObject == m && selectedObjectGroup == album && selectedObjectToEditCaption == null;
        if (!denied) options.addAll(List.of(OPTION_REPLY, OPTION_COPY, OPTION_EDIT, OPTION_TRANSLATE));
    }
    void processSelectedOption(int option) { result = option; selectedObject = null; }
"""

CASES = """
    void check(ChatMessageCell c, int action, int expected, boolean detects) {
        result = -1;
        IllgramFeatures.selected = action;
        MessageObject old = selectedObject = new MessageObject();
        selectedObjectToEditCaption = old;
        assert hasDoubleTap(c, 1) == detects;
        onDoubleTap(c, 1, 1, 1);
        assert result == expected : action + " got " + result;
        assert selectedObject == old && selectedObjectToEditCaption == old && selectedObjectGroup == null;
    }
    void checkHint(ChatMessageCell c, boolean menu, int hidden, boolean visible) {
        IllgramFeatures.menu = menu;
        IllgramFeatures.hidden = hidden;
        ArrayList<Integer> options = new ArrayList<>(List.of(OPTION_COPY, OPTION_TRANSLATE));
        if (menu) IllgramMenuOptions.arrange(new ArrayList<>(List.of(1, 2)),
                new ArrayList<>(List.of("复制", "翻译")), options);
        assert options.contains(OPTION_TRANSLATE) == visible;
        int before = warnings;
        check(c, 4, -1, true);
        assert warnings == before + 1;
        if (visible) assert warning.equals("无法识别语言，轻点消息可手动翻译") : warning;
        else assert warning.equals("无法识别语言，请在「自定义消息菜单」中勾选「翻译」") : warning;
    }
    void exercise() {
        assert org.fluxgram.ui.SettingsRegistry.B8_MENU.matches("自定义长按菜单");
        assert org.fluxgram.ui.SettingsRegistry.B8_MENU.matches("Long-press actions");
        ChatMessageCell c = new ChatMessageCell();
        check(c, 3, 100, true);
        IllgramFeatures.enabled = true;
        int[] expected = {100, OPTION_REPLY, OPTION_COPY, OPTION_EDIT, OPTION_TRANSLATE, -1};
        for (int a = 0; a <= 5; a++) check(c, a, expected[a], a != 5);
        check(c, 90, 100, true);
        denied = true;
        for (int a = 1; a <= 4; a++) check(c, a, -1, true);
        assert warnings == 4;
        denied = false;
        int blocked = warnings;
        c.m.locked = true;
        check(c, 2, -1, true); check(c, 4, -1, true);
        assert warnings == blocked + 2 : "受保护的消息双击复制或翻译没有提示";
        c.m.locked = false;
        album = new MessageObject.GroupedMessages();
        MessageObject part = new MessageObject(); part.locked = true; album.messages.add(part);
        check(c, 2, -1, true); check(c, 4, -1, true); album = null;
        assert warnings == blocked + 4 : "组合消息受保护时没有提示";
        c.m.originalLanguage = TranslateAlert2.target = "en";
        check(c, 4, -1, true);
        assert warnings == blocked + 5 && warning.contains("目标语言") : "相同语言没有提示";
        c.m.originalLanguage = TranslateAlert2.target = "zh";
        check(c, 4, OPTION_TRANSLATE, true);
        c.m.originalLanguage = "de";
        c.m.text = "";
        check(c, 4, -1, true);
        assert warnings == blocked + 6 && warning.contains("文字") : "没有可译文字时没有提示";
        c.m.text = "synthetic";
        secret = true; check(c, 2, -1, false); secret = false;
        c.widget = true; check(c, 3, -1, false); c.widget = false;
        c.m.ephemeral = true; check(c, 2, -1, false); c.m.ephemeral = false;
        c.m.mgDeletedGhost = true; check(c, 1, -1, false); c.m.mgDeletedGhost = false;
        c.m.type = 9; check(c, 2, -1, false); c.m.type = 0;
        translating = false; check(c, 4, -1, true); translating = true;
        c.m.originalLanguage = "fr"; check(c, 4, -1, true);
        c.m.originalLanguage = null; check(c, 4, OPTION_TRANSLATE, true);
        LanguageDetector.language = "fr";
        check(c, 4, -1, true);
        c.m.originalLanguage = "und"; check(c, 4, -1, true);
        c.m.originalLanguage = null;
        LanguageDetector.language = "de";
        LanguageDetector.fail = true; check(c, 4, -1, true); LanguageDetector.fail = false;
        LanguageDetector.supported = false;
        int before = warnings; check(c, 4, -1, true); assert warnings == before + 1;
        checkHint(c, false, 1 << 8, true);
        checkHint(c, true, 1 << 7, true);
        checkHint(c, true, 1024 | (1 << 8), true);
        checkHint(c, true, 1 << 8, false);
        c.m.originalLanguage = "de"; check(c, 4, OPTION_TRANSLATE, true);
        c.m.originalLanguage = "fr"; check(c, 4, -1, true);
        c.m.originalLanguage = "und"; check(c, 4, -1, true);
        RestrictedLanguagesSelectActivity.restricted = Set.of(); check(c, 4, OPTION_TRANSLATE, true);
        IllgramFeatures.menu = false;
        RestrictedLanguagesSelectActivity.restricted = Set.of("fr");
        c.m.originalLanguage = null;
        LanguageDetector.supported = true; LanguageDetector.defer = true;
        check(c, 4, -1, true);
        UserConfig.selectedAccount = 1; LanguageDetector.pending.run("de"); assert result == -1;
        UserConfig.selectedAccount = 0;
        check(c, 4, -1, true); currentAccount = 1; LanguageDetector.pending.run("de"); assert result == -1;
        currentAccount = 0;
        check(c, 4, -1, true); paused = true; LanguageDetector.pending.run("de"); assert result == -1;
        paused = false;
        check(c, 4, -1, true); c.m.locked = true; LanguageDetector.pending.run("de"); assert result == -1;
        c.m.locked = false;
        check(c, 4, -1, true);
        c.m.text = "edited text";
        LanguageDetector.pending.run("de"); assert result == -1;
        c.m.text = "synthetic";
        check(c, 4, -1, true); LanguageDetector.pending.run("de"); assert result == OPTION_TRANSLATE;
        check(c, 4, -1, true); IllgramFeatures.enabled = false;
        LanguageDetector.pending.run("de"); assert result == -1;
        IllgramFeatures.enabled = false; check(c, 5, 100, true);
    }
    public static void main(String[] args) { new Probe().exercise(); }
}
"""

UI_TEXT = """
package org.fluxgram.ui;
public class UiText {
    public static java.util.Locale locale() { return java.util.Locale.CHINESE; }
    public static String pick(String zh, String en) { return zh; }
}
"""
