// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.messenger;

import org.telegram.tgnet.TLRPC;

/** Independent draft stores scoped to one account, dialog and topic. */
public final class MediaDataController {
  public static class DraftVoice {}

  public long dialog, topic;
  public TLRPC.DraftMessage text;
  public DraftVoice voice;

  public TLRPC.DraftMessage getDraft(long id, long thread) {
    return id == dialog && thread == topic ? text : null;
  }

  public DraftVoice getDraftVoice(long id, long thread) {
    return id == dialog && thread == topic ? voice : null;
  }
}
