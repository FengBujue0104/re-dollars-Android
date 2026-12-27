# Changelog

v0.0 — v0.3.18 为旧版本号方案下的历史发布说明（保留备查）。
自 v1.2 起改用上游版本号方案（versionName 1.2 / versionCode 3），发布由 GitHub Actions 自动完成。

## v1.9.1 — 调整液态玻璃范围

- 液态玻璃仅用于一起听顶栏、聊天输入栏和访客登录底栏。
- 下拉菜单、长按菜单、底部面板和确认框恢复标准样式，移除弹窗背景采样。莫奈取色仍可独立开关。

## v1.9.0 — 液态玻璃与莫奈取色（2026-12-27）

- 聊天页右上角「界面设置」新增两个独立开关。液态玻璃默认关闭，Android 12 及以上默认跟随系统取色，关闭莫奈取色可恢复粉色主题。
- 聊天输入栏、一起听顶栏、菜单和底部面板支持玻璃效果。Android 8 至 11 使用轻量高光，Android 12 支持模糊，Android 13 起增加边缘折射。
- 修复测试版在一起听顶栏可见时开启玻璃导致的闪退，以及 Android 12 滚动时的玻璃残影。减轻浅色模式下输入栏的暗边。
- 改善小屏设备上多行输入、键盘和表情收藏入口的布局。

## v1.7.6 — 第三方证书轮换兼容性（2026-12-13）

- 修复第三方服务切换证书链后，系统信任有效证书但客户端仍可能拒绝连接的问题。
- HTTPS 和 WSS 继续校验证书与主机名，禁止明文连接。已安装旧版的用户请升级一次。
- 发布检查改为离线校验配置，保留每周证书健康检查和到期提醒。

## v1.7.5 — 遮罩、图片预览与消息稳定性（2026-12-13）

- [mask] 文字按内容长度显示黑条，图片显示模糊预览。点击展开，点击聊天空白处恢复遮罩。回复、搜索及通知摘要隐藏遮罩内容。
- 限制大图缩放后的拖动范围，窗口尺寸改变时重新居中。修复 Android 8 播放视频时调用高版本 API 的问题。
- 限制上传和下载时的内存占用，切换账户或退出时取消上传。发送失败后可恢复消息，避免覆盖新草稿。
- 历史消息跳转使用独立窗口，支持返回最新消息。

## v1.7.4 — 视频预览全屏/竖屏占比、磁盘缓存，登录后组件授权提醒  (2026-12-07)

针对「预览视频窗口占不满屏、横屏无法切横屏全屏、竖屏被塞进小的 16:9 播放器再缩放」「加载慢、播放追上缓冲转圈、再播仍重新缓冲」以及「登录后没有提醒要等组件授权，关掉就没法完整使用」。versionCode **26** / versionName **1.7.4**。依赖只新增同版本 media3-datasource / media3-database；YouTube 仍只用官方 IFrame，不提取直链；证书固定策略未变。

## 原因
- **窗口与比例**：预览用 Dialog 里固定 `aspectRatio(16f/9f)` 的 PlayerView，没有按真实画面比例布局，也没有横屏全屏入口。
- **加载与再播**：每次打开都是全新 ExoPlayer + 无磁盘缓存的 HTTP 数据源，未调 LoadControl。聊天视频（例如 lsky.ry.mk 上 1080p HEVC，约 22 Mbps）码率高，默认缓冲不够就会追上；关对话后缓存也丢掉。视频本身走 `lsky.ry.mk` 直链（支持 Range，不经 rd.ry.mk 代理）。

## 修复
- 新的沉浸式 `VideoPlayerActivity`：PlayerView 全屏 `RESIZE_MODE_FIT`，按真实宽高比显示（竖屏铺满高度，横屏铺满宽度）；横屏视频提供旋转按钮切到横屏全屏（immersive，退出时恢复方向和系统栏）。独立 Activity + `configChanges`，旋转不会重建 MainActivity / WebView。
- 384 MB LRU `SimpleCache`（磁盘紧张时按剩余空间缩小，最低 64 MB）+ `CacheDataSource`，再播走磁盘。LoadControl：起播 2.5 s、再缓冲 6 s、最多向前缓冲 120 s、回退缓冲 30 s。
- 登录页顶部提示「登录后还要等组件授权，完成前不要关闭/退出」；授权进行中有进度；超时提示刷新；关闭时若授权未完成会确认；下次启动若上次未完成，主界面顶部出现「组件授权未完成…继续授权」横幅。

## v1.7.3 — 一起听：B 站长时间无声 / 切后台断播修复，B 站直连开关，菜单下拉跳动  (2026-12-07)

针对「B 站音频仍可能长时间无声、偶尔响一秒又没声」「切到后台会断」「一起听/界面设置菜单拉到底再往下拉画面跳动」。versionCode **25** / versionName **1.7.3**。证书固定策略未变（只固定中间/根证书；B 站 CDN 走系统信任，不加叶子固定）；依赖未升级；YouTube 仍只用官方 IFrame。

## 音源路径（核实结果）
- **网易云**：服务器缓存 `rd.ry.mk/listen-cache/netease-*.mp3`（服务器可放 VIP 曲目）。**不加客户端直连开关**：免登录的外链 `music.163.com/song/media/outer/url` 会跳到明文 http 的 `m801.music.126.net`（App 不放明文流），VIP/版权曲目直接 404，客户端无法稳定拿到。
- **B 站**：默认仍是服务器缓存 `rd.ry.mk/listen-cache`；新增「B 站直连优先」开关（默认关）。
- **上传**：直接 `lsky.ry.mk`（证书固定）。
- **YouTube**：只用官方可见 IFrame 播放器，不提取直链，无开关；后台不出声属预期。

## 新增
- **界面设置 →「B 站直连优先」**（默认关闭=仅服务器缓存）：手机用公开接口 `x/player/pagelist` + 非 WBI `x/player/playurl?fnval=16`（无需登录、无 Cookie、无签名密钥）取纯音频轨（优先 AAC 30232），以 1 MiB 有界 `Range: bytes=a-b` 分块 + `Referer` 拉 B 站 CDN；地址过期自动重新解析；任何失败立即回退服务器缓存，本曲不再尝试直连。默认关闭是因为直连依赖 B 站未公开承诺的接口和 CDN 防盗链规则，随时可能变；服务器缓存是一直以来的稳定路径。

## 修复
- **卡住自救**：新增无进度看门狗——应在播放（非用户暂停/非焦点丢失/非对齐等待）而播放位置 8 秒不动时，在房间当前位置重新加载（先暂停对齐再出声，绝不从 0 出声）。
- **重试计数**：不再在 READY 时清零（以前「响一秒又没声」会无限快速重试/又放弃），连续正常播放 10 秒才清零；快速重试 8 次后改为每 15 秒慢速重试，不再放弃。
- **缓冲中不再硬 seek**（以前差距超 10 秒就 seek，会丢掉已缓冲的数据重新加载），硬 seek 之间加 10 秒冷却（切歌/重播除外）。
- **切歌之间不再停前台服务**：房间时钟超过本曲时长但服务器还没切歌（服务器约晚 0.8 秒切）时保持现状等待；临近结尾的刷新改在结束后 1.2 秒；YouTube 曲目和空队列也不再停服务（退出一起听时才停）。Android 12+ 后台无法重新启动前台服务，这是切后台断播的主要原因。
- `startForegroundService` 加 try/catch，后台启动被系统拒绝不再崩溃。
- ExoPlayer `setWakeMode(WAKE_MODE_NETWORK)`：熄屏时保持 CPU 与 Wi-Fi。
- **区分用户暂停与焦点丢失**：通知栏/耳机暂停不会被 3 秒同步强行恢复；其他应用抢走音频焦点或拔耳机后也保持暂停，直到你点播放或重新加入；通知栏新增「退出一起听」按钮。
- 回到前台时立即刷新一起听状态并对时。
- **菜单拉到底再往下拉的画面跳动**：根因是 Material3 1.4 的 ModalBottomSheet 把内容滚到底后剩余的上滑/惯性交给面板，面板以弹簧动画带着这个速度回到「展开」位置时越过顶部锚点，触发拉伸效果（Surface 纵向放大、内容反向缩小），看起来就是跳动。现在所有底部菜单都吞掉「内容已到底后的上滑余量」（下拉关闭不受影响）；界面设置、一起听、账号菜单内容改为可滚动（以前在小屏上超出屏幕的部分被截断）。

## 测试
- 新增 `ListenResilienceTest`（17 项）：慢速重试不放弃、稳定播放才清零、看门狗触发条件、同步不覆盖用户暂停、缓冲不 seek 与 seek 冷却、超时长等待服务器切歌、B 站 sourceId/cid/音轨解析、过期判断、CDN 识别、有界分块 Range 读取（模拟 CDN）。更新 2 项旧断言。全部 118 项单元测试通过。
- 在服务器上用同样的请求实测 B 站直连：分块读完整文件、`ffprobe` 可解析。**未能在模拟器/真机验证**（构建机无 KVM）。

---

## v1.7.2 — 一起听：修复 v1.7.1 偶发「播放几秒后又插播一小段开头」  (2026-12-07)

针对 v1.7.1 反馈。versionCode **24** / versionName **1.7.2**。「开头偶尔没声」的 v1.7.1 修复保留；证书固定、点歌/同步协议均未改。

## 修复
- **已经出声的歌绝不再换流/重载**：v1.7.1 的「同一首歌换了地址就切换」把「播放中的重新缓冲」也当成「还没出声」，换流后会从头出声。现在以「本次加载是否已经真正出过声」判断：只有失败(IDLE)或第一次加载还在缓冲、一直没出过声时才换流；地址只是 query/签名不同视为同一流。
- **任何重新 prepare 都先对到房间位置**：失败重试、换流（同一首歌）时先暂停，等播放器 READY 后若偏离房间时钟超过 1 秒先 seek 再出声；房间时钟在开头 2.5 秒内才允许从 0 开始。
- **坏快照不再把进度拉回开头**：状态推送（含队列变化、操作返回）里 `serverNow`/`startedAtMs` 缺失时，位置会被算成 0；现在同一首歌沿用之前的时钟。同一播放会话里「时钟说在开头、播放器已深入歌曲」的 seek 被忽略（真正的重播/新会话不受影响）；提前 ENDED 的补救也不会往开头 seek。
- **YouTube**：从未开始/已 cue/已结束重新开播前，先 seek 到房间位置（5 秒内最多一次），避免 `playVideo()` 从 0 起播再被对时拉回。

## 测试
- `ListenSyncPolicyTest` 新增：播放中重新缓冲不算卡住且不换流、query 不同视为同流、开头 seek 保护、缺时钟快照沿用旧时钟。
- **未能在真机验证**。

---

## v1.7.1 — 一起听：修复开头偶尔放不出声音  (2026-12-06)

针对试用反馈「音乐开头仍然可能放不出声音」。versionCode **23** / versionName **1.7.1**。基于已发布的 v1.7.0；YouTube 官方 IFrame、证书固定、点歌/同步协议均未改。

## 修复
- **首次加载失败后整首无声**：ExoPlayer 加载失败（网络抖动、listen-cache 文件刚生成、网易云直链被拒等）会进入 IDLE，之前只写日志、不会重新 prepare，同一首歌后面的轮询/对时也不会重试，于是整首歌都没声音。现在失败后 1 秒自动重开，并由 3 秒对时作兜底，最多 8 次，成功进入 READY 后清零；重开时按「房间当前时间」定位。
- **同一首歌 URL 变化被忽略**：先拿到 playUrl 或旧 URL 失败，之后 `streamUrl` 才出现，旧逻辑一律不重载。现在仅当播放器 IDLE/仍在缓冲开头时才切到新 URL，正常播放中不打断。
- **提前 ENDED**：流被截断导致播放器提前结束而房间时钟还没到结尾时，重新 seek 到房间位置。
- 起播缓冲门槛 2.5s → 1.5s，缩短切歌后开头的静音间隙。
- **YouTube**：IFrame 首次 `playVideo()` 被吞掉（状态仍为未开始/已 cue/暂停，或尚未完成初次对时）时，原先要等下一次布局变化才会再播；现在每 3 秒对时时也会重试（仍仅在 App 前台，限频 1.5 秒）。

---

## v1.7.0 — 一起听：YouTube 只放声音，去掉黑屏窗口  (2026-12-05)

针对 v1.6.9 反馈「YouTube 能显示窗口但只有黑屏，音频正常」。versionCode **22** / versionName **1.7.0**。登录、证书固定、点歌/播放协议均未改。

## 改动
- 去掉 App 内的 YouTube 视频窗口：聊天顶栏和「一起听」面板里那块 200×200 的黑色播放器区域整块移除。YouTube 曲目改用官方 IFrame 播放器只放声音，宿主占位 1 dp（不占版面、不显示画面、不接收点击）。页面里的播放器盒子固定 640×360 CSS px，官方播放器看到的仍是全尺寸播放器，不会因为宿主变小而改变行为。对时（seek-only）、最低画质请求、错误码提示都没改。
- 播放器不再依赖顶栏/面板是否显示：隐藏「一起听顶栏」、打开或关闭设置面板都不会中断 YouTube 声音，也不会把同一个 WebView 在两个宿主之间搬来搬去。
- 移除 1.6.6 起默认的 `LAYER_TYPE_SOFTWARE` 渲染 hack：它把 WebView 画进软件位图，视频帧永远上不了屏，这正是「有声无画」最典型的一步。现在没有画面要渲染，画不画得出来都不影响声音。
- 播放启动条件从「可见面积 > 50% 且视口 ≥200×200 像素」改为「播放器就绪且 App 在前台」。200×200 的可见性规则只留给「测 YouTube 时长」的临时探针，它必须可见才能读到 `getDuration()`。
- 界面设置开关改名「YouTube 播放（只放声音）」，说明文字同步；隐藏顶栏的说明改成「隐藏后仍继续出声」。报错（150/153 等）仍在聊天顶栏播放器位置显示一行，面板里也有说明。
- 说明：不显示画面属于对 YouTube 嵌入规则的变通。想完全合规就把该开关关掉，YouTube 曲目不出声，仍可点「在 YouTube 打开」。

## 测试
- `ListenYoutubePolicyTest`：`shouldCreatePlayer` 去掉 `visibleHost` 参数并新增「不看顶栏/面板」用例；`youtubeHostVisible` 相关用例删除；测时长的 200×200 规则用例保留。
- **未能在真机/模拟器上验证**（本机没有 Android SDK 和设备）：声音链路与 1.6.9 的差别只有宿主尺寸、页面固定 640×360 与启动条件。若某台机器上仍然不出声，先看顶栏那行错误码（150/153 等）。

## v1.6.9 — 一起听：显示「由谁置顶」  (2026-12-04)

在 v1.6.8 基础上补齐源站 `prioritizedBy` 的展示。versionCode **21** / versionName **1.6.9**。YouTube 官方 IFrame 播放器、证书固定、点歌/播放协议均未改。

## 改动
- 线上公开状态和历史里，`prioritizedBy` 是对象 `{id, nickname}`（id 为数字；已见表 17 条样本均无 `avatar`，也没有单独的用户名字段）。与 `addedBy`（`{id, nickname, avatar}`）共用 `ListenUserDto`，缺头像时按空字符串容错。
- 显示名：昵称优先，昵称为空时用数字 id。非空时在曲目详情和队列/历史列表显示「由 xxx 置顶」（列表单独一行，避免挤掉来源/点歌人）；为空不显示。点歌人文案统一为「由 xxx 点播」。
- OpenAPI 没有单独的「置顶」接口。已有的 `POST /listen/tracks/{id}/schedule`（立即播放/下一首/队尾）可能是写入该字段的途径，应用里这些按钮已存在，本次不新增操作。

## 测试
- `ListenStateParseTest` 增加真实队列/历史形状的 `prioritizedBy` 解析与文案断言。相关单元测试应全部通过。

---

## v1.6.8 — 一起听：支持源站 B 站音频点播的界面与等待提示  (2026-12-04)

针对源站更新：服务端可解析并缓存 B 站音频后再入队。versionCode **20** / versionName **1.6.8**。YouTube 官方 IFrame 播放器、来源配置、证书固定与一起听同步协议均未改；客户端不解析 B 站直链，只复用服务端 `listen-cache` 的 `streamUrl` 和原有 ExoPlayer 通路。

## 改动
- 来源 `bilibili` 显示为「B 站」（顶栏副标题、曲目详情、队列/历史元信息）。
- 点歌输入框提示支持 B 站视频链接、b23.tv 短链和 BV 号。提交这类输入时显示「正在解析 B 站音频，约需 10 秒」，并将该次 POST 的读写/总超时延长到 90 秒，避免被默认 30 秒打断。仍只把原始 `input` 交给服务端。
- B 站曲目在详情区和队列/历史行提供「在 B 站打开」，使用服务端返回的 `playUrl`，若无合法 http(s) 链接再按已观察到的 `sourceId`（`{BVid}_p{分P}`）拼页面地址。
- 数据模型增加可空 `prioritizedBy` 并容错解析。OpenAPI 未记录该字段，前端源码在未登录下看不到，含义无法从源站可靠确认，因此列表里不显示。
- `playableUrl()` 对 B 站只使用 `streamUrl`（`playUrl` 是观看页，不能交给 ExoPlayer）。

## 测试
- 新增 `ListenBilibiliPolicyTest`，并扩展 `ListenStateParseTest` / `ListenYoutubePolicyTest`：用线上公开状态里的真实 B 站曲目形状校验解析、`streamUrl` 播放地址、封面 URL、`prioritizedBy` 容错，以及点歌输入不会被误判为 YouTube。相关单元测试应全部通过。

---

## v1.6.7 — 一起听：播放器只保留 200×200 窗口，去掉多余控件和诊断  (2026-12-03)

针对 v1.6.6 反馈「A/B/C 三种渲染模式都不显示画面，就这样吧，把多余的控件和文本去掉」。versionCode **19** / versionName **1.6.7**。登录、同步（偏差 >4s 才 seek、无倍速追赶）、最低画质请求、来源配置、证书固定与一起听协议均未改；仍只用系统 WebView + 官方 IFrame Player API，播放器保持可见、不透明、不小于 200×200，不抽直链、不在后台播放。

## 改动
- 播放器区域只留下固定 **200×200 dp** 的黑色 IFrame 窗口。
- 去掉渲染模式 A/B/C 按钮和切换代码、诊断文字、说明文字、「放大画面」、「在 YouTube 打开」，以及播放器区域里的登录按钮。渲染固定为原先的默认 A（软件图层 + 不透明黑底）。
- 正常播放时不显示任何文字。报错时只在窗口下方显示一行短提示，例如「播放失败（错误 150），可在界面设置登录 YouTube」。
- 「界面设置」里的「油管视频播放」开关，以及「登录 YouTube / 退出 YouTube 登录」仍保留。

## 测试
- `ListenYoutubePolicyTest` 增加短错误文案断言；删除渲染模式切换相关用例。相关单元测试应全部通过。

---

## v1.6.6 — 一起听：黑屏排查（可切换渲染模式 A/B/C）、播放器固定 200×200、画质请求最低  (2026-12-03)

针对 v1.6.5 反馈「仍然黑屏只有声音」。versionCode **18** / versionName **1.6.6**。登录、同步（seek-only）、来源配置、证书固定与一起听协议均未改；仍只用系统 WebView + 官方 IFrame Player API，播放器保持可见且不透明度不变（不做半透明、遮挡、移出屏幕或后台播放），不抽直链。

## 黑屏分析（用户截图诊断）
- 播放器状态「播放中」，画质 medium，WebView 151，H264/VP9/AV1 均支持，硬件加速=是，视图 1080×525px 可见 100%，页面 411×200 CSS px（525px÷2.625=200，尺寸一致）。→ **不是**解码不支持、不是 WebView 尺寸为 0、不是被裁出屏幕、不是 CSS 宽高问题（同一份页面在无头 Chromium 的 411×220 视口能出画面）；IFrame 已在播放并出声，**问题出在 WebView 把视频画到屏幕上这一步**。
- 代码里没有 `hardwareAccelerated=false`、alpha、graphicsLayer、clip、圆角，也没有两个播放器实例（控制器单例）。无法在没有真机的环境里复现，所以不假装已确定根因，改为：给出三种不同的渲染策略可一键切换，并在诊断里加「页面可见性」（document.visibilityState）。若页面被判定为 hidden，YouTube 可能只保留音频；此时会自动 `onResume()/resumeTimers()` 并设为 VISIBLE。

## 改动
- **渲染模式 A/B/C**（播放器旁「渲染模式」按钮，切换后立即用该模式重新加载，选择会记住）：
  - **A 软件图层（默认）**：`LAYER_TYPE_SOFTWARE`，黑底。绕开 GPU/视频叠加层合成，最常见的「有声无画」处理办法。
  - **B 透明背景**：硬件图层，WebView / 页面 / 外层背景全部透明，排查不透明背景盖住视频叠加层。
  - **C 系统默认**：和 1.6.5 一样（对照组）。
- **播放器固定 200×200 dp**（不小于 200×200 px），靠左；右侧放「放大画面 / 在 YouTube 打开 / 渲染模式」、错误提示（含登录按钮）和诊断文字。放大画面仍是整宽 16:9。紧凑/放大共用同一个 AndroidView，切换大小不会重建或重挂 WebView。
- **画质**：播放器就绪和开始播放时请求 `tiny`（`setPlaybackQuality` + 未公开的 `setPlaybackQualityRange`）。**实测无效**：无头 Chromium 在 200×200 视口里 8 组 `setPlaybackQuality`/`Range` 实验几乎都被 YouTube 忽略（始终 large，仅 1 次短暂 medium），官方文档也说该接口已弃用。画质只能靠较小的播放器尺寸让 YouTube 自动选，诊断区会显示实际画质。
- 诊断区新增：渲染模式、页面可见性、图层类型（默认/软件/硬件）、页面背景随模式变化。

## 测试
- 新增单元测试：渲染模式默认/往返/互不相同、页面背景随模式、页面不含 opacity/display:none/visibility:hidden、各密度下播放器 ≥200px。相关 43 个测试通过。
- **未能实测**：A/B/C 在真机上是否出画面（需要用户逐个试）；画质接口在真机上的效果。

---

## v1.6.5 — 一起听：修复 YouTube 播放卡顿（疯狂 seek），加状态诊断与黑屏防护  (2026-12-03)

针对 v1.6.4 反馈「登录后能播，但只有声音没有画面，声音也频繁卡顿」。versionCode **17** / versionName **1.6.5**。登录功能、来源配置、证书固定与一起听协议均未改；仍只用系统 WebView + 官方 IFrame Player API，播放器保持可见（≥200×200），不抽直链，不在后台播放。

## 根因
- **卡顿（已定位并用实验复现）**：`maybePlayIfVisible()` 每次被调用都会无条件 `seekTo(房间时钟)` + `playVideo()`，而它挂在整窗口布局回调（OnGlobalLayoutListener / onLayoutChange）、Compose `onGloballyPositioned`/`update`、`prepare()`（每次房间状态更新）和每 3 秒的同步里，所以聊天界面一刷新就 seek 一次。每次 seek 都会让 YouTube 重新缓冲。另外同步还会用 1.25×/0.75× 倍速去「追」偏差，也会带来重缓冲。
- **实验**：无头 Chromium + 真 IFrame（童遊，411×220，WebView UA），30 秒内每 0.5 秒 seek 一次（模拟旧行为）：3 次里 2 次约 59 次缓冲、累计缓冲约 18 秒；另 1 次 8 次缓冲、2.4 秒；不 seek 的新行为 3 次均 0 次缓冲、0 秒。
- **黑屏（未能在真机复现，只能排除并加防护/诊断）**：代码里没有 `hardwareAccelerated=false`、layerType、alpha、graphicsLayer、clip，WebView 尺寸正常；无头 Chromium 用同一份页面（411×220）能出画面，说明页面 HTML/CSS 没问题。出声的确实是可见的那一个：控制器是单例，只有一个播放器 WebView；测时长的临时播放器不自动播放且用完即销毁。仍可能的原因：①设备对 YouTube 选择的编码（VP9/AV1）不能硬解而只出声（卡顿也与此相关）；②WebView 在回到前台/换宿主（顶栏↔面板）后合成面没重绘；③登录页盖住后重新加载。下面的防护针对②③，诊断用来确认①。

## 改动
- **去掉疯狂 seek**：初次对时只做一次（房间时间超过开头 2.5 秒才 seek，之后只 `playVideo()` 且最多每 1.5 秒一次、已在播放/缓冲时不再调用）；`prepare()` 不再 seek、也不再清错误提示；布局/位置回调合并防抖 300ms。
- **同步改为 seek-only**：偏差（播放器−房间）超过 4 秒才 seek（缓冲中超过 10 秒），seek 后 12 秒冷却，不在播放状态不对时；完全去掉倍速追赶，倍速固定 1×。每 3 秒轮询一次 `getCurrentTime`。
- **画质**：播放器就绪后请求 `setPlaybackQuality('large')`（480p，够 220dp 的画面；YouTube 官方说该接口可能被忽略，诊断里显示实际画质）。
- **前后台**：App 进入后台（含打开登录页）时暂停并 `WebView.onPause()`；回到前台 `onResume()` + 强制重新布局/重绘后再播放；播放器底色改纯黑。
- **诊断（播放器下方小字，方便截图）**：播放器状态、画质、seek 次数、最近一次对时（偏差 → seek/不动 + 原因）、硬件加速/图层/视图像素/可见比例、本机 WebView 对 H264/VP9/AV1 的支持（`MediaSource.isTypeSupported`）和页面尺寸、WebView 版本、YouTube 登录 Cookie 有无。
- 删除不再使用的 `youtubeSpeed` 与 1.25×/0.75× 常量。

## 测试
- `ListenYoutubePolicyTest` 新增：小偏差不 seek、大偏差 seek 一次并冷却、缓冲时阈值更大、非播放状态不 seek、10 分钟模拟会话 seek ≤2 次、初次对时规则、状态文案；`ListenSyncPolicyTest`（本地 ExoPlayer 同步）未改且通过。
- **未能实测**：真机/模拟器上的黑屏与画质；登录后 Cookie 对跨域 iframe 的实际效果。

---

## v1.6.4 — 一起听：实验性「登录 YouTube」应对错误 150（机器人验证）  (2026-12-03)

针对 v1.6.3 反馈「都是错误 150」。versionCode **16** / versionName **1.6.4**。**实验版**：若登录后仍不能播放，计划整体移除 YouTube 播放（见仓库外的移除方案说明）。证书固定与一起听协议未改，来源配置（baseUrl/origin/widget_referrer=`https://mk.ry.redollars`）与 1.6.3 一致，仍只用系统 WebView + 官方 IFrame Player API，播放器保持可见（≥200×200），不抽直链。

## 依据
- 无头 Chrome 的 208 次 IFrame 实验里，所有 150 几乎都是 `playabilityStatus=LOGIN_REQUIRED`（"Sign in to confirm you're not a bot"），与页面来源（mk.ry.redollars / rd.ry.mk）、UA（含 `; wv`）、origin 参数、youtube.com / youtube-nocookie 都无关。IFrame API 把这种机器人验证统一报成 `onError 150`。
- 所以 1.6.4 不再改来源配置，而是试「带登录状态的 YouTube Cookie」能否越过验证。

## 改动
- **登录 YouTube / 退出 YouTube 登录**：入口在「界面设置」（「YouTube 登录（实验）」一行）和油管播放器的报错区域。登录用 App 内全屏 WebView（`YoutubeLoginActivity`）按原样打开 `https://accounts.google.com/ServiceLogin?service=youtube&continue=https://www.youtube.com/`，回到 youtube.com 且出现登录 Cookie 后自动关闭，并重新加载播放器。
- **共用 Cookie**：登录页与播放器 WebView（含点歌测时长的临时播放器）共用系统 `CookieManager`；对播放器 WebView 开启第三方 Cookie（`setAcceptThirdPartyCookies`）。
- **退出登录**：按名称让 google.com / youtube.com / youtube-nocookie.com 相关 Cookie 过期；不动 Bangumi 等其他 Cookie。
- **隐私**：不读取/保存/上传/记录任何 Cookie 值、密码或令牌；登录页不注入 JS、不加 JS 桥、不改 UA。仅在内存里判断是否存在登录 Cookie 的**名称**（是/否）。
- **被 Google 拦截时**：识别 `signin/rejected` / `disallowed_useragent` / 403 页面，顶部提示「登录被 Google 拦截，该功能无法使用」，并保留「关闭」。
- **诊断**：播放器报错区域显示「YouTube 登录：已有登录 Cookie / 无登录 Cookie」（只有是否，不含内容）。
- **错误 150 文案**：说明可能是 YouTube 机器人验证，建议登录 YouTube 或换网络，也可能是视频所有者禁止嵌入；101 单独说明为禁止嵌入。

## 测试
- 新增 `ListenYoutubeAuthTest`（只按 Cookie 名称判断、登录 URL、youtube.com 内容页识别、Google 拦截页识别），`ListenYoutubePolicyTest` 增加 150 文案断言。
- 本环境没有真机/模拟器网络，**登录流程与「登录后是否越过验证」未能实测**。Google 对内嵌 WebView 登录通常会拦截（「此浏览器或应用可能不安全」），本版按要求不伪造 UA、不绕过。

---

## v1.6.3 — 一起听：YouTube 嵌入改用本应用自己的来源标识，并给出准确的错误码  (2026-12-03)

针对 v1.6.2 反馈「源站能嵌入播放的，这版都显示无法嵌入」。versionCode **15** / versionName **1.6.3**。证书固定与一起听协议未改，仍只用系统 WebView + 官方 IFrame Player API，播放器保持可见（≥200×200），不抽直链。

## 查证
- 点歌队列里这首「童遊」的 `sourceId` 是 `4p-WkT_vGJo`（395000ms=6:35）。YouTube oEmbed 对它返回 200，也就是视频本身**允许嵌入**，不是禁嵌入。
- 直接请求 `https://www.youtube.com/embed/4p-WkT_vGJo`：**不带 Referer** 返回 `PLAYABILITY_ERROR_CODE_EMBEDDER_IDENTITY_MISSING_REFERRER`；Referer 为 `https://www.youtube.com/` 返回 `..._IDENTITY_DENIED`；带别的合法 `https://…` Referer（包括 `https://mk.ry.redollars`）则通过身份检查。IFrame 里这类拒绝表现为 onError 153（缺 Referer）、152（来源标识被拒）、也常以 150 的形式出现。
- 旧版（1.6.0–1.6.2）把所有 101/150 都说成「不允许嵌入」，真正的错误码也不展示，所以用户看不出是「视频禁嵌入」还是「YouTube 没认到本应用」。

## 修复
- **来源标识改用本应用自己的 app ID**：`loadDataWithBaseURL` 的 baseUrl、IFrame 的 `origin` 和 `widget_referrer` 都是 `https://mk.ry.redollars`（取 `applicationId`），符合官方 Required Minimum Functionality 对 Referer 格式的要求，不再借用 `rd.ry.mk` 的网站身份，也不冒充 youtube.com。
- **强化 Referer 不被抑制**：页面加 `<meta name="referrer" content="strict-origin-when-cross-origin">`，iframe 加 `referrerpolicy="strict-origin-when-cross-origin"`，并改为官方支持的「页面里写 iframe + `new YT.Player(已有 iframe)`」，去掉非必要的 `host`/`modestbranding`。
- **不再误拦 iframe 内部跳转**：`shouldOverrideUrlLoading` 只拦截顶层导航，不再否决嵌入 iframe 自己的跳转/重定向。
- **准确的错误提示**：按官方文档区分 2/5/100/101/150/153，并对文档未列的 152 单独说明；提示里始终带上错误码。播放器区域在报错时会显示「来源标识」「WebView 页面来源」和系统 WebView 版本，方便对照。
- 点歌测时长与收听播放共用同一份嵌入页面。调试包会开启 WebView 远程调试（仅 debug）。

## 测试
- `ListenYoutubePolicyTest` 新增：错误码文案区分且都带错误码；嵌入身份是 app ID 而不是 youtube.com/别的站点；嵌入页不含隐藏播放器的样式、测时长页不会播放。
- 用无头 Chrome 对「童遊」的 sourceId，以同一份 baseUrl/origin 页面做对比实验：iframe 请求的 Referer 为 `https://mk.ry.redollars/`；该环境（数据中心 IP）本身对同一视频有约三分之一的随机 150，无法单靠它判定，详见回报。

## 限制
- 本环境没有硬件加速模拟器、模拟器内也无网络，**没能在真机/模拟器 WebView 上直接验证**。若 1.6.3 仍报错，请把播放器区域显示的错误码和「来源标识 / WebView 页面」那一行发回来。
- 若确实是视频所有者禁止嵌入（101/150），仍只能「在 YouTube 打开」。

---

## v1.6.2 — 一起听：YouTube 点歌会先用官方播放器读取时长  (2026-12-03)

针对 v1.6.1 试用反馈：粘贴 YouTube 网址点歌会提示「无法获取视频时长」、无法提交。原因是 POST `/api/v1/listen/tracks` 需要 YouTube 的 `durationMs`（服务端读不到油管音频时，用官方播放器测得的长度），而 App 只发送了 `input`。versionCode **14** / versionName **1.6.2**。证书固定与一起听协议未改。不覆盖已发出的 v1.6.1 debug 包。

## 行为
- **怎么量时长**：解析出视频 ID 后，在点歌流程里短暂显示一个符合官方要求的可见 IFrame（系统 WebView，视口至少 200×200 像素），用官方 IFrame Player API 的 `getDuration()` 读取时长，再把 `durationMs` 和 `input` 一起提交。不抽直链，也不走 ExoPlayer / yt-dlp / NewPipe。即使「油管视频播放」开关是关的，点歌时仍会可见地量一次时长（不会在不可见状态下出声或后台测量）。量完立即卸载这个临时播放器，避免和正在收听的播放器抢声音。测量过程中不会自动播放。
- **对用户可见的交互**：点「点歌」后，一起听面板里会出现测量用画面和说明；成功后自动提交并收起该画面。
- **失败**：禁嵌入、年龄限制、网络不行或超时时给出明确原因，并保留「在 YouTube 打开」。可取消测量。网易云点歌路径不变，仍只提交 `input`。没有测到时长时不会发送请求。

## 测试
- `ListenYoutubePolicyTest` / `ListenQueueInputRequestTest` 覆盖：油管点歌请求包含 `durationMs`、没有时长不提交、网易云仍可只交 `input`、链接与 ID 识别、官方播放器秒数换算。

---

## v1.6.1 — 一起听：可隐藏顶部迷你播放条  (2026-12-03)

针对 v1.6.0 试用反馈「一起听的顶栏也应该有个隐藏开关」。versionCode **13** / versionName **1.6.1**。证书固定与一起听协议未改。不覆盖已发出的 v1.6.0 debug 包。

## 行为
- **开关位置与默认值**：聊天顶栏溢出菜单 →「界面设置」→「显示一起听顶栏」，与「油管视频播放」放在一起。**默认打开**（顶栏默认显示），状态写入本地设置，重启后保留。迷你条右侧也有「隐藏一起听顶栏」按钮，点一下即可收起。
- **重新显示**：隐藏后，到「界面设置」重新打开「显示一起听顶栏」。一起听面板仍可从顶栏菜单进入。
- **隐藏时对音源的处理**：网易云/上传可继续通过现有前台服务和系统通知后台收听。若「油管视频播放」已打开且当前正在用官方 IFrame 播 YouTube，隐藏顶栏（且一起听面板未打开）会立即停止并卸载 IFrame，听歌也停下——不会留下隐藏画面却继续出声的路径。打开一起听面板时，官方播放器可以在面板里可见地继续或恢复同步。

## 测试
- `ListenYoutubePolicyTest` 增补：隐藏顶栏且面板未打开时不创建播放器；面板打开时仍允许可见播放器。

---

## v1.6.0 — 一起听：可选的官方 YouTube 可见播放器  (2026-12-03)

在界面设置中增加「油管视频播放」开关，用系统 WebView 嵌入 YouTube 官方 IFrame 播放器，同步播放一起听中的 YouTube 曲目。versionCode **12** / versionName **1.6.0**。选择 1.6.0 而不是 1.5.4，是因为这是一项新能力，不是对 v1.5.3 同步/片头修复的补丁。证书固定与一起听协议未改。迷你播放条仍在标题栏下方。

## 行为
- **开关位置与默认值**：聊天顶栏溢出菜单 →「界面设置」→「油管视频播放」。**默认关闭**，避免未同意就自动加载和播放。关闭时行为与现在一致：只看进度，可打开 YouTube 链接，不创建 IFrame / WebView。
- **播放方式**：按视频 ID 使用官方 IFrame Player API（https://developers.google.com/youtube/iframe_api_reference），通过 JS 桥调用 play / pause / seekTo / setPlaybackRate。不对 YouTube 抽取直链，也不走 ExoPlayer 旁路。WebView 以 `https://rd.ry.mk/` 为 base URL / origin，用于满足官方对 HTTP Referer 的要求。
- **可见性**：视口至少 200×200 像素（低密度屏会按像素下限加大 dp）；自动播放前必须已在屏幕上且可见面积超过一半。缩小后若仍在播放，画面仍保持可见且不小于该最小值。没有隐藏、移出屏幕、透明或只出声的后台播放路径。
- **摆放**：开始同步收听且当前曲是 YouTube、开关已打开时，在顶部迷你播放条下方显示一块可见画面；打开「一起听」面板时，播放器改到面板里（避免被模态遮住后仍出声）。可点「放大画面 / 缩小画面」。
- **同步**：沿用 v1.5.3 的服务端时钟、死区与校正策略。YouTube IFrame 只支持离散倍速，追上/放慢会落到官方允许的 1.25 / 0.75，而不是 1.06 / 0.94。
- **与 ExoPlayer 共存**：切到 YouTube 时停掉 ExoPlayer 和前台服务；切到网易云/上传或关掉开关、停止收听时卸载 IFrame。两路不会同时出声。YouTube 曲目不会为了只听声音去启动前台服务。
- **失败**：禁嵌入、年龄限制、找不到视频、网络访问不了 YouTube 时，播放器区域给出明确提示，并保留「在 YouTube 打开」链接。不因此改证书策略或 listen API。

## 测试
- `ListenYoutubePolicyTest` 覆盖：开关关闭不创建播放器、未收听/非 YouTube/无视频 ID 不创建、视口 200 像素下限、低密度下的最小边长、可见面积超过一半才允许自动播放、视频 ID 解析、YouTube 倍速落到官方档位、禁嵌入/找不到视频的错误文案。

## 限制
- 必须保持播放器可见才能继续出声，这是 YouTube 官方条款要求，不能做成后台只听。
- 个别视频若作者禁止嵌入或有年龄限制，只能改用「在 YouTube 打开」。
- YouTube 倍速校正比网易云/上传更粗（1.25 / 0.75），偏差很大时仍可能硬 seek。

---

## v1.5.3 — 一起听：减少轻微中断、改善同步，并修复开头没声  (2026-12-03)

针对 v1.5.2 试用反馈「播放偶尔会有轻微的中断与同步」，以及「曲子开头似乎会没有声音」。versionCode **11** / versionName **1.5.3**。迷你播放条仍在标题栏下方。证书固定与一起听协议未改。

## 修复
- **曲子开头没声**：切歌或加入时，若服务端时钟已在开头几秒内，旧逻辑会 `setMediaItem(..., position)` 或强制 seek 进 MP3/网易云/缓存流的文件头。这类 seek 经常解不出前几帧，听起来像片头没声；缓冲未就绪时再对时，还可能直接跳过片头。现官方进度在 2.5 秒以内从 0 自然起播（不做片头 seek）；起播后约 8 秒宽限内只用倍速追上，不硬跳过片头。
- **同一首歌被反复 seek / 重载**：轮询（约 12 秒）、队列变化的 `listen_state`、以及「已在收听」时再次 `play()`，都会对当前曲 `syncTo(..., force = true)`，绕过 1.5 秒阈值直接跳转，听起来像轻微卡顿。现以 (曲目 id + startedAt) 判断同一播放会话，同一首不 `setMediaItem`、不强制 seek。
- **校正策略**：按服务端时钟对齐，但带死区与滞后。偏差 ≤ 800ms 且已在 1 倍速时不动作；800ms–4s 只用约 6% 的倍速平滑跟上（追上 250ms 内再回到 1 倍）；超过 4s 才硬 seek。缓冲中尽量不 seek，避免刚缓冲到的数据被丢掉。
- 略微提高起播/再缓冲的缓冲量，减少网络抖一下就停住再恢复。前台服务不会在每次状态刷新时重复启动。

## 测试
- `ListenSyncPolicyTest` 覆盖死区/倍速校正/硬 seek 阈值、缓冲中推迟 seek、同一曲不重载、同一会话的轮询时钟噪声不会触发 seek，以及片头从 0 起播、不向片头硬 seek。

## 限制
- 网络很差或长时间卡住时，仍可能听到一次硬跳转（偏差超过 4 秒，或缓冲中超过 10 秒）。
- YouTube 曲目仍然没有可播音频流，只能看进度。

---

## v1.5.2 — 修复一起听闲置一段时间后闪退  (2026-12-02)

针对 v1.5.1 试用反馈「播放栏放在那里不动，过一会儿就会闪退」。versionCode **10** / versionName **1.5.2**。迷你播放条仍固定在标题栏下方。证书固定与一起听协议未改。本环境无真机 logcat，根因由代码路径和单元测试定位。

## 修复
- **前台服务超时杀进程**：点击迷你栏播放后会 `startForegroundService`。若当前是 YouTube（没有可播流）、曲目已结束，或 Media3 还没来得及在播放器就绪后发出通知，系统会在约 5–20 秒后抛出 `ForegroundServiceDidNotStartInTimeException` 并杀掉整个 App。现仅在确实有可播流时才启动服务，并在 `onCreate` / `onStartCommand` 里立刻 `startForeground` 占位通知。
- **曲目结束附近的刷新风暴**：接近结束时每次状态更新都会再开一个 `delay(remaining+400)` 刷新。短曲或已结束的「当前曲」会以约 400ms 的间隔叠加协程。现同一 (曲目, startedAt) 只保留一个任务，已结束时最少间隔 5 秒。
- **进度计算**：用安全的 0–1 进度，避免超大时间戳或异常时长在迷你栏 500ms 刷新时产生 NaN/Infinity。
- **未捕获异常**：`ApplicationScope` 增加 `CoroutineExceptionHandler`；轮询、同步、结束刷新和 WebSocket `onMessage` 都包了保护，后台异常不再直接杀进程。播放器错误只记日志。

## 测试
- `ListenPlaybackPolicyTest` 覆盖：进度永不 NaN、YouTube/已结束不能启动前台服务、结束刷新不会叠加、用线上 `listen/state` 快照模拟闲置走完一首短曲。

---

## v1.5.1 — 一起听迷你播放条固定到顶部，修复加号/表情闪退  (2026-12-02)

针对 v1.5.0 debug 试用反馈，versionCode **9** / versionName **1.5.1**。证书固定与一起听协议未改。

## 修复
- **点击加号或表情可能闪退**：v1.5.0 把一起听迷你播放条和输入栏放在同一个 Scaffold `bottomBar` 里。点开表情面板（240.dp）时，若同一帧还带着 IME 的 `imePadding()`，底部栏高度可能超过屏幕，进而在约束/弹出层测量时崩溃。加号的 `DropdownMenu` 在边缘到边缘、带 IME padding 的底部栏里锚定，也有同样风险。现已把播放条移出底部栏；表情面板与键盘互斥（同一帧不叠加）；面板高度按窗口剩余空间封顶；打开加号菜单会先收起键盘和表情面板。
- 本环境无模拟器/logcat，根因由静态分析定位（未捕获到设备堆栈）。

## 界面
- **一起听迷你播放条**移到聊天标题栏下方，作为顶栏的一部分。滚动消息、弹出键盘、展开加号或表情面板时，播放条位置保持不动，不再跟着输入框上下跑。

---

## v1.5.0 — 一起听 + 修复 rd.ry.mk 证书固定（改用 ZeroSSL）  (2026-12-02)

新功能与必要的证书固定更新一起发布，versionCode **8** / versionName **1.5.0**。可覆盖安装 v1.4.2。

## 新功能
- **一起听**：查看全站正在播放的曲目、队列、历史和听众人数；按服务端时钟同步播放/暂停（当前线上状态为播放中）。
- 登录后可点歌（网易云 / YouTube 链接或 ID）、上传音频点歌、从队列移除、立即播放/下一首/队尾，以及切歌。
- 聊天底部迷你播放条 +「一起听」面板，背景播放与系统媒体通知（停止收听会离开房间，不会把全站队列暂停）。

## 证书
- `rd.ry.mk` 在 2026-12-02 从 Let's Encrypt 换成 **ZeroSSL ECC DV SSL CA 2**（上级 Sectigo Public Server Authentication Root E46）。v1.4.2 的 YE1/YE2/WE1/R4 固定会连接失败。
- `rd.ry.mk` / `up.ry.mk` / `auth.ry.mk` / 新增的 `lsky.ry.mk`（上传音频源）：在原有 YE1+YE2+GTS WE1+GTS Root R4 之外，增加 ZeroSSL ECC DV SSL CA 2（`xwyjb5aN7tSRWj02XSZa2cKGLxXLdKHUBfLT/7twjhQ=`）和 Sectigo E46（`sLVjNUaFYfW7n6EtgBeEpjOlcnBdNPMrZDRF36iwBdE=`）。仍不固定叶证书。
- 网易云封面/外链、YouTube 封面等第三方域名不固定，走系统信任库。
- 探测时间：2026-12-02 22:16 北京时间。`up.ry.mk` / `auth.ry.mk` / `lsky.ry.mk` / `bgm.tv` / `lain.bgm.tv` 仍匹配原有中间证书，无需替换，只是为 `*.ry.mk` 补了 ZeroSSL 备用固定。

## 限制
- YouTube 曲目没有可用音频流，App 内不能同步播放；可在面板里打开 YouTube 链接，队列仍会跟随全站。
- OpenAPI 对 `/listen/control` 目前只文档化了 `skip`，未实现全站暂停/seek。
- 切歌/改队列会影响全站共用队列，仅登录用户可操作。

---

## v1.4.2 — 修复 up.ry.mk 证书固定（上游换用 Google Trust Services）  (2026-11-01)

- `up.ry.mk` 的中间证书由 Let's Encrypt YE1/YE2 换成了 Google Trust Services **WE1**（上级 GTS Root R4），v1.4.1 上传会因证书固定失败。
- `rd.ry.mk` / `up.ry.mk` / `auth.ry.mk`：在 YE1 + YE2 之外新增 **GTS WE1**（`kIdp6NNEd8wsugYyyIYFsi1ylMCED3hZbSR8ZFsa/A4=`）和 **GTS Root R4**（`mEflZT5enoR1FuXLgYYGqnVEoZvmf9c2bVBpiOjYQ0c=`）备用固定；仍不固定叶证书。
- NSC 共享 pin-set 同步加入上述两个 pin。
- `tools/verify-certificate-pins.py`：只有叶证书匹配时给出警告。
- `CertificatePinsLiveTest` 改为使用正式 pin 集，并验证 v1.4.1 旧 pin 对 up.ry.mk 必然失败。
- versionCode **7** / versionName **1.4.2**。

---

## v1.4.1 — 中间证书固定（抗叶证书轮换）  (2026-09-22)

- `rd.ry.mk` / `up.ry.mk` / `auth.ry.mk`：改为只固定 Let's Encrypt **YE1 + YE2** 中间证书，去掉叶证书固定（第三方客户端无法预知叶证书轮换）。
- `bgm.tv` / `lain.bgm.tv`：保留现有叶证书 + YE1，并增加 YE2 作为耐久备份。
- 新增 `docs/certificate-pinning.md`；硬化 `tools/verify-certificate-pins.py`（NSC 可为超集；`--check-expiry` / `--json`）。
- CI：`verify-pins.yml`（PR/main）、`pin-watch.yml`（定时探测 + Issue）、`release.yml` 在 assembleRelease 前跑同一校验。
- versionCode **6** / versionName **1.4.1**。

---

## v1.4 — 修复证书固定  (2026-09-22)

- 更新 `rd.ry.mk`、`up.ry.mk` 和 `auth.ry.mk` 的 `*.ry.mk` 叶证书 SPKI，并保留 YE1 中间证书作为备份。
- 保留仍匹配的 `bgm.tv` / `lain.bgm.tv` 叶证书与 YE1 固定。
- applicationId 保持 `mk.ry.redollars`，release 签名保持与 v1.2 相同，可直接更新。

---

## v0.3.18 — 让布布变大吧！  (2026-08-28)

新功能：调整 Musume / Blake 动态表情在聊天中的显示大小，versionCode 22。

## 新功能
- **让布布变大吧**：界面设置新增三档选择——
  - **小**：当前大小（原版 2.6em）
  - **中**：两倍边长（5.2em）
  - **大**：四倍边长（10.4em）
- 设置即时生效并持久保存，切换后聊天中的布布立刻变大

## 说明
- applicationId：`mk.ry.redollars.mod`（可与原版共存）
- mod.keystore 签名

---

## v0.3.17 — 滑动回复手感调优  (2026-08-28)

调低 v0.3.16 中过高的滑动回复触发门槛，versionCode 21。

## 调整
- **接管更快**：手势判定门槛从 3× 触摸容差降到 1.5×，消除拖动开始时的无响应死区（防误触滑屏主要靠 2:1 方向优势判定，保持不变——真实回复拖动轻松通过，滚动漂移永远不会）
- **跟随更跟手**：弹性阻尼从 150dp 降到 90dp，触发回复所需拖行距离从约半屏（~165dp）降到约 1/4 屏（~99dp），接近 Telegram 手感

## 说明
- applicationId：`mk.ry.redollars.mod`（可与原版共存）
- mod.keystore 签名

---

## v0.3.16 — 滑动回复手势优化  (2026-08-28)

修复滑动回复与列表滚动的手势冲突，versionCode 20。

## 修复
- **滑屏翻页不再被打断**：此前只要滑动方向略有横向偏差，消息气泡就会抢选手势触发拖动回复，导致翻页中断。现在气泡只在横向意图明确时（横向位移达到 3 倍触摸容差、且 2:1 压过纵向漂移）才接管手势；纵向滑动直接交还列表滚动，横向拖动回复功能不受影响。

## 说明
- applicationId：`mk.ry.redollars.mod`（可与原版共存）
- mod.keystore 签名

---

## v0.3.15 — P3 收尾修复（推荐）  (2026-08-28)

P1/P2/P3 三轮修复的收尾版本，versionCode 19。**推荐使用本版本。**

## 修复（P3）
- **大文件上传**：移除 60 秒总超时（原实现下移动网络实际最多传 ~70MB，与 200MB 承诺矛盾）；单次读写空闲超时保留
- **死连接检测**：WebSocket 心跳加入 pong 超时看门狗（2× 心跳间隔无回应即重连），不再依赖共享 OkHttp readTimeout 的副作用
- **数据库迁移兜底**：漏写迁移或安装旧版 APK 时清缓存重建，绝不再启动崩溃（消息缓存可自动重建）
- **发送队列**：WebView 返回未知 pendingId 时忽略而非误删队头，避免发送状态错乱
- **UA 版本号**：User-Agent 携带真实 versionName（此前一直是硬编码的 /0.2）
- **BBCode 解析**：内联递归深度上限 32，超深嵌套消息不再可能打爆调用栈

## 说明
- applicationId：`mk.ry.redollars.mod`（可与原版共存）
- mod.keystore 签名
- 本版本起，安装旧版 Release 回滚也不会因数据库版本崩溃

---

## v0.3.14 — P2 资源与并发修复  (2026-08-28)

在 v0.3.13 基础上的 P2 修复版本，versionCode 18。

## 修复（P2）
- **内存占用**：视频首帧缓存改为按字节计费（约 24MB 上限），不再可能堆出数百 MB 导致 OOM
- **取帧卡死**：远程视频取帧加 12 秒有界等待（守护线程池），慢主机不再挂住 IO 线程（原 runBlocking+withTimeoutOrNull 无法取消阻塞的原生调用，已替换）
- **线程安全**：typingClearJobs / probedDurations 换成 ConcurrentHashMap，presenceSubscribed 加 @Volatile
- **草稿持久化**：手打文本现在实时持久化（进程被杀后可恢复），此前只有表情/提及等程序化插入会被保存

## 说明
- applicationId：`mk.ry.redollars.mod`（可与原版共存）
- mod.keystore 签名

---

## v0.3.13 — P1 稳定性修复  (2026-08-28)

基于 v0.3.12（合并 fix/auth-stability-0.3.7 全部功能）的 P1 修复版本，versionCode 17。

## 修复（P1）
- **语音消息丢失**：语音还在上传时点发送会静默丢失语音，现在上传中禁用发送，上传完成后自动可发
- **搜索页崩溃**：offset 分页遇新消息插入会返回重复 id 导致 LazyColumn 崩溃，已按 id 去重
- **分页永久失效**：一次网络失败不再被当成到底——历史翻页/图片墙/搜索失败后可无限重试（按钮显示加载失败，点击重试）

## 说明
- applicationId：`mk.ry.redollars.mod`（可与原版共存）
- mod.keystore 签名

---

## v0.3.12  (2026-08-27)

### v0.3.12 界面设置与聊天交互修复

- 新增「界面设置」面板（顶栏 ⋮ 菜单）：显示自己的头像/用户名、自己的消息靠右开关、显示他人头像、自动加载图片与视频预览、显示贴贴
- 自己的消息移到左侧后，滑动回复的方向随消息所在侧自动镜像（左侧右划、右侧左划）
- 图片/贴图长按弹出气泡快捷菜单（回复、复制、编辑、删除）
- 关闭媒体预览后 [img] 变为点击加载占位框、视频不再抓取首帧海报，节省流量
- versionCode 16 / versionName 0.3.12 / package mk.ry.redollars.feng.test

---

## v0.3.11  (2026-08-27)

### v0.3.11 lightbox brightness fix

- 图片预览始终维持正常亮度
- 移除顶部黑色渐变遮罩，以及下载/收藏按钮后的半透明黑色胶囊背景
- 关闭/下载/收藏按钮保留自动隐藏，缩放/拖拽/双击交互不变
- versionCode 15 / versionName 0.3.11 / package mk.ry.redollars.feng.test

---

## v0.3.10  (2026-08-26)

### v0.3.10 token-login persistent auth + bridge stability

- rymk-auth JWT 通过 /auth/token-login 交换为长期 RD token，并存入加密 preferences
- 保留 JWT 供 up.ry.mk 图片上传；启动时静默升级已保存的 JWT
- PostBridge/AuthBridge 回调统一回到主线程，并增加精确来源校验
- 重试改为生成新 nonce/URL，不再依赖 WebView.reload() 时序
- 增加 auth mutex / revision / session generation，避免旧请求覆盖新登录
- 迁移旧明文 token 到加密 preferences；授权日志不再输出完整 JWT
- 新增 5 个认证 API 单元测试
- versionCode 14 / versionName 0.3.10 / package mk.ry.redollars.feng.test

---

## v0.3.9  (2026-08-26)

### v0.3.9 fix rmyk popup timing

- Fix onLoggedIn early return causing login without popup for same uid
- Fix onAuthToken NetworkError handling with retry and session defer
- WebView refresh now calls retryAuth, add 60s timeout
- versionCode 13 / versionName 0.3.9 / package mk.ry.redollars.feng.test

---

## v0.3.8  (2026-08-25)

### v0.3.8 fix rmyk popup timing

- Fix onLoggedIn early return causing login without popup for same uid
- Fix onAuthToken NetworkError handling with retry and session defer, show user-friendly messages
- WebView refresh now calls retryAuth, add 60s timeout
- versionCode 12 / versionName 0.3.8 / package mk.ry.redollars.feng.test

---

## v0.3.7  (2026-08-25)

### v0.3.7 rmyk auth stability (10 iterations)

- Diagnose JWT lifecycle, silent refresh with periodic check (30min) + validateAuthTokenWithRetry (exponential backoff + jitter)
- WS/REST decoupling: setAuthToken reconnects WS, add reidentify()
- WebView: add reauthTimeoutJob (60s) + retryAuth(), MainActivity refresh calls retryAuth
- Backoff: WS 2s->60s with full jitter + circuit breaker, REST retry with decorrelated jitter
- EncryptedPrefs, CertificatePinner backup pins, network_security_config, Upload idempotency

versionCode 11 / versionName 0.3.7 / package mk.ry.redollars.feng.test

---

## v0.3.6  (2026-08-25)

### v0.3.6 Lightbox fix

- Lightbox: allow temp shrink to 0.55x with spring-back, auto-hide chrome (2.2s) to avoid covering large image top, moved actions to bottom capsule
- Chat: fix far jump vm scope (onJumpToMessage)

versionCode 10 / versionName 0.3.6 / package mk.ry.redollars.feng.test (side-by-side with main)

---

## v0.3.5  (2026-08-25)

### v0.3.5 (10 iterations round 2)

**Security/UX Balance**: revert WebView path allowlist to host-only (keep bridge origin check), Video timeout + http check, Search far-jump window, EncryptedPrefs fallback, CertificatePinner backup pins, network_security_config pin-set, Upload idempotency

**Usability**: draft dual persist, video retry, MessageRow a11y

**Release**: fix branch test package mk.ry.redollars.feng.test, versionCode 9 / versionName 0.3.5

---

## v0.3.4  (2026-08-25)

### v0.3.4 (10 iterations)

**Security**: WebView bridge origin check, file access disabled, path-aware allowlist, EncryptedSharedPreferences, CertificatePinner + network_security_config, data_extraction_rules, Upload idempotency, Room downgrade guard

**Usability**: draft dual persist (SavedStateHandle+SharedPreferences), video thumbnail retry + progress, MessageRow a11y, composer improvements

**Release**: fix branch isolated test signature (mk.ry.redollars.feng.test, release-test.keystore), main retains upstream signature

versionCode 8 / versionName 0.3.4

---

## v0.3.3  (2026-08-25)

Re:Dollars 0.3.3

- 草稿：进程被杀后仍保留输入框草稿（SavedStateHandle 持久化）
- 视频：首帧缩略图加载中显示进度，失败显示播放角标
- 登录：登录/授权页新增刷新按钮，网络错误可手动重试
- 基于 mk.ry.redollars.feng + 0.3.1 起的新签名

---

## v0.3.2  (2026-08-25)

### v0.3.2 hotfix

- Video: revert LruCache to 48 and hashCode, fix preview freeze
- Search: revert displayLimit cap, restore far history paging
- Signature: keep new keystore (android/release) - v0.3 users need clean install (uninstall old) due to v0.3.1 rotation

versionCode 6 / versionName 0.3.2

---

## v0.3.1  (2026-08-25)

### v0.3.1 resilient bugfix

P1: guard send queue with correlated pendingId, restore draft on HTML/!ok, fix notification jump to newer messages (syncNewer)
P1: guard site blocklist from incomplete resolves, restrict media schemes
P2: close leaked WS on reconnect/background, add pong timeout, cap resource downloads, fix upload size bypass, dedupe anonymous retry, isolate account state on logout, add Room migrations, serialize reactions/edits with Mutex
P3: cap displayLimit/LruCache, fix hash collisions, bound FCM/BMO fetches, fix WebView reload loss on rotation

versionCode 5 / versionName 0.3.1

---

## v0.3  (2026-08-25)

Re:Dollars 0.3

- 鉴权：/auth/me 三态校验，过期 token 自动清除并触发 rymk-auth 重新授权；网络抖动不再误删 token
- 发帖：检测 Bangumi cookie 过期（401/403 或跳转 /login），自动还原草稿并弹出登录
- 图片上传：带失效 JWT 时自动匿名重试，插图不再被卡
- 编辑/删除：操作前自动校验并恢复授权；推送注册随授权恢复重试
- 顶栏：后端授权未验证时显示提示
- 视频缩略图：图片墙与输入框气泡均显示视频首帧
- 基于 mk.ry.redollars.feng + 新签名，可与原包共存

---

## v0.2  (2026-08-24)

Re:Dollars 0.2

- 搜索：点击结果直接跳转到聊天对应消息（自动翻页定位）
- 图片墙：视频项显示封面+播放角标，点击全屏播放
- 顶栏：断开时点按状态栏手动重连（显示"点击重连"）
- 输入框：草稿中的图片/视频标签显示可点按预览气泡，多张并排，点击查看大图/全屏视频
- 基于 mk.ry.redollars.feng + 新签名，可与原包共存

---

## v0.1  (2026-08-24)

Re:Dollars 0.1

- 大图预览新增「下载」按钮：原图保存到系统相册 Pictures/ReDollars（Android 10+ 免权限，8/9 请求存储权限）
- 长按用户头像：自动在输入框填入可读 @用户名（发送时转为用户链接），解析失败时回退为 BBCode
- 构建基于全新签名与应用ID mk.ry.redollars.feng，可与原包共存

---

## v0.0  (2026-08-24)

Re:Dollars Android v0.0 (fork release)

- Package: mk.ry.redollars.feng (coexists with original mk.ry.redollars)
- Signed with a new key
- Debug/release build environment: JDK 21, AGP 9.2.1, Gradle 9.6.1

---

