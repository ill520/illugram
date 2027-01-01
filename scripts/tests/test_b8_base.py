# SPDX-License-Identifier: GPL-2.0-or-later
"""离线执行真实开关读写，只替换设备存储和应用上下文。"""
import tempfile
import unittest
from pathlib import Path

from b8_sources import added_java, compile_run

STUBS = {
    "SettingsRegistry.java": (Path(__file__).resolve().parents[2] /
        "android/src/org/fluxgram/ui/SettingsRegistry.java").read_text(encoding="utf-8"),
    "Context.java": """package android.content;
public class Context {
    public static final int MODE_PRIVATE=0;
    public final SharedPreferences store = new SharedPreferences();
    public SharedPreferences getSharedPreferences(String name, int mode) {
        assert name.equals("illgram-features-v1") && mode == MODE_PRIVATE;
        return store;
    }
}""",
    "SharedPreferences.java": """package android.content;
import java.util.*;
public class SharedPreferences {
    public final Map<String,Object> data = new HashMap<>();
    public boolean getBoolean(String key, boolean def) { return (boolean)data.getOrDefault(key,def); }
    public int getInt(String key, int def) { return (int)data.getOrDefault(key,def); }
    public SharedPreferences edit() { return this; }
    public SharedPreferences putBoolean(String key, boolean v) { data.put(key,v); return this; }
    public SharedPreferences putInt(String key, int v) { data.put(key,v); return this; }
    public void apply() {}
}""",
    "ApplicationLoader.java": """package org.telegram.messenger;
public class ApplicationLoader { public static android.content.Context applicationContext; }"""
}


class FeatureBaseTest(unittest.TestCase):
    def test_switches_and_menu_roundtrip(self):
        with tempfile.TemporaryDirectory() as tmp:
            compile_run(tmp, {**STUBS, "IllgramFeatures.java": added_java(tmp, "base", "IllgramFeatures"),
                              "Proof.java": PROOF}, "org.telegram.ui.Proof")


PROOF = """package org.telegram.ui;
import static org.telegram.ui.IllgramFeatures.*;
import org.telegram.messenger.ApplicationLoader;
class Proof {
    public static void main(String[] args) {
        assert !on("double") && value("double", 3)==3;
        ApplicationLoader.applicationContext = new android.content.Context();
        assert !on("double") && !on("menu") && value("double", 0)==0;
        for (String name : new String[]{"recipient", "servicetime", "recent", "keepphotos", "keepburned", "screenshots", "resend"}) {
            assert on(name) : name;
            assert !ApplicationLoader.applicationContext.store.data.containsKey("on."+name);
            enable(name, false);
            assert !on(name) : name;
            enable(name, true);
            assert on(name) : name;
        }
        assert !on("unknown") && !on("voice") && !on("quality");
        choose("double", 4);
        assert on("double") && value("double", 0)==4 && !on("menu");
        enable("double", false);
        assert !on("double") && value("double", 0)==4;
        saveMenu(3628799,1023);
        for (int[] pair : new int[][]{{-1,0},{3628800,0},{0,-1},{0,1024}}) {
            try { saveMenu(pair[0],pair[1]); throw new AssertionError(); }
            catch (IllegalArgumentException expected) {}
        }
        assert value("menu_order",0)==3628799 && value("menu_hidden",0)==1023;
        assert !on("menu");
    }
}"""
