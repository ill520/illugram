// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.fluxgram.ui.SettingsHub.Section.*;
import static org.fluxgram.ui.SettingsRegistry.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 每次从宿主读现值。未接通或当前不可见的项目也不会出现在搜索中。 */
public final class SettingsHub {
  public interface Host {
    State read(SettingsRegistry item);
  }

  public static final class State {
    public final Boolean checked;
    public final CharSequence value;
    private State(Boolean checked, CharSequence value) {
      this.checked = checked;
      this.value = value;
    }
  }

  public static State checked(boolean checked) { return new State(checked, null); }
  public static State value(CharSequence text) { return new State(null, text); }
  public static State action() { return value(null); }

  /** 首页的分类，点开后各是一张单独的页面。防撤回、悄悄看和版本直接放在首页。 */
  public enum Section {
    CHATS, INPUT, MESSAGES, MEDIA, APPEARANCE, PRIVACY, ACCOUNTS, DATA;

    public static Section of(SettingsRegistry item) {
      Card card = Card.of(item);
      return card == null ? null : card.section;
    }
  }

  /** 分类页里的卡片和行序。每个登记项只属于一张卡片，漏登记时由测试拦下。 */
  public enum Card {
    TODAY(CHATS, "今日汇总与提醒", "Daily digest & reminders", REPORT, TODO),
    CHAT_LIST(CHATS, "快搜与启动文件夹", "Search & startup folder", SEARCH, DEFAULT_FOLDER, HIDE_ALL_TAB, B8_QUICKSAVED, B8_LOCALNOTES),

    TYPING(INPUT, "收件人提示与计数", "Recipient & counter", B8_RECIPIENT, SHOW_CHAR_COUNTER, HIDE_CHAT_KEYBOARD),
    SENDING(INPUT, "防误发与链接预览", "Send checks & previews", B8_VOICE, B8_STICKER, DISABLE_LINK_PREVIEWS),
    DRAFTING(INPUT, "草稿审核与同步", "Draft review & sync", REVIEW, DRAFTS, TEMPLATES, DISABLE_CLOUD_DRAFTS),

    GESTURES(MESSAGES, "自定义长按与滑动", "Press & swipe actions", B8_MENU, B8_FINDSENDER, B8_DAYSTART, B8_DOUBLE, B8_SWIPEEDIT, B8_SWIPE, B8_VIBRATION),
    BUBBLES(MESSAGES, "翻译、折叠与时间", "Translate, fold & time", TRANSLATION, B8_FOLD, B8_SECONDS, B8_SERVICETIME),
    DELETING(MESSAGES, "双向删除默认值", "Deletion defaults", DELETE_FOR_ALL_DEFAULT),

    TRANSFER(MEDIA, "并行上传与画质", "Upload speed & quality", DOWNLOAD, B8_DOWNLOADPERCENT, B8_MONTHDOWNLOADS, B8_FASTUPLOAD, B8_QUALITY, B8_HIDERECENTFILES),
    CAMERA(MEDIA, "自选拍摄方式", "Camera options", INAPP_CAMERA, HIDE_CAMERA_TILE, REAR_ROUND_VIDEOS, DISABLE_LIVE_PHOTOS),
    PLAYBACK(MEDIA, "语音连播与看图防误触", "Voice & photo controls", TRANSCRIPTION, B8_SINGLEVOICE, B8_SKIPOWN,
        DISABLE_PROXIMITY_SENSOR, B8_EDGES, B8_SEEKFIVE, B8_KEEPPHOTOS, B8_KEEPBURNED, B8_SCREENSHOTS, B8_RESEND, B8_PREVIEWMEDIA, B8_VOLUME),

    HOME(APPEARANCE, "精简首页与头像外形", "Chat list & avatars", B8_DENSITY, B8_RADIUS, B8_UNREADHIGHLIGHT, B8_PINSTRIPE, B8_THUMBS, HIDE_STORIES, HIDE_PREMIUM_PROMO),
    STICKERS(APPEARANCE, "自选字体、表情与贴纸", "Fonts, emoji & stickers", EMOJI_PACK, B8_SIZE, B8_RECENT, USE_SYSTEM_FONT),

    CHAT_PRIVACY(PRIVACY, "预览保护与密聊", "Previews & secret chats", PERMISSIONS, HIDE_PREVIEWS, DISABLE_GLOBAL_SEARCH,
        PREFER_SECRET_CHATS, SECRET_CHAT_ACCESSIBILITY),
    LINKS(PRIVACY, "防误点与去跟踪", "Link checks & tracking", CONFIRM_INTERNAL_LINKS, STRIP_TRACKING_PARAMS,
        DISABLE_INSTANT_VIEW, HTTP_EXTERNAL),
    TELEGRAM_AI(PRIVACY, "精简官方智能功能", "Hide Telegram AI tools", DISABLE_AI_EDITOR, DISABLE_AI_SUMMARY),
    CONNECTION(PRIVACY, "Tor 与防跟踪", "Tor & tracking controls", TOR_SETTINGS, CALL_ROUTE_WARNING, REDUCE_TRACKING_FINGERPRINT),

    LOGINS(Section.ACCOUNTS, "跨账号筛选与隐藏", "Filter & hide accounts", SettingsRegistry.ACCOUNTS, ACCOUNT_ORDER, HIDDEN_ACCOUNTS),
    ALERTS(Section.ACCOUNTS, "通知自检与推送通道", "Alert checks & push", BACKGROUND, UNIFIED_PUSH),

    LOCAL_FILES(DATA, "查看聊天导出文件", "View chat exports", LOCAL_EXPORT, ARCHIVE),
    ENCRYPTED(DATA, "保险箱与快速上锁", "Vault & quick lock", VAULT, VAULT_LOCK),
    TRANSFER_SETTINGS(DATA, "迁移设置与清理旧文件", "Transfer & cleanup", B8_BACKUP, CLEAR_SAVED_HISTORY);

    public final Section section;
    private final String zh, en;
    private final List<SettingsRegistry> items;

    Card(Section section, String zh, String en, SettingsRegistry... items) {
      this.section = section;
      this.zh = zh;
      this.en = en;
      this.items = Arrays.asList(items);
    }

    public String title(boolean chinese) { return chinese ? zh : en; }

    public static Card of(SettingsRegistry item) {
      for (Card card : values()) if (card.items.contains(item)) return card;
      return null;
    }
  }

  public interface Alias {
    boolean matches(SettingsRegistry item, String query);
  }

  public static boolean opensPicker(SettingsRegistry item) {
    switch (item) {
      case RECALL: case B8_MENU: case B8_DOUBLE: case B8_SIZE: case B8_DENSITY:
      case B8_RADIUS: case B8_BACKUP: return true;
      default: return false;
    }
  }

  public static final class Row {
    public final SettingsRegistry item;
    public final State state;
    public final boolean firstInGroup;
    /** 仅首页的分类行有值，点击后打开对应页面。 */
    public final Section heading;
    private Row(SettingsRegistry item, State state, boolean first) {
      this.item = item;
      this.state = state;
      firstInGroup = first;
      heading = null;
    }
    private Row(Section section) {
      item = null;
      state = null;
      firstInGroup = false;
      heading = section;
    }
  }

  private final Host host;
  private final Alias alias;

  public SettingsHub(Host host) { this(host, null); }
  public SettingsHub(Host host, Alias alias) {
    this.host = host;
    this.alias = alias;
  }

  /** 首页依次是防撤回、悄悄看、有内容的分类和版本。 */
  public List<Row> home(List<Row> visible) {
    List<Row> result = new ArrayList<>();
    Set<Section> sections = EnumSet.noneOf(Section.class);
    Row version = null;
    for (Row row : visible) {
      if (row.item == SettingsRegistry.RECALL || row.item == SettingsRegistry.QUIET_READ) result.add(row);
      else if (row.item == SettingsRegistry.VERSION) version = row;
      else sections.add(Section.of(row.item));
    }
    for (Section section : sections) result.add(new Row(section));
    if (version != null) result.add(version);
    return result;
  }

  /** 分类页按卡片取当前可见的行。整张卡片都不可见时不返回。 */
  public Map<Card, List<Row>> page(Section section, List<Row> visible) {
    Map<Card, List<Row>> result = new EnumMap<>(Card.class);
    for (Card card : Card.values()) {
      if (card.section != section) continue;
      List<Row> rows = new ArrayList<>();
      for (SettingsRegistry item : card.items) {
        for (Row row : visible) if (row.item == item) rows.add(row);
      }
      if (!rows.isEmpty()) result.put(card, rows);
    }
    return result;
  }

  // 旧选项用枚举序号作为标识，只在显示时把新开关放到防撤回旁边。
  private static final SettingsRegistry[] DISPLAY_ORDER = displayOrder();

  private static SettingsRegistry[] displayOrder() {
    List<SettingsRegistry> order = new ArrayList<>(Arrays.asList(SettingsRegistry.values()));
    order.remove(QUIET_READ);
    order.add(order.indexOf(RECALL) + 1, QUIET_READ);
    return order.toArray(new SettingsRegistry[0]);
  }

  public List<Row> rows(String query) {
    ArrayList<Row> rows = new ArrayList<>();
    String text = query.trim();
    SettingsRegistry.Group previous = null;
    for (SettingsRegistry item : DISPLAY_ORDER) {
      if (item == SettingsRegistry.INBOX) continue;
      if (!item.matches(query) && (alias == null || !alias.matches(item, text))) continue;
      if (item.scope == SettingsRegistry.Scope.MODULE && !NativeMenu.integrated(item)) continue;
      State state = host.read(item);
      if (state == null) continue;
      rows.add(new Row(item, state, item.group != previous));
      previous = item.group;
    }
    return rows;
  }
}
