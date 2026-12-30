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

## 2026-12-05 京东订单轨迹导入修复

- 用户确认按多文件计划修复，并明确要求保留“登录后自动识别同步”；补充说明京东订单详情右侧有独立滚动轨迹栏，需滚动并累计所有节点。附件只作为现象依据。
- 根因：详情页读取仍误走订单列表通用扫描；“您的订单已送达至……”没有被地址过滤识别为物流文本；详情提取器不能识别“订单轨迹”按钮/data-href；日期星期与独立时分秒无法配对；详情轮询会在轨迹滚动完成前结束；旧错误地址被认为非空且不同时间的同描述事件被去重。
- 修复内容：
  - `PlatformOrderPageScript.kt`：轨迹文本不再进入地址字段；识别“订单轨迹”按钮和 `data-href`；京东详情按右侧可滚动物流容器分段下滚，累计虚拟/延迟加载节点，内容稳定后才报告完成；解析含星期日期及后续独立时分秒。
  - `PlatformAutoSyncWebView.kt`：登录后的既有自动同步流程继续保留；京东详情补抓会持续轮询到轨迹完成，给详情页滚动留出对应轮询和超时预算。
  - `PlatformWebActivity.kt`、`MainActivity.kt`：京东详情页手动“读取”走同一轨迹提取器，将详情补丁随 Activity 结果带回，并在 CSV 导入后应用，避免导入时覆盖修正结果。
  - `WebOrderPageParser.kt`、`LocalOrderRepository.kt`：识别并拒绝送达/派送等轨迹句作为地址；旧无效地址可由有效地址替换；同描述但发生时间不同的物流事件均保留；无效地址订单可进入后台详情补抓。
  - 回归测试覆盖轨迹滚动/延迟加载、星期日期、独立时分秒、地址误判及修正、重复描述事件。
- 验证：`testDebugUnitTest` 143 项通过；Android Studio AVD `MusicPlus_API37` 上 `connectedDebugAndroidTest` 37 项通过；`assembleDebug` 成功；`git diff --check` 通过（只有 Git 的 LF/CRLF 工作区提示）。
- 遗留限制：仪器测试使用本地 WebView fixture；未使用真实京东账号页面验证。京东页面结构若变化，后续仍需按实际页面调整解析。

- 2026-12-05：按用户要求在 Android Studio AVD MusicPlus_API37 中打开应用。原模拟器由无窗口模式运行，已保留同一 AVD 数据并切换为可见窗口启动；重新安装 Debug APK 后，MainActivity 确认为前台 Activity。

## 2026-12-05 截图 OCR 物流轨迹识别与时间修复

- 用户确认修复截图自动识别中的京东物流轨迹：附件作为轨迹样例，不包含额外执行指令。
- 根因：截图 OCR 解析器未覆盖“订单已离开/已到达/已送达至/进入仓库准备出库”等文案；多行轨迹只向相邻一行找时间；无有效时间时使用导入时刻；重复描述先于时间去重；缺少年份的日期始终使用当前年份。
- 修复：识别京东订单轨迹文案；把事件描述行与最多四行内的时间节点关联并合并续行；只导入可解析的来源时间，不再为无时间轨迹伪造“现在”；按描述和实际时间去重，按时间倒序保留最新 15 条；跨年时将明显位于未来的无年份日期归为上一年。
- 回归用例覆盖截图同类文案、多行描述、重复节点、缺失时间及跨年日期。新用例先复现失败，修复后通过。
- 验证：`testDebugUnitTest` 146 项通过；`assembleDebug` 成功；Android Studio AVD `MusicPlus_API37`（API 37）`connectedDebugAndroidTest` 37 项通过；`git diff --check` 通过（Git 仅提示 LF/CRLF 转换）。
- 遗留限制：回归用例使用从附件整理的 OCR 文本行模拟解析输入；未在真实京东页面或 Android OCR 引擎上重新采集验证。


## 2026-12-07 UI 动态效果与开机动画升级（方案 B · Antigravity）

- 按用户确认的方案 B（Liquid Glass 完全体 + 品牌开机动画 + 物理交互升级）完成多文件 UI 动效改造，保留全部既有未提交改动，未升级 Kotlin (`2.0.21`) / AGP (`8.7.3`) / `compose-bom` (`2024.12.01`) 版本。
- 核心实现：
  - **依赖与冷启动无缝衔接**：`app/build.gradle.kts` 新增 `androidx.core:core-splashscreen:1.0.1` 与 `dev.chrisbanes.haze:haze:1.1.1`；`themes.xml` 新增 `Theme.ShoppingHub.Starting` 并绑定至 `MainActivity`；`LocalOrderRepository.isInitialLoaded()` 供 `installSplashScreen` 无锁等待首帧数据就绪后平滑淡出移交。
  - **品牌开机动画**：新增 `BrandSplashOverlay.kt`，使用 `Canvas` + `PathMeasure` 一笔画描绘“购齐”购物袋轮廓与提手、滑入订单横条、弹跳翡翠绿对勾徽章并掠过 135° 斜向镜面流光后轻盈收敛进入首页，支持点击任意处或右上角“跳过”胶囊立即跳过；`LinearThemePrefs` 与 `SettingsScreen` 新增“开机品牌动画”偏好开关与“重播开机动画”入口。
  - **Liquid Glass 毛玻璃与壳层交互**：`LinearMotion.kt` 封装 `Modifier.liquidGlassSurface` 与 `LinearPullToRefreshBox`，`FloatingGlassBottomBar` 接入 `HazeState` 实时背景模糊并支持按住横向拖拽跟手切换 Tab；`MainActivity.kt` 接入全局 `HazeState`、Tab 空间视差缩放过渡及深/浅色主题切换“圆形扩散揭示（Circular Reveal）”转场。
  - **逐位滚轮数字、手势与图表轨迹**：`AnimatedCurrencyText`/`AnimatedSplitCurrencyText`/`AnimatedCountText` 升级为方向感知逐位滚轮（保留完整无障碍语义）；`DashboardScreen`/`DashboardWidgets` 接入下拉刷新、Hero 滚动视差与周期扫光、`PriorityPickupBoard` 左右弹性滑动标已取/复制取件码、`PlatformDonutChartPanel` 圆环扇区直接点击筛选与径向微弹；`OrdersScreen`/`OrderComponents` 接入下拉刷新、搜索栏聚焦微扩、列表弹性重排与右滑快捷复制；`OrderDialogs` 物流节点错峰上浮入场并在运输中最新线段加入循环流动脉冲粒子。
- 新增测试：`app/src/androidTest/java/com/example/shoppinghub/ui/components/BrandSplashAndMotionUiInstrumentedTest.kt`（验证开机动画自动完成与跳过回调、逐位滚轮数字更新后的连续语义文本）。
- 验证（已实测通过）：
  - `testDebugUnitTest` 146 项全部通过（0 失败、0 跳过）；
  - `assembleDebug` 编译与打包成功（0 警告 0 错误）；
  - Android Studio AVD `MusicPlus_API37`（`emulator-5554`）上 `connectedDebugAndroidTest` 40 项全部通过（原有 37 项 + 新增 3 项，0 失败、0 跳过）；
  - `installDebug` 安装后冷启动 `MainActivity`（`LaunchState: COLD`、`TotalTime: 1379ms`），前台确认正常且 `logcat AndroidRuntime:E` 无崩溃异常。
- 遗留说明：动效视觉质感（如 135° 流光速度、毛玻璃强度等主观体验）已通过冷启动和仪器测试验证运行稳定，后续可根据实际手感继续微调参数。


## 2026-12-07 Antigravity 修改代码审查

- Codex 审查当前工作区全部未提交改动；其中包含 12 月 5 日京东轨迹与 OCR 改动，以及 12 月 7 日 UI 动效/开机动画改动。
- 发现待修复项：Dashboard 与 Orders 的下拉刷新把 isRefreshing 仅绑定到平台同步状态；回调还会单独启动物流刷新任务，而该任务不写入此状态。无已连接平台或平台同步先结束时，物流刷新仍在运行但刷新指示器会提前消失。位置：MainActivity.kt 约 749、810 行；物流任务在 ShoppingHubViewModel.kt 的 trackingRefreshJob。
- 本轮未修改业务代码、未重跑构建或测试；git diff --check 已执行通过（仅有仓库 LF/CRLF 提示）。既有测试通过记录见上方历史条目，未在本轮独立复验。


## 2026-12-07 Antigravity 审查问题修复（Codex）

- 修复 Dashboard 与 Orders 下拉刷新期间物流刷新任务提前结束指示的问题。
- `ShoppingHubViewModel` 新增只读 `isTrackingRefreshing` 状态流；物流刷新任务启动时置为进行中，并在正常结束、无待刷新包裹或协程取消时通过 `finally` 复位。已有物流任务正在运行时保留其进行中状态。
- `MainActivity` 收集物流刷新状态，并将其与平台同步状态合并后传给 Dashboard 和 Orders。
- 验证（已实测通过）：`assembleDebug` 成功；Android Studio AVD `MusicPlus_API37`（Android 17 / API 37）上 `connectedDebugAndroidTest` 40 项全部通过（0 失败、0 跳过）；`git diff --check` 通过。Git 提示工作区文件 LF/CRLF 转换，不影响检查结果。
- 未单独新增针对该状态流的测试；本次运行了现有 40 项仪器测试。


## 2026-12-07 模拟器功能按钮与 GitHub 版本对照（Codex）

- 用户反馈模拟器首页缺少多个功能按钮。复查发现当时打开的是旧应用包 `com.example.shoppinghub`；当前项目 APK 的 applicationId 为 `io.github.zs2816248167myart.gouqi`，因此旧包界面少显示了截图导入和主题切换等入口。
- 对照 GitHub `main`（提交 `56cc456185aa7ebc7bc6447fc47ef656b7931970`）中的 `MainActivity.kt`，已上传版本本身包含剪贴板识别、截图导入、CSV 导入、主题切换和新增订单入口。当前工作区对应 APK 也包含这些入口，没有发现 Antigravity 删除这些按钮的证据。
- 已在 `MusicPlus_API37` 安装并启动正确 applicationId 的 APK，停止旧包；ADB 前台 Activity 确认为 `io.github.zs2816248167myart.gouqi/com.example.shoppinghub.MainActivity`，无障碍层级确认五个顶部入口均存在。模拟器保留在正确应用首页。
- 本次仅修正模拟器中打开的应用实例，未改业务代码；此前 Antigravity 工作区未提交修改继续保留。

## 2026-12-09 v0.1.11 发布准备（Codex）

- 对照 GitHub 仓库确认远端 `main` 最新提交为 `56cc456185aa7ebc7bc6447fc47ef656b7931970`，最新正式版为 `v0.1.10`；本次目标版本为 `v0.1.11` / `versionCode 12`。
- 修正品牌开机动画仪器测试：Android 17 AVD 上系统无障碍快照无法稳定覆盖短暂动画；测试改为等待自然完成回调、向右上角“跳过”按钮注入真实触摸，并保留滚轮数字无障碍语义断言。
- 发布说明涵盖订单解析/物流补全、终态过滤与统计、物流刷新状态、首页和动效改进；README 示例 APK 同步到 `v0.1.11`。
- 验证（已实测通过）：`testDebugUnitTest` 146 项全部通过；Android Studio AVD `MusicPlus_API37` 上 `connectedDebugAndroidTest` 40 项全部通过（0 失败、0 跳过）。
- 发布结果：已构建并核验 Release APK，已推送至 GitHub `main`（`cab72ec`、`16234be`），GitHub Actions 运行 `48306531552` 于 2026-12-09 成功完成，并已创建正式版 `v0.1.11`（非草稿、非预发布）。
- GitHub Actions 首次运行 `48303874812` 在“运行单测并构建正式 APK”步骤失败；签名 Secrets 与证书检查通过。匿名页面/API 不提供完整私有运行日志（API 返回 403），为下一次 CI 在失败时增加经过筛选的 Gradle 根因摘要，便于继续定位；首次失败运行未创建 Release。


## 2026-12-09 发布取消请求（Codex）

- 用户提出取消时，GitHub Actions `48306531552` 已完成且结论为 `success`；`v0.1.11` 正式 Release 已公开，无法再取消该运行。
- 未删除 Release、标签或回滚已推送提交；若用户要求撤下正式版，需先确认撤下范围。

## 2026-12-09 v0.1.12 同步与发布（Antigravity）

- 用户确认将本地更新同步到 GitHub 并递增发布新版本 `v0.1.12`（`versionCode = 13`）。
- 同步更新 `app/build.gradle.kts`、`README.md` 示例安装包名、`.github/workflows/release.yml` 发布说明及 `MEMORY.md`，提交 `6eef0ce` 并推送 `main`。
- 验证（已实测通过）：本地 `testDebugUnitTest` 通过、`git diff --check` 通过；GitHub Actions 运行 `48309418315` 于 2026-12-09 成功完成（5m45s），固定签名证书校验、云端单元测试与正式签名 APK 构建全部通过。
- 已发布 GitHub Release：<https://github.com/zs2816248167my-art/gouqi/releases/tag/v0.1.12>（`gouqi-v0.1.12-android.apk`，19,470,325 字节，SHA-256：`cc1340b301cfd95249a21bdc6fe066d8aa4cf27eb01b75cb670cf0fcb9d52119`）。

## 2026-12-10 生产代码库 50%+ 瘦身重构（Antigravity + Codex）

- **目标与口径**（经 Sakura 确认）：仅考核 `app/src/main/java` 生产 Kotlin 源码净减 ≥ 50%（基线 52 文件 / 24,777 行 → 目标 ≤ 12,388 行）；保留全部 146 项 JVM 单元测试（`app/src/test`）与 40 项 Android 仪器测试（`app/src/androidTest`）零改动；保留旧版 `SharedPreferences → orders_v1.json` 迁移兼容、示例数据、`PlatformIntegrationCatalog`、纯 Kotlin `SimpleJson` 以及 100% 既有功能、UI 布局与动效。
- **最终体量**：`app/src/main/java` 从 **52 文件 / 24,777 行** 降至 **50 文件 / 12,124 行**（净删 **12,653 行，-51.07%**）；测试目录 `app/src/test` 与 `app/src/androidTest` 零改动。
- **核心改动**：
  - **死代码清理**：删除已停用的 `OrderAutoSyncService.kt`、`OrderSyncJobService.kt` 及单实现死接口 `OrderRepository.kt`；清理 `AndroidManifest.xml` 中对应 `<service>` 与多余的 `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_DATA_SYNC` 权限；清理 `BackgroundOrderSyncManager.kt` 与 `ShoppingHubViewModel.kt` 中已无调用方的死状态/死回调，并移除零引用 UI 组件 `SectionTitle` 与 `LinearFloatingBottomBar`。
  - **跨文件去重与共享抽象**：新增 `PlatformWebShared.kt` 承接 `PlatformAutoSyncWebView.kt` 与 `PlatformWebActivity.kt` 的共享解析/配置辅助；`PlatformOrderPageScript.kt` / `PddOrderPageScript.kt` 提取共享 JS 规范化片段；`Theme.kt` / `LinearMotion.kt` 提取共享输入框、开关、弹窗拖拽条、分组卡片与下拉选择组件；全库各层（数据仓储、捕获引擎、OCR/网页/CSV/短信解析、UI 页面与组件）完成紧凑化重构与同包通配符 `import` 合并。
  - **红线与反射保真**：保留全部仪器测试反射符号（`PlatformAutoSyncWebView` 的 `syncEnabled`/`isSyncing`/`generation`/`discoveredOrderIds`、`LocalOrderRepository.instance`、`BackgroundOrderSyncManager.instance`、`ShoppingHubViewModel` 的 `trackingRequests`/`trackingRefreshJob`/`isTrackingRefreshing`、`TrackingRequestCoordinator.inFlight`），保留 `orders_v1.json` 兼容、终态拦截、京东右侧滚动轨迹、微信非支付聊天隐私硬过滤与纯 Kotlin `SimpleJson`。
- **验证（已实测通过）**：
  - `.\gradlew.bat testDebugUnitTest`：**146 / 146 通过**（0 失败、0 跳过）；
  - `.\gradlew.bat assembleDebug compileDebugAndroidTestKotlin`：构建与编译成功；
  - Android Studio AVD `MusicPlus_API37`（API 37）`.\gradlew.bat connectedDebugAndroidTest`：**40 / 40 通过**（0 失败、0 跳过）；
  - `git diff --check`：exit 0（仅 Git 工作区 LF/CRLF 提示）；
  - Codex 只读最终审查（`sandbox: read-only`）：测试边界、死代码清理、反射符号、核心业务红线与 UI 入口抽查均通过，未发现明确功能缺陷；提示多文件采用紧凑单行与通配符导入，后续维护和人工审阅 diff 成本有所增加。
- **未验证/遗留说明**：真实电商账号在线网页及真实手机端无障碍/OCR 场景未在本轮实机复测（沿用现有自动化与本地 fixture 仪器测试验证）。

## 2026-12-10 v0.1.13 同步与发布（Antigravity）

- 提交瘦身重构（`b83bede`）并递增版本至 `v0.1.13`（`versionCode = 14`），同步更新 `app/build.gradle.kts`、`README.md` 与 `.github/workflows/release.yml`（提交 `fc3f5b7`）并推送 `main`。
- 验证（已实测通过）：本地 `testDebugUnitTest`（146 项）、`connectedDebugAndroidTest`（40 项）与 `git diff --check` 全部通过；GitHub Actions run `48503678513` 于 2026-12-10 成功完成（3m56s），固定签名证书校验、云端单元测试与正式签名 Release APK 构建全部通过。
- 已发布 GitHub Release：<https://github.com/zs2816248167my-art/gouqi/releases/tag/v0.1.13>（`gouqi-v0.1.13-android.apk`，19,440,225 字节）。

## 2026-12-10 同步终态跳过、多商品并发详情池与新版本通知/弹窗升级（Antigravity + Codex）

- **用户需求与确认策略**：
  1. 已签收、已取消、已退款（`OrderStatus.isTerminal`）不再每次重复扫描（含地址、运单号、物流轨迹与商品图）；
  2. 保留手动单平台全量扫描对账，进店自动扫描改用增量模式，每 24 小时自动执行一次全量对账；
  3. 多商品与多平台详情/物流同步改由并发池并行执行，避免单 WebView 串行排队耗时；
  4. 收到新版本时推送系统通知，每次进入 App 自动检查更新，并在进入后直接弹出同风格（Linear Liquid Glass）更新对话框，提供“立即更新 / 立即安装”、“暂不更新”与“不再提醒”。
- **核心改动**：
  - **终态过滤与 24h 全量对账**：`LocalOrderRepository`（`getOrderMissingInfo`、`findOrdersMissingDetails`、`findOrdersForDetailSync`）统一跳过 `isTerminal` 订单；`PlatformAutoSyncWebView` 跳过已知终态重复写库与 `discoveredOrderIds` 入队（`presentOrderNumbers` 仍完整保留以保障全量对账不误删）；`ShoppingHubViewModel.enrichOrder` 自动补全跳过终态；`SyncPolicy` 新增 `isFullReconciliationDue`（24h），`BackgroundOrderSyncManager.onAppResumed` 按平台 `lastReconciledAt` 动态决定 `FULL` 或 `INCREMENTAL`。
  - **多商品并发详情池与 API 提速**：`PlatformAutoSyncWebView` 新增可选 `onDispatchDetailOrders` 回调（默认 `null` 保持仪器测试签名兼容），`BackgroundOrderSyncManager` 接入 `enqueueBatchDetailEnrichment` 将列表扫描产出的待补全订单批量入队并发详情池并按 `order.id` 去重（非阿里平台并发上限提升至 3，淘宝/天猫共享组保持 2 防风控）；`TrackingRequestCoordinator` 默认并发数由 3 提升至 5。
  - **新版本系统通知、后台周期检查与同风格弹窗**：新增 `AppUpdateStore.kt`（含 `AppUpdatePromptPolicy` 忽略版本/通知去重与新版本自动解除旧忽略）、`AppUpdateNotifier.kt`（`app_updates` 渠道与点击跳转 `EXTRA_OPEN_UPDATE_DIALOG`）、`AppUpdateCheckJobService.kt`（原生 `JobScheduler` 联网每 6 小时检查，零新增依赖）、`AppUpdateDialog.kt`（Linear Liquid Glass 同风格弹窗）；`AndroidManifest.xml` 注册 `AppUpdateCheckJobService` 并将 `MainActivity` 设为 `singleTop`；`MainActivity.kt` 改为每次冷启动/`ON_RESUME` 自动检查更新（20s 防抖），开机动画结束后立即弹出更新弹窗，支持下载进度展示与完成后自动拉起安装器。
- **验证（已实测通过）**：
  - `.\gradlew.bat testDebugUnitTest`：**150 / 150 通过**（新增 `AppUpdatePromptPolicyTest`、`SyncPolicyTest` 24h 对账用例，更新 `LocalOrderRepositoryTest` 终态跳过与排序断言）；
  - `.\gradlew.bat assembleDebug compileDebugAndroidTestKotlin`：构建与编译成功；
  - Android Studio AVD `MusicPlus_API37`（`emulator-5554`）上 `.\gradlew.bat connectedDebugAndroidTest`：**40 / 40 通过**（同步更新 `PlatformAutoSyncWebViewInstrumentedTest` 断言验证已签收订单 `TB20261130013` 被跳过）；
  - `git diff --check`：通过（exit 0，仅 Git 工作区 LF/CRLF 提示）。
- **未验证/遗留说明**：真实 GitHub Release 线上新版本推送与真实电商账号网页端多商品并发风控表现未在实机线上环境复测（待后续发版或实机联调时观察）。

## 2026-12-10 v0.1.14 同步与发布（Antigravity）

- 递增版本号至 `v0.1.14`（`versionCode = 15`），同步更新 `app/build.gradle.kts`、`README.md` 与 `.github/workflows/release.yml`，提交 `6ddd8b1` 并推送至 `origin main`。
- GitHub Actions run `48527273995` 耗时 3m46s 全部成功（固定签名证书校验、云端单测与正式签名 APK 构建全部通过）。
- 已发布 GitHub Release：<https://github.com/zs2816248167my-art/gouqi/releases/tag/v0.1.14>（`gouqi-v0.1.14-android.apk`，19,453,077 字节）。

## 2026-12-10 桌面「待取件」小组件与包裹滞留/超期智能预警（Antigravity + Codex）

- **功能概述**（经 Sakura 确认主推方案，零新增第三方依赖）：
  1. **包裹滞留/超期智能预警**：在 `OrderAnalytics.kt` 新增 `OrderAlertType`（`PICKUP_OVERDUE` 待取超期 24h/48h、`SHIPPING_STALLED` 运输滞留 72h/120h、`SHIPMENT_DELAYED` 超时未发 72h/120h）、`OrderAlertSeverity`、`OrderAlert` 与 `detectOrderAlerts`，自动跳过终态与示例订单并按紧急度/类型/时长排序；
  2. **Android 原生桌面小组件**：新增 `PickupWidgetProvider.kt`（含纯 Kotlin `buildPickupWidgetSnapshot`、静态槽位 `RemoteViews`、`ACTION_REFRESH_WIDGET` 刷新广播与点击直达详情 `EXTRA_OPEN_ORDER_ID`）及小组件布局/圆角暗色背景/provider 配置资源，在 `AndroidManifest.xml` 与 `strings.xml` 完成注册；`LocalOrderRepository` 新增可选持久化回调 `onOrdersPersisted`，落库后异步触发小组件更新；
  3. **首页与订单页预警展示 + 详情直达**：`MainActivity.kt` 支持冷启动及 `onNewIntent` 处理 `EXTRA_OPEN_ORDER_ID` 自动切换订单页并弹出对应订单详情；`DashboardWidgets.kt` / `DashboardScreen.kt` 新增可折叠“物流预警”面板 `OrderAlertBoard`；`OrderComponents.kt` / `OrdersScreen.kt` 在风险订单卡片展示琥珀/玫红轻量徽章。
- **验证（已实测通过）**：
  - `.\gradlew.bat testDebugUnitTest`：**157 / 157 通过**（原有 150 项 + 新增 `OrderAlertTest` 7 项，0 失败、0 跳过）；
  - `.\gradlew.bat assembleDebug compileDebugAndroidTestKotlin`：构建与编译成功；
  - Android Studio AVD `MusicPlus_API37`（`emulator-5554`）上 `.\gradlew.bat connectedDebugAndroidTest`：**40 / 40 通过**（0 失败、0 跳过）；
  - 模拟器安装 `app-debug.apk` 后，`dumpsys appwidget` 确认 `PickupWidgetProvider` 已注册、`ACTION_REFRESH_WIDGET` 广播返回 `result=0`、`MainActivity` 启动正常；
  - `git diff --check`：通过（exit 0，仅 Git 工作区 LF/CRLF 提示）。
- **未验证/遗留说明**：未在模拟器桌面手动拖拽放置小组件并实际点击多条真机待取件条目，桌面小组件视觉排版后续可根据真机不同厂商启动器尺寸微调。
- **补充升级（2026-12-10 · Antigravity）**：安装全局 `0kzh/glisse` skill（`~/.agents/skills/glisse`），并按 Sakura 反馈完成多轮迭代定稿为 **4×4 正方形大框 + 1/2/3/4 件自适应 Bento 铺满 + 自动翻页** 的苹果 Liquid Glass 桌面小组件：`widget_pickup_bg.xml`（4 层光学折射/冷青色散背景）+ `widget_pickup_tile_bg.xml`（轻盈圆角玻璃瓦片，每格顶部驿站名、居中现代无衬线等宽数字取件码、底部商品名）；`PickupWidgetProvider.kt` 新增 `mapItemsToBentoSlots`（1 件全屏 28sp、2 件上下宽卡 23sp、3 件上 1 宽卡 + 下 2 方格、4 件 2×2 四宫格，末页余 1/2/3 件同样自动铺满）及按 `appWidgetId` 独立持久化的 `ACTION_PREV_PAGE` / `ACTION_NEXT_PAGE` 翻页广播，`widget_pickup_preview.xml` 绑定至 `pickup_widget_info.xml`；`OrderAlertTest.kt` 补充分页与 Bento 槽位映射单测，`testDebugUnitTest`（159 / 159）与 `assembleDebug` 全部通过（43s）。

## 2026-12-10 v0.1.15 同步与发布（Antigravity + Codex）

- 递增版本号至 `v0.1.15`（`versionCode = 16`），同步更新 `app/build.gradle.kts`、`README.md` 与 `.github/workflows/release.yml`，提交 `afd8bc1` 并推送至 `origin main`。
- GitHub Actions run `48557492859` 耗时 5m13s 全部成功（固定签名证书校验、云端单元测试与正式签名 Release APK 构建全部通过）。
- 已发布 GitHub Release：<https://github.com/zs2816248167my-art/gouqi/releases/tag/v0.1.15>（`gouqi-v0.1.15-android.apk`，19,480,457 字节，SHA-256：`7195ee157d36191610dc12a2cdadca8f41555ed98b4944353f775e105900f2e2`）。

## 2026-12-30 Android 登录保持与同步稳定性（Codex）

- Sakura 已确认首轮 Android 改动。保留原有小程序、服务端与其他项目记忆，无版本升级或发布。
- 模拟器先复现两个故障，空白订单页连续四次触发重登，超时覆盖上次成功同步时间并清除重登状态。已修正，明确的登录提示才累计，加载中、空白和失效回调不计入。安全验证暂停同步并保存具体原因，重新连接后清除。
- 常规 WebView Cookie 保存改为后台串行合并，保留平台原有有效期。修复旧轮询回调干扰、重复状态写入及离线进入占用同步间隔。开启自动同步时，网络异常或无结果超时可补扫一次，离线按 5、15、45 秒间隔检查网络，天猫额外错峰，手动登录或关闭自动同步取消等待。
- 最终验证通过，Gradle --offline testDebugUnitTest、assembleDebug、connectedDebugAndroidTest，单测 160/160，MusicPlus_API37 模拟器 44/44，均无跳过。只读 AVD 模拟已连接但无账号凭据，断网冷启动后恢复网络自动进入京东登录检查，6 次前后台切换及强停后冷启动成功，淘宝安全验证原因保留。git diff --check 通过，仅换行提示。
- 待验证真实账号跨日登录保持、真机帧率、功耗及长时间运行。手动导入 Cookie 仍沿用原同步写入流程。Debug APK 位于 app/build/outputs/apk/debug/app-debug.apk。

## 2026-12-30 Android 手动导入与订单去重（Codex）

- Sakura 确认继续优化手动导入和订单识别速度。范围为 PlatformWebActivity.kt、PlatformWebConfig.kt、PlatformAutoSyncWebView.kt、PlatformAutoSyncWebViewInstrumentedTest.kt 和本文件。未改小程序、服务端、依赖或版本号。
- MusicPlus_API37 只读模拟器上先复现两项问题。重复键和 SameSite 属性导致一项 Cookie 被计为三项，同一笔订单的结构化数据与页面文本互相覆盖缓存导致第二轮重复解析。
- 手动导入复用后台串行线程，过滤属性、同名保留最后一项，按 WebView 可回读的名称和值去重计数。拼多多共享域只写一次。导入期间拒绝重复提交，旧页面的自动检测和手动读取结果失效，关闭后不刷新页面。已提交的后台写入仍会完成。可回读不保证平台登录有效或会话跨日保留。
- 京东等通用订单扫描按订单号比较当轮两路完整内容，有变化时合并解析，保持快照覆盖统计与退款、取消判断。每次扫描独立缓存，退出扫描时释放。拼多多独立的订单扫描流程保持原样。
- 最终执行 Gradle --offline testDebugUnitTest assembleDebug connectedDebugAndroidTest，单测 160/160、MusicPlus_API37 模拟器 48/48 通过，无失败或跳过。京东 20 笔模拟订单四轮分别解析 20、0、2、0 笔，新扫描重新识别全部 20 笔。测试记录的是解析数量，未使用真实账号测端到端耗时或跨日登录。
- git diff --check 通过，仅换行提示。app/build/outputs/apk/debug/app-debug.apk 经 apksigner verify 验证通过，仍为 0.1.15（16）调试版，未发布。

## 2026-12-30 Android 订单读取、地址和图片展示（Codex）

- Sakura 已确认改进 Android 订单采集、合并和显示。保留工作区中既有的导入、会话及同步改动，不修改小程序、服务端、依赖和版本号。
- 初始单测复现分行地址、实付金额和非商品图片误识别。调整网页脚本、WebOrderPageParser、PddPageOrder、详情轮询和 LocalOrderRepository，优先读取实付，补全规格、件数、运单、地址及商品图，保护已有明细。收紧联系方式规则，避免误删“手机支架”等标题。
- OrderComponents、OrderDialogs、ProductThumbnail 按商品件数显示，折叠地址只取可识别行政区，详情提供逐项图片、预览和失败重试。MusicPlus_API37 初轮 26 项网页测试通过。截图复查发现重复显示的缩略图在重试后不同步，已修复并通过 5 项界面测试。正在补充京东表格和拼多多结构化数据回归。
- 补充验证时复现京东结构化完整地址被通用详情二次追加省市区，已在 PlatformOrderPageScript.kt、PddOrderPageScript.kt 共用行政区拼接逻辑，覆盖只有门牌、部分区划和完整地址。另验证京东表格多行合计、拼多多缺省份与无效高清图回退、同收件人地址补全、重复数量标签和包装规格。
- 最终执行 Gradle --offline testDebugUnitTest assembleDebug connectedDebugAndroidTest --continue，XML 核对单测 167/167、只读 MusicPlus_API37 模拟器 53/53，无失败、错误或跳过。已检查 app/build/verification/order-summary.png、order-details.png、order-preview.png，预览重试用纯色测试图。git diff --check 通过。app/build/outputs/apk/debug/app-debug.apk 经 Android Build Tools 35.0.0 apksigner verify 通过，0.1.15（16）调试版，未发布。
- 限制与待办：本地页面与模拟数据验证，未用真实电商账号验证线上页面、图片防盗链和实际同步耗时。详情按已有商品明细逐项展示，平台若只提供汇总记录，不猜测每件商品的图片或规格。折叠卡片遇到无法可靠识别省级前缀的地址时省略摘要，原内容仍可在详情查看。

## 2026-12-30 Android 重复同步与临时订单查找优化（Codex）

- Sakura 要求继续优化。本轮沿用 Android 订单同步方向，业务代码仅局部调整 `LocalOrderRepository.kt`，保留既有改动、导入统计口径和订单匹配规则，未改依赖、版本号、小程序或服务端。
- 修复重复导入相同订单仍重写整个文件、触发小组件刷新回调的问题。合并后的订单和账号归属、本地标记、删除记录均无变化才跳过保存。写入失败时在当前仓储实例中保留待保存标记，后续有效导入可重试。按原顺序只查找 TRACK 和 AUTO 临时单，合并后移除，同批新增临时单也参与后续匹配。
- 用 20 笔模拟京东订单进行 6 轮导入，JVM 保存和刷新回调均从 6 次降至 3 次。MusicPlus_API37 只读模拟器用独立 JSON 文件复验改后结果，仅首次、规格变化和账号变化时写入，每轮重新加载均保留 20 笔。另验证账号切换、本地订单保护、删除后恢复和临时文件写入失败后的补写。新旧临时单查找逻辑用固定种子混合订单比对 480 批、5,760 行，导入结果及仓储快照逐批相同。
- 模拟器上交替运行查找优化前后两版调试 APK，各做两轮，每轮预热 7 次、抽样 15 次。共 4,000 笔、每批重复导入 100 笔、无临时单时，本地导入耗时中位数从 82.1 和 83.5 毫秒降至 15.1 和 15.5 毫秒。共 100 笔、每批 20 笔时差异较小。该测试使用模拟订单和内存写入回调，不含联网或页面加载时间。
- 最终验证通过。Gradle 离线运行 testDebugUnitTest 167/167、connectedDebugAndroidTest 53/53（Android 17 / API 37），无失败或跳过。assembleDebug、assembleDebugAndroidTest、apksigner verify、git diff --check 通过。调试包 `app/build/outputs/apk/debug/app-debug.apk` 仍为 0.1.15（16），未发布。
- 未验证真实账号端到端同步耗时和真机功耗。本轮专项对比使用临时测试程序，未修改项目测试文件。后续若扩展多商品明细采集及 CSV 往返，先列出多文件方案交 Sakura 确认。

## 2026-12-30 Android v0.1.16 发布（Codex）

- Sakura 确认仅同步并发布 Android。版本号更新为 `0.1.16`（`versionCode = 17`），README 安装示例与 GitHub Actions 发布说明同步更新。
- 本版包含 Android 登录保持、断网补扫、手动导入 Cookie、订单解析与写入去重，以及地址和商品图片展示改进。
- 对 `0.1.16` 执行 Gradle 离线验证。单元测试 167 项和 Android Studio AVD `MusicPlus_API37` 仪器测试 53 项全部通过，`assembleDebug` 构建成功，核对调试包版本号为 `0.1.16`（17）。`git diff --check` 通过。
- 模拟器使用本地页面和模拟订单。真实电商账号跨日登录及线上订单同步尚未复测。
- Android 发布提交 `f7ffd11` 已推送至 GitHub `main`。GitHub Actions [52720865021](https://github.com/zs2816248167my-art/gouqi/actions/runs/52720865021) 通过云端单测、固定签名校验和正式包构建，并创建 [v0.1.16 正式版](https://github.com/zs2816248167my-art/gouqi/releases/tag/v0.1.16)。
- 下载 `gouqi-v0.1.16-android.apk` 后核对包名、版本号及证书，签名与既有正式版一致。APK 大小为 19,501,289 字节，SHA-256 为 `d2fb04a155fc1cd707cf0a096667427f9a2bb902cd7770802f795e4e89264144`，与 GitHub 提供的校验值一致。
