
  @Test public void entryMarkedFilter() throws Exception {
    LocalArchive archive=useArchive("sample.json");
    try {
      Chat second=desk.chats().get(1);desk.toggle(second);board.changed();settle();tap("已标记");
      rows(second);
      assertNotNull("missing-mark-help",find(board,TextView.class,"这里只显示标为待办的聊天，不含稍后看"));
      tap("全部");assertNull(find(board,TextView.class,"这里只显示标为待办的聊天，不含稍后看"));
    } finally { archive.dismiss(); }
  }
