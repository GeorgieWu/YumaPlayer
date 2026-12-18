# ArchiveTune 值得移植的改动

2026-12-18 · 面向 YumaPlayer 维护者 · 64 条对照，含 5 条已实施、6 条 P0、17 条 P1、12 条 P2、17 条待核验和 7 条建议保留

## 本轮实施记录

下表按原编号记录本轮代码改动。后文保留调研时的基线、证据及验收场景。范围为 P0、P1 和已复现的问题，P2 功能暂缓。

| 编号 | YumaPlayer 的处理 | 仍需验证的边界 |
| --- | --- | --- |
| 01–05 | 登录 WebView 拦截商店跳转，限制主页面导航，清理过期轮询，等待登录信息，调整转场。 | 从截图中的商店跳转返回后完成真实登录。 |
| 06、07、08、10 | 兼容两类账号节点和三种 ID 拼写，按独立候选状态查询。登录页缺少索引时尝试读取已登录页面，保存账号和首页区分同 Cookie 的不同会话。切换时清理旧解析，保留用户配置。 | 双 Google 会话、品牌频道、切换失败和重启。 |
| 11、12 | 备份先在数据库同目录解压，运行 SQLite 和 Room 校验及迁移。下次打开 Room 前安装，保留旧主库和日志至新库打开成功。中途终止可继续安装或回滚。 | 真机的 WAL 恢复、磁盘写满和迁移后数据逐表核对。设置与数据库仍分别恢复。 |
| 13–15、23 | 下载记录来源、格式和已知长度。发现不一致时释放写锁后只重置该资源，最多两次。复用播放错误分类使目标 URL 失效。长度冲突时拒绝拼接两份缓存判断完整。 | 老版本没有身份信息的部分下载会从头开始。未知长度的同源内容仍不能保证逐字节相同。 |
| 16、17 | 一次最多读取三个文件的封面与歌词。选定文件夹中可读但缺失的文件交给 MediaScanner，再统一查询 MediaStore。权限、挂载、目录和查询异常时限制清理。 | 旧设置只保存相对目录，无法区分不同卷上的同名目录。需在大库、拔卡和受限存储下验证。 |
| 20–22、25 | 直连 Google Video 的 IPv6 连接失败后，仅在对应网络优先 IPv4。前台换队列取消旧预加载，写回前比对请求状态。固定的 BotGuard POST 端点拒绝重定向。 | 双栈切网、代理、纯 IPv6、连续跳歌和音质切换。 |
| 29、31、33–35 | 队列窗口和索引按事件批次发布。按窗口 UID 撤销单曲移除并保留其他编辑，保存歌单使用点击时快照。切换播放器时重新注册监听并发布事件。没有当前索引时追加分页保留原顺序。 | 新时间线中找不到原窗口时放弃撤销。实际跨淡化、蓝牙、锁屏与车机操作需联测。 |
| 39、40 | 自动请求超时和空结果不保存缺失标记。事务内比较原记录，保护并发编辑。相同时间戳优先保留正文和翻译。 | 旧缺失标记允许重新请求。 |
| 53、54、56 | QuickJS 每次调用限制相同请求和总请求数，宿主限制响应体，最后一个消费者离开时取消共享任务。仓库、HTTP 和脚本使用统一的代理、DNS 与重定向策略。 | 需验证依赖跨域跳转的仓库。限制按调用计数，跨模块多次调用仍可分别消耗预算。 |

### 回归中确认的额外问题

- Spotify 占位歌曲的首个匹配请求取消后，后续等待者可能一直等待已经失去调用者的任务。让发起者持有本轮匹配，仍在等待的调用者重新竞争下一次匹配。已有并发合并和取消重试测试覆盖这两条路径。
- 旧版二进制设置备份直接覆盖运行中的 DataStore 文件。现在先解析，使用与 XML 相同的账号筛选，再通过 DataStore 更新。未选择账号时排除已保存账号，自动登录令牌始终排除。
- 24 位 PCM 会绕过 DJ 滤波器。用基线的原生代码重跑 21 项音频测试后，20 项通过，`twentyFourBitPacked_isFilteredNotBypassed` 返回了不支持的编码。补齐 Media3 小端 24 位输入、逐声道滤波、限幅和写回，保留原有的 16 位和浮点通道。

### 本轮验证结果

2026-12-18 在 Windows 上以 `bc22cf1f` 做独立基线。基线应用 642 项测试中有 40 项失败，其中 21 项在默认 JVM 环境中找不到 Android 原生库。使用下方方法加载真实滤波器后，单独复测基线音频组仅剩一项 24 位 PCM 失败。其余基线失败包含测试环境缺少启动、播放或数据库依赖的模拟，以及异步写入未结束就读取结果的情况。

最终 JUnit XML 共 711 项，失败、错误与跳过均为 0。应用 FOSS Mobile Arm64 Debug 660 项，InnerTube 20 项，数据库 3 项，扩展 28 项。应用测试使用本机编译的 JNI 滤波器。调试 APK 由 Android 工具链单独编译，签名验证通过。变体名称为 Arm64，包内实际含 arm64-v8a、armeabi-v7a 和 x86_64 三种 ABI。ADB 未发现连接设备，上表列出的设备和线上服务场景仍待联测。

### Windows 本地复测

在配置了 x64 MSVC 的开发者 PowerShell 里，从仓库根目录运行以下命令。将 `JAVA_HOME` 指向包含 JNI 头文件的 JDK 21。此处只编译 JVM 测试所需的滤波器，Android 包仍由 NDK 编译。建议在新终端执行，以便关闭终端时还原 PATH。

```powershell
$out = New-Item -ItemType Directory -Force -Path build/archivetune-audit/windows-dsp
Push-Location $out.FullName
try {
    cl.exe /nologo /std:c++17 /EHsc /O2 /LD "/I$env:JAVA_HOME\include" "/I$env:JAVA_HOME\include\win32" ..\..\..\app\src\main\cpp\analyzer\dj_filter.cpp /Fe:yuma_analysis.dll
    if ($LASTEXITCODE) { throw 'JNI build failed' }
} finally {
    Pop-Location
}
$env:Path = $out.FullName + ';' + $env:Path
.\gradlew.bat --no-daemon --no-configuration-cache :addons:test :database:testDebugUnitTest :core:innertube:test :app:testFossMobileArm64DebugUnitTest :app:assembleFossMobileArm64Debug --continue
```

## 阅读范围

- 参照 [ArchiveTune 主分支 2973fbbe](https://github.com/rukamori/ArchiveTune/tree/2973fbbeb805235d159dc7e2f54c04827f8eed49) 和 [v16.1.0 说明](https://github.com/rukamori/ArchiveTune/releases/tag/v16.1.0)。这个主分支比发布标签多一个提交，包含快速推荐刷新修复。四个子模块使用主仓锁定版本，详见下表。
- 对照 [GeorgieWu/YumaPlayer bc22cf1f](https://github.com/GeorgieWu/YumaPlayer/tree/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f)。表里的 Yuma 链接指向改动前的源码，方便核对原状。登录条目标出本次已改和剩余差异。
- 对 6,565 条提交建立标题索引。以 Yuma 首个提交日 2026-07-24 为近期路径分析起点，不据此假定两端分叉日或共同提交。另索引 998 个 Issue、543 个 PR、21 个发布版本。逐项核读下文涉及的源码和重点补丁。标题、路径匹配只能帮助定位，未逐行审完所有历史补丁、Issue 评论、附件或设备组合。
- 文件索引取 1,030 个上游和 1,972 个 Yuma 源码及配置样本。按同名筛查，统一应用包名、行尾和首尾空白后 19 个正文一致，624 个同名需核实，387 个未见同名。跳过资源目录中的大多数 XML、生成物、大文件和二进制。文件数量不能用来估算功能覆盖率。

| 仓库 | 锁定版本 | 可达提交 | 近期提交 |
|---|---|---:|---:|
| ArchiveTune | [2973fbbe](https://github.com/rukamori/ArchiveTune/tree/2973fbbeb805235d159dc7e2f54c04827f8eed49) | 6245 | 1197 |
| core | [c331f66f](https://github.com/rukamori/core/tree/c331f66f3cfb7b1dfcf77599eb284a9a4974c55a) | 116 | 70 |
| lyrics | [182e0d3a](https://github.com/rukamori/lyrics/tree/182e0d3a86bb94c9f5e5b7d90b8f91f7cee1c8ec) | 46 | 16 |
| IconPack | [950d4125](https://github.com/rukamori/IconPack/tree/950d41259ef32b8f3ffef5651e6bf668c5790e15) | 73 | 4 |
| morideobfuscator | [6aa25ae2](https://github.com/rukamori/morideobfuscator/tree/6aa25ae22ed40db52fa235000db358fb85234d51) | 85 | 61 |

**优先级**　P0 先做数据完整性或账号回归。P1 高频稳定性与性能。P2 功能或体验。核验表示两边路径不同，先复现。保留表示 Yuma 已有合适的实现。以下测试均为建议，除文末注明外尚未执行。

## 1. 登录、账号与会话

| 编号与状态 | 差异与处理建议 | 验收样本 | 上游 → Yuma |
|---|---|---|---|
| 01 · 已改 | **阻止商店跳转**　保留 Music 回调。拦截自动 Intent、第三方协议和 Music 商店详情页。主动点击只接受可信 HTTPS 回退地址，排除原页。 | 复现 intent、market、vnd.youtube.music、直接商店链接和循环回退。普通 Google 验证继续。 | [LoginScreen](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/ui/screens/LoginScreen.kt#L208) → [LoginScreen](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/ui/screens/login/LoginScreen.kt#L160) |
| 02 · 已改 | **页面切换与轮询**　原逻辑在整段 URL 查找 youtube.com，Google 的 continue 参数也会命中。改为解析站点，每秒至多一次合并读取，单轮上限 10 次，离开页面取消。 | 在 Google 页面停留、跳到 Music、迅速返回，延迟回调不得再提交。 | [LoginScreen](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/ui/screens/LoginScreen.kt#L228) → [LoginScreen](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/ui/screens/login/LoginScreen.kt#L127) |
| 03 · 已改 | **等待认证 Cookie 完整**　登录页要求 LOGIN_INFO 和三种签名 Cookie 之一。优先当前域的非空值。只改变网页登录入口，保留手动导入兼容性。 | 只有 APISID、空值、不同域同名和末尾带等号均须测试。 | [Utils](https://github.com/rukamori/core/blob/c331f66f3cfb7b1dfcf77599eb284a9a4974c55a/src/main/kotlin/moe/rukamori/archivetune/innertube/utils/Utils.kt#L106) → [Utils](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/core/innertube/src/main/kotlin/re/muwmix/yuma/innertube/utils/Utils.kt#L149) |
| 04 · 已改 | **补上数据迟到窗口**　同一 Cookie 去重后，若 DataSyncId 在校验过程中才到，须用新值重新验证。仅值变化才重启，成功后不重启。 | 先回 Cookie 再回 ID，重复相同 ID，验证新旧请求不会各成功一次。 | [LoginViewModel](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/viewmodels/LoginViewModel.kt#L78) → [LoginViewModel](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/auth/LoginViewModel.kt#L87) |
| 05 · 已改 | **登录转场闪烁**　上游用当前路由与仍在转场的条目同时判断。Yuma 对应的是 GlassKit 采样，暂停范围只覆盖可见登录路由。 | 进入和退出登录页都录屏。新手引导内嵌页面单测，不能假设属于独立登录路由。 | [MainActivity](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/MainActivity.kt#L1019) → [ScaffoldShell](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/ui/scaffold/ScaffoldShell.kt#L165) |
| 06 · P0 | **账号响应字段改名**　上游同时识别 accountItem 和 accountItemRenderer，兼容 datasyncId、dataSyncId、datasyncIdToken。Yuma 已能从部分嵌套字段读 token，入口仍只遍历旧节点。先合并解析入口。 | 构造两种节点、三种 ID、禁用频道、选中频道和无频道样本。账号列表与登录须选中同一用户。 | [YouTube](https://github.com/rukamori/core/blob/c331f66f3cfb7b1dfcf77599eb284a9a4974c55a/src/main/kotlin/moe/rukamori/archivetune/innertube/YouTube.kt#L2884) → [AuthSessionStore](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/core/innertube/src/main/kotlin/re/muwmix/yuma/innertube/network/AuthSessionStore.kt#L229) |
| 07 · P0 | **识别第二个 Google 会话**　上游读 SESSION_INDEX，缺失时查询，按账号保存。Yuma 的 accounts_list 固定传 0，QuickJS 也有该常量。补齐存储、请求和登出清理后再启用。 | 两个 Google 账号、同一账号的品牌频道、切换后重启。头像、收藏、歌单和播放身份一致。 | [YouTubeLoginRepository](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/auth/YouTubeLoginRepository.kt#L99) → [InnerTubeAccount](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/core/innertube/src/main/kotlin/re/muwmix/yuma/innertube/account/InnerTubeAccount.kt#L55) |
| 08 · 核验 | **失败不影响当前播放**　上游首次验证先去掉 DataSyncId，双方都提前设置全局状态。旧 Fork 8244d68c 的请求级快照可独立评估，不能只复制上游的赋值顺序。 | A 播放时 B 校验失败、取消和网络迟到，A 后续请求身份应保持。 | [YouTubeLoginRepository](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/auth/YouTubeLoginRepository.kt#L99) → [YouTubeLoginRepository](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/auth/YouTubeLoginRepository.kt#L69) |
| 09 · 核验 | **隔离登录页面数据**　上游打开登录页时清空 WebView Cookie。Yuma 同一工具还会清共享存储，可能影响其他网页登录。此次保留共享数据，先评估按服务隔离。 | 同设备 Google 换号、Spotify 授权、播放恢复链接分别测试，观察是否错误沿用旧账号。 | [LoginScreen](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/ui/screens/LoginScreen.kt#L45) → [WebAuthSessionCleaner](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/utils/WebAuthSessionCleaner.kt#L32) |
| 10 · P1 | **登录后使旧解析失效**　上游登录及换号后主动使流会话失效，保存时清除旧播放令牌。Yuma 有多音源和手工配置，区分自动生成与用户配置，只清前者。 | 切账号后旧预取 URL 不命中，用户主动设置仍在。 | [YouTubeLoginRepository](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/auth/YouTubeLoginRepository.kt#L112) → [PlaybackAuthCoordinator](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/utils/resolver/PlaybackAuthCoordinator.kt) |

## 2. 数据库、下载和本地资料

| 编号与状态 | 差异与处理建议 | 验收样本 | 上游 → Yuma |
|---|---|---|---|
| 11 · P0 | **损坏备份不得覆盖当前数据库**　Yuma 解压时删除并重写目标文件。上游先在临时目录打开数据库，检查版本、quick_check 和日志模式，落盘后才原子移动到待安装位置。 | 截断 ZIP、伪数据库、超前版本、磁盘写满都应保留原库。 | [PendingDatabaseRestore](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/backup/PendingDatabaseRestore.kt#L23) → [BackupRestoreViewModel](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/storage/BackupRestoreViewModel.kt#L439) |
| 12 · P0 | **启动前安装恢复文件**　上游在 attachBaseContext 安装，处理 WAL、SHM、journal。Yuma 还需确认 Room 迁移路径可达，避免通过完整性检查却触发破坏性重建。保留旧库到首次成功打开。 | 带 WAL 的备份，提交后强杀，首次启动中断，二次启动，核对表行数、历史与收藏。 | [App](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/App.kt#L115) → [MusicDatabase](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/database/src/main/kotlin/re/muwmix/yuma/db/MusicDatabase.kt#L458) |
| 13 · P0 | **续传前比对内容身份**　上游保存格式和长度，旧片段与新流不一致时拒绝拼接。Yuma 有 YT 与 FLAC，缓存键要包含来源。未知长度不能直接算冲突。 | 下载一半切码率、换源、过期 URL 续签，校验文件完整性和可拖动性。 | [DownloadUtil](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/playback/DownloadUtil.kt#L364) → [DownloadUtil](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/download/DownloadUtil.kt#L542) |
| 14 · P0 | **重置只影响当前下载**　上游只重置对应 key，进度归零并让下载器重试。取消或线程中断不走重置。与上一条合并实现并设重试上限。 | 两首并发下载，A 变更或被取消，B 进度与数据不动。 | [ResumingDownloader](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/playback/ResumingDownloader.kt#L35) → [DownloadUtil](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/download/DownloadUtil.kt#L32) |
| 15 · P1 | **缓存完整性判定**　上游读取真实缓存元数据。Yuma 已支持跨缓存连续区间及双音源，保留区间合并，在格式表陈旧时优先核对当前来源的元数据。 | 旧长度、空洞区间、相邻分片、相同 ID 的 FLAC 和 YT 分开验证。 | [CachePlaylistViewModel](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/viewmodels/CachePlaylistViewModel.kt#L58) → [CachePlaylistViewModel](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/ui/screens/playlist/CachePlaylistViewModel.kt#L365) |
| 16 · P1 | **本地扫描限并发**　上游将文件元数据和在线补全拆开，信号量控制并行。Yuma 已分查询快照和写事务，先量出最慢步骤，限制并行读文件数。 | 一万首、损坏封面、慢存储卡、扫描中撤权限。看耗时、内存和误删数。 | [LocalSongScanner](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/localmedia/LocalSongScanner.kt#L315) → [LocalSongScanner](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/localmedia/LocalSongScanner.kt#L93) |
| 17 · P1 | **补齐选定目录漏扫**　上游为未进入媒体库的文件增加索引路径。Yuma 需先合并目录与媒体库记录，避免权限暂失触发删除。 | 嵌套文件夹、同一文件两条路径、改名、拔卡、重扫不重复。 | [LocalMediaIndexer](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/localmedia/LocalMediaIndexer.kt) → [LocalSongScanner](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/localmedia/LocalSongScanner.kt#L275) |
| 18 · 核验 | **本地和云端元数据合并**　上游演进了歌曲与艺术家更新逻辑。保留用户编辑、收藏、历史、下载标记，单独定义哪些空字段允许网络回填。 | 本地同名专辑与线上副本、多个歌手、手动改名、再同步。 | [DatabaseDao](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/db/DatabaseDao.kt#L1982) → [SongDao](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/database/src/main/kotlin/re/muwmix/yuma/db/SongDao.kt#L851) |
| 19 · P2 | **歌单封面并发刷新**　上游使用分组互斥与短期 LRU。Yuma 可按远端封面身份合并请求，用户自选封面优先，失败缓存需有时限。 | 多个页面同时显示相同失效封面，确认只有一次更新，改封面立即失效。 | [PlaylistCoverRepository](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/repository/PlaylistCoverRepository.kt#L42) → [SyncUtils](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/utils/SyncUtils.kt) |

## 3. 播放解析、网络与错误恢复

| 编号与状态 | 差异与处理建议 | 验收样本 | 上游 → Yuma |
|---|---|---|---|
| 20 · P1 | **按网络处理 IPv6 连接失败**　上游只对直连 Google Video 的 IPv6 超时或不可达切换 IPv4 偏好，按网络身份记忆，无 A 记录保留原解析。Yuma 的卡顿恢复是另一个层次。 | 直连双栈、纯 IPv6、代理、用户取消、Wi-Fi 转蜂窝。禁止全局关闭 IPv6。 | [PlaybackAddressFamily](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/playback/stream/PlaybackAddressFamily.kt#L40) → [NetworkStallReviver](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/playback/recovery/NetworkStallReviver.kt) |
| 21 · P1 | **前台点播抢占预加载**　上游按请求身份共享进行中的解析，前台到来撤销失去用途的后台任务。Yuma 要把播放、交叉淡化预热、下载三种持有者分开。 | 快速连点 A→B→C，C 不排在 A 的预热后；共享下载未被误取消。量首帧 P50/P95。 | [ResolveAudioStreamUseCase](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/playback/stream/ResolveAudioStreamUseCase.kt#L138) → [QueuePlayOrchestrator](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/playback/queue/QueuePlayOrchestrator.kt) |
| 22 · P1 | **认证变化隔离缓存**　上游有会话级失效入口。Yuma 有独立认证协调，不宜再建第二套缓存。把登录、注销、换频道、内容地区和音质列成失效矩阵。 | 旧请求晚于切换返回时不得填回新会话。相同请求应只解析一次。 | [ResolveAudioStreamUseCase](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/playback/stream/ResolveAudioStreamUseCase.kt#L348) → [PlaybackAuthCoordinator](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/utils/resolver/PlaybackAuthCoordinator.kt) |
| 23 · P1 | **播放与下载共享失效判断**　上游两个入口都能把失效的流反馈给解析层。Yuma 有恢复计数，优先确认是哪个缓存条目过期，别把所有 403 都归为账号失败。 | 模拟单条旧链接，验证只刷新目标资源、有限重试、失败可见。 | [DownloadUtil](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/playback/DownloadUtil.kt#L328) → [PlaybackStreamRecoveryTracker](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/playback/recovery/PlaybackStreamRecoveryTracker.kt) |
| 24 · 保留 | **分段读取**　两端都有分段逻辑，吸收边界测试即可。不要照搬固定块长覆盖 Yuma 的无损源特性。 | 起点恰好等于长度、最后一段不足、未知长度、跨区间 seek、取消后无额外读取。 | [StreamChunkResolverTest](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/test/kotlin/moe/rukamori/archivetune/playback/StreamChunkResolverTest.kt) → [ChunkedDataSource](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/playback/engine/ChunkedDataSource.kt) |
| 25 · P1 | **请求重定向有界**　上游有重定向数量和主机约束测试。Yuma 的 YoutubeiHttpClient 有相似限制，不等于所有网络模块共用。建议复用测试原则。 | 本地模拟同址循环、跨域、缺 Location 和取消，确保不会无限等待或透传身份信息。 | [BotGuardHttpTest](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/test/kotlin/moe/rukamori/archivetune/utils/potoken/BotGuardHttpTest.kt) → [BotGuardTokenGenerator](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/utils/potoken/BotGuardTokenGenerator.kt) |
| 26 · 核验 | **脚本工作线程的内存与生命周期**　上游历史涉及懒加载、嵌套对象转换和工作线程资源限制。Yuma 已有 QuickJS 资源限制，重点补进程后台恢复与异常清理用例。 | 模拟深层结果、超时、连续切 100 首。看峰值内存、排队和销毁后回调。 | [YoutubeiQuickJsWorker](https://github.com/rukamori/morideobfuscator/blob/6aa25ae22ed40db52fa235000db358fb85234d51/src/main/kotlin/moe/rukamori/archivetune/morideobfuscator/youtubei/YoutubeiQuickJsWorker.kt) → [QuickJsCipherWorker](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/morideobfuscator-quickjs/src/main/kotlin/re/muwmix/yuma/obfuscator/quickjs/QuickJsCipherWorker.kt) |
| 27 · 核验 | **区分传输错误和内容错误**　两端都有脚本网络模块。把超时、取消、HTTP 拒绝、内容为空和解析异常分开记录，保留错误阶段，不采集完整播放链接。 | 假服务返回 404、空响应、慢响应与中断，检查错误分类和重试上限。 | [YoutubeiHttpClient](https://github.com/rukamori/morideobfuscator/blob/6aa25ae22ed40db52fa235000db358fb85234d51/src/main/kotlin/moe/rukamori/archivetune/morideobfuscator/youtubei/YoutubeiHttpClient.kt) → [YoutubeiHttpClient](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/morideobfuscator-quickjs/src/main/kotlin/re/muwmix/yuma/obfuscator/quickjs/youtubei/YoutubeiHttpClient.kt) |
| 28 · P2 | **音乐视频与官方音频对应**　上游支持视频转官方音频并在不可用时退回视频，Yuma 已有音视频对应解析。可复用候选匹配和负结果失效，保留来源标识。 | 同名翻唱、现场版、不同长度、仅视频可用和手动切回原版。 | [OfficialAudioResolver](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/playback/OfficialAudioResolver.kt#L41) → [MusicVideoResolver](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/playback/video/MusicVideoResolver.kt) |

## 4. 队列、交叉淡化、媒体会话和车机

| 编号与状态 | 差异与处理建议 | 验收样本 | 上游 → Yuma |
|---|---|---|---|
| 29 · P1 | **统一发布队列状态**　上游在 onEvents 生成同一时点的队列快照。Yuma 从多处分别更新列表、实际索引和显示索引，订阅者可能读到新列表加旧索引。 | 随机播放下快速移除当前项、跳播、切歌，逐帧断言高亮与当前媒体一致。 | [PlayerConnection](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/playback/PlayerConnection.kt#L376) → [PlayerConnection](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/playback/PlayerConnection.kt#L339) |
| 30 · 保留 | **销毁旧播放连接**　Yuma 已有 dispose 与解绑路径。补连接复用和异常断连测试，无需复制 MainActivity 中的绑定结构。 | 重复旋转与重连后，一次事件仅收到一次回调。 | [MainActivity](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/MainActivity.kt#L419) → [MusicServiceBinding](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/playback/service/MusicServiceBinding.kt#L57) |
| 31 · P1 | **撤销删歌保留播放顺序**　上游按时间线窗口 UID 保存原顺序和随机遍历顺序。Yuma 必须同时考虑相同歌曲出现多次和双播放器切换。 | 同曲三次，删中间一项，撤销前插歌、随机切换、下一首，目标实例和顺序都正确。 | [QueueRemoval](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/playback/QueueRemoval.kt#L25) → [QueueShuffleOrders](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/playback/queue/QueueShuffleOrders.kt) |
| 32 · 核验 | **跨淡化后的操作归属**　上游也存在换播放器后撤销失败的开放报告。仅按旧 Player 或旧 UID 绑定可能失效，先验证 Yuma 的播放实例标识。 | 淡化前删歌，淡化完成后撤销；重复序列及新建队列不能错误合并。 | [CrossfadeHandler](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/playback/CrossfadeHandler.kt#L333) → [DualForwardingPlayer](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/core/audio-dsp/src/main/kotlin/re/muwmix/yuma/audiodsp/DualForwardingPlayer.kt) |
| 33 · 核验 | **跨页随机播放**　上游完整分页后再打乱。Yuma 有并发翻页保护和随机扩展，先验证样本覆盖，不盲目整表预取。 | 500 首歌单，首批随机样本覆盖末页，测首播时间、重复率与取消。 | [YouTubePlaylistShuffleQueue](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/playback/queues/YouTubePlaylistShuffleQueue.kt#L25) → [YouTubeQueue](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/playback/queues/YouTubeQueue.kt#L59) |
| 34 · P1 | **主线程取得选择快照**　上游在主线程解析选中窗口，后台做写入。Yuma 选择和持久化应传不可变歌曲列表，避免后台再读实时 Player。 | 批量加入歌单时同时拖动与删歌，保存的条目等于点击时选择。 | [QueueViewModel](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/viewmodels/QueueViewModel.kt#L232) → [PlayerConnection](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/playback/PlayerConnection.kt#L128) |
| 35 · P1 | **转发播放器事件完整性**　上游显式覆盖监听和可用命令。Yuma 的双播放器代理更复杂，重点检查回调中的 Player 身份、通知下一首与切换后监听解绑。 | 锁屏、蓝牙、车机在淡化过程中上一首与下一首都只执行一次。 | [MediaSessionNavigationPlayer](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/playback/MediaSessionNavigationPlayer.kt#L34) → [DualForwardingPlayer](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/core/audio-dsp/src/main/kotlin/re/muwmix/yuma/audiodsp/DualForwardingPlayer.kt) |
| 36 · P2 | **车机封面本地读取**　上游为车机提供本地封面入口。Yuma 已有媒体库条目工厂，若车机不显示远程图，优先增加受限的 content URI 和缩略图缓存。 | 离线、过期图、权限拒绝、陌生文件路径和大图内存压力。 | [CarArtworkProvider](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/androidauto/CarArtworkProvider.kt) → [MediaLibraryItemFactory](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/playback/session/MediaLibraryItemFactory.kt) |
| 37 · 保留 | **车机搜索与浏览**　Yuma 已拆分搜索、首页、歌单和条目构造。可对照上游单次检索的去重方式，保留分开的模块。 | 一次语音查询只有一次远程搜索，取消过期查询，离线本地结果可播放。 | [MediaLibrarySessionCallback](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/playback/MediaLibrarySessionCallback.kt) → [MediaLibrarySearchController](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/playback/session/MediaLibrarySearchController.kt) |
| 38 · 核验 | **USB 直出与设备切换**　上游有独立 USB 传输路径，Yuma 有自有音频输出与 DSP。先验证设备路由、独占失败、交叉淡化与采样率变化，避免整体替换。 | 拔插 USB、蓝牙切回、焦点丢失和音量恢复，检查无声、爆音与错误重采样。 | [UsbBitPerfectTransport](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/playback/bitperfect/UsbBitPerfectTransport.kt) → [AudioOutputs](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/playback/audio/AudioOutputs.kt) |

## 5. 歌词、搜索、资料库与首页

| 编号与状态 | 差异与处理建议 | 验收样本 | 上游 → Yuma |
|---|---|---|---|
| 39 · P1 | **超时不应写成永久无歌词**　上游区分临时失败与可保存内容。Yuma 的 LyricsDelegate 将 15 秒超时转为空字符串，随后可写入缺失标志。优先检查数据库写入条件并保护手工与已有歌词。 | 先有手工歌词，再构造全部超时、取消、空结果、稍后恢复。前两种不能覆盖旧值。 | [LyricsHelper](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/lyrics/LyricsHelper.kt#L53) → [LyricsDelegate](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/ui/LyricsDelegate.kt#L423) |
| 40 · P1 | **相同时间戳的空行**　上游有空行与有效行同时间的回归测试。移植样本，先确认 Yuma 解析行为。 | 空行在前和在后、同时间双语、末行空白、逐字时间戳均保持顺序。 | [LyricsUtilsTest](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/test/kotlin/moe/rukamori/archivetune/lyrics/LyricsUtilsTest.kt#L16) → [LrcParser](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/lyrics/parsing/LrcParser.kt) |
| 41 · P2 | **原生同步歌词**　上游从 YouTube Music 读取 timed lyrics。Yuma 已支持多个提供方，建议增加为一个候选，保留手工、内嵌和高质量逐字歌词优先级。 | 纯文本、缺行、时长偏差、原文与翻译错位、不可用时继续选择其他来源。 | [YouTube](https://github.com/rukamori/core/blob/c331f66f3cfb7b1dfcf77599eb284a9a4974c55a/src/main/kotlin/moe/rukamori/archivetune/innertube/YouTube.kt#L2368) → [LyricsCandidatesManager](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/lyrics/LyricsCandidatesManager.kt) |
| 42 · P2 | **全局与单曲偏移分离**　上游按 songId 保存单曲偏移并提供模式。Yuma 已有显示侧偏移，先明确是否需要独立持久化与备份。 | 改 A 不影响 B，切换全局、重启、导入旧库、删除歌曲。 | [LyricsSyncOffsetViewModel](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/viewmodels/LyricsSyncOffsetViewModel.kt) → [LyricsDelegate](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/ui/LyricsDelegate.kt#L123) |
| 43 · P2 | **来源和作者信息**　上游维护提供方、作者和链接。Yuma 有 Unison，优先保留来源元数据到展示层，避免后续翻译或导出丢失署名。 | 缺作者、链接不合法、切换多版本和分享卡片。 | [UnisonModels](https://github.com/rukamori/lyrics/blob/182e0d3a86bb94c9f5e5b7d90b8f91f7cee1c8ec/unison/src/main/kotlin/moe/rukamori/archivetune/unison/models/UnisonModels.kt) → [UnisonLyricsProvider](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/lyrics/providers/UnisonLyricsProvider.kt) |
| 44 · P2 | **扩充歌词来源**　先用同一曲库测增量命中率和响应耗时，设置可关闭入口。上游也曾加入再移除 Musixmatch，历史特性不能当现有能力。 | 按中文、粤语、日语和冷门曲目分组，对比重复率与新增有效歌词。 | [LrcRed](https://github.com/rukamori/lyrics/blob/182e0d3a86bb94c9f5e5b7d90b8f91f7cee1c8ec/lrcred/src/main/kotlin/moe/rukamori/archivetune/lrcred/LrcRed.kt) → [LyricsHelper](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/lyrics/LyricsHelper.kt) |
| 45 · 保留 | **歌词请求限并发**　两端均有信号量和缓存。优先验证切歌后的取消与失败不缓存，不再叠一套调度器。 | 快速切歌和离线切换后，无过期回调覆盖新曲。 | [LyricsHelper](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/lyrics/LyricsHelper.kt#L127) → [LyricsHelper](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/lyrics/LyricsHelper.kt#L125) |
| 46 · 核验 | **快速推荐刷新**　主仓唯一晚于 v16.1.0 的提交针对刷新后的快速推荐状态。Yuma 已分出管理器，建议复制复现步骤而非界面代码。 | 先横向滚动再刷新，检查首项、分类切换和旧加载返回。 | [HomeScreenComponents](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/ui/screens/HomeScreenComponents.kt#L263) → [HomeQuickPicksManager](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/home/quickpicks/HomeQuickPicksManager.kt) |
| 47 · P2 | **资料库按目标刷新**　Yuma 已有错误传播开关。上游用统一的目标类型协调不同刷新入口，适合收拢重复的忙碌、失败和重试逻辑。 | 一类同步失败时不清空其他缓存，明确显示失败项。 | [RefreshLibraryUseCase](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/library/RefreshLibraryUseCase.kt) → [SyncUtils](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/utils/SyncUtils.kt#L63) |
| 48 · P2 | **账号变化触发同步**　上游以登录状态变化去重。Yuma 应以账号身份和频道变化补充，避免布尔值一直为真时漏掉换号。 | 连续刷新凭证不重同步，A 直接换到 B 应同步一次。 | [AccountSessionPolicy](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/viewmodels/AccountSessionPolicy.kt) → [AccountSessionBinding](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/ui/screens/settings/account/session/AccountSessionBinding.kt) |
| 49 · P2 | **播客与节目库**　上游有单独的节目仓库、剧集和保存同步。Yuma 先判断产品范围，别把节目当普通专辑或混入音乐推荐。 | 节目详情、续播位置、节目与歌曲重名、缺频道。 | [PodcastRepository](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/podcast/PodcastRepository.kt) → [PlaylistPage](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/core/innertube/src/main/kotlin/re/muwmix/yuma/innertube/pages/PlaylistPage.kt) |
| 50 · 核验 | **搜索计数和歌单卡片**　上游曾修复时长被解析成播放量，并为歌单 ID 提供后备来源。建议移植响应样本，保留现有搜索排序。 | 同时出现 3:45、1.2 万次和多语言数字，只提取正确字段。 | [SearchPage](https://github.com/rukamori/core/blob/c331f66f3cfb7b1dfcf77599eb284a9a4974c55a/src/main/kotlin/moe/rukamori/archivetune/innertube/pages/SearchPage.kt#L94) → [SearchPage](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/core/innertube/src/main/kotlin/re/muwmix/yuma/innertube/pages/SearchPage.kt) |
| 51 · 核验 | **专辑与歌手字段错位**　上游修过专辑文本覆盖歌手的问题。Yuma 分别检查单曲、合辑、无歌手和多个浏览端点。 | 同一首在搜索、歌单、专辑的 artist ID 与显示名一致。 | [PlaylistPage](https://github.com/rukamori/core/blob/c331f66f3cfb7b1dfcf77599eb284a9a4974c55a/src/main/kotlin/moe/rukamori/archivetune/innertube/pages/PlaylistPage.kt) → [PlaylistPage](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/core/innertube/src/main/kotlin/re/muwmix/yuma/innertube/pages/PlaylistPage.kt) |
| 52 · 核验 | **未登录与个性化首页降级**　上游为新发行和首页提供非个性化回退。降级仅限公共内容，私人资料库不能回落到游客结果并覆盖账号缓存。 | 登录过期、地区无内容、短暂断网、个性化恢复。 | [YouTube](https://github.com/rukamori/core/blob/c331f66f3cfb7b1dfcf77599eb284a9a4974c55a/src/main/kotlin/moe/rukamori/archivetune/innertube/YouTube.kt#L1163) → [HomeViewModel](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/home/HomeViewModel.kt) |

## 6. 扩展、互联、发布与工程结构

| 编号与状态 | 差异与处理建议 | 验收样本 | 上游 → Yuma |
|---|---|---|---|
| 53 · P1 | **把扩展重试预算交给宿主**　上游按媒体与模块计数，最多两次，错误消息限长 200。Yuma 可以统一限制单次请求与整次播放的总预算，避免多层重试相乘。 | 扩展反复请求重试、返回超长文本、用户跳歌，确认状态清理、取消和错误可见。 | [ModulePlaybackRecoveryPolicy](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/playback/ModulePlaybackRecoveryPolicy.kt#L44) → [AddonManager](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/addons/src/main/kotlin/re/muwmix/yuma/addons/AddonManager.kt) |
| 54 · P1 | **扩展网络策略**　上游区分流与普通请求并共享代理、DNS 与网络开关。Yuma 的脚本环境已有内存约束，补查宿主发出的网络是否也服从用户设置。 | 离线、代理认证、断网、取消、跨域重定向。错误提示不带凭据。 | [ModuleNetworkPolicy](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/modules/ModuleNetworkPolicy.kt#L24) → [QuickJsAddonRuntime](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/addons/src/main/kotlin/re/muwmix/yuma/addons/QuickJsAddonRuntime.kt) |
| 55 · P2 | **按能力声明扩展接口**　上游把音源扩展到歌词、元数据、Canvas。Yuma 可先定义只读结果、来源优先级、超时和失败回退，避免让脚本直接修改数据库。 | 旧扩展不声明新能力仍可用，扩展失败不清空内置内容。 | [ModuleContentRepository](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/modules/ModuleContentRepository.kt) → [AddonManager](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/addons/src/main/kotlin/re/muwmix/yuma/addons/AddonManager.kt) |
| 56 · 核验 | **脚本资源上限**　双方都有运行时约束。比对每个任务创建和销毁成本，并区分脚本超限、网络失败、宿主取消，避免重复建立脚本引擎。 | 重复加载卸载、超大返回值、超时后下一次仍可运行。 | [ModuleRuntime](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/modules/src/main/kotlin/moe/rukamori/archivetune/modules/ModuleRuntime.kt#L360) → [QuickJsAddonRuntime](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/addons/src/main/kotlin/re/muwmix/yuma/addons/QuickJsAddonRuntime.kt#L69) |
| 57 · P2 | **返回手势归属**　上游把返回优先级写成可测策略。Yuma 要覆盖播放器、歌词层、视频、底部弹层、系统对话框与登录页，优先响应当前窗口最上层。 | 一次返回只关闭一层，预测返回取消后页面、播放进度不变。 | [BackOwnershipPolicyTest](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/test/kotlin/moe/rukamori/archivetune/ui/back/BackOwnershipPolicyTest.kt) → [ScaffoldShell](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/ui/scaffold/ScaffoldShell.kt) |
| 58 · 核验 | **界面状态恢复**　对比首页条目的稳定标识和列表状态保存。仅复用在换源、刷新和返回时可验证的状态修复，保持 Yuma 的视觉系统。 | 快速切换分类、旋转和返回后，列表内容与滚动位置对应。 | [HomeScreenComponents](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/ui/screens/HomeScreenComponents.kt) → [QuickPicksSection](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/ui/screens/home/QuickPicksSection.kt) |
| 59 · 核验 | **Spotify 分页同步**　上游 [修复提交](https://github.com/rukamori/ArchiveTune/commit/f39f7cd096635a25c64cebfaa6d5dcf17350148c) 涉及资料库分页。Yuma 已走独立同步路径，只移植边界样本。 | 空页、重复游标、最后一页不足、夹杂本地音轨、重复歌曲与总数变化。 | [SpotifyPlaylistViewModel](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/spotify/SpotifyPlaylistViewModel.kt) → [SpotifyPlaylistSync](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/spotify/sync/SpotifyPlaylistSync.kt) |
| 60 · 保留 | **跨平台歌单匹配**　上游有候选替换测试。Yuma 已有转移和本地文件过滤，重点保护曲序、重复实例与用户指定版本。 | ISRC 相同但版本不同、同名不同歌手、本地文件和匹配失败可重试。 | [ImportSongResolverTest](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/test/kotlin/moe/rukamori/archivetune/playlistimport/ImportSongResolverTest.kt) → [PlaylistCopier](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/playlistcopy/PlaylistCopier.kt) |
| 61 · 保留 | **安装包选择**　个人版有包名、ABI 和发布源约束。上游的缺包跳转建议仅作兜底，不能绕过版本和来源匹配。 | 缺 APK、错包名、错架构、预发布降级都不得直接安装。 | [AppUpdateInstaller](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/utils/AppUpdateInstaller.kt) → [UpdaterReleaseFeedTest](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/test/kotlin/re/muwmix/yuma/utils/UpdaterReleaseFeedTest.kt) |
| 62 · 保留 | **服务职责**　上游有独立流解析、队列仓库和错误策略，但主服务仍编排大量工作。Yuma 已有播放恢复、服务绑定、媒体库分层。按职责迁移策略与测试，不整体替换服务。 | 模拟解析、重试、取消和重连，无需启动完整界面即可验证。 | [MusicService](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/playback/MusicService.kt) → [MusicService](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/playback/MusicService.kt) |
| 63 · 核验 | **云备份的适用范围**　上游有 GMS 备份实现。个人构建为 FOSS arm64，优先完善本地恢复与可移植文件，不引入新的 GMS 运行时要求。 | 无 Google 服务设备上导出、导入和恢复流程独立完成。 | [DriveBackupRepository](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/gms/kotlin/moe/rukamori/archivetune/backup/drive/DriveBackupRepository.kt) → [BackupRestoreViewModel](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/storage/BackupRestoreViewModel.kt) |
| 64 · 核验 | **离线策略与网络状态分离**　上游集中表达“是否允许请求”。网络可用不代表用户允许联网。先列出封面、歌词、Canvas、脚本和预取入口，再按请求用途接入。 | 网络在线但用户限制流量时，自动后台请求停止，本地曲库仍可用。 | [NetworkGatekeeper](https://github.com/rukamori/core/blob/c331f66f3cfb7b1dfcf77599eb284a9a4974c55a/src/main/kotlin/moe/rukamori/archivetune/innertube/NetworkGatekeeper.kt) → [NetworkConnectivityObserver](https://github.com/GeorgieWu/YumaPlayer/blob/bc22cf1f27c835bc9bbfdaa488fef3b959e24d5f/app/src/main/kotlin/re/muwmix/yuma/utils/NetworkConnectivityObserver.kt) |

## 7. 未合并与反向证据

以下 6 条在本次查询时仍开放，已核对变更文件。它们适合生成复现场景，不作为当前实现能力的证据。

| 上游补丁 | 关联位置 | Yuma 可做的最小验证 |
|---|---|---|
| [#1678](https://github.com/rukamori/ArchiveTune/pull/1678/files) | QueueRemoval、Queue、MusicService | 双播放器切换后撤销，确保队列身份匹配。它也说明已合并的撤销修复未覆盖全部情况。 |
| [#1677](https://github.com/rukamori/ArchiveTune/pull/1677/files) | DatabaseDao | 同一专辑同时本地与在线保存时，优先本地但保留手动选择版本。 |
| [#1679](https://github.com/rukamori/ArchiveTune/pull/1679/files) | DownloadedSongLibraryPolicy、DownloadRepository | 将“下载完成”和“加入曲库”分开定义。删除下载不能误删收藏，批量和单首一致。 |
| [#1665](https://github.com/rukamori/ArchiveTune/pull/1665/files) | AppUpdateUseCase、Updater | 无匹配安装包时明确提示，提供该版本发布页链接，保留个人版过滤。 |
| [#1174](https://github.com/rukamori/ArchiveTune/pull/1174/files) | LyricsEnhanced | 用泰卢固语组合字符和 emoji 验证逐字高亮不会拆字形。 |
| [#1472](https://github.com/rukamori/ArchiveTune/pull/1472/files) | AiLyricsDocument、AiTextService | TTML 送入翻译前保留行标识和时间轴，返回后对齐，禁止原始标签进入显示。 |

还需要保留的反例包括 [#1635 私有 DNS](https://github.com/rukamori/ArchiveTune/issues/1635)、[#1639 歌词卡顿](https://github.com/rukamori/ArchiveTune/issues/1639)、[#1644 推荐消失](https://github.com/rukamori/ArchiveTune/issues/1644)、[#1654 删歌撤销](https://github.com/rukamori/ArchiveTune/issues/1654)。这些是用户报告，不能直接推断 Yuma 有同样缺陷，也不能认定上游已有的改动完全解决问题。

## 8. 落地顺序与验证边界

1. 此次只实施登录页面相关改动。保留 Yuma 的移动端 User-Agent、PoToken 读取与现有认证后端。ArchiveTune 的页面释放、完整 Cookie 检查、真实域名判断、主动跳转和自动跳转区分是本次采用的部分。为兼容现有业务，合并脚本直接返回数据，不给页面注册长期可调用的原生对象。仅信任 YouTube 与 accounts.google.com 的 HTTPS 入口和手动 Intent 回退。未复制会清理其他 WebView 的全局重置。
2. 接下来按数据完整性拆成三个独立变更。先做备份恢复中断测试，再做下载变更判定，最后统一账号节点与索引。每个变更先保留能在旧实现失败的样本。
3. 然后单独做队列状态、歌词保护、网络回退和前台抢占。每项记录旧版基线、变更后指标和撤回条件。暂不引入新的服务、默认地区、扩展来源或账号体系。
4. 构建验证使用 FOSS mobile arm64 debug。安卓 WebView 真机仍需覆盖实际登录、二次验证、换号、年龄验证恢复、后台切换与重启。测试数据使用虚构账号和本地响应，日志不记录真实 Cookie、完整跳转地址和账号标识。

## 9. 按发布版本回查

阅读时先看版本，再按索引中的提交和文件定位。近期五个版本以外的早期发布保留在离线索引的“发布”页。

| 版本 | 建议优先看的改动 | 对 Yuma 的取舍 |
|---|---|---|
| [14.1.0](https://github.com/rukamori/ArchiveTune/releases/tag/v14.1.0) | 播放客户端、导入匹配、多语言、息屏控制 | 复用导入与格式化测试，保留 Yuma 的播放器视觉体系。 |
| [15.0.0](https://github.com/rukamori/ArchiveTune/releases/tag/v15.0.0) | 解析重构、下一首预载、播放恢复、下载 | 结合条目 13–14、20–24 验证数据身份、前后台任务和缓存。 |
| [15.1.0](https://github.com/rukamori/ArchiveTune/releases/tag/v15.1.0) | 脚本执行、资料库同步、车机、播客、Canvas | 分清后台任务与功能扩展。先验收主线程与弱网行为，再扩展内容类型。 |
| [16.0.0](https://github.com/rukamori/ArchiveTune/releases/tag/v16.0.0) | 扩展系统、组件、歌词、资料库和本地音乐 | 比较宿主控制的重试预算与下载恢复；Yuma 已经有独立 JS 扩展模块。 |
| [16.1.0](https://github.com/rukamori/ArchiveTune/releases/tag/v16.1.0) | 地址族降级、账号兼容、同步歌词、媒体会话 | 优先引入数据样本和网络场景。硬件证明及服务端能力需另行明确产品用途，未纳入修复。 |
| [主分支额外提交](https://github.com/rukamori/ArchiveTune/commit/2973fbbeb805235d159dc7e2f54c04827f8eed49) | 快速推荐刷新重置 | 对照管理器状态复现，不能算入 16.1.0 的发布能力。 |

**容易误移植的变更**

- [旧系统歌词崩溃修复](https://github.com/rukamori/ArchiveTune/commit/ee8a3bf9beae7fe9b3e1029f6d5aceb92bddd2b6) 通过特定库的混淆规则处理 API 26–28 诊断调用。先确认目标类存在再做 Release 真机复现。不能从 Debug 测试通过推断该问题不存在。
- [IconPack 清理工作流](https://github.com/rukamori/IconPack/commit/5dbb40567cc7b7f1081ce280e200563451f4fcbe) 及其近期删除记录属于资源维护。Yuma 的个性化包名和快捷方式另有测试，不应同步删除清单。
- [歌词子模块移除来源](https://github.com/rukamori/lyrics/commit/182e0d3a86bb94c9f5e5b7d90b8f91f7cee1c8ec) 与历史功能提交相反。确认子模块锁定版本后再判断可用能力。
- [根工程 clean 任务修复](https://github.com/rukamori/ArchiveTune/commit/3440e26a446d5fd286f087911c62136e6d251696) 只对缺失根任务的构建有意义。检查任务图即可，没必要清理用户缓存。

## 10. 本次实际验证

- 运行 `gradlew.bat --offline :app:testFossMobileArm64DebugUnitTest --tests "re.muwmix.yuma.ui.screens.login.*"`，7 项通过。覆盖跳转、可信入口、域名、Cookie 完整性与合并、异步回调重启和切换 Cookie。
- 用虚构网页数据运行合并后的 JavaScript，检查配置对象、内嵌脚本与非 YouTube 来源。此项为脚本级验证。
- 离线索引通过本地脚本检查数据条数、64 组双向文件路径、筛选、翻页、按提交和 Issue 编号搜索。源码链接对照仓库树验证，未逐一请求 GitHub 网页。
- 未使用真实 Google 账号，未跑真机、全量测试或发布构建。尚未实施的 59 条包含已有功能与待复现的线索，不能视为 59 个已确认缺陷。
