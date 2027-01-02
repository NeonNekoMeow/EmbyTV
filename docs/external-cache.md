# 外部元数据与图片 24 小时持久化缓存

## 语义

- TMDB（config / detail / search / season）与 MDBList（ratings）全部从**成功写入时刻**起缓存 24 小时。
- 图片按 URL 记录成功抓取时刻，同样 24 小时；读取命中不延长 TTL（非滑动访问续期）。
- 进程被杀、应用重启、设备重启后缓存与剩余有效期继续有效，重启不会重新获得完整 24h。
- 失败、空结果不写缓存；未配置 API Key 时不读缓存、不发请求。
- 缓存文件不包含 API Key、token、Authorization 或完整请求 URL。

## 落盘位置与格式

```
filesDir/
├── external_cache/
│   ├── tmdb_v1.json              # TmdbCacheStore，最多 500 条 LRU
│   ├── mdblist_v1.json           # MdblistCacheStore，最多 500 条 LRU
│   ├── leaderboards_v1.json      # LeaderboardCacheStore，douban_movies/douban_series/trakt_movies/trakt_series 四个 key，最多 20 条 LRU
│   └── image_freshness_v1.json   # ImageCacheFreshnessIndex，sha256(url)->fetchedAt，最多 5000 条 LRU
└── emby_image_cache/             # Coil DiskCache，256 MiB
```

- 每个文件带 `version`，版本不匹配 / JSON 损坏静默丢弃重建；写入为临时文件 + 原子替换。
- `tmdb_v1.json` 当前 `version=2`（新增 Logo 路径后旧缓存整体失效重建）；`TmdbImagePaths`/`TmdbMetadata` 均保存选中的 `logoPath`。
- 过期条目在加载时校验：`storedAt <= now`、`now < expiresAt`、`expiresAt - storedAt <= 24h`、
  `now - storedAt < 24h`；回拨时钟导致的未来条目丢弃。
- 保存/清除 TMDB 或 MDBList Key 时 `invalidateCache()` 清空对应内存并删除磁盘文件。
- `leaderboards_v1.json` 当前 `version=2`（榜单按电影/剧集拆成四行后旧缓存整体失效重建），只缓存搜索页榜单展示数据
  （`douban_movies`、`douban_series`、`trakt_movies`、`trakt_series` 四个 key），写入起 24h 失效、读取不续期；
  每行独立写入：豆瓣电影单集合成功即写，豆瓣剧集需华语+全球两集合都成功才写（单边成功仍展示但不写缓存），
  Trakt 电影/剧集各自端点成功分别写入对应 key；失败/空结果不缓存；Trakt Client ID 为空时不读缓存、不发请求；
  缓存不随换服/登出/重置设置清除。

## 图片策略

- `ImageCacheFreshnessInterceptor`（注册到 Coil `ComponentRegistry`）：
  - 无时间戳：正常请求，成功后记录 `now`（兼容升级前已有 Coil 磁盘缓存）；
  - `now - fetchedAt < 24h`：正常走内存/磁盘缓存，不更新时间戳；
  - 过期：请求设置 `memoryCachePolicy = WRITE_ONLY` 与 `diskCachePolicy = WRITE_ONLY` 强制网络刷新，
    成功后覆盖 Coil 磁盘缓存并写入新时间戳；失败不更新时间戳。
- 设置页「清除图片缓存」清空 Coil memory/disk 与时间戳索引；退出登录只清内存缓存。

## 测试入口

- `TmdbRepositoryTest` / `MdblistRepositoryTest` / `LeaderboardRepositoryTest`：24h 边界、重启命中、失效后重拉、失败/无 Key 行为。
- `TmdbCacheStoreTest` / `MdblistCacheStoreTest` / `LeaderboardCacheStoreTest`：边界过期、读取不续期、时钟回拨、LRU、损坏文件容错。
- `ImageCacheFreshnessIndexTest`：图片新鲜度策略、索引持久化、清空、LRU、损坏文件容错。
