// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.messenger;

import org.telegram.tgnet.TLRPC;

public class MessageObject {
  public boolean isRestrictedMessage, hidden, spoiler;
  public boolean hasMediaSpoilers() { return spoiler; }
  public boolean secret, secretMedia, ephemeral;
  public TLRPC.Message messageOwner = new TLRPC.Message();

  public boolean isHiddenSensitive() {
    return hidden;
  }
  public boolean isSecret() { return secret; }
  public boolean isSecretMedia() { return secretMedia; }
  public boolean isEphemeralAndNotWelcome() { return ephemeral; }
}
