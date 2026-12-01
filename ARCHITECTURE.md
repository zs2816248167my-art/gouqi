# 架构说明

## 当前实现

- `data/model`：
  - `Models.kt` 定义平台、订单、订单状态、排序选项、承运信息（含 `pickupCode` / `pickupStation` / `displayCarrier`）、物流节点及金额解析辅助方法 `parseYuanToFenOrNull`。
  - `OrderAnalytics.kt` 提供纯 Kotlin 搜索过滤（涵盖取件码/驿站/单号/规格）、多维排序、Dashboard 驾驶舱核心指标（近 7/30 天支出、笔均单价、履约率、待取件列表、全量及真实平台消费占比）。
- `data/importer/OrderCsvImporter`：负责 CSV 解析、中文列名映射（含 `variant`/`quantity`/`pickupCode`/`pickupStation`）、重复订单合并、物流时间线拼接，以及标准 UTF-8 CSV 导出。
- `data/repository/LocalOrderRepository`：在应用私有目录 `filesDir/orders_v1.json` 中原子持久化订单（首次自动从旧版 `SharedPreferences` 迁移，单笔容错解码），支持 CSV 导入合并、单笔保存、快捷状态更新、快递轨迹刷新 (`updateOrderShipment`) 及通知/短信包裹合并 (`upsertCapturedParcel`)。同文件保存网页来源、账号归属和已删除订单墓碑，防止旧通知将平台删除订单重新插入；`snapshotOrders()` 可等待初始加载完成后返回真实仓储快照。
- `data/integration`：
  - `PlatformOrderPageScript.kt` / `PddOrderPageScript.kt`：为京东、淘宝、天猫、拼多多、抖音提供结构化 DOM/JS 状态提取脚本与通用兜底。
  - `WebSyncPayloadDecoder.kt`：统一解析前后台 WebView 注入脚本返回的 JSON 载荷、结构化订单及拼多多块列表。
  - `WebOrderPageParser.kt`：优先使用结构化字段 (`parseCombined`)，并加固纯文本标题评分与过滤，避免裸数字订单号被误识为商品名称。
  - `PlatformSessionStore.kt`：统一管理 5 个平台的连接态、最近同步时间与后台同步间隔配置。
- `data/capture` & `service/OrderAccessibilityService`：
  - `CheckoutCaptureEngine.kt`：三段式无障碍与通知联动捕获状态机（确认订单页 5 分钟 TTL 预捕获、微信/支付宝/电商支付成功页与支付通知双信号即刻落库、电商订单详情页单号与物流补全，含微信非支付聊天隐私硬过滤与 90 秒幂等防重）。
  - `AccessibilityCaptureStore.kt`：持久化无障碍即刻导入开关、系统无障碍服务状态检测与累计/最近捕获记录。
  - `OrderAccessibilityService.kt`：监听主流购物与支付软件窗口变化，300ms 防抖提取屏幕文本后写入 `LocalOrderRepository` 并推送即时本地提醒通知。
- `data/tracking` & `service/`：
  - `ExpressCarrierDetector.kt`：按快递名或单号前缀自动识别顺丰/京东/中通/圆通/申通/韵达/极兔/邮政/德邦等承运商与快递100/快递鸟编码。
  - `ParcelMessageParser.kt`：纯 Kotlin 解析抖音商城/淘宝/京东/拼多多/菜鸟/丰巢/短信通知中的运单号、取件码、驿站与商品摘要，并过滤普通登录验证码。
  - `OrderNotificationListenerService.kt`：系统 `NotificationListenerService` 实现，本地后台捕获快递与电商通知并合并到本地仓库。
  - `ExpressTrackingClient.kt` & `ExpressTrackingConfigStore.kt`：支持快递100与快递鸟 MD5/Base64 签名请求及物流时间线解析。
  - `TrackingRefreshCoordinator.kt`：筛选并优先刷新待签收订单，通过协程信号量将自动和手动物流刷新的 API 请求限制为最多 3 并发，并共享相同配置、承运商和运单的进行中查询。设置页的接口配置测试使用独立调用。`ParcelMessageParser.resolveShipmentStatus()` 统一区分驿站代收和本人签收，供网页、通知、CSV 与 API 合并使用。
- `ui/`：
  - `ShoppingHubViewModel.kt`：通过 `Dispatchers.Default` 后台流预计算 Dashboard 指标与各页面过滤排序列表，减轻主线程重组负担。
  - `MainActivity.kt`：响应式 Dashboard 导航外壳（宽屏 `NavigationRail` 侧栏 + 窄屏 `NavigationBar` 底栏，支持实时角标提示与 Edge-to-Edge）。
  - `components/`：`DashboardWidgets.kt`（驾驶舱主横幅、Bento KPI 四宫格、待取件看板、Canvas 平台占比圆环图、履约分段条与快捷操作矩阵）、`OrderComponents.kt`（订单卡片与筛选芯片）、`OrderDialogs.kt`（详情与编辑弹窗）、`ProductThumbnail.kt`（按字节容量管理的内存+磁盘缩略图缓存与并发去重）。
  - `screens/`：`DashboardScreen`（总览驾驶舱）、`OrdersScreen`（双列自适应订单工作台）、`SettingsScreen`（同步矩阵与系统控制中心）。

## 网页与自动同步流程

`PlatformWebActivity` 负责一次性登录授权（开启 `PlatformOrderPageScript.NETWORK_HOOK_SCRIPT` 与 `PlatformWebConfig` 跨端跳转拦截）。当检测到任意平台已登录（即便登录后跳转到首页或个人中心，也会自动导航到订单页或通过认证 Cookie 确认），立即保存连接态、写入当前可见订单并关闭网页，将后续同步交由后台执行。

同步由进程级 `BackgroundOrderSyncManager` 驱动无头 `PlatformAutoSyncWebView`；当前以进入应用、返回前台及手动操作作为网页扫描入口，周期循环保持关闭，通知监听只合并本地捕获的信息。有效前台恢复事件以 10 秒防抖触发完整列表扫描，同时 `ShoppingHubViewModel` 从仓储快照并行刷新活跃运单，不等待列表扫描完成。接口结果逐笔落盘，失败后仍可从平台网页补全；单笔网页详情使用独立工作池，每平台最多 2 笔，淘宝和天猫共享 2 个名额。列表 worker 原有的详情补全不计入该池，因此该数字不代表所有 WebView 的总并发上限。

完整扫描累计全部存在的订单号，包含被状态过滤或暂不能完整解析的订单。传统整页翻页继续使用同轮扫描状态；列表导入与删除对账按同一队列执行。只有 `PlatformSnapshotEvidence` 同时满足已认证、稳定账号、全部订单范围、明确末页、无截断、无解析或处理失败时，才对该账号网页来源订单执行删除。账号标识从稳定用户 Cookie 派生 SHA-256 摘要，不保存原始账号 Cookie 到订单文件。旧版未记录来源的历史订单不会仅因本轮缺失被删除，需在平台再次出现后重新建立归属。

`data/integration/PlatformIntegration.kt` 保留官方 API 能力目录（可在控制中心查看）和 `PlatformConnector` 插件边界，供未来接入自有 OAuth 服务端时扩展。
