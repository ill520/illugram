// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;
import android.widget.Spinner;
import android.widget.TextView;

/** Host-side chooser. Authorization never follows a change of page, account or process. */
final class PluginPanel {
  private PluginPanel() {}
  static void show(PanelKit ui) {
    ui.page("插件权限");
    ui.text(LocalTool.NAME + "  ·  内置 v" + LocalTool.VERSION + "\n" + LocalTool.ID);
    ui.text("仅可统计所选示例的字符数。隔离进程只收到操作码、版本和示例编号。"
        + "无聊天、账号、文件、网络或密钥权限。暂不加载外部插件。");
    String[] choices = new String[LocalTool.EXAMPLES+1];
    choices[0] = "请选择示例";
    for (int i=1; i<choices.length; i++) choices[i] = LocalTool.example(i);
    Spinner picker = ui.choose("内置示例",choices);
    ui.button("查看本次权限", () -> {
      int id = picker.getSelectedItemPosition();
      if (!LocalTool.permitted(LocalTool.COUNT,LocalTool.VERSION,id)) {
        ui.toast("请先选择示例");
        return;
      }
      review(ui,id);
    });
  }
  private static void review(PanelKit ui,int id) {
    ui.page("核对插件请求");
    ui.text(ui.account + "  ·  " + LocalTool.NAME + " v" + LocalTool.VERSION +
        "\n示例 " + id + "  ·  " + LocalTool.example(id) +
        "\n\n本次仅允许对这条内置示例计数一次。返回一个数字，不保存内容。离开页面即失效。");
    ui.button("仅允许并运行一次", () -> {
      ui.page("隔离运行");
      TextView result = ui.text("等待独立进程，最多 15 秒。");
      Call call = new Call(ui.activity, id, result);
      ui.releaseOnExit(call::stop);
      ui.button("返回插件清单", () -> show(ui));
      call.start();
    });
    ui.button("撤销请求", () -> show(ui));
  }
  static boolean eligible(ServiceInfo info) {
    return info != null && !info.exported && info.enabled
        && (info.flags & ServiceInfo.FLAG_ISOLATED_PROCESS) != 0
        && SampleToolService.class.getName().equals(info.name)
        && "org.fluxgram.preview".equals(info.packageName);
  }

  /** A fresh reply channel per invocation. Only an integer result can reach a view. */
  private static final class Call implements ServiceConnection {
    private final Context app;
    private final TextView status;
    private final LocalTool.Permit permit;
    private boolean finished, bound;
    private final Runnable timeout = this::failed;
    private final Handler handler = new Handler(Looper.getMainLooper()) {
      @Override public void handleMessage(Message message) {
        if (finished) return;
        if (message.peekData() != null || message.obj != null || message.replyTo != null ||
            !permit.accept(SystemClock.elapsedRealtime(),message.what,message.arg1,message.arg2,
                message.sendingUid >= 0 && message.sendingUid != android.os.Process.myUid())) {
          failed();
          return;
        }
        status.setText("隔离运行完成  ·  " + message.arg2 + " 个 Unicode 码点\n本次授权已失效。");
        stop();
      }
    };
    Call(Context context,int id,TextView status) {
      app = context.getApplicationContext();
      this.status = status;
      permit = new LocalTool.Permit(id,SystemClock.elapsedRealtime());
    }
    void start() {
      Intent intent = new Intent(app, SampleToolService.class);
      try {
        if (!eligible(app.getPackageManager().getServiceInfo(intent.getComponent(),0))) {
          failed();
          return;
        }
        handler.postDelayed(timeout,15000L);
        // Even failed bindings can allocate a dispatcher in the framework.
        bound = true;
        if (!app.bindService(intent,this,Context.BIND_AUTO_CREATE)) failed();
      } catch (android.content.pm.PackageManager.NameNotFoundException | RuntimeException e) {
        failed();
      }
    }
    private void release() {
      try { app.unbindService(this); } catch (RuntimeException ignored) {}
    }
    void stop() {
      if (finished) return;
      finished = true;
      permit.close();
      handler.removeCallbacksAndMessages(null);
      if (bound) release();
      bound = false;
    }
    void failed() {
      if (!finished) status.setText("隔离服务不可用或回复无效，操作已停止。不会在主进程重试。");
      stop();
    }
    @Override public void onServiceConnected(ComponentName name, IBinder binder) {
      if (finished) return;
      int sample = permit.dispatch(SystemClock.elapsedRealtime());
      if (sample == 0 || binder == null || !new ComponentName(app,SampleToolService.class).equals(name)) {
        failed(); return;
      }
      Message request = Message.obtain(null,LocalTool.COUNT,LocalTool.VERSION,sample);
      request.replyTo = new Messenger(handler);
      try { new Messenger(binder).send(request); }
      catch (RemoteException | RuntimeException e) { failed(); }
    }
    @Override public void onServiceDisconnected(ComponentName name) { failed(); }
    @Override public void onBindingDied(ComponentName name) { failed(); }
    @Override public void onNullBinding(ComponentName name) { failed(); }
  }
}
