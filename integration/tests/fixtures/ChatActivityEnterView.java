// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui.Components;

public class ChatActivityEnterView {
  public static class Field {
    public boolean enabled = true, shown = true;

    public boolean isEnabled() {
      return enabled;
    }

    public boolean isShown() {
      return shown;
    }
  }

  public Field field = new Field();
  public boolean editing, rich, recording, media;
  public CharSequence text;
  public int writes;

  public Field getEditField() {
    return field;
  }

  public CharSequence getFieldText() {
    return text;
  }

  public void setFieldText(CharSequence value) {
    writes++;
    text = new StringBuilder(value);
  }

  public boolean isEditingMessage() {
    return editing;
  }

  public boolean isRichDraftActive() {
    return rich;
  }

  public boolean isRecordingAudioVideo() {
    return recording;
  }

  public boolean hasAudioToSend() {
    return media;
  }
}
