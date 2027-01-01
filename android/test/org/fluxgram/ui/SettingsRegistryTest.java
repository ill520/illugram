// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;
import static org.fluxgram.ui.SettingsRegistry.*;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN")
public class SettingsRegistryTest {
  private final SettingsHub hub = new SettingsHub(item ->
      item.defaultOn == null ? SettingsHub.action() : SettingsHub.checked(item.defaultOn));

  // f923d43 的独立快照，按登记顺序记录编号、分组、存储范围、键、默认值和原中英文名。
  private static final String[] ORIGINAL = {
      "INBOX|CHAT|TOOL|null|null|收件箱|Inbox",
      "SEARCH|CHAT|TOOL|null|null|搜索聊天|Search chats",
      "REPORT|CHAT|TOOL|null|null|今天|Today",
      "TODO|CHAT|TOOL|null|null|待办|Tasks",
      "TEMPLATES|CHAT|MODULE|replyTemplates|true|常用回复|Saved replies",
      "HIDE_CHAT_KEYBOARD|CHAT|ACCOUNT|hideChatKeyboard|false|滚动时收起键盘|Hide keyboard on scroll",
      "B8_RECIPIENT|CHAT|DEVICE|on.recipient|true|输入框提示收件人|Show recipient in the input field",
      "SHOW_CHAR_COUNTER|CHAT|ACCOUNT|showCharCounter|false|显示字数|Character count",
      "B8_VIBRATION|CHAT|DEVICE|on.vibration|false|滑动回复不振动|Mute swipe vibration",
      "DEFAULT_FOLDER|CHAT|ACCOUNT|null|null|默认文件夹|Default folder",
      "B8_SWIPE|CHAT|DEVICE|on.swipe|false|上滑留在当前频道|Stay in the current channel",
      "HIDE_ALL_TAB|CHAT|ACCOUNT|hideAllTab|false|隐藏全部聊天|Hide All Chats",
      "TRANSLATION|CHAT|DEVICE|null|null|翻译|Translation",
      "DISABLE_INSTANT_VIEW|CHAT|ACCOUNT|disableInstantView|false|跳过即时预览|Skip Instant View",
      "HTTP_EXTERNAL|CHAT|MODULE|httpExternal|true|HTTP 外开|Open HTTP externally",
      "B8_MENU|CHAT|DEVICE|on.menu|false|长按消息菜单|Message menu",
      "B8_DOUBLE|CHAT|DEVICE|on.double|false|双击消息|Double tap",
      "B8_VOICE|CHAT|DEVICE|on.voice|false|发送语音前试听|Review voice messages",
      "B8_STICKER|CHAT|DEVICE|on.sticker|false|发送贴纸前确认|Confirm stickers",
      "RECALL|MESSAGES|ACCOUNT|illgram_recall_v1|true|防撤回与编辑记录|Deleted messages and edit history",
      "REVIEW|MESSAGES|MODULE|draftReview|true|草稿审核|Draft review",
      "DRAFTS|MESSAGES|TOOL|null|null|待审批草稿|Pending drafts",
      "DELETE_FOR_ALL_DEFAULT|MESSAGES|ACCOUNT|deleteForAllByDefault|false|默认双方删除|Delete for both by default",
      "DISABLE_LINK_PREVIEWS|MESSAGES|ACCOUNT|disableLinkPreviews|false|关闭链接预览|Disable link previews",
      "DISABLE_CLOUD_DRAFTS|MESSAGES|ACCOUNT|disableCloudDrafts|false|草稿仅存本机|Local drafts only",
      "B8_SECONDS|MESSAGES|DEVICE|on.seconds|false|消息时间显示秒|Show seconds in chats",
      "B8_FOLD|MESSAGES|DEVICE|on.fold|false|折叠消息|Fold messages",
      "B8_SERVICETIME|MESSAGES|DEVICE|on.servicetime|true|群通知显示时间|Group event times",
      "DOWNLOAD|MEDIA|MODULE|parallelDownloads|true|并行下载|Parallel downloads",
      "B8_FASTUPLOAD|MEDIA|DEVICE|on.fastupload|false|并行上传|Parallel uploads",
      "INAPP_CAMERA|MEDIA|DEVICE|inappCamera|true|应用内相机|In-app camera",
      "B8_SINGLEVOICE|MEDIA|DEVICE|on.singlevoice|false|语音单条播放|Play one voice message",
      "B8_SKIPOWN|MEDIA|DEVICE|on.skipown|false|连播跳过自己的语音|Skip my voice messages",
      "HIDE_CAMERA_TILE|MEDIA|DEVICE|mg_hideCameraTile|false|隐藏相机入口|Hide camera tile",
      "B8_EDGES|MEDIA|DEVICE|on.edges|false|看图防误翻|Prevent accidental photo changes",
      "B8_PREVIEWMEDIA|MEDIA|DEVICE|on.previewmedia|false|链接图片直接看大图|Open preview images here",
      "REAR_ROUND_VIDEOS|MEDIA|ACCOUNT|rearRoundCamera|false|后置摄像头录制|Rear camera for video notes",
      "B8_VOLUME|MEDIA|DEVICE|on.volume|false|音量键不启用视频声音|Keep video previews muted",
      "DISABLE_LIVE_PHOTOS|MEDIA|ACCOUNT|disableLivePhotosByDefault|false|默认发送静态照片|Still photos by default",
      "DISABLE_PROXIMITY_SENSOR|MEDIA|DEVICE|mg_disableProximitySensor|false|停用距离感应|Disable proximity sensor",
      "TRANSCRIPTION|MEDIA|DEVICE|null|null|语音转文字|Voice transcription",
      "B8_QUALITY|MEDIA|DEVICE|on.quality|false|默认最高画质|Best quality by default",
      "BACKGROUND|NOTIFICATIONS|ACCOUNT|null|null|后台提醒检查|Notification check",
      "UNIFIED_PUSH|NOTIFICATIONS|DEVICE|null|null|推送服务|Push service",
      "HIDE_STORIES|APPEARANCE|ACCOUNT|hideStories|false|隐藏动态|Hide stories",
      "HIDE_PREMIUM_PROMO|APPEARANCE|ACCOUNT|hidePremiumPromo|false|隐藏会员推广|Hide Premium offers",
      "USE_SYSTEM_FONT|APPEARANCE|DEVICE|mg_useSystemFont|false|系统字体|System font",
      "EMOJI_PACK|APPEARANCE|DEVICE|null|null|表情符号|Emoji",
      "B8_THUMBS|APPEARANCE|DEVICE|on.thumbs|false|隐藏列表缩略图|Hide chat thumbnails",
      "B8_SIZE|APPEARANCE|DEVICE|on.size|false|贴纸大小|Sticker size",
      "B8_RECENT|APPEARANCE|DEVICE|on.recent|true|最近贴纸只显示两行|Limit recent stickers to two rows",
      "B8_DENSITY|APPEARANCE|DEVICE|on.density|false|聊天列表间距|Chat list spacing",
      "B8_RADIUS|APPEARANCE|DEVICE|on.radius|false|头像圆角|Avatar corners",
      "PERMISSIONS|PRIVACY|TOOL|null|null|聊天授权|Chat permissions",
      "HIDE_PREVIEWS|PRIVACY|DEVICE|hidePreviews|false|隐藏消息预览|Hide message previews",
      "DISABLE_GLOBAL_SEARCH|PRIVACY|ACCOUNT|disableGlobalSearch|false|关闭全局搜索|Disable global search",
      "STRIP_TRACKING_PARAMS|PRIVACY|ACCOUNT|stripTrackingParams|false|移除跟踪参数|Strip tracking parameters",
      "CONFIRM_INTERNAL_LINKS|PRIVACY|ACCOUNT|confirmInternalLinks|false|打开站内链接前确认|Confirm internal links",
      "PREFER_SECRET_CHATS|PRIVACY|ACCOUNT|preferSecretChats|false|优先秘密聊天|Prefer secret chats",
      "SECRET_CHAT_ACCESSIBILITY|PRIVACY|ACCOUNT|secretChatAccessibility|false|允许无障碍读取秘密聊天|Secret chat accessibility",
      "DISABLE_AI_EDITOR|PRIVACY|ACCOUNT|disableAiEditor|false|隐藏 Telegram 智能改写|Hide Telegram rewriting",
      "DISABLE_AI_SUMMARY|PRIVACY|ACCOUNT|disableAiSummary|false|隐藏 Telegram 智能摘要|Hide Telegram summaries",
      "REDUCE_TRACKING_FINGERPRINT|PRIVACY|DEVICE|mg_reduceTrackingFingerprint|false|减少设备跟踪|Reduce fingerprinting",
      "TOR_SETTINGS|PRIVACY|DEVICE|null|null|Tor|Tor",
      "ACCOUNTS|ACCOUNTS_GROUP|TOOL|null|null|筛选账号|Filter accounts",
      "HIDDEN_ACCOUNTS|ACCOUNTS_GROUP|DEVICE|null|null|隐藏账号|Hidden accounts",
      "ACCOUNT_ORDER|ACCOUNTS_GROUP|DEVICE|null|null|账号顺序|Account order",
      "LOCAL_EXPORT|DATA|MODULE|localExport|true|本地导出|Local exports",
      "ARCHIVE|DATA|TOOL|null|null|打开本地导出文件|Open an export",
      "VAULT|DATA|ACCOUNT|null|null|加密保险箱|Encrypted vault",
      "VAULT_LOCK|DATA|ACCOUNT|null|null|立即锁定保险箱|Lock vault now",
      "CLEAR_SAVED_HISTORY|DATA|DEVICE|null|null|清除旧版历史|Clear legacy history",
      "B8_BACKUP|DATA|DEVICE|on.backup|false|导入与导出设置|Transfer settings",
      "VERSION|ABOUT|DEVICE|null|null|illugram|illugram",
  };

  @Test public void namesKeepOrderStorageDefaultsAndBilingualSearch() {
    assertEquals(74, ORIGINAL.length);
    assertEquals(91, values().length);
    List<SettingsRegistry> expected = new ArrayList<>();
    for (String row : ORIGINAL) expected.add(valueOf(row.substring(0, row.indexOf('|'))));
    expected.add(QUIET_READ);
    expected.addAll(expected.indexOf(DEFAULT_FOLDER) + 1, Arrays.asList(B8_QUICKSAVED, B8_LOCALNOTES));
    expected.addAll(expected.indexOf(B8_DOUBLE) + 1, Arrays.asList(B8_SWIPEEDIT, B8_FINDSENDER, B8_DAYSTART));
    expected.addAll(expected.indexOf(DOWNLOAD) + 1, Arrays.asList(B8_DOWNLOADPERCENT, B8_MONTHDOWNLOADS));
    expected.add(expected.indexOf(B8_FASTUPLOAD) + 1, B8_HIDERECENTFILES);
    expected.addAll(expected.indexOf(B8_EDGES) + 1, Arrays.asList(B8_SEEKFIVE, B8_KEEPPHOTOS, B8_KEEPBURNED, B8_SCREENSHOTS, B8_RESEND));
    expected.addAll(expected.indexOf(B8_THUMBS) + 1, Arrays.asList(B8_UNREADHIGHLIGHT, B8_PINSTRIPE));
    expected.add(expected.indexOf(TOR_SETTINGS) + 1, CALL_ROUTE_WARNING);
    assertEquals(expected, Arrays.asList(values()));
    int named = 0;
    for (int i = 0; i < ORIGINAL.length; i++) {
      String[] old = ORIGINAL[i].split("\\|");
      SettingsRegistry item = valueOf(old[0]);
      assertEquals(old[0], item.name());
      assertEquals(item.name(), old[1], item.group.name());
      assertEquals(item.name(), old[2], item.scope.name());
      assertEquals(item.name(), old[3], String.valueOf(item.key));
      assertEquals(item.name(), old[4], String.valueOf(item.defaultOn));
      if (item == INBOX || item == VERSION) continue;
      named++;
      assertTrue(item.name(), item.title(true).length() <= 12);
      for (boolean zh : new boolean[]{true, false}) {
        String previous = old[zh ? 5 : 6];
        assertEquals(item.name(), previous, FormerTitles.of(item.name(), zh));
        for (String query : new String[]{previous, item.title(zh)}) {
          assertTrue(item.name() + " " + query, item.matches(query));
          boolean visible = item.scope != Scope.MODULE || NativeMenu.integrated(item);
          assertEquals(item.name() + " " + query, visible,
              hub.rows(query).stream().anyMatch(row -> row.item == item));
        }
      }
    }
    assertEquals(72, named);
    for (SettingsRegistry item : new SettingsRegistry[]{B8_QUICKSAVED, B8_LOCALNOTES, B8_SWIPEEDIT,
        B8_FINDSENDER, B8_DAYSTART, B8_DOWNLOADPERCENT, B8_MONTHDOWNLOADS, B8_HIDERECENTFILES,
        B8_SEEKFIVE, B8_KEEPPHOTOS, B8_KEEPBURNED, B8_SCREENSHOTS, B8_RESEND,
        B8_UNREADHIGHLIGHT, B8_PINSTRIPE}) {
      named++;
      assertEquals(Scope.DEVICE, item.scope);
      assertEquals("on." + item.name().substring(3).toLowerCase(java.util.Locale.ROOT), item.key);
      // 受限内容四项按用户要求装好即可用，其余新增项仍默认关闭。
      assertEquals(item.name(), java.util.EnumSet.of(B8_KEEPPHOTOS, B8_KEEPBURNED, B8_SCREENSHOTS, B8_RESEND).contains(item), item.defaultOn);
      assertTrue(item.name(), item.title(true).length() <= 12);
      for (boolean zh : new boolean[]{true, false}) {
        assertEquals("", FormerTitles.of(item.name(), zh));
        String query = item.title(zh);
        assertTrue(query, item.matches(query));
        assertTrue(query, hub.rows(query).stream().anyMatch(row -> row.item == item));
      }
    }
    assertEquals(87, named);
    assertEquals(Group.MESSAGES, QUIET_READ.group);
    assertEquals(Scope.ACCOUNT, QUIET_READ.scope);
    assertEquals("illgram_quiet_read_v1", QUIET_READ.key);
    assertEquals(Boolean.FALSE, QUIET_READ.defaultOn);
    List<SettingsHub.Row> visible = hub.rows("");
    List<SettingsRegistry> shown = new ArrayList<>();
    for (SettingsHub.Row row : visible) shown.add(row.item);
    assertEquals(QUIET_READ, shown.get(shown.indexOf(RECALL) + 1));
    assertEquals(QUIET_READ, hub.home(visible).get(1).item);
    for (String query : new String[]{"悄悄打字", "正在输入", "已读", "Read and type quietly", "read receipts"}) {
      assertTrue(query, hub.rows(query).stream().anyMatch(row -> row.item == QUIET_READ));
    }
  }

  @Test public void callWarningDefaultsOnAndIsSearchableOnThisDevice() {
    assertEquals(Scope.DEVICE, CALL_ROUTE_WARNING.scope);
    assertEquals(Boolean.TRUE, CALL_ROUTE_WARNING.defaultOn);
    assertEquals(SettingsHub.Card.CONNECTION, SettingsHub.Card.of(CALL_ROUTE_WARNING));
    for (String query : new String[]{"通话不走代理时先问我", "Ask before calls bypass the proxy"}) {
      List<SettingsHub.Row> hits = hub.rows(query);
      assertEquals(1, hits.size());
      assertEquals(CALL_ROUTE_WARNING, hits.get(0).item);
      assertEquals(Boolean.TRUE, hits.get(0).state.checked);
    }
  }

  @Test public void keyRotationKeepsBothEarlierNamesAndDescriptions() {
    SettingsRegistry entry = REDUCE_TRACKING_FINGERPRINT;
    // 目录不计开头的收件箱，后面的选项从 1 开始编号。
    assertEquals(77, entry.ordinal());
    assertEquals("勤换密钥防追踪", entry.title(true));
    assertEquals("Rotate keys faster", entry.title(false));
    assertEquals("尝试缩短连接密钥有效期，可能增加流量", entry.summary(true));
    assertEquals("Try shorter-lived connection keys. This may use more data", entry.summary(false));
    for (String name : new String[]{"减少设备跟踪", "更频繁更换临时密钥", "勤换密钥防追踪",
        "Reduce fingerprinting", "Rotate keys faster"}) {
      List<SettingsHub.Row> hits = hub.rows(name);
      assertEquals(name, 1, hits.size());
      assertEquals(name, entry, hits.get(0).item);
    }
  }

  @Test public void oneCatalogForBothLanguagesAndNineGroups() {
    Set<String> zh = new HashSet<>(), en = new HashSet<>(), keys = new HashSet<>();
    for (SettingsRegistry item : values()) {
      assertTrue(item.title(true), zh.add(item.title(true)));
      assertTrue(item.title(false), en.add(item.title(false)));
      assertFalse(item.summary(true).isEmpty());
      assertFalse(item.summary(false).isEmpty());
      assertTrue(item.source.endsWith(".java"));
      assertEquals(getClass().getSimpleName(), item.test);
      if (item.key != null) assertTrue(item.key, keys.add(item.key));
      assertEquals(item.key != null, item.defaultOn != null);
    }
    int groups = 0;
    for (SettingsHub.Row row : hub.rows("")) {
      if (row.firstInGroup) assertEquals(Group.values()[groups++], row.item.group);
      assertEquals(row.item.defaultOn, row.state.checked);
    }
    assertEquals(9, groups);
    assertTrue(hub.rows("收件箱").isEmpty());
    assertTrue(hub.rows("Inbox").isEmpty());
    assertTrue(hub.rows("AI").isEmpty());
    assertTrue(hub.rows("Mercurygram").isEmpty());
    assertTrue(hub.rows("控制台").isEmpty());
  }

  @Test public void bilingualSearchKeepsGroupsAndUsesLiveVisibility() {
    List<SettingsHub.Row> results = hub.rows("  ReCaLL  私聊 ");
    assertEquals(1, results.size());
    assertEquals(RECALL, results.get(0).item);
    assertTrue(results.get(0).firstInGroup);
    assertEquals(RECALL, hub.rows("加密保留").get(0).item);
    assertEquals(RECALL, hub.rows("编辑记录").get(0).item);
    assertEquals(RECALL, hub.rows("edit history").get(0).item);
    assertEquals(Group.MEDIA, hub.rows("下载").get(0).item.group);
    assertEquals(Group.MEDIA, hub.rows("Downloads").get(0).item.group);
    assertTrue(hub.rows("不匹配的长句").isEmpty());
    boolean[] camera = {true};
    SettingsHub live = new SettingsHub(item -> item == HIDE_CAMERA_TILE && camera[0]
        ? null : SettingsHub.action());
    assertTrue(live.rows("相机入口").isEmpty());
    camera[0] = false;
    assertEquals(HIDE_CAMERA_TILE, live.rows("camera tile").get(0).item);
  }

  @Test public void existingPreferencesAndUnconnectedModules() {
    Context context = RuntimeEnvironment.getApplication();
    SharedPreferences prefs = context.getSharedPreferences("illgram-menu", 0);
    prefs.edit().clear().putBoolean("hidePreviews", true).putBoolean("console", true).commit();
    assertTrue(NativeMenu.hidePreviews(context));
    NativeMenu.toggle(context, HIDE_PREVIEWS);
    assertFalse(prefs.getBoolean("hidePreviews", true));
    assertTrue(NativeMenu.consoleEnabled(context));
    assertEquals("illgram_recall_v1", RECALL.key);
    // 26g 仅对可确认的新用户默认开启，既有用户仍按账号读取。
    assertTrue(RECALL.defaultOn);
    NativeMenu.toggle(context, RECALL);
    assertFalse(prefs.contains(RECALL.key));
    for (SettingsRegistry key : new SettingsRegistry[]{DOWNLOAD, HTTP_EXTERNAL, TEMPLATES, REVIEW, LOCAL_EXPORT}) {
      assertTrue(key.defaultOn);
      if (NativeMenu.integrated(key)) continue;
      NativeMenu.toggle(context, key);
      assertFalse(prefs.contains(key.key));
      for (SettingsHub.Row row : hub.rows("")) assertNotEquals(key, row.item);
    }
  }
}
