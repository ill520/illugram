// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.fluxgram.core.Desk;
import org.fluxgram.core.DraftBook;
import org.fluxgram.core.Guard;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.ChatActivityEnterView;

/** No Android runtime, Telegram client, account or network. */
public final class FluxPolicyTest {
  private static final long PERSON = 9007199254740993L;
  private static final long GROUP = -4294967297L;
  private static int checks;

  private static void check(boolean ok, String why) {
    if (!ok) throw new AssertionError(why);
    checks++;
  }

  private static void visibility() {
    TLRPC.User u = new TLRPC.User();
    TLRPC.Chat g = new TLRPC.Chat();
    u.id = PERSON;
    g.id = -GROUP;
    check(FluxPolicy.visible(null, null), "unloaded metadata may have a placeholder");
    check(FluxPolicy.visible(u, null), "regular person");
    check(FluxPolicy.visible(null, g), "regular group");
    u.deleted = true;
    check(!FluxPolicy.visible(u, null), "deleted user");
    check(!FluxPolicy.draft(PERSON, u, null, false), "deleted recipient");
    u.deleted = false;
    u.restriction_reason.add(new TLRPC.RestrictionReason());
    check(!FluxPolicy.visible(u, null), "restricted user");
    check(!FluxPolicy.draft(PERSON, u, null, false), "restricted recipient");
    g.left = true;
    check(!FluxPolicy.visible(null, g), "left group");
    check(!FluxPolicy.draft(GROUP, null, g, false), "left group recipient");
    g.left = false;
    g.restriction_reason.add(new TLRPC.RestrictionReason());
    check(!FluxPolicy.visible(null, g), "restricted group");
    check(!FluxPolicy.draft(GROUP, null, g, false), "restricted group recipient");
  }

  private static void preview() {
    MessageObject msg = new MessageObject();
    check(FluxPolicy.preview(PERSON, msg), "plain direct message");
    check(FluxPolicy.preview(GROUP, msg), "plain group message");
    check(!FluxPolicy.preview(PERSON, null), "missing message");
    long secretId = (1L << 62) | 723L;
    check(!FluxPolicy.preview(secretId, msg), "secret dialog");
    check(!FluxPolicy.draft(secretId, new TLRPC.User(), null, false), "secret draft");
    msg.messageOwner.action = new TLRPC.MessageAction();
    check(!FluxPolicy.preview(GROUP, msg), "pinned service message");
    msg.messageOwner.action = null;
    msg.spoiler = true;
    check(!FluxPolicy.preview(GROUP, msg), "media spoiler");
    msg.spoiler = false;
    msg.messageOwner.ttl = 1;
    check(!FluxPolicy.preview(GROUP, msg), "TTL field");
    msg.messageOwner.ttl = 0;
    msg.messageOwner.ttl_period = 30;
    check(!FluxPolicy.preview(GROUP, msg), "chat auto-delete");
    msg.messageOwner.ttl_period = 0;
    // 设置之前的旧消息自身没有定时字段，会话级设置仍须拦截，关闭后恢复。
    TLRPC.Dialog dialog = new TLRPC.Dialog();
    TLRPC.UserFull person = new TLRPC.UserFull();
    TLRPC.ChatFull group = new TLRPC.ChatFull();
    check(FluxPolicy.preview(GROUP, msg), "旧消息自身没有定时字段");
    check(!FluxPolicy.restricted(PERSON, dialog, person, null), "普通私聊");
    check(!FluxPolicy.restricted(GROUP, dialog, null, group), "普通群");
    check(!FluxPolicy.restricted(GROUP, dialog, null, null), "群资料未加载时以会话为准");
    dialog.ttl_period = 86400;
    check(FluxPolicy.restricted(PERSON, dialog, person, null), "私聊会话自动销毁");
    check(FluxPolicy.restricted(GROUP, dialog, null, null), "群会话自动销毁");
    dialog.ttl_period = 0;
    person.ttl_period = 86400;
    check(FluxPolicy.restricted(PERSON, dialog, person, null), "对方资料自动销毁");
    person.ttl_period = 0;
    group.ttl_period = 86400;
    check(FluxPolicy.restricted(GROUP, dialog, null, group), "群资料自动销毁");
    group.ttl_period = 0;
    check(!FluxPolicy.restricted(PERSON, dialog, person, null), "私聊关闭后恢复");
    check(!FluxPolicy.restricted(GROUP, dialog, null, group), "群关闭后恢复");
    check(FluxPolicy.restricted(777000L, dialog, person, null), "服务号始终不允许");
    msg.messageOwner.destroyTime = 1;
    check(!FluxPolicy.preview(GROUP, msg), "destruction time");
    msg.messageOwner.destroyTime = 0;
    msg.messageOwner.destroyTimeMillis = 1L;
    check(!FluxPolicy.preview(GROUP, msg), "millisecond destruction time");
    msg.messageOwner.destroyTimeMillis = 0;
    msg.messageOwner.expire_date = 1;
    check(!FluxPolicy.preview(GROUP, msg), "expiring message");
    msg.messageOwner.expire_date = 0;
    msg.messageOwner.media = new TLRPC.MessageMedia();
    msg.messageOwner.media.ttl_seconds = Integer.MAX_VALUE;
    check(!FluxPolicy.preview(GROUP, msg), "view-once media");
    msg.messageOwner.media.ttl_seconds = 1;
    check(!FluxPolicy.preview(GROUP, msg), "timed media");
    msg.messageOwner.media.ttl_seconds = 0;
    check(FluxPolicy.preview(GROUP, msg), "normal media unaffected");
    msg.messageOwner.noforwards = true;
    check(!FluxPolicy.preview(GROUP, msg), "restricted forwarding");
    msg.messageOwner.noforwards = false;
    msg.secret = true;
    check(!FluxPolicy.preview(GROUP, msg), "secret message");
    msg.secret = false;
    msg.secretMedia = true;
    check(!FluxPolicy.preview(GROUP, msg), "secret media");
    msg.secretMedia = false;
    msg.ephemeral = true;
    check(!FluxPolicy.preview(GROUP, msg), "ephemeral");
    msg.ephemeral = false;
    msg.isRestrictedMessage = true;
    check(!FluxPolicy.preview(PERSON, msg), "restricted message");
    msg.isRestrictedMessage = false;
    msg.hidden = true;
    check(!FluxPolicy.preview(GROUP, msg), "hidden sensitive content");
    msg.hidden = false;
    msg.messageOwner.restriction_reason.add(new TLRPC.RestrictionReason());
    check(!FluxPolicy.preview(GROUP, msg), "raw restriction before UI state loads");
    msg.messageOwner.restriction_reason.clear();
    msg.messageOwner.entities.add(new TLRPC.MessageEntity());
    check(FluxPolicy.preview(PERSON, msg), "ordinary inline entity");
    msg.messageOwner.entities.add(new TLRPC.TL_messageEntitySpoiler());
    msg.messageOwner.entities.add(new TLRPC.MessageEntity());
    check(!FluxPolicy.preview(GROUP, msg), "spoiler between ordinary entities");
    msg.messageOwner = null;
    check(!FluxPolicy.preview(GROUP, msg), "missing underlying message");
  }

  private static void destinations() {
    TLRPC.User u = new TLRPC.User();
    TLRPC.Chat g = new TLRPC.Chat();
    u.id = PERSON;
    g.id = -GROUP;
    for (long id : new long[] {777000L, 333000L, 42777L, UserObject.VERIFY, UserObject.OAUTH}) {
      check(!FluxPolicy.preview(id, new MessageObject()), "service text exposed for " + id);
      check(!FluxPolicy.draft(id, u, null, false), "service recipient " + id);
    }
    check(FluxPolicy.preview(-777000L, new MessageObject()), "signed group ID is distinct");
    check(FluxPolicy.draft(PERSON, u, null, false), "normal recipient");
    u.id = PERSON + (1L << 32);
    check(!FluxPolicy.draft(PERSON, u, null, false), "different user with same low bits");
    u.id = PERSON;
    g.id = -GROUP + (1L << 32);
    check(!FluxPolicy.draft(GROUP, null, g, false), "different group with same low bits");
    g.id = -GROUP;
    check(!FluxPolicy.draft(PERSON, u, null, true), "blocked private recipient");
    check(!FluxPolicy.visible(new TLRPC.TL_userEmpty(), null), "empty peer");
    check(!FluxPolicy.visible(new TLRPC.TL_userDeleted_old2(), null), "legacy deletion");
    for (long id : new long[] {708513L, 1271266957L}) {
      u.id = id;
      check(!FluxPolicy.draft(id, u, null, false), "read-only Replies peer");
    }
    u.id = PERSON;
    check(FluxPolicy.draft(PERSON, u, null, false), "unblocked recipient");
    u.bot_forum_view = true;
    check(!FluxPolicy.draft(PERSON, u, null, false), "bot topic missing");
    u.bot_forum_view = false;
    check(FluxPolicy.draft(GROUP, null, g, false), "normal group");
    check(!FluxPolicy.draft(0, u, g, false), "zero is not a dialog");
    check(!FluxPolicy.draft(PERSON, null, null, false), "unknown user");
    check(!FluxPolicy.draft(GROUP, null, null, false), "unknown group");
    check(!FluxPolicy.draft(PERSON, null, g, false), "group cannot satisfy user lookup");
    check(!FluxPolicy.draft(GROUP, u, null, false), "user cannot satisfy group lookup");
    g.forum = true;
    check(!FluxPolicy.draft(GROUP, null, g, false), "thread missing from forum");
    g.forum = false;
    g.monoforum = true;
    check(!FluxPolicy.draft(GROUP, null, g, false), "thread missing from monoforum");
    g.monoforum = false;
    g.writable = false;
    check(!FluxPolicy.draft(GROUP, null, g, false), "read-only group");
    g.writable = true;
    g.plainAllowed = false;
    check(!FluxPolicy.draft(GROUP, null, g, false), "plain text muted independently of write access");
    g.plainAllowed = true;
    check(FluxPolicy.draft(GROUP, null, g, false), "re-evaluate current permissions");
  }

  private static void editor() {
    MediaDataController data = new MediaDataController();
    data.dialog = PERSON;
    check(!FluxPolicy.occupied(data, PERSON), "blank editor");
    data.voice = new MediaDataController.DraftVoice();
    check(FluxPolicy.occupied(data, PERSON), "voice draft alone must survive");
    check(!FluxPolicy.occupied(data, GROUP), "other dialog");
    check(!FluxPolicy.occupied(new MediaDataController(), PERSON), "other account");
    data.topic = 11;
    check(!FluxPolicy.occupied(data, PERSON), "separate thread");
    data.topic = 0;
    data.text = new TLRPC.DraftMessage();
    check(FluxPolicy.occupied(data, PERSON), "both drafts");
    data.voice = null;
    check(FluxPolicy.occupied(data, PERSON), "text draft only");
    for (String value : new String[] {
      "@gif draft", "@name_2 payload\nnext", "@username ", "@examplebot",
      "@examplebot\n", "  \n@gif private", "@gif  ", "@gif 发票"
    }) check(FluxPolicy.inlineQuery(value), "possible inline bot query");
    for (String value : new String[] {
      null, "", "@", "@t", "@ot", "@alice", "写给 @alice 的留言",
      "@alice, 确认收到", "user@example.com", "文末换行\n", "第一行\n@gif payload"
    }) check(!FluxPolicy.inlineQuery(value), "ordinary editor text");
  }

  private static void transfer() {
    ChatActivity next = new ChatActivity();
    next.account = 1;
    next.dialog = GROUP;
    check(!FluxPolicy.atTarget(next, 1, GROUP), "failed presentation");
    next.parent = new ChatActivity.Layout();
    next.parent.top = new ChatActivity();
    next.parent.top.account = 1;
    next.parent.top.dialog = GROUP;
    check(!FluxPolicy.atTarget(next, 1, GROUP), "another instance at the top");
    next.parent.top = next;
    check(FluxPolicy.atTarget(next, 1, GROUP), "target at top after tablet redirection");
    check(!FluxPolicy.atTarget(next, 0, GROUP), "different account");
    check(!FluxPolicy.atTarget(next, 1, PERSON), "different dialog");

    String draft = "  第一行\n第二行\n";
    check(!FluxPolicy.fill(null, draft), "editor missing");
    ChatActivityEnterView editor = new ChatActivityEnterView();
    editor.field.shown = false;
    check(!FluxPolicy.fill(editor, draft), "hidden field");
    editor.field.shown = true;
    editor.field.enabled = false;
    check(!FluxPolicy.fill(editor, draft), "disabled field");
    editor.field.enabled = true;
    editor.editing = true;
    check(!FluxPolicy.fill(editor, draft), "editing an earlier message");
    editor.editing = false;
    editor.rich = true;
    check(!FluxPolicy.fill(editor, draft), "rich draft in progress");
    editor.rich = false;
    editor.recording = true;
    check(!FluxPolicy.fill(editor, draft), "recording in progress");
    editor.recording = false;
    editor.media = true;
    check(!FluxPolicy.fill(editor, draft), "recorded audio or video ready");
    editor.media = false;
    editor.text = "other draft";
    check(!FluxPolicy.fill(editor, draft) && "other draft".equals(editor.text), "native editor wins");
    editor.text = null;
    check(!FluxPolicy.fill(editor, "@gif private query"), "no inline request");
    check(editor.writes == 0, "do not touch rejected editor");
    check(FluxPolicy.fill(editor, draft), "verified exact contents");
    check(draft.contentEquals(editor.text) && editor.writes == 1, "preserve newlines and spaces");
    check(!FluxPolicy.fill(editor, draft) && editor.writes == 1, "never write twice");
    ChatActivityEnterView altered =
        new ChatActivityEnterView() {
          @Override
          public void setFieldText(CharSequence value) {
            text = value.toString().trim();
          }
        };
    check(!FluxPolicy.fill(altered, draft), "cannot confirm an edited value");
    altered.field = null;
    check(!FluxPolicy.fill(altered, draft), "detached field");
  }

  private static final class Local implements Desk.Settings, DraftBook.Storage {
    final Map<String, byte[]> saved = new HashMap<>();
    final Map<String, Integer> modes = new HashMap<>();
    long now = 1000L;

    public int mode(String key) { return modes.getOrDefault(key, 0); }
    public void mode(String key, int value) { modes.put(key, value); }
    public boolean marked(String key) { return false; }
    public void mark(String key, boolean value) { throw new AssertionError(); }
    public byte[] read(String key) { return saved.get(key); }
    public void write(String key, byte[] value) { saved.put(key, value); }
    public void remove(String key) { saved.remove(key); }
  }

  private static Desk.Chat row(long owner, int slot) {
    return new Desk.Chat(owner, slot, GROUP, 1, "name", "group", "", 0, 0, false, false, 1, true);
  }

  private static void approval() {
    Local local = new Local();
    Desk desk = new Desk(local, new DraftBook(local, () -> local.now));
    Desk.Chat c = row(PERSON, 0), test = row(-PERSON, 1);
    List<Desk.Chat> rows = List.of(c, test);
    desk.replace(rows, PERSON);
    desk.level(c, Guard.Level.REVIEW);
    check(desk.propose(c, "original"), "review submitted");
    Desk.Draft initial = desk.pending(c);
    ChatActivity next = new ChatActivity();
    next.parent = new ChatActivity.Layout();
    next.parent.top = next;
    next.account = 0;
    next.dialog = GROUP;
    ChatActivityEnterView editor = new ChatActivityEnterView();
    check(FluxPolicy.reviewed(desk, c, "altered") == null, "unreviewed text");
    check(FluxPolicy.reviewed(desk, test, initial.text) == null, "other backend");
    check(desk.handoff(initial, (chat, text) -> {
      Desk.Draft approved = FluxPolicy.reviewed(desk, chat, text);
      check(approved == initial, "capture reviewed revision before navigation");
      check(desk.propose(c, "second") && desk.propose(c, text), "same text, newer revision");
      return FluxPolicy.fillReviewed(desk, approved, next, editor);
    }) == Desk.Result.FAILED, "revision changed while presenting");
    Desk.Draft latest = desk.pending(c);
    check(latest != initial && latest.text.equals(initial.text), "replacement remains pending");
    next.account = 1;
    check(!FluxPolicy.fillReviewed(desk, latest, next, editor), "another slot opened same group");
    next.account = 0;
    next.dialog = GROUP + (1L << 32);
    check(!FluxPolicy.fillReviewed(desk, latest, next, editor), "another chat opened");
    next.dialog = GROUP;
    desk.replace(List.of(row(-PERSON, 0)), -PERSON);
    check(!FluxPolicy.fillReviewed(desk, latest, next, editor), "same slot reassigned");
    desk.replace(rows, PERSON);
    check(!FluxPolicy.fillReviewed(desk, latest, next, editor), "old callback after switching back");
    check(desk.handoff(desk.pending(c), (chat, text) -> {
      Desk.Draft approved = FluxPolicy.reviewed(desk, chat, text);
      local.now += DraftBook.TTL;
      return FluxPolicy.fillReviewed(desk, approved, next, editor);
    }) == Desk.Result.FAILED, "expired while presenting");
    check(editor.writes == 0 && desk.pending(c) == null, "all stale callbacks rejected");
    check(desk.propose(c, "confirmed"), "fresh approval");
    check(desk.handoff(desk.pending(c), (chat, text) ->
        FluxPolicy.fillReviewed(desk, FluxPolicy.reviewed(desk, chat, text), next, editor))
        == Desk.Result.OPENED, "current approval accepted");
    check(editor.writes == 1 && "confirmed".contentEquals(editor.text)
        && desk.pending(c) == null && local.saved.isEmpty(), "consume exactly once");
  }

  public static void main(String[] args) {
    visibility();
    preview();
    destinations();
    editor();
    transfer();
    approval();
    System.out.println("FluxPolicy OK (" + checks + " checks, simulated Telegram API)");
  }
}
