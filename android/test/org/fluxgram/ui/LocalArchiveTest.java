// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import org.fluxgram.core.Desk.Chat;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34)
public final class LocalArchiveTest {
  @Test
  public void refiningThenDeletingSearchTextRestoresNewestMatchAndRejectsStaleRows()
      throws Exception {
    String json =
        "{'id':7,'name':'测试','messages':["
            + "{'id':1,'from':'Alice','text':'Project plan','date_unixtime':'1600000000'},"
            + "{'id':2,'from':'Bob','text':'Project report','date_unixtime':'1600000001'}]}";
    ExportReader.Result result =
        ExportReader.read(
            new ByteArrayInputStream(json.replace('\'', '"').getBytes(StandardCharsets.UTF_8)));
    Activity ctx = Robolectric.buildActivity(Activity.class).setup().get();
    LocalArchive a = new LocalArchive(ctx, result, false, () -> {});
    LocalArchive reloaded = new LocalArchive(ctx, result, false, () -> {});
    Chat row = a.model().chats().get(0);
    assertEquals("Bob  Project report", a.hit(row, "project"));
    a.clearHits();
    assertEquals("Alice  Project plan", a.hit(row, "project p"));
    assertNull(a.hit(row, "project plus"));
    a.clearHits();
    assertNull(a.hit(row, "project plus one"));
    assertEquals("Bob  Project report", a.hit(row, "project"));
    assertEquals("Alice  Project plan", a.hit(row, "ali"));
    assertNull(a.hit(row, ""));
    assertNull(reloaded.hit(row, "project"));
    assertFalse(reloaded.open(row, null));
    assertEquals("Bob  Project report", reloaded.hit(reloaded.model().chats().get(0), "project"));
  }

  @Test
  public void sameExportIdsStaySeparateAndSearchCanFindOlderMessages() throws Exception {
    String json =
        "{\"chats\":{\"list\":[{\"id\":9,\"name\":\"A\",\"messages\":[{\"type\":\"message\",\"id\":8,\"text\":\"Budget"
            + " from June\",\"date_unixtime\":\"1600000000\"},"
            + "{\"type\":\"message\",\"id\":9,\"text\":\"status\",\"date_unixtime\":\"1800000000\"}]},"
            + "{\"id\":9,\"name\":\"B\",\"messages\":[{\"type\":\"message\",\"id\":9,\"text\":\"photo\"}]}]}}";
    ExportReader.Result result =
        ExportReader.read(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
    boolean[] closed = {false};
    LocalArchive a =
        new LocalArchive(
            Robolectric.buildActivity(Activity.class).setup().get(),
            result,
            false,
            () -> closed[0] = true);
    assertEquals(2, a.model().chats().size());
    Chat first = a.model().chats().get(0), second = a.model().chats().get(1);
    assertNotEquals(first.key(), second.key());
    assertEquals("status", first.preview);
    assertEquals("Budget from June", a.hit(first, "june"));
    assertNull(a.hit(second, "june"));
    assertFalse(a.canDraft());
    assertFalse(a.open(first, "forbidden"));
    assertFalse(a.model().propose(first, "forbidden"));
    assertTrue(a.open(first, null));
    a.dismiss();
    a.clearHits();
    a.refresh();
    assertTrue(closed[0]);
  }
}
