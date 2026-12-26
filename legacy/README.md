# Re:Dollars Legacy 0.2.1

这个目录单独构建面向 Android 2.3.3（API 10）的轻量文字客户端。主应用的 Gradle 工程、最低系统版本和签名保持原样。两者只共用启动图标和仓库许可证。

## 在旧手机上使用

先校准手机日期和时间，再打开应用。首次建立 HTTPS 连接可能比较慢。有本地记录时会先显示缓存，更新失败也可以继续读。恢复联网后点「刷新最新」即可重试。

- 打开时读取最近 30 条公开消息，点「更早消息」向前翻页，点「刷新最新」回到最新一页。
- 屏幕高度小于 400 dp 时自动使用紧凑布局，把刷新开关移入标题栏。保留 16 sp 正文及至少 44 dp 高的操作按钮。
- SQLite 只保留最近 150 条处理过的文本。列表最多同时显示 150 条，可以继续向前翻。断开太久导致新旧记录无法衔接时，从最新一页重新建立缓存。
- 「每分钟刷新」默认关闭。启用后，应用在前台、列表停在底部并且没有进入历史页时，距上次请求结束 60 秒再更新。翻阅历史时点「刷新最新」即可恢复跟读。
- 显示昵称、设备本地时间、回复对象和正文。图片、音视频、附件及网页消息显示占位文字。含 `[mask]` 或 `[spoiler]` 的整条消息隐藏，不保存遮罩原文。正文过长时截短。
- 不需要 GMS。支持匿名阅读和 Bangumi 登录后的公开文字发言。暂不支持图片预览、上传、一起听、推送和实时 WebSocket。请在登录页输入邮箱、密码及图形验证码，可点图片换一张。Android 5.0 及以上也可以点「使用 Bangumi 网页登录」。若提示确认登录状态失败，点「重试恢复」即可重新确认会话。发言结果未知时请先核对聊天室，客户端不会自动重发。
- 密码只用于当前登录请求。默认只在进程中保存登录状态，可选择把站点会话保存在应用私有目录，退出登录可清除。旧系统缺乏现代设备保护，建议仅在可信设备上登录。

## 构建

在 Windows 上使用 PowerShell 7、JDK 21 和 Android SDK Build Tools 36.0.0。设置 `ANDROID_HOME`，把 JDK 的 `bin` 加入 PATH。签名使用当前用户已有的 `~/.android/debug.keystore`，请保管好该文件，以便后续测试包覆盖安装。其他人自行签名的版本不能覆盖原测试包。

在仓库根目录运行以下命令。

```powershell
pwsh -File ./legacy/build.ps1
pwsh -File ./legacy/androidTest/build-tests.ps1
```

首次构建会从 Google 下载 API 10 平台并提取 `android.jar`，从 Maven Central 获取 Bouncy Castle 1.87 和仅供桌面测试的 JSON 库。下载内容校验 SHA-256。默认缓存目录为 `legacy/.cache`，两个脚本也可以使用同一个绝对路径作为 `-Cache`。构建完成后可删除这个专用目录以回收空间。

使用 API 10 的 `android.jar` 编译应用，再由 R8 裁剪、D8 生成一个 DEX，最后校验签名。输出文件位于 `legacy/.cache/out/re-dollars-legacy-v0.2.1-测试版-debug01.apk`。包名为 `mk.ry.redollars.legacy.debug`，与正式版及主线测试版均可共存。正式包名为 `mk.ry.redollars.legacy`。使用 `-UnsignedRelease` 生成待签名 APK，再由仓库的 Build & Release 工作流在 legacy 分支执行 assembleRelease 并签名。

默认执行本地 HTTP、文本解析、去重和翻页测试。加 `-Live` 可以联网检查服务器证书、错误主机名、缺失信任根、最新一页和前一页。桌面联网检查可通过 `-TestSocksPort <端口>` 使用本机 SOCKS 代理，此设置不会写入 APK。

## API 10 验证

以下命令中的设备序列号需替换成测试设备实际值。测试用的第二个 APK 只供开发者安装。

```powershell
$device = "emulator-5580"
adb -s $device install -r ./legacy/.cache/out/legacy.apk
adb -s $device install -r ./legacy/.cache/instrumentation/tests.apk
adb -s $device shell am instrument -w -e mode online mk.ry.redollars.legacy.debug.tests/mk.ry.redollars.legacy.tests.ReaderChecks
```

以输出中的 `result=PASS` 为准。测试只记录条数、时间、内存和界面状态，不输出聊天正文或昵称。

| mode | 运行条件和验证目标 |
| --- | --- |
| `account` | 在无账号的测试环境检查真实登录页和验证码，断开连接后模拟登录及双击发送 |
| `online` | 在线打开，翻一页并刷新，检查消息 ID 排序和去重 |
| `deep` | 连续向前翻六页，验证 150 条窗口能继续移动并返回最新消息 |
| `timer` | 最新页等待一次自动刷新，结束后恢复原开关 |
| `history` | 进入历史页后等待一个周期，确认不会自动跳回底部 |
| `offline` | 先建立缓存再断网，确认启动后可读且可以重试 |
| `empty` | 在没有缓存的离线测试环境启动，确认显示提示且按钮可用 |

## 网络与维护

公开消息来自 `https://rd.ry.mk/api/v1/messages`，登录、验证码和文字发送只访问 `https://bgm.tv`。两个域名不共享 Cookie。只声明网络权限。使用 Bouncy Castle 的 TLS 1.2 / 1.3 客户端，校验 PKIX 证书链、证书用途、有效期和 DNS SAN，要求主机名精确匹配。不固定叶子证书，不跳过证书检查，不回退到明文，原生请求不自动跟随重定向。网页登录仅允许 HTTPS 站点 bgm.tv 的页面导航。响应体上限为 512 KiB。连续翻页时复用已验证的连接，空闲 25 秒后关闭，退到后台时关闭空闲连接并停止轮询。

使用 Temurin 21.0.13.1 的 117 张公共根证书。维护时在 legacy 目录执行 `java tools/Prepare.java --export-roots`，从干净的 JDK cacerts 中导出带 [jdk] 标记的公共 CA，复核后更新 build.ps1 中的 SHA-256。旧设备不会自行收到这份根证书库的更新，应使用维护中的 JDK 定期重建。新证书链需要未收录的根、服务端只提供通配符证书或手机时间错误，都可能造成连接失败。未启用在线吊销查询。

`tools/Prepare.java` 将打包的 BC 类移到独立命名空间，避免旧系统内置的同名类干扰。升级依赖时同步更新构建脚本中的版本与校验值，使用 `-RebuildLibraries` 并重跑联网和 API 10 检查。D8 可能报告平台缺少 `PKIXRevocationChecker`。应用明确调用兼容旧 Java 的 `PKIXCertPathValidatorSpi`，未使用依赖该类的 Java 8 吊销检查器。

## 真机复测重点

模拟器无法覆盖各厂商系统、基带、字库和实体按键。用旧机试装时，可优先记录机型、系统版本、首次连接用时、翻页是否顺畅，以及断网重开和恢复联网后的表现。反馈截图请遮住真实聊天内容。
