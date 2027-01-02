# Git / GitHub Actions 操作与验收流程

本文件给后续维护者与 AI 代理使用：**所有构建、单元测试、APK 产出与验收都以 GitHub Actions 为准**。请勿在本地执行 Gradle 或修改本地工具链。

## 1. 仓库与分支约定

- 远程仓库：`origin git@github.com:NeonNekoMeow/EmbyTV.git`
- 默认分支：`master`
- 工作目录通常为 Windows（PowerShell）；源码使用 UTF-8，Git 可能提示 LF→CRLF warning，属于正常提示。
- 工作流：`.github/workflows/ci.yml`（名称 `Android CI`）
  - 触发：push 到 `master`/`main`、`pull_request`、`workflow_dispatch`
  - 并发组：`ci-${{ github.ref }}`，`cancel-in-progress: true`（新 push 会自动取消旧的同分支运行）
  - Runner：`ubuntu-latest`、JDK 17 Temurin、Android SDK 36
  - 命令：
    ```bash
    ./gradlew --no-daemon --stacktrace assembleDebug assembleRelease testDebugUnitTest
    ```
  - 成功后：
    - 上传单元测试报告 artifact：`unit-test-reports`（`app/build/reports/tests/testDebugUnitTest`）
    - 上传 APK artifact：`apks`（debug/release）
    - 若为 push 到 `master`：更新 GitHub Release `latest` 的两个资产（`--clobber`）：
      - `app-release.apk`
      - `app-debug.apk`

## 2. 标准提交流程

```powershell
git status --short                 # 检查改动，确认没有临时文件/密钥/本地产物
git add -A                         # 或按文件精确 add
git commit -m "简短英文提交说明"
git push origin master
git rev-parse HEAD                 # 记录本次提交 SHA
```

注意：

- 不要提交真实 API Key（`TMDB_API_KEY` / `MDBLIST_API_KEY` / `OPENSUBTITLES_API_KEY`）、`TRAKT_CLIENT_ID` / `TRAKT_CLIENT_SECRET`、`LOG_UPLOAD_TOKEN` 或任何 keystore。CI 工作流仅从仓库 Secret `TRAKT_CLIENT_ID` 注入同名环境变量。
- 不要提交 `build/`、`*.apk` 等本地产物（`.gitignore` 已覆盖，但提交前仍应检查 `git status`）。
- 推送后立即进入下一节的 CI 核对；**只有最新 run 的 `head_sha` 等于本次提交、`status=completed` 且 `conclusion=success` 才算通过**。
- 失败时修复代码后**新建提交再推送**（不要只改工作区；不要用本地 Gradle“预验证”替代 CI）。新 push 会取消旧运行，始终以 `head_sha` 匹配的最新运行为准。

## 3. 查询 CI 运行状态

### 首选代理

```
GET https://tmdbneko.dpdns.org/gh/api.github.com/repos/NeonNekoMeow/EmbyTV/actions/runs?per_page=1
```

### 备用代理（首选经常 `Connection was reset` / curl exit 35 时使用）

```
https://gh-proxy.com/https://api.github.com/repos/NeonNekoMeow/EmbyTV/actions/runs?per_page=3
```

同一路径前缀也用于 jobs / logs / artifacts / releases：

- `https://gh-proxy.com/https://api.github.com/repos/NeonNekoMeow/EmbyTV/actions/runs/<run_id>/jobs`
- `https://gh-proxy.com/https://api.github.com/repos/NeonNekoMeow/EmbyTV/actions/jobs/<job_id>/logs`
- `https://gh-proxy.com/https://api.github.com/repos/NeonNekoMeow/EmbyTV/actions/runs/<run_id>/artifacts`
- `https://gh-proxy.com/https://api.github.com/repos/NeonNekoMeow/EmbyTV/releases/tags/latest`

**重要规则**：

- 若代理接口返回的是 API `error` JSON（例如白名单限制：仅允许 `NeonNekoMeow/Tapir`），必须**原样报告错误文本并暂停**，不得回退本地 Gradle 或伪造结果。
- 如果只是网络层连接重置（curl 35 / 计时器超时），可改用备用 `gh-proxy.com` 代理重试。
- PowerShell 不要直接 `curl ... | ConvertFrom-Json`：响应中的中文标题编码可能被破坏导致解析报错。先把 JSON 写入临时文件，再用 UTF-8 读取与正则/解析：

```powershell
$tmp = "$env:TEMP\ci-run.json"
curl.exe -sS --max-time 30 -H "Cache-Control: no-cache" -o $tmp `
  "https://gh-proxy.com/https://api.github.com/repos/NeonNekoMeow/EmbyTV/actions/runs?per_page=3"
$t = [IO.File]::ReadAllText($tmp, [Text.Encoding]::UTF8)
[regex]::Matches($t, '"id":\s*(\d+),\s*"name":\s*"Android CI"[\s\S]*?"head_sha":\s*"([0-9a-f]+)"[\s\S]*?"status":\s*"([a-z_]+)"[\s\S]*?"conclusion":\s*(null|"[a-z_]+")') |
  ForEach-Object { "$($_.Groups[1].Value) $($_.Groups[2].Value) $($_.Groups[3].Value) $($_.Groups[4].Value)" }
```

确认完成后，获取该 run 的 `html_url`（交付报告必须包含）：

```powershell
$tmp = "$env:TEMP\ci-run-detail.json"
curl.exe -sS --max-time 30 -o $tmp `
  "https://gh-proxy.com/https://api.github.com/repos/NeonNekoMeow/EmbyTV/actions/runs/<run_id>"
$t = [IO.File]::ReadAllText($tmp, [Text.Encoding]::UTF8)
([regex]::Match($t, '"html_url":\s*"([^"]+)"')).Groups[1].Value
```

CI 通常需要 2–6 分钟。若状态仍是 `in_progress` / `queued`，等待一段时间再查询；不要同时启动另一个相同的后台轮询循环。完成标志示例：

```
<run_id> <head_sha> completed "success"
```

## 4. 失败时读取日志与测试报告

### 4.1 读取 job 日志

```powershell
# 1) 取 run 的 job_id
$jobs = "$env:TEMP\ci-jobs.json"
curl.exe -sS --max-time 30 -o $jobs `
  "https://gh-proxy.com/https://api.github.com/repos/NeonNekoMeow/EmbyTV/actions/runs/<run_id>/jobs"
$jt = [IO.File]::ReadAllText($jobs, [Text.Encoding]::UTF8)
$jobId = ([regex]::Match($jt, '"id":\s*(\d+)')).Groups[1].Value

# 2) 取日志文本
$log = "$env:TEMP\ci-log.txt"
curl.exe -sSL --max-time 60 -o $log `
  "https://gh-proxy.com/https://api.github.com/repos/NeonNekoMeow/EmbyTV/actions/jobs/$jobId/logs"
$lt = [IO.File]::ReadAllText($log, [Text.Encoding]::UTF8)
($lt -split "`n") | Select-String -Pattern ' e: |FAILED|AssertionError|tests completed|There were failing' |
  Select-Object -First 80 | ForEach-Object { $_.Line.Trim() }
```

常见修复循环：

1. 先找 `e:` 编译错误（`.kt:行:列`），修复源码/测试；
2. 若 `:app:testDebugUnitTest FAILED`，用下一节下载 HTML 报告定位失败断言；
3. 运行过的测试通过后再次 commit + push，重新核对最新 run。

### 4.2 下载单元测试 HTML 报告 artifact

```powershell
$art = "$env:TEMP\ci-artifacts.json"
curl.exe -sS --max-time 30 -o $art `
  "https://gh-proxy.com/https://api.github.com/repos/NeonNekoMeow/EmbyTV/actions/runs/<run_id>/artifacts"
$at = [IO.File]::ReadAllText($art, [Text.Encoding]::UTF8)
# 找到 name=unit-test-reports 对应的 id 与 archive_download_url
$name = "unit-test-reports"
$m = [regex]::Match($at, '"id":\s*(\d+)[\s\S]*?"name":\s*"' + $name + '"[^}]*?"archive_download_url":\s*"([^"]+)"')
$artifactId = $m.Groups[1].Value

$zip = "$env:TEMP\unit_reports.zip"
curl.exe -sSL --max-time 60 -o $zip `
  "https://gh-proxy.com/https://api.github.com/repos/NeonNekoMeow/EmbyTV/actions/artifacts/$artifactId/zip"
$dir = "$env:TEMP\unit_reports"
if (Test-Path $dir) { Remove-Item $dir -Recurse -Force }
Expand-Archive $zip -DestinationPath $dir -Force
# 失败信息在 classes/<测试类>.html 的 <pre> 中，例如：
# Get-ChildItem $dir\classes -Filter '*PlaybackEnhancementsTest.html' |
#   Select-String -Pattern 'failure|AssertionError|Timed out' -Context 0,2
```

测试报告 HTML 中的 `<h3 class="failures">测试方法名</h3>` 与紧随其后的 `<pre>java.lang.AssertionError: ...` 是定位失败原因的最快方式。

## 5. 下载 APK 与 Release

CI 在 `master` 成功后自动更新 `latest` Release。直接下载：

- Release APK：
  `https://github.com/NeonNekoMeow/EmbyTV/releases/download/latest/app-release.apk`
- Debug APK：
  `https://github.com/NeonNekoMeow/EmbyTV/releases/download/latest/app-debug.apk`
- Release 页面：
  `https://github.com/NeonNekoMeow/EmbyTV/releases/tag/latest`
- 国内加速：
  `https://gh-proxy.com/https://github.com/NeonNekoMeow/EmbyTV/releases/download/latest/app-release.apk`

也可以从对应 run 页面的 `apks` artifact 下载（`https://github.com/NeonNekoMeow/EmbyTV/actions/runs/<run_id>`）。

查询 `latest` 资产（通过代理）：

```powershell
$rel = "$env:TEMP\release-latest.json"
curl.exe -sS --max-time 30 -H "Cache-Control: no-cache" -o $rel `
  "https://gh-proxy.com/https://api.github.com/repos/NeonNekoMeow/EmbyTV/releases/tags/latest"
$rt = [IO.File]::ReadAllText($rel, [Text.Encoding]::UTF8)
[regex]::Matches($rt, '"name":\s*"([^"]+\.apk)"[\s\S]*?"browser_download_url":\s*"([^"]+)"') |
  ForEach-Object { "$($_.Groups[1].Value) -> $($_.Groups[2].Value)" }
```

侧载安装：

```bash
adb install -r app-release.apk
```

Release 使用本地 debug keystore 签名（仅用于侧载测试，不提交生产密钥）。

## 6. 推送前允许的本地静态检查

本地不做 Gradle 构建，但可以做以下纯静态检查减少 CI 往返：

- 搜索旧/新引用、括号 `{}` 是否平衡（注意别用简单计数误判字符串/注释）。
- 仅保留简体中文 `values/strings.xml`（`values-en/`、`values-zh-rTW/`、`values-ja/` 已移除），键唯一且 `%` 占位符与代码调用一致。
- 确认所有 `R.string.<name>` 在 `values/strings.xml` 中存在。
- 检查 `git diff` 没有临时调试输出、密钥、本地产物。

本地静态检查只能表述为“静态检查”，**不能写成“已验证通过”**；最终验证结论只能引用 GitHub Actions 的实际 `head_sha` / `conclusion` / `html_url`。

## 7. 交付报告模板

```markdown
- 最新提交：`<full_sha>`
- 运行 ID：`<run_id>`
- 状态：`completed` / `success`（或失败时的 `conclusion` 与原因）
- 页面：<html_url>
- 改动摘要：...
- 若失败：原样日志关键行 / 代理错误文本；未运行本地 Gradle
```
