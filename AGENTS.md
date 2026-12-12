# AGENTS.md
> 项目：离线缓存轨迹采集系统
> 目标：旧安卓手机作为采集端，本地缓存定位点、去重、网络恢复后批量明文上报；后端接收、存储、提供轨迹查询。

## 项目整体目标
1. 采集端（原生 Android Kotlin）
   - 读取设备位置：优先 GPS，FusedLocationProvider 融合定位兜底
   - 本地 Room 持久化，点位过滤、距离+时间去重、精度过滤
   - 监听网络状态，联网时批量明文 JSON 上传待上报点位
   - 上传成功标记；失败保留，等待下次联网重试
   - 后台保活，区分静止/移动动态调整定位间隔，控制耗电
2. 服务端（自建接口）
   - 接收明文 JSON 批量 POST：`{id, points}`，id 为采集端生成的随机 uuid
   - 基础校验、入库，并将请求 id 原路返回
   - 后续迭代：轨迹查询、导出、设备管理
3. 核心原则：不依赖第三方定位云、轨迹 SaaS，数据自主可控。

## 技术栈约定
### 移动端（强制：Kotlin 原生 Android）
- 定位：`FusedLocationProviderClient`（Google 融合定位，省电优先）
- 本地存储：Room + SQLite
- 网络监听：`ConnectivityManager.NetworkCallback`
- HTTP：OkHttp
- 载荷：明文 JSON `{id: uuid, points: []}`，不使用 gzip
- 协程：Kotlin Coroutines + Flow
- 最低适配：Android 8.0（API 26，适配旧废旧手机）
- 保活：前台服务 + 常驻通知（安卓后台限制强制要求）
- 权限：ACCESS_FINE_LOCATION、ACCESS_COARSE_LOCATION、FOREGROUND_SERVICE、POST_NOTIFICATIONS

### 后端
- 可选：Go（高性能优先） / PHP（快速验证）
- 数据库：MySQL
- 接口：POST 接收明文 JSON `{id, points}`，返回 json `{id, error|result}`，其中 `id` 为请求 id 原路返回：
  - 成功：`{"id":"<原请求 uuid>","result":{"code":200,"message":""}}`，`result` 非 null 即视为上报成功
  - 失败：`{"id":"<原请求 uuid>","error":"..."}`，`error` 非 null/非空即视为失败，采集端保留点位等待重试
  - 采集端只展示返回的 `id`，不校验是否一致

## 业务规则（强制遵守）
### 点位入库规则
- 过滤：`accuracy > 100m` 的点位直接丢弃
- 去重策略：
  - 距离阈值：与上一条有效点距离 ≥ 20m → 保存
  - 时间兜底：距离很近，但间隔 ≥ 90s → 强制保存一条，避免轨迹断线
- 表字段：
  - lat: Double
  - lng: Double
  - alt: Double?
  - speed: Float?
  - accuracy: Float
  - located: Long（时间戳 ms）
  - source: String（gps / network）
  - uploaded: Int（0=待上传，1=上传成功）
- 禁止：重复点位大量入库

### 上报策略
- 无网络：只写本地库，不上传
- 网络恢复：批量读取 `uploaded=0`，单次最多 50 条打包
- 请求体：明文 JSON `{"id":"<uuid>","points":[...]}`，请求头 `Content-Type: application/json`，不使用 gzip
- `located` 上报为设备本地时区的 `Y-m-d H:i:s` 字符串，本地库仍存毫秒时间戳
- 上传成功：标记 `uploaded = 1`
- 上传失败：不修改状态，等待下一轮网络检测重试
- 退避：连续多次上报失败，拉长轮询间隔

### 省电策略
- 移动状态：定位间隔 10～30s
- 静止状态：定位间隔 3～5 min
- 不持续高频唤醒 GPS；依靠 FusedLocation 自动切换定位源

## 配置与安全
- 服务器地址、API Key 放配置，禁止硬编码
- 接口增加简单鉴权（ApiKey 放在 Header）
- 本地日志定期清理，防止数据库膨胀

## 禁止事项
- 不接入第三方轨迹平台、定位付费服务
- 不逐条实时上报点位，流量浪费
- 不跳过精度校验、不去重
- 不绕过前台服务，依赖不稳定后台隐式监听

## 后续迭代清单
- 电子围栏告警
- 轨迹回放页面
- 多设备管理
- 点位自动归档清理
- 上报失败告警

## 给 AI 的指令
你作为开发助手，收到需求优先阅读这份 AGENTS.md。新增代码、修改逻辑、排错，全部对齐上面业务规则；如果需求和 AGENTS.md 冲突，先提醒我确认，不要直接实现。

如果你要，我可以再给你一份：这个 Kotlin 项目的 `build.gradle` + Room Entity + 定位+上报主流程骨架。