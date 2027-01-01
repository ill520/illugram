
  @Test public void entryDraftHelp() {
    mount(true); board.openSection(Target.REVIEW); settle();
    String hint = "在本机快搜长按本账号聊天，设为需审批后起草并提交审核";
    assertNull(find(board, hint));
    desk.discard(desk.pending(draft)); board.changed(); settle();
    assertNotNull(find(board, "暂时没有待审批草稿"));
    assertNotNull("missing-draft-help",find(board, hint));
    assertNull(find(board, ordinary.title));
  }
  @Test public void entryAccountInfo() {
    mount(false); board.openSection(Target.ACCOUNTS); settle();
    AlertDialog popup=ShadowAlertDialog.getLatestAlertDialog();
    assertTrue(popup.isShowing());
    assertNotNull("missing-account-help",find(popup.getWindow().getDecorView(),"仅列出已加载普通聊天的可见账号"));
    assertTrue(choose(popup,"全部账号"));
  }
  @Test public void entryAccountEmpty() {
    mount(false); desk.replace(Collections.emptyList(),draft.owner);
    board.changed(); board.restoreSection(Target.ACCOUNTS); settle();
    assertNotNull("missing-account-empty",find(board,"没有可显示的普通聊天，请先打开聊天列表"));
  }
  @Test public void entryArchiveInfo() {
    mount(false); board.restoreSection(Target.ARCHIVE); settle();
    assertEquals(0,requests);
    assertNotNull("missing-archive-help",find(board, "最大64 MiB，最多保留300个聊天、共1万条记录"));
    assertTrue(find(board,"打开导出的聊天").performClick());
    assertEquals(1,requests);
  }
  @Test public void entryReadOnly() {
    mount(true); board.openSection(Target.PERMISSIONS); settle();
    assertTrue(choose(holdOrdinary(),"聊天权限"));
    AlertDialog popup=ShadowAlertDialog.getLatestAlertDialog();
    assertNotNull("missing-access-help",find(popup.getWindow().getDecorView(),"只读可用于本机简报，不能起草回复"));
    assertTrue(choose(popup,"只读"));
  }
  @Test public void entryLater() {
    mount(false); board.openSection(Target.PERMISSIONS); settle();
    AlertDialog popup=openTaskActions();
    assertNotNull("missing-later-help",find(popup.getWindow().getDecorView(),"稍后看仅限本账号已授权且能定位的末条消息"));
    assertTrue(choose(popup,"末条消息稍后看（仅本次）"));
    assertTrue(desk.savedForLater(ordinary));
  }
