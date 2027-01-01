# SPDX-License-Identifier: GPL-2.0-or-later
"""B8.6 运行实际外观代码与绑定点。用内存偏好和可测的 View 替身，不读取账号或聊天。"""
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest


def section(source, start, end):
    pos = source.index(start)
    return source[pos:source.index(end, pos)]


class AppearanceTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        layers = tools["LAYERS"]
        if "b8-appearance" not in layers["CORE"]:
            layers["CORE"] += ("b8-appearance",)
        cls.jdk = tools["jdk_bin"]()
        prefix = "TMessagesProj/src/main/java/"
        msg, cell, dialog, scale, home = tools["patched_sources"](*(prefix + p + ".java" for p in (
            "org/telegram/messenger/MessageObject", "org/telegram/ui/Cells/ChatMessageCell",
            "org/telegram/ui/Cells/DialogCell", "it/belloworld/mercurygram/MgDialogTextScale",
            "org/telegram/ui/DialogsActivity")))
        cls.home = home
        cls.dialog = dialog
        temp = tempfile.TemporaryDirectory(prefix="appearance-")
        cls.addClassCleanup(temp.cleanup)
        cls.root = root = Path(temp.name)
        path = prefix + "org/telegram/ui/IllgramAppearance.java"
        subprocess.run(["git", "apply", "--whitespace=error-all", "--include=" + path,
                        layers["LAYERS"] / "b8-appearance.patch"], cwd=root, check=True)
        helper = (root / path).read_text(encoding="utf-8")
        parts = {
            "UI": helper[helper.index("public final class IllgramAppearance"):],
            "SCALE": scale[scale.index("public final class MgDialogTextScale"):],
            "MESSAGE": section(msg, "public int illgramStickerPercent()", "public int getApproximateHeight(boolean fast)"),
            "ESTIMATE": section(msg, "return org.telegram.ui.IllgramAppearance.scaleSticker(photoHeight,", "\n"),
            "REBIND": section(cell, "int stickerPercent = messageObject.", "if (!messageChanged && effectId"),
            "SIZE": section(cell, "photoWidth = org.telegram.ui.IllgramAppearance.", "Object parentObject = messageObject;"),
            "USER": section(dialog, "avatarDrawable.setInfo(currentAccount, user);", "} else if (chat != null) {"),
            "RADIUS": section(dialog, "final int avatarRadius;", "\n        }"),
        }
        code = HARNESS
        for key, body in parts.items():
            code = code.replace("@" + key + "@", body.replace("org.telegram.ui.", ""))
        java = root / "Appearance.java"
        java.write_text(code, encoding="utf-8")
        subprocess.run([cls.jdk / "javac", "-proc:none", "--release", "17", "-encoding", "UTF-8",
                        "-cp", root, java], check=True, timeout=30)

    def run_case(self, name):
        subprocess.run([self.jdk / "java", "-ea", "-cp", self.root, "Appearance", name], check=True, timeout=10)

    def test_stickers_and_height_cache(self):
        self.run_case("stickers")

    def test_special_avatars_and_stories(self):
        self.run_case("radius")

    def test_recycled_user_placeholders(self):
        self.run_case("recycle")

    def test_story_loading_and_rebinding(self):
        self.run_case("loading")

    def test_density_large_text_and_archive(self):
        self.assertIn("MgDialogTextScale.rowExtra(", self.dialog)
        self.assertRegex(self.home, r"MgDialogTextScale\.rowExtra\(.*?\).*?PullForegroundDrawable\.SNAP_HEIGHT")
        self.run_case("density")

    def test_live_preview(self):
        self.run_case("preview")

    def test_all_switches_and_corrupt_choices(self):
        self.run_case("switches")


HARNESS = """
import java.util.*;
class Appearance {
    static @UI@
    static @SCALE@
    static int dp(float n) { return (int)Math.ceil(n); }
    static class IllgramFeatures {
        static Set<String> enabled = new HashSet<>();
        static Map<String,Integer> values = new HashMap<>();
        static boolean on(String key) { return enabled.contains(key); }
        static int value(String key, int fallback) { return values.getOrDefault(key,fallback); }
    }
    static class AndroidUtilities {
        static AndroidUtilities displaySize = new AndroidUtilities();
        int x=360, y=640;
        static boolean isTablet() { return false; }
        static int getMinTabletSide() { return 640; }
    }
    static class Context {
        Context getResources() { return this; } Context getConfiguration() { return this; }
        float fontScale=1;
    }
    static class ApplicationLoader { static Context applicationContext=new Context(); }
    static class UiText { static String pick(String zh, String en) { return en; } }
    static class SharedConfig { static boolean useThreeLinesLayout; }
    static class Theme {
        static int key_avatar_backgroundBlue,key_avatar_backgroundViolet,key_avatar_text,key_chats_name,key_chats_nameMessage,key_chats_message;
        static int getColor(int key) { return key; }
    }
    static class TextUtils { static class TruncateAt { static int END; } }
    static class Gravity { static int CENTER_VERTICAL,CENTER,CENTER_HORIZONTAL; }
    static class TypedValue { static int COMPLEX_UNIT_PX; }
    static class Typeface { static int DEFAULT_BOLD; }
    static final int MATCH_PARENT=-1, WRAP_CONTENT=-2;
    static class GradientDrawable {
        float corner; void setColor(int c) {} void setCornerRadius(float value) { corner=value; }
    }
    static class View {
        List<View> children=new ArrayList<>(); GradientDrawable bg; int w,h;
        View(Context c) {} Context getContext() { return ApplicationLoader.applicationContext; }
        void setBackground(GradientDrawable value) { bg=value; }
        void setGravity(int n) {} void setContentDescription(String text) {}
        View child(int pos) { return children.get(pos); }
    }
    static class LinearLayout extends View {
        static int VERTICAL;
        static class LayoutParams {
            int w,h; LayoutParams(int width,int height,float... weight) { w=width; h=height; }
        }
        LinearLayout(Context c) { super(c); }
        void setPadding(int... p) {} void setPaddingRelative(int... p) {} void setOrientation(int axis) {}
        void addView(View v,LayoutParams p) { children.add(v); v.w=p.w; v.h=p.h; }
    }
    static class TextView extends View {
        TextView(Context c) { super(c); }
        void setSingleLine() {} void setEllipsize(int t) {} void setIncludeFontPadding(boolean enabled) {}
        void setTextColor(int c) {} void setTextSize(int unit,float size) {} void setTypeface(int face) {}
        void setText(String text) {}
    }
    static class Message {
        final int TYPE_STICKER=13, TYPE_ANIMATED_STICKER=15;
        boolean emoji,dice; int type=13,calls;
        boolean isAnimatedEmoji() { return emoji; } boolean isDice() { return dice; }
        @MESSAGE@
        int getApproximateHeight(boolean fast) { calls++; int photoHeight=120; @ESTIMATE@ }
    }
    final Message messageObject = new Message();
    int illgramStickerPercent=100;
    boolean bind(int expectedWidth,int expectedHeight) {
        boolean messageChanged=false;
        int photoWidth=160, photoHeight=120;
        @REBIND@
        @SIZE@
        assert photoWidth==expectedWidth && photoHeight==expectedHeight;
        assert messageObject.getApproximateHeightCached()==expectedHeight+14;
        return messageChanged;
    }
    boolean drawMonoforumAvatar,drawCommunityAvatar,useFromUserAsAvatar,isSavedDialog,isShareToStoryCell,isTopic;
    boolean isDialogCell=true,folder,forum,self,savedViewAsChats,stories,loading;
    boolean isMonoForumTopicDialog,useMeForMyMessages,anonymous,replies;
    static class UserObject {
        static boolean isReplyUser(Appearance user) { return user.replies; }
        static boolean isAnonymous(Appearance user) { return user.anonymous; }
        static boolean isUserSelf(Appearance user) { return user.self; }
    }
    static class AvatarDrawable {
        static final int AVATAR_TYPE_NORMAL=0,AVATAR_TYPE_REPLIES=12,AVATAR_TYPE_ANONYMOUS=21,
            AVATAR_TYPE_MY_NOTES=22,AVATAR_TYPE_SAVED=1;
        int type;
        void setInfo(int account,Appearance user) { type=AVATAR_TYPE_NORMAL; }
        int getAvatarType() { return type; }
        void setAvatarType(int value) { type=value; }
    }
    static class VectorAvatarThumbDrawable { static final int TYPE_SMALL=1; }
    final AvatarDrawable avatarDrawable=new AvatarDrawable();
    final Appearance avatarImage=this;
    int corner;
    void setRoundRadius(int value) { corner=value; }
    void setImage(Object... args) {}
    void setForUserOrChat(Object... args) {}
    int rebind() { @USER@ return radius(); }
    int currentDialogFolderId,currentAccount;
    Appearance chat=this,user=this;
    boolean isFolderCell() { return folder; } long getDialogId() { return 18; }
    static class MessagesController {
        static Appearance owner; static Appearance getInstance(int account) { return owner; }
    }
    Appearance getStoriesController() { return this; } boolean hasStories(long id) { return stories; }
    boolean isLoading(long id) { return loading; }
    static class StoriesUtilities {
        static int STATE_EMPTY=0,state; static int getPredictiveUnreadState(Appearance c,long id) { return state; }
    }
    int radius() { @RADIUS@ return avatarImage.corner; }
    View preview(String key,int value) { return IllgramAppearance.preview(new Context(), key, value); }
    public static void main(String[] args) {
        Appearance a=MessagesController.owner=new Appearance(); a.check(args[0]);
    }
    void check(String name) {
        Set<String> on=IllgramFeatures.enabled;
        Map<String,Integer> choices=IllgramFeatures.values;
        switch (name) {
        case "recycle":
            on.add("radius"); choices.put("radius",6);
            assert rebind()==6;
            anonymous=true; assert rebind()==28 : "匿名占位头像套用了普通圆角";
            anonymous=false; assert rebind()==6;
            replies=true; assert rebind()==28 : "回复占位头像套用了普通圆角";
            replies=false; self=true; assert rebind()==28 : "收藏占位头像套用了普通圆角";
            savedViewAsChats=true; assert rebind()==16;
            savedViewAsChats=false; isSavedDialog=true; assert rebind()==28;
            self=isSavedDialog=false; assert rebind()==6;
            on.clear(); assert rebind()==28; break;
        case "loading":
            on.add("radius"); choices.put("radius",6); assert rebind()==6;
            loading=true; assert rebind()==28 : "动态加载圈未保留原生圆形";
            loading=false; stories=true; assert rebind()==28;
            stories=false; assert rebind()==6; break;
        case "stickers":
            assert !bind(160,120);
            on.add("size"); assert bind(120,90); assert !bind(120,90); assert messageObject.calls==2;
            choices.put("size",60); messageObject.type=15; assert bind(96,72);
            messageObject.emoji=true; assert bind(160,120);
            messageObject.emoji=false; messageObject.dice=true; assert !bind(160,120);
            messageObject.dice=false; messageObject.type=1; assert !bind(160,120);
            messageObject.type=13; choices.put("size",90); assert bind(144,108);
            on.clear(); assert bind(160,120); break;
        case "radius":
            on.add("radius"); assert radius()==12;
            choices.put("radius",6); assert radius()==6;
            forum=true; assert radius()==16; drawCommunityAvatar=true; assert radius()==12;
            drawMonoforumAvatar=true; assert radius()==1;
            drawMonoforumAvatar=drawCommunityAvatar=forum=false;
            folder=true; assert radius()==28; folder=false;
            stories=true; assert radius()==28; stories=false;
            StoriesUtilities.state=1; assert radius()==28; StoriesUtilities.state=0;
            choices.put("radius",18); assert radius()==18; on.clear(); assert radius()==28; break;
        case "density":
            assert MgDialogTextScale.rowExtra(false)==0;
            on.add("density"); assert MgDialogTextScale.rowExtra(false)==8;
            ApplicationLoader.applicationContext.fontScale=2;
            int large=MgDialogTextScale.rowExtra(true);
            choices.put("density",12); assert MgDialogTextScale.rowExtra(true)==large+4;
            on.clear(); assert MgDialogTextScale.rowExtra(true)==large-8 && large>8; break;
        case "preview":
            assert preview("size",0).child(0).w==180 && preview("size",75).child(0).w==135;
            assert preview("radius",6).child(0).child(0).bg.corner==6;
            assert preview("radius",18).child(0).child(0).bg.corner==18;
            on.addAll(List.of("radius","density"));
            View rows=preview("density",4);
            assert rows.children.size()==2 && rows.child(1).h==74 && rows.child(1).child(0).bg.corner==12;
            assert preview("density",0).child(0).h==70 && preview("density",12).child(0).h==82;
            SharedConfig.useThreeLinesLayout=true;
            assert preview("radius",0).child(0).h==84 && preview("radius",0).child(0).child(0).bg.corner==28;
            assert choices.isEmpty(); break;
        case "switches":
            for(int mask=0;mask<8;mask++) {
                on.clear(); if((mask&1)!=0) on.add("size"); if((mask&2)!=0) on.add("density"); if((mask&4)!=0) on.add("radius");
                assert messageObject.illgramStickerPercent()==((mask&1)!=0?75:100);
                assert MgDialogTextScale.rowExtra(false)==((mask&2)!=0?8:0);
                assert radius()==((mask&4)!=0?12:28);
            }
            for(String k:on) choices.put(k,-1);
            assert radius()==28 && MgDialogTextScale.rowExtra(false)==0 && messageObject.illgramStickerPercent()==100;
            break;
        default: throw new AssertionError(name);
        }
    }
}
"""
