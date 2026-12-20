# ArchiveTune 播放优化复查

本次对照 YumaPlayer `ci-build` 合并提交 `29225475`、[ArchiveTune 2973fbbe](https://github.com/rukamori/ArchiveTune/tree/2973fbbeb805235d159dc7e2f54c04827f8eed49) 和其锁定的 [core c331f66f](https://github.com/rukamori/core/tree/c331f66f3cfb7b1dfcf77599eb284a9a4974c55a)。ArchiveTune 的两个版本与[上次评估](archivetune-review-2026-12-18.md)一致。以下建议针对合并后的代码。除评分实验外，结论来自代码对照，尚未在手机上复现。

## 建议实施顺序

### 1. 分开处理搜索失败和无匹配

ArchiveTune 的 [OfficialAudioResolver](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/playback/OfficialAudioResolver.kt#L39-L68) 在请求失败时退出，不写入“不可用”结果。它也会继续向外传递取消信号。这条规则可以分别用于两个场景。

- **Spotify 连续跳歌**。Yuma 的 [MusicServicePlayback](../../app/src/main/kotlin/re/muwmix/yuma/playback/service/MusicServicePlayback.kt#L76-L99) 在系统显示联网时会把解析抛出的 IOException 也记为未匹配。[StreamErrorRouter](../../app/src/main/kotlin/re/muwmix/yuma/playback/recovery/StreamErrorRouter.kt#L40-L90) 先查未匹配标记，再处理网络异常，可能直接提示没有音源并跳歌。标记有效期为 10 分钟，会影响预取。用户重新点播时会强制清除此标记。建议请求出错走有限重试，保留异常类型和原始原因，仅在搜索完成且没有合格候选时记录未匹配。专辑补查失败、元数据缺失也应单独区分。
- **MV 恢复**。[MusicVideoResolver](../../app/src/main/kotlin/re/muwmix/yuma/playback/video/MusicVideoResolver.kt#L49-L103) 将接口结果转成可空值，后续搜索也这样做。两路都出错时可能把“无视频”缓存 5 分钟。建议仍允许第二路成功，但只在所有适用查询正常完成且没有视频时缓存未命中。

验收时让设备保持联网，分别模拟超时、临时断流、取消、成功空列表和成功但候选不合格。前两种恢复网络后应能立即重试，取消不触发跳歌，后两种仍能跳过并避免循环。历史日志中的 `REJECTED` 本身不能证明曾发生超时。

### 2. 避免取消预加载时中断正在点播的同一首歌

ArchiveTune 的 [ResolveAudioStreamUseCase](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/playback/stream/ResolveAudioStreamUseCase.kt#L59-L259) 分别统计播放和预加载的使用者，并在写缓存前复核网络配置。Yuma 的 [PlaybackStreamFetcher](../../app/src/main/kotlin/re/muwmix/yuma/utils/resolver/PlaybackStreamFetcher.kt#L48-L80) 由首个调用者执行解析，它被取消时，等待同一结果的调用者也会收到取消信号。现有 [StreamPrefetcher](../../app/src/main/kotlin/re/muwmix/yuma/playback/engine/StreamPrefetcher.kt) 已对预取写回做了检查，仍需覆盖共享解析期间的取消。

建议让仍在等待的前台请求接管或重试，最后一个使用者离开才取消底层请求。复用条件还应考虑账号、实际选择的客户端、计费网络和播放上下文。保留下载的独立路径。验收应覆盖预取 B、点播 B、取消旧预取，以及同曲切账号或切换网络时旧结果延迟返回。记录首次出声延迟和实际请求数。

### 3. 增加 YouTube Music 同步歌词候选

[ArchiveTune core](https://github.com/rukamori/core/blob/c331f66f3cfb7b1dfcf77599eb284a9a4974c55a/src/main/kotlin/moe/rukamori/archivetune/innertube/YouTube.kt#L2363-L2410) 优先解析行时间戳，失败后使用网页纯文本，并拼接所有文本片段。Yuma 的 [PlayerMetadataOps](../../core/innertube/src/main/kotlin/re/muwmix/yuma/innertube/playback/PlayerMetadataOps.kt#L23-L38) 只读首段。可先修复多段文本截断，再补充带时间戳的候选。保留用户手工歌词的优先级，歌词请求不阻塞播放。测试缺少时间戳、多段文本、空响应和切歌取消。

## 两套 Spotify 评分器的中文样本

用编译后的 Yuma [SpotifySearchScorer](../../spotifycore/src/com/muwmx/yuma/spotify/matching/SpotifySearchScorer.kt) 和 ArchiveTune [SpotifyMapper](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/spotifycore/src/moe/rukamori/archivetune/spotify/SpotifyMapper.kt) 做离线单候选实验。Yuma 先执行 `pickGeneric`，未通过再执行 `pickByTokenOverlap`。ArchiveTune 使用 `precompute` 和 `matchScorePrecomputed`，其[播放解析器](https://github.com/rukamori/ArchiveTune/blob/2973fbbeb805235d159dc7e2f54c04827f8eed49/app/src/main/kotlin/moe/rukamori/archivetune/spotify/SpotifyPlaybackResolver.kt) 的最低分是 0.35。表中每组三个结果依次对应时长差 0、+2、+3 秒，最后一行单独使用 0、+80 秒。

| 原始歌曲 | 人工构造的候选 | Yuma | ArchiveTune 得分 |
| --- | --- | --- | --- |
| 蓝莲花 · Xu Wei · 270 秒 | 蓝莲花 · 许巍 | 通过、通过、拒绝 | 0.65、0.65、0.61 |
| 蓝莲花 · Xu Wei · 270 秒 | 藍蓮花 · 許巍 | 全部拒绝 | 0.65、0.65、0.61 |
| 隨風而去 · Wu Bai · 192 秒 | 隨風而去 · 伍佰 | 通过、通过、拒绝 | 0.65、0.65、0.61 |
| 隨風而去 · Wu Bai · 192 秒 | 隨風而去 · 另一位歌手 | 通过、通过、拒绝 | 0.65、0.65、0.61 |
| 蓝莲花 · Xu Wei · 270 秒 | 隨風而去 · 伍佰 | 全部拒绝 | 0.65、0.45 |

ArchiveTune 归一化时会移除中文，两个空标题比较得到满分，仅标题权重就有 0.45。建议保留 Yuma 的匹配器，增加简繁标题比较和可靠的歌手别名证据，同时保留对翻唱、现场版、混音版的限制。避免只放宽时长容差。14 组样本只检验评分函数，未请求线上搜索，也未重建历史日志中缺失的真实候选列表。
