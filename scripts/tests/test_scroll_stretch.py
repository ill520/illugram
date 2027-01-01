# SPDX-License-Identifier: GPL-2.0-or-later
"""重放固定宿主的边缘工厂，记录传给系统的拉伸请求，不模拟设备显示效果。"""
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest


class ScrollStretchTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        layers = tools["LAYERS"]
        if "scroll-stretch" not in layers["CORE"] and (layers["LAYERS"] / "scroll-stretch.patch").is_file():
            layers["CORE"] += ("scroll-stretch",)
        prefix = "TMessagesProj/src/main/java/org/telegram/ui/Components/"
        factory, cls.list_view = tools["patched_sources"](
            prefix + "EdgeEffectTrackerFactory.java", prefix + "RecyclerListView.java")
        cls.jdk = tools["jdk_bin"]()
        tmp = tempfile.TemporaryDirectory(prefix="scroll-stretch-")
        cls.addClassCleanup(tmp.cleanup)
        cls.root = Path(tmp.name)
        src = cls.root / "EdgeEffectTrackerFactory.java"
        src.write_text(HARNESS + factory[factory.index("public final class EdgeEffectTrackerFactory"):],
                       encoding="utf-8")
        subprocess.run([cls.jdk / "javac", "-proc:none", "--release", "17", "-cp", cls.root, src],
                       timeout=30, check=True)

    def check_edge(self, sdk, direction, suppressed):
        result = subprocess.run([self.jdk / "java", "-ea", "-cp", self.root, "Check",
                                 str(sdk), str(direction), str(suppressed)],
                                capture_output=True, text=True, timeout=10)
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_vertical_drag_and_fling(self):
        for sdk in (31, 36):
            for direction in (1, 3):
                with self.subTest(sdk=sdk, direction=direction):
                    self.check_edge(sdk, direction, True)

    def test_legacy_glow_and_horizontal_stretch(self):
        for sdk, direction in ((30, 1), (30, 3), (31, 0), (36, 2)):
            with self.subTest(sdk=sdk, direction=direction):
                self.check_edge(sdk, direction, False)

    def test_list_uses_tracking_factory(self):
        self.assertIn("setEdgeEffectFactory(edgeEffectTrackerFactory);", self.list_view)


HARNESS = """
import java.util.ArrayList;
@interface NonNull {}
class Canvas {}
class Build {
    static class VERSION { static int SDK_INT; }
    static class VERSION_CODES { static final int S = 31; }
}
class RecyclerView {
    Object getContext() { return this; }
    void removeCallbacks(Runnable r) {}
    void postOnAnimation(Runnable r) { r.run(); }
    static class EdgeEffectFactory {
        @interface EdgeDirection {}
        static final int DIRECTION_LEFT=0, DIRECTION_TOP=1, DIRECTION_RIGHT=2, DIRECTION_BOTTOM=3;
        protected EdgeEffect createEdgeEffect(RecyclerView view, int direction) { throw new AssertionError(); }
    }
}
class EdgeEffect {
    boolean active;
    EdgeEffect(Object context) {}
    public void setSize(int w, int h) {}
    public void finish() { active=false; }
    public boolean isFinished() { return !active; }
    public float getDistance() { return active ? .25f : 0; }
    public void onPull(float d) { active=true; }
    public void onPull(float d, float x) { active=true; }
    public float onPullDistance(float d, float x) { active=true; return d; }
    public void onAbsorb(int v) { active=true; }
    public void onRelease() { active=false; }
    public boolean draw(Canvas c) { return active; }
}
class Check {
    public static void main(String[] args) {
        Build.VERSION.SDK_INT = Integer.parseInt(args[0]);
        int dir = Integer.parseInt(args[1]);
        boolean blocked = Boolean.parseBoolean(args[2]);
        var factory = new EdgeEffectTrackerFactory();
        var events = new ArrayList<Boolean>();
        factory.addEdgeEffectListener((direction, visible) -> {
            assert direction == dir;
            events.add(visible);
        });
        var list = new RecyclerView();
        var edge = factory.createEdgeEffect(list, dir);
        edge.setSize(1080, 1920);
        for (String input : new String[]{"pull", "displaced", "absorb", "distance"}) {
            if (input.equals("distance") && Build.VERSION.SDK_INT < 31) continue;
            switch (input) {
                case "pull" -> edge.onPull(.25f);
                case "displaced" -> edge.onPull(.25f, .5f);
                case "absorb" -> edge.onAbsorb(2800);
                case "distance" -> {
                    float consumed = edge.onPullDistance(.25f, .5f);
                    assert consumed == (blocked ? 0f : .25f);
                }
            }
            assert edge.isFinished() == blocked : input + " reached the system edge effect";
            assert edge.draw(new Canvas()) == !blocked;
            assert factory.hasVisibleEdges() == !blocked;
            assert factory.getDistance(dir) == (blocked || Build.VERSION.SDK_INT < 31 ? 0f : .25f);
            edge.onRelease();
            assert !factory.hasVisibleEdges();
            assert events.equals(blocked ? java.util.List.of() : java.util.List.of(true, false));
            events.clear();
        }
    }
}
"""
