# Fluxgram Android 路线图

**先验证切号、回查原文和审批草稿，再加后台任务。** 项目免费开源，Telegram 权益不变。候选宿主 Mercurygram 沿用[原生聊天页](host-ui-review.md)，从聊天主菜单的「增强功能」和「AI」打开相应工具。

## 0.6.0 的范围

[四个模块的实现与验收](modules-status.md)保持原生宿主不变。独立演练在离线版运行，完整宿主与授权仍有[单独的验收条件](asset-options.md)。

## 0.5.0 的优先级

按[本轮验收和规划](control-status.md)优先完成完整宿主首启及资源许可，再验证账号独立出站、提供者列表及原生单项审批。[离线版助手控制台](control-guide.md)现可演练目标确认、撤销、回放与加密设置。以下保留早期功能编号和验收基线。

## 0.4.1 已验收的范围

[零权限离线版](validation/offline-audit.json)可试未读排序、待办、模板、草稿审批和导入文件的逐日统计。Android 7.1.1 模拟器通过了[覆盖升级](validation/upgrade-041.txt)和[系统选文件](validation/system-picker-041.txt)，另有 [75 项 Robolectric 测试](validation/android-tests.txt)。独立 TDLib ARM64 验证版通过 [APK 验签](validation/td-verify.json)、[主机模拟 JNI 同步调用](validation/td-jni.txt)和 [Android 10 ARM64 六步界面测试](validation/td-journey.txt)。完整宿主的构建状态见[验收记录](status.md)。真机与真实账号均未验证。

[90 组功能对照](feature-map.md)中，3 组已接入，23 组沿用宿主。登录、媒体、转写共用原入口，沿用同一账号权限。下文编号对应此表，原帖仅代表个案。tg-digest 和 NetGram 缺少独立长期反馈，排序与审批主要依据[规则复测](digest-guard.md)。

## 第一期 · 在原聊天中核对账号与草稿

先验证 17 组部分实现（4、6–8、19、21、26、34、44、58–59、63、72–74、87、90）。[telegram-mcp #116](https://github.com/chigwell/telegram-mcp/issues/116)提出读写分开，[Panel #190](https://github.com/moeacgx/Telegram-Panel/issues/190)希望逐账号看到结果。[模拟对比](accounts-actions.md)支持采用前者的故障隔离和后者的失败分类。

按[真机清单](acceptance.md)测试无 Google 服务手机冷启动。获授权后用两个账号打开同一群，A 超时应显示原因，B 仍可用且看不到 A 的草稿。切回 A，撤权后旧稿失效，已有原生草稿时禁止覆盖。另行授权后，连续确认只填一次。发现串号、泄露、误填、自动发送或[发行许可](host-licenses.md)未核清，暂停发布。

## 第二期 · 从简报回到原文

完善其余 18 组部分实现。五项搜索（5、50、62、76、86）共用一个入口，按 Archive-TG 的范围筛选区分本机历史和在线预览，按 TGTLDR 的方法区分未选、未加载和零未读。[复测](archive-summary.md)覆盖了范围筛选和每日总览。

导入[样本](../examples/sample.json)，搜「银杏桥」应定位到骑行组第 84 条。切换日期后能回到当天原文，重复文字保留各自位置，批量待办可撤销。若导入记录能用于发送、跳错聊天或把缺失计为零，暂停扩展检索。

## 第三期 · 先验证手动备份和恢复

先做 6 组规划（20、39、43、46、54、70）。[Archive-TG #608](https://github.com/GeiserX/Archive-TG/issues/608)报告全量复查耗时，先让用户选择范围和保存位置。配置备份默认排除身份、正文及草稿。恢复时故意中断一个聊天，进度页须单列缺口。越界导出、损坏文件覆盖原数据或误报完成时暂停备份。

## 第四期 · 断网和休眠后只提醒一次

其余 9 组规划先做任务、恢复和提醒（22、36–37、56–57、65、71）。[TGTLDR #3](https://github.com/fr0der1c/tgtldr/issues/3)提到自动结果为空而手动正常，原因未明。[恢复复测](archive-summary.md)十次中有三次模拟发送超出预期。

同账号同一天的统计在断网、重启、休眠恢复后只生成一次。拒绝通知或取消任务后不提醒。重复触发即暂停调度。可选本机接口与 Bot 统计（3、18）须先验证撤权立即生效，否则关闭。

**暂缓项**包括 3 组待授权功能，涉及模型写作、编辑历史保存和模型摘要（35、45、64），授权未明时关闭。另 11 组延后，包括多人面板、凭据迁移、后台补采和自动投递，均不列入以上四期。
