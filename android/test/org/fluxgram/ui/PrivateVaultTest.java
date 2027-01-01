// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

import static org.junit.Assert.*;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** JVM-only fixtures. Neither a device keystore nor an application directory is opened. */
public final class PrivateVaultTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();
  private File root;
  private SecretKey key;
  private PrivateVault vault;

  @Before
  public void setup() throws Exception {
    root = tmp.newFolder();
    key = KeyGenerator.getInstance("AES").generateKey();
    vault = new PrivateVault(root, key);
  }

  private Path entry(String slot) {
    return root.toPath().resolve(slot + ".vault");
  }

  @Test
  public void encryptedReplacementSurvivesReopenAndInterruptedWrite() throws Exception {
    String value = "仅限离线测试的私密配置 0123456789";
    assertNull(vault.get("model-2-0"));
    vault.put("model-2-0", value);
    byte[] first = Files.readAllBytes(entry("model-2-0"));
    assertFalse(new String(first, StandardCharsets.UTF_8).contains(value));
    vault.put("model-2-0", value);
    assertFalse(Arrays.equals(first, Files.readAllBytes(entry("model-2-0"))));
    PrivateVault reopened = new PrivateVault(root, key);
    assertEquals(value, reopened.get("model-2-0"));
    File blocked = new File(root, "model-2-0.vault.new");
    assertTrue(blocked.mkdir());
    assertThrows(IOException.class, () -> reopened.put("model-2-0", "写入中断"));
    assertEquals(value, reopened.get("model-2-0"));
    reopened.put("model-2-0", "替换成功");
    assertEquals("替换成功", vault.get("model-2-0"));
  }

  @Test
  public void wrongOrMissingKeyAndCorruptionNeverReturnPlaintext() throws Exception {
    vault.put("proxy-1", "临时设置");
    PrivateVault missing = new PrivateVault(root, null);
    assertThrows(IOException.class, () -> missing.get("proxy-1"));
    assertThrows(IOException.class, () -> missing.put("proxy-1", "不可覆盖"));
    PrivateVault other = new PrivateVault(root, KeyGenerator.getInstance("AES").generateKey());
    assertThrows(IOException.class, () -> other.get("proxy-1"));
    assertEquals("临时设置", vault.get("proxy-1"));
    Path path = entry("proxy-1");
    byte[] bytes = Files.readAllBytes(path);
    bytes[bytes.length - 1] ^= 1;
    Files.write(path, bytes);
    assertThrows(IOException.class, () -> vault.get("proxy-1"));
    Files.write(path, new byte[] {1, 2});
    assertThrows(IOException.class, () -> vault.get("proxy-1"));
  }

  @Test
  public void authenticatedSlotsRejectAccountAndPurposeSubstitution() throws Exception {
    vault.put("proxy-1", "甲");
    vault.put("proxy-2", "乙");
    byte[] first = Files.readAllBytes(entry("proxy-1"));
    Files.write(entry("proxy-1"), Files.readAllBytes(entry("proxy-2")));
    Files.write(entry("proxy-2"), first);
    Files.write(entry("archive-1"), first);
    for (String slot : Arrays.asList("proxy-1", "proxy-2", "archive-1")) {
      assertThrows(IOException.class, () -> vault.get(slot));
    }
  }

  @Test
  public void deletionAffectsOnlyRequestedAccountAndPurpose() throws Exception {
    vault.put("proxy-1", "甲");
    vault.put("proxy-2", "乙");
    vault.put("archive-1", "资料");
    Files.write(root.toPath().resolve("proxy-1.vault.new"), Files.readAllBytes(entry("proxy-1")));
    vault.remove("proxy-1");
    vault.remove("proxy-1");
    assertNull(vault.get("proxy-1"));
    assertFalse(new File(root, "proxy-1.vault.new").exists());
    assertEquals("乙", vault.get("proxy-2"));
    assertEquals("资料", vault.get("archive-1"));
  }

  @Test
  public void invalidSlotAndOversizedUtf8LeaveExistingValueAlone() throws Exception {
    char[] chars = new char[128 * 1024];
    Arrays.fill(chars, 'a');
    String limit = new String(chars);
    vault.put("archive-1", limit);
    chars[0] = '中';
    assertThrows(IOException.class, () -> vault.put("archive-1", new String(chars)));
    for (String bad : Arrays.asList("", "../archive-1", "Bad", "bad.value", "a/b", null)) {
      assertThrows(IOException.class, () -> vault.put(bad, "坏"));
      assertThrows(IOException.class, () -> vault.get(bad));
      assertThrows(IOException.class, () -> vault.remove(bad));
    }
    assertEquals(limit, vault.get("archive-1"));
  }
}
