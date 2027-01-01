// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.content.SharedPreferences;
import java.io.File;
import java.io.IOException;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import org.fluxgram.core.DraftBook;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34)
public class VaultDirectoryTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  @Test
  public void fileInPlaceOfDirectoryDoesNotMeanNoDraft() throws Exception {
    DraftFiles files = new DraftFiles(() -> null, tmp.newFile());
    assertThrows(IOException.class, () -> files.read("sample"));
  }

  @Test
  public void inaccessibleExitMarkerBlocksReadUntilCleanupCanRun() throws Exception {
    SharedPreferences grants = RuntimeEnvironment.getApplication().getSharedPreferences("vault-dir", 0);
    SecretKey key = KeyGenerator.getInstance("AES").generateKey();
    ApprovalStorage storage = new ApprovalStorage(tmp.getRoot(), grants, alias -> () -> key);
    DraftBook book = new DraftBook(storage, () -> 1700000000000L);
    String id = DraftBook.key(17, 29, 0);
    assertNull(book.read(id));
    assertTrue(grants.edit().putInt("p:17/29", 2).commit());
    assertNotNull(book.save(17, 29, 0, "合成草稿", null));
    File marker = storage.forCleanup(17).pendingExit(id);
    assertTrue(marker.createNewFile());
    File dir = marker.getParentFile();
    assertTrue(dir.setExecutable(false));
    try {
      assertThrows(IOException.class, () -> book.read(id));
    } finally {
      assertTrue(dir.setExecutable(true));
    }
    assertTrue(marker.exists());
    assertNull(book.read(id));
    assertFalse(marker.exists());
  }

  @Test
  public void unlistableDirectoryBlocksNewApprovalBeforeWriting() throws Exception {
    SharedPreferences grants = RuntimeEnvironment.getApplication().getSharedPreferences("vault-dir", 0);
    assertTrue(grants.edit().putInt("p:17/29", 2).commit());
    SecretKey key = KeyGenerator.getInstance("AES").generateKey();
    ApprovalStorage storage = new ApprovalStorage(tmp.getRoot(), grants, alias -> () -> key);
    DraftBook book = new DraftBook(storage, () -> 1700000000000L);
    File dir = tmp.newFolder("flux-drafts-v1");
    assertTrue(dir.setReadable(false));
    try {
      assertThrows(IOException.class, () -> book.save(17, 29, 0, "合成草稿", null));
    } finally {
      assertTrue(dir.setReadable(true));
    }
    assertNull(book.read(DraftBook.key(17, 29, 0)));
  }
}
