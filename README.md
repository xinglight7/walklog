# 散步记 v2.0

陪你把每一次散步记下来的 Android 小工具：点「开始散步」，它替你逐秒计时、画路线、算距离 / 配速 / 步数 / 热量估算；
回来后可以补照片、写两句日记、选个心情，还会记下散步时在听的歌和当时的天气。
**记录完全离线可用，数据只存在这台手机上。**

- 安装包：`docs/downloads/walklog.apk`（已签名，可直接装；也从展示页 https://xinglight7.github.io/walklog/ 下载）
- 版本：versionCode 2 / versionName 2.0（`com.dsh.walklog`，minSdk 24，targetSdk 33）
- 展示页：https://xinglight7.github.io/walklog/ （源码在 `docs/`，Pages 用 `main` 分支 `/docs`）
- 下载：https://xinglight7.github.io/walklog/downloads/walklog.apk （构建完自动同步到 `docs/downloads/`）
- Release：https://github.com/xinglight7/walklog/releases/tag/latest-apk （每次 `main` 构建自动更新，含 APK）
- 自动构建：`.github/workflows/build.yml`（构建 → `apksigner verify` → artifact → latest-apk Release → 同步 APK 到 Pages）
- 产品介绍与设计资料：`介绍.md`、`design/`（界面截图 `shot-*.png`）

## 怎么用

1. 打开 App → 待机页会提示哪几项权限还没允许（定位、身体活动、通知），点一下去授予
2. 点「开始散步」→ 手机可以放兜里、锁屏也行（前台服务 + 唤醒锁）
3. 中途要停就点「暂停」（计时冻结，GPS / 计步器 / 唤醒锁释放省电），继续后接着计；通知栏也能暂停 / 继续 / 结束并保存
4. 结束 → 在详情页补照片、选心情、写日记；「统计」看累计 / 周报月报 / 里程碑；「我的」可以导出备份

## 能记什么

**V2.0 在 V1（计时 / 距离 / 步数 / 配速 / 热量 / 路线 / 历史）的基础上补齐 P0–P3：**

| 层 | 内容 |
|---|---|
| P0 核心 | 逐秒计时（不依赖定位）、暂停 / 继续、距离（GPS + 网络定位，三层过滤）、平均速度 / 平均配速 / 当前配速、运动时间 + 墙钟总时长、ACSM 热量估算实时累加、历史记录与详情 |
| P1 生活记录 | 照片（相册多选、原生压缩最长边 1600、私有目录）、散步日记与心情（6 种 + 2000 字）、听歌记录（通知使用权，记歌名 / 歌手 / App / 大约时长）、天气（Open-Meteo，无需 Key）、高德瓦片底图 + WGS-84→GCJ-02 纠偏 + 地名反查、附近位置 |
| P2 统计 | 累计、周报 / 月报、近 7 天柱状图、里程碑（10 / 50 / 100 / 500 / 1000 km）、连续记录（不惩罚） |
| P3 体验 | 深浅主题、改身高 / 体重 / 性别、备份导出到「下载」+ 导入按 id 去重合并、详情页删除 / 编辑、杀掉进程恢复提示 |

### 距离过滤规则

- 精度差于 50 m 的点丢弃
- 原地抖动（小于定位精度，封顶 15 m）不计
- 超过 28.8 km/h 的跳点丢弃
- 暂停时 GPS 停；恢复后第一条定位重新起一段轨迹，不会跨暂停连出一条长线

### 热量估算

按美国运动医学会（ACSM）步行公式随整次平均速度实时累加：`VO₂ = 3.5 + 0.1 × 速度(m/min)`，速度超过 6.4 km/h 换跑步公式。
全 App 都标「估算」，不当精确测量；没有定位只有步数时热量为 0。

## 源码结构

| 路径 | 内容 |
|---|---|
| `app/src/main/assets/index.html` | 整个 App 的界面与逻辑（单文件） |
| `app/src/main/java/com/dsh/walklog/Walker.java` | 记录核心：逐秒计时、暂停、距离过滤、配速、热量、听歌、天气、照片 |
| `app/src/main/java/com/dsh/walklog/Tracker.java` | 单例与天气 / 地名 |
| `app/src/main/java/com/dsh/walklog/TrackService.java` | 前台服务（锁屏继续记、通知栏每秒刷新） |
| `app/src/main/java/com/dsh/walklog/NowPlayingService.java` | 听歌记录的通知使用权入口 |
| `app/src/main/java/com/dsh/walklog/PhotoStore.java` / `ExifUtil.java` | 照片压缩、私有目录、EXIF 方向 |
| `app/src/main/java/com/dsh/walklog/Store.java` / `MainActivity.java` | 本地存储、备份导出导入、WebView 壳与 JS 桥 |
| `tests/WalkerTest.java` | 核心逻辑单测（73 项） |
| `tests/test-page.mjs` | 页面逻辑测试（jsdom，169 项） |
| `tests/shot.mjs` | 无头浏览器截图与冒烟（生成 `design/shot-*.png`） |
| `build-apk.sh` | 免 Gradle 构建脚本（aapt2 + javac + d8 + zipalign + apksigner） |

## 本地构建

```bash
bash ./build-apk.sh
# 产出 build/walklog.apk，脚本最后会自动 apksigner verify
```

构建需要的环境变量（不要提交到仓库）：

| 变量 | 用途 |
|---|---|
| `KS_PATH` | 签名密钥（keystore）路径 |
| `KS_PASS` | keystore 口令 |
| `KEY_ALIAS` | 密钥别名 |
| `KEY_PASS` | 密钥口令 |
| `ANDROID_HOME`（可选） | 指向含 `build-tools/34.0.0` 与 `platforms/android-34` 的 Android SDK；不设就用本机自带工具链 |

GitHub Actions 仓库 Secrets（名称与工作流一致）：`WALKLOG_KS_B64`（keystore 的 base64）、`WALKLOG_KS_PASS`、`WALKLOG_KEY_ALIAS`、`WALKLOG_KEY_PASS`。
缺少 `WALKLOG_KS_B64` 时工作流直接失败，不会改用临时签名。

## 权限与隐私

| 权限 | 用途 |
|---|---|
| `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION` | 记路线、附近位置 |
| `ACTIVITY_RECOGNITION` | 读计步器 |
| `POST_NOTIFICATIONS` | 通知栏实时数据与「暂停 / 结束并保存」 |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_LOCATION` | 锁屏继续记（定位型前台服务） |
| `WAKE_LOCK` | 锁屏期间继续计时与定位 |
| `INTERNET` / `ACCESS_NETWORK_STATE` | 只用于高德瓦片、高德地名反查、Open-Meteo 天气 |

- 记录、历史、编辑、备份**完全离线可用**；没网时退回点阵底图 + 轨迹，不卡不报错
- 照片只在本机 App 私有目录，不自动上传
- 听歌记录要你手动去系统设置开「通知使用权」，只看媒体会话，不读其他通知内容；不开也能正常记散步
- 没有账号、没有云同步、没有统计 SDK；`allowBackup="false"`，不参与系统自动备份
- 卸载或清除数据会丢失本机记录，记得先在「我的」里导出备份

## 已知局限

- 热量、配速、步幅都是**估算**；没有定位只有步数时热量为 0（没法按 ACSM 算）
- 高德瓦片是网页瓦片（免 Key），长期大量使用可能被限流；被限流 / 没网时退回点阵底图 + 轨迹，不影响记录
- 听歌记录只记歌名 / 歌手 / App 和大约时长，不记录播放进度；有的 App 不上报媒体会话就记不到
- 天气是散步中定位点所在位置的实时天气（Open-Meteo），不是那一小时的历史天气
- 导出备份是 JSON + 照片文件名列表，**照片文件本身不在 JSON 里**（换手机迁移需手动拷）
- 室内 GPS 会漂，到户外走最准

## 版本更新

### v2.0（versionCode 2）

- **修**：计时逐秒走字——页面每 0.5 秒轮询真实时钟、通知栏每秒刷新（V1 的计时只在收到 GPS 点时刷新）
- **P0**：暂停 / 继续（释放 GPS、计步器、唤醒锁）；通知栏「暂停 / 继续 / 结束并保存」；距离三层过滤；平均速度、平均配速、当前配速（近 60 秒）；运动时间 + 墙钟总时长；ACSM 热量实时累加
- **P1**：照片多选与原生压缩、散步日记与心情、听歌记录、天气记录、高德瓦片底图 + WGS-84→GCJ-02 纠偏 + 地名反查、附近位置
- **P2**：统计页（累计、周报 / 月报、近 7 天柱状图、里程碑、连续记录不惩罚）
- **P3**：深浅主题、改身高体重性别、备份导出到「下载」+ 导入按 id 去重合并、详情页删除 / 编辑、杀掉进程恢复提示

### V1（v1.x）

- 基础能力：计时 / 距离 / 步数 / 配速 / 热量 / 路线 / 历史记录
- v2.0 可直接覆盖安装 V1，数据保留（同一把固定签名密钥）

## 测试

```bash
# 核心逻辑单测（需 JDK 与 org.json：Android 里自带的 org.json 在 JVM 上要单独放一个 json.jar）
mkdir -p /tmp/wk-test && javac -nowarn -cp /path/to/json.jar -d /tmp/wk-test tests/WalkerTest.java app/src/main/java/com/dsh/walklog/Walker.java
java -cp /tmp/wk-test:/path/to/json.jar WalkerTest
# 输出末行：73 passed, 0 failed

# 页面逻辑测试（需 jsdom）
JSDOM_PATH=/path/to/node_modules/jsdom node tests/test-page.mjs
# 输出末行：169 passed, 0 failed
```

> 页面测试会把它自己的 jsdom 时钟固定到 `day0`（2026-12-26 17:30），因为夹具里的记录时间是按那天写的；
> 不固定的话「今天 / 昨天」「本周 / 上月」这些断言会随真实日期漂移。
