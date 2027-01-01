// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import org.fluxgram.core.Desk;
import org.fluxgram.core.Desk.Chat;

/** 私有输入、回复模板与草稿恢复。每次实际写入前检查当前账号、目标和授权。 */
final class BoardDraftComposer {
  private final Board board;
  private final Context ctx;
  private final Desk desk;
  private final Board.Host host;
  private final boolean dark;
  private final int ink, sub, bg;
  private AlertDialog recoveryPrompt;

  BoardDraftComposer(Board board, Desk desk, Board.Host host, boolean dark, int ink, int sub, int bg) {
    this.board = board;
    this.ctx = board.getContext();
    this.desk = desk;
    this.host = host;
    this.dark = dark;
    this.ink = ink;
    this.sub = sub;
    this.bg = bg;
  }

  void dismissRecovery() {
    if (recoveryPrompt != null) {
      recoveryPrompt.dismiss();
      recoveryPrompt = null;
    }
  }

  boolean offerRecovery(Chat c, AlertDialog form) {
    if (recoveryPrompt != null || !host.nativeEditor() || !board.canToggleTodo(c)) return false;
    final long revision = desk.accessRevision(), filterOwner = board.accountFilter();
    Board.Recovery request = host.draftRecovery(c);
    if (request == null) return false;
    ReplyTemplates.Valid valid = () -> revision == desk.accessRevision()
        && filterOwner == board.accountFilter() && board.canToggleTodo(c)
        && (form == null ? !board.hasActiveDialog()
            : board.activeDialog(form) && desk.writable(c) && host.acceptsDraft(c));
    boolean deletable = request.canDelete();
    AlertDialog.Builder builder = board.dialog()
        .setTitle(UiText.pick("旧草稿无法读取", "Can’t read older drafts"))
        .setMessage(UiText.pick("本机缺少旧草稿密钥。可以为当前账号启用新草稿库。旧文件会加密保留，", "The key for older drafts is missing. You can start new storage for this account. Older files stay encrypted. ")
            + UiText.pick("不会删除或转入新库，也不会重置其他账号的密钥。", "They won’t be deleted or moved. Keys for other accounts won’t change. ")
            + (deletable ? UiText.pick("也可以删除当前账号的旧草稿并重新开始。", "You can also delete this account’s older drafts and start over. ") : "")
            + (form == null ? "" : UiText.pick("本次输入会保留，仍需你重新点「提交审核」。", "Your text will stay here. Tap “Submit for review” again to continue.")))
        .setNegativeButton(UiText.pick("取消", "Cancel"), null)
        .setPositiveButton(UiText.pick("保留原件并启用新库", "Keep originals and start new storage"), null);
    if (deletable) builder.setNeutralButton(UiText.pick("删除旧草稿并重新开始", "Delete older drafts and start over"), null);
    AlertDialog prompt = showRecovery(builder);
    onRecovery(prompt, DialogInterface.BUTTON_POSITIVE, valid, () -> {
      if (request.confirm()) {
        host.refresh();
        board.toast(form == null ? UiText.pick("已启用新草稿库，旧文件已保留", "New storage ready. Older files kept.") : UiText.pick("已保留旧文件，请核对输入后重新提交", "Older files kept. Check your text and submit again."));
      } else {
        board.toast(UiText.pick("草稿存储状态已变化，旧文件已保留。请刷新后重试。", "Draft storage changed. Older files kept. Refresh and try again."));
      }
    });
    if (deletable) onRecovery(prompt, DialogInterface.BUTTON_NEUTRAL, valid, () -> {
      AlertDialog confirm = showRecovery(board.dialog()
          .setTitle(UiText.pick("确认删除旧草稿？", "Delete older drafts?"))
          .setMessage(UiText.pick("会先启用新草稿库，再删除本机上当前账号的旧草稿，删除后无法找回。", "New storage will be enabled before permanently deleting this account’s older drafts from this device. ")
              + UiText.pick("其他账号的草稿和回复模板不受影响。", "Other accounts and reply templates won’t change."))
          .setNegativeButton(UiText.pick("取消", "Cancel"), null)
          .setPositiveButton(UiText.pick("确认删除", "Delete"), null));
      onRecovery(confirm, DialogInterface.BUTTON_POSITIVE, valid,
          () -> deleteDrafts(c, request, form != null, false));
    });
    return true;
  }

  private AlertDialog showRecovery(AlertDialog.Builder builder) {
    AlertDialog prompt = builder.create();
    recoveryPrompt = prompt;
    prompt.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    prompt.setOnDismissListener(d -> {
      if (d == recoveryPrompt) recoveryPrompt = null;
    });
    DialogStyle.show(prompt, dark);
    return prompt;
  }

  // 每个提示只接受一次点击，执行前重新核对账号、聊天和权限。
  private void onRecovery(
      AlertDialog prompt, int which, ReplyTemplates.Valid valid, Runnable action) {
    Button button = prompt.getButton(which);
    button.setFilterTouchesWhenObscured(true);
    button.setOnClickListener(v -> {
      if (prompt != recoveryPrompt || !prompt.isShowing()) return;
      recoveryPrompt = null;
      boolean allowed = prompt.getWindow().getDecorView().hasWindowFocus() && valid.active();
      prompt.dismiss();
      if (allowed) action.run();
      else board.toast(UiText.pick("账号、聊天或权限已变化，操作未执行", "Account, chat or permissions changed. No changes made."));
    });
  }

  private void deleteDrafts(Chat c, Board.Recovery request, boolean composing, boolean retry) {
    ApprovalStorage.Deletion result = request.delete();
    if (result == null) {
      board.toast(retry ? UiText.pick("账号或草稿存储已变化，剩余旧草稿没有删除", "Account or storage changed. Remaining drafts kept.")
          : UiText.pick("新草稿库未能启用，没有删除任何旧草稿。请稍后重试。", "Couldn’t enable new storage. No drafts deleted. Try again later."));
      return;
    }
    host.refresh();
    if (result.failed.isEmpty() && result.kept == 0) {
      board.toast(composing ? UiText.pick("旧草稿已删除，请核对输入后重新提交", "Older drafts deleted. Check your text and submit again.") : UiText.pick("旧草稿已删除，已启用新草稿库", "Older drafts deleted. New storage ready."));
      return;
    }
    StringBuilder message = new StringBuilder(UiText.pick("新草稿库已启用。", "New storage ready."));
    if (!result.failed.isEmpty()) {
      message.append(UiText.pick("还有 ", "Couldn’t delete ")).append(result.failed.size()).append(UiText.suffix(result.failed.size(), " 份旧草稿没有删掉：", " older draft:", " older drafts:"));
      for (long dialog : result.failed) message.append("\n· ").append(draftTitle(c, dialog));
      message.append(UiText.pick("\n新草稿不受影响，可以重试。", "\nNew drafts are unaffected. You can try again."));
    }
    if (result.kept > 0)
      message.append(UiText.pick("\n另有 ", "\nKept ")).append(result.kept)
          .append(UiText.suffix(result.kept, " 份文件无法核实归属，可能是其他账号的草稿或回复模板，已原样保留。", " file of unknown origin. It may belong to another account or contain reply templates.", " files of unknown origin. They may belong to other accounts or contain reply templates."));
    if (composing) message.append(UiText.pick("\n本次输入仍在，请核对后重新提交。", "\nYour text is still here. Check it and submit again."));
    AlertDialog.Builder builder = board.dialog()
        .setTitle(result.failed.isEmpty() ? UiText.pick("旧草稿已删除", "Older drafts deleted") : UiText.pick("部分旧草稿没有删掉", "Some older drafts couldn’t be deleted"))
        .setMessage(message)
        .setNegativeButton(UiText.pick("关闭", "Close"), null);
    if (!result.failed.isEmpty()) builder.setPositiveButton(UiText.pick("重试删除", "Retry deletion"), null);
    AlertDialog report = showRecovery(builder);
    // 新消息会刷新列表版本，重试只要求仍是同一账号的同一聊天。
    if (!result.failed.isEmpty()) onRecovery(report, DialogInterface.BUTTON_POSITIVE, () -> {
      Chat live = desk.resolve(c);
      return live != null && board.canToggleTodo(live);
    }, () -> deleteDrafts(c, request, composing, true));
  }

  private String draftTitle(Chat target, long dialog) {
    for (Chat c : desk.chats()) if (c.owner == target.owner && c.dialog == dialog) return c.title;
    return UiText.pick("不在当前列表中的聊天", "Chat outside the current list");
  }

  void compose(Chat c) {
    EditText edit = new EditText(ctx);
    edit.setHint(UiText.pick("输入待审核的回复", "Write a reply for review"));
    edit.setMinLines(2);
    edit.setMaxLines(6);
    edit.setGravity(Gravity.TOP);
    edit.setTextColor(ink);
    edit.setHintTextColor(sub);
    Board.privateInput(edit);
    // Reject the entire edit instead of submitting a clipped prefix for review.
    edit.setFilters(new InputFilter[] {
        (source, start, end, dest, from, to) -> {
          int remaining = 4096 - (dest.length() - (to - from));
          if (end - start <= remaining) return null;
          board.toast(UiText.pick("草稿最多 4096 个字符，本次输入未添加，请缩短后重试。", "Drafts can have up to 4,096 characters. Text not added. Shorten it and try again."));
          return dest.subSequence(from, to);
        }
    });
    edit.setPadding(board.dp(24), board.dp(18), board.dp(24), board.dp(18));
    edit.setBackgroundColor(bg);
    AlertDialog form =
        board.showDraftDialog(
            board.dialog()
                .setTitle(String.format(UiText.locale(), UiText.pick("起草给 %1$s 的回复", "Draft reply to %1$s"), c.title))
                .setMessage(host.nativeEditor() ? UiText.pick("离开页面或切到后台会丢失未提交的文字。草稿提交审核后才保存。模板仅存本机。", "Leaving this page or switching apps discards unsubmitted text. Submit for review to save your draft. Templates stay on this device.") : null)
                .setView(edit)
                .setNeutralButton(UiText.pick("模板", "Templates"), null)
                .setNegativeButton(UiText.pick("取消", "Cancel"), null)
                .setPositiveButton(UiText.pick("提交审核", "Submit for review"), null));
    form.getButton(DialogInterface.BUTTON_NEUTRAL)
        .setOnClickListener(
            v -> {
              ReplyTemplates.Valid valid =
                  () -> {
                    Chat target = desk.resolve(c);
                    return board.activeDialog(form)
                        && target != null
                        && desk.writable(target)
                        && host.currentAccount(target)
                        && host.acceptsDraft(target);
                  };
              if (valid.active()) ReplyTemplates.show(ctx, dark, c.owner, edit, valid);
              else board.toast(UiText.pick("账号或发言权限已变化，未打开模板", "Account or posting permissions changed. Templates weren’t opened."));
            });
    form.getButton(DialogInterface.BUTTON_POSITIVE)
        .setOnClickListener(
            v -> {
              if (!board.activeDialog(form) || recoveryPrompt != null) return;
              Chat live = desk.resolve(c);
              if (live == null || !desk.writable(live) || !host.currentAccount(live)
                  || !host.acceptsDraft(live)) board.toast(UiText.pick("账号或发言权限已变化，未提交草稿", "Account or posting permissions changed. Draft not submitted."));
              else if (edit.getText().toString().trim().isEmpty()) board.toast(UiText.pick("请先输入回复内容", "Enter a reply first"));
              else if (desk.propose(live, edit.getText().toString())) {
                form.dismiss();
                board.openSection(NativeMenu.Target.REVIEW);
                board.toast(UiText.pick("草稿等待审批", "Draft awaiting approval"));
              } else if (!desk.storageError() || !offerRecovery(live, form)) {
                board.toast(desk.storageError() ? UiText.pick("未保存，草稿存储暂时不可用，请稍后重试", "Not saved. Draft storage unavailable. Try again later.")
                    : UiText.pick("未保存，请检查内容、权限和本机存储", "Not saved. Check text, permissions and device storage."));
              }
            });
  }
}
