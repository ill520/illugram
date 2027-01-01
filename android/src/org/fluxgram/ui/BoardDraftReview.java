// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import android.content.DialogInterface;
import android.text.TextUtils;
import java.util.*;
import org.fluxgram.core.Desk;
import org.fluxgram.core.Desk.Chat;

/** 审核、清空和交接都针对同一份草稿快照。交接仅填入编辑器。 */
final class BoardDraftReview {
  private final Board board;
  private final Desk desk;
  private final Board.Host host;

  BoardDraftReview(Board board, Desk desk, Board.Host host) {
    this.board = board;
    this.desk = desk;
    this.host = host;
  }

  void clear(long owner) {
    List<Desk.Draft> selected = new ArrayList<>();
    Set<String> labels = new LinkedHashSet<>();
    for (Chat c : desk.chats()) {
      if (owner != 0 && c.owner != owner) continue;
      if (!host.currentAccount(c)) continue;
      Desk.Draft d = desk.pending(c);
      if (d != null) {
        selected.add(d);
        labels.add(c.account);
      }
    }
    if (selected.isEmpty()) {
      board.toast(UiText.pick("所选账号没有已加载的草稿", "No loaded drafts for the selected account"));
      return;
    }
    board.showDraftDialog(
        board.dialog()
            .setTitle(UiText.pick("清空已加载的 ", "Clear loaded drafts (") + selected.size() + UiText.pick(" 条草稿？", ")?"))
            .setMessage(TextUtils.join("、", labels))
            .setNegativeButton(UiText.pick("取消", "Cancel"), null)
            .setPositiveButton(
                UiText.pick("清空", "Clear"),
                (dialog, index) -> {
                  if (!board.activeDialog(dialog)) return;
                  // Validate the whole selection before deleting any item on this UI turn.
                  for (Desk.Draft d : selected) {
                    if (!host.currentAccount(d.target) || !desk.current(d.target)
                        || desk.pending(d.target) != d) {
                      board.toast(UiText.pick("账号或草稿已变化，未执行清空，请重新核对", "Account or draft changed. Nothing cleared. Check again."));
                      board.changed();
                      return;
                    }
                  }
                  for (Desk.Draft d : selected) desk.discard(d);
                  board.changed();
                }));
  }

  void review(Desk.Draft draft) {
    if (draft == null) return;
    Chat c = draft.target;
    if (!host.currentAccount(c)) {
      board.toast(UiText.pick("仅可审核当前账号的草稿", "You can only review drafts for this account"));
      return;
    }
    board.showDraftDialog(
        board.dialog()
            .setTitle(UiText.pick("审核回复", "Review reply"))
            .setMessage(
                UiText.pick("账号  ", "Account: ")
                    + c.account
                    + UiText.pick("\n聊天  ", "\nChat: ")
                    + c.title
                    + "\n\n"
                    + draft.text
                    + (host.nativeEditor()
                        ? UiText.pick("\n\n审核后仍需单独确认填入。Telegram 草稿可能跨设备同步。", "\n\nYou’ll confirm separately before insertion. Telegram may sync drafts across devices.")
                        : UiText.pick("\n\n离线编辑器不会发送消息。", "\n\nThe offline editor won’t send messages.")))
            .setNeutralButton(
                UiText.pick("丢弃", "Discard"),
                (d, i) -> {
                  if (!board.activeDialog(d)) return;
                  if (!host.currentAccount(c)) {
                    board.toast(UiText.pick("账号已切换，未丢弃草稿", "Account changed. Draft kept."));
                    return;
                  }
                  if (!desk.current(c) || desk.pending(c) != draft) {
                    board.toast(UiText.pick("聊天或草稿已变化，未丢弃，请重新核对", "Chat or draft changed. Draft kept. Check again."));
                    board.changed();
                    return;
                  }
                  desk.discard(draft);
                  board.changed();
                })
            .setNegativeButton(UiText.pick("取消", "Cancel"), null)
            .setPositiveButton(
                host.nativeEditor() ? UiText.pick("审核通过", "Approve") : UiText.pick("填入编辑器", "Insert in editor"),
                (d, i) -> {
                  if (!board.activeDialog(d)) return;
                  if (!host.nativeEditor()) {
                    handoff(d, draft);
                    return;
                  }
                  if (!host.currentAccount(c)
                      || !desk.writable(c)
                      || desk.pending(c) != draft
                      || !host.acceptsDraft(c)) {
                    board.toast(UiText.pick("账号、权限或草稿已变化，请重新审核", "Account, permissions or draft changed. Review again."));
                    board.changed();
                    return;
                  }
                  board.showDraftDialog(
                      board.dialog()
                          .setTitle(UiText.pick("填入 Telegram 输入框？", "Insert into Telegram?"))
                          .setMessage(
                              c.account
                                  + " / "
                                  + c.title
                                  + UiText.pick("\n\n填入后，Telegram 可能把草稿同步到其他设备。文字含网址时还可能联网生成链接预览。消息仍需手动发送。", "\n\nTelegram may sync this draft across devices and load link previews online. You still need to send the message yourself."))
                          .setNegativeButton(UiText.pick("暂不填入", "Not now"), null)
                          .setPositiveButton(UiText.pick("填入编辑器", "Insert in editor"),
                              (dd, ii) -> handoff(dd, draft)));
                }));
  }

  private void handoff(DialogInterface dialog, Desk.Draft draft) {
    if (!board.dismissActiveDialog(dialog)) return;
    if (!host.acceptsDraft(draft.target)) {
      board.toast(UiText.pick("账号、权限或话题已变化，未填入", "Account, permissions or topic changed. Nothing inserted."));
      return;
    }
    if (host.existingDraft(draft.target)) {
      board.toast(UiText.pick("原聊天已有草稿，请先处理原草稿", "Review the existing draft in the original chat first"));
      return;
    }
    Desk.Result result = desk.handoff(draft, host::open);
    if (result == Desk.Result.INVALID) board.toast(UiText.pick("草稿或授权已失效，请刷新", "Draft or access expired. Refresh."));
    if (result == Desk.Result.FAILED)
      board.toast(desk.pending(draft.target) == draft
          ? UiText.pick("未确认填入，草稿仍待审批", "Insertion unconfirmed. Draft still awaiting review.") : UiText.pick("未确认填入，草稿已失效或变更，请重新核对", "Insertion unconfirmed. Draft expired or changed. Check again."));
    if (result == Desk.Result.CLEANUP_FAILED) board.toast(UiText.pick("已打开聊天，但未能确认清除原草稿，请核对", "Chat opened. Check whether the original draft was cleared."));
    board.changed();
  }
}
