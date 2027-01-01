// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.fluxgram.ui.Glyph.*;

import android.app.AlertDialog;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import java.text.SimpleDateFormat;
import java.util.*;
import org.fluxgram.core.*;
import org.fluxgram.core.Desk.Chat;

/** Shared, native Android dashboard. Row binding does not touch the Telegram network. */
public final class Board extends LinearLayout {
  public interface Recovery {
    boolean confirm();

    default boolean canDelete() { return false; }

    default ApprovalStorage.Deletion delete() { return null; }
  }

  public interface Host {
    String source();

    void refresh();

    boolean open(Chat chat, String draft);

    /** A bookmark must never fall back to another message or switch accounts. */
    default boolean openOriginal(Chat chat) { return false; }

    default void accessChanged(Chat chat) {}

    default void accountFilterChanged() {}

    default Recovery draftRecovery(Chat chat) { return null; }

    default boolean cleanupPending() { return false; }

    /** Only requested after an explicit tap in the current account's action menu. */
    default void loadDetails(Chat chat) {}

    /** Only the offline sample host opts in. Zero disables in-memory search handoff. */
    default long searchGeneration() { return 0; }

    default boolean canDraft() {
      return true;
    }

    /** False if visiting this chat would tear down the current account's navigation stack. */
    default boolean currentAccount(Chat chat) {
      return true;
    }

    default boolean acceptsDraft(Chat chat) {
      return canDraft() && currentAccount(chat);
    }

    default boolean nativeEditor() {
      return false;
    }

    default boolean hasNativeChatList() {
      return false;
    }

    default boolean existingDraft(Chat chat) {
      return false;
    }

    default String accountState(Chat c) {
      return "";
    }

    default void clearHits() {}

    default String hit(Chat chat, String lowercaseQuery) {
      return null;
    }

    default void extra() {}

    default boolean hideListPreviews() { return false; }

    default boolean hasConsole() { return false; }

    default void console(long owner) {}

    default String extraLabel() {
      return null;
    }
  }

  private static final int F = -1, W = -2;
  private final String SWITCH_FOR_TODO = UiText.pick("请先在客户端切换到此账号，再整理待办", "Switch to this account before managing tasks");
  private final String[] TABS = {UiText.pick("收件箱", "Inbox"), UiText.pick("简报", "Briefing"), UiText.pick("待办", "Tasks"), UiText.pick("权限", "Permissions")};
  private final String[] LOCAL_FILTERS = {UiText.pick("全部", "All"), UiText.pick("参与简报", "In briefing"), UiText.pick("已标记", "Marked"), UiText.pick("有重复", "Duplicates")};
  private static final int LOCAL_REPEATS = 3;
  private final String[] FILTERS = {UiText.pick("全部", "All"), UiText.pick("未读", "Unread"), UiText.pick("提及我", "Mentions"), UiText.pick("回复我", "Replies"), UiText.pick("静音", "Muted")};
  private final String[] LEVELS = {UiText.pick("关闭", "Off"), UiText.pick("只读", "Read only"), UiText.pick("需审批", "Approval required")};
  private static final int[][] GRADIENTS = {
    {0xff66b8f9, 0xff378ae4},
    {0xffefaa61, 0xffe98147},
    {0xff91a0ff, 0xff8056e7},
    {0xff74d7bc, 0xff23aa8d},
    {0xfff89caa, 0xffe15a80},
    {0xff7ad1ed, 0xff429ac5},
    {0xff9794e9, 0xff6b73cc},
    {0xff91d976, 0xff4db066}
  };
  private final Context ctx;
  private final Desk desk;
  private final Host host;
  private final BoardDraftReview drafts;
  private final BoardSections sections;
  private final BoardTaskState tasks;
  private BatchMarks marks;
  private String batchNotice;
  private final Map<String, DayBrief.Item> citations = new HashMap<>();
  private final Set<String> shownLater = new HashSet<>();
  private final BoardArchive archiveDays = new BoardArchive();
  private final boolean dark;
  private final int bg, ink, sub, blue, wash, line, hint, neutral;
  private final LinearLayout toolbar, filters, nav;
  private final TextView source;
  private final BoardChatList list;
  private final View empty;
  private final LinearLayout above;
  private final ArrayList<Chat> visible = new ArrayList<>();
  private final Map<String, String> hits = new HashMap<>();
  private final LinkedHashMap<Long, String> accounts = new LinkedHashMap<>();
  private int tab, filter;
  private long owner;
  private String query = "", originalQuery = "";
  private EditText search;
  private long searchGeneration, searchRevision, searchOwner;
  private AlertDialog modal;
  private final BoardDraftComposer composer;
  private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm", UiText.locale());
  private final SimpleDateFormat date = new SimpleDateFormat(UiText.pick("M月d日", "MMM d"), UiText.locale());

  public Board(Context context, Desk desk, Host host, boolean dark) {
    super(context);
    this.ctx = context;
    this.desk = desk;
    this.host = host;
    drafts = new BoardDraftReview(this, desk, host);
    sections = new BoardSections(host.hasNativeChatList());
    this.marks = new BatchMarks(desk, host::currentAccount);
    this.dark = dark;
    bg = dark ? 0xff182431 : 0xffffffff;
    ink = dark ? 0xffeef5fb : 0xff16212c;
    sub = dark ? 0xffaabaca : 0xff586c7c;
    blue = dark ? 0xff65bafa : 0xff096fb5;
    wash = dark ? 0xff233f58 : 0xffe5f3ff;
    line = dark ? 0xff283847 : 0xffe7ebee;
    hint = dark ? 0xff223140 : 0xfff2f5f8;
    neutral = dark ? 0xff475767 : 0xffe0e8ee;
    composer = new BoardDraftComposer(this, desk, host, dark, ink, sub, bg);
    setOrientation(VERTICAL);
    setBackgroundColor(bg);
    toolbar = bar(false);
    toolbar.setPadding(dp(6), 0, dp(4), 0);
    toolbar.setMinimumHeight(dp(58));
    addView(toolbar, F, W);
    tasks = new BoardTaskState(this, desk, blue);
    source = text("", 12, sub, false);
    source.setGravity(Gravity.CENTER_VERTICAL);
    source.setPadding(dp(18), dp(6), dp(14), dp(6));
    source.setMaxLines(3);
    source.setMinHeight(dp(48));
    source.setOnClickListener(v -> host.refresh());
    filters = bar(false);
    if (!sections.nativePage) {
      addView(filters, F, W);
      addView(rule(), F, 1);
    }
    above = bar(true);
    above.setLayoutParams(new AbsListView.LayoutParams(F, W));
    list = new BoardChatList(ctx, above, visible, Cell::new, this::staleRow);
    list.setDivider(null);
    list.setVerticalScrollBarEnabled(false);
    list.setClipToPadding(false);
    list.setSelector(new ColorDrawable(wash));
    list.setPadding(0, 0, 0, dp(8));
    FrameLayout layer = new FrameLayout(ctx);
    layer.addView(list, F, F);
    empty = text(UiText.pick("没有匹配的聊天", "No matching chats"), 15, sub, false);
    ((TextView) empty).setMaxLines(Integer.MAX_VALUE);
    ((TextView) empty).setGravity(Gravity.CENTER);
    empty.setMinimumHeight(dp(86));
    empty.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
    addView(layer, new LayoutParams(F, 0, 1));
    list.setOnItemClickListener(
        (p, v, i, id) -> {
          Chat c = list.verified(v, i, id, false);
          if (c == null) return;
          if (marks.size() > 0) chooseMark(c);
          else if (tab == LOCK) permissions(c);
          else if (tab == REPORT && host instanceof LocalArchive) {
            DayBrief.Item item = citations.get(c.key());
            if (item == null || !desk.enabled(c) || !((LocalArchive) host).openEntry(c, item.row))
              toast(UiText.pick("该条消息已不可用", "Message unavailable"));
          } else if (tab == INBOX
              && host instanceof LocalArchive
              && filter == LOCAL_REPEATS
              && query.isEmpty()) {
            LocalArchive file = (LocalArchive) host;
            if (!file.openEntry(c, file.lastRepeatedRow(c))) toast(UiText.pick("该条消息已不可用", "Message unavailable"));
          } else if (tab == TODO && desk.pending(c) != null) drafts.review(desk.pending(c));
          else if (tab == TODO && shownLater.contains(c.key())) openLater(c);
          else if (tab == TODO && (!desk.current(c) || !Boolean.TRUE.equals(tasks.read(c)))) {
            if (tasks.failed()) return;
            changed();
            toast(UiText.pick("待办已变化，请重新选择", "Tasks changed. Select again."));
          }
          else if (!c.available) toast(UiText.pick("聊天尚未加载，请刷新后重试", "Chat not loaded. Refresh and try again."));
          else if (!desk.persistent() && desk.hasDrafts() && !host.currentAccount(c))
            toast(UiText.pick("切换账号会清空草稿，请先处理待审批草稿", "Review pending drafts before switching accounts to avoid losing them."));
          else host.open(c, null);
        });
    list.setOnItemLongClickListener(
        (p, v, i, id) -> {
          Chat c = list.verified(v, i, id, true);
          if (c == null) return true;
          if (marks.size() > 0) chooseMark(c);
          else actions(c);
          return true;
        });
    nav = bar(false);
    if (!sections.nativePage) {
      addView(rule(), F, 1);
      nav.setPadding(dp(6), dp(5), dp(6), dp(6));
      nav.setMinimumHeight(dp(66));
      addView(nav, F, W);
    }
    changed();
  }

  int dp(float x) {
    return Math.round(getResources().getDisplayMetrics().density * x);
  }

  @Override
  protected void onMeasure(int widthSpec, int heightSpec) {
    // The host owns its action bar. Let the user see results above a landscape keyboard.
    int height = MeasureSpec.getSize(heightSpec) - getPaddingTop() - getPaddingBottom();
    boolean compact =
        search != null
            && MeasureSpec.getMode(heightSpec) != MeasureSpec.UNSPECIFIED
            && height < dp(300);
    filters.setVisibility(compact ? GONE : VISIBLE);
    nav.setVisibility(compact ? GONE : VISIBLE);
    super.onMeasure(widthSpec, heightSpec);
  }

  @Override
  public void onWindowFocusChanged(boolean hasFocus) {
    super.onWindowFocusChanged(hasFocus);
    if (hasFocus && isAttachedToWindow() && !date.getTimeZone().equals(TimeZone.getDefault())) {
      changed();
    }
  }

  @Override
  protected void onSizeChanged(int w, int h, int oldWidth, int oldHeight) {
    super.onSizeChanged(w, h, oldWidth, oldHeight);
    if (oldWidth > 0 && w > 0 && oldWidth != w)
      post(
          () -> {
            if (isAttachedToWindow()) changed();
          });
  }

  private int windowWidth() {
    int width = getWidth();
    return width > 0 ? width : dp(getResources().getConfiguration().screenWidthDp);
  }

  // For short labels which must fit a single fixed column, keep as much of the
  // requested text size as possible. Dialog and message text use normal sp.
  private void fitLabel(TextView view, int width) {
    float natural = view.getPaint().measureText(view.getText().toString());
    if (natural > width && width > 0) {
      view.setTextSize(
          android.util.TypedValue.COMPLEX_UNIT_PX,
          (float) Math.floor(view.getTextSize() * width / natural));
    }
  }

  private LinearLayout bar(boolean vertical) {
    LinearLayout l = new LinearLayout(ctx);
    l.setOrientation(vertical ? VERTICAL : HORIZONTAL);
    l.setGravity(Gravity.CENTER_VERTICAL);
    return l;
  }

  private View rule() {
    View v = new View(ctx);
    v.setBackgroundColor(line);
    return v;
  }

  private GradientDrawable rounded(int color, float radius) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(dp(radius));
    return d;
  }

  TextView text(String s, int size, int color, boolean bold) {
    TextView v = new TextView(ctx);
    v.setText(s);
    v.setTextSize(size);
    v.setTextColor(color);
    v.setGravity(Gravity.CENTER_VERTICAL);
    if (bold) v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    v.setMaxLines(1);
    v.setHorizontallyScrolling(false);
    v.setEllipsize(TextUtils.TruncateAt.END);
    v.setIncludeFontPadding(false);
    return v;
  }

  private Glyph icon(int kind, int color, String label, OnClickListener action) {
    Glyph v = new Glyph(ctx, kind, color, 23);
    v.setContentDescription(label);
    v.setBackground(
        new RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x1c518ec2), null, rounded(0xff000000, 30)));
    v.setOnClickListener(action);
    return v;
  }

  void toast(String s) {
    Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show();
  }

  private void place(LinearLayout parent, View view, int width, int height, int marginLeft) {
    LayoutParams p = new LayoutParams(width, height);
    p.leftMargin = dp(marginLeft);
    parent.addView(view, p);
  }

  private void header() {
    toolbar.removeAllViews();
    boolean hide = sections.waiting() || sections.archive();
    toolbar.setVisibility(hide ? GONE : VISIBLE);
    if (hide) return;
    if (marks.size() > 0) {
      toolbar.addView(icon(BACK, ink, UiText.pick("取消多选", "Cancel selection"), v -> finishSelection()), dp(48), dp(48));
      TextView count = text(UiText.pick("已选 ", "Selected: ") + marks.size(), 19, ink, true);
      count.setContentDescription(UiText.pick("已选 ", "Selected: ") + marks.size() + UiText.pick(" 个聊天，", " · ") + accounts.get(marks.owner()));
      fitLabel(count, Math.max(dp(72), windowWidth() - dp(227)));
      toolbar.addView(count, new LayoutParams(0, W, 1));
      toolbar.addView(action(UiText.pick("添加待办", "Add task"), v -> applySelection(true)), dp(82), W);
      toolbar.addView(action(UiText.pick("完成待办", "Complete task"), v -> applySelection(false)), dp(82), W);
      return;
    }
    if (search != null) {
      toolbar.addView(icon(BACK, ink, UiText.pick("关闭搜索", "Close search"), v -> closeSearch()), dp(48), dp(48));
      search.setMinHeight(dp(48));
      toolbar.addView(search, new LayoutParams(0, W, 1));
      search.requestFocus();
      search.post(
          () -> {
            if (search != null)
              ((InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE))
                  .showSoftInput(search, 0);
          });
      return;
    }
    TextView name = text(sections.nativePage ? sections.title() : TABS[tab],
        sections.nativePage ? 18 : 23, ink, true);
    // Reserve the action buttons, selector chevron, and margins before measuring labels.
    int labelSpace = Math.max(dp(120), windowWidth() - dp(164));
    int accountWidth = Math.min(dp(95), labelSpace / 2);
    if (sections.nativePage) {
      name.setMaxLines(2);
      name.setPadding(dp(10), dp(8), dp(4), dp(8));
      toolbar.addView(name, new LayoutParams(0, W, 1));
    } else {
      fitLabel(name, labelSpace - accountWidth);
      place(toolbar, name, W, W, 10);
      toolbar.addView(new View(ctx), new LayoutParams(0, 1, 1));
    }
    if (host instanceof LocalArchive) {
      TextView badge = text(UiText.pick("本地导出", "Local export"), 13, sub, true);
      fitLabel(badge, accountWidth);
      toolbar.addView(badge, W, W);
    } else {
      LinearLayout picker = bar(false);
      picker.setBackground(rounded(hint, 20));
      picker.setPadding(dp(8), dp(3), dp(5), dp(3));
      picker.setMinimumHeight(dp(40));
      picker.setContentDescription(UiText.pick("筛选账号", "Filter by account"));
      if (android.os.Build.VERSION.SDK_INT >= 30)
        picker.setStateDescription(owner == 0 ? UiText.pick("全部账号", "All accounts") : accounts.get(owner));
      TextView acc = text(owner == 0 ? UiText.pick("全部账号", "All accounts") : accounts.get(owner), 13, ink, true);
      if (owner == 0) fitLabel(acc, accountWidth - dp(1));
      acc.setMaxWidth(accountWidth);
      picker.addView(acc, W, W);
      place(picker, new Glyph(ctx, DOWN, sub, 17), dp(18), dp(20), 2);
      picker.setOnClickListener(v -> chooseAccount());
      toolbar.addView(picker, W, W);
    }
    place(toolbar, icon(SEARCH, ink, UiText.pick("搜索聊天", "Search chats"), v -> openSearch()), dp(48), dp(48), 3);
    if (sections.nativePage && !sections.review()) {
      toolbar.addView(icon(RELOAD, ink, UiText.pick("刷新", "Refresh"), v -> host.refresh()), dp(48), dp(48));
    } else {
      toolbar.addView(icon(MORE, ink, UiText.pick("更多操作", "More options"), v -> menu()), dp(48), dp(48));
    }
  }

  private void openSearch() {
    searchGeneration = host.searchGeneration();
    searchRevision = desk.accessRevision();
    searchOwner = owner;
    search = new EditText(ctx);
    search.setTextColor(ink);
    search.setTextSize(17);
    search.setHintTextColor(sub);
    search.setHint(sections.search() ? UiText.pick("搜索聊天", "Search chats")
        : tab == REPORT && host instanceof LocalArchive ? UiText.pick("搜索当日聊天和摘要", "Search chats and summaries for this day") : UiText.pick("搜索当前列表", "Search this list"));
    search.setFilters(new InputFilter[] {new InputFilter.LengthFilter(256)});
    search.setBackground(null);
    search.setSingleLine(true);
    search.setImeOptions(EditorInfo.IME_ACTION_SEARCH | 0x01000000);
    privateInput(search);
    search.addTextChangedListener(
        new TextWatcher() {
          public void afterTextChanged(Editable s) {
            if (search == null || search.getText() != s) return;
            list.queryChanged();
            originalQuery = s.toString().trim();
            query = originalQuery.toLowerCase(Locale.ROOT);
            removeCallbacks(applySearch);
            postDelayed(applySearch, 170);
          }

          public void onTextChanged(CharSequence s, int i, int b, int c) {}

          public void beforeTextChanged(CharSequence s, int i, int c, int a) {}
        });
    header();
  }

  /** Single-use configuration handoff. No view, activity, message, grant or archive is retained. */
  public static final class SearchState {
    private final long generation, owner;
    private final Set<Long> accounts;
    private final int tab, filter;
    private String text;

    private SearchState(Board board) {
      generation = board.searchGeneration;
      owner = board.owner;
      accounts = new HashSet<>(board.accounts.keySet());
      tab = board.tab;
      filter = board.filter;
      text = board.search.getText().toString();
    }
  }

  private boolean currentSearch() {
    return searchGeneration != 0 && host.searchGeneration() == searchGeneration
        && desk.accessRevision() == searchRevision && owner == searchOwner;
  }

  public SearchState retainSearch() {
    if (search == null || !currentSearch() || marks.size() != 0 || search.getParent() != toolbar)
      return null;
    return new SearchState(this);
  }

  public void restoreSearch(SearchState state) {
    String text = state.text;
    state.text = null;
    if (text == null || state.generation != host.searchGeneration()
        || search != null || owner != 0 || tab != INBOX || filter != 0 || marks.size() != 0
        || !accounts.keySet().equals(state.accounts)
        || (state.owner != 0 && !accounts.containsKey(state.owner))) return;
    // Rebuild the exact account filter before evaluating any characters of the query.
    owner = state.owner;
    tab = state.tab;
    filter = state.filter;
    openSearch();
    search.setText(text);
    search.setSelection(search.length());
    removeCallbacks(applySearch);
    changed();
  }

  private final Runnable applySearch =
      () -> {
        rows();
        listTop();
      };

  private void listTop() {
    list.setSelection(0);
  }

  /** Clear both the pending filter and the detached editor on teardown. */
  public void discardSearch() {
    EditText old = search;
    if (old != null) {
      list.queryChanged();
      ((InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE))
          .hideSoftInputFromWindow(old.getWindowToken(), 0);
    }
    search = null;
    originalQuery = query = "";
    removeCallbacks(applySearch);
    if (old != null && old.length() != 0) old.setText("");
  }

  private void closeSearch() {
    discardSearch();
    header();
    rows();
  }

  public boolean back(boolean invoked) {
    if (marks.size() > 0) {
      if (invoked) finishSelection();
      return true;
    }
    if (search != null) {
      if (sections.search() && query.isEmpty()) return false;
      if (invoked) closeSearch();
      return true;
    }
    if (sections.nativePage) return false;
    if (tab != 0 || filter != 0) {
      if (invoked) navigate(0, 0);
      return true;
    }
    return false;
  }

  public void dismissOverlay() {
    list.cancelGestures();
    composer.dismissRecovery();
    dismissModal();
    marks = new BatchMarks(desk, host::currentAccount);
    batchNotice = null;
    removeCallbacks(applySearch);
  }

  @Override
  protected void onDetachedFromWindow() {
    dismissOverlay();
    super.onDetachedFromWindow();
  }

  private void navigate(int page, int type) {
    marks.clear();
    tab = page;
    filter = type;
    if (search != null) closeSearch();
    changed();
    listTop();
  }

  public NativeMenu.Target currentSection() { return sections.current(); }

  /** 只带回账号筛选，首次刷新由 changed() 核对账号是否仍可见。 */
  public void inheritAccountFilter(Board previous) {
    if (sections.waiting()) owner = previous.owner;
  }

  /** 重建视图时恢复内容，文件和账号选择器只响应用户操作。 */
  public void restoreSection(NativeMenu.Target target) {
    if (sections.nativePage && (target == NativeMenu.Target.ARCHIVE || target == NativeMenu.Target.ACCOUNTS)) {
      dismissOverlay();
      sections.select(target);
      navigate(INBOX, 0);
    } else if (target != NativeMenu.Target.ARCHIVE && target != NativeMenu.Target.ACCOUNTS) {
      openSection(target);
    }
  }

  public void openSection(NativeMenu.Target target) {
    if (sections.nativePage) {
      if (target == NativeMenu.Target.ACCOUNTS && !sections.waiting()) {
        chooseAccount();
        return;
      }
      dismissOverlay();
      sections.select(target);
      switch (target) {
        case PERMISSIONS: navigate(LOCK, 0); break;
        case REVIEW: navigate(TODO, 0); break;
        case INBOX:
        case SEARCH: sections.select(NativeMenu.Target.SEARCH); navigate(INBOX, 0); openSearch(); break;
        case ACCOUNTS: navigate(INBOX, 0); chooseAccount(); break;
        case ARCHIVE: navigate(INBOX, 0); host.extra(); break;
        default: sections.select(null); navigate(INBOX, 0);
      }
      return;
    }
    switch (target) {
      case REPORT: navigate(REPORT, 0); break;
      case TODO:
      case REVIEW: navigate(TODO, 0); break;
      case ACCOUNTS: chooseAccount(); break;
      case PERMISSIONS: navigate(LOCK, 0); break;
      case SEARCH: navigate(INBOX, 0); openSearch(); break;
      case ARCHIVE: host.extra(); break;
      case INBOX: navigate(INBOX, 0); break;
    }
  }

  public void reset() {
    owner = 0;
    navigate(0, 0);
  }

  public void changed() {
    tasks.refresh();
    TimeZone zone = TimeZone.getDefault();
    date.setTimeZone(zone);
    clock.setTimeZone(zone);
    accounts.clear();
    for (Chat c : desk.chats()) accounts.put(c.owner, c.account);
    if (owner != 0 && !accounts.containsKey(owner)) {
      // Never widen an account's pending or active query to all accounts, even without handoff.
      discardSearch();
      owner = 0;
    }
    if (search != null && (searchGeneration != 0 || host.searchGeneration() != 0)
        && !currentSearch()) discardSearch();
    if (marks.size() > 0) {
      int matched = 0;
      for (Chat c : desk.chats()) if (marks.selected(c)) matched++;
      if (matched != marks.size()) {
        marks.clear();
        toast(UiText.pick("所选聊天已变化，请重新选择", "Selected chats changed. Select again."));
      }
    }
    if (search == null || marks.size() > 0 || search.getParent() != toolbar) header();
    if (sections.nativePage) {
      rows();
      return;
    }
    source.setText(host.source());
    if (tab == REPORT && host instanceof LocalArchive) archiveDays.update((LocalArchive) host, desk, owner, zone, tasks);
    filters.removeAllViews();
    if (tab == INBOX) {
      String[] labels = host instanceof LocalArchive ? LOCAL_FILTERS : FILTERS;
      int longest = host instanceof LocalArchive ? 4 : 3;
      for (int i = 0; i < labels.length; i++) {
        final int k = i;
        LinearLayout wrap = bar(true);
        wrap.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView f = text(labels[i], 14, filter == i ? blue : sub, true);
        // Keep labels in the same strip at a common size.
        int filterWidth = windowWidth() / labels.length - dp(11);
        if (f.getTextSize() * longest > filterWidth && filterWidth > 0) {
          f.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, (float) filterWidth / longest);
        }
        f.setGravity(Gravity.CENTER);
        f.setMinHeight(dp(45));
        wrap.addView(f, F, W);
        View marker = new View(ctx);
        marker.setBackground(rounded(i == filter ? blue : Color.TRANSPARENT, 3));
        wrap.addView(marker, dp(32), dp(3));
        wrap.setOnClickListener(v -> navigate(INBOX, k));
        wrap.setSelected(i == filter);
        filters.addView(wrap, new LayoutParams(0, W, 1));
      }
    }
    nav.removeAllViews();
    for (int j = 0; j < TABS.length; j++) {
      final int i = j;
      int color = tab == i ? blue : sub;
      LinearLayout item = bar(true);
      item.setGravity(Gravity.CENTER);
      item.setSelected(tab == i);
      Glyph g = new Glyph(ctx, i, color, 23);
      if (tab == i) g.setBackground(rounded(wash, 19));
      item.addView(g, dp(58), dp(32));
      TextView t = text(TABS[i], 11, color, true);
      t.setGravity(Gravity.CENTER);
      t.setMinHeight(dp(19));
      item.addView(t, F, W);
      item.setOnClickListener(v -> navigate(i, 0));
      nav.addView(item, new LayoutParams(0, W, 1));
    }
    rows();
  }

  private boolean matchesFilter(Chat c) {
    if (host instanceof LocalArchive) {
      if (filter == 1) return desk.enabled(c);
      if (filter == 2) return Boolean.TRUE.equals(tasks.read(c));
      if (filter == LOCAL_REPEATS) return ((LocalArchive) host).lastRepeatedRow(c) >= 0;
      return true;
    }
    return !((filter == 1 && c.unread == 0)
        || (filter == 2 && c.mentions == 0)
        || (filter == 3 && !c.reply)
        || (filter == 4 && !c.muted));
  }

  // An adapter position is only a location. Never keep a message body in an input token.
  private final class RowTarget implements BoardChatList.Target {
    final long account, dialog, revision = desk.accessRevision(), scope = owner, day = archiveDays.selected();
    final long searchAtStart = list.queryVersion();
    final int slot, message, page = tab, category = filter;
    final boolean active, selecting = marks.size() != 0, later, pending;
    final Boolean marked;
    final Guard.Level permission;

    RowTarget(Chat c) {
      account = c.owner;
      slot = c.slot;
      dialog = c.dialog;
      message = c.message;
      active = host.currentAccount(c);
      permission = desk.level(c);
      later = desk.savedForLater(c);
      marked = tasks.read(c);
      pending = desk.pending(c) != null;
    }

    @Override public boolean matches(Chat c) {
      return c != null && desk.current(c) && c.owner == account && c.slot == slot
          && c.dialog == dialog && c.message == message && revision == desk.accessRevision()
          && active == host.currentAccount(c) && permission == desk.level(c)
          && scope == owner && page == tab && category == filter && day == archiveDays.selected()
          && selecting == (marks.size() != 0) && later == desk.savedForLater(c)
          && marked != null && marked.equals(tasks.read(c)) && pending == (desk.pending(c) != null)
          && searchAtStart == list.queryVersion();
    }
  }

  private void staleRow() {
    if (tasks.failed()) return;
    toast(UiText.pick("账号、消息或权限已变化，请刷新后重新选择", "The account, message or permissions changed. Refresh and select again."));
  }

  private void rows() {
    list.beginRows();
    visible.clear();
    shownLater.clear();
    hits.clear();
    citations.clear();
    host.clearHits();
    above.removeAllViews();
    if (sections.waiting() || sections.archive()) {
      if (sections.archive()) {
        above.setPadding(dp(32), dp(96), dp(32), dp(24));
        Glyph bookmark = new Glyph(ctx, BOOKMARK, blue, 44);
        bookmark.setBackground(rounded(wash, 40));
        LayoutParams center = new LayoutParams(dp(80), dp(80));
        center.gravity = Gravity.CENTER_HORIZONTAL;
        above.addView(bookmark, center);
        TextView help = text(UiText.pick("在系统文件中选 Telegram 桌面版导出的 JSON", "Use the system file picker to choose a Telegram Desktop JSON export."), 15, sub, false);
        help.setMaxLines(4);
        help.setGravity(Gravity.CENTER);
        help.setPadding(0, dp(20), 0, dp(8));
        above.addView(help, F, W);
        TextView limits = text(UiText.pick("最大64 MiB，最多保留300个聊天、共1万条记录", "Up to 64 MiB. Keeps up to 300 chats and 10,000 entries in total."), 14, sub, false);
        limits.setMaxLines(Integer.MAX_VALUE);
        limits.setGravity(Gravity.CENTER);
        limits.setPadding(0, 0, 0, dp(24));
        above.addView(limits, F, W);
        TextView file = text(NativeMenu.Target.ARCHIVE.displayLabel(), 16, dark ? bg : Color.WHITE, true);
        file.setMinHeight(dp(50));
        file.setMaxLines(2);
        file.setGravity(Gravity.CENTER);
        file.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x28000000),
            rounded(dark ? blue : 0xff0874b5, 12), null));
        file.setFocusable(true);
        file.setOnClickListener(v -> { if (sections.archive() && v.isShown()) host.extra(); });
        above.addView(file, F, W);
      }
      list.finishRows();
      return;
    }
    above.setPadding(0, 0, 0, 0);
    if (!sections.nativePage) above.addView(source, F, W);
    if (host instanceof LocalArchive && tab == INBOX && filter == 2)
      tip(UiText.pick("这里只显示标为待办的聊天，不含稍后看", "Only chats marked as tasks appear here. Read later doesn’t count."));
    if (marks.size() > 0) tip(UiText.pick("只选择同一账号的聊天 · 不改变已读状态或草稿", "Select chats from one account. Read status and drafts won’t change."));
    else if (batchNotice != null) resultBar();
    if (tab == REPORT) {
      if (host instanceof LocalArchive) {
        if (!tasks.failed()) archiveReport((LocalArchive) host);
        finishRows();
        return;
      }
      report();
    }
    if (tab == LOCK && !sections.nativePage)
      tip(host.nativeEditor() ? UiText.pick("只读或需审批时，可长按当前账号的末条消息加入稍后看。关闭权限会清除引用。", "With read or approval access, hold a chat in this account to save its latest message for later. Turning access off removes the reference.")
          : host.canDraft() ? UiText.pick("权限仅控制本地简报和草稿。关闭后仍可在收件箱查看聊天。", "Permissions apply to local briefings and drafts. Chats stay in your inbox even with access off.")
          : UiText.pick("权限只控制本地简报。关闭后仍可在收件箱查看聊天。", "Permissions apply to local briefings. Chats stay in your inbox even with access off."));
    if (desk.storageError()) tip(host.nativeEditor()
        ? UiText.pick("有草稿未能保存或读取。长按当前账号的聊天，点「检查草稿存储」。", "Some drafts couldn’t be saved or read. Hold a chat in this account and choose “Check draft storage”.")
        : UiText.pick("本机草稿存储异常，部分操作未完成。请检查可用空间和设备密钥。", "Draft storage failed. Some changes didn’t go through. Check device storage and keys."));
    else if (host.cleanupPending())
      tip(UiText.pick("部分旧草稿暂时无法清理，原件已保留。请解锁设备并检查本机存储。", "Some older drafts couldn’t be cleared. Originals kept. Unlock your device and check storage."));
    if (tab == TODO && !sections.nativePage)
      tip(
          !host.canDraft()
              ? host instanceof LocalArchive ? UiText.pick("长按聊天可添加待办。关闭文件时清空。", "Hold a chat to add a task. Tasks clear when you close the file.") : UiText.pick("长按聊天可整理本机待办。当前版本仅供阅读。", "Hold a chat to manage local tasks. This version is read only.")
              : desk.persistent() ? UiText.pick("待审批草稿在本机加密保存，24 小时后失效。", "Drafts awaiting approval are encrypted on this device and expire in 24 hours.") : UiText.pick("长按聊天可添加待办。待审批草稿仅本次打开时保留。", "Hold a chat to add a task. Drafts awaiting approval last only until you leave."));
    int pending = 0;
    // Fold the text for list matching, but keep the original length for archive input limits.
    String term = host instanceof LocalArchive ? originalQuery : query;
    for (Chat c : desk.chats()) {
      if (owner != 0 && owner != c.owner) continue;
      if (sections.nativePage && !sections.includes(c, desk, query)) continue;
      if (tab == INBOX && !matchesFilter(c)) continue;
      if (tab == REPORT && (!desk.enabled(c) || !c.available)) continue;
      if (tab == TODO && desk.pending(c) == null && !desk.savedForLater(c)
          && !Boolean.TRUE.equals(tasks.read(c))) continue;
      if (!query.isEmpty()) {
        String hit = host.hit(c, term);
        if (hit != null) hits.put(c.key(), hit);
        else if (!(c.title + "\n" + c.account + "\n" + c.preview)
            .toLowerCase(Locale.ROOT)
            .contains(query)) continue;
      }
      if (tab == TODO && desk.savedForLater(c)) shownLater.add(c.key());
      if (tab == TODO && desk.pending(c) != null) visible.add(pending++, c);
      else visible.add(c);
    }
    finishRows();
  }

  private void finishRows() {
    list.finishRows();
    boolean show = !tasks.failed() && visible.isEmpty() && (tab != REPORT
        || (!(host instanceof LocalArchive) && !query.isEmpty()));
    ((TextView) empty).setText(sections.empty(query, tab == TODO));
    if (show && sections.review() && query.isEmpty())
      tip(UiText.pick("在本机快搜长按本账号聊天，设为需审批后起草并提交审核", "In Local chat search, hold a chat for this account, set permissions to Approval required, then draft a reply and submit it for review."));
    // Keep the empty message after the scrollable status, even with a landscape keyboard.
    if (show) above.addView(empty, F, W);
  }

  private void tip(String message) {
    TextView t = text(message, 13, sub, false);
    t.setMaxLines(Integer.MAX_VALUE);
    t.setLineSpacing(dp(2), 1);
    t.setPadding(dp(18), dp(11), dp(18), dp(11));
    t.setBackgroundColor(hint);
    above.addView(t, F, W);
  }

  private void report() {
    Coverage r = desk.count(owner);
    TextView t = text(UiText.pick("当前概览", "Overview"), 19, ink, true);
    t.setPadding(dp(18), 0, 0, 0);
    t.setMinHeight(dp(42));
    LinearLayout title = bar(false);
    title.setGravity(Gravity.CENTER_VERTICAL);
    title.addView(t, new LayoutParams(0, W, 1));
    if (marks.size() == 0) {
      TextView tidy = text(UiText.pick("整理未读", "Review unread chats"), 15, blue, true);
      tidy.setGravity(Gravity.CENTER);
      tidy.setMinHeight(dp(48));
      tidy.setPadding(dp(12), 0, dp(18), 0);
      tidy.setOnClickListener(v -> chooseBacklogOwner());
      title.addView(tidy, W, W);
    }
    above.addView(title, F, W);
    stats(
        new int[] {r.unreadCount(), r.mentionCount(), r.mutedChats()},
        new String[] {UiText.pick("未读消息", "Unread messages"), UiText.pick("提及我", "Mentions"), UiText.pick("静音聊天", "Muted chats")});
    coverage(r, query.isEmpty() ? UiText.pick("只统计当前列表中的聊天，未调用外部模型。", "Only chats in this list are counted. No external model was used.")
        : UiText.pick("概览和整理未读覆盖所选账号，搜索只筛选下方聊天。", "Overview and unread review cover selected accounts. Search filters only the chats below."));
  }

  // The ordinary overview offers suggestions only. Opening the list never enters a chat.
  private void chooseBacklogOwner() {
    Map<Long, String> owners = new LinkedHashMap<>();
    List<InboxReview.Item> candidates = InboxReview.candidates(desk, owner);
    for (InboxReview.Item item : candidates) {
      Chat c = item.chat;
      if (canToggleTodo(c)) owners.put(c.owner, c.account);
    }
    if (owners.isEmpty()) {
      if (candidates.isEmpty()) {
        toast((owner == 0 ? "" : UiText.pick("所选账号", "Selected account: ")) + UiText.pick("没有可加入待办的授权未读聊天", "No authorized unread chats to add"));
      } else {
        toast(owner == 0 ? UiText.pick("可整理的未读聊天在其他账号，请先在客户端切换账号", "Switch accounts to review unread chats in your other accounts") : SWITCH_FOR_TODO);
      }
      return;
    }
    Long[] ids = owners.keySet().toArray(new Long[0]);
    if (ids.length == 1) {
      chooseBacklog(ids[0]);
      return;
    }
    show(
        dialog()
            .setTitle(UiText.pick("选择要整理的账号", "Choose an account to review"))
            .setItems(owners.values().toArray(new String[0]), (d, i) -> chooseBacklog(ids[i])));
  }

  private void chooseBacklog(long account) {
    if (tab != REPORT || marks.size() != 0 || (owner != 0 && owner != account)) return;
    List<InboxReview.Item> items = InboxReview.candidates(desk, account);
    if (items.isEmpty() || !canToggleTodo(items.get(0).chat)) {
      toast(items.isEmpty() ? UiText.pick("账号或聊天已变化，请重新选择", "The account or chat changed. Select again.") : SWITCH_FOR_TODO);
      return;
    }
    CharSequence[] labels = new CharSequence[items.size()];
    boolean[] checked = new boolean[items.size()];
    for (int i = 0; i < items.size(); i++) {
      InboxReview.Item item = items.get(i);
      SpannableStringBuilder caption = new SpannableStringBuilder(item.chat.title);
      int start = caption.length() + 1;
      caption.append('\n').append(UiText.review(item.chat.unread, item.chat.mentions, item.chat.muted, item.reason));
      caption.setSpan(
          new android.text.style.ForegroundColorSpan(sub),
          start,
          caption.length(),
          Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      caption.setSpan(
          new android.text.style.RelativeSizeSpan(0.84f),
          start,
          caption.length(),
          Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      labels[i] = caption;
    }
    AlertDialog choices =
        show(
            dialog()
                .setTitle(items.get(0).chat.account + UiText.pick(" · 整理未读", " · Review unread chats"))
                .setMultiChoiceItems(
                    labels,
                    checked,
                    (d, i, on) -> {
                      checked[i] = on;
                      boolean some = false;
                      for (boolean yes : checked) some |= yes;
                      ((AlertDialog) d).getButton(DialogInterface.BUTTON_POSITIVE).setEnabled(some);
                    })
                .setNegativeButton(UiText.pick("取消", "Cancel"), null)
                .setPositiveButton(
                    UiText.pick("加入待办", "Add to tasks"),
                    (d, i) -> {
                      if (d != modal
                          || !modal.isShowing()
                          || tab != REPORT
                          || marks.size() != 0
                          || (owner != 0 && owner != account)) return;
                      for (int k = 0; k < items.size(); k++) {
                        if (!checked[k]) continue;
                        Chat c = items.get(k).chat;
                        boolean differentAccount = desk.current(c) && !canToggleTodo(c);
                        if (differentAccount
                            || !InboxReview.eligible(desk, account, c)
                            || !marks.toggle(c)) {
                          marks.clear();
                          changed();
                          toast(differentAccount ? SWITCH_FOR_TODO : UiText.pick("列表或权限已变化，请重新选择", "The list or permissions changed. Select again."));
                          return;
                        }
                      }
                      applySelection(true);
                    }));
    choices.getButton(DialogInterface.BUTTON_POSITIVE).setEnabled(false);
  }

  private void stats(int[] counts, String[] labels) {
    LinearLayout stats = bar(false);
    stats.setPadding(dp(10), 0, dp(10), 0);
    for (int i = 0; i < 3; i++) {
      LinearLayout item = bar(true);
      item.setGravity(Gravity.CENTER);
      item.setMinimumHeight(dp(80));
      item.setPadding(0, dp(6), 0, dp(6));
      TextView v = text(String.valueOf(counts[i]), 25, blue, true);
      v.setGravity(Gravity.CENTER);
      TextView l = text(labels[i], 13, sub, false);
      l.setGravity(Gravity.CENTER);
      int columnWidth = (windowWidth() - dp(20)) / labels.length - dp(4);
      fitLabel(v, columnWidth);
      fitLabel(l, columnWidth);
      v.setMinHeight(dp(34));
      l.setMinHeight(dp(24));
      item.addView(v, F, W);
      item.addView(l, F, W);
      stats.addView(item, new LayoutParams(0, W, 1));
    }
    above.addView(stats, F, W);
  }

  private void coverage(Coverage r, String info) {
    // Keep each count with its label when a compact screen needs a second line.
    boolean stack = windowWidth() < dp(285 * getResources().getConfiguration().fontScale);
    tip(
        UiText.pick("已纳入 ", "Included: ")
            + r.coveredChats()
            + UiText.suffix(r.coveredChats(), " 个聊天", " chat", " chats")
            + (stack ? "\n" : "    ·    ")
            + UiText.pick("已关闭 ", "Excluded: ")
            + r.excludedChats()
            + UiText.pick("  ·  未加载 ", "  ·  Not loaded: ")
            + r.missingChats()
            + "\n"
            + info);
    if (r.excludedChats() > 0) {
      TextView go = text(UiText.pick("选择参与简报的聊天", "Choose chats for the briefing"), 15, blue, true);
      go.setPadding(dp(18), 0, 0, 0);
      go.setOnClickListener(v -> navigate(LOCK, 0));
      go.setMinHeight(dp(50));
      go.setMaxLines(2);
      above.addView(go, F, W);
    }
  }

  private TextView action(String label, OnClickListener listener) {
    TextView item = text(label, 14, blue, true);
    item.setGravity(Gravity.CENTER);
    item.setMinHeight(dp(48));
    item.setOnClickListener(listener);
    fitLabel(item, dp(76));
    return item;
  }

  private void chooseMark(Chat c) {
    if (desk.current(c) && !canToggleTodo(c)) {
      toast(SWITCH_FOR_TODO);
      return;
    }
    if (!c.available || !marks.toggle(c)) {
      toast(UiText.pick("请选择同一账号中可用的聊天", "Choose available chats from the same account"));
      return;
    }
    if (marks.size() > 0 && search != null) {
      // Leave the filtered results in place. Restoring the toolbar restores the query.
      ((InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE))
          .hideSoftInputFromWindow(search.getWindowToken(), 0);
    }
    header();
    rows();
  }

  private void finishSelection() {
    marks.clear();
    header();
    rows();
  }

  private void applySelection(boolean mark) {
    for (Chat c : desk.chats()) {
      if (marks.selected(c) && !canToggleTodo(c)) {
        finishSelection();
        toast(UiText.pick("账号已切换，请重新选择", "Account changed. Select again."));
        return;
      }
    }
    if (marks.size() == 0) return;
    showChanges(mark ? UiText.pick("已添加", "Added") : UiText.pick("已完成", "Completed"), marks.apply(mark));
  }

  private void showChanges(String action, BatchMarks.Result result) {
    batchNotice =
        action
            + " "
            + result.changed
            + UiText.suffix(result.changed, " 项", " item", " items")
            + (result.skipped > 0 ? UiText.pick(" · 跳过 ", " · Skipped: ") + result.skipped : "")
            + (result.failed > 0 ? UiText.pick(" · 失败 ", " · Failed: ") + result.failed : "");
    if (search != null) header();
    changed();
    listTop();
    announceForAccessibility(batchNotice);
  }

  private void undoSelection() {
    if (!marks.canUndo()) {
      toast(UiText.pick("账号或待办已变化，请切换到原账号后重新核对", "Account or task changed. Switch back to the original account and check again."));
      return;
    }
    showChanges(UiText.pick("已撤销", "Undone"), marks.undo());
  }

  private void resultBar() {
    LinearLayout row = bar(false);
    row.setBackgroundColor(wash);
    TextView caption = text(batchNotice, 14, ink, false);
    caption.setPadding(dp(18), dp(10), 0, dp(10));
    caption.setMaxLines(4);
    row.addView(caption, new LayoutParams(0, W, 1));
    if (marks.canUndo())
      row.addView(action(UiText.pick("撤销", "Undo"), v -> undoSelection()), dp(72), W);
    row.addView(
        action(
            UiText.pick("关闭", "Close"),
            v -> {
              batchNotice = null;
              rows();
            }),
        dp(65),
        W);
    above.addView(row, F, W);
  }

  private void selectDay(int index) {
    if (!archiveDays.select(index)) return;
    marks.clear();
    header();
    rows();
    listTop();
  }

  private void archiveReport(LocalArchive archive) {
    Coverage r = desk.count(owner);
    int undated = archiveDays.undated();
    if (archiveDays.size() == 0) {
      coverage(
          r, undated > 0 ? undated + UiText.suffix(undated, " 条文字缺少有效日期，请在收件箱中查看。", " message has no valid date. Check your inbox.", " messages have no valid date. Check your inbox.") : UiText.pick("在权限页将希望统计的聊天设为只读。仅在本机、本次打开期间有效。", "Set chats to read only in Permissions to include them here. Access lasts only for this session on this device."));
      return;
    }
    final int index = archiveDays.currentIndex();
    DayBrief.Day day = archiveDays.get(index);
    LinearLayout line = bar(false);
    line.setPadding(dp(6), 0, dp(6), 0);
    Glyph prev = icon(BACK, blue, UiText.pick("上一天有记录的日期", "Previous day with messages"), v -> selectDay(index + 1));
    Glyph next = icon(FORWARD, blue, UiText.pick("下一天有记录的日期", "Next day with messages"), v -> selectDay(index - 1));
    prev.setEnabled(index + 1 < archiveDays.size());
    next.setEnabled(index > 0);
    if (!prev.isEnabled()) prev.setAlpha(.3f);
    if (!next.isEnabled()) next.setAlpha(.3f);
    line.addView(prev, dp(48), dp(48));
    TextView title = text(archiveDays.label(day), 18, ink, true);
    fitLabel(title, windowWidth() - dp(116));
    title.setGravity(Gravity.CENTER);
    title.setMinHeight(dp(50));
    title.setContentDescription(UiText.pick("选择简报日期", "Choose briefing date"));
    title.setOnClickListener(
        v -> {
          BaseAdapter picker = archiveDays.picker(this, index, ink, blue);
          AlertDialog pick =
              show(
                  dialog()
                      .setTitle(UiText.pick("选择日期", "Choose date"))
                      .setAdapter(picker, (d, i) -> selectDay(i))
                      .setNegativeButton(UiText.pick("取消", "Cancel"), null));
          pick.getListView().setSelection(index);
        });
    line.addView(title, new LayoutParams(0, W, 1));
    line.addView(next, dp(48), dp(48));
    above.addView(line, F, W);
    int marked = archiveDays.append(archive, day, query, visible, hits, citations);
    stats(new int[] {day.messages, day.sources, marked}, new String[] {UiText.pick("文字消息", "Text messages"), UiText.pick("当日聊天", "Chats that day"), UiText.pick("待办聊天", "Chats with tasks")});
    coverage(r, UiText.pick("按本机日期统计。待办在前，点聊天查看当日最后一条原文。", "Dates use local time. Tasks come first. Tap a chat for the last message that day.") + (undated > 0 ? UiText.pick("另有 ", "Also, ") + undated + UiText.suffix(undated, " 条缺少有效日期。", " message has no valid date.", " messages have no valid date.") : ""));
    if (!query.isEmpty() && visible.isEmpty()) tip(UiText.pick("当日聊天名称或摘要中没有匹配内容。", "No matching chats or summaries that day."));
  }

  private static boolean isToday(long time) {
    Calendar local = Calendar.getInstance();
    int day = local.get(Calendar.DAY_OF_YEAR), year = local.get(Calendar.YEAR);
    local.setTimeInMillis(time);
    return local.get(Calendar.DAY_OF_YEAR) == day && local.get(Calendar.YEAR) == year;
  }

  private final class Cell extends BoardChatList.Row {
    private final RowTarget target;
    private final TextView avatar, title, detail, stamp, badge, label, who;
    private final Glyph muted;
    private final int leadingWidth;

    Cell(Chat c) {
      super(list);
      target = new RowTarget(c);
      setGravity(Gravity.CENTER_VERTICAL);
      setOrientation(HORIZONTAL);
      boolean compact = windowWidth() <= dp(340);
      int inset = compact ? 10 : 14;
      boolean setting = sections.nativePage && (tab == LOCK || sections.review());
      int diameter = setting ? 42 : compact ? 46 : 52;
      int gutter = compact ? 10 : 12;
      leadingWidth = dp(inset + diameter + gutter);
      avatar = text("", 20, Color.WHITE, true);
      if (avatar.getTextSize() > dp(diameter * .55f)) {
        avatar.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, dp(diameter * .55f));
      }
      avatar.setGravity(Gravity.CENTER);
      place(this, avatar, dp(diameter), dp(diameter), inset);
      LinearLayout content = bar(true);
      LayoutParams params = new LayoutParams(0, W, 1);
      params.leftMargin = dp(gutter);
      addView(content, params);
      LinearLayout first = bar(false);
      first.setGravity(Gravity.CENTER_VERTICAL);
      first.setPadding(0, dp(10), dp(14), 0);
      content.addView(first, F, W);
      title = text("", 16, ink, true);
      title.setMinHeight(dp(24));
      first.addView(title, new LayoutParams(W, W));
      muted = new Glyph(ctx, MUTE, sub, 15);
      place(first, muted, dp(19), dp(22), 4);
      first.addView(new View(ctx), new LayoutParams(0, 0, 1));
      stamp = text("", 12, sub, false);
      place(first, stamp, W, W, 5);
      LinearLayout middle = bar(false);
      middle.setPadding(0, dp(2), dp(14), setting ? dp(10) : 0);
      detail = text("", 14, sub, false);
      detail.setMinHeight(dp(22));
      middle.addView(detail, new LayoutParams(0, W, 1));
      badge = text("", 12, Color.WHITE, true);
      int badgeSize = Math.max(dp(22), badge.getLineHeight() + dp(2));
      badge.setMinWidth(badgeSize);
      badge.setMinHeight(badgeSize);
      badge.setGravity(Gravity.CENTER);
      badge.setPadding(dp(6), 0, dp(6), 0);
      place(middle, badge, W, W, 10);
      content.addView(middle, F, W);
      LinearLayout footer = bar(false);
      footer.setPadding(0, dp(2), dp(12), dp(9));
      who = text("", 12, sub, false);
      who.setMinHeight(dp(18));
      footer.addView(who, W, W);
      label = text("", 12, blue, true);
      label.setMinHeight(dp(18));
      place(footer, label, W, W, 7);
      if (!setting) content.addView(footer, F, W);
      content.addView(rule(), F, 1);
    }

    @Override RowTarget target() { return target; }

    @Override
    void bind(Chat c) {
      int[] colors = GRADIENTS[(int) ((c.dialog ^ (c.owner * 31)) & 7)];
      GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors);
      d.setShape(GradientDrawable.OVAL);
      boolean chosen = marks.size() > 0 && marks.selected(c);
      setBackgroundColor(chosen ? wash : Color.TRANSPARENT);
      setSelected(chosen);
      if (chosen) d.setColor(blue);
      avatar.setBackground(d);
      String name = c.title.trim();
      avatar.setText(
          chosen
              ? "✓"
              : name.isEmpty()
                  ? "#"
                  : name.substring(0, name.offsetByCodePoints(0, 1)).toUpperCase(Locale.ROOT));
      title.setText(c.title);
      if (sections.nativePage && (tab == LOCK || sections.review())) {
        // 授权和审批行只显示聊天、账号和对应动作，不把消息摘要当作草稿内容。
        stamp.setVisibility(GONE);
        muted.setVisibility(GONE);
        detail.setText(c.account);
        int level = desk.level(c).ordinal();
        badge.setText(sections.review() ? UiText.pick("审核", "Review") : LEVELS[level]);
        badge.setTextColor(level == 0 ? sub : blue);
        badge.setBackground(rounded(level == 0 ? hint : wash, 24));
        return;
      }
      muted.setVisibility(c.muted ? VISIBLE : GONE);
      muted.setContentDescription(c.muted ? UiText.pick("已静音", "Muted") : null);
      DayBrief.Item item = citations.get(c.key());
      long rowTime = item == null ? c.time : item.time;
      stamp.setText(
          rowTime <= 0
              ? ""
              : (item != null || isToday(rowTime) ? clock : date).format(new Date(rowTime)));
      int available = windowWidth() - leadingWidth - dp(20);
      int timestamp = (int) Math.ceil(stamp.getPaint().measureText(stamp.getText().toString()));
      title.setMaxWidth(Math.max(dp(52), available - timestamp - (c.muted ? dp(23) : 0)));
      stamp.setTextColor(c.unread > 0 && !c.muted ? blue : sub);
      who.setText(item == null ? c.account : UiText.pick("当日 ", "That day: ") + item.messages + UiText.suffix(item.messages, " 条", " message", " messages"));
      Desk.Draft draft = desk.pending(c);
      String flag = draft != null ? UiText.pick("待审批", "Awaiting approval") : c.mentions > 0 ? UiText.pick("@ 提及我", "@ Mentions") : c.reply ? UiText.pick("回复了我", "Replies to me") : "";
      if (!sections.nativePage && Boolean.TRUE.equals(target.marked)) flag += flag.isEmpty() ? UiText.pick("待办", "Tasks") : UiText.pick("  ·  待办", "  ·  Task");
      if (!sections.nativePage && desk.savedForLater(c)) flag += flag.isEmpty() ? UiText.pick("稍后看", "Read later") : UiText.pick("  ·  稍后看", "  ·  Read later");
      // 截断是导入文件自身的事实，不受简报开关限制。真实账号的宿主不会进入此分支。
      if (host instanceof LocalArchive && ((LocalArchive) host).isPartial(c))
        flag += flag.isEmpty() ? UiText.pick("已截断", "Truncated") : UiText.pick("  ·  已截断", "  ·  Truncated");
      label.setText(flag);
      int flagWidth = (int) Math.ceil(label.getPaint().measureText(flag));
      who.setMaxWidth(Math.max(dp(40), Math.min(dp(140), available - flagWidth)));
      String preview = hits.get(c.key());
      if (preview == null) preview = tab == TODO && draft != null ? UiText.pick("待审核草稿，点击查看", "Tap to review draft") : c.preview;
      if (host.hideListPreviews()) detail.setText(UiText.pick("已隐藏预览", "Preview hidden"));
      else if (!preview.isEmpty()) detail.setText(preview.replace('\n', ' '));
      else detail.setText(emptyReason(c));
      int n = c.unread;
      boolean access = tab == LOCK;
      badge.setVisibility(access || n > 0 ? VISIBLE : GONE);
      int mode = desk.level(c).ordinal();
      badge.setText(access ? LEVELS[mode] : n > 999 ? "999+" : Integer.toString(n));
      badge.setContentDescription(access ? LEVELS[mode] : n + UiText.pick(" 条未读", " unread"));
      badge.setBackground(
          rounded(access ? (mode == 0 ? hint : wash) : c.muted ? neutral : blue, 24));
      int badgeText = c.muted ? (dark ? Color.WHITE : 0xff455969) : (dark ? bg : Color.WHITE);
      badge.setTextColor(access ? (mode == 0 ? sub : blue) : badgeText);
    }
  }

  long accountFilter() { return owner; }

  boolean hasActiveDialog() { return modal != null && modal.isShowing(); }

  boolean activeDialog(DialogInterface candidate) {
    return modal != null && modal == candidate && modal.isShowing();
  }

  AlertDialog.Builder dialog() {
    return new AlertDialog.Builder(
        ctx,
        dark
            ? android.R.style.Theme_Material_Dialog_Alert
            : android.R.style.Theme_Material_Light_Dialog_Alert);
  }

  private void dismissModal() {
    AlertDialog old = modal;
    modal = null;
    if (old != null) old.dismiss();
  }

  // 点击回调在主线程执行。先同步关闭当前窗口，旧按钮不能关闭后来打开的弹窗。
  boolean dismissActiveDialog(DialogInterface candidate) {
    if (!activeDialog(candidate)) return false;
    dismissModal();
    return true;
  }

  AlertDialog showDraftDialog(AlertDialog.Builder builder) {
    return show(builder);
  }

  private AlertDialog show(AlertDialog.Builder builder) {
    AlertDialog a = builder.create();
    a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    dismissModal();
    modal = a;
    a.setOnDismissListener(
        d -> {
          if (modal == d) modal = null;
        });
    DialogStyle.show(a, dark);
    return a;
  }

  private TextView dialogHint(String message) {
    TextView help = text(message, 14, sub, false);
    help.setMaxLines(Integer.MAX_VALUE);
    help.setPadding(dp(24), dp(8), dp(24), dp(16));
    return help;
  }

  private void chooseAccount() {
    ArrayList<Long> ids = new ArrayList<>(accounts.keySet());
    ids.add(0, 0L);
    ArrayList<String> labels = new ArrayList<>();
    Map<Long, Chat> first = new HashMap<>();
    for (Chat c : desk.chats()) if (!first.containsKey(c.owner)) first.put(c.owner, c);
    for (Map.Entry<Long, String> account : accounts.entrySet()) {
      String status = host.accountState(first.get(account.getKey()));
      labels.add(account.getValue() + (status.isEmpty() ? "" : " · " + status));
    }
    labels.add(0, UiText.pick("全部账号", "All accounts"));
    AlertDialog.Builder picker = dialog();
    if (sections.nativePage)
      picker.setView(dialogHint(UiText.pick("仅列出已加载普通聊天的可见账号", "Only visible accounts with loaded regular chats are listed.")));
    show(
        picker.setTitle(sections.current() == NativeMenu.Target.ACCOUNTS
                ? NativeMenu.Target.ACCOUNTS.displayLabel() : UiText.pick("筛选账号", "Filter by account"))
            .setSingleChoiceItems(
                labels.toArray(new String[0]),
                ids.indexOf(owner),
                (d, i) -> {
                  if (i < 0 || i >= ids.size() || (ids.get(i) != 0 && !accounts.containsKey(ids.get(i)))) {
                    d.dismiss();
                    return;
                  }
                  if (owner != ids.get(i)) {
                    // An explicit scope change never carries a query into the new account.
                    host.accountFilterChanged();
                    discardSearch();
                    marks = new BatchMarks(desk, host::currentAccount);
                    batchNotice = null;
                  }
                  owner = ids.get(i);
                  d.dismiss();
                  changed();
                  listTop();
                }));
  }

  private void menu() {
    if (sections.nativePage) {
      String refresh = UiText.pick("刷新", "Refresh");
      String[] actions = sections.review() && host.canDraft()
          ? new String[]{refresh, UiText.pick("清空待审批草稿", "Clear pending drafts")}
          : new String[]{refresh};
      show(dialog().setTitle(sections.title()).setItems(actions, (dialog, index) -> {
        if (!activeDialog(dialog)) return;
        if (index == 0) host.refresh();
        else if (sections.review() && host.canDraft()) drafts.clear(owner);
      }));
      return;
    }
    ArrayList<String> opts = new ArrayList<>();
    opts.add(host.source());
    opts.add(UiText.pick("使用说明", "How to use"));
    final int clear = host.canDraft() ? opts.size() : -1;
    if (clear >= 0) opts.add(UiText.pick("清空待审批草稿", "Clear pending drafts"));
    final int extra = host.extraLabel() == null ? -1 : opts.size();
    if (extra >= 0) opts.add(host.extraLabel());
    final int console = host.hasConsole() ? opts.size() : -1;
    if (console >= 0) opts.add(UiText.pick("助手控制台", "Assistant console"));
    show(
        dialog()
            .setTitle("illugram")
            .setItems(
                opts.toArray(new String[0]),
                (d, i) -> {
                  if (i == 0) host.refresh();
                  if (i == 1)
                    show(
                        dialog()
                            .setTitle(UiText.pick("使用说明", "How to use"))
                            .setMessage(
                                !host.canDraft()
                                    ? host instanceof LocalArchive
                                        ? UiText.pick("长按聊天可以多选整理待办，或设置只读权限。简报按本地日期汇总授权聊天，点一行跳到当天最后一条消息。关闭文件后清空导入数据和授权。", "Hold a chat to manage tasks in bulk or grant read access. Briefings group authorized chats by local date. Tap a row for the last message that day. Closing the file clears imported data and permissions.")
                                        : UiText.pick("主列表中仅展示部分普通文字会话。长按聊天可整理待办或将它纳入简报。打开聊天会同步已读状态。本版不能发送消息。", "The main list shows some regular text chats. Hold a chat to manage tasks or include it in briefings. Opening a chat syncs read status. This version can’t send messages.")
                                    : UiText.pick("长按聊天可多选整理待办、调整权限或起草回复。提及和回复优先，同类按时间排序。\n\n", "Hold a chat to manage tasks, change permissions or draft a reply. Mentions and replies come first, then chats are sorted by time.\n\n")
                                          + UiText.pick("简报只统计授权聊天。待办和稍后看只在本地整理，打开原聊天仍按正常规则标记已读。草稿需审批后手动填入，不会自动发送。\n\n", "Briefings include only authorized chats. Tasks and Read later stay local. Opening the original chat marks messages as read as usual. Insert approved drafts manually. Nothing is sent automatically.\n\n")
                                          + UiText.pick("Telegram 的“隐藏已读时间”按最后上线隐私范围限制私聊具体时间的查询，不隐藏已读双勾，也不影响群聊。此处不会修改账号设置。", "Telegram’s Hide Read Time limits who can see the exact read time in private chats based on Last Seen privacy. It doesn’t hide double checks or affect groups. Your settings won’t change here."))
                            .setPositiveButton(UiText.pick("知道了", "OK"), null));
                  if (i >= 0 && i == clear && host.canDraft()) drafts.clear(owner);
                  if (i >= 0 && i == extra) host.extra();
                  if (i >= 0 && i == console && host.hasConsole()) host.console(owner);
                }));
  }

  private void openLater(Chat c) {
    if (!desk.savedForLater(c) || !host.currentAccount(c) || !host.openOriginal(c)) {
      desk.changeLater(c, false, desk.accessRevision());
      changed();
      toast(UiText.pick("原消息不可用，已取消本次定位", "Original message unavailable. Navigation canceled."));
    }
  }

  boolean canToggleTodo(Chat c) {
    return desk.inActiveAccount(c) && host.currentAccount(c);
  }

  /** 只说明状态和下一步，不改权限，也不带聊天内容。 */
  private String emptyReason(Chat c) {
    if (!c.available) return UiText.pick("暂未加载", "Not loaded yet");
    if (c.restricted) return UiText.pick("此聊天不允许预览或起草，请打开原聊天", "Open the chat to view or reply. Previews and drafts are unavailable here.");
    if (!c.detailsPending) return UiText.pick("打开查看消息", "Open to view messages");
    if (desk.level(c) == Guard.Level.OFF)
      return canToggleTodo(c) ? UiText.pick("未授权，长按选「聊天权限」开启", "Hold and choose “Chat permissions” to grant access") : UiText.pick("未授权，请先切换到此账号", "Switch to this account to grant access");
    return canLoadDetails(c) ? UiText.pick("资料未加载，长按可加载或打开原聊天", "Profile not loaded. Hold to load it or open the chat.") : UiText.pick("资料未加载，请先切换到此账号", "Switch to this account to load the profile");
  }

  private boolean canLoadDetails(Chat c) {
    return c.detailsPending && c.available && c.dialog > 0 && host.nativeEditor()
        && canToggleTodo(c) && desk.enabled(c);
  }

  private void actions(Chat c) {
    RowTarget target = new RowTarget(c);
    if (target.marked == null) return;
    Desk.Draft original = desk.pending(c);
    boolean pending = original != null;
    ArrayList<String> opts = new ArrayList<>();
    opts.add(canToggleTodo(c) ? (target.marked ? UiText.pick("完成待办", "Complete task") : UiText.pick("添加待办", "Add task")) : UiText.pick("切换到此账号后可整理待办", "Switch to this account to manage tasks"));
    opts.add(UiText.pick("聊天权限", "Chat permissions"));
    int detailsIndex = canLoadDetails(c) ? opts.size() : -1;
    if (detailsIndex >= 0) opts.add(UiText.pick("加载此人资料", "Load profile"));
    if (host.canDraft() && desk.writable(c) && (pending || detailsIndex < 0)) {
      if (!host.currentAccount(c)) opts.add(UiText.pick("切换到此账号后可起草", "Switch to this account to draft a reply"));
      else if (pending || host.acceptsDraft(c)) opts.add(pending ? UiText.pick("审核草稿", "Review draft") : UiText.pick("起草回复", "Draft reply"));
      else opts.add(UiText.pick("请在原聊天或话题中回复", "Reply in the original chat or topic"));
    }
    long revision = desk.accessRevision();
    boolean saved = desk.savedForLater(c);
    boolean allowLater = host.nativeEditor() && host.currentAccount(c) && desk.canSaveForLater(c);
    int laterIndex = allowLater ? opts.size() : -1;
    if (allowLater) opts.add(saved ? UiText.pick("移出稍后看", "Remove from Read later")
        : UiText.pick("末条消息稍后看（仅本次）", "Read latest later (this visit only)"));
    int jumpIndex = saved && allowLater ? opts.size() : -1;
    if (jumpIndex >= 0) opts.add(UiText.pick("定位原文", "Go to original"));
    int storageIndex = desk.storageError() && host.nativeEditor() && canToggleTodo(c)
        ? opts.size() : -1;
    if (storageIndex >= 0) opts.add(UiText.pick("检查草稿存储", "Check draft storage"));
    int multiIndex = opts.size();
    if (c.available && canToggleTodo(c)) opts.add(UiText.pick("多选整理待办", "Select multiple chats for tasks"));
    showChatActions(c, target, original, opts, multiIndex, laterIndex, jumpIndex,
                (d, i) -> {
                  if (d != modal || !modal.isShowing() || !target.matches(c)
                      || desk.pending(c) != original) {
                    staleRow();
                    return;
                  }
                  if (i >= 0 && i == detailsIndex) {
                    if (!canLoadDetails(c) || modal.getWindow() == null
                        || !modal.getWindow().getDecorView().hasWindowFocus()) {
                      staleRow();
                      return;
                    }
                    host.loadDetails(c);
                  } else if (i >= 0 && i == storageIndex) {
                    boolean focused = modal.getWindow() != null
                        && modal.getWindow().getDecorView().hasWindowFocus();
                    if (!dismissActiveDialog(d)) return;
                    if (!focused || !composer.offerRecovery(c, null)) {
                      toast(UiText.pick("暂时无法读取草稿存储，旧文件未改动。请解锁设备并检查存储空间，稍后重试。", "Can’t read drafts. Older files are unchanged. Unlock your device, check storage and try again."));
                    }
                  } else if (i >= 0 && (i == laterIndex || i == jumpIndex)) {
                    if (!host.currentAccount(c) || revision != desk.accessRevision()
                        || !desk.canSaveForLater(c) || desk.savedForLater(c) != saved) {
                      toast(UiText.pick("账号、消息或权限已变化，请重新选择", "Account, message or permissions changed. Select again."));
                      return;
                    }
                    if (i == jumpIndex) {
                      if (dismissActiveDialog(d)) openLater(c);
                    } else if (desk.changeLater(c, !saved, revision)) {
                      changed();
                      toast(saved ? UiText.pick("已移出稍后看", "Removed from Read later")
                          : sections.nativePage
                              ? UiText.pick("仅本次可用。在当前页长按聊天定位原文，离开或原文变化后清空。", "For this visit only. Hold the chat to find the message. Cleared when you leave or the message changes.")
                              : UiText.pick("稍后看仅本次可用，离开页面或原文变化后清空。", "Read later is temporary. Cleared when you leave or the message changes."));
                    }
                  } else if (i == 0) {
                    if (!canToggleTodo(c)) {
                      toast(SWITCH_FOR_TODO);
                      return;
                    }
                    try {
                      desk.toggle(c);
                    } catch (TaskStore.ReadFailure unavailable) {
                      tasks.showRetry();
                      return;
                    } catch (IllegalStateException failure) {
                      toast(UiText.pick("待办未保存，请检查可用空间后重试", "Task not saved. Check storage and try again."));
                      return;
                    }
                    changed();
                  } else if (i == multiIndex) chooseMark(c);
                  else if (i == 1) permissions(c);
                  else if (!host.currentAccount(c)) toast(UiText.pick("请先在客户端切换到目标账号", "Switch to the target account first"));
                  else if (pending) drafts.review(original);
                  else if (!host.acceptsDraft(c)) toast(UiText.pick("请进入聊天检查话题及发言权限", "Open the chat to check the topic and posting permissions"));
                  else composer.compose(c);
                });
  }

  // 只改变原生工作台的排列。两个菜单都用原操作编号，点击后仍复核账号、消息和权限。
  private void showChatActions(Chat chat, RowTarget target, Desk.Draft draft, List<String> options,
      int multi, int later, int jump, DialogInterface.OnClickListener perform) {
    if (!sections.nativePage || multi >= options.size()) {
      show(dialog().setTitle(chat.title).setItems(options.toArray(new String[0]), perform));
      return;
    }
    List<Integer> tasks = new ArrayList<>(Arrays.asList(0, multi));
    if (later >= 0) tasks.add(later);
    if (jump >= 0) tasks.add(jump);
    String group = later >= 0 ? UiText.pick("待办与稍后看", "Tasks and read later")
        : UiText.pick("整理待办", "Manage tasks");
    List<Integer> direct = new ArrayList<>();
    List<String> labels = new ArrayList<>();
    labels.add(group);
    for (int i = 2; i < options.size(); i++) {
      if (!tasks.contains(i)) direct.add(i);
    }
    direct.add(1); // 聊天权限
    for (int index : direct) labels.add(options.get(index));
    show(dialog().setTitle(chat.title).setItems(labels.toArray(new String[0]), (parent, position) -> {
      if (!activeDialog(parent)) return;
      if (position > 0) {
        perform.onClick(parent, direct.get(position - 1));
        return;
      }
      if (!dismissActiveDialog(parent)) return;
      if (!isAttachedToWindow() || !target.matches(chat) || desk.pending(chat) != draft) {
        staleRow();
        return;
      }
      String[] actions = new String[tasks.size()];
      for (int i = 0; i < tasks.size(); ++i) actions[i] = options.get(tasks.get(i));
      AlertDialog.Builder submenu = dialog().setTitle(group);
      if (host.nativeEditor())
        submenu.setView(dialogHint(UiText.pick("稍后看仅限本账号已授权且能定位的末条消息", "Read later needs access to this account’s chat and a last message you can jump to.")));
      show(submenu.setItems(actions, (child, i) -> perform.onClick(child, tasks.get(i))));
    }));
  }

  private void permissions(Chat c) {
    if (!host.currentAccount(c)) {
      toast(UiText.pick("请先在客户端切换到此账号，再调整权限", "Switch to this account before changing permissions"));
      return;
    }
    RowTarget target = new RowTarget(c);
    if (target.marked == null) return;
    String off = sections.nativePage ? UiText.pick("关闭", "Off") : UiText.pick("关闭 · 不纳入简报", "Off · Exclude from briefing");
    String read = sections.nativePage ? UiText.pick("只读", "Read only") : UiText.pick("只读 · 纳入简报", "Read only · Include in briefing");
    String[] choices = host.canDraft()
        ? new String[] {off, read, UiText.pick("需审批 · 允许起草回复", "Approval required · Allow draft replies")}
        : new String[] {off, read};
    AlertDialog.Builder access = dialog();
    if (sections.nativePage)
      access.setView(dialogHint(UiText.pick("只读可用于本机简报，不能起草回复", "Read-only chats can be included in local briefings, but you can’t draft replies.")));
    show(
        access.setTitle(c.account + " / " + c.title)
            .setSingleChoiceItems(
                choices,
                desk.level(c).ordinal(),
                (d, i) -> {
                  if (d != modal || !modal.isShowing() || !target.matches(c)) {
                    d.dismiss();
                    staleRow();
                    return;
                  }
                  d.dismiss();
                  if (desk.level(c).ordinal() == i) return;
                  Runnable apply =
                      () -> {
                        if (!target.matches(c) || !host.currentAccount(c)) {
                          staleRow();
                          return;
                        }
                        desk.level(c, Guard.Level.values()[i]);
                        host.accessChanged(c);
                        changed();
                      };
                  if (desk.level(c) == Guard.Level.REVIEW && i != 2)
                    show(
                        dialog()
                            .setTitle(UiText.pick("收回权限并清除该聊天的待审批草稿？", "Revoke access and clear pending drafts for this chat?"))
                            .setNegativeButton(UiText.pick("取消", "Cancel"), null)
                            .setPositiveButton(UiText.pick("确认", "Confirm"), (dd, x) -> {
                              if (dd == modal && modal.isShowing()) apply.run();
                            }));
                  else apply.run();
                }));
  }

  public static void privateInput(EditText edit) {
    edit.setSaveEnabled(false);
    edit.setImeOptions(edit.getImeOptions() | 0x01000000);
    if (android.os.Build.VERSION.SDK_INT >= 26)
      edit.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
    if (android.os.Build.VERSION.SDK_INT >= 29)
      edit.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
  }
}
