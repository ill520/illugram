// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.diagnostics;

import static org.junit.Assert.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34)
public final class CatalogTest {
    private static String row(String id) {
        return "{\"id\":\"" + id + "\"}";
    }

    private static String page(String rows) {
        return "{\"data\":[" + rows + "]}";
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static void reject(byte[] body) {
        try {
            Catalog.parse(body);
            fail("Unexpected success");
        } catch (IOException ex) {
            assertEquals("Invalid catalog", ex.getMessage());
            assertNull(ex.getCause());
            assertEquals(0, ex.getSuppressed().length);
        }
    }

    @Test public void keepsOrderAndIgnoresUntrustedMetadata() throws IOException {
        String json = "{\"links\":{\"next\":\"https://example.invalid/\"},\"data\":["
                + "{\"desc\":\"中文 \\\" [{\",\"id\":\"~vendor/model-1.2:free\","
                + "\"nested\":[{\"id\":\"skip\"}]}," + row("Model_v2") + "]}";
        assertEquals(Arrays.asList("~vendor/model-1.2:free", "Model_v2"), Catalog.parse(bytes(json)));
    }

    @Test public void rejectsInvalidOrAmbiguousStructure() {
        reject(null);
        for (String input : new String[] {"", "[]", "{}", page(""), page("null"), page("{}"),
                page("{\"id\":42}"), page("{\"id\":null}"), page("{\"id\":\"a\",\"id\":\"b\"}"),
                page(row("a") + "," + row("a")), "{\"data\":[],\"data\":[" + row("a") + "]}",
                "{\"error\":\"secret\",\"data\":[" + row("a") + "]}", page(row("a")) + "{}",
                page(row("a")) + "secret", "{\"data\":[", "{\"data\":{}}"}) {
            reject(bytes(input));
        }
    }

    @Test public void rejectsMalformedUtf8AndUnsafeText() {
        byte[] bad = bytes("{\"desc\":\"x\",\"data\":[" + row("a") + "]}");
        bad[9] = (byte) 0xff;
        reject(bad);
        for (String id : new String[] {"", "x y", "https://example.invalid", "javascript:alert",
                "a/../b", "a?x", "a#frag", "x\\n", "x\n", "x\\u202e", "x\\q", "x％", "\\u+061",
                String.join("", Collections.nCopies(129, "x"))}) {
            reject(bytes(page(row(id))));
        }
    }

    @Test public void boundsSizeAndDepth() throws IOException {
        byte[] page = bytes(page(row("a")));
        byte[] large = Arrays.copyOf(page, 4 * 1024 * 1024);
        Arrays.fill(large, page.length, large.length, (byte) ' ');
        assertEquals(Collections.singletonList("a"), Catalog.parse(large));
        byte[] over = Arrays.copyOf(large, large.length + 1);
        over[large.length] = ' ';
        reject(over);
        String deep = "0";
        for (int i = 0; i < 32; i++) deep = "[" + deep + "]";
        reject(bytes("{\"meta\":" + deep + ",\"data\":[" + row("a") + "]}"));
        String huge = String.join("", Collections.nCopies(16385, "x"));
        reject(bytes("{\"meta\":\"" + huge + "\",\"data\":[" + row("a") + "]}"));
        String escaped = huge.substring(0, 16379) + "\\u0041";
        reject(bytes("{\"meta\":\"" + escaped + "\",\"data\":[" + row("a") + "]}"));
    }

    @Test public void limitsModelCount() throws IOException {
        StringBuilder rows = new StringBuilder(row("m0"));
        for (int i = 1; i < 2048; i++) rows.append(',').append(row("m" + i));
        assertEquals(2048, Catalog.parse(bytes(page(rows.toString()))).size());
        reject(bytes(page(rows.append(',').append(row("last")).toString())));
    }
}
