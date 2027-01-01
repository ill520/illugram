// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import org.fluxgram.core.Desk;
import org.fluxgram.ui.Board;

/** One account + one ordinary chat. The host must recheck that binding before each TDLib call. */
public final class Conversation extends LinearLayout {
  public interface Actions {
    void back();

    void older();

    void submit(String text, Consumer<String> done);

    void viewed(long[] visibleMessageIds);
  }

  public static final class Row {
    public final long id, time;
    public final boolean outgoing;
    public final String sender, text, state;

    public Row(long id, long time, boolean outgoing, String sender, String text, String state) {
      this.id = id;
      this.time = time;
      this.outgoing = outgoing;
      this.sender = safe(sender);
      this.text = safe(text);
      this.state = safe(state);
    }
  }

  private static String safe(String value) {
    return value == null ? "" : value;
  }

  private static String label(String value) {
    return safe(value).replaceAll("[\\p{Cntrl}\\u2028-\\u202e\\u2066-\\u2069]", " ").trim();
  }

  private static final int F = LayoutParams.MATCH_PARENT, W = LayoutParams.WRAP_CONTENT;
  private final Activity activity;
  private final Desk.Chat target;
  private final Actions actions;
  private final boolean dark, writable;
  private final int panel, ink, sub, blue, background;
  private final ListView list;
  private final TextView older, status, empty, feedback, jump;
  private EditText editor;
  private TextView send;
  private AlertDialog confirmation;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm", Locale.CHINA);
  private final SimpleDateFormat date = new SimpleDateFormat("yyyy年M月d日", Locale.CHINA);
  private final List<Row> rows = new ArrayList<>();
  private final HashSet<Long> seen = new HashSet<>();
  private final Messages messages = new Messages();
  private final Runnable readVisible = this::reportVisible;
  private boolean disposed, readingPosted, hasOlder, loadingOlder, submitting, dragged;
  private long attempt;

  public Conversation(
      Activity activity,
      boolean dark,
      Desk.Chat target,
      String draft,
      boolean canWrite,
      Actions actions) {
    super(activity);
    this.activity = activity;
    this.actions = actions;
    this.dark = dark;
    this.target = target;
    writable =
        canWrite
            && target.available
            && target.owner != 0
            && target.dialog != 0
            && !label(target.account).isEmpty()
            && !label(target.title).isEmpty();
    background = dark ? 0xff0e1621 : 0xffe6f0eb;
    panel = dark ? 0xff182431 : Color.WHITE;
    ink = dark ? 0xffeef5fb : 0xff16212c;
    sub = dark ? 0xffadbfce : 0xff506473;
    blue = dark ? 0xff65bafa : 0xff096fb5;
    setOrientation(VERTICAL);
    setBackgroundColor(background);
    setSaveFromParentEnabled(false);
    addView(header(), F, W);
    older = button("加载更早的消息");
    older.setVisibility(GONE);
    older.setOnClickListener(v -> requestOlder());
    addView(older, F, W);
    status = notice();
    addView(status, F, W);
    FrameLayout area = new FrameLayout(activity);
    list = new ListView(activity);
    list.setDivider(null);
    list.setSelector(android.R.color.transparent);
    list.setStackFromBottom(true);
    list.setSaveEnabled(false);
    list.setPadding(0, dp(5), 0, dp(5));
    list.setAdapter(messages);
    list.setOnScrollListener(
        new AbsListView.OnScrollListener() {
          @Override
          public void onScrollStateChanged(AbsListView view, int state) {
            if (state == SCROLL_STATE_TOUCH_SCROLL) dragged = true;
            if (state == SCROLL_STATE_IDLE && dragged) {
              dragged = false;
              if (!list.canScrollVertically(-1) && list.canScrollVertically(1)) requestOlder();
            }
          }

          @Override
          public void onScroll(AbsListView view, int first, int count, int total) {
            if (jump != null && !view.canScrollVertically(1)) jump.setVisibility(GONE);
            queueRead();
          }
        });
    list.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> queueRead());
    area.addView(list, F, F);
    empty = text("正在加载消息…", 15, sub, false);
    empty.setGravity(Gravity.CENTER);
    empty.setPadding(dp(20), dp(8), dp(20), dp(8));
    area.addView(empty, F, F);
    jump = button("查看新消息 ↓");
    jump.setBackground(round(panel, 24));
    jump.setVisibility(GONE);
    jump.setOnClickListener(
        v -> {
          if (!disposed && !rows.isEmpty()) list.setSelection(rows.size() - 1);
          jump.setVisibility(GONE);
        });
    FrameLayout.LayoutParams floating =
        new FrameLayout.LayoutParams(W, W, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
    floating.bottomMargin = dp(8);
    area.addView(jump, floating);
    addView(area, new LayoutParams(F, 0, 1));
    feedback = notice();
    addView(feedback, F, W);
    if (writable) {
      LinearLayout compose = new LinearLayout(activity);
      compose.setBackgroundColor(panel);
      compose.setGravity(Gravity.BOTTOM);
      editor = new EditText(activity);
      editor.setHint("输入消息");
      editor.setTextSize(16);
      editor.setTextColor(ink);
      editor.setHintTextColor(sub);
      editor.setMinHeight(dp(52));
      editor.setMaxLines(4);
      editor.setBackground(null);
      editor.setPadding(dp(16), dp(12), dp(8), dp(12));
      editor.setInputType(
          InputType.TYPE_CLASS_TEXT
              | InputType.TYPE_TEXT_FLAG_MULTI_LINE
              | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
      editor.setImeOptions(EditorInfo.IME_ACTION_NONE | EditorInfo.IME_FLAG_NO_ENTER_ACTION);
      Board.privateInput(editor);
      editor.setText(safe(draft));
      editor.setSelection(editor.length());
      compose.addView(editor, new LayoutParams(0, W, 1));
      send = button("发送");
      send.setMinHeight(dp(52));
      send.setOnClickListener(v -> review());
      compose.addView(send, W, W);
      addView(compose, F, W);
    } else {
      TextView readOnly = button("当前聊天只读");
      readOnly.setTextColor(sub);
      addView(readOnly, F, W);
    }
  }

  private int dp(int n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }

  private GradientDrawable round(int color, int radius) {
    GradientDrawable drawable = new GradientDrawable();
    drawable.setCornerRadius(dp(radius));
    drawable.setColor(color);
    return drawable;
  }

  private TextView text(String value, int size, int color, boolean bold) {
    TextView t = new TextView(activity);
    t.setTextSize(size);
    t.setTextColor(color);
    t.setAutoLinkMask(0);
    t.setLinksClickable(false);
    t.setSaveEnabled(false);
    t.setText(value);
    if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    return t;
  }

  private TextView button(String name) {
    TextView t = text(name, 15, blue, true);
    t.setBackgroundColor(panel);
    t.setGravity(Gravity.CENTER);
    t.setMinHeight(dp(48));
    t.setPadding(dp(14), dp(5), dp(14), dp(5));
    return t;
  }

  private TextView notice() {
    TextView t = text("", 13, sub, false);
    t.setGravity(Gravity.CENTER);
    t.setPadding(dp(12), dp(6), dp(12), dp(6));
    t.setBackgroundColor(panel);
    t.setVisibility(GONE);
    return t;
  }

  private LinearLayout header() {
    LinearLayout bar = new LinearLayout(activity);
    bar.setBackgroundColor(panel);
    bar.setMinimumHeight(dp(60));
    bar.setGravity(Gravity.CENTER_VERTICAL);
    TextView back = button("←");
    back.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 26);
    back.setPadding(0, 0, 0, 0);
    back.setContentDescription("返回");
    back.setOnClickListener(
        v -> {
          if (!disposed) actions.back();
        });
    bar.addView(back, dp(52), dp(52));
    String title = label(target.title);
    if (title.isEmpty()) title = "未命名聊天";
    TextView avatar =
        text(title.substring(0, title.offsetByCodePoints(0, 1)), 18, Color.WHITE, true);
    avatar.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 18);
    avatar.setGravity(Gravity.CENTER);
    GradientDrawable gradient =
        new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM, new int[] {0xff62b8f7, 0xff267ac2});
    gradient.setShape(GradientDrawable.OVAL);
    avatar.setBackground(gradient);
    bar.addView(avatar, dp(40), dp(40));
    LinearLayout labels = new LinearLayout(activity);
    labels.setOrientation(VERTICAL);
    labels.setPadding(dp(11), dp(7), dp(12), dp(7));
    for (TextView value :
        new TextView[] {text(title, 17, ink, true), text(label(target.account), 13, sub, false)}) {
      value.setSingleLine(true);
      value.setEllipsize(TextUtils.TruncateAt.END);
      labels.addView(value, F, W);
    }
    bar.addView(labels, new LayoutParams(0, W, 1));
    return bar;
  }

  private boolean active() {
    return !disposed
        && isAttachedToWindow()
        && isShown()
        && getWindowVisibility() == VISIBLE
        && !activity.isFinishing()
        && !activity.isDestroyed();
  }

  private void requestOlder() {
    if (!active() || loadingOlder || !hasOlder) return;
    loadingOlder = true;
    older.setEnabled(false);
    older.setText("正在加载…");
    actions.older();
  }

  /**
   * Replace the full oldest-first snapshot. Keep the same message at the same offset on prepend.
   */
  public void display(List<Row> orderedOldestFirst, boolean hasOlder, String status) {
    if (disposed) return;
    View top = list.getChildAt(0);
    Row anchor = top instanceof Bubble ? ((Bubble) top).row : null;
    int y = top == null ? 0 : top.getTop() - list.getPaddingTop();
    boolean follow = rows.isEmpty() || top == null || !list.canScrollVertically(1);
    long previousLast = rows.isEmpty() ? 0 : rows.get(rows.size() - 1).id;
    rows.clear();
    if (orderedOldestFirst != null)
      for (Row row : orderedOldestFirst) if (row != null) rows.add(row);
    this.hasOlder = hasOlder;
    loadingOlder = false;
    older.setEnabled(hasOlder);
    older.setText("加载更早的消息");
    older.setVisibility(hasOlder ? VISIBLE : GONE);
    String info = safe(status).trim();
    empty.setText(info.isEmpty() ? "暂无消息" : info);
    empty.setVisibility(rows.isEmpty() ? VISIBLE : GONE);
    this.status.setText(info);
    this.status.setVisibility(!rows.isEmpty() && !info.isEmpty() ? VISIBLE : GONE);
    messages.notifyDataSetChanged();
    if (rows.isEmpty()) {
      jump.setVisibility(GONE);
    } else if (follow) {
      list.setSelection(rows.size() - 1);
      jump.setVisibility(GONE);
    } else {
      if (anchor != null) {
        for (int i = 0; i < rows.size(); i++) {
          if (rows.get(i).id == anchor.id) {
            list.setSelectionFromTop(i, y);
            break;
          }
        }
      }
      if (previousLast != rows.get(rows.size() - 1).id) jump.setVisibility(VISIBLE);
    }
    queueRead();
  }

  private void queueRead() {
    if (disposed || readingPosted || rows.isEmpty()) return;
    readingPosted = true;
    postOnAnimation(readVisible);
  }

  @Override
  public void onWindowFocusChanged(boolean focused) {
    super.onWindowFocusChanged(focused);
    if (focused) queueRead();
  }

  @Override
  protected void onAttachedToWindow() {
    super.onAttachedToWindow();
    queueRead();
  }

  @Override
  protected void onWindowVisibilityChanged(int visibility) {
    super.onWindowVisibilityChanged(visibility);
    if (visibility == VISIBLE && rows != null) queueRead();
  }

  private void reportVisible() {
    readingPosted = false;
    if (!active()
        || !target.available
        || !hasWindowFocus()
        || confirmation != null
        || rows.isEmpty()
        || list.isLayoutRequested()) return;
    long[] ids = new long[list.getChildCount()];
    int n = 0;
    Rect visible = new Rect();
    Rect overlap = new Rect();
    boolean floating = jump.getVisibility() == VISIBLE && jump.getGlobalVisibleRect(overlap);
    for (int i = 0; i < list.getChildCount(); i++) {
      View child = list.getChildAt(i);
      if (!(child instanceof Bubble)) continue;
      Bubble bubble = (Bubble) child;
      Row row = bubble.row;
      int position = list.getFirstVisiblePosition() + i;
      if (position < 0
          || position >= rows.size()
          || rows.get(position) != row
          || row.outgoing
          || row.id <= 0
          || seen.contains(row.id)) continue;
      if (!bubble.body.getGlobalVisibleRect(visible)
          || visible.isEmpty()
          || (floating && overlap.contains(visible))) continue;
      seen.add(row.id);
      ids[n++] = row.id;
    }
    if (n > 0) actions.viewed(Arrays.copyOf(ids, n));
  }

  private void note(String value) {
    feedback.setText(value);
    feedback.setVisibility(VISIBLE);
  }

  private void review() {
    if (!writable || !active() || submitting || confirmation != null) return;
    String value = editor.getText().toString();
    if (value.trim().isEmpty()) {
      note("请输入消息");
      return;
    }
    if (value.length() > 4096) {
      note("消息过长，请分段后再发送");
      return;
    }
    AlertDialog dialog =
        new AlertDialog.Builder(
                activity,
                dark
                    ? android.R.style.Theme_Material_Dialog_Alert
                    : android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("确认发送消息？")
            .setMessage(
                "当前账号  "
                    + label(target.account)
                    + "\n账号 ID  "
                    + target.owner
                    + "\n\n发送到  "
                    + label(target.title)
                    + "\n聊天 ID  "
                    + target.dialog
                    + "\n\n"
                    + value)
            .setNegativeButton("返回修改", null)
            .setPositiveButton(
                "确认发送",
                (d, which) -> {
                  if (d != confirmation || !active() || submitting || !writable) return;
                  if (!value.contentEquals(editor.getText())) {
                    note("内容已更改，请重新确认");
                    return;
                  }
                  submitting = true;
                  long id = ++attempt;
                  editor.setEnabled(false);
                  send.setEnabled(false);
                  note("提交中…");
                  try {
                    actions.submit(value, error -> main.post(() -> complete(id, value, error)));
                  } catch (RuntimeException error) {
                    complete(id, value, "提交状态未知，请先核对会话");
                  }
                })
            .create();
    confirmation = dialog;
    dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    dialog.setOnDismissListener(
        d -> {
          if (confirmation == d) confirmation = null;
          queueRead();
        });
    dialog.show();
  }

  private void complete(long id, String value, String error) {
    if (disposed || id != attempt || !submitting) return;
    submitting = false;
    editor.setEnabled(true);
    send.setEnabled(true);
    if (error == null) {
      if (value.contentEquals(editor.getText())) editor.setText("");
      note("已提交，送达状态请查看消息");
    } else {
      note(error.trim().isEmpty() ? "提交失败，原文已保留" : error);
    }
  }

  /** Called by the owner when leaving, changing accounts or losing access. */
  public void dispose() {
    if (disposed) return;
    disposed = true;
    attempt++;
    if (confirmation != null) confirmation.dismiss();
    confirmation = null;
    removeCallbacks(readVisible);
    main.removeCallbacksAndMessages(null);
    if (editor != null) editor.setText("");
    list.setOnScrollListener(null);
    list.setAdapter(null);
    rows.clear();
    seen.clear();
    removeAllViews();
  }

  private final class Messages extends BaseAdapter {
    @Override
    public int getCount() {
      return rows.size();
    }

    @Override
    public Row getItem(int position) {
      return rows.get(position);
    }

    @Override
    public long getItemId(int position) {
      return rows.get(position).id;
    }

    @Override
    public View getView(int position, View old, ViewGroup parent) {
      Bubble bubble = old instanceof Bubble ? (Bubble) old : new Bubble();
      Row row = getItem(position);
      String today = row.time > 0 ? date.format(new Date(row.time)) : "";
      boolean divider =
          position == 0 || !today.equals(date.format(new Date(getItem(position - 1).time)));
      bubble.bind(row, divider ? today : "");
      return bubble;
    }
  }

  private final class Bubble extends LinearLayout {
    Row row;
    final LinearLayout shape;
    final TextView day, author, body, meta;

    Bubble() {
      super(activity);
      setOrientation(VERTICAL);
      setPadding(dp(10), dp(2), dp(10), dp(2));
      day = text("", 12, Color.WHITE, true);
      day.setBackground(round(dark ? 0xff34596d : 0xff55796d, 14));
      day.setPadding(dp(10), dp(3), dp(10), dp(3));
      LayoutParams cap = new LayoutParams(W, W);
      cap.gravity = Gravity.CENTER_HORIZONTAL;
      cap.setMargins(0, dp(8), 0, dp(9));
      addView(day, cap);
      shape = new LinearLayout(activity);
      shape.setOrientation(VERTICAL);
      shape.setPadding(dp(12), dp(7), dp(12), dp(6));
      author = text("", 14, blue, true);
      author.setMaxLines(1);
      author.setEllipsize(TextUtils.TruncateAt.END);
      body = text("", 16, ink, false);
      meta = text("", 12, sub, false);
      meta.setGravity(Gravity.END);
      shape.addView(author, W, W);
      shape.addView(body, W, W);
      LayoutParams stamp = new LayoutParams(W, W);
      stamp.gravity = Gravity.END;
      shape.addView(meta, stamp);
      addView(shape, new LayoutParams(W, W));
    }

    void bind(Row r, String date) {
      row = r;
      day.setText(date);
      day.setVisibility(date.isEmpty() ? GONE : VISIBLE);
      boolean out = r.outgoing;
      LayoutParams p = (LayoutParams) shape.getLayoutParams();
      p.gravity = out ? Gravity.RIGHT : Gravity.LEFT;
      p.setMargins(out ? dp(44) : 0, 0, out ? 0 : dp(44), 0);
      shape.setLayoutParams(p);
      shape.setBackground(
          round(out ? (dark ? 0xff2b5278 : 0xffdcf8c6) : (dark ? 0xff1f3042 : Color.WHITE), 16));
      author.setText(label(r.sender));
      author.setVisibility(out || author.length() == 0 ? GONE : VISIBLE);
      body.setText(r.text.isEmpty() ? "暂无可显示的文字" : r.text);
      String time = r.time > 0 ? clock.format(new Date(r.time)) : "";
      meta.setText((r.state.isEmpty() ? "" : r.state + "  ") + time);
      meta.setTextColor(out ? (dark ? 0xffd1e9ff : 0xff356738) : sub);
      meta.setVisibility(meta.length() == 0 ? GONE : VISIBLE);
    }
  }
}
