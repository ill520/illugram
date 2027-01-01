// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

/** A navigation pane can contain the exact target object or another instance of the same chat. */
public class ChatActivity {
  public static class Layout {
    public ChatActivity top;

    public ChatActivity getLastFragment() {
      return top;
    }
  }

  public Layout parent;
  public int account;
  public long dialog;

  public Layout getParentLayout() {
    return parent;
  }

  public int getCurrentAccount() {
    return account;
  }

  public long getDialogId() {
    return dialog;
  }
}
