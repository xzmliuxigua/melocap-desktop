# 小红书与视频号/自定义流录制 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 为西瓜录制 PC 桌面端接入「小红书（Xiaohongshu）」直播解析录制与「微信视频号 / 自定义流（Channels/Custom）」录制能力，使软件全面支持 B站、抖音、虎牙、斗鱼、快手、小红书、视频号七大直播录制通道。

**Architecture:** 继承现有的 `LivePlatform` 契约，新增 `XiaohongshuPlatform`（支持 `xhslink.com` 短链解析、重定向还原、直播分享 API 取流）与 `ChannelsPlatform`（支持微信视频号嗅探流地址与通用 HTTP-FLV 外部直链录制）。将新平台注册进 `Platforms`、`PlatformBrand` 和录制工作流。

**Tech Stack:** Kotlin 2.0.21 / OkHttp 5.5 / Compose Multiplatform Desktop / JUnit4

**Spec:**
- 小红书分享流协议：`xhslink.com` 重定向解析 → `redelight.cn/api/sns/red/live/app/v1/ecology/outside/share_info?room_id={roomId}`
- 视频号/自定义流协议：支持输入直接推流地址（HTTP-FLV / M3U8），探测连通性并接入 `FlvRecorder` 顺序录制与 GOP 对齐

## Global Constraints

- JDK 必须使用：`$env:JAVA_HOME="E:/AI/toolchain/jdk"`（本机无全局 JDK）
- 保持单元测试基线：目前 355 passed（0 failed, 0 skipped），任务完成后必须保持 **355 + 新增测试全通，0 failed, 0 skipped**
- 纯函数与网络层分离：URL 解析、JSON 数据提取必须作为独立无网络依赖的纯函数（`XiaohongshuParse.kt`、`ChannelsParse.kt`），并有独立单元测试覆盖各种异常与边界格式
- UI 交互无闪烁：遵循之前的经验，不得引入 Hover 补间动画或有透明黑色通道的色彩插值
- 异常安全：解析失败必须抛出清晰的错误文案（如「主播当前未开播」、「无法解析该小红书链接」），不得静默崩溃

## Review Focus

1. **小红书短链重定向解析**：输入 `http://xhslink.com/...`、`https://xhslink.com/...` 或完整落地页 `https://www.xiaohongshu.com/hina/livestream/...` 都能正确提取出 `roomId`。
2. **小红书未开播/已下播处理**：当主播已下播或接口返回错误码时，优雅返回 `LiveState.Offline`，不会导致录制循环卡死。
3. **视频号嗅探直链提取**：输入带复杂鉴权参数的视频号 FLV/M3U8 直播地址时，能够正确提取出合法 `roomId` 并保留完整请求签名 URL。
4. **自定义流地址格式校验**：输入非 HTTP/HTTPS 协议或非法文本时，在 `normalizeRoomId` 阶段拦截并提示，不将脏数据注入录制引擎。
5. **UI 平台徽标与筛选对齐**：媒体库、主播卡片、添加弹窗中新增的两个平台有明确的品牌色彩（小红书红色 `#FF2442`，视频号绿色 `#07C160`）和文字标识。

---

## 任务拆解与实施步骤

### Task 1: 平台枚举与色彩品牌扩展 (`PlatformId` & `PlatformBrand`)

**Files:**
- Modify: `app/src/main/kotlin/com/liverec/desktop/platform/LivePlatform.kt:5-16`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/theme/PlatformBrand.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/components/PlatformBadge.kt`
- Test: `app/src/test/kotlin/com/liverec/desktop/platform/PlatformEnumTest.kt`

**Interfaces:**
- Consumes: `PlatformId`
- Produces: `PlatformId.XIAOHONGSHU`, `PlatformId.CHANNELS`，及其对应的显示名、键名与品牌主色

- [ ] **Step 1: 编写测试验证平台枚举定义与键名唯一性**
  - 创建 `PlatformEnumTest.kt`，断言 `PlatformId.entries` 包含 `XIAOHONGSHU` 和 `CHANNELS`，且 `fromKey` 能双向正确反查。

- [ ] **Step 2: 运行测试验证失败**
  - 运行: `$env:JAVA_HOME="E:/AI/toolchain/jdk"; .\gradlew test --tests com.liverec.desktop.platform.PlatformEnumTest`
  - 期望: 编译失败或测试失败（枚举尚未包含这两个字段）。

- [ ] **Step 3: 在 `LivePlatform.kt`、`PlatformBrand.kt`、`PlatformBadge.kt` 补充实现**
  - `PlatformId` 添加 `XIAOHONGSHU("小红书", "xiaohongshu")`、`CHANNELS("视频号", "channels")`；
  - `PlatformBrand` 添加品牌色（小红书 `Color(0xFFFF2442)`，视频号 `Color(0xFF07C160)`）。

- [ ] **Step 4: 运行测试验证通过**
  - 运行: `$env:JAVA_HOME="E:/AI/toolchain/jdk"; .\gradlew test --tests com.liverec.desktop.platform.PlatformEnumTest`
  - 期望: PASS。

- [ ] **Step 5: 提交代码**
  - `git add app/src/main/kotlin/com/liverec/desktop/platform/LivePlatform.kt app/src/main/kotlin/com/liverec/desktop/ui/theme/PlatformBrand.kt app/src/main/kotlin/com/liverec/desktop/ui/components/PlatformBadge.kt app/src/test/kotlin/com/liverec/desktop/platform/PlatformEnumTest.kt`
  - `git commit -m "feat(platform): 扩展 PlatformId 新增小红书与视频号枚举与品牌契约"`

---

### Task 2: 小红书纯函数解析引擎与单元测试 (`XiaohongshuParse.kt`)

**Files:**
- Create: `app/src/main/kotlin/com/liverec/desktop/platform/xiaohongshu/XiaohongshuParse.kt`
- Create: `app/src/test/kotlin/com/liverec/desktop/platform/xiaohongshu/XiaohongshuParseTest.kt`

**Interfaces:**
- Produces:
  - `extractXhsRoomId(input: String): String?`
  - `buildXhsShareInfoUrl(roomId: String): String`
  - `parseXhsStreamInfo(jsonText: String, roomId: String): StreamInfo?`
  - `isXhsLink(input: String): Boolean`

- [ ] **Step 1: 编写 `XiaohongshuParseTest` 测试用例**
  - 测试短链识别（`http://xhslink.com/a/ABCDE`）；
  - 测试完整落地页 URL 提取 `roomId`（`/hina/livestream/65b1234abcd`）；
  - 测试纯数字/字母 ID 提取；
  - 测试合法直播中 JSON 报文提取流地址（FLV / M3U8）、主播昵称与房间标题；
  - 测试未开播或限流/异常 JSON 返回 null 或抛出明确异常。

- [ ] **Step 2: 运行测试验证失败**
  - 运行: `$env:JAVA_HOME="E:/AI/toolchain/jdk"; .\gradlew test --tests com.liverec.desktop.platform.xiaohongshu.XiaohongshuParseTest`
  - 期望: FAIL（函数未实现）。

- [ ] **Step 3: 在 `XiaohongshuParse.kt` 中实现解析逻辑**
  - 使用正则解析 URL 中的 `room_id` / `livestream/([^/?#]+)`；
  - 实现基于 `org.json.JSONObject` 的流信息与主播名解析。

- [ ] **Step 4: 运行测试验证通过**
  - 运行: `$env:JAVA_HOME="E:/AI/toolchain/jdk"; .\gradlew test --tests com.liverec.desktop.platform.xiaohongshu.XiaohongshuParseTest`
  - 期望: PASS。

- [ ] **Step 5: 提交代码**
  - `git add app/src/main/kotlin/com/liverec/desktop/platform/xiaohongshu/XiaohongshuParse.kt app/src/test/kotlin/com/liverec/desktop/platform/xiaohongshu/XiaohongshuParseTest.kt`
  - `git commit -m "feat(xiaohongshu): 实现小红书直播链接提取与流元数据解析纯函数"`

---

### Task 3: 小红书平台服务实现 (`XiaohongshuPlatform.kt`)

**Files:**
- Create: `app/src/main/kotlin/com/liverec/desktop/platform/xiaohongshu/XiaohongshuPlatform.kt`
- Test: `app/src/test/kotlin/com/liverec/desktop/platform/xiaohongshu/XiaohongshuPlatformTest.kt`

**Interfaces:**
- Implements: `LivePlatform`
- Consumes: `XiaohongshuParse.kt`, `Http.client`

- [ ] **Step 1: 编写 `XiaohongshuPlatformTest` 测试用例**
  - 使用 MockWebServer 或注入 client 测试短链重定向跟随；
  - 测试 `checkLive` 和 `resolveStream` 的成功与错误分支映射。

- [ ] **Step 2: 运行测试验证失败**
  - 运行: `$env:JAVA_HOME="E:/AI/toolchain/jdk"; .\gradlew test --tests com.liverec.desktop.platform.xiaohongshu.XiaohongshuPlatformTest`
  - 期望: FAIL。

- [ ] **Step 3: 实现 `XiaohongshuPlatform.kt`**
  - 若输入为 `xhslink.com`，执行无重定向 HEAD/GET 取 `Location` 头定位真实 URL；
  - 请求 `redelight.cn/api/sns/red/live/app/v1/ecology/outside/share_info?room_id=$roomId`；
  - 映射为 `LiveState.Living`、`LiveState.Offline` 与 `StreamInfo`。

- [ ] **Step 4: 运行测试验证通过**
  - 运行: `$env:JAVA_HOME="E:/AI/toolchain/jdk"; .\gradlew test --tests com.liverec.desktop.platform.xiaohongshu.XiaohongshuPlatformTest`
  - 期望: PASS。

- [ ] **Step 5: 提交代码**
  - `git add app/src/main/kotlin/com/liverec/desktop/platform/xiaohongshu/XiaohongshuPlatform.kt app/src/test/kotlin/com/liverec/desktop/platform/xiaohongshu/XiaohongshuPlatformTest.kt`
  - `git commit -m "feat(xiaohongshu): 实现 XiaohongshuPlatform 接入平台取流接口"`

---

### Task 4: 视频号 / 自定义流解析与平台服务实现 (`ChannelsPlatform.kt`)

**Files:**
- Create: `app/src/main/kotlin/com/liverec/desktop/platform/channels/ChannelsPlatform.kt`
- Create: `app/src/test/kotlin/com/liverec/desktop/platform/channels/ChannelsPlatformTest.kt`

**Interfaces:**
- Implements: `LivePlatform`
- Produces: `ChannelsPlatform` 支持输入任意 HTTP/HTTPS 直播流地址（特别优化微信视频号 finder 域名）并直接挂载录制

- [ ] **Step 1: 编写 `ChannelsPlatformTest` 测试用例**
  - 测试各种网络直播直链合法性校验（HTTP/HTTPS、带参数的 FLV、M3U8）；
  - 测试非法字符或非 HTTP 输入被拒绝；
  - 测试生成的 `roomId` 和 `StreamInfo` 格式。

- [ ] **Step 2: 运行测试验证失败**
  - 运行: `$env:JAVA_HOME="E:/AI/toolchain/jdk"; .\gradlew test --tests com.liverec.desktop.platform.channels.ChannelsPlatformTest`
  - 期望: FAIL。

- [ ] **Step 3: 实现 `ChannelsPlatform.kt`**
  - `normalizeRoomId(input)`：校验是否为标准 HTTP/HTTPS 链接，若为视频号嗅探流提取特征唯一 ID，同时支持原样流地址透传；
  - `checkLive(roomId)`：执行轻量级探针检测流连通性；
  - `resolveStream(roomId)`：返回完整可录制推流地址与对应媒体格式（FLV / TS）。

- [ ] **Step 4: 运行测试验证通过**
  - 运行: `$env:JAVA_HOME="E:/AI/toolchain/jdk"; .\gradlew test --tests com.liverec.desktop.platform.channels.ChannelsPlatformTest`
  - 期望: PASS。

- [ ] **Step 5: 提交代码**
  - `git add app/src/main/kotlin/com/liverec/desktop/platform/channels/ChannelsPlatform.kt app/src/test/kotlin/com/liverec/desktop/platform/channels/ChannelsPlatformTest.kt`
  - `git commit -m "feat(channels): 实现视频号与自定义流地址取流服务与连通性探针"`

---

### Task 5: 平台注册与 UI 弹窗适配 (`Platforms.kt` & Dialogs)

**Files:**
- Modify: `app/src/main/kotlin/com/liverec/desktop/platform/Platforms.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/components/AddStreamerDialog.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/components/ManualRecordDialog.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/components/EditStreamerDialog.kt`

**Interfaces:**
- Consumes: `Platforms.available`, `PlatformId.XIAOHONGSHU`, `PlatformId.CHANNELS`
- Produces: 用户可在「添加主播」和「手动录制」下拉列表中直接选择「小红书」和「视频号/自定义」，并显示贴心的占位符提示

- [ ] **Step 1: 在 `Platforms.kt` 中注册新平台**
  - 注册 `XiaohongshuPlatform` 与 `ChannelsPlatform` 到 `available` 列表；
  - 适配 `Platforms.get(id)`。

- [ ] **Step 2: 更新 Dialog 中的占位符与帮助提示**
  - 在 `AddStreamerDialog` 和 `ManualRecordDialog` 中，根据当前选中的 `selectedPlatform` 动态展示专属提示：
    - 快手：`"例如 5529681094 或 live.kuaishou.com/u/xxx"`
    - 小红书：`"例如 xhslink.com 短链或 xiaohongshu.com 直播链接"`
    - 视频号：`"粘贴微信视频号嗅探直链或任意 HTTP(S) FLV/M3U8 网址"`

- [ ] **Step 3: 运行全量单元测试**
  - 运行: `$env:JAVA_HOME="E:/AI/toolchain/jdk"; .\gradlew test`
  - 期望: 全量通过（355 + 新增测试用例），0 失败，0 跳过。

- [ ] **Step 4: 提交代码**
  - `git add app/src/main/kotlin/com/liverec/desktop/platform/Platforms.kt app/src/main/kotlin/com/liverec/desktop/ui/components/AddStreamerDialog.kt app/src/main/kotlin/com/liverec/desktop/ui/components/ManualRecordDialog.kt app/src/main/kotlin/com/liverec/desktop/ui/components/EditStreamerDialog.kt`
  - `git commit -m "feat(ui): 在平台注册表与录制弹窗中完整接入小红书与视频号"`

---

### Task 6: 全量回归、重新打包与验证

- [ ] **Step 1: 强制重跑全套测试验证**
  - 运行: `$env:JAVA_HOME="E:/AI/toolchain/jdk"; .\gradlew test --rerun-tasks`
  - 期望: 所有测试 100% 绿色。

- [ ] **Step 2: 全量打包独立 UberJar**
  - 运行: `$env:JAVA_HOME="E:/AI/toolchain/jdk"; .\gradlew packageUberJarForCurrentOS --rerun-tasks`
  - 期望: 成功生成 `app/build/compose/jars/LiveRecDesktop-windows-x64-1.0.0.jar`。

- [ ] **Step 3: 更新项目记忆与 AGENTS 契约**
  - 更新 `C:\Users\xzm\.claude\projects\E--AI-\memory\liverec-desktop-project.md`
  - 更新 `E:\AI！\AGENTS.md` 中的支持平台矩阵。
  - 提交更新记录。
