# Kimi API（改进版）

把 Kimi 网页版包装成本地 **OpenAI 兼容 API** 的 Android 网关。本项目根据对 `KimiApi-release.apk`（`dev.kimi2api` 1.0.0）的逆向分析，重新实现并修复了原版的关键缺陷。

> ⚠️ 免责声明：本项目依赖对 kimi.com 网页的自动化（WebView 注入 + DOM 抓取），并非 Kimi 官方 API。使用可能违反 Kimi 服务条款并导致账号风控，请自行评估风险。请勿用于生产或商业用途。

## 与原版的区别（为什么要重做）

逆向中发现原版存在一个导致「一发消息就闪退/卡死」的链路，本版已修复：

| 问题 | 原版 | 本版 |
|---|---|---|
| 隐藏 WebView 挂载 | `WindowManager.addView(1×1, TYPE_APPLICATION_OVERLAY)`，后台服务无悬浮窗权限时抛异常被吞，`webView` 为 null 或永不 ready | 用 Application Context 创建 detached WebView，不依赖悬浮窗权限 |
| 线程安全 | 任意线程操作 WebView | 严格主线程创建与调用 |
| 就绪等待 | 无超时、无失败回调，首条请求可能阻塞 180 秒或 NPE | 显式状态机 + `CountDownLatch` + 超时/异常明确回 500 |
| 多账号轮询 | `pollIndex()`/`tokenValid()` 从未被调用，纯摆设 | `AccountStore.nextAvailable()` 真正轮询，token 刷新有实现 |
| 鉴权 | API Key 留空即放行 | Key 不能为空，默认随机生成 |
| 监听地址 | 硬编码 `0.0.0.0`，局域网任意人可用你的会话 | 默认 `127.0.0.1`，可选开局域网 |
| 数据安全 | `allowBackup=true`，token 可被 `adb backup` 导出 | `allowBackup=false` |
| JS Bridge | `addJavascriptInterface` 暴露给网页 | 去除 JS Bridge，UI 用原生控件 |

## 功能

- `GET /v1/models`
- `POST /v1/chat/completions`（支持 `stream=true` SSE 流式）
- `GET /health`
- `Authorization: Bearer <API Key>` 鉴权
- 账号管理：一键登录抓取 refresh_token、手动添加、测试、删除、轮询
- 前台服务保活 + 开机自启（可选）

## 构建

GitHub Actions 会自动编译：推送到 `main`/`master` 或手动触发 `workflow_dispatch`，产物在 Artifacts 里下载 `kimi-api-release`。

本地构建：

```bash
./gradlew assembleRelease
# 输出：app/build/outputs/apk/release/app-release-unsigned.apk（未签名）
```

需要 Android SDK（compileSdk 34）与 JDK 17。

## 使用

1. 安装 APK，打开 App。
2. 在「账号管理」登录 Kimi 或手动粘贴 refresh_token。
3. 「启动/重启」开启网关。
4. 在 OpenAI 客户端里设置：
   - Base URL：`http://手机IP:9980/v1`（默认仅本机；如需局域网在设置里打开）
   - API Key：设置页显示的 Key

## 目录结构

```
app/src/main/java/dev/kimi2api/
├── App.kt                 应用入口
├── GatewayService.kt      前台服务
├── BootReceiver.kt        开机自启
├── engine/KimiEngine.kt   网页自动化引擎（核心，修复闪退）
├── kimi/KimiClient.kt     对话客户端 + token 刷新 + 轮询
├── kimi/KimiAccount.kt    账号模型
├── store/                 设置/账号持久化
├── http/                  HTTP 网关（ServerSocket 实现）
├── ui/                    原生界面
└── util/Logger.kt         日志
```
