# SPDX-License-Identifier: GPL-2.0-or-later
"""Offline opt-in text and attachment retention flows. No SDK or account required."""
from contextlib import closing
from pathlib import Path
import os
import runpy
import re
import sqlite3
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin


ROOT = Path(__file__).resolve().parents[2]
HOST_UI = ROOT / "hosts/mercurygram/src/org/telegram/ui"
ANDROID_UI = ROOT / "android/src/org/fluxgram/ui"


class RecallFlow(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        temp = tempfile.TemporaryDirectory(prefix="recall-jvm-")
        cls.addClassCleanup(temp.cleanup)
        cls.root = Path(temp.name).resolve()
        cls.jdk = jdk_bin()
        # Only change the class nesting. Android, TL and queues resolve to the fixtures,
        # while the production predicates, state, file format and AES/GCM run together.
        classes = []
        for path in (HOST_UI / "RecallSettings.java", HOST_UI / "PrivateRecalls.java", HOST_UI / "InlineEdits.java",
                     ANDROID_UI / "RecallVault.java", ANDROID_UI / "RecallAttachment.java",
                     ANDROID_UI / "DraftFiles.java"):
            source = path.read_text(encoding="utf-8")
            start = source.index("public final class " + path.stem)
            classes.append("static " + source[start:])
        preview = (ANDROID_UI / "EditPreview.java").read_text(encoding="utf-8")
        classes.append(preview[preview.index("public static final class Data {"):preview.index("  private final TextPaint")])
        template = Path(__file__).with_name("RecallProbe.java").read_text(encoding="utf-8")
        media = (HOST_UI / "RecallMedia.java").read_text(encoding="utf-8")
        label = media.index("static String label(int kind)")
        template = template.replace("// MEDIA_LABEL", media[label:media.index("\n  }", label) + 4])
        page = (HOST_UI / "RecallPage.java").read_text(encoding="utf-8")
        ids = page.index("private static final int ALL")
        template = template.replace("// RECALL_PAGE", page[ids:page.index("\n", ids)] + page[
            page.index("  private void fill("):page.index("  private void refresh()")])
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        layers = tools["LAYERS"]
        if "recall-history" not in layers["CORE"]:
            layers["CORE"] += ("recall-history",)
        controller, ghost = tools["patched_sources"](
            "TMessagesProj/src/main/java/org/telegram/messenger/MessagesController.java",
            "TMessagesProj/src/main/java/it/belloworld/mercurygram/ui/MgChatGhostController.java")
        methods = ghost[ghost.index("    public void prime()"):ghost.index("    private TLRPC.Message asLocalMessage(")]
        template = template.replace("// HOST_MEDIA", methods)
        begin = controller.index("    public void deleteMessagesRange(")
        end = controller.index("    public void setCustomChatReactions(", begin)
        method = controller[begin:end].replace("org.telegram.ui.PrivateRecalls", "PrivateRecalls")
        template = template.replace("// HOST_RANGE", method)
        probe = cls.root / "RecallProbe.java"
        probe.write_text(template.replace("// PRODUCTION_CLASSES", "\n".join(classes)), encoding="utf-8")
        subprocess.run([cls.jdk / "javac", "--release", "17", "-encoding", "UTF-8", "-proc:none",
                        "-cp", ".", "-d", ".", probe, ROOT / "core/src/org/fluxgram/core/DraftBook.java"],
                       cwd=cls.root, check=True, timeout=45)

    def probe(self, scenario):
        with tempfile.TemporaryDirectory(dir=self.root) as work:
            subprocess.run([self.jdk / "java", "-cp", self.root, "org.fluxgram.ui.RecallProbe", scenario],
                           cwd=work, check=True, timeout=45)

    def test_26g_fresh_six_scopes_save_and_stop(self):
        self.probe("defaultsCapture")

    def test_26g_upgrade_and_signup(self):
        self.probe("defaultsUpgrade")

    def test_26g_locked_or_not_ready(self):
        self.probe("defaultsLock")

    def test_26g_list_and_settings_notices(self):
        self.probe("defaultsNotice")

    def test_26j_native_settings_page(self):
        self.probe("settingsPage")

    def test_26h_relogin_restores_each_choice(self):
        self.probe("reloginRestores")

    def test_26h_relogin_keeps_off(self):
        self.probe("reloginKeepsOff")

    def test_26h_relogin_guards_and_retry(self):
        self.probe("reloginGuards")

    def test_26h_relogin_legacy_and_fresh(self):
        self.probe("reloginLegacy")

    def test_cold_private_without_live_user_full(self):
        self.probe("coldPrivate")

    def test_basic_group_update_chat_same_batch_race(self):
        self.probe("chatProtectionRace")

    def test_range_callback_owner(self):
        self.probe("rangeOwner")

    def test_unrelated_switch_does_not_cancel_capture(self):
        for case in ("savingGroup", "queuedGroup", "savingEdits", "queuedEdits", "scopeCancel"):
            with self.subTest(case=case):
                self.probe(case)

    def test_groups_and_channels(self):
        self.probe("scopes")

    def test_group_exclusions(self):
        self.probe("policies")

    def test_edit_history(self):
        self.probe("revisions")

    def test_edit_batch(self):
        self.probe("revisionBatch")

    def test_inline_edits_and_captions(self):
        self.probe("inlineEdits")

    def test_inline_recycling_cache_and_late_callbacks(self):
        self.probe("inlineBinding")

    def test_unreadable_inline_edits_retry_and_feedback(self):
        for case in ("inlineRetry", "inlineThrottle", "inlineSaved", "inlineReset"):
            with self.subTest(case=case):
                self.probe(case)

    def test_cleared_photo_caption(self):
        self.probe("clearedCaption")

    def test_cleared_photo_caption_same_batch(self):
        self.probe("batchClearedCaption")

    def test_caption_restart(self):
        for case in ("captionRestart", "captionRestartOther", "captionRestartSameSecond",
                     "captionRestartToggle", "captionRestartStale", "captionRestartFormat",
                     "captionRestartRetry", "captionRestartCycles"):
            with self.subTest(case=case):
                self.probe(case)

    def test_caption_restart_replay(self):
        for case in ("captionRestartReplay", "captionRestartAllOff", "captionOfflineReplay", "captionSameSecondReplay"):
            with self.subTest(case=case):
                self.probe(case)

    def test_damaged_latest_edit(self):
        self.probe("damagedLatest")

    def test_damaged_all_edits(self):
        self.probe("damagedAll")

    def test_date_cleanup_with_damaged_or_incomplete_edits(self):
        for case in ("dateDamagedLatest", "dateEmptyLatest", "dateDamagedAll",
                     "dateEmptyMessage", "dateEmptyVersion"):
            with self.subTest(case=case):
                self.probe(case)

    def test_opt_in_and_record_upgrade(self):
        self.probe("upgrade")

    def test_channel_visibility(self):
        self.probe("visibility")

    def test_media_consent_and_legacy_upgrade(self):
        self.probe("mediaConsent")

    def test_media_without_text_in_all_dialogs(self):
        self.probe("mediaScopes")

    def test_photo_caption_in_encrypted_v2_and_reopened_chat(self):
        for case in ("photoCaption", "photoCaptionNone", "photoCaptionMax",
                     "photoCaptionTooLong", "photoCaptionLegacy"):
            with self.subTest(case=case):
                self.probe(case)

    def test_media_protections_and_cache_miss(self):
        self.probe("mediaExclusions")

    def test_media_redelivery(self):
        self.probe("mediaRepeat")

    def test_native_cache_removed_before_ui_and_io(self):
        self.probe("nativeCleanup")

    def test_media_miss_is_visible(self):
        self.probe("mediaNotice")

    def test_media_saved_before_and_after_native_ui_removal(self):
        self.probe("mediaPage")

    def test_media_permission_changes_before_read_close_handles(self):
        self.probe("mediaAbort")

    def test_media_protection_before_and_after_commit(self):
        for case in ("mediaBeforeUI", "mediaBeforeDB", "mediaAfterUI", "mediaAfterDB",
                     "mediaAfterPrior", "mediaQueueOrder"):
            with self.subTest(case=case):
                self.probe(case)

    def test_media_real_vault_cleanup(self):
        self.probe("mediaCleanup")

    def test_media_marker_failure(self):
        self.probe("mediaMarkerFailure")

    def test_media_timeout_before_and_after_marker_commit(self):
        for case in ("attachmentAllow", "markerAllow", "markerRestart", "attachmentDeny",
                     "markerPrior", "attachmentDelete", "markerRange", "markerExpire"):
            with self.subTest(case=case):
                self.probe(case)

    def test_media_partial_cleanup(self):
        for scope in ("Dialog", "Range", "Ids"):
            with self.subTest(scope=scope):
                self.probe("mediaPartial" + scope)

    def test_media_only_sql(self):
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        storage, = tools["patched_sources"]("TMessagesProj/src/main/java/org/telegram/messenger/MessagesStorage.java")
        ddl = re.search(r'executeFast\("(CREATE TABLE messages_v2\([^"]+\))"\)', storage).group(1)
        with tempfile.TemporaryDirectory(dir=self.root) as work:
            lines = subprocess.check_output([self.jdk / "java", "-cp", self.root, "org.fluxgram.ui.RecallProbe",
                                             "mediaSql"], text=True, cwd=work, timeout=30).splitlines()
        queries = [line for line in lines if line.startswith("SELECT mid,uid,data")]
        self.assertEqual(len(queries), 2)
        with closing(sqlite3.connect(":memory:")) as db:
            db.execute(ddl)
            for peer, channel in ((72, 0), (-80, 0), (-82, 82), (-83, 83)):
                db.execute("INSERT INTO messages_v2(mid,uid,data,is_channel,out,ttl,send_state,date)"
                           " VALUES(20,?,?,?,0,0,0,101)", (peer, b"sample", channel))
            self.assertEqual({r[1] for r in db.execute(queries[0])}, {72, -80})
            self.assertEqual({r[1] for r in db.execute(queries[1])}, {-82})
            db.execute("UPDATE messages_v2 SET ttl=1")
            for query in queries:
                self.assertEqual(db.execute(query).fetchall(), [])

    def test_sql_with_real_channel_ids(self):
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        storage, message = tools["patched_sources"](
            "TMessagesProj/src/main/java/org/telegram/messenger/MessagesStorage.java",
            "TMessagesProj/src/main/java/org/telegram/messenger/MessageObject.java")
        self.assertIn("bindLong(16, MessageObject.getChannelId(message))", storage)
        self.assertIn("return message.peer_id.channel_id;", message[message.index("static long getChannelId("):])
        ddl = re.search(r'executeFast\("(CREATE TABLE messages_v2\([^"]+\))"\)', storage).group(1)
        with tempfile.TemporaryDirectory(dir=self.root) as work:
            lines = subprocess.check_output([self.jdk / "java", "-cp", self.root, "org.fluxgram.ui.RecallProbe",
                                             "sql"], text=True, cwd=work, timeout=30).splitlines()
        queries = [line for line in lines if line.startswith("SELECT mid,uid,data")]
        self.assertEqual(len(queries), 4)
        with closing(sqlite3.connect(":memory:")) as db:
            db.execute(ddl)
            for uid, channel in ((72, 0), (-80, 0), (-81, 81), (-82, 82), (-3000000001, 3000000001)):
                db.execute("INSERT INTO messages_v2(mid,uid,data,is_channel,out,ttl,send_state,date)"
                           " VALUES(20,?,?,?,0,0,0,101)", (uid, b"sample", channel))
            for query, uid in zip(queries, (-80, -81, -82, -3000000001)):
                with self.subTest(dialog=uid):
                    self.assertEqual(db.execute(query).fetchall(), [(20, uid, b"sample")])
                    db.execute("UPDATE messages_v2 SET ttl=1 WHERE uid=?", (uid,))
                    self.assertEqual(db.execute(query).fetchall(), [])

    def test_exclusions(self):
        self.probe("eligibility")

    def test_switch_capture_reopen_cleanup_and_logout(self):
        self.probe("lifecycle")

    def test_account_isolation_and_reconstruction(self):
        self.probe("accounts")

    def test_range_with_unreadable_record(self):
        self.probe("range")

    def test_range_with_inaccessible_parent(self):
        self.probe("blockedRange")

    def test_missing_key_and_failed_write(self):
        self.probe("storage")

    def test_batch_write_failure_isolation(self):
        for scenario in ("oneFailure", "twoFailures", "loginChange"):
            with self.subTest(scenario=scenario):
                self.probe(scenario)

    def test_commit_failure_preserves_existing_switches_and_state(self):
        for scenario in ("commitFailEnable", "commitFailFirst", "commitFailDisable", "commitFailClear"):
            with self.subTest(scenario=scenario):
                self.probe(scenario)


class RecallBindings(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        layers = tools["LAYERS"]
        layer = "recall-history"
        if os.getenv("ILLGRAM_RECALL_BASELINE") == "1":
            layers["CORE"] = tuple(p for p in layers["CORE"] if p != layer)
        elif layer not in layers["CORE"]:
            layers["CORE"] += (layer,)
        patched_sources = tools["patched_sources"]
        prefix = "TMessagesProj/src/main/java/org/telegram/"
        cls.controller, cls.config, cls.app, cls.storage, cls.chat = patched_sources(
            *(prefix + name + ".java" for name in ("messenger/MessagesController", "messenger/UserConfig",
                                                  "messenger/ApplicationLoader", "messenger/MessagesStorage",
                                                  "ui/ChatActivity")))

    def ordered(self, source, *pieces):
        offset = 0
        for piece in pieces:
            index = source.find(piece, offset)
            self.assertGreaterEqual(index, 0, piece)
            offset = index + len(piece)

    def test_remote_delete_and_cleanup_hooks(self):
        marker = "new org.telegram.ui.PrivateRecalls.RemoteIds()"
        self.assertEqual(self.controller.count(marker), 1)
        self.ordered(self.controller, "baseUpdate instanceof TL_update.TL_updateDeleteMessages)", marker,
                     "deletedMessages.put(0, arrayList)", "arrayList.addAll(update.messages)",
                     "PrivateRecalls.beforeDeletion(currentAccount, deletedMessages.get(0)",
                     "updatesOnMainThreadFinal, finalMessageActionNoForwardsToggles",
                     "postNotificationName(NotificationCenter.messagesDeleted, arrayList, -dialogId, false)",
                     "markMessagesAsDeleted(key, arrayList, false, !keepFiles, 0, 0)")
        self.ordered(self.controller, "PrivateRecalls.remove(currentAccount, did, null)",
                     "deleteDialog(did, 1, onlyHistory,", "new org.telegram.ui.PrivateRecalls.RangeRemoval(currentAccount, dialogId,",
                     "sendRequest(req,", "error == null && removal.sameAccount()", "removal.run();",
                     "markMessagesAsDeleted(dialogId, dbMessages,")
        start = self.config.index("public void clearConfig() {")
        clear = self.config[start:self.config.index("\n    }", start)]
        # 撤回清理必须先于账号退出和两项清空操作，账号归零与清偏好之间不约束顺序。
        logout = "RecallSettings.logout(currentAccount);"
        preferences = "getPreferences().edit().clear().apply();"
        self.ordered(clear, logout, "AccountRoute.logout(currentAccount);")
        self.ordered(clear, logout, "clientUserId = 0;")
        self.ordered(clear, logout, preferences)
        self.ordered(clear, preferences, "AccountRoute.logoutSaved(currentAccount);")
        self.ordered(self.app, "RecallSettings.show(page)", "if (isApprovalMainProcess(applicationContext))",
                     "RecallSettings.resumeCleanup()")
        self.ordered(self.chat, "public void onResume()", "AndroidUtilities.runOnUIThread(mgGhost::prime)")
        self.ordered(self.chat, "mgGhost.accept(markAsDeletedMessages, messages, channelId, movedToScheduled)",
                     "processDeletedMessages(markAsDeletedMessages, channelId, sent,", "if (localText) mgGhost.inject();")
        self.assertIn("if (longpress) mgGhost.confirmRemove(message)", self.chat)

    def test_group_channel_and_edit_hooks(self):
        self.ordered(self.controller, "baseUpdate instanceof TL_update.TL_updateDeleteChannelMessages)",
                     "long dialogId = -update.channel_id;", "new org.telegram.ui.PrivateRecalls.RemoteIds(dialogId)",
                     "deletedMessages.put(dialogId, arrayList)", "arrayList.addAll(update.messages)",
                     "PrivateRecalls.beforeEdits(currentAccount, editingMessages.keyAt(b)",
                     "putMessages(messagesRes, editingMessages.keyAt(b)",
                     "PrivateRecalls.beforeDeletion(currentAccount, deletedMessages.valueAt(a)",
                     "markMessagesAsDeleted(key, arrayList, false, !keepFiles, 0, 0)")
        self.assertIn("PrivateRecalls.remove(currentAccount, dialogId, messages)", self.controller)
        self.assertIn("mgGhost.showHistory(selectedObject)", self.chat)
        self.assertIn("mgGhost.canShowHistory(selectedObject)", self.chat)
        self.ordered(self.controller, "clearHistoryMessages.put(dialogId, update.available_min_id)",
                     "PrivateRecalls.restrictHistory(currentAccount, dialogId, update.available_min_id)",
                     "PrivateRecalls.beforeEdits(currentAccount", "PrivateRecalls.beforeDeletion(currentAccount")
        self.ordered(self.controller, "baseUpdate instanceof TL_update.TL_updateChat",
                     "updatesOnMainThread.add(baseUpdate)",
                     "PrivateRecalls.beforeEdits(currentAccount, editingMessages.keyAt(b)",
                     "updatesOnMainThread, messageActionNoForwardsToggles",
                     "PrivateRecalls.beforeDeletion(currentAccount, deletedMessages.get(0)",
                     "updatesOnMainThreadFinal, finalMessageActionNoForwardsToggles")
        self.assertIn("PrivateRecalls.restrictHistory(currentAccount, -chatFull.id, chatFull.available_min_id)", self.chat)

    def test_cache_selection(self):
        # Exercise the actual SQL against the pinned schema and one synthetic row per case.
        ddl = re.search(r'executeFast\("(CREATE TABLE messages_v2\([^"]+\))"\)', self.storage)
        reader = (HOST_UI / "PrivateRecalls.java").read_text(encoding="utf-8")
        query = re.search(r'return\s+("SELECT mid,uid,data FROM messages_v2[^;]+?);', reader)
        tokens = [piece.strip() for piece in query.group(1).split("+")]
        self.assertEqual([t for t in tokens if not re.fullmatch(r'"[^"]+"', t)], ["keys", "s.since"])
        values = {"keys": "20,21", "s.since": "100"}
        sql = "".join(values.get(t, t[1:-1]) for t in tokens)
        base = dict(mid=20, uid=42, data=b"sample", is_channel=0, out=0, ttl=0, send_state=0, date=101)
        with closing(sqlite3.connect(":memory:")) as db:
            db.execute(ddl.group(1))
            for changes in ({}, dict(mid=21), dict(mid=22), dict(uid=0), dict(uid=-42), dict(uid=1 << 62),
                            dict(is_channel=1), dict(out=1), dict(ttl=7), dict(send_state=1),
                            dict(date=99), dict(date=100)):
                with self.subTest(changes=changes):
                    row = dict(base, **changes)
                    db.execute("DELETE FROM messages_v2")
                    db.execute(f"INSERT INTO messages_v2({','.join(base)}) VALUES(?,?,?,?,?,?,?,?)",
                               tuple(row.values()))
                    expected = [(row["mid"], 42, b"sample")] if changes in ({}, dict(mid=21)) else []
                    self.assertEqual(db.execute(sql).fetchall(), expected)
