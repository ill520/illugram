# SPDX-License-Identifier: GPL-2.0-or-later
"""离线重放登录补丁，用宿主的五种 next_type 与合成限流错误核对双语提示。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import LAYERS, SCRIPTS, jdk_bin, patched_sources


BASE = "TMessagesProj/src/main/java/org/telegram/"
STEPS = BASE + "ui/LoginSteps.java"


class LoginFirstSteps(unittest.TestCase):
    def test_server_next_steps(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            layers = [LAYERS["LAYERS"] / (name + ".patch")
                      for name in LAYERS["BASE"] + LAYERS["CORE"]]
            subprocess.run(["git", "apply", "--whitespace=error-all", "--include=" + STEPS,
                            *layers], cwd=root, check=True, timeout=30)
            self.assertTrue((root / STEPS).is_file(), "缺少服务器下一步提示")
            # 从固定宿主截取实际构造器分派与子类，只替代用不到的流和基类。
            rpc, = patched_sources(BASE + "tgnet/TLRPC.java")
            start = rpc.index("    public static abstract class auth_CodeType ")
            end = rpc.index("    public static class TL_messages_translateResult ", start)
            (root / "TLRPC.java").write_text(RPC.replace("@TYPES@", rpc[start:end]), encoding="utf-8")
            (root / "Probe.java").write_text(PROBE, encoding="utf-8")
            core = SCRIPTS.parent / "core/src/org/fluxgram/core/LoginPolicy.java"
            jdk = jdk_bin()
            subprocess.run([jdk / "javac", "-proc:none", "-encoding", "UTF-8", "-d", root,
                            root / STEPS, core, root / "TLRPC.java", root / "Probe.java"],
                           check=True, timeout=30)
            subprocess.run([jdk / "java", "-ea", "-cp", root, "org.telegram.ui.Probe"],
                           check=True, timeout=20)


RPC = """
package org.telegram.tgnet;
public class TLRPC {
    interface InputSerializedData {}
    interface OutputSerializedData { void writeInt32(int value); }
    static class TLObject {
        protected static <T> T TLdeserialize(Class<T> type, T result, InputSerializedData stream,
                                             int constructor, boolean exception) {
            return result;
        }
    }
    @TYPES@
}
"""

PROBE = """
package org.telegram.ui;
import org.fluxgram.core.LoginPolicy;
import org.fluxgram.core.LoginPolicy.Method;
import org.fluxgram.core.LoginPolicy.Steps;
import org.telegram.tgnet.TLRPC;

class Probe {
    static void route(int constructor, Method expected, String zh, String en) {
        Method next = LoginSteps.next(TLRPC.auth_CodeType.TLdeserialize(null, constructor, true));
        assert next == expected : expected;
        Steps ready = LoginPolicy.steps(Method.APP, next, 0, false, false);
        Steps wait = LoginPolicy.steps(Method.APP, next, 19, false, false);
        Steps limit = LoginPolicy.steps(Method.APP, next, 33, true, false);
        assert ready.canResend && !wait.canResend && !limit.canResend;
        for (boolean chinese : new boolean[]{true, false}) {
            String name = chinese ? zh : en;
            assert LoginSteps.resend(ready, chinese).contains(name) : expected;
            String timer = LoginSteps.resend(wait, chinese);
            assert timer.contains(name) && timer.contains("19") : timer;
            assert LoginSteps.resend(limit, chinese).contains("33");
            Steps email = LoginPolicy.steps(Method.EMAIL, next, 0, false, false);
            Steps pending = LoginPolicy.steps(Method.EMAIL, next, 19, false, false);
            assert LoginSteps.resend(email, chinese).contains(name) : "邮箱页缺少下一种方式 " + name;
            String countdown = LoginSteps.resend(pending, chinese);
            assert countdown.contains(name) && countdown.contains("19") : countdown;
        }
    }

    public static void main(String[] args) {
        route(TLRPC.TL_auth_codeTypeSms.constructor, Method.SMS, "短信", "SMS");
        route(TLRPC.TL_auth_codeTypeCall.constructor, Method.CALL, "语音来电", "voice call");
        route(TLRPC.TL_auth_codeTypeFlashCall.constructor, Method.FLASH_CALL, "闪呼", "flash call");
        route(TLRPC.TL_auth_codeTypeMissedCall.constructor, Method.MISSED_CALL, "未接来电", "missed call");
        route(TLRPC.TL_auth_codeTypeFragmentSms.constructor, Method.FRAGMENT_SMS, "Fragment", "Fragment");
        assert LoginSteps.next(null) == Method.NONE;
        assert LoginSteps.next(new TLRPC.auth_CodeType() {}) == Method.NONE;
        Steps app = LoginPolicy.steps(Method.APP, Method.NONE, 15, false, false);
        String zh = LoginSteps.hint(app, true), en = LoginSteps.hint(app, false);
        assert zh.contains("已登录") && zh.contains("「Telegram」") && zh.contains("官方对话") && zh.contains("不是短信");
        assert en.contains("logged in") && en.contains("official") && en.contains("Telegram") && en.contains("not an SMS");
        Steps setup = LoginPolicy.steps(Method.APP, Method.SMS, 0, false, true);
        Steps email = LoginPolicy.steps(Method.EMAIL, Method.CALL, 0, false, false);
        assert LoginSteps.hint(setup, true, true).contains("设置邮箱");
        assert LoginSteps.hint(setup, false, true).contains("set up");
        assert LoginSteps.hint(email, true).contains("邮箱验证码");
        assert LoginSteps.hint(email, false).contains("email code");
        for (boolean chinese : new boolean[]{true, false}) {
            assert LoginSteps.hint(email, chinese).contains(chinese ? "不能跳过" : "cannot be skipped");
            assert LoginSteps.hint(setup, chinese, true).contains(chinese ? "不能跳过" : "cannot be skipped");
            assert LoginSteps.hint(LoginPolicy.steps(Method.SMS, null, 0, false, false), chinese).isEmpty();
            for (Steps steps : new Steps[]{app, setup}) {
                assert LoginSteps.resend(steps, chinese).isEmpty();
            }
            Steps noNext = LoginPolicy.steps(Method.EMAIL, null, 0, false, false);
            assert LoginSteps.resend(noNext, chinese).equals(chinese ? "重新发送" : "Resend");
            Steps delay = LoginPolicy.steps(Method.EMAIL, null, 17, false, false);
            String delayLabel = LoginSteps.resend(delay, chinese);
            assert delayLabel.contains("17") && delayLabel.contains(chinese ? "重新发送" : "Resend");
            assert LoginSteps.resend(LoginPolicy.steps(Method.EMAIL, null, 0, true, false), chinese).isEmpty();
            assert LoginSteps.resend(LoginPolicy.steps(Method.APP, null, 44, true, false), chinese).contains("44");
            assert LoginSteps.resend(LoginPolicy.steps(Method.APP, Method.SMS, 0, true, false), chinese).isEmpty();
        }
        assert LoginSteps.floodSeconds("FLOOD_WAIT_45") == 45;
        assert LoginSteps.floodSeconds("FLOOD_PREMIUM_WAIT_120") == 120;
        assert LoginSteps.floodSeconds("FLOOD_WAIT_999999999999") == Integer.MAX_VALUE;
        for (String error : new String[]{null, "", "FLOOD_WAIT", "FLOOD_WAIT_", "FLOOD_WAIT_0",
                "FLOOD_WAIT_-8", "FLOOD_WAIT_99x", "FLOOD_WAIT_999999999999x", "OTHER_FLOOD_WAIT_9"}) {
            assert LoginSteps.floodSeconds(error) == 0;
        }
    }
}
"""
