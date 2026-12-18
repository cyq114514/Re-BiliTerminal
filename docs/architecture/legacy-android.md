# 旧版 Android（API 19）兼容性约束与守卫

> 什么时候读：升级依赖、写新代码、改构建配置、排查 Android 4.4/5/9 兼容问题，或新增兼容性白名单前。
> 相关：[AGENTS.md](../../AGENTS.md) §6、[testing.md](../development/testing.md)、[decisions-tls-backport.md](../decisions-tls-backport.md)、[dependency-map.md](dependency-map.md)。

## 1. 基线（不可擅自变更）

| 项 | 值 | 说明 |
| --- | --- | --- |
| `minSdk` | **19（Android 4.4）** | 不得为了提高通过率/换新库而提高；`DependencyCompatGuardTest` + `check-tests.sh` 双重守护 |
| `targetSdk` | 26 | 不随兼容任务改动 |
| `compileSdk` | 33 | 不随兼容任务改动；material 1.9.0 等依赖按此钉住 |
| Java | source/target **Java 11**，无 Kotlin/Compose | 语言特性由 D8 脱糖；**未开启 `coreLibraryDesugaring`** |
| 多 dex | `multiDexEnabled true` + `multidex 2.0.1` + `MultiDex.install()` | API 19 ART 不支持原生多 dex |

## 2. 语言特性脱糖 ≠ Java 标准库 API 兼容

D8 会为 API 19 脱糖的**语言特性**（可以用）：

- lambda / 方法引用、默认接口方法（D8 desugar）、try-with-resources、diamond `<>`、字符串 `switch`、匿名类等。

**不会**随语言脱糖进入 Android 4.4 的**Java 8+ 标准库 API**（未经 `coreLibraryDesugaring`）：

| 禁止项 | 出现版本 | 替代 |
| --- | --- | --- |
| `java.util.function.*`（含 `ConcurrentHashMap.computeIfAbsent` 的 lambda） | API 24 | 自定义函数接口 / `putIfAbsent` |
| `java.util.stream.*`、`.stream()`、`.parallelStream()`、`Collectors.*` | API 24 | for 循环 / `Collections.sort` |
| `java.util.Optional` | API 24 | null 判断 |
| `Map.getOrDefault/forEach/computeIfAbsent/computeIfPresent/removeIf`、`List.sort`、`Comparator.comparing*` | API 24 | `Collections.sort` / 显式循环；工程自定义同名方法（如 `Cookies.getOrDefault`）走白名单 |
| `java.util.Base64`、`java.time.*`、`String.join`、`java.nio.file.*` | API 26 | `android.util.Base64` / 毫秒时间戳 / 手工拼接 / `File` |
| `CompletableFuture`、`LongAdder`、`StringJoiner`、`UncheckedIOException`、`.newKeySet()`、`ThreadLocal.withInitial`、`.chars()/.codePoints()` | API 24 | 沿用工程内已有替代 |

`Objects.requireNonNull`、`StandardCharsets.UTF_8`、`Long.compare`、`Boolean.compare` 等 Java 7 API **在 API 19 已可用**，不禁止。
`android.util.Base64` 是框架 API 8，**不是**被禁的 `java.util.Base64`。

## 3. Android Framework 高版本 API 守卫

`LegacyApiGuard`（`app/src/test/java/com/RobinNotBad/BiliClient/compat/LegacyApiGuard.java`）扫描主源码
（`app/src/main/java` + 仓库内 fork 的 `DanmakuFlameMaster/src/main/java`），对以下 token 要求**调用点处于有效的 `SDK_INT` 判断范围内**：

| token | 最低 API | 安全写法 |
| --- | --- | --- |
| `Build.SUPPORTED_ABIS` | 21 | `if (SDK_INT < 21) Build.CPU_ABI; else ...` / `>= LOLLIPOP` 块 |
| `.isScreenRound()` | 23 | `ScreenProfile.isRoundScreen()` 内 `if (SDK_INT < 23) return false;` |
| `new NotificationChannel(...)` / `.createNotificationChannel(...)` | 26 | `if (SDK_INT >= Build.VERSION_CODES.O) { ... }` |
| `.startForegroundService(...)` | 26 | `if (SDK_INT >= 26)` / 前置 `if (SDK_INT >= O)` |
| `.getExternalMediaDirs()` | 21 | `SDK_INT >= LOLLIPOP` 条件或三元表达式 |
| `.setBackgroundTintList(...)` | 21 | `ViewCompat.setBackgroundTintList(...)`（或白名单中的 `MaterialButton` 重写） |
| `.getSystemService(Class)` / `.checkSelfPermission` / `.requestPermissions` / `.setTooltipText` | 23/23/23/26 | 同样的 `SDK_INT` 守卫或 `ContextCompat`/`ActivityCompat`/`TooltipCompat` 包装 |
| `new MediaSessionHelper(...)` / `android.media.session.*` | 21 | 调用方 `if (SDK_INT < 21) return;`；类本身隔离（白名单） |

守卫分析规则（`LegacyApiGuard.hasSdkGuard`）：

- `if (SDK_INT >= X) { ... }` / 单语句 `if` / 三元 / `&&` 中出现的正向守卫；
- 方法前部早退守卫 `if (SDK_INT < X) return;` 或 `if (SDK_INT < X) ... else ...` 的 else 分支；
- 只看**当前方法**（由内向外找方法体），别的方法里的守卫不算数；
- 守卫门槛必须 ≥ 目标 API（`SDK_INT >= 23` 不能保护 API 26 的 `NotificationChannel`）；
- 守卫块结束后（块外）的调用不受保护；
- 注释与字符串字面量先被剥离，不参与匹配。

### 白名单（已知安全调用）

`LegacyApiGuard.defaultWhitelist()` 逐条带理由，只按 `文件后缀 + token` 精确匹配：

| 文件 | token | 理由 |
| --- | --- | --- |
| `ui/theme/UiAlpha.java` | `.setBackgroundTintList(` | 接收者声明为 `MaterialButton`，material 1.9.0 重写了该方法（API19 可用） |
| `activity/settings/ThemeColorActivity.java` | `.setBackgroundTintList(` | `previewButton` 是 `MaterialButton` |
| `adapter/dynamic/UserDynamicAdapter.java` | `.setBackgroundTintList(` | 三个按钮都是 `MaterialButton` |
| `helper/MediaSessionHelper.java` | `android.media.session` | API21 隔离层，调用方均有 `SDK_INT < 21` 早退守卫 |
| `util/Cookies.java`、`activity/player/PlayerDanmuClientListener.java`、`api/CookiesApi.java` | `.getOrDefault(` | 工程自定义的 `Cookies.getOrDefault(String,String)`，不是 Java8 Map 默认方法 |

新增白名单必须在 PR 说明「为什么在 API19 安全」，并优先考虑改成守卫或 Wrap 类。

## 4. 测试与 CI 接线

| 测试 | 作用 |
| --- | --- |
| `compat/LegacyApiGuardTest` | 扫描真实主源码：Java 8+ 标准库 API 零违规；Framework 高 API 调用全部有有效守卫或白名单；白名单必须带理由 |
| `compat/LegacyApiGuardSelfTest` | 守卫自身的正向/反向用例：lambda/方法引用/try-with-resources 放行；各 Java8 API、无守卫的 Framework 调用、门槛不足/作用域外/负向分支的守卫逐个验证会被抓到；注释/字符串不误报；白名单路径+token+理由生效 |
| `compat/DependencyCompatGuardTest` | 断言 `minSdk 19 / compileSdk 33 / targetSdk 26` 不变、未启用 `coreLibraryDesugaring`、关键依赖版本钉死且注释写明原因、本清单文档存在 |
| `scripts/check-tests.sh`（CI `checks` job） | 检查 `minSdk 19`、`LegacyApiGuardTest` 存在、未启用 `coreLibraryDesugaring` |
| CI `unit-test` job | `./gradlew :app:testDebugUnitTest` 自动执行上述全部守卫用例；失败即阻断 PR |

## 5. 依赖最低系统版本与锁定原因（本机实测 2026-12-18）

AAR 的 `minSdkVersion` 由 AGP `checkReleaseAarMetadata` + 清单合并强制校验；本地读取 Gradle 缓存 AAR 内 `AndroidManifest.xml` 实测：

| 依赖 | 锁定版本 | 实测 minSdk / 最低要求 | 为什么锁定 |
| --- | --- | --- | --- |
| `androidx.appcompat:appcompat` | 1.5.1 | **14** | 与 material 1.9.0 / 主题覆盖层配套；升级需复核 minSdk 19 与主题资源 |
| `com.google.android.material:material` | 1.9.0 | **14** | 1.10+ 要求 compileSdk 34，本项目 compileSdk 33 |
| `com.squareup.okhttp3:okhttp` | 3.12.13 | 支持 **API 19**（4.x 强制 API 21+） | 4.x `AndroidPlatform.<clinit>` 在 API<21 抛异常；3.12 最后支持 4.4 |
| `com.squareup.okio:okio`（传递） | 1.15.0 | Java 7 | 与 okhttp 3.12 的 Kotlin 元数据兼容 |
| `org.conscrypt:conscrypt-android` | 2.5.2 | **9** | 最后支持 Android 4.x 的版本（2.6+ NDK27 放弃 API19）；仅崩溃通道 TLS |
| `org.jsoup:jsoup` | 1.15.3 | Java 7 jar | 1.16.2+ 静态初始化碰 `ThreadLocal.withInitial`（API24），4.4~6 解析即崩 |
| `com.github.bumptech.glide:glide` | 4.13.2 | **14** | 与 okhttp3-integration 配套、minSdk19 已验证 |
| `org.greenrobot:eventbus` | 3.2.0 | Java 6 jar | 反射订阅链路与 R8 keep 按此版本验证 |
| `com.google.zxing:core` | 3.3.0 | Java 6 jar | 只用 QR 解码；升级需复核 API/体积 |
| `com.google.protobuf:protobuf-javalite` | 3.21.12 | Java 8 jar（当前解析手写） | 保持编译基线，升级需复核 Java8 API/体积 |
| `com.google.code.gson:gson` | 2.8.9 | Java 7 jar | 2.10+ 反射/字段行为变化，升级需回归 |
| `androidx.multidex:multidex` | 2.0.1 | **4** | API19 多 dex 硬依赖，不可移除 |
| `androidx.constraintlayout` | 2.1.4 | **14** | 锁定兼容基线 |
| `androidx.swiperefreshlayout` | 1.1.0 | **14** | 锁定兼容基线 |
| `androidx.asynclayoutinflater` | 1.0.0 | **14** | 锁定兼容基线（注意：与自研 AsyncLayoutInflaterX 重复，属 EG-03 清理范围） |
| `androidx.recyclerview:recyclerview`（传递） | 1.1.0 | **14** | 由 Material/过渡依赖带入 |
| `androidx.activity` / `androidx.lifecycle`（传递） | 1.5.1 / 2.5.1 | **14** | 由 appcompat 带入 |
| `com.github.chrisbanes:PhotoView` | 2.3.0 | jitpack AAR（历史兼容） | 看图页手势/主题耦合，升级需回归 |

核心组件最低系统要求：

- **播放器**：`ijkplayer-java` + `app/libs/*.so`（预编译，不可重建）与 `DanmakuFlameMaster` fork 按 API19 基线打包；
  CI 的 `scripts/ijk-api19/verify-ijk-package.py` 校验新版 IJK 打包，播放链路真机回归仍按 `docs/modules/player.md`。
- **网络**：OkHttp **3.12.13** 是 4.4 可用底线；TLS 在 API≤22 走 `SSLSocketFactoryCompat` + 系统 TrustManager（见 `docs/decisions-tls-backport.md`）；
  Conscrypt 2.5.2 只挂崩溃上报通道，不做全局 `insertProviderAt`。
- **弹幕**：`DanmakuFlameMaster` fork 的 6+1 个改动文件不得引入 Java8 标准库 API（守卫一并扫描该模块）。

## 6. 局限与未自动化的部分

- 本守卫是**源码级**规则集，不是完整 Android API 数据库；新增第三方依赖或使用未列出的高版本 API 时，仍需：
  - AGP 构建（manifest merger/AAR metadata 强制依赖 minSdk ≤19）；
  - 发版前对 release APK `classes*.dex` 做 Java 8 描述符审计（`java/util/function/`、`java/util/stream/`、`withInitial`、`java/time/`；注意类只出现在签名/常量池不代表会崩，判据见 `docs/architecture/risk-map.md` / 历史审计）；
  - 真机（API19/21/23/26/30）回归：TLS 握手、MultiDex 首次启动、播放器 native 库加载、通知渠道。
- 当前本机没有 API19/21 模拟器，真机 4.4 验证记为 **NOT RUN**；本守卫只保证静态调用不踩已知雷区。