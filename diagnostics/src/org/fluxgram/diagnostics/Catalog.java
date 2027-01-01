// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.diagnostics;

import android.util.JsonReader;
import android.util.JsonToken;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Reads display-only identifiers from a single public model listing. */
public final class Catalog {
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final int MAX_MODELS = 2048;
    private static final int MAX_STRING_BYTES = 16 * 1024;
    private static final String SLUG = "[A-Za-z0-9][A-Za-z0-9._-]*";
    private static final Pattern ID = Pattern.compile(
            "~?" + SLUG + "(?:/" + SLUG + "(?::[A-Za-z0-9_-]+)?)?");

    private Catalog() {}

    public static List<String> parse(byte[] body) throws IOException {
        if (body == null || body.length == 0 || body.length > MAX_BYTES) throw invalid();
        checkBounds(body);
        Set<String> ids = new LinkedHashSet<>();
        try (JsonReader in = new JsonReader(new InputStreamReader(
                new ByteArrayInputStream(body), StandardCharsets.UTF_8.newDecoder()))) {
            in.beginObject();
            boolean seenData = false;
            while (in.hasNext()) {
                String name = in.nextName();
                if ("error".equals(name)) throw invalid();
                if (!"data".equals(name)) {
                    in.skipValue();
                    continue;
                }
                if (seenData) throw invalid();
                seenData = true;
                in.beginArray();
                while (in.hasNext()) {
                    if (ids.size() == MAX_MODELS || !ids.add(readId(in))) throw invalid();
                }
                in.endArray();
            }
            in.endObject();
            if (ids.isEmpty() || in.peek() != JsonToken.END_DOCUMENT) throw invalid();
        } catch (IOException | RuntimeException ignored) {
            // Platform exceptions can include untrusted response fragments.
            throw invalid();
        }
        return Collections.unmodifiableList(new ArrayList<>(ids));
    }

    private static String readId(JsonReader in) throws IOException {
        in.beginObject();
        String id = null;
        while (in.hasNext()) {
            if (!"id".equals(in.nextName())) {
                in.skipValue();
                continue;
            }
            if (id != null || in.peek() != JsonToken.STRING) throw invalid();
            id = in.nextString();
            if (id.length() > 128 || id.contains("..") || !ID.matcher(id).matches()) throw invalid();
        }
        in.endObject();
        if (id == null) throw invalid();
        return id;
    }

    // Limit parser stack and string allocations even in ignored metadata.
    private static void checkBounds(byte[] body) throws IOException {
        int depth = 0;
        for (int i = 0; i < body.length; i++) {
            int c = body[i] & 255;
            if (c == '{' || c == '[') {
                if (++depth > 32) throw invalid();
            } else if (c == '}' || c == ']') {
                if (--depth < 0) throw invalid();
            } else if (c == '"') {
                int start = i;
                while (++i < body.length && body[i] != '"') {
                    if ((body[i] & 255) < 32) throw invalid();
                    if (body[i] == '\\') {
                        if (++i >= body.length || "\"\\/bfnrtu".indexOf(body[i]) < 0) throw invalid();
                        if (body[i] == 'u') {
                            for (int n = 0; n < 4; n++) {
                                if (++i >= body.length || Character.digit(body[i], 16) < 0) throw invalid();
                            }
                        }
                    }
                    if (i - start > MAX_STRING_BYTES) throw invalid();
                }
                if (i >= body.length) throw invalid();
            }
        }
        if (depth != 0) throw invalid();
    }

    private static IOException invalid() {
        return new IOException("Invalid catalog");
    }
}
