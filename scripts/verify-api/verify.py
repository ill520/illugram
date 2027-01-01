#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""Type-check the installed Fluxgram overlay using reduced Telegram API signatures."""
import argparse
import hashlib
import os
import re
import shutil
import subprocess
import tempfile
from functools import lru_cache
from pathlib import Path
from urllib.request import urlopen

PIN = "4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7"
COLLECTION = "androidx/collection/collection-jvm/1.4.2/collection-jvm-1.4.2.jar"
SHA = "984ce9bd780055eafb8a105aca3f514686bf7b1b6272ec7c645a98ce40fc7db4"
PROJECT = Path(__file__).resolve().parents[2]
IMPORTS = """import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.FrameLayout;
import androidx.collection.LongSparseArray;
import java.util.ArrayList;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.INavigationLayout;
import org.telegram.ui.Components.ChatActivityEnterView;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.support.LongSparseIntArray;
import org.telegram.tgnet.*;
"""
# These lists select declarations. Return types, parameters, visibility and field
# types are read from the checkout, so javac can report signature mismatches.
METHODS = {
    "messenger/UserConfig": "getInstance getCurrentUser getClientUserId isValidAccount isClientActivated",
    "messenger/UserObject": "getUserName isService isDeleted isReplyUser",
    "messenger/ChatObject": "isNotInChat canWriteToChat canSendPlain",
    "messenger/DialogObject": "getDialogTitle isUserDialog isChatDialog isEncryptedDialog",
    "messenger/MediaDataController": "getInstance getDraft getDraftVoice",
    "messenger/support/LongSparseIntArray": "indexOfKey",
    "messenger/MessagesController": "getInstance getUser getChat getUserFull getChatFull getAllDialogs "
                                    "getDialog isClearingDialog isPeerNoForwards isDialogMuted checkCanOpenChat",
    "messenger/MessageObject": "getId isSecret isUnread isOutOwner isHiddenSensitive hasMediaSpoilers",
    "tgnet/ConnectionsManager": "getInstance isTestBackend getConnectionState",
    "messenger/NotificationCenter": "getInstance updateObserver",
    "ui/ActionBar/ActionBar": "setBackButtonImage setBackButtonContentDescription setTitle setActionBarMenuOnItemClick",
    "ui/ActionBar/BaseFragment": "BaseFragment getCurrentAccount getParentLayout whenFullyVisible onFragmentDestroy createView "
                                 "onResume onPause onBackPressed canBeginSlide getParentActivity presentFragment "
                                 "finishFragment startActivityForResult onActivityResultFragment",
    "ui/ActionBar/Theme": "isCurrentThemeDark",
    "ui/ChatActivity": "ChatActivity getChatActivityEnterView",
    "ui/Components/ChatActivityEnterView": "setFieldText getFieldText getEditField isRichDraftActive "
        "isEditingMessage isRecordingAudioVideo hasAudioToSend setFieldFocused openKeyboard",
    "ui/LaunchActivity": "switchToAccount getActionBarLayout getRightActionBarLayout",
}
FIELDS = {
    "messenger/UserConfig": "selectedAccount MAX_ACCOUNT_COUNT",
    "messenger/NotificationCenter": "dialogsNeedReload updateInterfaces didReceiveNewMessages "
        "messagesDeleted historyCleared removeAllMessagesFromDialog replaceMessagesObjects "
        "notificationsSettingsUpdated userInfoDidLoad chatInfoDidLoad didUpdateConnectionState appDidLogout",
    "tgnet/ConnectionsManager": "ConnectionStateWaitingForNetwork ConnectionStateConnecting "
        "ConnectionStateConnectingToProxy ConnectionStateUpdating ConnectionStateConnected",
    "messenger/MessagesController": "dialogMessage blockePeers",
    "messenger/MessageObject": "messageText messageOwner replyMessageObject isRestrictedMessage currentAccount scheduled",
    "messenger/UserObject": "VERIFY OAUTH",
    "ui/ActionBar/BaseFragment": "fragmentView actionBar",
    "ui/LaunchActivity": "instance",
}
# Parameter lists disambiguate overloaded methods. Only direct class members
# qualify: BaseFragment also has a nested interface with boolean showDialog(Dialog).
COMMAND_METHODS = {
    "messenger/MessagesController": (
        r"isFrozen\(\)", r"loadFullUser\(final TLRPC\.User \w+, int \w+, boolean \w+\)"),
    "ui/ActionBar/AlertDialog": (
        r"setDismissDialogByButtons\(boolean \w+\)",
        r"setTitle\(CharSequence \w+\)",
        r"setNeutralButton\(CharSequence \w+, final OnButtonClickListener \w+\)",
        r"setMessage\(CharSequence \w+\)",
        r"setNegativeButton\(CharSequence \w+, final OnButtonClickListener \w+\)",
        r"setPositiveButton\(CharSequence \w+, final OnButtonClickListener \w+\)"),
    "ui/ActionBar/ActionBar": (r"isSearchFieldVisible\(\)",),
    "ui/ActionBar/BaseFragment": (
        r"onFragmentCreate\(\)", r"onBecomeFullyVisible\(\)",
        r"isPaused\(\)", r"isFinishing\(\)", r"getActionBar\(\)", r"getVisibleDialog\(\)",
        r"setVisibleDialog\(Dialog \w+\)", r"onDialogDismiss\(Dialog \w+\)",
        r"prepareFragmentToSlide\(boolean \w+, boolean \w+\)",
        r"showDialog\(Dialog \w+\)", r"finishFragment\(boolean \w+\)",
        r"presentFragment\(BaseFragment \w+, boolean \w+\)",
    ),
    "ui/LaunchActivity": (r"getLastFragmentIncludeMainTabs\(\)",),
    "ui/DialogsActivity": (
        r"isMainDialogList\(\)", r"isArchive\(\)", r"isCommunity\(\)",
        r"search\(String \w+, boolean \w+\)",
    ),
}
# 只有 Mercurygram 宿主安装防撤回说明卡和列表提示，官方宿主不提取这些接口。
MERCURY_METHODS = {
    "ui/ActionBar/BaseFragment": (
        r"isRemovingFromStack\(\)", r"hasSheets\(BaseFragment \w+\)", r"getFragmentView\(\)",
        r"getBulletinDelegate\(\)", r"getBulletinLayoutContainer\(\)", r"getResourceProvider\(\)",
        r"useSimpleActionBar\(\)", r"getListViewForSimpleGlass\(\)", r"isSupportEdgeToEdge\(\)",
        r"setHasOwnBackground\(boolean \w+\)"),
    "ui/ActionBar/Theme": (
        r"getColor\(int \w+, ResourcesProvider \w+\)", r"createSelectorDrawable\(int \w+, int \w+\)"),
    "ui/LaunchActivity": (r"getLastFragment\(\)",),
    "ui/DialogsActivity": (r"getListView\(\)",),
}
# None means the pinned source relies on Java's implicit public constructor.
DESTINATIONS = {
    "SettingsActivity": "",
    "GroupCreateActivity": r"Bundle \w+",
    "ContactsActivity": r"Bundle \w+",
    "ActionIntroActivity": r"@ActionType int \w+",
    "ThemeActivity": r"int \w+",
    "PrivacySettingsActivity": None,
    "NotificationsSettingsActivity": None,
    "DataSettingsActivity": None,
    "FiltersSetupActivity": None,
    "LiteModeSettingsActivity": None,
    "LanguageSelectActivity": None,
    "ArchiveSettingsActivity": None,
}
TL_FIELDS = {
    "User": "id deleted bot_forum_view restriction_reason",
    "Chat": "id forum monoforum restriction_reason",
    "UserFull": "ttl_period",
    "ChatFull": "ttl_period",
    "MessageAction": "",
    "Message": "action message ttl ttl_period destroyTime destroyTimeMillis expire_date media noforwards restriction_reason entities",
    "MessageMedia": "ttl_seconds",
    "MessageEntity": "",
    "TL_messageEntitySpoiler": "",
    "RestrictionReason": "",
    "DraftMessage": "",
    "Dialog": "id top_message unread_count unread_mentions_count last_message_date ttl_period",
    "TL_dialog": "",
}


def require(condition, explanation):
    if not condition:
        raise SystemExit(explanation)


def generate(main, dest, mercury):
    evidence = []

    def qualified(name):
        return name if name.startswith("it/belloworld/mercurygram/") else "org/telegram/" + name

    @lru_cache(None)
    def source(name):
        return (main / "java" / (qualified(name) + ".java")).read_text(encoding="utf-8")

    def write(name, body):
        path = dest / (name + ".java")
        path.parent.mkdir(parents=True, exist_ok=True)
        namespace = qualified(name).rsplit("/", 1)[0].replace("/", ".")
        path.write_text(f"package {namespace};\n{body}\n", encoding="utf-8")

    def declaration(file, pattern, within=None):
        text = source(file)
        start = text.index(within) if within else 0
        end = text.index("\n    }", start) if within else len(text)
        match = re.compile(r"^ +((?:public|protected) [^\n{};]*?" + pattern +
                           r"[^\n{};]*)[;{]", re.M).search(text, start, end)
        require(match, f"Missing declaration in {file}.java matching {pattern}")
        line = text.count("\n", 0, match.start(1)) + 1
        signature = match.group(1).strip()
        evidence.append(f"{file}.java:{line} {signature}")
        return signature

    def method(file, pattern):
        return declaration(file, pattern) + " {throw new UnsupportedOperationException();}"

    def checked(file, pattern):
        text = source(file)
        matches = list(re.finditer(pattern, text, re.M))
        require(len(matches) == 1, f"Missing or ambiguous signature in {file}.java: {pattern}")
        match = matches[0]
        line = text.count("\n", 0, match.start(1)) + 1
        signature = match[1].strip()
        evidence.append(f"{file}.java:{line} {signature}")
        return signature

    def member(file, selector):
        return checked(file, r"^    ((?:public|protected) [^\n;{}=]*?\b" + selector + r") *\{")

    def stub(signature):
        return signature + " {throw new UnsupportedOperationException();}"

    def command_methods(file):
        selectors = COMMAND_METHODS.get(file, ())
        if mercury:
            selectors += MERCURY_METHODS.get(file, ())
        return [stub(member(file, selector)) for selector in selectors]

    def header(file, base=None):
        name = file.rsplit("/", 1)[-1]
        parent = " extends " + base if base else ""
        return checked(file, r"^(public class " + name + parent + r")(?= (?:implements |\{))")

    def callback(file, name):
        # Keep the actual single-method interface, including its parameter and return types.
        return checked(file, r"^    (public interface " + name +
                       r" \{\s*[\w.]+ \w+\([^(){}\n]*\);\s*\})")

    def command_headers():
        file = "ui/ViewPagerActivity"
        pager = checked(file, r"^(public abstract class ViewPagerActivity extends BaseFragment) \{")
        visible = member(file, r"getCurrentVisibleFragment\(\)")
        write(file, IMPORTS + pager + " {" + stub(visible) + "}")
        file = "ui/MainTabsActivity"
        write(file, header(file, "ViewPagerActivity") + " {" +
              stub(member(file, r"MainTabsActivity\(\)")) + "}")

        for name, params in DESTINATIONS.items():
            file = "ui/" + name
            body = [IMPORTS, header(file, "BaseFragment") + " {"]
            if params is None:
                declared = re.search(r"^    (?:(?:public|protected|private)\s+)?" + name +
                                     r"\s*\(", source(file), re.M)
                require(not declared, f"Implicit constructor changed in {file}.java")
                evidence.append(file + ".java implicit public constructor")
            else:
                body.append(stub(member(file, name + r"\(" + params + r"\)")))
            if mercury and name == "SettingsActivity":
                body.append(stub(member(file, r"afterRecallWrite\(Runnable \w+\)")))
            if name == "ActionIntroActivity":
                body.append(checked(file, r"^    (public @interface ActionType \{\})"))
                body.append(declaration(file, r"\bACTION_TYPE_CHANNEL_CREATE\s*=") + ";")
            elif name == "ThemeActivity":
                for key in ("THEME_TYPE_BASIC", "THEME_TYPE_NIGHT"):
                    body.append(declaration(file, r"\b" + key + r"\s*=") + ";")
            write(file, "\n".join(body + ["}"]))

        file = "messenger/SharedConfig"
        locks = [checked(file, r"^    (public static boolean " + field + r";)")
                 for field in ("appLocked", "isWaitingForPasscodeEnter")]
        if mercury:
            # 撤回副本小窗按密码锁的截屏设置和「禁截页面照样截」决定是否保护。
            locks += [checked(file, r'^    (public static String passcodeHash = "";)'),
                      checked(file, r"^    (public static boolean allowScreenCapture;)")]
            features = "ui/IllgramFeatures"
            write(features, checked(features, r"^((?:public )?(?:final )?class IllgramFeatures) \{") + " {"
                  + stub(member(features, r"on\(String \w+\)")) + "}")
        write(file, header(file) + " {" + " ".join(locks) + "}")

        file = "messenger/FlagSecureReason"
        body = [checked(file, r"^(import android\.view\.Window;)"), header(file) + " {",
                callback(file, "FlagSecureCondition"),
                stub(member(file, r"FlagSecureReason\(Window \w+, FlagSecureCondition \w+\)")),
                stub(member(file, r"attach\(\)")), stub(member(file, r"detach\(\)"))]
        write(file, "\n".join(body + ["}"]))

        file = "ui/ActionBar/AlertDialog"
        dialog = checked(file, r"^(import android\.app\.Dialog;)")
        ctor = member(file, r"AlertDialog\(Context \w+, int \w+\)")
        body = [dialog, "import android.content.Context;", header(file, "Dialog") + " {",
                ctor + " {super((Context)null); throw new UnsupportedOperationException();}",
                checked(file, r"^    (public static final int ALERT_TYPE_MESSAGE = \d+;)"),
                callback(file, "OnButtonClickListener"), *command_methods(file)]
        if mercury:
            body.insert(1, checked(file, r"^(import android\.view\.View;)"))
            builder = checked(file, r"^    (public static class Builder) \{")
            body.append(builder + " {")
            for selector in (
                r"Builder\(Context \w+\)", r"Builder\(Context \w+, Theme\.ResourcesProvider \w+\)",
                r"setTitle\(CharSequence \w+\)",
                r"setItems\(CharSequence\[\] \w+, final OnClickListener \w+\)",
                r"setPositiveButton\(CharSequence \w+, final OnButtonClickListener \w+\)",
                r"setNegativeButton\(CharSequence \w+, final OnButtonClickListener \w+\)",
                r"setNeutralButton\(CharSequence \w+, final OnButtonClickListener \w+\)",
                r"setView\(View \w+\)", r"setMessageTextViewClickable\(boolean \w+\)",
                r"setMessage\(CharSequence \w+\)", r"create\(\)",
            ):
                body.append(stub(declaration(file, r"\b" + selector, builder)))
            body.append("}")
        write(file, "\n".join(body + ["}"]))

        file = "ui/Components/AlertsCreator"
        body = [checked(file, r"^(import org\.telegram\.ui\.ActionBar\.AlertDialog;)"),
                "import android.app.Activity;", header(file) + " {",
                callback(file, "AccountSelectDelegate"),
                stub(member(file, r"createAccountSelectDialog\(Activity \w+, final AccountSelectDelegate \w+\)"))]
        write(file, "\n".join(body + ["}"]))

    def notice_headers():
        # 防撤回说明卡和列表提示使用的宿主控件。返回类型、参数、可见性均取自已打补丁的源码。
        file = "ui/Components/Bulletin"
        layout = checked(file, r"^    (public abstract static class Layout extends FrameLayout) implements ")
        body = ["import android.content.Context; import android.widget.FrameLayout;",
                "import androidx.annotation.*; import org.telegram.ui.ActionBar.*;", header(file) + " {"]
        for selector in (r"make\(@Nullable BaseFragment \w+, @NonNull Layout \w+, int \w+\)",
                         r"getVisibleBulletin\(\)", r"show\(\)", r"hide\(\)",
                         r"hide\(boolean \w+, long \w+\)", r"isShowing\(\)", r"getLayout\(\)"):
            body.append(stub(member(file, selector)))
        body.append(checked(file, r"^    (public interface Delegate) \{") + " {" +
                    stub(checked(file, r"^        (default int getBottomOffset\(int \w+\)) \{")) + "}")
        body.append(layout + " {")
        ctor = checked(file, r"^        (public Layout\(@NonNull Context \w+, Theme\.ResourcesProvider \w+\)) \{")
        body.append(ctor + " {super((Context)null);}")
        body.append(stub(checked(file, r"^        (protected CharSequence getAccessibilityText\(\)) \{")))
        body.append(stub(checked(file, r"^        (public void addCallback\(@NonNull Callback \w+\)) \{")))
        body.append(checked(file, r"^        (public interface Callback) \{") + " {")
        for key in ("onDetach", "onEnterTransitionEnd"):
            body.append(stub(checked(file, r"^            (default void " + key + r"\(@NonNull Layout \w+\)) \{")))
        write(file, "\n".join(body + ["}}}"]).replace("@NonNull ", "").replace("@Nullable ", "")
              .replace("import androidx.annotation.*; ", ""))

        for file, base, methods in (
            ("ui/Components/BlockingUpdateView", "FrameLayout", ()),
            ("ui/Components/TermsOfServiceView", "FrameLayout", ()),
            ("ui/Stories/recorder/HintView2", "View", (r"isShowing\(\)",)),
            ("ui/UpdateLayoutWrapper", "ViewGroup", (r"isUpdateLayoutVisible\(\)",)),
            ("ui/Components/RecyclerListView", "RecyclerView", (
                r"setSections\(\)", r"setSectionsDrawBackground\(boolean \w+\)",
                r"setCaptureSectionsDecoratorAllowed\(boolean \w+\)")),
        ):
            name = file.rsplit("/", 1)[1]
            # 只替换不在依赖里的列表基类，保留它是 ViewGroup 这一事实。
            parent = "ViewGroup" if base == "RecyclerView" else base
            body = ["import android.content.Context; import android.view.*; import android.widget.FrameLayout;",
                    header(file, base).replace("extends RecyclerView", "extends ViewGroup") + " {",
                    "public " + name + "() {super((Context)null);}"]
            if parent == "ViewGroup":
                body.append("protected void onLayout(boolean c, int l, int t, int r, int b) {}")
            write(file, "\n".join(body + [stub(member(file, key)) for key in methods] + ["}"]))

        file = "ui/Components/UItem"
        checked(file, r"^(public class UItem extends AdapterWithDiffUtils\.Item) \{")
        write(file, "import android.view.View; public class UItem {" + "".join(
            declaration(file, r"\b" + key + r"(?=;)") + ";" for key in ("id",)) + "".join(
            stub(member(file, key)) for key in (
                r"asCustom\(View \w+, int \w+\)", r"asHeader\(CharSequence \w+\)", r"asShadow\(CharSequence \w+\)",
                r"asButton\(int \w+, CharSequence \w+\)", r"asCheck\(int \w+, CharSequence \w+\)",
                r"setChecked\(boolean \w+\)", r"red\(\)")) + "}")

        # 防撤回设置页使用的原生列表和标题栏。
        file = "messenger/Utilities"
        write(file, header(file) + " {" + "".join(
            checked(file, r"^    (public static interface " + key + r"<[\w, ]+> \{\s*public \w+ run\([^(){}\n]*\);\s*\})")
            for key in ("Callback2", "Callback5", "Callback5Return")) + "}")
        file = "ui/Components/UniversalAdapter"
        write(file, checked(file, r"^(public class UniversalAdapter) extends AdapterWithDiffUtils \{") + " {" + "".join(
            stub(member(file, key)) for key in (r"update\(boolean \w+\)", r"setApplyBackground\(boolean \w+\)")) + "}")
        file = "ui/Components/UniversalRecyclerView"
        ctor = checked(file, r"^    (public UniversalRecyclerView\(\s*BaseFragment \w+,[^(){}]*\)) \{")
        write(file, "import android.view.View; import java.util.ArrayList; import org.telegram.messenger.Utilities;"
              "import org.telegram.ui.ActionBar.BaseFragment;" + header(file, "RecyclerListView") + " {"
              + checked(file, r"^    (public final UniversalAdapter adapter);") + " = null;"
              + ctor + " {throw new UnsupportedOperationException();}}")
        file = "ui/Components/LayoutHelper"
        write(file, "import android.widget.FrameLayout;" + header(file) + " {"
              + checked(file, r"^    (public static final int MATCH_PARENT = -1;)")
              + stub(member(file, r"createFrame\(int \w+, float \w+\)")) + "}")
        file = "ui/ActionBar/SimpleActionBar"
        write(file, "import android.content.Context; import android.widget.FrameLayout;"
              + checked(file, r"^(public class SimpleActionBar extends FrameLayout) implements ") + " {"
              "SimpleActionBar() {super((Context)null);}" + "".join(stub(member(file, key)) for key in (
                  r"setBackButtonImage\(int \w+\)", r"setTitle\(CharSequence \w+\)",
                  r"setActionBarMenuOnItemClick\(ActionBar\.ActionBarMenuOnItemClick \w+\)")) + "}")
        file = "it/belloworld/mercurygram/ui/MercurygramSettingsActivity"
        write(file, "import org.telegram.ui.IllgramMenuActivity;" +
              header(file, "IllgramMenuActivity") + " {" +
              member(file, r"MercurygramSettingsActivity\(org\.telegram\.ui\.ActionBar\.BaseFragment \w+\)") +
              " {super(null);}}")

    def storage_headers():
        # Retain the input interface and the checked exception on the cursor API.
        checked("tgnet/InputSerializedData", r"^(public interface InputSerializedData) \{")
        checked("tgnet/AbstractSerializedData",
                r"^(public abstract class AbstractSerializedData implements InputSerializedData, [^{]+) \{")
        write("tgnet/InputSerializedData", "public interface InputSerializedData {}")
        write("tgnet/AbstractSerializedData", "public abstract class AbstractSerializedData "
              "implements InputSerializedData {}")
        write("SQLite/SQLiteException", header("SQLite/SQLiteException", "Exception") + " {}")
        write("messenger/BaseController", "public class BaseController {}")
        for file, parent, signatures in (
            ("tgnet/NativeByteBuffer", "AbstractSerializedData", (r"readInt32\(boolean \w+\)", r"reuse\(\)")),
            ("SQLite/SQLiteDatabase", None, (r"queryFinalized\(String \w+, Object\.\.\. \w+\)",)),
            ("SQLite/SQLiteCursor", None, (r"next\(\)", r"intValue\(int \w+\)", r"longValue\(int \w+\)",
                                          r"byteBufferValue\(int \w+\)", r"dispose\(\)")),
            ("messenger/DispatchQueue2", "Thread", (r"postRunnable\(Runnable \w+\)",)),
            ("messenger/AndroidUtilities", None, (r"runOnUIThread\(Runnable \w+\)", r"dp\(float \w+\)",
                                                   r"runOnUIThread\(Runnable \w+, long \w+\)",
                                                   r"cancelRunOnUIThread\(Runnable \w+\)",
                                                   r"getPhotoSize\(boolean \w+\)",
                                                   r"generateFileName\(int \w+, String \w+\)")),
            ("messenger/FileLoader", "BaseController", (
                r"getInstance\(int \w+\)", r"checkDirectory\(int \w+\)", r"getFileDatabase\(\)",
                r"getAttachFileName\(TLObject \w+\)", r"isLoadingFile\(final String \w+\)",
                r"getClosestPhotoSizeWithSize\(ArrayList<TLRPC\.PhotoSize> \w+, int \w+, boolean \w+, TLRPC\.PhotoSize \w+, boolean \w+\)")),
            ("messenger/FilePathDatabase", None, (
                r"getQueue\(\)", r"ensureDatabaseCreated\(\)",
                r"getPath\(long \w+, int \w+, int \w+, boolean \w+\)",
                r"getFileDialogId\(File \w+, FileMeta \w+\)")),
            ("messenger/MessagesStorage", "BaseController", (r"getInstance\(int \w+\)", r"getStorageQueue\(\)",
                r"getDatabase\(\)", r"getUser\(long \w+\)", r"loadUserInfos\(HashSet<Long> \w+\)",
                r"getChat\(long \w+\)", r"getMessage\(long \w+, long \w+\)")),
        ):
            body = [IMPORTS, "import java.util.HashSet; import org.telegram.SQLite.*;", header(file, parent) + " {"]
            if file in ("messenger/FileLoader", "messenger/FilePathDatabase"):
                body.insert(1, checked(file, r"^(import java\.io\.File;)"))
            if file == "messenger/FileLoader":
                for key in ("MEDIA_DIR_CACHE", "MEDIA_DIR_DOCUMENT", "MEDIA_DIR_IMAGE", "MEDIA_DIR_FILES"):
                    body.append(declaration(file, r"\b" + key + r"\s*=") + ";")
            if file == "messenger/FilePathDatabase":
                meta = checked(file, r"^    (public static class FileMeta) \{")
                body.append(meta + " {")
                for key in ("dialogId", "messageId", "messageType"):
                    body.append(declaration(file, r"\b" + key + r"(?=;)", meta) + ";")
                body.append("}")
            if file == "messenger/MessagesStorage":
                body.insert(1, checked(file, r"^(import java\.util\.function\.Consumer;)"))
                body.append(callback(file, "IntCallback"))
                body.append(stub(member(file, r"getUnreadMention\(long \w+, long \w+, IntCallback \w+\)")))
                body.append(stub(member(file, r"getUnreadMentionsAfter\(long \w+, int \w+, int \w+, Consumer<ArrayList<Integer>> \w+\)")))
            for signature in signatures:
                body.append(stub(checked(file, r"^(?:    |\t)(public [\w.<> ]+ " + signature +
                                         r"(?: throws \w+)?) *\{")))
            write(file, "\n".join(body + ["}"]))
        field = declaration("messenger/ApplicationLoader", r"\bapplicationContext\s*(?=;)")
        paused = declaration("messenger/ApplicationLoader", r"\bmainInterfacePaused\s*=")
        write("messenger/ApplicationLoader", "import android.content.Context; public class ApplicationLoader {"
              + field + ";" + paused + ";" + stub(member("messenger/ApplicationLoader", r"postInitApplication\(\)")) + "}")
        ttl = declaration("tgnet/tl/TL_update", r"class TL_updatePeerHistoryTTL extends TLRPC.Update")
        peer = declaration("tgnet/tl/TL_update", r"\bpeer(?=;)", ttl)
        channel = declaration("tgnet/tl/TL_update", r"class TL_updateChannel extends TLRPC\.Update")
        channel_id = declaration("tgnet/tl/TL_update", r"\bchannel_id(?=;)", channel)
        chat = declaration("tgnet/tl/TL_update", r"class TL_updateChat extends TLRPC\.Update")
        chat_id = declaration("tgnet/tl/TL_update", r"\bchat_id(?=;)", chat)
        write("tgnet/tl/TL_update", "import org.telegram.tgnet.TLRPC; public class TL_update {"
              + ttl + " {" + peer + ";}" + channel + " {" + channel_id + ";}"
              + chat + " {" + chat_id + ";}}")
        rich = declaration("tgnet/tl/TL_iv", r"class RichMessage extends TLObject")
        write("tgnet/tl/TL_iv", "import org.telegram.tgnet.TLObject; public class TL_iv {" + rich + " {}}")

    write("tgnet/TLObject", "public class TLObject {}")
    model = ["import java.util.ArrayList;"]
    tl_fields = dict(TL_FIELDS)
    methods_by_file = dict(METHODS)
    tl_fields.update(TL_dialogFolder="", ForumTopic="", TL_forumTopic="")
    methods_by_file["messenger/DialogObject"] += " isFolderDialogId"
    methods_by_file["messenger/TopicsController"] = "getForumUnreadCount"
    if mercury:
        storage_headers()
        notice_headers()
        model.append("import org.telegram.tgnet.tl.TL_iv;")
        tl_fields["User"] += " min restricted bot"
        tl_fields["UserFull"] = "id ttl_period noforwards_my_enabled noforwards_peer_enabled note"
        tl_fields["TL_textWithEntities"] = ""
        tl_fields["Message"] += (" id date out send_state post saved_peer_id grouped_id fwd_from via_bot_id"
                                 " via_business_bot_id guestchat_via_from quick_reply_shortcut_id paid_message_stars"
                                 " reply_markup rich_message dialog_id peer_id from_id")
        tl_fields.update(Peer="user_id", TL_peerUser="", TL_message="", TL_messageMediaEmpty="",
                         Update="", ReplyMarkup="", MessageFwdHeader="")
        tl_fields["Chat"] += " min noforwards restricted migrated_to megagroup"
        tl_fields["ChatFull"] += " id available_min_id"
        tl_fields["Message"] += (" from_scheduled offline report_delivery_until_date suggested_post"
                                 " paid_suggested_post_stars paid_suggested_post_ton schedule_repeat_period edit_date")
        tl_fields["MessageMedia"] += (" spoiler flags nopremium live_photo voice round video video_cover"
                                      " video_timestamp stars_amount extended_media alt_documents attachPath photo document")
        tl_fields.update(TL_peerChat="", TL_peerChannel="", TL_chat="", TL_channel="", InputChannel="",
                         SuggestedPost="", MessageExtendedMedia="", VideoSize="", TL_photo="", TL_document="",
                         TL_messageMediaPhoto="", TL_messageMediaDocument="", Photo="id dc_id video_sizes sizes",
                         PhotoSize="w h size type location", TL_photoSize="", TL_photoSizeProgressive="",
                         FileLocation="volume_id local_id key iv", TL_fileLocationToBeDeprecated="",
                         Document="id dc_id key iv size localPath video_thumbs mime_type attributes file_name",
                         DocumentAttribute="file_name", TL_documentAttributeFilename="")
        methods_by_file["messenger/UserObject"] += " isUserSelf isBot isAnonymous isContact"
        methods_by_file["messenger/ContactsController"] = "getInstance isContact"
        methods_by_file["messenger/UserConfig"] += " isConfigLoaded"
        methods_by_file["messenger/MessageObject"] += " getPeerId"
        methods_by_file["tgnet/ConnectionsManager"] += " getCurrentTime"
    model.append("public class TLRPC {")
    for name, names in tl_fields.items():
        parent = declaration("tgnet/TLRPC", r"\bclass " + name + " extends ")
        model.append(parent.split(" implements ")[0] + " {")
        for field in names.split():
            sig = declaration("tgnet/TLRPC", r"\b" + field + r"\s*(?=[;=])", parent)
            model.append(sig.split(" = ")[0] + ";")
        if mercury and name in ("Message", "ChatFull"):
            model.append(stub(declaration("tgnet/TLRPC", r"\b" + name + r" TLdeserialize\(", parent)))
        model.append("}")
    write("tgnet/TLRPC", "\n".join(model + ["}"]))

    fields = dict(FIELDS)
    fields['messenger/MessageObject'] += " deleted"
    if mercury:
        fields['messenger/MessageObject'] += " mgDeletedGhost mgVaultText illgramRecallKind illgramRecallTime TYPE_FILE"
        fields["messenger/MessagesController"] += " dialogs_dict"
        fields["ui/ChatActivity"] = "MODE_DEFAULT isTopic"
        fields["ui/ActionBar/BaseFragment"] += " isFinished simpleActionBar"
        fields["ui/LaunchActivity"] += " visibleDialogs"
        fields["ui/ActionBar/Theme"] = ("key_dialogTextBlack key_dialogTextGray key_windowBackgroundWhite key_windowBackgroundWhiteBlackText "
                                        "key_windowBackgroundWhiteBlueText key_listSelector key_undo_infoColor RIPPLE_MASK_ALL")
        # Extract the cell and history APIs used by InlineEdits from the patched host.
        cell = "ui/Cells/ChatMessageCell"
        write(cell, checked(cell, r"^(public class ChatMessageCell) extends ") + " {" +
              stub(member(cell, r"refreshInlineEdits\(\)")) + stub(member(cell, r"clearInlineEdits\(\)")) + "}")
        ghost = "it/belloworld/mercurygram/ui/MgChatGhostController"
        write(ghost, "import org.telegram.messenger.MessageObject;\n" +
              checked(ghost, r"^(public final class MgChatGhostController) implements ") + " {" +
              stub(member(ghost, r"canShowHistory\(MessageObject \w+\)")) +
              stub(member(ghost, r"showHistory\(MessageObject \w+\)")) + "}")
        for suffix, methods in (("HiddenAccountHelper", ["isVisibleActivatedAccount", "isUnlockedHiddenAccount"]),
                                ("vault/MgVault", ["isVaultDialog", "channelId"]),
                                ("vault/MgVaultCrypto", ["isVaultMessage"])):
            src = main/"java/it/belloworld/mercurygram"/(suffix+".java")
            declarations = []
            for methodName in methods:
                lock = "synchronized " if methodName == "isUnlockedHiddenAccount" else ""
                pattern = r'public static '+lock+r'(?:boolean|long) '+methodName+r'\([^)]*\)'
                matches = re.findall(pattern, src.read_text())
                require(len(matches)==1,"Missing Mercurygram visibility predicate "+methodName)
                evidence.append(suffix + ".java " + matches[0])
                declarations.append(matches[0] + ' {throw new UnsupportedOperationException();}')
            target = dest/"it/belloworld/mercurygram"/(suffix+".java")
            target.parent.mkdir(exist_ok=True, parents=True)
            name = suffix.split('/')[-1]
            packageName = 'it.belloworld.mercurygram' + ('.vault' if '/' in suffix else '')
            target.write_text('package '+packageName+'; public class '+name+' { '+' '.join(declarations)+' }')
    nav = "ui/ActionBar/INavigationLayout"
    last = re.search(r"^    (default BaseFragment getLastFragment\(\)) \{", source(nav), re.M)
    require(last and "public interface INavigationLayout " in source(nav), "Missing navigation API")
    evidence.append(nav + ".java " + last[1])
    transition = re.search(r"^    (boolean isTransitionAnimationInProgress\(\);)", source(nav), re.M)
    require(transition, "Missing transition API")
    evidence.append(nav + ".java " + transition[1])
    background = checked(nav, r"^    (default BaseFragment getBackgroundFragment\(\)) \{")
    swipe = checked(nav, r"^    (boolean isSwipeInProgress\(\);)")
    write(nav, "public interface INavigationLayout {" + last[1] +
          " {throw new UnsupportedOperationException();} " + transition[1] +
          stub(background) + swipe + "}")
    for cls, base in (("EditTextCaption", "EditTextBoldCursor"), ("EditTextBoldCursor", "EditTextEffects"),
                      ("EditTextEffects", "EditText")):
        file = "ui/Components/" + cls
        require("class " + cls + " extends " + base in source(file), "Missing upstream " + cls)
        evidence.append(file + ".java extends " + base)
        write(file, "import android.widget.EditText;\npublic class " + cls + " extends " + base +
              " {public " + cls + "(android.content.Context ctx) {super(ctx);} }")
    require("class LaunchActivity extends BasePermissionsActivity" in source("ui/LaunchActivity")
            and "class BasePermissionsActivity extends FragmentActivity" in source("ui/BasePermissionsActivity"),
            "LaunchActivity hierarchy changed")
    write("ui/BasePermissionsActivity", "public class BasePermissionsActivity extends android.app.Activity {}")
    for file, methods in methods_by_file.items():
        name = file.rsplit("/", 1)[1]
        parent = " extends BaseFragment" if name == "ChatActivity" else ""
        if name == "ChatActivityEnterView":
            parent = " extends FrameLayout"
        if name == "LaunchActivity":
            parent = " extends BasePermissionsActivity"
        require("class " + name + parent in source(file), f"Class declaration changed in {file}")
        body = [IMPORTS, "public class " + name + parent + " {"]
        if mercury and name == "Theme":
            body.insert(0, checked(file, r"^(import android\.graphics\.drawable\.Drawable;)"))
            body.append("private static int colorsCount;")
            body.append(checked(file, r"^    (public interface ResourcesProvider) \{") + " {}")
        if mercury and name == "BaseFragment":
            body.insert(0, checked(file, r"^(import org\.telegram\.ui\.Components\.Bulletin;)"))
            body.insert(0, checked(file, r"^(import org\.telegram\.ui\.Components\.RecyclerListView;)"))
            body.append(stub(member(file, r"isInPreviewMode\(\)")))
            body.append(stub(member(file, r"showDialog\(Dialog \w+, Dialog\.OnDismissListener \w+\)")))
        if mercury and name == "ChatActivity":
            body.insert(0, checked(file, r"^(import android\.util\.SparseArray;)"))
            body.append(checked(file, r"^    (public final it\.belloworld\.mercurygram\.ui\.MgChatGhostController mgGhost) = ") + " = null;")
            for key in ("getChatMode", "isThreadChat", "mgAdapterUsable", "mgMessagesDict0"):
                body.append(stub(member(file, key + r"\(\)")))
        if mercury and name == "ChatObject":
            for key in ("isChannel", "isKickedFromChat"):
                body.append(stub(member(file, key + r"\(TLRPC\.Chat \w+\)")))
        if mercury and name == "UserConfig":
            body.insert(0, "import android.content.SharedPreferences;")
            body.append(stub(member(file, r"getPreferences\(\)")))
        if name == "ChatActivity":
            dialog_id = re.search(r"^    (public long getDialogId\(\)) \{", source(file), re.M)
            require(dialog_id, "Missing ChatActivity.getDialogId")
            evidence.append(file + ".java " + dialog_id[1])
            body.append(dialog_id[1] + " {throw new UnsupportedOperationException();}")
        if name == "ChatActivityEnterView":
            body.append("public ChatActivityEnterView() { super((Context)null); }")
        if name == "MediaDataController":
            body.append(declaration(file, r"\bclass DraftVoice\b") + " {}")
        if name == "NotificationCenter":
            body.append("private static int totalEvents;")
            delegate = declaration(file, r"\binterface NotificationCenterDelegate\b")
            signature = re.search(r"^\s*(void didReceivedNotification\(int id, int account, Object\.\.\. args\);)",
                                  source(file), re.M)
            require(signature, "Missing NotificationCenterDelegate signature")
            evidence.append("NotificationCenter.NotificationCenterDelegate " + signature[1])
            body.append(delegate + " {" + signature[1] + "}")
        for key in fields.get(file, "").split():
            sig = declaration(file, r"\b" + key + r"\b(?=\s*[;=])")
            body.append((sig if "final " in sig else sig.split(" = ")[0]) + ";")
        body.extend(command_methods(file))
        if name == "MessagesController":
            for signature in (r"getDialogs\(int \w+\)", r"getMainSettings\(int \w+\)", r"getTopicsController\(\)"):
                body.append(method(file, signature))
        if name == "TopicsController":
            body.append(method(file, r"getTopics\(long \w+\)"))
        if name == "ChatObject":
            for check in ("isChannelAndNotMegaGroup", "isMonoForum"):
                body.append(method(file, check + r"\(TLRPC\.Chat \w+\)"))
        for key in methods.split():
            body.append(method(file, r"\b" + key + r"\("))
        if name == "MessageObject":
            if mercury:
                body.append(stub(member(file, r"isEphemeral\(TLRPC\.Message \w+\)")))
                body.append(stub(member(file, r"MessageObject\(int \w+, TLRPC\.Message \w+, boolean \w+, boolean \w+\)")))
                body.append(stub(member(file, r"getSenderId\(\)")))
            body.append(method(file, r"\blong getDialogId\(\)"))
            body.append(method(file, r"\bisSecretMedia\(\)"))
            body.append(method(file, r"\bisEphemeralAndNotWelcome\(\)"))
        elif name == "ActionBar":
            body.append(declaration(file, "class ActionBarMenuOnItemClick") + " {")
            body.append(method(file, r"\bonItemClick\(") + "}")
        write(file, "\n".join(body + ["}"]))

    require(any((main / "res").glob("drawable*/ic_ab_back.*")), "Missing back drawable")
    drawables = "public static int ic_ab_back;"
    if mercury:
        require(any((main / "res").glob("drawable*/notification.*")), "Missing notification drawable")
        drawables += " public static int notification;"
    write("messenger/R", "public class R {public static class drawable {" + drawables + " }}")
    require("91407" not in source("ui/SettingsActivity"), "Remove the old settings entry")
    dialogs = source("ui/DialogsActivity")
    hook = "if (!onlySelect) IllgramMenuActivity.prepend(this, io, isCurrentThemeDark);"
    first = "io.add(isCurrentThemeDark ? R.drawable.menu_day_mode_24"
    reduced = mercury and (main.parent.parent / "illgram-reserved.sha256").is_file()
    if reduced:
        page = source("ui/SettingsActivity")
        require(hook not in dialogs and dialogs.count(first) == 1
                and page.count("SettingCell.Factory.of(100,") == 1
                and page.index("SettingCell.Factory.of(100,") < page.index("SettingCell.Factory.of(1,")
                and page.count("MercurygramSettingsActivity(this)") == 1, "统一设置入口缺失或残留重复菜单")
    else:
        require(dialogs.count(hook) == 1 and dialogs.count(first)==1
                and dialogs.index("if (isArchive())", dialogs.index("private void showItemOptions()"))
                < dialogs.index(hook) < dialogs.index(first), "Missing or misplaced chat menu")
    options = source("ui/Components/ItemOptions")
    methods = []
    for signature in ("public ItemOptions addView(View view)", "public ItemOptions addGap()",
                      "public void dismiss()"):
        require("\n    " + signature + " {" in options, "Missing ItemOptions " + signature)
        methods.append(signature + "{ throw new UnsupportedOperationException(); }")
        evidence.append("ItemOptions.java " + signature)
    if mercury:
        methods.append(stub(member("ui/Components/ItemOptions", r"add\(int \w+, CharSequence \w+, Runnable \w+\)")))
        methods.append(stub(member("ui/Components/ItemOptions", r"isShown\(\)")))
    write("ui/Components/ItemOptions", "import android.view.View; public class ItemOptions {" +
          "".join(methods) + "}")
    command_headers()
    write("ui/DialogsActivity", "import org.telegram.ui.ActionBar.BaseFragment;"
          "import org.telegram.ui.Components.*;"
          + header("ui/DialogsActivity", "BaseFragment") + " {"
          + "\n".join(command_methods("ui/DialogsActivity")) + "\n"
          + "void check(ItemOptions io, boolean onlySelect, boolean isCurrentThemeDark) {"
          + hook + "}}")
    return evidence


def dependencies(args, temp):
    home = Path(os.getenv("ANDROID_HOME") or os.getenv("ANDROID_SDK_ROOT") or ".")
    android = args.android_jar or home / "platforms/android-36/android.jar"
    require(android.is_file(), "Set ANDROID_HOME or specify --android-jar for platform 36.")
    gradle = Path(os.getenv("GRADLE_USER_HOME") or (Path.home() / ".gradle"))
    cache = gradle / "caches/modules-2/files-2.1"
    jar = args.collection_jar or next(cache.glob(
        "androidx.collection/collection-jvm/1.4.2/*/collection-jvm-1.4.2.jar"), None)
    if not jar and args.fetch_collection:
        jar = temp / "collection.jar"
        with urlopen("https://dl.google.com/dl/android/maven2/" + COLLECTION, timeout=45) as response:
            jar.write_bytes(response.read(2_000_000))
    require(jar and jar.is_file(), "Set --collection-jar or use --fetch-collection.")
    require(hashlib.sha256(jar.read_bytes()).hexdigest() == SHA, "AndroidX Collection SHA-256 mismatch")
    return os.pathsep.join(map(str, (android.resolve(), jar.resolve())))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("telegram", type=Path, help="Android checkout after scripts/apply.py")
    parser.add_argument("--android-jar", type=Path)
    parser.add_argument("--collection-jar", type=Path)
    parser.add_argument("--fetch-collection", action="store_true", help="Allow one Google Maven download")
    parser.add_argument("--verbose", action="store_true", help="Show extracted declarations with source lines")
    args = parser.parse_args()
    repo = args.telegram.resolve()
    commit = subprocess.check_output(["git", "-C", str(repo), "rev-parse", "HEAD"], text=True).strip()
    require(commit in (PIN,"de8f1c5249ce884b834ccd611c411c0e8afc3dbf"), "Unsupported Telegram / Mercurygram source revision")
    upstream = repo / "TMessagesProj/src/main"
    java = upstream / "java"
    inputs = []
    mercury = commit != PIN
    host = "hosts/mercurygram" if mercury else "hosts/official"
    for name in ("core", "android", "integration", host):
        folder = PROJECT / name / "src"
        for original in sorted(folder.rglob("*.java")):
            installed = java / original.relative_to(folder)
            require(installed.is_file() and original.read_bytes() == installed.read_bytes(),
                    f"Missing or stale overlay file {installed}. Run scripts/apply.py first.")
            inputs.append(installed)
    javac = shutil.which("javac")
    require(javac, "JDK 17 or 21 with javac on PATH is required")
    with tempfile.TemporaryDirectory(prefix="fluxgram-check-") as directory:
        temp = Path(directory)
        evidence = generate(upstream, temp / "headers", mercury)
        if args.verbose:
            print("\n".join(evidence))
        compile_args = [javac, "-J-XX:TieredStopAtLevel=1", "--release", "17", "-encoding", "UTF-8",
                        "-proc:none", "-cp", dependencies(args, temp), "-d", str(temp / "out")]
        subprocess.run(compile_args + list(map(str, sorted(temp.rglob("*.java")) + inputs)), check=True)
    print(f"PASS: {len(evidence)} selected Telegram declarations, chat menu entry, "
          f"{len(inputs)} overlay sources. This is a signature check only.")


if __name__ == "__main__":
    main()
