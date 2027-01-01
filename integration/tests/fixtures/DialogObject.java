// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.messenger;

public final class DialogObject {
  public static boolean isEncryptedDialog(long id) {
    return (id >>> 62) == 1;
  }
}
