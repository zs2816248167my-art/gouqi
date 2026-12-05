# 项目记忆

## 项目目标

维护“购齐”Android 应用的电商订单同步、订单信息识别、物流补全与消费统计逻辑。沟通、文档和代码注释使用简体中文；遵循现有 Android/Kotlin/Gradle 结构，不擅自升级依赖。

## 当前用户需求

1. 新购订单应尽快识别并导入，重点解决京东订单延迟。
2. 改进商品、金额、地址等字段识别，避免仅凭无上下文文字猜测，尤其避免把物流信息误填为地址。
3. 改进京东订单详情中的运单号及物流轨迹读取和更新。
4. 消费统计排除已退款和已取消订单金额。
5. 已退款、已取消订单不得导入。

## 关键技术与现状

- Android/Kotlin 项目，现有 JVM 单元测试和 Android instrumentation 测试。
- `BackgroundOrderSyncManager.onOrderNotificationCaptured()` 曾为空；支付成功订单通知路径也未触发平台扫描。
- `OrderAnalytics` 原来只排除取消订单金额，退款仍进入总额、近期开销及平均金额。
- 网页订单解析和 CSV 导入原来接受退款/取消状态；平台同步需要保留终态状态以更新已存在订单，但不能新建终态订单。
- 结账金额回退原来从多笔无标签金额中取最大值；地址文本回退会接受包含地区词的物流轨迹。
- 京东详情页脚本原来未读取“查看物流”目标，WebView 补全任务也未跳转轨迹页面。

## 本轮修改边界

已获用户确认执行多文件修复。先增加回归测试，再按根因做最小范围实现，并验证相关 JVM 测试、Debug 构建及 Android 模拟器可运行的 instrumentation 测试。不得覆盖既有工作区修改。

开始时已存在的未提交修改（必须保留）：

- `README.md`
- `app/src/main/java/com/example/shoppinghub/MainActivity.kt`
- `app/src/main/java/com/example/shoppinghub/data/tracking/TrackingRefreshCoordinator.kt`
- `app/src/main/java/com/example/shoppinghub/ui/ShoppingHubViewModel.kt`
- `app/src/main/java/com/example/shoppinghub/ui/components/DashboardWidgets.kt`
- `app/src/main/java/com/example/shoppinghub/ui/screens/DashboardScreen.kt`
- `app/src/test/java/com/example/shoppinghub/data/tracking/TrackingRefreshCoordinatorTest.kt`
- `app/src/main/java/com/example/shoppinghub/ui/components/PickupCodeLookupDialog.kt`（新文件）

## 当前进度

- 已确认工作目录为 `D:\CodexProject\shapping`。
- 项目原先没有 `MEMORY.md`，本文件为本轮新建。
- 已根据用户偏好完成 GitHub 方案检索；没有找到适用于消费者订单页且可直接采用的京东方案，开放平台示例依赖 OAuth，不适用于当前网页登录同步路径。
- 已添加通知节流、金额统计、网页/CSV 终态过滤、仓储状态转换、轨迹地址隔离及京东物流入口回归用例。
- 已实现支付成功后按平台触发补扫；尊重后台同步开关、连接、登录态和网络，30 秒去重；若当时同步忙碌，当前任务结束后补跑。
- 已实现唯一无标签金额候选、月份日期候选排除、物流文本地址排除；统计排除退款/取消金额。
- 已实现 CSV 导入结果分离“可新建订单”和“终态状态”；仓储只更新已存在订单的终态，不新建退款/取消订单。
- 已实现京东详情页提取 HTTPS `*.jd.com` 物流链接并在同一订单任务中导航后继续解析。
- 第一轮目标单测发现月份日期被误选为商品名，已补上月份日和短日期过滤。
- 2026-12-05：仓储 `saveOrder` 现在拒绝新建已退款/已取消订单并返回保存结果；更新已有订单仍可写入终态。
- 2026-12-05：无障碍捕获的 `upsertCapturedOrderWithMeta` 拒绝新增终态订单；若匹配已有订单则更新其状态。无障碍服务在订单确实落库前不发通知、不保存商品缩略图、不触发后续补扫。
- 2026-12-05：截图导入按仓储最新快照合并；被拒绝时显示“已退款或已取消订单不会导入”。手动保存也根据仓储结果显示提示。
- 2026-12-05：新增截图退款/取消状态解析、截图保存边界、无障碍捕获到仓储边界的回归用例。红测时临时撤销仓储拦截，新增的截图保存与无障碍捕获用例分别失败；恢复拦截后通过。
- 2026-12-05：完整 JVM 单测 141 项通过；Debug APK 构建通过；`MusicPlus_API37` 模拟器 instrumentation 36 项通过；`git diff --check` 通过（Git 仅提示工作区换行符格式）。

## 待办与遗留风险

- 京东页面结构和登录态可能变化；本地脚本及 fixture instrumentation 未在真实账号页面验证，不能据此保证未来页面结构变化后仍可解析。
- 通知触发只启动平台扫描；是否即时补出订单号取决于电商平台页面当前登录态和返回字段。

## v0.1.10 发布准备与进度

- 2026-12-05：确认 GitHub 最新正式版为 `v0.1.9`，本次计划发布 `v0.1.10`，`versionCode=11`。
- 2026-12-05：发布前代码审查发现京东物流链接提取对 `NodeList.find` 的调用不兼容；改用项目既有的 `Array.from(...).find(...)`，对应 Android WebView 仪器测试通过。
- 2026-12-05：`testDebugUnitTest` 141 项通过，`connectedDebugAndroidTest` 36 项通过，`assembleRelease` 成功；`git diff --check` 通过，高置信度密钥特征扫描 0 命中。
- 发布工作流将校验 GitHub Secrets 中的固定正式签名证书，并创建带 `gouqi-v0.1.10-android.apk` 的 Release；本地未配置正式签名时，`assembleRelease` 使用项目现有的 Debug 签名回退，仅用于构建验证。
- 2026-12-05 05:34 UTC（香港时间 13:34）：提交 `e63e7abd8497ab2cb39a1f952a40d9ad79caed92` 已推送到 `main`；GitHub Actions run `47484164602` 全部步骤成功，包含固定签名证书校验、云端单测与正式 APK 构建、Release 上传。
- 已发布 GitHub Release：<https://github.com/zs2816248167my-art/gouqi/releases/tag/v0.1.10>，版本标签指向发布代码提交 `e63e7abd8497ab2cb39a1f952a40d9ad79caed92`。
- 正式安装包：`gouqi-v0.1.10-android.apk`；GitHub 资产 SHA-256：`2d14a314f340443a34b685aef5bb655210052f4b7b6d82ea3ef483ed91e91bd9`。
