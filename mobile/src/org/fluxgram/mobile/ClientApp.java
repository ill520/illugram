// SPDX-License-Identifier: GPL-3.0-or-later
package org.fluxgram.mobile;

import android.app.Application;

/** A single TDLib receive loop. It stays dormant until the user explicitly connects. */
public final class ClientApp extends Application {
  private TdBus bus;

  TdBus bus() {
    if (bus == null) bus = new TdBus(new TdBus.Native(), true);
    return bus;
  }
}
