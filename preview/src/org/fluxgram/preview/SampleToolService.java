// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

import android.app.Service;
import android.content.Intent;
import android.os.*;

/** Only this compiled, reviewed operation runs in the isolated guest. There is no code loader. */
public final class SampleToolService extends Service {
  @Override public IBinder onBind(Intent ignored) {
    if (Build.VERSION.SDK_INT >= 28 && !android.os.Process.isIsolated()) return null;
    return new Messenger(new Handler(Looper.getMainLooper()) {
      @Override public void handleMessage(Message m) {
        if (m.sendingUid < 0 || m.sendingUid == android.os.Process.myUid()
            || m.obj != null || m.peekData() != null || m.replyTo == null
            || !LocalTool.permitted(m.what, m.arg1, m.arg2)) return;
        String value = LocalTool.example(m.arg2);
        int count = value.codePointCount(0, value.length());
        try {
          m.replyTo.send(Message.obtain(null, LocalTool.RESULT, m.arg2, count));
        } catch (RemoteException ignored) { /* A stopped client never triggers retries. */ }
      }
    }).getBinder();
  }
}
