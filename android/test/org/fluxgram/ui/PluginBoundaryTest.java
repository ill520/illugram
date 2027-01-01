// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

import static org.junit.Assert.*;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34)
public final class PluginBoundaryTest {
  @Test public void cancelledInFlightRequestStaysClosedWhenSameSampleIsApprovedAgain() {
    LocalTool.Permit cancelled = new LocalTool.Permit(2, 100);
    assertEquals(2, cancelled.dispatch(101));
    cancelled.close();

    LocalTool.Permit current = new LocalTool.Permit(2, 102);
    assertEquals(2, current.dispatch(103));
    // 两次请求都在有效期内，旧回复的内容完全正确，仍须按各自授权处理。
    assertFalse(cancelled.accept(104, LocalTool.RESULT, 2, 5, true));
    assertTrue(current.accept(105, LocalTool.RESULT, 2, 5, true));
  }
}
