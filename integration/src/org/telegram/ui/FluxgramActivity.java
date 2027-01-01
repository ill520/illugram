// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

import org.fluxgram.ui.UiText;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.fluxgram.core.Desk;
import org.fluxgram.core.DraftBook;
import org.fluxgram.ui.Board;
import org.fluxgram.ui.ApprovalStorage;
import org.fluxgram.ui.ExportReader;
import org.fluxgram.ui.LocalArchive;
import org.fluxgram.ui.Prefs;
import org.fluxgram.ui.NativeMenu;
import org.telegram.messenger.*;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.INavigationLayout;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.ChatActivityEnterView;

/** Native chat menu destination for DrKLO/Telegram. No additional Telegram connection. */
public final class FluxgramActivity extends BaseFragment implements Board.Host {
  private Board board;
  private NativeMenu.Target pendingSection;
  private NativeMenu.Target openedSection;
  private int sectionGeneration;
  private boolean hideListPreviews;

  public FluxgramActivity() { this(NativeMenu.Target.INBOX); }

  FluxgramActivity(NativeMenu.Target section) { pendingSection = section; }

  @Override public boolean hideListPreviews() { return hideListPreviews; }
  private static final int IMPORT = 1942;
  private final ExecutorService reader = Executors.newSingleThreadExecutor();
  private Dialog archiveDialog;
  private boolean resumed;
  private final ArchiveImport<ExportReader.Result> archive = new ArchiveImport<>();
  private Desk desk;
  private ApprovalStorage approvals;
  private Desk.Chat awaitingDetails;
  private final Runnable detailsTimeout = this::onDetailsTimeout;
  private boolean referencesChanged;
  private final FluxUpdates updates = new FluxUpdates(this::onChanges, (slot, watchedOwner, dialog, affected) -> {
    if (desk != null && slot == UserConfig.selectedAccount) {
      if (!FluxHost.account(slot) || owner(slot) != watchedOwner || !FluxHost.dialog(slot, dialog))
        desk.clearLater();
      else
        desk.invalidateLater(slot, watchedOwner, dialog, affected::test);
      referencesChanged = true;
    }
  }, slot -> {
    if (awaitingDetails != null && awaitingDetails.slot == slot) clearDetailsWait();
    if (archive.loggedOut(slot) && archiveDialog != null) archiveDialog.dismiss();
  });

  private void onChanges(boolean invalidated) {
    if (!resumed || board == null || desk == null) return;
    if (invalidated) {
      desk.clearLater();
      board.dismissOverlay();
    }
    refreshSnapshot(!invalidated);
  }

  @Override
  public View createView(Context context) {
    actionBar.setBackButtonImage(org.telegram.messenger.R.drawable.ic_ab_back);
    actionBar.setBackButtonContentDescription(UiText.pick("返回", "Back"));
    actionBar.setTitle("illugram");
    actionBar.setActionBarMenuOnItemClick(
        new ActionBar.ActionBarMenuOnItemClick() {
          @Override
          public void onItemClick(int id) {
            if (id == -1 && FluxgramActivity.this.onBackPressed(true)) finishFragment();
          }
        });
    if (desk != null) desk.release();
    approvals = new ApprovalStorage(context);
    desk =
        new Desk(
            new Prefs(context.getSharedPreferences("fluxgram-v1", Context.MODE_PRIVATE), 0,
                context.getApplicationContext() instanceof IllgramMenuActivity.PrivateCopies
                    ? new org.fluxgram.ui.TaskStore(context) : null),
            new DraftBook(approvals, System::currentTimeMillis));
    Board previous = board;
    if (previous != null && previous.currentSection() != null)
      openedSection = previous.currentSection();
    board = new Board(context, desk, this, Theme.isCurrentThemeDark());
    if (previous != null) board.inheritAccountFilter(previous);
    if (openedSection != null) pendingSection = openedSection;
    return fragmentView = board;
  }

  private static long owner(int slot) {
    long uid = UserConfig.getInstance(slot).getClientUserId();
    return ConnectionsManager.getInstance(slot).isTestBackend() ? -uid : uid;
  }

  @Override
  public void onResume() {
    super.onResume();
    resumed = true;
    if (board != null) {
      hideListPreviews = NativeMenu.hidePreviews(board.getContext());
      refresh();
      NativeMenu.Target section = pendingSection;
      if (section != null) {
        Board current = board;
        int request = ++sectionGeneration;
        Runnable show = () -> {
          if (request != sectionGeneration || pendingSection != section) return;
          if (resumed && board == current && getCurrentAccount() == UserConfig.selectedAccount) {
            pendingSection = null;
            // 转场被打断时保留目标。重建视图只恢复页面，不再次弹出选择器。
            if (openedSection == null) current.openSection(section);
            else current.restoreSection(section);
            openedSection = section;
          }
        };
        if (getParentLayout() != null && getParentLayout().isTransitionAnimationInProgress())
          whenFullyVisible(show);
        else show.run();
      }
    }
    showPendingArchive();
  }

  @Override
  public void onPause() {
    resumed = false;
    sectionGeneration++;
    clearDetailsWait();
    syncArchiveAccount();
    if (desk != null) desk.clearLater();
    updates.pause(archive.pendingSlot());
    if (archiveDialog != null) archiveDialog.dismiss();
    if (board != null) board.dismissOverlay();
    super.onPause();
  }

  @Override
  public void onFragmentDestroy() {
    resumed = false;
    clearDetailsWait();
    updates.pause();
    reader.shutdownNow();
    archive.destroy();
    if (archiveDialog != null) archiveDialog.dismiss();
    if (desk != null) desk.release();
    board = null;
    desk = null;
    approvals = null;
    super.onFragmentDestroy();
  }

  @Override
  public boolean onBackPressed(boolean invoked) {
    return board != null && board.back(invoked) ? false : super.onBackPressed(invoked);
  }

  @Override
  public boolean canBeginSlide() {
    return (board == null || !board.back(false)) && super.canBeginSlide();
  }

  @Override
  public String source() {
    return UiText.pick("已加载的普通聊天 · 自动更新 · 点此刷新", "Loaded regular chats · Auto-updates · Tap to refresh");
  }

  @Override
  public void refresh() {
    refreshSnapshot(false);
  }

  private void refreshSnapshot(boolean passive) {
    if (board == null) return;
    syncArchiveAccount();
    ArrayList<Desk.Chat> rows = new ArrayList<>();
    for (int slot = 0; slot < UserConfig.MAX_ACCOUNT_COUNT; slot++) {
      UserConfig config = FluxHost.account(slot) ? UserConfig.getInstance(slot) : null;
      boolean active =
          config != null && config.isClientActivated() && config.getCurrentUser() != null;
      long uid = active ? owner(slot) : 0;
      updates.watch(slot, resumed ? uid : 0);
      if (uid == 0) continue;
      String account = UserObject.getUserName(config.getCurrentUser()) + " · " + (slot + 1);
      MessagesController mc = MessagesController.getInstance(slot);
      for (TLRPC.Dialog d : mc.getAllDialogs()) {
        if (!(d instanceof TLRPC.TL_dialog)
            || mc.isClearingDialog(d.id)
            || DialogObject.isEncryptedDialog(d.id)
            || !FluxHost.dialog(slot, d.id)
            || !(DialogObject.isChatDialog(d.id) || DialogObject.isUserDialog(d.id))) continue;
        TLRPC.User user = d.id > 0 ? mc.getUser(d.id) : null;
        TLRPC.Chat chat = d.id < 0 ? mc.getChat(-d.id) : null;
        if (mc.isPeerNoForwards(d.id) || !FluxPolicy.visible(user, chat)) continue;
        String title = DialogObject.getDialogTitle(user != null ? user : chat);
        boolean known = title != null && !title.isEmpty();
        boolean detailsPending = DialogObject.isUserDialog(d.id) && mc.getUserFull(d.id) == null;
        boolean restricted = restricted(mc, d.id, d);
        String preview = "";
        boolean reply = false;
        int target = 0;
        ArrayList<MessageObject> last = mc.dialogMessage.get(d.id);
        if (last != null && !restricted)
          for (MessageObject msg : last) {
            if (msg == null
                || msg.getId() != d.top_message
                || updates.cleared(slot, uid, d.id, d.top_message)
                || msg.messageOwner == null
                || !FluxHost.preview(msg)
                || !FluxPolicy.preview(d.id, msg)
                || msg.isSecret()
                || msg.isSecretMedia()
                || msg.messageOwner.ttl_period > 0
                || msg.messageOwner.noforwards
                || !known
                || detailsPending) continue;
            reply =
                msg.isUnread()
                    && !msg.isOutOwner()
                    && msg.replyMessageObject != null
                    && msg.replyMessageObject.isOutOwner();
            if (msg.messageOwner.message != null) preview = msg.messageOwner.message;
            target = msg.getId();
            break;
          }
        rows.add(
            new Desk.Chat(
                uid,
                slot,
                d.id,
                target,
                account,
                known ? title : UiText.pick("尚未加载", "Not loaded"),
                preview,
                d.unread_count,
                d.unread_mentions_count,
                reply,
                mc.isDialogMuted(d.id, 0),
                d.last_message_date * 1000L,
                known,
                detailsPending,
                restricted));
      }
    }
    int selected = UserConfig.selectedAccount;
    long selectedOwner = FluxHost.account(selected) ? owner(selected) : 0;
    long scope = selectedOwner == 0 ? Long.MIN_VALUE : selectedOwner;
    if (passive) {
      if (desk.update(rows, scope) || referencesChanged) board.changed();
    } else {
      desk.replace(rows, scope);
      board.changed();
    }
    // FluxUpdates coalesces userInfoDidLoad with other changes. Only this peer can finish the wait.
    if (awaitingDetails != null) {
      Desk.Chat live = desk.resolve(awaitingDetails);
      if (detailsUser(live) == null || !live.detailsPending) clearDetailsWait();
      else awaitingDetails = live;
    }
    referencesChanged = false;
  }

  private static boolean restricted(MessagesController mc, long id, TLRPC.Dialog dialog) {
    return FluxPolicy.restricted(
        id, dialog, id > 0 ? mc.getUserFull(id) : null, id < 0 ? mc.getChatFull(-id) : null);
  }

  private TLRPC.User detailsUser(Desk.Chat c) {
    if (!resumed || board == null || desk == null || !hasPickerHost()
        || c == null || !c.available || !c.detailsPending || !DialogObject.isUserDialog(c.dialog)
        || c.slot != getCurrentAccount() || !currentAccount(c) || !desk.inActiveAccount(c)
        || !desk.enabled(c) || !FluxHost.dialog(c.slot, c.dialog)) return null;
    UserConfig config = UserConfig.getInstance(c.slot);
    if (!config.isClientActivated() || config.getCurrentUser() == null) return null;
    MessagesController mc = MessagesController.getInstance(c.slot);
    TLRPC.Dialog live = mc.getDialog(c.dialog);
    TLRPC.User user = mc.getUser(c.dialog);
    if (!(live instanceof TLRPC.TL_dialog) || live.id != c.dialog || mc.isClearingDialog(c.dialog)
        || mc.isPeerNoForwards(c.dialog) || user == null || user.id != c.dialog
        || !FluxPolicy.visible(user, null) || !c.title.equals(DialogObject.getDialogTitle(user)))
      return null;
    return user;
  }

  @Override
  public void accessChanged(Desk.Chat c) {
    if (awaitingDetails != null && c.slot == awaitingDetails.slot
        && c.owner == awaitingDetails.owner && c.dialog == awaitingDetails.dialog) clearDetailsWait();
  }

  @Override
  public void accountFilterChanged() {
    clearDetailsWait();
  }

  @Override
  public void loadDetails(Desk.Chat c) {
    if (!resumed || board == null || !hasPickerHost()) return;
    TLRPC.User user = detailsUser(c);
    if (user == null) {
      warn(UiText.pick("账号、聊天或权限已变化，请刷新后重试", "Account, chat or permissions changed. Refresh and try again."));
      return;
    }
    MessagesController mc = MessagesController.getInstance(c.slot);
    if (mc.getUserFull(c.dialog) != null) {
      refreshSnapshot(true);
      return;
    }
    if (awaitingDetails != null) {
      Desk.Chat live = desk.resolve(awaitingDetails);
      if (detailsUser(live) == null
          || MessagesController.getInstance(live.slot).getUserFull(live.dialog) != null)
        clearDetailsWait();
    }
    if (awaitingDetails != null) {
      warn(UiText.pick("正在加载资料，请稍候", "Loading profile. Please wait."));
      return;
    }
    awaitingDetails = c;
    try {
      // This shared host cache request has no fragment callback. Binding it to our classGuid
      // could leave the host's loadingFullUsers flag set on cancellation.
      mc.loadFullUser(user, 0, true);
      if (awaitingDetails == c) {
        board.postDelayed(detailsTimeout, 15000);
        warn(UiText.pick("正在加载此人资料", "Loading profile"));
      }
    } catch (RuntimeException failure) {
      clearDetailsWait();
      if (resumed && board != null && hasPickerHost()) warn(UiText.pick("资料加载失败，请稍后重试", "Can’t load profile. Try again later."));
    }
  }

  private void clearDetailsWait() {
    if (board != null) board.removeCallbacks(detailsTimeout);
    awaitingDetails = null;
  }

  private void onDetailsTimeout() {
    Desk.Chat c = awaitingDetails;
    clearDetailsWait();
    // The host does not publish a failure notification. Never retry without a new tap.
    if (board == null || !board.hasWindowFocus() || detailsUser(c) == null) return;
    if (MessagesController.getInstance(c.slot).getUserFull(c.dialog) == null)
      warn(UiText.pick("资料尚未加载，请检查网络后重试", "Profile not loaded. Check your connection and try again."));
    else refreshSnapshot(true);
  }

  @Override
  public String accountState(Desk.Chat c) {
    if (c == null || !FluxHost.account(c.slot) || owner(c.slot) != c.owner) return UiText.pick("不可用", "Unavailable");
    switch (ConnectionsManager.getInstance(c.slot).getConnectionState()) {
      case ConnectionsManager.ConnectionStateWaitingForNetwork:
        return UiText.pick("等待网络", "Waiting for network");
      case ConnectionsManager.ConnectionStateConnecting:
        return UiText.pick("连接中", "Connecting");
      case ConnectionsManager.ConnectionStateConnectingToProxy:
        return UiText.pick("连接代理中", "Connecting to proxy");
      case ConnectionsManager.ConnectionStateUpdating:
        return UiText.pick("同步中", "Syncing");
      case ConnectionsManager.ConnectionStateConnected:
        return UiText.pick("已连接", "Connected");
      default:
        return UiText.pick("状态未知", "Unknown status");
    }
  }

  @Override
  public boolean nativeEditor() {
    return true;
  }

  @Override
  public boolean hasNativeChatList() {
    // 使用旧菜单的宿主仍由本页显示原有简报和待办，精简宿主已在设置分流。
    NativeMenu.Target target = openedSection != null ? openedSection : pendingSection;
    return target != NativeMenu.Target.REPORT && target != NativeMenu.Target.TODO;
  }

  @Override
  public boolean cleanupPending() {
    int slot = UserConfig.selectedAccount;
    return resumed && slot == getCurrentAccount() && FluxHost.account(slot)
        && ApprovalStorage.incomplete(owner(slot));
  }

  @Override
  public Board.Recovery draftRecovery(Desk.Chat c) {
    if (!resumed || approvals == null || !hasPickerHost() || !currentAccount(c)
        || !desk.inActiveAccount(c)) return null;
    ApprovalStorage selected = approvals;
    ApprovalStorage.Recovery request = selected.recovery(c.owner);
    if (request == null) return null;
    return new Board.Recovery() {
      private boolean valid() {
        Desk.Chat live = desk.resolve(c);
        return resumed && approvals == selected && hasPickerHost()
            && live != null && currentAccount(live) && desk.inActiveAccount(live);
      }
      @Override public boolean confirm() { return valid() && request.confirm(); }
      @Override public boolean canDelete() { return request.canDelete(); }
      @Override public ApprovalStorage.Deletion delete() {
        return valid() ? request.delete() : null;
      }
    };
  }

  @Override
  public boolean existingDraft(Desk.Chat c) {
    return !currentAccount(c)
        || FluxPolicy.occupied(MediaDataController.getInstance(c.slot), c.dialog);
  }

  @Override
  public boolean currentAccount(Desk.Chat c) {
    return c.slot == UserConfig.selectedAccount
        && FluxHost.account(c.slot)
        && owner(c.slot) == c.owner;
  }

  @Override
  public boolean acceptsDraft(Desk.Chat c) {
    if (!currentAccount(c) || !FluxHost.dialog(c.slot, c.dialog)) return false;
    MessagesController mc = MessagesController.getInstance(c.slot);
    TLRPC.Dialog live = mc.getDialog(c.dialog);
    return live != null
        && !restricted(mc, c.dialog, live)
        && !mc.isClearingDialog(c.dialog)
        && (c.dialog < 0 || mc.getUserFull(c.dialog) != null)
        && !mc.isPeerNoForwards(c.dialog)
        && FluxPolicy.draft(
            c.dialog,
            c.dialog > 0 ? mc.getUser(c.dialog) : null,
            c.dialog < 0 ? mc.getChat(-c.dialog) : null,
            c.dialog > 0 && mc.blockePeers.indexOfKey(c.dialog) >= 0);
  }

  @Override
  public boolean open(Desk.Chat c, String draft) {
    return navigate(c, draft, false);
  }

  @Override
  public boolean openOriginal(Desk.Chat c) {
    return desk != null && desk.savedForLater(c) && currentAccount(c) && navigate(c, null, true);
  }

  private static TLRPC.Dialog navigationDialog(Desk.Chat c, MessagesController mc) {
    TLRPC.Chat chat = c.dialog < 0 ? mc.getChat(-c.dialog) : null;
    TLRPC.User user = c.dialog > 0 ? mc.getUser(c.dialog) : null;
    TLRPC.Dialog live = mc.getDialog(c.dialog);
    if (live == null
        || mc.isClearingDialog(c.dialog)
        || mc.isPeerNoForwards(c.dialog)
        || (chat == null && user == null)
        || !FluxPolicy.visible(user, chat)) return null;
    return live;
  }

  private static boolean navigationLocked() {
    return SharedConfig.appLocked || SharedConfig.isWaitingForPasscodeEnter;
  }

  private static boolean navigationFailed(LaunchActivity app, boolean switching, int slot) {
    // 切换时原工作台已被销毁，只能由仍在前台的宿主提示。不要带出任何账号或聊天信息。
    if (switching && app == LaunchActivity.instance && !app.isFinishing() && !app.isDestroyed()) {
      String text = UserConfig.selectedAccount == slot
          ? UiText.pick("已切换账号，聊天暂时无法打开，请稍后重试", "Account switched. Can’t open this chat right now. Try again later.")
          : UiText.pick("账号切换未完成，请刷新后重试", "Account switch incomplete. Refresh and try again.");
      Toast.makeText(app, text, Toast.LENGTH_SHORT).show();
    }
    return false;
  }

  private boolean navigate(Desk.Chat c, String draft, boolean exact) {
    LaunchActivity app = LaunchActivity.instance;
    if (app == null
        || !resumed
        || navigationLocked()
        || getCurrentAccount() != UserConfig.selectedAccount
        || getParentActivity() != app
        || getParentLayout() == null
        || getParentLayout().getLastFragment() != this
        || !FluxHost.account(c.slot)
        || !FluxHost.dialog(c.slot, c.dialog)
        || owner(c.slot) != c.owner
        || !c.available) {
      warn(UiText.pick("账号或聊天状态已变化，请刷新", "Account or chat changed. Refresh."));
      return false;
    }
    // A switch destroys this fragment and clears its event state.
    boolean cleared = updates.cleared(c.slot, c.owner, c.dialog, c.message);
    boolean switching = c.slot != UserConfig.selectedAccount;
    if (exact && (switching || cleared || draft != null || !desk.savedForLater(c))) return false;
    Bundle args = new Bundle();
    args.putLong(c.dialog < 0 ? "chat_id" : "user_id", Math.abs(c.dialog));
    if (switching) {
      // Switching removes the old fragment stack. Never move draft text between accounts.
      if (desk == null || (!desk.persistent() && desk.hasDrafts())) {
        warn(UiText.pick("切换账号会清空草稿，请先处理待审批草稿", "Review pending drafts before switching accounts to avoid losing them."));
        return false;
      }
      if (draft != null) {
        warn(UiText.pick("请先切换到目标账号，再提交草稿", "Switch to the target account before submitting a draft"));
        return false;
      }
      // 切换账号会关闭工作台。刷新到达前，先确认旧行仍指向可打开的聊天。
      MessagesController target = MessagesController.getInstance(c.slot);
      if (navigationDialog(c, target) == null || !target.checkCanOpenChat(args, this)) {
        warn(UiText.pick("账号或聊天状态已变化，请刷新", "Account or chat changed. Refresh."));
        return false;
      }
      invalidateArchive();
      app.switchToAccount(c.slot, true);
    }
    if (navigationLocked() || !currentAccount(c) || !FluxHost.dialog(c.slot, c.dialog))
      return navigationFailed(app, switching, c.slot);
    MessagesController mc = MessagesController.getInstance(c.slot);
    TLRPC.Dialog live = navigationDialog(c, mc);
    if (live == null) return navigationFailed(app, switching, c.slot);
    TLRPC.User user = c.dialog > 0 ? mc.getUser(c.dialog) : null;
    // Keep settings in its own pane, never a global bubble or an unrelated sheet.
    INavigationLayout layout = switching ? app.getActionBarLayout() : getParentLayout();
    BaseFragment from = layout == null ? null : layout.getLastFragment();
    if (from == null
        || (!switching && from != this)
        || from.getParentActivity() != app
        || from.getCurrentAccount() != c.slot) return navigationFailed(app, switching, c.slot);
    if (draft == null
        && !cleared
        && c.message > 0
        && c.message == live.top_message
        && !restricted(mc, c.dialog, live)
        && (user == null || mc.getUserFull(c.dialog) != null)) {
      ArrayList<MessageObject> latest = mc.dialogMessage.get(c.dialog);
      if (latest != null)
        for (MessageObject m : latest) {
          if (m != null
              && m.getId() == c.message
              && m.messageOwner != null
              && FluxHost.preview(m)
              && FluxPolicy.preview(c.dialog, m)
              && !m.isSecret() && !m.isSecretMedia()
              && m.messageOwner.ttl_period <= 0 && !m.messageOwner.noforwards
              && (!exact || java.util.Objects.equals(
                  c.preview, m.messageOwner.message == null ? "" : m.messageOwner.message))) {
            args.putInt("message_id", c.message);
            break;
          }
        }
    }
    if (exact && !args.containsKey("message_id")) return false;
    Desk source = desk;
    Desk.Draft approved = null;
    if (draft != null) {
      approved = FluxPolicy.reviewed(source, c, draft);
      if (approved == null || !acceptsDraft(c)) return false;
      if (FluxPolicy.inlineQuery(draft)) {
        warn(UiText.pick("填入后可能触发内联机器人查询。请在聊天中手动输入，草稿已保留", "Inserting this may trigger an inline bot query. Type it in the chat instead. Draft kept."));
        return false;
      }
      if (existingDraft(c)) {
        warn(UiText.pick("原聊天已有草稿，请先处理原草稿", "Review the existing draft in the original chat first"));
        return false;
      }
    }
    if (!mc.checkCanOpenChat(args, from) || navigationLocked() || !currentAccount(c))
      return navigationFailed(app, switching, c.slot);
    // Navigation arguments may be logged. Do not put the draft in the Bundle.
    ChatActivity next = new ChatActivity(args);
    from.presentFragment(next);
    // A tablet delegate can return false after synchronously opening the same object in another
    // pane.
    INavigationLayout destination = next.getParentLayout();
    if (next.getParentActivity() != app
        || (destination != layout
            && destination != app.getActionBarLayout()
            && destination != app.getRightActionBarLayout())
        || !FluxPolicy.atTarget(next, c.slot, c.dialog)
        || !currentAccount(c) || navigationLocked()) return navigationFailed(app, switching, c.slot);
    if (draft == null) return true;

    // onResume has now restored any native draft. Never replace it or a recording.
    ChatActivityEnterView editor = next.getChatActivityEnterView();
    if (!acceptsDraft(c)
        || existingDraft(c)
        || !FluxPolicy.fillReviewed(source, approved, next, editor)
        || next.getParentLayout() != destination
        || !FluxPolicy.atTarget(next, c.slot, c.dialog)
        || next.getChatActivityEnterView() != editor
        || !currentAccount(c)) return false;
    requestKeyboard(next, editor, c.slot, c.owner, c.dialog);
    return true;
  }

  private static void requestKeyboard(
      ChatActivity next, ChatActivityEnterView editor, int slot, long uid, long dialog) {
    Runnable focus =
        () ->
            editor.postOnAnimation(
                () -> {
                  if (UserConfig.selectedAccount != slot
                      || !FluxHost.dialog(slot, dialog)
                      || owner(slot) != uid
                      || !FluxPolicy.atTarget(next, slot, dialog)
                      || next.getChatActivityEnterView() != editor
                      || !FluxPolicy.editable(editor)
                      || editor.getFieldText() == null) return;
                  editor.setFieldFocused();
                  editor.openKeyboard();
                });
    if (next.getParentLayout().isTransitionAnimationInProgress()) next.whenFullyVisible(focus);
    else focus.run();
  }

  @Override
  public String extraLabel() {
    return archive.busy() ? UiText.pick("正在读取…", "Reading…") : UiText.pick("打开本地导出文件", "Open local export");
  }

  private void syncArchiveAccount() {
    int slot = UserConfig.selectedAccount;
    UserConfig config = slot == getCurrentAccount() && FluxHost.account(slot)
        ? UserConfig.getInstance(slot) : null;
    long uid = config != null && config.isClientActivated() && config.getCurrentUser() != null
        ? owner(slot) : 0;
    if (archive.select(slot, uid) && archiveDialog != null) archiveDialog.dismiss();
  }

  private void invalidateArchive() {
    archive.invalidate();
    if (archiveDialog != null) archiveDialog.dismiss();
  }

  private boolean hasPickerHost() {
    INavigationLayout layout = getParentLayout();
    if (layout == null || layout.getLastFragment() != this) return false;
    try {
      Activity activity = getParentActivity();
      return activity != null && !activity.isFinishing() && !activity.isDestroyed();
    } catch (IllegalArgumentException invalidContext) {
      // INavigationLayout rejects a view whose context is not an Activity.
      return false;
    }
  }

  @Override
  public void extra() {
    if (!resumed || board == null) return;
    syncArchiveAccount();
    if (archive.busy()) return; // A previous account's picker may still owe us its result.
    // BaseFragment silently skips the launch when detached. Do not reserve IMPORT then.
    if (!hasPickerHost()) {
      Toast.makeText(board.getContext(), UiText.pick("页面不可用，请重新打开本地导出文件", "Page unavailable. Open the export again."), Toast.LENGTH_SHORT).show();
      return;
    }
    if (!archive.beginPicker()) {
      warn(UiText.pick("当前账号不可用，请确认账号后重新打开文件", "Account unavailable. Check your account and reopen the file."));
      return;
    }
    try {
      Intent picker =
          new Intent(Intent.ACTION_OPEN_DOCUMENT)
              .addCategory(Intent.CATEGORY_OPENABLE)
              .setType("*/*");
      startActivityForResult(picker, IMPORT);
    } catch (RuntimeException failure) {
      archive.picked(false);
      if (!resumed || board == null) return;
      String message = failure instanceof android.content.ActivityNotFoundException
          ? UiText.pick("未找到文件选择器", "No file picker found") : UiText.pick("无法打开文件选择器，请检查系统设置后重试", "Can’t open file picker. Check system settings and try again.");
      Toast.makeText(board.getContext(), message, Toast.LENGTH_SHORT).show();
    }
  }

  @Override
  public void onActivityResultFragment(int code, int status, Intent data) {
    super.onActivityResultFragment(code, status, data);
    if (code != IMPORT || board == null) return;
    syncArchiveAccount();
    Uri uri = status == Activity.RESULT_OK && data != null ? data.getData() : null;
    Object ticket = archive.picked(uri != null && "content".equals(uri.getScheme()));
    if (ticket == null) return;
    Context ctx = board.getContext().getApplicationContext();
    android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
    reader.execute(
        () -> {
          try {
            ExportReader.Result result =
                ExportReader.readAndClose(ctx.getContentResolver().openInputStream(uri));
            handler.post(() -> completeArchive(ticket, result));
          } catch (Exception invalid) {
            handler.post(() -> completeArchive(ticket, null));
          }
        });
  }

  private void completeArchive(Object ticket, ExportReader.Result result) {
    if (board == null) return;
    syncArchiveAccount();
    if (!archive.complete(ticket, result)) return;
    if (result == null) warn(UiText.pick("无法读取本地导出文件，请检查 JSON 格式和大小", "Can’t read local export. Check JSON format and size."));
    else showPendingArchive();
  }

  private void showPendingArchive() {
    if (board == null) return;
    ExportReader.Result result = archive.take(resumed);
    if (result == null) return;
    Activity activity = getParentActivity();
    if (activity == null || activity.isFinishing() || board == null) return;
    boolean dark = Theme.isCurrentThemeDark();
    archiveDialog =
        LocalArchive.viewer(
            activity,
            result,
            dark,
            dismissed -> {
              if (archiveDialog == dismissed) archiveDialog = null;
            });
    archiveDialog.show();
  }

  private void warn(String text) {
    if (getParentActivity() != null)
      Toast.makeText(getParentActivity(), text, Toast.LENGTH_SHORT).show();
  }
}
