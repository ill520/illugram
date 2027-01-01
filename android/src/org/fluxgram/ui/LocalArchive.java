// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Typeface;
import android.text.*;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.text.SimpleDateFormat;
import java.util.*;
import org.fluxgram.core.Desk;

/** A standalone in-memory namespace. None of these IDs may be passed to an online host. */
public final class LocalArchive implements Board.Host {
  private static final class Local implements Desk.Settings {
    private final Map<String, Integer> permissions = new HashMap<>();
    private final Set<String> marks = new HashSet<>();

    public int mode(String s) {
      Integer n = permissions.get(s);
      return n == null ? 0 : n;
    }

    public void mode(String s, int n) {
      permissions.put(s, n);
    }

    public boolean marked(String s) {
      return marks.contains(s);
    }

    public void mark(String s, boolean yes) {
      if (yes) marks.add(s);
      else marks.remove(s);
    }
  }

  private final Context ctx;
  private final boolean night;
  private final Runnable close;
  private final List<ExportReader.Thread> data;
  private final boolean partial;
  private final HashMap<Long, String> results = new HashMap<>();
  private final ArrayList<Desk.Chat> imported = new ArrayList<>();
  private final Cursor[] cursors;
  private final Desk desk = new Desk(new Local());
  private Dialog dialog;
  // Keys belong to this import only. Never persist Telegram identifiers or a copy of any text.
  private final IdentityHashMap<ExportReader.Thread, BitSet> later = new IdentityHashMap<>();
  private boolean closed;

  /** Only remember a search boundary, never a second copy of the archive. */
  private static final class Cursor {
    String prefix;
    int position;

    int latest(List<ExportReader.Entry> entries, String query) {
      // No newer entry matched the prefix, so none can match its extension.
      int i = prefix != null && query.startsWith(prefix) ? position : entries.size() - 1;
      for (; i >= 0; i--) {
        ExportReader.Entry x = entries.get(i);
        if (ArchiveSearch.matches(x, query)) break;
      }
      prefix = query;
      position = i;
      return i;
    }
  }

  public LocalArchive(Context context, ExportReader.Result result, boolean night, Runnable close) {
    this.ctx = context;
    this.night = night;
    this.close = close;
    this.data = result.chats;
    this.partial = result.truncated;
    cursors = new Cursor[data.size()];
    for (ExportReader.Thread t : result.chats) {
      cursors[imported.size()] = new Cursor();
      long id = imported.size() + 1L;
      ExportReader.Entry last = t.messages.get(t.messages.size() - 1);
      imported.add(
          new Desk.Chat(
              3, 0, id, last.id, UiText.pick("本地导出", "Local export"), t.name, last.text, 0, 0, false, false, last.time, true));
    }
    desk.replace(imported);
  }

  /**
   * A separate window for host imports. Closing search, selection or a tab must retain the file.
   */
  public static Dialog viewer(
      Context context,
      ExportReader.Result result,
      boolean night,
      android.content.DialogInterface.OnDismissListener onClose) {
    class Browser extends Dialog {
      final Board local;

      Browser() {
        super(
            context,
            night
                ? android.R.style.Theme_Material_NoActionBar
                : android.R.style.Theme_Material_Light_NoActionBar);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        LocalArchive archive = new LocalArchive(context, result, night, this::dismiss);
        local = new Board(context, archive.model(), archive, night);
        setContentView(local);
        fitWindow(getWindow(), local, night);
        setOnDismissListener(
            d -> {
              local.dismissOverlay();
              archive.dismiss();
              if (onClose != null) onClose.onDismiss(d);
            });
      }

      @Override
      public void onBackPressed() {
        if (!local.back(true)) super.onBackPressed();
      }
    }
    return new Browser();
  }

  /** Only for independent full-window dialogs. BaseFragment already fits its own views. */
  static void fitWindow(Window window, View view, boolean dark) {
    if (android.os.Build.VERSION.SDK_INT < 30) return;
    window.setDecorFitsSystemWindows(false);
    window.setStatusBarColor(android.graphics.Color.TRANSPARENT);
    window.setNavigationBarColor(android.graphics.Color.TRANSPARENT);
    WindowInsetsController controller = window.getInsetsController();
    if (controller != null) {
      int light =
          WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
              | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
      controller.setSystemBarsAppearance(dark ? 0 : light, light);
    }
    int left = view.getPaddingLeft(), top = view.getPaddingTop();
    int right = view.getPaddingRight(), bottom = view.getPaddingBottom();
    view.setOnApplyWindowInsetsListener(
        (v, windowInsets) -> {
          android.graphics.Insets extra =
              windowInsets.getInsets(
                  WindowInsets.Type.systemBars()
                      | WindowInsets.Type.displayCutout()
                      | WindowInsets.Type.ime());
          v.setPadding(
              left + extra.left, top + extra.top, right + extra.right, bottom + extra.bottom);
          return WindowInsets.CONSUMED;
        });
    view.requestApplyInsets();
  }

  /** Original import order. A local chat's dialog field is its one-based thread position. */
  public List<ExportReader.Thread> threads() {
    return data;
  }

  public Desk model() {
    return desk;
  }

  @Override
  public void accessChanged(Desk.Chat chat) {
    if (!owns(chat)) return;
    BitSet marks = later.remove(data.get((int) chat.dialog - 1));
    if (marks != null) marks.clear();
    if (dialog != null) dialog.dismiss();
  }

  public void dismiss() {
    closed = true;
    if (dialog != null) dialog.dismiss();
    for (BitSet marks : later.values()) marks.clear();
    later.clear();
    clearHits();
    for (Cursor cursor : cursors) cursor.prefix = null;
  }

  @Override
  public boolean canDraft() {
    return false;
  }

  @Override
  public String source() {
    return (partial ? UiText.pick("部分记录已截断", "Some entries were truncated") : UiText.pick("本机导出 · ", "Local export · ") + data.size() + UiText.suffix(data.size(), " 个聊天", " chat", " chats")) + UiText.pick("   ·   关闭导入记录", "   ·   Close import");
  }

  @Override
  public void refresh() {
    close.run();
  }

  @Override
  public String extraLabel() {
    return UiText.pick("移除导入记录并退出", "Remove imported records and exit");
  }

  @Override
  public void extra() {
    close.run();
  }

  @Override
  public void clearHits() {
    results.clear();
  }

  private boolean owns(Desk.Chat chat) {
    return !closed && chat != null
        && chat.dialog > 0
        && chat.dialog <= imported.size()
        && imported.get((int) chat.dialog - 1) == chat;
  }

  boolean isPartial(Desk.Chat chat) {
    return owns(chat) && data.get((int) chat.dialog - 1).truncated;
  }

  /** Last repeated row within this exact local file. A live dialog can have the same numeric ID. */
  int lastRepeatedRow(Desk.Chat chat) {
    if (!owns(chat)) return -1;
    ExportReader.Thread t = data.get((int) chat.dialog - 1);
    for (int i = t.messages.size() - 1; i >= 0; i--) {
      if (t.firstMatch(i) > 0) return i;
    }
    return -1;
  }

  @Override
  public String hit(Desk.Chat chat, String q) {
    if (!owns(chat)) return null;
    results.remove(chat.dialog);
    if (q == null || q.isEmpty()) return null;
    if (q.length() > ArchiveSearch.LIMIT) {
      results.put(chat.dialog, "");
      return null;
    }
    String normalized = ArchiveSearch.normalize(q);
    if (normalized.isEmpty()) return null;
    // The editor limits the original input. Lowercasing can expand it (e.g. U+0130).
    // Also retain a miss. Board may still show a title-only match.
    results.put(chat.dialog, q);
    int index = (int) chat.dialog - 1;
    List<ExportReader.Entry> entries = data.get(index).messages;
    int i = cursors[index].latest(entries, normalized);
    if (i < 0) return null;
    ExportReader.Entry x = entries.get(i);
    return x.sender.isEmpty() ? x.text : x.sender + "  " + x.text;
  }

  @Override
  public boolean open(Desk.Chat chat, String draft) {
    if (draft != null || !owns(chat)) return false;
    String q = results.get(chat.dialog);
    return present(chat, q, -1);
  }

  /**
   * Direct local jump from a report. A stale handle or invalid row never opens a different chat.
   */
  public boolean openEntry(Desk.Chat chat, int zeroBasedRow) {
    if (!owns(chat)
        || zeroBasedRow < 0
        || zeroBasedRow >= data.get((int) chat.dialog - 1).messages.size()) return false;
    return present(chat, null, zeroBasedRow);
  }

  private boolean present(Desk.Chat chat, String query, int row) {
    if (dialog != null) dialog.dismiss();
    ThreadWindow pane = new ThreadWindow(chat);
    dialog = pane;
    pane.start(query, row);
    return true;
  }

  private int dp(int n) {
    return Math.round(ctx.getResources().getDisplayMetrics().density * n);
  }

  /** Full-height, private surface. Only visible messages are formatted. */
  private final class ThreadWindow extends Dialog {
    private static final int F = ViewGroup.LayoutParams.MATCH_PARENT,
        W = ViewGroup.LayoutParams.WRAP_CONTENT;
    private final int ink = night ? 0xffe0ecf8 : 0xff233447;
    private final int secondary = night ? 0xffaabaca : 0xff586c7c;
    private final int blue = night ? 0xff65bafa : 0xff096fb5;
    private final int surface = night ? 0xff182431 : 0xffffffff;
    private final int focus = night ? 0xff214566 : 0xffe0f2ff;
    private final ExportReader.Thread thread;
    private final List<ExportReader.Entry> rows;
    private final ArchiveSearch search;
    private final SimpleDateFormat date = new SimpleDateFormat(
        android.text.format.DateFormat.is24HourFormat(ctx)
            ? "yyyy-MM-dd HH:mm:ss" : "yyyy-MM-dd a h:mm:ss", UiText.locale());
    private final BitSet saved;
    private boolean onlySaved;
    private android.app.AlertDialog action;
    private final Glyph bookmarks = button(Glyph.BOOKMARK, UiText.pick("查看稍后看", "View Read later"));
    private final MessageList list = new MessageList();
    private final EditText term = input(UiText.pick("搜索消息或发送人", "Search messages or senders"));
    private final EditText author = input(UiText.pick("按发送人筛选", "Filter by sender"));
    private final HorizontalScrollView details = new HorizontalScrollView(ctx);
    private final TextView count = label(13, secondary);
    private final TextView range = label(12, secondary);
    private final TextView empty = label(16, secondary);
    private final Glyph prev = button(Glyph.DOWN, UiText.pick("上一个匹配", "Previous match"));
    private final Glyph next = button(Glyph.DOWN, UiText.pick("下一个匹配", "Next match"));
    private final BaseAdapter adapter = new Messages();
    private final Runnable update = () -> filter(-1);
    private boolean editing;
    private Object filterVersion = new Object();

    // A cached accessibility node must never be rebound to a different message or window.
    private final class MessageRow extends TextView {
      final Object version = filterVersion;
      final int index;

      MessageRow(int index) {
        super(ctx);
        this.index = index;
        setTextSize(15);
        setTextColor(ink);
      }

      boolean matches(Object version, long id) {
        return this.version == version && index == id;
      }

      @Override
      public boolean performAccessibilityAction(int action, android.os.Bundle args) {
        if (action != android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK
            && action != android.view.accessibility.AccessibilityNodeInfo.ACTION_LONG_CLICK)
          return super.performAccessibilityAction(action, args);
        int position = list.getPositionForView(this);
        if (!validPosition(this, position, index)) return false;
        MessageList.Press previous = list.dispatch;
        list.dispatch = list.new Press(position);
        try {
          return super.performAccessibilityAction(action, args);
        } finally {
          list.dispatch = previous;
        }
      }
    }

    // Like Board.ChatList, verify the original DOWN, including ListView's delayed UP callback.
    private final class MessageList extends ListView {
      private final class Press {
        final Object version = filterVersion;
        final long id;
        boolean cancelled;

        Press(int position) {
          id = position >= 0 && position < search.count() ? search.row(position) : INVALID_ROW_ID;
          cancelled = !validPosition(getChildAt(position - getFirstVisiblePosition()), position, id);
        }
      }

      private Press touch, key, dispatch, deferred;
      private boolean releasing;
      private Runnable platformReset, guardedReset;

      MessageList() {
        super(ctx);
      }

      @Override
      public void onCancelPendingInputEvents() {
        if (touch != null) touch.cancelled = true;
        if (key != null) key.cancelled = true;
        if (deferred != null) deferred.cancelled = true;
        super.onCancelPendingInputEvents();
      }

      boolean verified(View child, int position, long id, boolean longPress) {
        if (!validPosition(child, position, id)) return false;
        Press press = dispatch;
        if (press == null && longPress) press = key != null ? key : touch;
        if (press == null) return true;
        boolean valid = !press.cancelled && press.version == filterVersion && press.id == id;
        press.cancelled = true;
        return valid;
      }

      @Override
      public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        // ACTION_UP may already have scheduled a click after the pressed-state delay.
        if (action == MotionEvent.ACTION_CANCEL && deferred != null) deferred.cancelled = true;
        if (action == MotionEvent.ACTION_DOWN) {
          if (key != null || touch != null) cancelPendingInputEvents();
          key = null;
          touch = new Press(pointToPosition((int) event.getX(), (int) event.getY()));
        }
        if (touch != null && (action == MotionEvent.ACTION_CANCEL
            || action == MotionEvent.ACTION_POINTER_DOWN)) touch.cancelled = true;
        Press previous = dispatch;
        dispatch = touch != null ? touch : new Press(INVALID_POSITION);
        try {
          return super.dispatchTouchEvent(event);
        } finally {
          dispatch = previous;
          if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP) touch = null;
        }
      }

      @Override
      public boolean onTouchEvent(MotionEvent event) {
        releasing = event.getActionMasked() == MotionEvent.ACTION_UP;
        try {
          return super.onTouchEvent(event);
        } finally {
          releasing = false;
        }
      }

      @Override
      public boolean postDelayed(Runnable action, long delay) {
        if (!releasing || dispatch == null || delay != ViewConfiguration.getPressedStateDuration())
          return super.postDelayed(action, delay);
        Press origin = dispatch;
        deferred = origin;
        platformReset = action;
        guardedReset = () -> {
          if (platformReset == action) {
            platformReset = guardedReset = null;
            deferred = null;
          }
          Press previous = dispatch;
          dispatch = origin;
          try {
            action.run();
          } finally {
            dispatch = previous;
          }
        };
        return super.postDelayed(guardedReset, delay);
      }

      @Override
      public boolean removeCallbacks(Runnable action) {
        if (action != null && action == platformReset) {
          action = guardedReset;
          platformReset = guardedReset = null;
          deferred = null;
        }
        return super.removeCallbacks(action);
      }

      @Override
      public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if (code != KeyEvent.KEYCODE_ENTER && code != KeyEvent.KEYCODE_NUMPAD_ENTER
            && code != KeyEvent.KEYCODE_DPAD_CENTER && code != KeyEvent.KEYCODE_BUTTON_A)
          return super.dispatchKeyEvent(event);
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
          if (touch != null || key != null) cancelPendingInputEvents();
          key = new Press(getSelectedItemPosition());
        }
        if (event.isCanceled() && key != null) key.cancelled = true;
        Press previous = dispatch;
        dispatch = key != null ? key : new Press(INVALID_POSITION);
        try {
          return super.dispatchKeyEvent(event);
        } finally {
          dispatch = previous;
          if (event.getAction() == KeyEvent.ACTION_UP) key = null;
        }
      }
    }

    ThreadWindow(Desk.Chat chat) {
      super(
          ctx,
          night
              ? android.R.style.Theme_Material_NoActionBar
              : android.R.style.Theme_Material_Light_NoActionBar);
      thread = data.get((int) chat.dialog - 1);
      rows = thread.messages;
      if (!later.containsKey(thread)) later.put(thread, new BitSet());
      saved = later.get(thread);
      search = new ArchiveSearch(rows);
      Window window = getWindow();
      window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
      window.setSoftInputMode(
          WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
              | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
      window.setStatusBarColor(night ? surface : 0xff096fb5);
      window.setNavigationBarColor(night ? surface : 0xff233447);

      LinearLayout body = new LinearLayout(ctx);
      body.setOrientation(LinearLayout.VERTICAL);
      body.setBackgroundColor(surface);
      body.setFocusableInTouchMode(true);
      Toolbar controls = new Toolbar();
      LinearLayout header = bar();
      Glyph back = button(Glyph.BACK, UiText.pick("关闭归档聊天", "Close archived chat"));
      back.setOnClickListener(v -> dismiss());
      header.addView(back, dp(48), dp(48));
      TextView title = label(17, ink);
      title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
      title.setSingleLine();
      title.setEllipsize(TextUtils.TruncateAt.END);
      title.setText(chat.title);
      header.addView(title, new LinearLayout.LayoutParams(0, W, 1));
      bookmarks.setOnClickListener(v -> {
        if (!active()) return;
        onlySaved = !onlySaved;
        hideKeyboard();
        filter(-1);
      });
      header.addView(bookmarks, dp(48), dp(48));
      Glyph clear = button(Glyph.RELOAD, UiText.pick("清除筛选并查看全部", "Clear filters and show all"));
      clear.setOnClickListener(v -> contextAt(-1));
      header.addView(clear, dp(48), dp(48));
      controls.addView(header, F, W);
      controls.addView(field(Glyph.SEARCH, term), F, W);
      controls.addView(field(Glyph.PERSON, author), F, W);

      LinearLayout nav = bar();
      nav.setPadding(dp(14), 0, 0, 0);
      count.setSingleLine();
      count.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
      LinearLayout summary = new LinearLayout(ctx);
      summary.setOrientation(LinearLayout.VERTICAL);
      summary.addView(count, W, W);
      range.setSingleLine();
      range.setPadding(0, 0, 0, dp(4));
      summary.addView(range, W, W);
      updateRange();
      // Keep both lines reachable with large fonts or a landscape keyboard.
      details.setHorizontalFadingEdgeEnabled(true);
      details.setFadingEdgeLength(dp(10));
      details.setScrollbarFadingEnabled(false);
      details.addView(summary, W, W);
      nav.addView(details, new LinearLayout.LayoutParams(0, W, 1));
      prev.setRotation(180);
      prev.setOnClickListener(v -> move(-1));
      next.setOnClickListener(v -> move(1));
      nav.addView(prev, dp(48), dp(48));
      nav.addView(next, dp(48), dp(48));
      controls.addView(nav, F, W);
      body.addView(controls, F, W);

      FrameLayout viewport = new FrameLayout(ctx);
      viewport.addView(list, F, F);
      empty.setGravity(Gravity.CENTER);
      empty.setPadding(dp(16), dp(10), dp(16), dp(10));
      ScrollView scroll = new ScrollView(ctx);
      scroll.setFillViewport(true);
      scroll.addView(empty, F, W);
      viewport.addView(scroll, F, F);
      list.setEmptyView(scroll);
      list.setAdapter(adapter);
      list.setOnItemClickListener(
          (p, v, i, id) -> {
            if (!list.verified(v, i, id, false)) return;
            if (search.filtered()) contextAt(search.row(i));
            else showActions(search.row(i));
          });
      list.setOnItemLongClickListener((p,v,i,id) -> {
        if (!list.verified(v, i, id, true)) return false;
        showActions(search.row(i));
        return true;
      });
      body.addView(viewport, new LinearLayout.LayoutParams(F, 0, 1));
      setContentView(body);
      fitWindow(window, body, night);
      window.setLayout(F, F);
      body.requestFocus();
      setOnDismissListener(
          d -> {
            list.removeCallbacks(update);
            if (action != null) action.dismiss();
            if (dialog == this) dialog = null;
          });
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
      super.onWindowFocusChanged(hasFocus);
      if (!hasFocus || !active()) return;
      TimeZone zone = TimeZone.getDefault();
      if (!date.getTimeZone().equals(zone)) {
        date.setTimeZone(zone);
        updateRange();
        adapter.notifyDataSetChanged();
      }
    }

    /** The whole retained thread, independent of the search and bookmark selection. */
    private void updateRange() {
      SimpleDateFormat day = new SimpleDateFormat("yyyy-MM-dd", UiText.locale());
      day.setTimeZone(date.getTimeZone());
      String text = UiText.pick("已导入 ", "Imported: ") + rows.size() + UiText.suffix(rows.size(), " 条", " message", " messages");
      if (thread.firstTime > 0) {
        String first = day.format(new Date(thread.firstTime));
        String last = day.format(new Date(thread.lastTime));
        text += " · " + first + (first.equals(last) ? "" : UiText.pick(" 至 ", " to ") + last);
      }
      if (thread.undated > 0) text += " · " + thread.undated + UiText.pick(" 条无日期", " undated");
      range.setText(text);
      details.scrollTo(0, 0);
    }

    private boolean active() {
      return !closed && dialog == this && isShowing();
    }

    private boolean validPosition(View view, int i, long id) {
      if (!active() || !list.isEnabled() || i < 0 || i >= search.count()
          || !(view instanceof MessageRow)) return false;
      return ((MessageRow) view).matches(filterVersion, id) && id == search.row(i);
    }

    private void showActions(int row) {
      if (!active() || (action != null && action.isShowing())) return;
      hideKeyboard();
      boolean remove = saved.get(row);
      android.app.AlertDialog prompt = new android.app.AlertDialog.Builder(getContext(),
          night ? android.R.style.Theme_Material_Dialog_Alert
              : android.R.style.Theme_Material_Light_Dialog_Alert)
          .setTitle(String.format(UiText.locale(), UiText.pick("第 %1$d 条消息", "Message %1$d"), row + 1))
          .setMessage(UiText.pick("关闭本地导出后清空稍后看，不影响已读状态。", "Read later clears when you close the export. Read status won’t change."))
          .setPositiveButton(remove ? UiText.pick("移出稍后看", "Remove from Read later") : UiText.pick("加入稍后看", "Save for later"), (d, which) -> {
            if (!active() || action == null || d != action || !action.isShowing()
                || saved.get(row) != remove) return;
            action = null;
            saved.set(row, !remove);
            filter(row);
          })
          .setNegativeButton(UiText.pick("取消", "Cancel"), null)
          .create();
      prompt.setOnDismissListener(d -> {
        // An old dismissal may arrive after the next message's prompt opens.
        if (action == d) action = null;
      });
      prompt.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
      action = prompt;
      DialogStyle.show(prompt, night);
    }

    /** Keep inputs attached when a keyboard or split screen reduces the height. */
    private final class Toolbar extends ViewGroup {
      private boolean compact;
      private int firstHeight;

      Toolbar() {
        super(ctx);
      }

      @Override
      protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        compact =
            MeasureSpec.getMode(heightSpec) != MeasureSpec.UNSPECIFIED
                && MeasureSpec.getSize(heightSpec) < dp(300);
        int used = 0;
        for (int i = 0; i < getChildCount(); i++) {
          int w = compact ? (i < 2 ? width / 2 : width - width / 2) : width;
          getChildAt(i)
              .measure(
                  MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                  MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
          used += getChildAt(i).getMeasuredHeight();
        }
        if (compact) {
          firstHeight =
              Math.max(getChildAt(0).getMeasuredHeight(), getChildAt(3).getMeasuredHeight());
          used =
              firstHeight
                  + Math.max(getChildAt(1).getMeasuredHeight(), getChildAt(2).getMeasuredHeight());
        }
        setMeasuredDimension(width, resolveSize(used, heightSpec));
      }

      @Override
      protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int previousBottom = 0;
        for (int i = 0; i < getChildCount(); i++) {
          View v = getChildAt(i);
          int x = compact && i >= 2 ? (r - l) / 2 : 0;
          int y = compact ? (i == 1 || i == 2 ? firstHeight : 0) : previousBottom;
          previousBottom = y + v.getMeasuredHeight();
          v.layout(x, y, x + v.getMeasuredWidth(), previousBottom);
        }
      }
    }

    private LinearLayout bar() {
      LinearLayout line = new LinearLayout(ctx);
      line.setGravity(Gravity.CENTER_VERTICAL);
      return line;
    }

    private TextView label(int size, int color) {
      TextView t = new TextView(ctx);
      t.setTextSize(size);
      t.setTextColor(color);
      return t;
    }

    private Glyph button(int kind, String name) {
      Glyph icon = new Glyph(ctx, kind, blue, 23);
      icon.setContentDescription(name);
      icon.setFocusable(true);
      return icon;
    }

    private EditText input(String hint) {
      EditText edit = new EditText(ctx);
      edit.setSingleLine();
      edit.setTextSize(15);
      edit.setMinHeight(dp(48));
      edit.setFilters(new InputFilter[] {new InputFilter.LengthFilter(ArchiveSearch.LIMIT)});
      edit.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
      Board.privateInput(edit);
      edit.setHint(hint);
      edit.setContentDescription(hint);
      edit.setTextColor(ink);
      edit.setHintTextColor(secondary);
      edit.setBackground(null);
      edit.setPadding(0, dp(5), dp(10), dp(5));
      edit.setOnEditorActionListener(
          (v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            filter(-1);
            hideKeyboard();
            return true;
          });
      return edit;
    }

    private LinearLayout field(int glyph, EditText edit) {
      LinearLayout line = bar();
      line.setBackgroundColor(night ? 0xff223140 : 0xfff2f5f8);
      line.addView(new Glyph(ctx, glyph, secondary, 20), dp(48), dp(48));
      line.addView(edit, new LinearLayout.LayoutParams(0, W, 1));
      return line;
    }

    private void hideKeyboard() {
      ((InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE))
          .hideSoftInputFromWindow(list.getWindowToken(), 0);
    }

    void start(String boardTerm, int row) {
      boolean tooLong = boardTerm != null && boardTerm.isEmpty();
      if (!tooLong && boardTerm != null) term.setText(boardTerm);
      TextWatcher watcher =
          new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int n, int after) {}

            public void onTextChanged(CharSequence s, int start, int before, int n) {}

            public void afterTextChanged(Editable s) {
              if (editing) return;
              list.removeCallbacks(update);
              showCount(UiText.pick("正在筛选…", "Filtering…"));
              list.setEnabled(false);
              prev.setEnabled(false);
              next.setEnabled(false);
              list.postDelayed(update, 160);
            }
          };
      term.addTextChangedListener(watcher);
      author.addTextChangedListener(watcher);
      show();
      if (tooLong) {
        empty.setText(UiText.pick("搜索词过长，请在此输入不超过 256 个字符的关键词。", "Use a search term of up to 256 characters."));
        showCount(UiText.pick("未执行搜索", "Search not run"));
        enabled(prev, false);
        enabled(next, false);
      } else filter(row);
    }

    private void contextAt(int row) {
      if (!active()) return;
      onlySaved = false;
      editing = true;
      term.setText("");
      author.setText("");
      editing = false;
      hideKeyboard();
      filter(row);
    }

    private void filter(int preferred) {
      list.removeCallbacks(update);
      if (!active()) return;
      search.filter(term.getText().toString(), author.getText().toString(), preferred,
          onlySaved ? saved : null);
      filterVersion = new Object();
      list.setEnabled(true);
      bookmarks.setSelected(onlySaved);
      bookmarks.setContentDescription(onlySaved ? UiText.pick("退出稍后看", "Exit Read later") : UiText.pick("查看稍后看", "View Read later"));
      bookmarks.tint(onlySaved ? ink : blue);
      empty.setText(onlySaved && saved.isEmpty()
          ? UiText.pick("这里还没有消息。退出稍后看，长按一条消息并确认加入。", "Nothing saved yet. Exit Read later, hold a message and confirm to add it.")
          : UiText.pick("没有匹配的消息。请修改关键词或发送人，也可点重置图标。", "No matching messages. Change the keyword or sender, or tap Reset."));
      showPosition();
    }

    private void move(int step) {
      if (search.move(step)) {
        hideKeyboard();
        showPosition();
      }
    }

    private void enabled(View v, boolean value) {
      v.setEnabled(value);
      v.setAlpha(value ? 1f : 0.35f);
    }

    private void showCount(String state) {
      details.scrollTo(0, 0);
      count.setText((thread.truncated ? UiText.pick("本聊天已截断 · ", "Chat truncated · ") : "") + (onlySaved ? UiText.pick("稍后看 · ", "Read later · ") : "") + state);
    }

    private void showPosition() {
      int i = search.index(), total = search.count();
      String state =
          total == 0 ? UiText.pick("0 条匹配", "No matches") : (i + 1) + " / " + total + (search.filtered() ? UiText.suffix(total, " 条匹配", " match", " matches") : UiText.suffix(total, " 条消息", " message", " messages"));
      showCount(state);
      enabled(prev, i > 0);
      enabled(next, i >= 0 && i + 1 < total);
      adapter.notifyDataSetChanged();
      if (i >= 0) list.setSelectionFromTop(i, 0);
    }

    private final class Messages extends BaseAdapter {
      public int getCount() {
        return search.count();
      }

      public ExportReader.Entry getItem(int pos) {
        return rows.get(search.row(pos));
      }

      public long getItemId(int pos) {
        return search.row(pos);
      }

      public View getView(int pos, View recycled, ViewGroup parent) {
        int index = search.row(pos);
        MessageRow t = recycled instanceof MessageRow
            && ((MessageRow) recycled).matches(filterVersion, index)
            ? (MessageRow) recycled : new MessageRow(index);
        ExportReader.Entry m = getItem(pos);
        String by = m.sender.isEmpty() ? UiText.pick("未知发送人", "Unknown sender") : m.sender;
        String when = m.time > 0 ? "   " + date.format(new Date(m.time)) : "";
        int first = thread.firstMatch(search.row(pos));
        String hint = first == 0 ? "" : UiText.pick("   · 与未筛选列表第 ", "   · Same as message ") + first + UiText.pick(" 条文字重复", " in the full list");
        String mark = saved.get(search.row(pos)) ? UiText.pick("稍后看 · ", "Read later · ") : "";
        SpannableStringBuilder text = new SpannableStringBuilder(mark + by + when + hint);
        text.setSpan(
            new android.text.style.ForegroundColorSpan(secondary),
            0,
            text.length(),
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.append("\n").append(m.text);
        t.setText(text);
        t.setBackgroundColor(pos == search.index() ? focus : surface);
        t.setPadding(dp(16), dp(12), dp(16), dp(12));
        t.setMinHeight(dp(48));
        t.setContentDescription((search.filtered()
            ? UiText.pick("点按定位原文，长按管理稍后看。", "Tap for the original. Hold to manage Read later.") : UiText.pick("点按管理稍后看。", "Tap to manage Read later.")) + text);
        return t;
      }
    }
  }
}
