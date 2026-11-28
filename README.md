# 购齐

购齐是一款 Jetpack Compose Android 应用，用来汇总京东、拼多多、淘宝、天猫和抖音商城的订单、取件码与实时快递轨迹。

当前版本采用**三轨融合方案**获取订单与物流信息：
1. **免登录下单即刻自动导入（无障碍 + 通知联动）**：在设置页开启“购齐下单即刻自动导入”无障碍服务后，支持在淘宝、天猫、京东、拼多多、抖音商城的确认订单页暂存商品/规格/金额，并在微信支付、支付宝或平台收银台付款完成的瞬间自动写入本机“待发货”订单；后续查看订单详情或收到发货通知时自动补齐正式单号与运单号，无需在购齐内二次登录。
2. **网页结构化自动同步**：支持京东、拼多多、淘宝、天猫、抖音商城内置网页登录，登录后自动滚动识别商品名称、规格、数量、金额、状态和运单号并自动导入本地；已连接的平台支持回到应用后自动增量同步（3 分钟冷却防重）或手动“立即同步”。
3. **系统通知监听 + 剪切板/短信智能识别 + 实时查件**：通过 `NotificationListenerService`（免 Root）与剪切板/粘贴文本自动捕获抖音商城、淘宝、京东、拼多多、菜鸟、丰巢、顺丰及快递短信中的**运单号、承运商与取件码**；首页置顶展示“待取件 · 取件码”卡片，并支持配置快递100 / 快递鸟 API 或内置网页实时查询在途轨迹。

所有数据以 JSON 文件保存在设备本地（兼容旧版 `SharedPreferences` 自动迁移），不上传任何第三方服务器；示例数据会标记为“示例”，可在设置页移除。

## 下载安装（Android 手机）

前往 [GitHub Releases](https://github.com/zs2816248167my-art/gouqi/releases/latest) 下载最新正式安装包（如 `gouqi-v0.1.1-android.apk`，应用包名 `io.github.zs2816248167myart.gouqi`），在安卓手机（Android 8.0 / API 26 及以上）直接安装使用。

> **国产手机侧载提示**：开源自签名包尚未完成各大厂商开放平台实名认领时，小米澎湃 OS / 华为等系统安装器会提示“未验证应用 / 签名来源不明”。安装时点击 **「仍然安装」**；若开启了“增强防护”，点击右上角 **「⋮」→「单次安装授权」** 即可完成安装。

## 固定正式签名配置

- **本地构建**：复制 [signing.properties.example](signing.properties.example) 为 `signing.properties` 并填入你的 `.jks` 路径与密码（已被 `.gitignore` 忽略，切勿提交到仓库）。
- **GitHub Actions 自动发版**：在仓库 **Settings → Secrets and variables → Actions** 中配置以下 4 个 Secrets 后，云端打包将固定使用同一把证书（新版本可直接在手机覆盖升级安装）：
  - `ANDROID_KEYSTORE_BASE64`（`.jks` 文件的 Base64 编码）
  - `ANDROID_STORE_PASSWORD`
  - `ANDROID_KEY_ALIAS`
  - `ANDROID_KEY_PASSWORD`

## 运行

使用 Android Studio 打开项目，或在 Windows 终端运行：

```powershell
.\gradlew.bat :app:installDebug
```

运行单元测试：

```powershell
.\gradlew.bat testDebugUnitTest
```

项目使用 Android SDK 35、Java 17 和 Jetpack Compose。

## 导入与导出订单

在应用的“设置”页面选择订单 CSV 文件，或导出已有真实订单为 CSV、导出导入模板。导入文件使用 UTF-8 编码，平台、订单号、商品名称、金额和下单时间为必填列；支持可选列 `variant`（规格）、`quantity`（数量）、`pickupCode`（取件码）、`pickupStation`（驿站/自提柜）及物流时间线字段。

```csv
platform,orderId,title,amount,status,createdAt,carrier,trackingNo,event,location,eventAt
京东,JD-001,无线耳机,299.00,运输中,2026-11-24 10:30:00,京东物流,JD1234567890,包裹已发出,杭州,2026-11-24 16:20:00
```

## 平台与快递接入说明

- **京东 / 淘宝 / 天猫 / 拼多多**：在设置页点击对应平台“登录并自动同步”，登录完成并进入订单列表页后自动滚动读取并导入，不再需要手动点击“确认导入”。
- **抖音商城**：由于抖音对普通消费者未开放独立网页版订单中心，建议在设置页开启**“通知使用权”**（或使用首页“识别剪切板快递”/“粘贴识别”），收到抖音发货或驿站取件通知时即可自动同步并展示取件码。
- **实时查件**：未配置快递100 / 快递鸟 Key 时，在订单详情点击“实时查件”会自动打开内置快递100网页查询对应运单号；配置后支持一键批量刷新全部在途包裹轨迹。

## 开源许可证

本项目基于 [MIT License](LICENSE) 开源。
