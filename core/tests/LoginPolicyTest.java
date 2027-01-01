import java.util.Properties;
import java.util.Random;
import org.fluxgram.core.DevicePolicy;
import org.fluxgram.core.LoginPolicy;
import org.fluxgram.core.LoginPolicy.*;

public final class LoginPolicyTest {
  private static int cases;
  private static void check(boolean ok, String reason) {
    if (!ok) throw new AssertionError(reason);
    cases++;
  }

  private static void slots() {
    check(LoginPolicy.nextSlot(false, i -> i == 0, i -> i == 1) == 2, "跳过已用和登录中");
    check(LoginPolicy.nextSlot(true, i -> i == 7, i -> i == 6) == 5, "仅前八位倒序");
    check(LoginPolicy.nextSlot(true, i -> i < 200 || i == 201, i -> false) == 200, "复用空位");
    check(LoginPolicy.nextSlot(false, i -> i < 5000, i -> i == 5000) == 5001, "按需增加");
  }

  private static void environment() {
    Environment a = LoginPolicy.start();
    check(!a.enabled && !a.random && a.choice == Choice.FOLLOW, "每次默认收起");
    check(a.route(false, false, false, false) == Route.DIRECT, "无全局代理");
    check(a.route(false, true, true, false) == Route.GLOBAL, "跟随全局");
    check(a.route(false, true, false, false) == Route.WAIT, "全局失效不得直连");
    Environment b = LoginPolicy.environment(true, Choice.PINNED, true);
    check(b.random && b.route(false, true, true, false) == Route.WAIT, "指定失效不得回落");
    check(b.route(false, false, false, true) == Route.PINNED, "独立指定");
    check(b.route(true, true, false, true) == Route.TOR, "优先交给 Tor");
    Environment c = LoginPolicy.environment(false, b.choice, b.random);
    check(c.choice == Choice.FOLLOW && !c.random && !LoginPolicy.start().random, "收起或重新添加重置");
    check(LoginPolicy.environment(true, Choice.DIRECT, false).route(false, true, true, true)
        == Route.DIRECT, "明确直连");
    check(LoginPolicy.environment(true, Choice.FOLLOW, true).random, "仅随机");
  }

  private static void codes() {
    Steps s = LoginPolicy.steps(Method.APP, Method.SMS, 12, false, false);
    check(s.scan && s.changeNumber && s.otherDevice && s.waitSeconds == 12
        && s.next == Method.SMS && !s.canResend, "等待并说明下一方式");
    s = LoginPolicy.steps(Method.SMS, Method.CALL, 0, false, false);
    check(!s.otherDevice && s.next == Method.CALL && s.canResend && !s.canResendEmail, "只允许手动重发");
    s = LoginPolicy.steps(Method.SMS, null, -1, false, false);
    check(s.next == Method.NONE && !s.canResend && s.waitSeconds == 0, "不猜下一方式");
    s = LoginPolicy.steps(Method.APP, Method.SMS, 0, true, false);
    check(!s.canResend, "未解除限流");
    s = LoginPolicy.steps(null, null, 42, true, false);
    check(s.waitSeconds == 42 && !s.canResend, "无下一方式也显示限流");
    s = LoginPolicy.steps(Method.APP, Method.SMS, 0, false, true);
    check(s.emailRequired && !s.otherDevice && s.next == Method.NONE && !s.canResend && !s.canResendEmail
        && s.scan && s.changeNumber, "仅要求设置邮箱时隐藏下一方式");
    check(LoginPolicy.steps(Method.EMAIL, null, 0, false, false).emailRequired, "邮箱验证码");
  }

  private static void emailCodes() {
    Steps s = LoginPolicy.steps(Method.EMAIL, Method.SMS, 12, false, true);
    check(s.emailRequired && !s.otherDevice && s.next == Method.SMS && s.waitSeconds == 12
        && !s.canResend && !s.canResendEmail, "邮箱验证码页保留下一方式和倒计时");
    s = LoginPolicy.steps(Method.EMAIL, Method.SMS, 0, false, true);
    check(s.next == Method.SMS && s.canResend && s.canResendEmail, "邮箱倒计时结束后可按服务器指定方式重发");
    s = LoginPolicy.steps(Method.EMAIL, Method.SMS, -1, false, false);
    check(s.waitSeconds == 0 && s.next == Method.SMS && s.canResend && s.canResendEmail,
        "邮箱等待秒数为负时两种重发判断都按零秒处理");
    s = LoginPolicy.steps(Method.EMAIL, null, 7, false, false);
    check(s.next == Method.NONE && s.waitSeconds == 7 && !s.canResend && !s.canResendEmail,
        "没有下一方式也保留邮箱倒计时");
    s = LoginPolicy.steps(Method.EMAIL, null, 0, false, false);
    check(s.next == Method.NONE && !s.canResend && s.canResendEmail, "没有下一方式也可手动重发邮箱验证码");
    s = LoginPolicy.steps(Method.EMAIL, Method.CALL, 0, true, false);
    check(s.next == Method.CALL && !s.canResend && !s.canResendEmail && s.scan && s.changeNumber,
        "限流期间即使倒计时为零也只禁止重发");
    s = LoginPolicy.steps(Method.EMAIL, Method.NONE, 42, true, true);
    check(s.waitSeconds == 42 && !s.canResend && !s.canResendEmail, "邮箱验证码页保留限流等待时间");
  }

  private static final String[] MODELS = {"甲", "乙", "丙"};
  private static DevicePolicy device(Properties keys, boolean writable) {
    return new DevicePolicy(keys, MODELS, new String[]{"一", "二"}, "通用", "通用",
        new Random(1), () -> writable);
  }

  private static void profiles() {
    Properties keys = new Properties();
    DevicePolicy d = device(keys, true);
    check(!d.enabled(0) && d.get(0).model.equals("通用"), "老账号默认通用值");
    check(d.choose(0, true), "保存选择");
    DevicePolicy.Profile p = d.get(0);
    check(d.choose(0, true) && p == d.get(0), "同号固定");
    DevicePolicy restarted = device(keys, true);
    check(p.model.equals(restarted.get(0).model) && p.system.equals(restarted.get(0).system), "重启稳定");
    for (int i = 1; i < 6; i++) check(d.choose(i, true), "可用组合");
    check(new java.util.HashSet<>(keys.values()).size() == 6, "用尽前不重复");
    check(d.choose(6, true), "组合耗尽仍能登录");
    check(d.clear(0, true) && !d.enabled(0) && d.choose(0, true)
        && !p.model.equals(d.get(0).model), "退出重选避开上次机型");
    String last = keys.getProperty("last.0");
    check(d.choose(0, false) && last.equals(keys.getProperty("last.0")), "取消不替换历史");
    keys.setProperty("0", "99");
    check(!d.enabled(0) && d.get(0).system.equals("通用"), "坏下标");
    keys.setProperty("0", "损坏");
    check(d.get(0).model.equals("通用"), "非法值");
  }

  private static void failures() {
    DevicePolicy broken = device(null, true);
    check(!broken.choose(0, true) && broken.get(0).model.equals("通用"), "读取失败");
    Properties keys = new Properties();
    DevicePolicy d = device(keys, false);
    check(!d.choose(1, true) && !d.enabled(1) && keys.isEmpty(), "写入失败回滚");
    keys.setProperty("1", "3");
    check(!d.clear(1, true) && !d.clear(1, false) && !d.enabled(1), "清除失败继续阻止登录");
    check(!d.choose(-1, true) && d.get(-1).system.equals("通用"), "无效槽位");
    DevicePolicy failed = new DevicePolicy(keys, MODELS, new String[]{"一"}, "固定", "固定",
        new Random(3), () -> { throw new IllegalStateException(); });
    check(!failed.choose(2, true) && failed.get(2).model.equals("固定"), "写盘异常");
  }

  public static void main(String[] args) {
    slots();
    environment();
    codes();
    emailCodes();
    profiles();
    failures();
    System.out.println("LoginPolicyTest passed " + cases + " checks");
  }
}
