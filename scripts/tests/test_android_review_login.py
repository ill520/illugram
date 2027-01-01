# SPDX-License-Identifier: GPL-2.0-or-later
"""用合成的前后台切换和延迟回调执行原生手机号及邮箱页方法。"""
from pathlib import Path
import re
import subprocess
import tempfile
import unittest
from xml.etree import ElementTree

from mercury_sources import jdk_bin, patched_sources


def section(text, start, end):
    begin = text.index(start)
    return text[begin:text.index(end, begin + len(start))]


class LoginFollowupTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        login, resources = patched_sources(
            "TMessagesProj/src/main/java/org/telegram/ui/LoginActivity.java",
            "TMessagesProj/src/main/res/values/mg_strings.xml")
        cls.labels = {item.get("name"): item.text for item in ElementTree.fromstring(resources)}
        phone = section(login, "public class PhoneView extends", "public class LoginActivitySmsView")
        timer = section(phone, "private Object submission;", "private void updateSubmissionHint()")
        finish = section(phone, "private void finishSubmission(", "private void submit(")
        error = section(phone, "private void signInError(", "private int titleClickCount")
        resume = section(phone, "public void onResume()", "        @Override")
        restore = section(phone, "public void onDismissAnimationEnd(", "                    private boolean accepting")
        animation = section(login.split("private void dismiss() {\n            if (dismissed)")[1],
                            "public void onAnimationEnd(", "            });")
        setup = section(login, "public class LoginActivitySetupEmail", "public class LoginActivityEmailCodeView")
        submit = section(setup, "public void onNextPressed(", "        @Override")
        guarded = section(login, "private RequestDelegate onLoginProgressResult(", "private void showEditDoneProgress(")
        ids = sorted(set(re.findall(r"R.string\.(\w+)", error + submit)))
        fields = "".join(f'static final String {name}="{name}";' for name in ids)
        code = HARNESS.replace("@IDS@", fields).replace("@PHONE@", timer + finish + error + resume + restore)
        code = code.replace("@ANIMATION@", animation).replace("@GUARDED@", guarded).replace("@SUBMIT@", submit)
        tmp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(tmp.cleanup)
        cls.folder = Path(tmp.name)
        java = cls.folder / "LoginActivity.java"
        java.write_text(code, encoding="utf-8")
        subprocess.run([jdk_bin() / "javac", "-proc:none", "-encoding", "UTF-8", "--release", "17",
                        "-cp", cls.folder, java], check=True, timeout=30)

    def run_case(self, name):
        subprocess.run([jdk_bin() / "java", "-ea", "-cp", self.folder, "LoginActivity", name],
                       check=True, timeout=15)

    def test_deferred_wait_is_once_and_only_for_the_same_submission(self):
        self.run_case("wait")

    def test_wait_stops_both_email_setup_requests(self):
        self.run_case("route")

    def test_old_animation_does_not_restore_hidden_or_replaced_button(self):
        self.run_case("animation")

    def test_signup_restriction_is_not_a_network_error(self):
        self.run_case("signup")
        self.assertIn("register", self.labels["IllgramSignInSignup"])

    def test_email_request_can_stop_and_late_result_cannot_take_over(self):
        self.run_case("email")

    def test_leave_email_while_waiting_then_retry(self):
        self.run_case("leave")

    def test_empty_result_unlocks_email_and_retry_can_finish(self):
        self.run_case("retry")


HARNESS = """
class LoginActivity {
  static class R { static class string { @IDS@ } }
  static class Dialog { void dismiss() {} }
  static class AndroidUtilities {
    static void cancelRunOnUIThread(Runnable job) {}
    static void runOnUIThread(Runnable job) { job.run(); }
  }
  static class SlideView { public void onResume() {} }
  static class ViewGroup { void removeView(Object v) {} }
  static class Animator {}
  static class View { static final int VISIBLE = 0; }
  static class Button {
    boolean enabled = true, shown;
    boolean getButtonVisible() { return enabled; }
    void setVisibility(int value) { shown = value == View.VISIBLE; }
    void setAccessibilityLiveRegion(int value) {}
    void setText(CharSequence text) {}
    void setContentDescription(CharSequence text) {}
  }
  Button floatingButton = new Button();
  PhoneNumberConfirmView phoneNumberConfirmView;
  boolean paused;
  int prompts;
  String warning;
  boolean isPaused() { return paused; }
  Dialog getVisibleDialog() { return null; }
  void onDoneButtonPressed() { prompts++; }
  void needHideProgress(boolean cancel) { requestId = 0; }
  String getString(String id) { return id; }
  String getString(String key, String id) { return id; }
  void showSignInAlert(String message) { warning = message; }
  static class Bundle { void putString(String k, String v) {} void putBoolean(String k, boolean v) {} }
  static class TLObject { String email; Object purpose, verification, sent_code; }
  static class TL_account {
    static class sendVerifyEmailCode extends TLObject {}
    static class verifyEmail extends TLObject {}
    static class sentEmailCode extends TLObject {}
    static class TL_emailVerified extends TLObject {}
    static class TL_emailVerifiedLogin extends TLObject {}
  }
  static class TLRPC {
    static class TL_emailVerifyPurposeLoginChange {}
    static class TL_emailVerifyPurposeLoginSetup { String phone_number, phone_code_hash; }
    static class TL_emailVerificationGoogle { String token; }
  }
  static class Error { String text; int code; }
  interface RequestDelegate { void run(TLObject response, Error error); }
  static class ConnectionsManager {
    static final int RequestFlagFailOnServerErrors = 1, RequestFlagWithoutLogin = 2;
    static final ConnectionsManager instance = new ConnectionsManager();
    static ConnectionsManager getInstance(int slot) { return instance; }
    RequestDelegate pending;
    int calls;
    int sendRequest(TLObject request, RequestDelegate cb, int flags) { pending = cb; return ++calls; }
  }
  static class AlertsCreator { static void processError(Object... args) {} }
  static class TextUtils { static boolean isEmpty(String text) { return text.isEmpty(); } }
  static class Input {
    String getEmail() { return "sample"; }
    String getText() { return "sample"; }
    String getIdToken() { return ""; }
  }
  int currentAccount, currentViewNum, requestId, transitions, activityMode, MODE_CHANGE_LOGIN_EMAIL = 1;
  static final int MODE_LOGIN = 0;
  void showLoginEnvironmentRequired() { throw new AssertionError(); }
  long loginStopRevision;
  Email[] views = {new Email(), null};
  boolean isLoginBusy() { return requestId != 0; }
  boolean routeReady = true;
  boolean acceptLoginReply() { return routeReady; }
  boolean ensureLoginReady() { return routeReady; }
  boolean mustWaitForLogin() { return false; }
  enum LoginAction { SET_EMAIL, RESEND }
  LoginAction submissionAction() { return LoginAction.SET_EMAIL; }
  int rememberActionWait(LoginAction action, String error) { return 0; }
  int loginWaitFlag() { return 0; }
  void needShowProgress(int id) { requestId = id; }
  @GUARDED@
  class Email {
    String phone, emailPhone, requestPhone, phoneHash;
    Input googleAccount, emailField = new Input();
    Runnable emailChangeFinishCallback;
    int VIEW_PHONE_INPUT = 1;
    void finishFragment() {}
    void fillNextCodeParams(Bundle params, Object code) { transitions++; }
    void onPasscodeError(boolean clear) {}
    void needShowAlert(String title, String text) {}
    void onBackPressed(boolean force) {}
    void setPage(int page, boolean animate, Bundle params, boolean back) {}
    @SUBMIT@
  }
  class PhoneView extends SlideView {
    Button subtitleView = new Button();
    boolean nextPressed, fpnvDestroyed;
    @PHONE@
  }
  class PhoneNumberConfirmView {
    Button fabContainer = floatingButton;
    PhoneView callback;
    Object getParent() { return null; }
    @ANIMATION@
  }
  void check(String scenario) {
    PhoneView page = new PhoneView();
    switch (scenario) {
      case "route":
        routeReady = false;
        views[0].onNextPressed(null);
        views[0].googleAccount = new Input();
        views[0].onNextPressed(null);
        assert ConnectionsManager.instance.calls == 0 && requestId == 0;
        break;
      case "retry":
        ConnectionsManager client = ConnectionsManager.instance;
        views[0].googleAccount = new Input();
        views[0].onNextPressed(null);
        assert requestId == 1 && views[0].googleAccount == null;
        client.pending.run(null, null);
        assert requestId == 0 && "IllgramSignInFailed".equals(warning);
        views[0].onNextPressed(null);
        assert requestId == 2;
        client.pending.run(null, null);
        assert requestId == 0 && transitions == 0;
        views[0].onNextPressed(null);
        client.pending.run(new TL_account.sentEmailCode(), null);
        assert requestId == 0 && transitions == 1;
        break;
      case "email":
      case "leave":
        ConnectionsManager cm = ConnectionsManager.instance;
        views[0].onNextPressed(null);
        RequestDelegate late = cm.pending;
        if (scenario.equals("email")) assert requestId == 1;
        loginStopRevision++; requestId = 0;
        if (scenario.equals("leave")) currentViewNum = 1;
        late.run(new TL_account.sentEmailCode(), null); assert transitions == 0;
        currentViewNum = 0;
        views[0].onNextPressed(null); views[0].onNextPressed(null);
        assert requestId == 2 && cm.calls == 2;
        late.run(new TL_account.sentEmailCode(), null); assert requestId == 2 && transitions == 0;
        cm.pending.run(new TL_account.sentEmailCode(), null);
        assert requestId == 0 && transitions == 1;
        break;
      case "wait":
        page.submission = new Object();
        paused = true; page.waiting.run(); assert prompts == 0;
        paused = false; page.onResume(); page.onResume(); assert prompts == 1;
        paused = true; page.waiting.run(); page.finishSubmission(true);
        page.submission = new Object();
        paused = false; page.onResume(); assert prompts == 1;
        page.waiting.run(); assert prompts == 2;
        break;
      case "animation":
        PhoneNumberConfirmView old = new PhoneNumberConfirmView();
        old.callback = page;
        floatingButton.enabled = false;
        old.onAnimationEnd(null); assert !floatingButton.shown;
        floatingButton.enabled = true;
        phoneNumberConfirmView = new PhoneNumberConfirmView();
        old.onAnimationEnd(null); assert !floatingButton.shown;
        phoneNumberConfirmView = null;
        old.onAnimationEnd(null); assert floatingButton.shown;
        break;
      case "signup":
        page.signInError("PHONE_NUMBER_APP_SIGNUP_FORBIDDEN");
        assert "IllgramSignInSignup".equals(warning);
        page.signInError(null); assert "IllgramSignInFailed".equals(warning);
        break;
      default: throw new AssertionError();
    }
  }
  public static void main(String[] args) { new LoginActivity().check(args[0]); }
}
"""
