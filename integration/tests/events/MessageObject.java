// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.messenger;

/** Numeric synthetic edit, with no text or actual account. */
public final class MessageObject {
  public final int currentAccount;
  public Object messageOwner = new Object();
  public boolean scheduled;
  private final long dialog;
  private final int id;

  public MessageObject(int slot, long dialog, int id) {
    this.currentAccount = slot;
    this.dialog = dialog;
    this.id = id;
  }

  public long getDialogId() { return dialog; }
  public int getId() { return id; }
}
