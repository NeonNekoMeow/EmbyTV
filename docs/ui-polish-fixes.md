# 播放器侧边菜单与媒体详情页 UI/交互修复记录

本文件记录 13 项 UI/交互修复的根因、实现位置与测试覆盖（P0 3 项、P1 6 项、P2 4 项）。属于历史修复记录；播放器连续数值已改为底部 HUD 数值调节器并新增弹幕/片头片尾跳过/Trakt/预告片等能力，当前行为以 `AGENTS.md` 与 `docs/` 专题文档为准。
资源文案遵循当前仓库的单语言约定：仅维护 `app/src/main/res/values/strings.xml`（
`ResourceStringsCompletenessTest` 明确校验不存在 `values-*` 翻译文件）。

## 修复清单

| 编号 | 问题 | 根因 | 实现位置 | 测试 |
|---|---|---|---|---|
| P0-1 | 字幕面板 4 条轨道同时打勾，关闭项无勾 | `Media3PlayerEngine.syncTracks` 在流未匹配时回退到组内 `trackIndex`（单轨组均为 0），多条字幕 `embyIndex` 冲突；勾选状态只比较 `embyIndex` | `core/player/Media3PlayerEngine.kt` 为每条轨道分配唯一 Emby 索引（匹配 → 未消费流顺序 → 唯一合成负索引）并补充 external `application/*` mime 匹配；`feature/player/PlayerPrototypeModels.kt` 新增纯函数 `buildSubtitleTrackChoices`，严格单选、`关闭字幕` 仅 `selectedSubtitleTrack == null` 选中 | `PlayerPrototypeModelsTest.subtitleChoices_fourTracks_strictSingleSelection_andOffWhenClosed`、既有 `subtitleChoices_tracksThenOff_withRealTagsAndCurrentSelection` |
| P0-2 | 侧边面板透底、底层 HUD/进度条/“...”按钮/JPBD/信息图标穿透并抢焦点 | `PlayerHud` 在面板打开时仍组合（仅禁用交互），面板背景 `0xCC1A1A1F` 半透明，信息浮层/Toast 未隐藏 | `PlayerPrototypeUi.kt`：`PanelBg = 0xFF1A1A1F` 不透明、`Mask = 0x8C000000` 全屏遮罩；`PlayerScreen.kt`：面板打开时不组合 `PlayerHud`（顶部/底部/进度条/dock/JPBD/信息按钮全部消失）、隐藏 `PlayerInfoOverlay` 与 `PlayerToastHost`；根 `onPreviewKeyEvent` 面板分支消费方向/确认键，焦点仅在面板行；关闭后恢复 HUD 与触发按钮焦点 | 静态/真机自检；焦点移动纯函数沿用 `focusMovement_matchesPrototypeRules` |
| P0-3 | 字幕被底部控制栏按钮/进度条遮挡；面板打开时可能落入面板区域 | 字幕 `bottomPaddingFraction` 固定 0.08，未感知 HUD 显隐与面板占位 | `EnginePlaybackConfig.kt`：`media3SubtitleBottomPadding(position, controlsVisible)`，HUD 可见且 BOTTOM 时 0.40、隐藏恢复 0.08、TOP 保持 0.80；`PlayerScreen.kt` 的子幕覆盖层接收 `hudVisible` 与面板 `rightInset`（面板打开时右侧收缩 800 设计 px） | `PlayerPrototypeModelsTest.subtitleBottomPadding_liftsOnlyWhileControlsVisible` |
| P1-4 | 详情页主按钮显示完整文件名/容器/发布组 | `DetailPlayButton` 在续播时拼接 `version.name` | `DetailPrototypeModels.kt`：`PlayButtonUi` 追加 `progressMs/durationMs`，新增 `buildPlayButtonLabel(mode, progressMs, durationMs, versionName)`（永不返回版本名，续播仅返回简短时钟）；`strings.xml` 新增 `detail_action_continue_plain`、`detail_play_continue_progress`；`DetailScreen.kt` 主按钮只显示 播放/重新播放/继续播放（· 集号或 mm:ss），宽度上限 1000 设计 px、`maxLines=1` + 省略 | `DetailPrototypeModelsTest.playButtonLabel_neverShowsVersionFileName_andKeepsShortProgress`、既有 `playButton_stateFollowsWatchedStateAndProgress` |
| P1-5 | 版本卡标题被徽标挤压截断成“厨房春光 (20...” | 分辨率徽标、标题、“当前”徽标挤在同一 `Row` | `DetailScreen.kt` `DetailVersionCard` 改为左右两列：左列标题占满宽度最多两行省略 + 第二行技术信息单行省略，右列纵向排列分辨率与“当前”徽标；保持 460×150 卡片规格与既有焦点态 | 真机/截图自检；卡片尺寸常量 `VERSION_CARD_WIDTH/HEIGHT` 不变 |
| P1-6 | 演职人员重复、头像缺失、姓名截断、人数时有时无 | `buildCastUi` 仅按姓名 `distinctBy` 且导演/编剧仅有姓名无 profilePath/person id；人数 Text 透明度绑定当前焦点区 | `core/tmdb/TmdbModels.kt`：`TmdbCastDto/TmdbCrewDto` 读取 `id`/`profile_path`，`TmdbMetadata.crew` 保存 crew 人员；`TmdbCastMember.id`；`DetailPrototypeModels.kt`：`DetailCastUi.roles/personId`，`buildCastUi` 按 TMDB person id（缺失时规范化姓名）去重并合并多职务，演员在前/导演编剧在后，crew 头像路径同步映射，缺图统一 Lucide User 剪影；`strings.xml` 新增 `detail_cast_actor`、`detail_cast_role_separator`；`DetailScreen.kt` `castRoleText` 合并展示（如“饰 X / 导演”“演员 / 编剧”），人数恒等于去重卡片数且始终显示 | `DetailPrototypeModelsTest.cast_deduplicatesByPersonId_mergesRoles_andKeepsSameNameDifferentPeople`、`cast_mergesSamePersonWithoutIdsByNormalizedName_andFallbackCountMatchesCards`、既有 `cast_combinesTmdbCastWithDirectorsAndWriters` |
| P1-7 | “按 OK 复制”提示常驻 | 提示无焦点条件 | `DetailPrototypeModels.kt`：`shouldShowDetailCopyHint(focusArea, sheetOpen)`；`DetailScreen.kt` 仅在 INFO 区获得焦点且无季弹层时渲染该提示；复制逻辑与成功/失败 Toast 仍仅 INFO 点击触发 | `DetailPrototypeModelsTest.copyHint_onlyShownWhileInfoPanelFocusedWithoutSheet` |
| P1-8 | 首集仍显示可用“上一集” | 菜单只在相邻集存在时才加入上一集/下一集，缺少禁用态 | `PlayerPrototypeModels.kt`：`episodeNeighborAvailability(episodes, currentEpisodeId)`；`buildMoreChoices` 对剧集始终输出上一集/下一集并带 `enabled`；`PlayerPrototypeUi.kt` `PanelOptionRow` 新增 `disabled`（仍可聚焦、降低对比度、onClick 为空）；`PlayerScreen.kt` 激活前校验 `choice.enabled` | `PlayerPrototypeModelsTest.episodeNeighbors_firstLastAndSingleEpisodeAvailability` |
| P1-9 | 右侧主演/导演/上映文字压在亮背景，导演换行错位 | 右侧署名无局部遮罩，标签/值字号与行高不一致且值无 weight | `DetailScreen.kt` `DetailCredits` 增加右下局部渐变暗化遮罩，标签与值统一 24sp + 1.35 行高、顶部对齐、值 `weight(1f)` 换行省略；左侧标题/概览布局不变 | 真机/截图自检 |
| P2-10 | 面板后方残留 JPBD 与 (i) 图标 | 同 P0-2 | 同 P0-2（HUD 整体不组合，关闭恢复） | 同 P0-2 |
| P2-11 | 色彩空间显示 `bt709` | 直接透传 Emby 原始值 | `DetailPrototypeModels.kt` 新增 `formatColorSpace`（`bt709→BT.709`、`bt2020nc/bt2020c→BT.2020`、`bt601→BT.601`、`smpte2084→SMPTE 2084`），`buildMediaGroups` 使用 | `DetailPrototypeModelsTest.colorSpaceFormatter_normalizesBt709AndBt2020`；既有 `mediaGroups_includeRealSpecsAndHideMissingRows` 更新为 `BT.2020` |
| P2-12 | 详情信息面板内容偏空、高度固定 | 静态行模型固定 `INFO_CARD_HEIGHT=478`，缺少内容自适应高度估算 | `DetailPrototypeModels.kt`：`INFO_CARD_MIN_HEIGHT=220`、`detailInfoCardHeightPx(aboutRowCount, ratingCount, mediaRowCount)`、`detailBelowRows(..., infoCardHeightPx)`；`DetailScreen.kt` 按实际行数估算传入并给面板 `heightIn(min=220 设计 px)`；保持内边距、四组信息顺序、无评分数据时隐藏评分 | `DetailPrototypeModelsTest.infoCardHeight_adaptsToContentAndUpdatesScrollLayout`、既有滚动偏移测试保持通过 |
| P2-13 | 播放器左下重复显示“正在播放 · 片名” | 底部 meta-row 左侧重复顶部标题 | `PlayerPrototypeUi.kt` `PlayerBottomBar` 移除左侧重复片名文本，仅保留右侧时间与进度条；顶部标题/副标题不变 | 真机/截图自检 |

## 边界保持

- 详情页深滚动顶部裁切卡片/返回按钮重叠、字幕面板底部截断与无滚动条、字幕轨道原始命名与右侧当前值、全局/原型焦点样式（白底高亮等）均保持现状，未修改。
- 未新增依赖、未改后端接口/数据模型语义、未改播放内核解析与进度上报行为、未改 `PlayerActivity` extras 约定。
- 所有新增文案均加入 `values/strings.xml`，无硬编码中文；`ResourceStringsCompletenessTest` 保持通过。
