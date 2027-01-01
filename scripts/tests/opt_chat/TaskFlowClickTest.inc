
  @Test public void entryToday() {
    showToday(); menu("报价","稍后","不用管");
    assertNotNull("missing-today-help",find(dialog().getWindow().getDecorView(),"稍后隐藏一小时，不用管只忽略这一条"));
    select(0);assertEquals(1,writes);
  }
  @Test public void entryMutedApp() { reminder(false,3,"系统通知已关闭，收不到待办提醒"); }
  @Test public void entryMutedChannel() { reminder(true,0,"待办提醒通知已关闭，收不到提醒"); }
  @Test public void entryAllowed() { reminder(true,3,null); }
  @Test public void entryFirstChannel() { reminder(true,-1,null); }
  @Test public void entryMissingService() { missingNotificationService(false); }
  @Test public void entryServiceDenied() { missingNotificationService(true); }
  private void missingNotificationService(final boolean denied) {
    showTasks();
    tasks = new TaskListView(new android.content.ContextWrapper(activity) {
      @Override public Object getSystemService(String name) {
        if (NOTIFICATION_SERVICE.equals(name)) {
          if(denied)throw new SecurityException("synthetic service denial");
          return null;
        }
        return super.getSystemService(name);
      }
    },false,this);
    activity.setContentView(tasks);reloadTasks();menu("交图","设置期限","删除待办");select(0);
    Calendar day=Calendar.getInstance();day.add(Calendar.DAY_OF_MONTH,2);
    saveTime(date(day),15,5);
    day.set(Calendar.HOUR_OF_DAY,15);day.set(Calendar.MINUTE,5);day.set(Calendar.SECOND,0);day.set(Calendar.MILLISECOND,0);
    checkTask(1,day.getTimeInMillis(),false,"以后");
    assertEquals("暂时无法检查通知，请在系统设置中确认待办提醒",ShadowToast.getTextOfLatestToast());
  }
  @Test public void entryPastOrRemoved() {
    showTasks();
    menu("交图","设置期限","删除待办");select(0);
    android.app.NotificationManager manager=activity.getSystemService(android.app.NotificationManager.class);
    org.robolectric.Shadows.shadowOf(manager).setNotificationsEnabled(false);
    saveTime(date(Calendar.getInstance()),0,0);
    assertEquals("请选择以后的有效时间",ShadowToast.getTextOfLatestToast());
    assertEquals(0,writes);
    Calendar day=Calendar.getInstance();day.add(Calendar.DAY_OF_MONTH,2);
    saveTime(date(day),15,5);
    reloadTasks();
    int warnings=ShadowToast.shownToastCount();
    menu("交图","改期","取消期限","删除待办");select(1);
    checkTask(2,0,false,"没有期限");
    assertEquals(warnings,ShadowToast.shownToastCount());
  }

  private void reminder(boolean app,int level,String expected) {
    android.app.NotificationManager manager=activity.getSystemService(android.app.NotificationManager.class);
    org.robolectric.Shadows.shadowOf(manager).setNotificationsEnabled(app);
    if(level>=0)manager.createNotificationChannel(new android.app.NotificationChannel("illgram.tasks","Tasks",level));
    assertEquals(app,manager.areNotificationsEnabled());
    if(level>=0)assertEquals(level,manager.getNotificationChannel("illgram.tasks").getImportance());
    showTasks();menu("交图","设置期限","删除待办");select(0);
    Calendar day=Calendar.getInstance();day.add(Calendar.DAY_OF_MONTH,2);
    saveTime(date(day),15,5);
    day.set(Calendar.HOUR_OF_DAY,15);day.set(Calendar.MINUTE,5);day.set(Calendar.SECOND,0);day.set(Calendar.MILLISECOND,0);
    checkTask(1,day.getTimeInMillis(),false,"以后");
    assertEquals("notification-warning",expected,ShadowToast.getTextOfLatestToast());
    if(level<0)assertNull(manager.getNotificationChannel("illgram.tasks"));
  }
