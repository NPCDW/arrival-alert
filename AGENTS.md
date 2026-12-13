# arrival-alert 开发指南

本文件适用于整个仓库。先看 `git status --short` 和相关差异，保留工作区已有改动。[ZCode 计划](.zcode/plans/)记录各次需求和验收场景。按当前任务选择相关计划，结合调用入口、实现和测试核对现状。早期计划与现有行为有出入时，描述现状以代码为准。改变用户可见行为时，同步更新 [README.md](README.md) 和相关测试。

## 代码入口

项目只有 `:app` 模块，包名 `com.arrivalalert`。主代码在 [app/src/main/java/com/arrivalalert/](app/src/main/java/com/arrivalalert/)，[JVM 测试](app/src/test/java/com/arrivalalert/)按相同包结构组织。沿用 Java 17 和原生 Android View，界面使用中文。保持 `core/` 为可在 JVM 上直接测试的纯 Java 逻辑。

| 改动范围 | 入口与职责 |
| --- | --- |
| 页面和状态恢复 | `MainActivity` 负责导航、权限回调、通知跳转和草稿恢复，`Ui` 提供通用控件。 |
| 图与线路 | `RouteMapEditor` 编辑图，`RouteEditor` 摘取线路。`RouteMapView` 处理手势、选点和取景，`SubwayArtwork` 处理北京图绘制和路径几何。 |
| 行程监测 | `ReminderStrategy` 创建 `RideEstimator`，`RideService` 管理传感器和前台服务，`RideMonitor` 向行程页及站序页发布状态。 |
| 快捷开始 | `QuickStartSettingsView` 编辑配置，`QuickStartWindow` 匹配本地时间，`QuickStartGate` 控制前台提示次数。 |
| 数据与资源 | `LineStore` 和 `RouteCodec` 管理图、路径及行程快照，`QuickStartStore` 单独保存时段，`BuiltInMaps` 加载只读图。 |

## 线路和地图

- `RouteMap` 以 ID 区分地点。名称可空、可重复，换乘共用同一地点。每图 2～500 个地点、最多 2,000 条双向连接。坐标必须有限，连接需要两个不同的有效端点，同一对地点只能连接一次。图名和线路名必填，名称上限为 48 个字符。
- `RoutePlanner` 按起点、途经点添加顺序、终点逐段做广度优先搜索，优先连接段数最少的路径，等长时按存储的连接顺序决定。起终点必须不同，连续两个指定地点不能相同。只合并相邻分段的公共端点，保留其余重复经过的地点和连接。
- `RoutePath` 保存来源图 ID、2～80 个有序地点位置、对应的连接 ID 和途经点。`toLine()` 校验每段连接。使用站序下标跟踪每次经过，不能按名称或地点 ID 去重。仅改名时 `resolve()` 保留原路径，即使图中新增了捷径。
- 点图设置起终点、追加或移除途经点。重复途经点按序号移除，单次直接移除，无排序入口。选点不齐或规划失败时仍显示标记。保留草稿、缩放和平移，路径不变时不重置手动视野。
- 线路卡片、编辑、监测和站序页均在完整网络上叠加所选路径，初始按路径取景并保留周边线路。`setRouteOnly` 目前未在这些页面启用。取景与高亮要考虑弯折、站名边界、换乘符号、共线区段和重复经过。

## 启动和快捷时段

- 线路卡片和快捷确认都调用 `MainActivity.monitorRoute()`。检查来源图、传感器和末站名称后，按首站出发、正向、末站提醒创建行程，直接调用 `RideService.start()`。无加速度计仍可管理线路。`RidePlan` 支持正反向区间，目标必须在行进方向前方且有名称。
- 「快捷开始时段」入口在线路卡片上，列表只显示该线路的时段。新增时默认绑定当前线路，编辑可改绑。默认无时段。按本地分钟匹配 `[开始, 结束)`，允许跨午夜，拒绝相等端点。按时段存储顺序对命中的线路 ID 去重，忽略停用、未绑定、已删除、路径无效和末站未命名的记录。
- 冷启动或从后台恢复时，只在首页、线路列表和线路图检查。同一次前台访问只检查一次。编辑、监测、从通知进入行程以及权限框或系统设置返回时避免打断。旋转时保留选择和编辑草稿。
- 单条命中直接显示线路名与起终点，多条命中先选再确认。点「开始监测」后重查活动行程和线路，必要时等通知权限回调再继续。取消、时间到点或仅进入前台都不能自动启动监测。

## 识别和提醒

- 保持离线运行，无需联网、定位或附近设备权限。`ReminderStrategy.INERTIAL` 请求每 40,000 微秒采样一次。保留已存策略 ID `inertial_timetable`。新增方案时实现 `RideEstimator`，在 `ReminderStrategy` 注册，并核对采样来源、权限及设备可用性检查。
- `InertialRideEstimator` 使用 `SensorEvent.timestamp` 转换的单调毫秒时间。启动、已知方向的反向制动、手动确认匀速后的制动都需要滤波后幅度达标且方向一致的连续 **5,000 ms** 样本。幅度不足、方向不符、非有限数值或间隔超过 250 ms 都会中断候选计时。忽略重复及乱序样本，不得累加短脉冲或用 `tick()` 补足证据。
- 等待期间不按时长跳站。`WAITING` 或 `AT_STATION` 可手动确认匀速。自动计站还需制动冲量达标和至少 1,700 ms 的连续平稳信号。明显姿态变化或有效采样中断超过 2,500 ms 时，等待阶段重建基准，行驶阶段进入 `NEEDS_CALIBRATION` 并保持原站序，直到人工校准。
- `ArrivalAlerts` 按行程去重。首次满足 `BRAKING` 且 `plan.remainingStops(sample.stationIndex()) == 1` 时短振 120 ms 并尝试报站。按采样时间屏蔽此次振动和随后 30 ms 的电机干扰。目标站 `ARRIVED` 时振动 420 ms 并尝试发到站卡片。直接校准到目标只触发到站提醒。
- `RideNotifications` 保留 `subway_monitor` 和 `subway_arrival` 两个静音渠道及已有设置。常驻通知设置仅在首页展示，点常驻通知进入站序页。通知权限和渠道只控制卡片显示，振动、语音和应用内结果独立。保留旧通知跳转动作 `com.arrivalalert.SHOW_TIMETABLE`。
- `ArrivalAnnouncement` 在工作线程用本机已安装的离线中文语音合成，避免重复加「站」。`AnnouncementPlayback` 和 `AnnouncementRoute` 检查实际媒体输出，允许耳机、蓝牙音箱、车载和 USB 等。输出未知、手机扬声器或包含手机外放的镜像路由不得播报。外设断开或路由失效时停止播放。
- 一次只运行一趟。`RideService` 使用 `specialUse` 前台服务、部分唤醒锁和 `START_NOT_STICKY`。即使常驻通知被隐藏也要调用 `startForeground()`。到站、结束、启动失败、4 小时超时或服务销毁时清理监听、回调、唤醒锁和音频资源。

## 存储与兼容性

- `local_metro_lines/catalog_v2` 保存完整图和线路。仅在新键不存在时从 `lines_v1` 迁移，保留旧键、ID、名称和站序，忽略时间字段。旧版无 `artworkId` 的 v2 数据仍可读取。`catalog_v2` 损坏时禁止退回旧数据或用空数据覆盖。
- 修改图时检查全部关联路径，拒绝删除仍被引用的图、地点或连接。删除线路保留来源图。启动时通过 `RouteCodec.encodePlan()` 和 `decodePlan()` 传递完整图、路径、方向和起终点下标，避免后续编辑影响当前行程。
- `quick_start_windows/windows_v1` 单独保存时段。两个存储都在锁内重读后修改，整份校验、同步 `commit()`、回读核对后才发布新快照。读取损坏、提交失败或回读不一致时保留最后已验证的状态，显示错误并阻止当前实例继续写入。
- 内置图由 `BuiltInMaps` 精确匹配地图 ID 和底图 ID。加载时用包内版本补齐或更新缓存并复核引用。用户可从内置图摘取和编辑个人线路，不能直接改删内置图。

## 构建与验证

工具链和 SDK 安装见 [README](README.md#从源码构建)。在仓库根目录使用 Gradle Wrapper，按改动运行相关测试。需要构建调试 APK 时，执行以下命令检查单元测试、Lint 和签名。

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
APK=app/build/outputs/apk/debug/app-debug.apk
"$ANDROID_HOME/build-tools/36.0.0/apksigner" verify --print-certs "$APK"
```

覆盖安装还需对比原包签名证书。仅改文档时核对路径、命令和链接，运行 `git diff --check`。按实际执行情况分别报告自动化检查和真机验证结果。没有设备时说明未验证的交互或硬件行为。

| 改动 | 重点回归场景 |
| --- | --- |
| 识别和提醒 | 合成轨迹覆盖不足及恰好 5 秒、短脉冲、断采、无效值、匀速接入、正反向、重复制动和振动屏蔽。真机检查锁屏、分渠道关闭、语音路由切换及断开外设。手动校准到站只能验证停稳提醒。 |
| 线路和地图 | 检查分支、环线、等长路径、重复途经点、改名保留路径、旧数据迁移、损坏保护和行程快照。真机检查点选、缩放、草稿恢复、卡片取景和一键监测。 |
| 快捷时段 | 检查时间边界、跨午夜、重叠去重、改绑、删除、重启与损坏保护。真机检查多线路确认、取消、后台重开、旋转和权限回调。 |

## 北京图资源复现

[北京图目录](app/src/main/assets/maps/beijing/)中的 `source.json` 提供连接关系。仅纳入 `su=1` 的线路和站点，以 `si` 区分站点，保留大红门的两个身份。`reference-map.jpg` 和 `reference-layout.json` 共同确定底图、文字、选点及高亮坐标。绘制时复用已解码底图，避免在绘制循环中读取文件。

用 `tools/ExtractBeijingSubway.java` 在临时目录生成 `route-map.json`、`artwork.json`、`beijing.svg` 和 `source-metadata.json`，核对差异后同步资源。只读取 JSON 和图片，不执行网页脚本。首次修改前运行 `./gradlew :app:testDebugUnitTest` 获取 `org.json:json:20240303`。

在仓库根目录运行以下命令。默认复用仓库内的 JPEG。仅重做底图时才需要 Python 3 和 Pillow，并将 `ORIGINAL` 设为与布局摘要匹配的原始参考图片路径。提取工具从布局文件所在目录读取 `reference-map.jpg`。

```sh
MAP_DIR=app/src/main/assets/maps/beijing
JSON_JAR=$(find "${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1/org.json/json/20240303" \
  -name 'json-20240303.jar' -print -quit)
test -f "$JSON_JAR"
OUT=$(mktemp -d)
INPUT=$MAP_DIR
if [ -n "${ORIGINAL:-}" ]; then
  INPUT=$(mktemp -d)
  cp "$MAP_DIR/reference-layout.json" "$INPUT/"
  python3 -I tools/PrepareBeijingReference.py "$ORIGINAL" \
    "$INPUT/reference-layout.json" "$INPUT/reference-map.jpg"
fi
java --class-path "$JSON_JAR" tools/ExtractBeijingSubway.java \
  "$MAP_DIR/source.json" "$MAP_DIR/transfer-station.png" \
  "$INPUT/reference-layout.json" "$OUT" 2026-12-12
java --class-path "$JSON_JAR" tools/VerifyBeijingReference.java "$OUT"
diff -qr "$MAP_DIR" "$OUT"
```

命令中的日期为数据采集日。原样复现时 `diff` 应无输出。调整资源时核对预期差异、来源和 SHA-256，运行 `BeijingSubwayTest`、`BuiltInMapsLoadingTest`、`SubwayArtworkTest` 及上面的像素校验。重点对照换乘站、共线段、机场分叉和轨道拐点，检查站点中心与高亮端点是否一致。

## APK 构建后的下载交付

1. APK 构建成功且测试通过后，检查环境变量 `CNB_VSCODE_PROXY_URI`。如果当前 Shell 中没有值，用 `bash -lc 'printenv CNB_VSCODE_PROXY_URI'` 再检查一次 CNB 登录环境。仍未设置或为空时，不启动下载服务，直接给出 APK 的本地路径。
2. 如果变量非空，优先复用当前环境中已有的 APK 文件下载服务。没有可复用的服务时，选择一个空闲端口启动临时静态文件服务，只提供待下载的 APK，不开放仓库根目录。
3. 将 `CNB_VSCODE_PROXY_URI` 中的 `{{port}}` 替换为服务实际监听的端口，再拼接 APK 的下载路径。确认该服务能返回本次构建的 APK 后，在回复中打印完整下载地址。
