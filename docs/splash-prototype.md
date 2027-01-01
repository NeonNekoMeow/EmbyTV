# 启动页 Apple TV 风格原型还原（feature/splash）

依据 `emby-splash.html`（1920×1080 画布）原生重建冷启动过渡页：纯黑背景 + 极淡绿色居中光晕、居中单列 logo → 名称 → 固定高度状态面板、六个真实状态与顶部 Toast。原 `navigation/SessionRestoreScreens.kt`（冷启动检查/错误页）已删除，由启动页的 `connect` / `fail` / `auth` 等状态替代；`SessionManager.start()` 仍在 `EmbyTvApplication.onCreate` 调用且仅一次。

## 1. 比例与视觉

- 根 `BoxWithConstraints` 按 `scale = min(w/1920, h/1080).coerceAtLeast(0.1)` 建 `SplashMetrics`，固定 1920×1080 舞台并 `clipToBounds`；固定深色，不随浅色主题变化。所有显式 TextStyle 带 `HarmonyOsFontFamily`；`LocalTvMotionEnabled=false` 时所有过渡 0ms 立即到位（状态停留时序与 spinner 旋转保持）。
- 背景：纯黑 `#000` + 居中径向光晕 `rgba(82,181,75,.10)` → `rgba(34,44,66,.08)`（42%）→ 透明，中心 50%/46%，首帧后 1.1s 淡入。Compose 无椭圆径向渐变，按宽度 58% 的圆形径向近似。
- 居中列：logo 176×176 品牌绿 `#52B54B`（本地手写原型双菱形 path），150ms 延迟后 opacity 0→1 + scale .92→1（700ms 同缓动）；Compose 无 CSS drop-shadow，logo 背后叠加同色径向柔光（28% alpha）近似；名称「Emby」44/600 `.04em`，logo 后 120ms 淡入并上移 8→0（500ms），距 logo 26px；状态面板固定宽 1000、高 300、距名称 48px，900ms 后淡入上移 14→0（340ms），模式切换时面板内容重放 340ms 过渡、页面其余部分不动。
- 加载态（`boot`/`connect`/`auth`）：56px 环形 spinner（Canvas 5px 轨道白 16% + 白色 90° 弧，900ms linear 旋转）+ 30/500 主文字（`正在启动…` / `正在连接 %1$s` / `登录已过期`，前两者缺服务器名时分别回退 `正在连接服务器`）+ 24/500 38% 白副行（`connect` 显示归一化地址，`auth` 显示 `正在前往登录…`，距主行 12px）。
- 标题态：`first` = 56/700「尚未添加服务器」+ 副行 + 单按钮「添加服务器」；`fail` = 96px 警示徽章（`rgba(255,90,82,.14)` 底 + 2px `rgba(255,90,82,.5)` 描边 + 48px `#FF5A52` 图标）+ 56/700「无法连接到服务器」+ 副行「服务器名 · 地址 · 短错误（缺项省略）」+「重试」（primary）「切换服务器」（secondary）；`ready` = 96px 成功徽章（`rgba(54,201,90,.16)` 底 + 2px `rgba(54,201,90,.55)` 描边 + `#36C95A` 对勾）+「欢迎回来，{userName}」（空名回退「欢迎回来」）+「正在进入首页…」。徽章与标题间距 26px。
- 按钮：高 84、最小宽 320、圆角 999、padding 44、30/600，行间距 20、距副行 38px；primary 底 `rgba(255,255,255,.24)`，secondary `.14` + 1px 白 10% 内描边；焦点白底 `#F5F5F7` + 黑字 `#101014` + scale 1.06 + 4px `rgba(255,255,255,.42)` 外环 + 投影；无 ripple、无蓝色。
- 页脚：bottom 56px 居中 22/500 30% 白，`Emby for Android TV · {BuildConfig.VERSION_NAME}`（真实版本号，不写死）。
- Toast：顶部居中（top 60 设计 px）奶白胶囊 `rgba(240,240,245,.94)`/`#101014` 26/600、padding 18/34、圆角 999，1.6s，上移 18px 淡入/淡出；不用系统 Toast。

## 2. 六态与真实数据映射

| 状态 | 触发（真实数据） | 展示数据 | 动作/自动推进 |
|---|---|---|---|
| `boot` | 冷启动初始；`SessionManager.launchSession` 读取保存会话后固定停留 1.4s | `正在启动…` | 1.4s 后按下面规则决策 |
| `connect` | 存在保存会话且 token 校验进行中（`restoreState=Checking`）；`boot` 期间已完成则直接 `ready`，不显示 `connect` | 服务器名（来自本次启动读到的保存会话）+ 归一化地址 | 校验成功→`ready`；失败→`fail`；401 清会话→`auth`；8s/12s 超时→`fail(Timeout)` |
| `first` | 无保存会话且已保存服务器列表为空（首次启动/清数据） | `尚未添加服务器` | 「添加服务器」→完成启动→登录页 SERVER 步骤；返回键仅 Toast「已在启动首页」 |
| `fail` | 校验失败/超时（`restoreState=Failed(error)`） | 服务名 · 地址 · 短错误（`连接超时/网络不可达/不是 Emby 服务器/服务器错误/响应异常/连接失败`） | 初始焦点「重试」；「重试」→ Toast「重新连接…」+ `SessionManager.retrySessionVerification()` + 回 `connect`；「切换服务器」或返回键→完成启动→登录页（不清除已保存 token，留待登录流程处理） |
| `auth` | 保存会话被 401 拒绝（`launchExpired=true`，会话与自动登录已清除） | `登录已过期` + `正在前往登录…` | 停留 1.4s 后完成启动→登录页 |
| `ready` | 校验成功（`Authenticated`） | `欢迎回来，{userName}` | 停留 1.2s 后完成启动→首页 |

- 冷启动无保存会话但「已保存服务器」非空（手动退出/关闭自动登录）：`boot` 动画后直接完成启动进入登录页（SERVER 步骤自带已保存服务器列表），不显示 `first`。
- `core/auth/SessionManager` 新增 `launchSession: StateFlow<LaunchSessionState>`（`Loading/None/Saved(session)`）与 `launchExpired: StateFlow<Boolean>`：前者在任何校验前发布本次启动读到的保存会话，401 清理后仍保留启动来源信息（供 `connect/fail/auth` 展示）；后者标记本次校验被 401 拒绝，避免把「校验成功但 auth 尚未发布」的瞬态误报为登录过期。
- 冷启动校验超时：`LaunchTimeouts(connectMillis=8_000, overallMillis=12_000)`（`SessionManager` 构造参数，默认值保持既有调用可编译）。`performColdStartVerification` 外层 `withTimeoutOrNull(overall)`、内层 `withTimeoutOrNull(connect)`，超时得到 `Failure(AuthError.Timeout)` → `Failed(Timeout)`，同时取消 Retrofit 请求，不产生迟到成功；`retrySessionVerification()` 仍只在 `Failed` 时生效并受同样超时约束。
- `MainActivity` 根层：`SplashViewModel.launchFinished=false` 时只渲染 `SplashScreen`（Activity 级 `hiltViewModel`，配置变化保留、不重播；进程重建会重新走启动流程）；完成后按 `authState` 进入 `EmbyTvNavHost`（已认证）或 `LoginRoute(loginEpoch)`（未认证），不再被 `restoreState` 阻塞。`FAIL → 切换服务器` 后登录成功即正常进入首页/后续登出回登录页。

## 3. 焦点与按键（`SplashPrototypeModels.kt`）

- 按钮行只有 `first`（添加服务器）与 `fail`（重试、切换服务器）；`boot/connect/auth/ready` 无可聚焦元素。左右夹紧移动、上下不动；进入 `first/fail` 初始焦点在主按钮（索引 0）。
- OK：执行当前按钮；自动状态无响应且不穿透。返回键：`first` Toast「已在启动首页」，`fail` 等同「切换服务器」，`boot/connect/auth/ready` 忽略；`BackHandler` 全状态消费，绝不退出应用。`Escape`（外接键盘）与返回键同语义。
- 单一根 `focusable()` + `onPreviewKeyEvent` 手动焦点（不创建子焦点节点、不叠 ripple），指针点击按钮聚焦并触发。

## 4. 与原型/旧实现的差异

- **不实现 `update`（版本过低）状态与「前往更新」按钮**：Emby `/System/Info/Public` 只返回服务器 `Version`，没有最低客户端版本要求；应用也未配置在线更新源（关于页仅提示 `adb install -r` 侧载）。绝不写死最低版本或伪造商店跳转。
- 无演示用数字键 1–7 切换状态与 `?state=` 参数；状态完全由真实会话/校验结果驱动。
- 无保存会话但有已保存服务器时直接进登录页（不展示 `first`）。
- 「添加服务器」与「切换服务器」都进入登录页 SERVER 步骤（页内可见已保存服务器列表），不额外改变登录页初始焦点。
- Compose 无 CSS 背景模糊 / drop-shadow / 椭圆径向渐变：光晕、logo 柔光为近似实现；启动页无背景模糊层需求。
- 启动页完成后原 `SessionRestoreCheckingScreen` / `SessionRestoreErrorScreen` 及 `session_restore_*` 文案移除；校验超时/失败统一由 `fail` 状态呈现（重试 + 切换服务器）。
- 启动页固定深色（同登录页/设置页），不应用浅色主题。

## 5. 文案与测试

- 所有新增文案进 `values/strings.xml`（仅简体中文资源）：`splash_*` 键（状态文字、按钮、短错误、Toast、页脚、品牌名）。
- 图标：`SplashIcons` 本地手写原型路径（Emby 双菱形、警示圆+叹号、对勾），来自 `emby-splash.html`，不引入 `material-icons-extended`、不运行时下载；记录于 `docs/icon-sources.md`。
- 单测：`SplashPrototypeModelsTest`（六态按钮行、焦点夹紧/上下不动、返回键映射、`splashAfterBoot` 决策含 401/瞬态、错误短文案、副行拼接）；`SplashViewModelTest`（有效会话 `connect→ready→兜底/跳过 connect`、失败不自动重试且手动重试成功、401→`auth` 自动完成、无会话 `first`/已保存服务器直接登录、超时 `fail(Timeout)` 重试、焦点/返回键/Toast）；`SessionManagerTest`（connect/overall 超时 `Failed(Timeout)`、无迟到覆盖、重试恢复、`launchSession`/`launchExpired`）。
