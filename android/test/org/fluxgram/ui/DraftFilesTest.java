// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import org.fluxgram.core.DraftBook;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34)
public class DraftFilesTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  private static final class MemoryKeys implements DraftFiles.KeySource {
    SecretKey current;
    int creations;
    boolean unavailable;

    public SecretKey find() throws GeneralSecurityException {
      if (unavailable) throw new GeneralSecurityException("Synthetic lookup failure");
      return current;
    }

    public SecretKey create() throws GeneralSecurityException {
      creations++;
      current = KeyGenerator.getInstance("AES").generateKey();
      return current;
    }
  }

  @Test
  public void firstWriteCreatesOneKeyForAbsentOrEmptyDirectory() throws Exception {
    for (File root : new File[] {new File(tmp.getRoot(), "absent"), tmp.newFolder()}) {
      MemoryKeys keys = new MemoryKeys();
      DraftFiles files = new DraftFiles(keys, root);
      assertNull(files.read("first"));
      assertEquals(0, keys.creations);
      files.write("first", new byte[] {1});
      new DraftFiles(keys, root).write("second", new byte[] {2});
      assertArrayEquals(new byte[] {1}, files.read("first"));
      assertArrayEquals(new byte[] {2}, files.read("second"));
      assertEquals(1, keys.creations);
    }
  }

  @Test
  public void lostKeyBlocksOverwriteAndOtherAccountUntilOriginalKeyReturns() throws Exception {
    File root = tmp.newFolder();
    MemoryKeys keys = new MemoryKeys();
    DraftFiles files = new DraftFiles(keys, root);
    DraftBook book = new DraftBook(files, System::currentTimeMillis);
    DraftBook.Record saved = book.save(7, -9, 0, "本机草稿", null);
    assertNotNull(saved);
    File original = root.listFiles()[0];
    byte[] before = Files.readAllBytes(original.toPath());
    SecretKey old = keys.current;
    keys.current = null;
    assertThrows(IOException.class, () -> files.read(saved.key()));
    assertThrows(IOException.class, () -> files.write(saved.key(), new byte[] {3}));
    assertThrows(IOException.class, () -> book.save(8, -9, 0, "另一份", null));
    keys.unavailable = true;
    assertThrows(IOException.class, () -> files.write(saved.key(), new byte[] {4}));
    assertEquals(1, keys.creations);
    assertEquals(1, root.listFiles().length);
    assertArrayEquals(before, Files.readAllBytes(original.toPath()));
    keys.unavailable = false;
    keys.current = old;
    assertTrue(saved.same(book.read(saved.key())));
  }

  @Test
  public void missingKeyPreservesAtomicFileRecoveryArtifacts() throws Exception {
    for (String suffix : new String[] {".bak", ".new"}) {
      File root = tmp.newFolder();
      MemoryKeys keys = new MemoryKeys();
      DraftFiles files = new DraftFiles(keys, root);
      files.write("old", new byte[] {5});
      File original = root.listFiles()[0];
      File artifact = new File(original + suffix);
      Files.move(original.toPath(), artifact.toPath());
      byte[] before = Files.readAllBytes(artifact.toPath());
      keys.current = null;
      if (suffix.equals(".bak")) assertThrows(IOException.class, () -> files.read("old"));
      assertThrows(IOException.class, () -> files.write("old", new byte[] {6}));
      assertEquals(1, keys.creations);
      assertFalse(original.exists());
      assertArrayEquals(before, Files.readAllBytes(artifact.toPath()));
    }
  }

  @Test
  public void directoryListingFailureDoesNotAuthorizeKeyCreation() throws Exception {
    File root =
        new File(tmp.newFolder().getPath()) {
          @Override
          public String[] list() {
            return null;
          }
        };
    MemoryKeys keys = new MemoryKeys();
    DraftFiles files = new DraftFiles(keys, root);
    assertThrows(IOException.class, () -> files.write("first", new byte[] {7}));
    assertEquals(0, keys.creations);
    assertEquals(0, new File(root.getPath()).listFiles().length);
  }

  @Test
  public void encryptedFileRestoresOnlyScopedApprovalOnceAfterRestart() throws Exception {
    // The JVM provides a temporary AES key. Android Keystore requires a separate device test.
    SecretKey secret = KeyGenerator.getInstance("AES").generateKey();
    File root = tmp.newFolder();
    DraftBook before = new DraftBook(new DraftFiles(root, secret), System::currentTimeMillis);
    String text = "这是只保存在本机的待审批文本";
    DraftBook.Record a = before.save(7, -9, 0, text, null);
    assertNotNull(a);
    assertEquals(1, root.listFiles().length);
    byte[] file = Files.readAllBytes(root.listFiles()[0].toPath());
    assertFalse(new String(file, StandardCharsets.UTF_8).contains(text));
    DraftBook after = new DraftBook(new DraftFiles(root, secret), System::currentTimeMillis);
    assertNull(after.read(DraftBook.key(8, -9, 0)));
    assertNull(after.read(DraftBook.key(7, -9, 12)));
    DraftBook.Record loaded = after.read(a.key());
    assertTrue(a.same(loaded));
    assertEquals(text, loaded.text);
    assertTrue(after.consume(loaded));
    assertFalse(before.consume(a));
    assertEquals(0, root.listFiles().length);
  }
}
