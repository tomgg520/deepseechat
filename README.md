# DeepChat

一个**只用你自己的 DeepSeek API Key** 就能聊天的安卓客户端。

- 填 Key 即用，没有注册、没有账号、没有服务端中转：请求从手机直接发往 `api.deepseek.com`。
- 模型可切换：**DeepSeek 4.1 Flash**（快） / **DeepSeek 4 Pro**（强）。
- 「**联网**」和「**深度思考**」两个开关可以随时独立开关，即刻生效。
- 支持**安卓 7.0（API 24）**及以上，为老手机做了性能取舍。

---

## 一、当前这台电脑构建不出 APK 的原因

这个工程是在一台**没有安卓开发环境**的机器上写的，实测结果：

| 需要的东西 | 实际情况 |
| --- | --- |
| Android SDK | 未安装（`%LOCALAPPDATA%\Android`、`C:\Program Files\Android` 都不存在） |
| JDK 17（AGP 8 要求） | 只有 JRE 1.8，连 `javac` 都没有 |
| Gradle | 未安装 |
| 外网 | 到 `dl.google.com`、`api.adoptium.net`、清华镜像全部超时，无法下载 SDK / Gradle |

所以**这里没有、也无法生成 APK 文件**。源码本身是完整的，按下面任一方式即可得到 `DeepChat-1.0.0.apk`。

## 二、三种构建方式

### 方式 A：GitHub Actions（不需要本地装任何东西，推荐）

1. 新建一个 GitHub 仓库，把本目录（`DeepChat/`）里的内容推到仓库根目录。
2. `.github/workflows/build.yml` 已经写好：推上去就会自动跑，用的是 JDK 17 + Gradle 8.7 + 云端 Android SDK。
3. 等 Actions 跑完，在该次运行的 **Artifacts** 里下载 `deepchat-apk`，解压即得到 `app-release.apk`。
4. 传到手机上点击安装（需要在系统里允许「安装未知来源应用」）。

也可以在仓库的 **Actions → Build APK → Run workflow** 手动触发。

### 方式 B：Android Studio

1. Android Studio 打开 `DeepChat` 目录，等待 Gradle 同步（会自动补上下载 Gradle 与 SDK）。
2. 菜单 **Build → Build Bundle(s)/APK(s) → Build APK(s)**。
3. 产物在 `app/build/outputs/apk/debug/app-debug.apk`。

### 方式 C：命令行（本机已装 Android SDK + JDK 17）

```bash
# 在 DeepChat 目录下
gradle assembleRelease      # 或先 gradle wrapper 再用 ./gradlew
```

产物：`app/build/outputs/apk/release/app-release.apk`。

> release 包故意**不混淆**，并复用了 debug 签名，这样不配置签名也能直接产出可安装的 APK。要上架请自行配置正式签名。

### 方式 D：一键脚本（本机什么都不用装）

如果连 Android Studio 都不想装，用工程根目录里的 `build-apk.ps1`：它会自己下载 JDK 17、Android SDK（platform 34 + build-tools 34）和 Gradle 8.7，然后调用 `gradle assembleRelease`，最后把 APK 复制到脚本目录下的 `DeepChat.apk`。

在**普通 PowerShell 窗口**（不是管理员也可以）里，进入 `DeepChat` 目录后执行：

```powershell
powershell -ExecutionPolicy Bypass -File .\build-apk.ps1
```

默认装到 `D:\AndroidBuild`（C 盘空间不够时一定要指到别的盘）：

```powershell
powershell -ExecutionPolicy Bypass -File .\build-apk.ps1 -Root D:\AndroidBuild
```

第一次大约要下载 1 GB，耗时取决于网速；脚本对每一步都做了断点复用，中途失败直接重跑即可，已下载的文件不会重复下载。如果某个 URL 在你的网络下打不开，脚本会提示，把文件手动丢进 `D:\AndroidBuild\_cache` 再重跑就行。

## 三、使用

1. 打开 App → 右上角「设置」。
2. 把 DeepSeek 的 API Key 粘进输入框（在 <https://platform.deepseek.com/api_keys> 申请，形如 `sk-...`）。
3. 点「测试连接」确认能通，再点「保存」。
4. 回到聊天页即可对话。

- 顶栏的模型按钮在 **4.1 Flash / 4 Pro** 之间切换。
- 输入框上方的两个胶囊按钮就是「联网」「深度思考」开关，蓝色填充 = 已开启。
  - 联网：由 DeepSeek 服务端搜索并阅读网页，回答里会带上「参考来源」。
  - 深度思考：先给出可展开的思考过程，再给答案。
- 「新对话」清空当前上下文重新开始；聊天记录自动保存在本机。

## 四、为老手机做的取舍

这是一个**零第三方依赖**的原生 Android 工程：没有 AndroidX、没有 AppCompat、没有 OkHttp、没有 RecyclerView、没有 Compose。除了 Android 框架本身，`dependencies {}` 是空的。

| 关注点 | 做法 |
| --- | --- |
| 安装包体积 | 只有几十 KB 的代码 + 少量矢量图，不打包任何库 |
| 冷启动 | 只有两个 Activity，布局扁平，无库初始化 |
| 长列表 | ListView + ViewHolder 复用；消息超过 120 条从头部裁剪 |
| 流式渲染 | 网络线程只往 `StringBuffer` 里追加，UI 每 **70ms 最多刷新一次**，不是每个 token 都刷新 |
| Markdown | 只在**流式结束后**解析一次，结果缓存在消息对象里，滚动时不再重复解析 |
| 思考过程 | 流式中只显示末尾 1500 字，结束后折叠成 4 行，可展开 |
| 长历史 | 按「条数 + 字符预算」截断后再发送，避免老机内存抖动 |
| 网络 | `HttpURLConnection` + 手写 SSE（事件流）解析，不引入任何网络库 |
| 图标 | 矢量图（vector drawable），不生成多套 PNG |

最低支持 **Android 7.0**（`minSdk 24`），目标版本 34。

## 五、隐私与安全

- API Key 只存在本机 `SharedPreferences` 里，并且做了一层异或 + Base64 的**混淆**。
  ⚠️ 这**不是加密**：拿到 root 权限的人仍然能还原。它只是为了避免 Key 以明文直接躺在配置文件里。没有任何方案能在本地同时做到「不需要用户每次输入」和「绝对安全」，这里选择了简单可靠。
- 对话内容只发往你填写的接口地址（默认 `api.deepseek.com`），不经过任何第三方服务器。
- 关闭了 `allowBackup`，避免聊天记录与 Key 被系统备份到云端。
- 明文 HTTP 被禁止（`usesCleartextTraffic="false"`），只能用 HTTPS。

## 六、已知边界

- **联网工具官方推荐搭配 `deepseek-flash`**（即 4.1 Flash）。用 4 Pro 时如果服务端不支持，界面会原样显示服务端返回的错误，不会静默失败；开启联网 + 4 Pro 时输入框旁也会提示一句。
- **没有图片输入**。DeepSeek V4 系列中只有 Flash 支持图像理解，本版本未做附件功能。
- 单次回复上限为 16K tokens；被 `length` 截断时会提示「发送『继续』可以接着写」。
- 没有多会话列表（只有一个当前对话），这是为了控制内存与界面复杂度。
- 思考强度固定为默认的 `high`，没有暴露 `reasoning_effort` 的界面。

## 七、目录结构

```
DeepChat/
├── .github/workflows/build.yml         # 云端一键出 APK
├── build.gradle / settings.gradle      # AGP 8.5.2，无 wrapper jar
├── gradle.properties
└── app/
    ├── build.gradle                    # minSdk 24，零依赖
    └── src/main/
        ├── AndroidManifest.xml
        ├── java/com/deepchat/app/
        │   ├── MainActivity.java       # 聊天界面、开关、流式渲染
        │   ├── SettingsActivity.java   # 填 Key、测试连接、高级项
        │   ├── DeepSeekClient.java     # 请求构造 + SSE 解析 + 错误映射
        │   ├── ChatAdapter.java        # 三种气泡（用户/回答/错误）
        │   ├── Markdown.java           # 手写 Markdown → Span
        │   ├── ChatStore.java          # 本地聊天记录
        │   ├── Prefs.java              # 配置与 Key 混淆存储
        │   ├── Msg.java                # 消息模型
        │   └── Ui.java                 # 颜色、dp、圆角背景
        └── res/                        # 布局、颜色、矢量图标
```

## 八、接口说明

请求 `POST https://api.deepseek.com/chat/completions`：

```json
{
  "model": "deepseek-flash",
  "messages": [{"role": "user", "content": "你好"}],
  "stream": true,
  "max_tokens": 16384,
  "thinking": {"type": "enabled"},
  "tools": [{"type": "deepseek_web_search"}, {"type": "deepseek_read_url"}]
}
```

- 模型 ID：`deepseek-flash`（4.1 Flash）、`deepseek-v4-pro`（4 Pro），可在设置页里改。
- `thinking.type` 为 `enabled` / `disabled`；`tools` 只在「联网」开启时出现，用于声明服务端工具，客户端**不执行**任何工具、也不发第二次请求。
- 流式响应里，思考内容在 `delta.reasoning_content`，正文在 `delta.content`，联网进度在 `server_tool_event`，最终引用在最后一个 chunk 的 `delta.annotations`。
- 开启联网时，历史消息里的 assistant 条目必须原样回传 `reasoning_content` 与 `server_tool_calls`，否则服务端会返回 400 —— 这部分逻辑在 `DeepSeekClient.buildBody()` 里。
