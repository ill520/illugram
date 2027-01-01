// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import javax.crypto.KeyGenerator;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN")
public final class TemplateFilesTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();
  private static final String MINE = "reply-templates/v1/7";
  private static final String OTHER = "reply-templates/v1/8";
  private File legacyDir, accountDir;
  private DraftFiles legacy, own;
  private TemplateFiles store;

  @Before
  public void setUp() throws Exception {
    legacyDir = new File(tmp.getRoot(), "flux-drafts-v1");
    accountDir = new File(tmp.getRoot(), "flux-templates-v2/account");
    KeyGenerator keys = KeyGenerator.getInstance("AES");
    legacy = new DraftFiles(legacyDir, keys.generateKey());
    own = new DraftFiles(accountDir, keys.generateKey());
    store = new TemplateFiles(legacy, own);
  }

  private static byte[] template(String text) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (DataOutputStream output = new DataOutputStream(bytes)) {
      output.writeByte(1);
      output.writeUTF(text);
    }
    return bytes.toByteArray();
  }

  @Test
  public void firstUseAllowsBothMissingAccountDirectories() throws Exception {
    assertFalse(accountDir.getParentFile().exists());
    assertNull(store.read(MINE));
    store.write(MINE, template("首次保存"));
    assertArrayEquals(template("首次保存"), legacy.read(MINE));
    store.remove(MINE);
    assertNull(store.read(MINE));
  }

  private void prepareIndependentStore() throws Exception {
    legacy.write(OTHER, template("乙的模板"));
    // 共享库暂时没有旧密钥，甲首次保存时使用独立库。随后恢复共享库。
    TemplateFiles first = new TemplateFiles(new DraftFiles(legacyDir, null), own);
    assertNull(first.read(MINE));
    first.write(MINE, template("甲的原模板"));
    assertArrayEquals(template("甲的原模板"), store.read(MINE));
    assertNull(legacy.read(MINE));
  }

  @Test
  public void unavailableLegacyDirectoryCannotBeMistakenForFirstUse() throws Exception {
    legacy.write(MINE, template("旧库原模板"));
    File aside = new File(tmp.getRoot(), "aside");
    Files.move(legacyDir.toPath(), aside.toPath());
    Files.createFile(legacyDir.toPath());
    try {
      assertThrows(IOException.class, () -> store.read(MINE));
      assertThrows(IOException.class, () -> store.remove(MINE));
    } finally {
      Files.delete(legacyDir.toPath());
      Files.move(aside.toPath(), legacyDir.toPath());
    }
    assertArrayEquals(template("旧库原模板"), store.read(MINE));
  }

  @Test
  public void inaccessibleAccountStoreIsNotAnEmptyList() throws Exception {
    prepareIndependentStore();
    File aside = new File(tmp.getRoot(), "aside");
    Files.move(accountDir.toPath(), aside.toPath());
    Files.createFile(accountDir.toPath());
    try {
      assertThrows(IOException.class, () -> store.read(MINE));
    } finally {
      Files.delete(accountDir.toPath());
      Files.move(aside.toPath(), accountDir.toPath());
    }
    assertArrayEquals(template("甲的原模板"), store.read(MINE));
  }

  @Test
  public void unavailableParentCannotRedirectConfirmedSaveToLegacy() throws Exception {
    prepareIndependentStore();
    File parent = accountDir.getParentFile(), aside = new File(tmp.getRoot(), "aside");
    Files.move(parent.toPath(), aside.toPath());
    Files.createFile(parent.toPath());
    boolean saved = false;
    try {
      store.write(MINE, template("甲的新模板"));
      saved = true;
    } catch (IOException expected) {
      // 拒绝保存后允许用户在目录恢复时重试。
    } finally {
      Files.delete(parent.toPath());
      Files.move(aside.toPath(), parent.toPath());
    }
    assertArrayEquals(template("乙的模板"), legacy.read(OTHER));
    if (saved) assertArrayEquals("已确认保存的模板在目录恢复后消失",
        template("甲的新模板"), store.read(MINE));
    assertFalse("独立库不可用时必须拒绝保存", saved);
    assertNull(legacy.read(MINE));
    assertArrayEquals(template("甲的原模板"), store.read(MINE));
    store.write(MINE, template("甲的新模板"));
    assertArrayEquals(template("甲的新模板"), store.read(MINE));
  }
}
