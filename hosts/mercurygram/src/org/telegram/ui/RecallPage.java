// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

import android.content.Context;
import android.view.View;
import android.widget.FrameLayout;
import java.util.ArrayList;
import org.fluxgram.ui.SettingsRegistry;
import org.fluxgram.ui.UiText;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalRecyclerView;

/** 防撤回与编辑记录的设置页。行、分组和开关均用宿主原生控件，状态每次从本机记录读取。 */
final class RecallPage extends IllgramMenuActivity {
  private static final int ALL = 100, CLEAR = 101, SWITCH = 1;
  private UniversalRecyclerView listView;

  RecallPage(BaseFragment source) { super(source); }

  @Override protected boolean useSimpleActionBar() { return true; }
  @Override protected RecyclerListView getListViewForSimpleGlass() { return listView; }
  @Override public boolean isSupportEdgeToEdge() { return true; }

  @Override public View createView(Context context) {
    setHasOwnBackground(true);
    simpleActionBar.setBackButtonImage(R.drawable.ic_ab_back);
    simpleActionBar.setTitle(SettingsRegistry.RECALL.title("zh".equals(UiText.locale().getLanguage())));
    simpleActionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
      @Override public void onItemClick(int id) { if (id == -1) finishFragment(); }
    });
    FrameLayout content = new FrameLayout(context);
    listView = new UniversalRecyclerView(this, this::fill, this::click, null);
    listView.setCaptureSectionsDecoratorAllowed(true);
    listView.adapter.setApplyBackground(false);
    listView.setSections();
    listView.setSectionsDrawBackground(true);
    listView.setClipToPadding(false);
    content.addView(listView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
    return fragmentView = content;
  }

  private void fill(ArrayList<UItem> items, UniversalAdapter adapter) {
    RecallSettings.State state = RecallSettings.status(getCurrentAccount());
    if (state == null) {
      items.add(UItem.asShadow(UiText.pick("账号状态不可用，请返回后重新打开。", "Account unavailable. Go back and open this page again.")));
      return;
    }
    int[] starts = state.starts();
    items.add(UItem.asCheck(ALL, UiText.pick("保留撤回和编辑前的内容", "Keep deleted and edited messages")).setChecked(state.enabled()));
    items.add(UItem.asShadow(UiText.pick("只处理当前账号开启后收到的普通消息，副本加密保存在本机，不含密聊、限时和受保护内容。关闭后停止保存并隐藏已有副本。关掉再打开总开关会恢复全部六项并显示已有副本。", "Applies to regular messages this account receives while this is on. Copies are encrypted on this device. Secret chats, timed and protected content are never kept. Turning this off stops saving and hides existing copies. Turning it back on enables all six options and shows existing copies.")));

    items.add(UItem.asHeader(UiText.pick("撤回的文字", "Deleted texts")));
    add(items, starts, 0, UiText.pick("私聊", "Private chats"));
    add(items, starts, 1, UiText.pick("群组", "Groups"));
    add(items, starts, 2, UiText.pick("频道", "Channels"));
    items.add(UItem.asShadow(UiText.pick("对方删除后，仍在原来的位置显示。", "Deleted messages stay visible where they were.")));

    items.add(UItem.asHeader(UiText.pick("撤回的附件", "Deleted attachments")));
    add(items, starts, 4, UiText.pick("照片和照片说明", "Photos and captions"));
    add(items, starts, 5, UiText.pick("文件", "Files"));
    items.add(UItem.asShadow(UiText.pick("撤回前需已在应用内完整下载，每件不超过 8 MiB。照片可能比原图小，非文本文件只显示文件信息。以文件发送的图片不保留。", "Must be fully downloaded in the app before deletion, up to 8 MiB each. Photos may be smaller than the original. Non-text files show details only. Images sent as files are not kept.")));

    items.add(UItem.asHeader(UiText.pick("编辑记录", "Edit history")));
    add(items, starts, 3, UiText.pick("保留编辑前的文字", "Keep earlier versions"));
    items.add(UItem.asShadow(UiText.pick("旧文字显示在消息下方，点一下查看全部。包括单张照片的说明。", "Earlier text appears below the message. Tap it to see every version. Includes captions of single photos.")));

    if (state.epoch != null) {
      items.add(UItem.asButton(CLEAR, UiText.pick("清除全部副本", "Clear all copies")).red());
      items.add(UItem.asShadow(UiText.pick("永久删除当前账号保存在本机的副本，不影响 Telegram 消息和其他账号。", "Permanently deletes this account’s local copies. Telegram messages and other accounts are not affected.")));
    }
  }

  private static void add(ArrayList<UItem> items, int[] starts, int index, String label) {
    items.add(UItem.asCheck(SWITCH + index, label).setChecked(starts[index] > 0));
  }

  private void click(UItem item, View view, int position, float x, float y) {
    if (item.id == ALL) RecallSettings.toggleAll(this, this::refresh);
    else if (item.id == CLEAR) RecallSettings.confirmErase(this, this::refresh);
    else if (item.id >= SWITCH && item.id < SWITCH + 6) RecallSettings.toggle(this, item.id - SWITCH, this::refresh);
  }

  private void refresh() {
    if (listView != null) listView.adapter.update(true);
  }

  // 写入在独立队列完成，失败时也要把开关还原成实际状态。
  private final PrivateRecalls.Listener changes = (slot, peer, ids) -> {
    if (slot == getCurrentAccount() && peer == 0) SettingsActivity.afterRecallWrite(() -> {
      if (!isPaused() && listView != null && listView.isAttachedToWindow()) refresh();
    });
  };

  @Override public void onResume() {
    super.onResume();
    PrivateRecalls.observe(changes);
    refresh();
  }

  @Override public void onPause() {
    PrivateRecalls.detach(changes);
    super.onPause();
  }

  @Override public void onFragmentDestroy() {
    PrivateRecalls.detach(changes);
    super.onFragmentDestroy();
  }
}
