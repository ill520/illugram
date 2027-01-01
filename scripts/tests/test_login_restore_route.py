# SPDX-License-Identifier: GPL-2.0-or-later
"""验证扫码与登录环境接口的调用顺序。环境恢复和连接使用合成替身。"""
from test_login_first_qr import QrProbeCase


class LoginRestoreRoute(QrProbeCase):
    def test_unreadable_pair_prompts_after_scan_window_closes(self):
        self.run_case("unreadableRefresh")
        self.run_case("unreadableReply")

    def test_missing_or_changed_pair_blocks_scan_and_queued_requests(self):
        for case in ("missingPair", "pairRefresh", "pairMigrate", "pairPassword", "pairReply"):
            with self.subTest(case=case):
                self.run_case(case)

    def test_window_close_rechecks_login_pair_for_auth_and_password(self):
        for result in ("pairAuth", "pairTwoStep"):
            for transition in ("changed", "removed", "otherSlot", "waitSame"):
                with self.subTest(result=result, transition=transition):
                    self.run_case(result, transition)

    def test_confirmed_qr_waits_on_close_then_drops_after_direct_same_slot_token_change(self):
        # 始终保留环境记录，模拟同一槽位从旧标识直接换成新标识，没有中间的空记录回调。
        for result in ("pairAuth", "pairTwoStep"):
            with self.subTest(result=result):
                self.run_case(result, "waitNew")

    def test_confirmed_login_waits_for_route_after_animation_or_pause(self):
        self.run_case("acceptedWait")
        self.run_case("acceptedBeforeClose")

    def test_confirmed_password_waits_for_route(self):
        self.run_case("passwordWait")

    def test_deferred_login_dropped_after_exit_expiry_or_slot_activation(self):
        self.run_case("acceptedStop")
        self.run_case("acceptedExpired")
        self.run_case("acceptedMoved")

    def test_login_sends_check_readiness_including_background_requests(self):
        # 检查实际发请求的位置，覆盖自动补区号、重发、两步、通行密钥和自动验证。
        actions = (".sendRequest(", ".sendRequestTyped(", "PasskeysController.login(",
                   "FirebasePhoneNumberVerificationHelper.loginViaFirebasePhoneNumberVerification(")
        lines = self.login.splitlines()
        missing = []
        skipped = []
        for i, line in enumerate(lines):
            if not any(call in line for call in actions):
                continue
            before = "\n".join(lines[max(0, i - 32):i])
            for call in actions:
                before = before.rsplit(call, 1)[-1]
            # 换号、取消注销和非登录邮箱重发不受未登录槽位限制。
            if "case MODE_CHANGE_PHONE_NUMBER:" in before and "TL_account.changePhone req" in before:
                skipped.append("changePhone")
                continue
            if "case MODE_CANCEL_ACCOUNT_DELETION:" in before and "TL_account.confirmPhone req" in before:
                skipped.append("confirmPhone")
                continue
            if ("resendCodeView.setOnClickListener(" in before and "if (activityMode == MODE_LOGIN) return;" in before
                    and "TLRPC.TL_auth_resendCode req" in before):
                skipped.append("resendEmail")
                continue
            if "ensureLoginReady()" not in before and "loginNetworkReady()" not in before:
                missing.append(i + 1)
        self.assertCountEqual(skipped, ["changePhone", "confirmPhone", "resendEmail"])
        self.assertEqual([], missing, "登录网络调用缺少就绪检查")

    def test_wait_blocks_first_request_without_touching_connection(self):
        self.run_case("wait")

    def test_refresh_after_route_loss_closes_and_stops(self):
        self.run_case("lost")

    def test_late_token_after_route_loss_is_never_displayed(self):
        self.run_case("lostToken")

    def test_cancel_after_route_loss_is_local_only(self):
        self.run_case("lostCancel")

    def test_rejected_queued_request_opens_settings_prompt_after_close(self):
        self.run_case("lostQueued")

    def test_route_lost_while_waiting_for_migration_or_password(self):
        self.run_case("lostMigrate")
        self.run_case("lostPassword")

    def test_reopen_uses_the_restored_slot_before_first_send(self):
        self.run_case("restored")
