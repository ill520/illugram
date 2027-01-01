// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.fluxgram.preview.ProxyCatalog;
import org.fluxgram.preview.ProxyCatalog.Entry;
import org.junit.Test;

public final class ProxyCatalogTest {
  private static final String SOCKS = "socks5://sample:demo%40pass@demo.example:1080";
  private static final String MT = "https://t.me/proxy?server=192.0.2.7&port=443&secret=";
  private static final String HEX = "00112233445566778899aabbccddeeff";

  @Test
  public void normalizedDuplicatesAndAccountSafeLabels() {
    ProxyCatalog c =
        ProxyCatalog.parse(
            SOCKS
                + "\r\n"
                + "tg://socks?port=01080&server=DEMO.example&user=sample&pass=demo%40pass\n"
                + "https://telegram.me/socks?server=demo.example&port=1080\n"
                + MT
                + HEX);
    assertEquals(3, c.entries.size());
    assertEquals(1, c.duplicates);
    assertEquals(0, c.invalid + c.unsupported);
    for (Entry e : c.entries) {
      assertEquals(e.label, e.toString());
      assertFalse(e.label.contains("demo"));
      assertFalse(e.label.contains("sample"));
      assertFalse(e.label.contains("192.0.2"));
      assertFalse(e.label.contains(HEX));
      assertEquals(e.encode(), Entry.decode(e.encode()).encode());
      assertEquals(e.label, Entry.decode(e.encode()).label);
    }
    assertThrows(UnsupportedOperationException.class, () -> c.entries.clear());
  }

  @Test
  public void invalidAddressesPortsSecretsAndCredentials() {
    String[] bad = {
      "socks5://K.example:80",
      "socks5://name.123:80",
      "socks5://user:%20@demo.example:80",
      "socks5://demo.example:0",
      "socks5://127.1:80",
      "socks5://256.0.0.1:80",
      "socks5://-bad.example:2",
      "socks5://good..example:1",
      "socks5://host:65536",
      "socks5://[:::]:80",
      "socks5://[2001::2::1]:80",
      "socks5://2001:db8::1:80",
      "socks5://bad%00:x@demo.example:1080",
      "socks5://user:%ff@demo.example:1080",
      "socks5://user:%xy@demo.example:1",
      "socks5://user@demo.example:1",
      SOCKS + "?password=x",
      SOCKS + "#leak",
      "socks5://u:p@demo.example:10/extra",
      "tg://socks?server=x&port=80&port=81",
      "tg://socks?server=x&port=80&user=only",
      "tg://socks?server=x&port=80&user=a&pass=%0A",
      MT + HEX + "&unknown=1",
      MT + "abcd",
      MT + "dd" + HEX + "00",
      MT + "ee" + HEX + "0000",
      MT + HEX + "#bad",
      "socks5://" + repeat('a', 256) + ":x@demo.example:80",
      repeat('x', 2049)
    };
    for (int i = 0; i < bad.length; i++) {
      ProxyCatalog c = ProxyCatalog.parse(bad[i]);
      assertTrue("case " + i, c.entries.isEmpty());
      assertEquals("case " + i, 1, c.invalid);
    }
    IllegalArgumentException failure =
        assertThrows(
            IllegalArgumentException.class,
            () -> Entry.decode("tg://socks?server=demo.example&port=80&user=sample&pass=%xx"));
    assertEquals("Invalid proxy record", failure.getMessage());
    assertNull(failure.getCause());
    assertThrows(IllegalArgumentException.class, () -> Entry.decode(null));
  }

  @Test
  public void localBase64OnlyAndNoImplicitSubscription() {
    String decoded =
        SOCKS
            + "\n"
            + MT
            + "dd"
            + HEX
            + "\nhttps://list.example/private\nhttp://t.me/socks?server=x&port=1\nother://x";
    String text = Base64.getMimeEncoder().encodeToString(decoded.getBytes(StandardCharsets.UTF_8));
    ProxyCatalog c = ProxyCatalog.parse(text);
    assertEquals(2, c.entries.size());
    assertEquals(3, c.unsupported);
    assertEquals(0, c.invalid);
    assertEquals(1, ProxyCatalog.parse("YWJj===").invalid);
    assertEquals(1, ProxyCatalog.parse(repeat('x', 65537)).invalid);
    assertEquals(1, ProxyCatalog.parse(null).invalid);
    assertTrue(ProxyCatalog.parse("").entries.isEmpty());
  }

  @Test
  public void ipv6AndSecretFormatsNormalize() {
    ProxyCatalog c =
        ProxyCatalog.parse(
            "socks5://[2001:db8::1]:65535\n"
                + "https://t.me/socks?server=2001:0db8:0:0:0:0:0:1&port=65535\n"
                + MT
                + HEX
                + "\n"
                + MT
                + "ABEiM0RVZneImaq7zN3u_w\n"
                + MT
                + "ee"
                + HEX
                + "64656d6f2e6578616d706c65");
    assertEquals(3, c.entries.size());
    assertEquals(2, c.duplicates);
    assertEquals(0, c.invalid);
    for (Entry e : c.entries) assertEquals(e.encode(), Entry.decode(e.encode()).encode());
  }

  @Test
  public void localSubscriptionAliasesKeepOriginalLineNumbersAndNoDuplicateChoices() {
    String list =
        "\ufeff# local test\r\n \r\n"
            + "tg:socks?host=demo.example&port=1080\r\n"
            + "https://telegram.dog/socks?server=DEMO.example&port=1080\n"
            + "tg:proxy?host=192.0.2.7&port=443&secret="
            + HEX
            + "\n"
            + MT
            + HEX
            + "\nhttps://telegram.dog.example/socks?server=x&port=80\n"
            + "tg:socks?host=x&server=x&port=80";
    String encoded =
        Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(list.getBytes(StandardCharsets.UTF_8));
    for (String input : new String[] {list, "\ufeff" + encoded}) {
      ProxyCatalog c = ProxyCatalog.parse(input);
      assertEquals(!list.equals(input), c.decoded);
      assertEquals(2, c.entries.size());
      assertEquals(2, c.duplicates);
      assertEquals(1, c.invalid);
      assertEquals(1, c.unsupported);
      assertEquals(java.util.Arrays.asList(3, 5), c.sourceLines);
      assertEquals("tg://socks?server=demo.example&port=1080", c.entries.get(0).encode());
      assertTrue(c.problems.get(0).startsWith("第 7 行"));
      assertTrue(c.problems.get(1).startsWith("第 8 行"));
      assertThrows(UnsupportedOperationException.class, () -> c.sourceLines.clear());
    }
    String nested = Base64.getEncoder().encodeToString(encoded.getBytes(StandardCharsets.UTF_8));
    assertEquals(1, ProxyCatalog.parse(nested).invalid);
  }

  @Test
  public void partialImportsKeepBoundedRedactedDiagnostics() {
    StringBuilder text =
        new StringBuilder(
            "socks5://sample:synthetic%XX@demo.example:80\n"
                + "tg:socks?server=demo.example&port=65536\n"
                + "socks5://-bad.example:80\n"
                + MT
                + "synthetic\n");
    for (int i = 1; i <= 131; i++) text.append("socks5://demo.example:").append(i).append('\n');
    ProxyCatalog c = ProxyCatalog.parse(text.toString());
    assertEquals(128, c.entries.size());
    assertEquals(7, c.invalid);
    assertEquals(5, c.problems.size());
    assertTrue(c.problems.get(1).contains("端口"));
    assertTrue(c.problems.get(2).contains("地址"));
    assertTrue(c.problems.get(3).contains("密钥"));
    assertTrue(c.problems.get(4).contains("分批导入"));
    for (String value : new String[] {"synthetic", "%XX", "example", "sample", "192.0.2.7"})
      assertFalse(c.problems.toString().contains(value));
    assertThrows(UnsupportedOperationException.class, () -> c.problems.clear());
  }

  private static String repeat(char c, int length) {
    return new String(new char[length]).replace('\0', c);
  }
}
