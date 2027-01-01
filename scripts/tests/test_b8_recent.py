# SPDX-License-Identifier: GPL-2.0-or-later
"""最近贴纸。执行实际网格重建、末行留白与重附分支。"""
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest


LAYER = "b8-recent"
SOURCE = "TMessagesProj/src/main/java/org/telegram/ui/Components/EmojiView.java"


def section(src, start, end):
    i = src.index(start)
    return src[i:src.index(end, i)]


class RecentTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        layers = tools["LAYERS"]
        layers["CORE"] = tuple(p for p in layers["CORE"] if p != LAYER)
        cls.before, = tools["patched_sources"](SOURCE)
        layers["CORE"] += (LAYER,)
        cls.after, = tools["patched_sources"](SOURCE)
        cls.jdk = tools["jdk_bin"]()
        work = tempfile.TemporaryDirectory(prefix="illgram-recent-")
        cls.addClassCleanup(work.cleanup)
        cls.root = Path(work.name)
        java = cls.root / "Probe.java"
        java.write_text("import java.util.*;\n" + probe(cls.before, "Before") + probe(cls.after, "After"),
                        encoding="utf-8")
        subprocess.run([cls.jdk / "javac", "-proc:none", "--release", "17", "-encoding", "UTF-8",
                        "-cp", cls.root, "-d", cls.root, java], check=True, timeout=30)

    def run_case(self, case, name="After"):
        return subprocess.run([self.jdk / "java", "-ea", "-cp", self.root, name, case],
                              capture_output=True, text=True, timeout=10)

    def test_without_layer(self):
        old = self.run_case("toggle", "Before")
        self.assertNotEqual(old.returncode, 0)
        self.assertIn("AssertionError: not two rows", old.stderr)

    def test_switch(self):
        result = self.run_case("toggle")
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_width_empty_and_footer(self):
        result = self.run_case("width")
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_reattach_original_headers_and_freeze(self):
        result = self.run_case("attach")
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_no_history_or_search_changes(self):
        for marker, end in (("private void checkDocuments(boolean isGif)", "private class StickersGridAdapter"),
                            ("private class StickersSearchGridAdapter", "private boolean frozen;")):
            self.assertEqual(section(self.before, marker, end), section(self.after, marker, end))
        self.assertEqual(self.after.count("object == recentStickers"), 2)
        self.assertIn("cell.setRecent(recentStickers.contains(sticker))", self.after)
        self.assertIn("R.string.ClearRecentStickersAlertTitle", self.after)


def probe(src, name):
    grid = section(src, "private class StickersGridAdapter", "public static class EmojiPackExpand")
    cap = section(grid, "private int totalItems;", "public StickersGridAdapter(")
    build = section(grid, "private void updateItems()", "        @Override\n        public void notifyItemRangeRemoved")
    footer = section(grid, "int height = pager.getHeight()", "cell.setHeight(height > 0")
    attach = section(src, "private boolean visibleObserversGroupHasRecents;", "public void setVisibility(int visibility)")
    start = "if (stickersGridAdapter != null) {"
    attach = section(attach, start, "            observersGroup")[len(start):]
    return (HARNESS.replace("@CLASS@", name).replace("@CAP@", cap).replace("@BUILD@", build)
            .replace("@FOOTER@", footer).replace("@ATTACH@", attach).replace("org.telegram.ui.", ""))


HARNESS = """
class @CLASS@ {
    static class IllgramFeatures {
        static boolean enabled;
        static boolean on(String key){assert key.equals("recent"); return enabled;}
    }
    static class AndroidUtilities {
        static class displaySize {static int x=360;}
        static int dp(int n){return n;}
    }
    static class TLRPC {
        static class Document {}
        static class TL_documentEmpty extends Document {}
        static class TL_messages_stickerSet {ArrayList<Document> documents=new ArrayList<>();}
        static class StickerSetCovered { StickerSetCovered set=this; long id; }
    }
    static class MediaDataController {
        static MediaDataController getInstance(int account){return new MediaDataController();}
        ArrayList<TLRPC.StickerSetCovered> getFeaturedStickerSets(){return new ArrayList<>();}
    }
    static class MessagesController {
        static SharedPreferences getEmojiSettings(int account){return new SharedPreferences();}
    }
    static class SharedPreferences { long getLong(String key,long fallback){return fallback;} }
    @CLASS@ stickersLayoutManager=this, stickersGridAdapter=this, pager=this;
    int width=360, stickersPerRow, currentAccount, groupStickerPackNum=-10, groupStickerPackPosition, notifications;
    boolean disableStickerEditor, frozen;
    ArrayList<TLRPC.TL_messages_stickerSet> stickerSets=new ArrayList<>();
    ArrayList<TLRPC.StickerSetCovered> featuredStickerSets=new ArrayList<>();
    ArrayList<TLRPC.Document> favouriteStickers=new ArrayList<>(), recentStickers=new ArrayList<>();
    Map<Object,Object> cache=new HashMap<>(),cacheParents=new HashMap<>(),rowStartPack=new HashMap<>();
    Map<Object,Integer> positionToRow=new HashMap<>(),packStartPosition=new HashMap<>();
    int getMeasuredWidth(){return width;}
    int getHeight(){return 680;}
    void setSpanCount(int n){assert n>0;}
    void notifyDataSetChanged(){notifications++;updateItems();}
    void attach(){@ATTACH@}
    @CAP@
    @BUILD@
    int footer(ArrayList<TLRPC.Document> documents){ @FOOTER@ return height; }
    void run(String kind){
        for(int i=0;i<27;i++) recentStickers.add(new TLRPC.Document());
        for(int i=0;i<13;i++) favouriteStickers.add(new TLRPC.Document());
        TLRPC.TL_messages_stickerSet pack=new TLRPC.TL_messages_stickerSet();
        for(int i=0;i<17;i++) pack.documents.add(new TLRPC.Document());
        stickerSets.add(pack);
        List<TLRPC.Document> original=List.copyOf(recentStickers);
        updateItems();
        int start=packStartPosition.get("recent");
        assert start==17 && packStartPosition.get(pack)==start+31;
        assert cache.get(start+27)==original.get(26);
        IllgramFeatures.enabled=true;
        if(kind.equals("toggle")){
            updateItems();
            assert packStartPosition.get(pack)==start+11:"not two rows";
            assert cache.get(start+10)==original.get(9) && cache.get(start+11)==pack;
            assert !cache.containsValue(original.get(10)) && cache.containsValue(pack.documents.get(16));
            assert cache.get(start)==recentStickers && cache.get(1)==favouriteStickers;
            assert cache.get(14)==favouriteStickers.get(12);
            assert positionToRow.get(start+10)==positionToRow.get(start)+2;
            assert "recent".equals(rowStartPack.get(positionToRow.get(start+10)));
            assert totalItems==start+11+21;
            IllgramFeatures.enabled=false;
            updateItems();
            assert cache.get(start+27)==original.get(26) && recentStickers.equals(original);
        } else if(kind.equals("attach")){
            attach();
            assert notifications==1 && packStartPosition.get(pack)==start+11;
            attach(); assert notifications==1;
            frozen=true; IllgramFeatures.enabled=false;
            updateItems();
            assert packStartPosition.get(pack)==start+11;
            frozen=false; attach();
            assert packStartPosition.get(pack)==start+31 && recentStickers.equals(original);
        } else {
            for(int w:new int[]{0,320,360,720,1080}){
                width=w;
                updateItems();
                int columns=(w==0?360:w)/72;
                int rows=Math.min(2,(27+columns-1)/columns);
                assert packStartPosition.get(pack)-packStartPosition.get("recent")==rows*columns+1;
                assert footer(recentStickers)==680-82*rows;
                assert footer(favouriteStickers)==680-82*((13+columns-1)/columns);
                assert recentStickers.equals(original);
            }
            recentStickers.clear();
            updateItems();
            assert packStartPosition.get(pack).equals(packStartPosition.get("recent"));
            assert cache.get(packStartPosition.get(pack)+1) instanceof TLRPC.TL_documentEmpty;
            assert pack.documents.size()==17;
            disableStickerEditor=true;
            updateItems();
            assert cache.get(packStartPosition.get(pack)+1)==pack.documents.get(0);
        }
    }
    public static void main(String[] args){ new @CLASS@().run(args[0]); }
}
"""
