// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.messenger;

import java.util.*;

public class NotificationCenter {
  public static final int dialogsNeedReload = 1,
      updateInterfaces = 2,
      didReceiveNewMessages = 3,
      messagesDeleted = 4,
      replaceMessagesObjects = 5,
      notificationsSettingsUpdated = 6,
      userInfoDidLoad = 7,
      chatInfoDidLoad = 8,
      didUpdateConnectionState = 9,
      appDidLogout = 10,
      historyCleared = 11,
      removeAllMessagesFromDialog = 12;

  public interface NotificationCenterDelegate {
    void didReceivedNotification(int id, int account, Object... args);
  }

  private static final NotificationCenter[] centers = {
    new NotificationCenter(), new NotificationCenter()
  };

  public static NotificationCenter getInstance(int index) {
    return centers[index];
  }

  private final Map<Integer, NotificationCenterDelegate> listeners = new HashMap<>();

  public void updateObserver(boolean add, NotificationCenterDelegate observer, int id) {
    if (add) {
      if (listeners.put(id, observer) != null) throw new AssertionError("duplicate observer");
    } else if (listeners.remove(id) != observer) throw new AssertionError("unexpected observer");
  }

  public void event(int id, int slot, Object... args) {
    NotificationCenterDelegate callback = listeners.get(id);
    if (callback != null) callback.didReceivedNotification(id, slot, args);
  }

  public int size() {
    return listeners.size();
  }
}
