#!/usr/bin/env bash
# 在已启动的模拟器上执行 UI 冒烟（由 reactivecircus/android-emulator-runner 的 script 调用）。
# 输入（workflow env）：UI_DEVICE_ID/UI_LABEL/UI_API/UI_TARGET/UI_ARCH/UI_PROFILE/UI_AVD/UI_ROUND/UI_SHAPE/UI_APK_DIR/UI_REPORT_DIR
# 输出：$UI_REPORT_DIR 下 device-info、screenshots、ui-report/*.xml、logcat、instrumentation.txt、status.json、diff、index.html
set -Eeuo pipefail

ROOT=$(git -C "$(dirname "$0")" rev-parse --show-toplevel 2>/dev/null || pwd)
cd "$ROOT"
PKG="${UI_PKG:-com.RobinNotBad.BiliClient.re.test}"
REPORT="${UI_REPORT_DIR:-ui-report}"
APK_DIR="${UI_APK_DIR:-ui-apk}"
mkdir -p "$REPORT"/{screenshots,logcat,diff}
REPORT=$(cd "$REPORT" && pwd)
APK_DIR=$(cd "$APK_DIR" && pwd)

stage() { printf '%s %s\n' "$(date -u +%H:%M:%S)" "$*" | tee -a "$REPORT/stages.txt"; }
fail_stage() {
    local code=$?
    stage "FAILED at ${1:-unknown} (exit $code)"
    exit "$code"
}
trap 'fail_stage "script-${UI_DEVICE_ID:-unknown}"' ERR

APP_APK=$(find "$APK_DIR" -type f -name '*.apk' ! -iname '*androidTest*' 2>/dev/null | head -1 || true)
TEST_APK=$(find "$APK_DIR" -type f -iname '*androidTest*.apk' 2>/dev/null | head -1 || true)
[ -n "$APP_APK" ] || { stage "找不到 app APK（${APK_DIR}）"; exit 2; }
[ -n "$TEST_APK" ] || { stage "找不到 androidTest APK（${APK_DIR}）"; exit 2; }

stage "wait for adb"
timeout 30 adb wait-for-device
for _ in $(seq 1 60); do
    [ "$(timeout 8 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && break
    sleep 5
done
[ "$(timeout 8 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] || { stage "模拟器未完成启动"; exit 3; }
# 此脚本会清空测试包数据；不可误用在 USB 真机上。
if [ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" != "1" ] \
    && [ "$(adb shell getprop ro.boot.qemu | tr -d '\r')" != "1" ]; then
    stage "拒绝在非模拟器设备执行"
    exit 3
fi

stage "collect device info"
{
    echo "device_id=$UI_DEVICE_ID"
    echo "label=$UI_LABEL"
    echo "avd=$UI_AVD"
    echo "api=$UI_API"
    echo "target=$UI_TARGET"
    echo "arch=$UI_ARCH"
    echo "profile=$UI_PROFILE"
    echo "round=$UI_ROUND"
    echo "model=$(adb shell getprop ro.product.model | tr -d '\r')"
    echo "device=$(adb shell getprop ro.product.device | tr -d '\r')"
    echo "sdk=$(adb shell getprop ro.build.version.sdk | tr -d '\r')"
    echo "release=$(adb shell getprop ro.build.version.release | tr -d '\r')"
    echo "characteristics=$(adb shell getprop ro.build.characteristics | tr -d '\r')"
    echo "wm_size=$(adb shell wm size | tr -d '\r')"
    echo "wm_density=$(adb shell wm density | tr -d '\r')"
} > "$REPORT/device-info.txt"
USER_ROT=$(adb shell settings get system user_rotation | tr -d '\r' || true)
ACCEL=$(adb shell settings get system accelerometer_rotation | tr -d '\r' || true)
python3 - "$REPORT" "$USER_ROT" "$ACCEL" <<'PY'
import json, os, sys
report, rotation, accel = sys.argv[1], sys.argv[2], sys.argv[3]
kv = {}
with open(os.path.join(report, "device-info.txt"), encoding="utf-8") as f:
    for line in f:
        k, sep, v = line.strip().partition("=")
        if sep:
            kv[k] = v
kv["user_rotation"] = rotation
kv["accelerometer_rotation"] = accel
with open(os.path.join(report, "device-info.json"), "w", encoding="utf-8") as f:
    json.dump(kv, f, ensure_ascii=False, indent=2)
PY

# The standard matrix uses exact method-and-skip contracts. Refuse unknown/mismatched
# hosted profiles before installing any APK; the distinct legacy audit is not this matrix.
WATCH_VISUAL_AUDIT=false
if [[ "${GITHUB_ACTIONS:-}" == true &&
      ("$UI_DEVICE_ID" == round-watch || "$UI_DEVICE_ID" == square-watch) ]] &&
   { [[ "${UI_ACCEPTANCE_RUN:-false}" == true ]] ||
      python3 scripts/ui/prepare-matrix.py --check-watch-regression; }; then
    WATCH_VISUAL_AUDIT=true
fi
METHOD_CONTRACT=$(python3 -B scripts/ui/contracts/standard.py "$REPORT/device-info.json" "$WATCH_VISUAL_AUDIT" "$REPORT/method-contract.json")
if [[ -n "$METHOD_CONTRACT" ]]; then
    stage "standard UI method contract: ${METHOD_CONTRACT##*/}"
else
    stage "standard UI method contract: NOT_APPLICABLE (local or separate legacy lane)"
fi

# Standard's host step provisions these binary dependencies before the AVD.
# Recheck before touching app data; never start a late apt operation in that
# lane. The separate Watch acceptance and local route retain their fallback.
if [[ -n "$METHOD_CONTRACT" && ( "$UI_DEVICE_ID" == round-watch || "$UI_DEVICE_ID" == square-watch || "$UI_DEVICE_ID" == small-phone ) ]]; then
    bash scripts/ui/prepare-media-tools.sh verify
fi

stage "install APKs"
adb install -r -t "$APP_APK" >/dev/null
adb install -r -t "$TEST_APK" >/dev/null
adb shell pm clear "$PKG" >/dev/null
# 下载页会弹存储权限；权限弹窗把 Activity 压到 STOPPED，ActivityScenario 会等到超时。
# 测试进程里也有一层 UiAutomation 授权兜底（UiSmokeTest.setUp），这里先给上减少弹窗。
for perm in READ_EXTERNAL_STORAGE WRITE_EXTERNAL_STORAGE; do
    adb shell pm grant "$PKG" "android.permission.$perm" >/dev/null 2>&1 || true
done

AAPT2=$(find "${ANDROID_HOME:-/opt/android-sdk}/build-tools" -maxdepth 2 -name aapt2 -type f | sort -V | tail -1)
[ -n "$AAPT2" ] || { stage "找不到 aapt2"; exit 2; }
TEST_PKG=$("$AAPT2" dump badging "$TEST_APK" 2>/dev/null | sed -n "s/package: name='\([^']*\)'.*/\1/p" | head -1)
[ -n "$TEST_PKG" ] || { stage "无法解析 androidTest APK 包名"; exit 2; }
stage "test package=$TEST_PKG"
APP_VERSION=$("$AAPT2" dump badging "$APP_APK" 2>/dev/null | sed -n "s/^package: .*versionName='\([A-Za-z0-9._+-]*\)'.*$/\1/p")
[ -n "$APP_VERSION" ] || { stage "无法解析 app APK 版本号"; exit 2; }

stage "seed isolated UI prefs (no telemetry, skip setup)"
ROUND_BOOL=false
[ "$UI_ROUND" = "1" ] && ROUND_BOOL=true
cat > "$REPORT/prefs.xml" <<XML
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <boolean name="hiwear_announcement_auto_check" value="false" />
    <boolean name="setup" value="true" />
    <!-- 隔离启动弹窗：免责声明/深夜提醒弹窗会压住目标页（圆屏在深夜时段必现），预置已展示标记与关闭开关。 -->
    <boolean name="disclaimer_shown" value="true" />
    <boolean name="night_reminder_enable" value="false" />
    <!-- 圆屏冷启动会让 RoundQookie.setStyle 自动写 qookie_menu_enable=true，把主菜单切成
         全屏轮盘并隐藏 top(pageName)/menu_grid，导致 menuPage、listEdgesStayInsideCircle
         的稳定误判。预置为 false 让菜单维持标准形态；此处键已存在，setStyle 不会覆盖。
         播放器 qookie 主题仍按冷启动流程正常写入，不改变任何产品行为。 -->
    <boolean name="qookie_menu_enable" value="false" />
    <boolean name="crash_report_enabled_v2" value="false" />
    <boolean name="crash_report_notice_v2" value="true" />
    <boolean name="crash_report_notice_121" value="true" />
    <boolean name="usage_stats_enabled_v2" value="false" />
    <boolean name="player_ui_round" value="$ROUND_BOOL" />
    <float name="dpi" value="1.0" />
    <!-- 避免首次菜单自动打开 UpdateLogActivity -->
    <string name="last_version">$APP_VERSION</string>
    <!-- 教程是独立 TutorialActivity；不预置已读会盖住目标页，导致后续 UI 测试误判 -->
    <int name="tutorial_ver_recommend" value="999" />
    <int name="tutorial_ver_video" value="999" />
    <int name="tutorial_ver_space" value="999" />
    <int name="tutorial_ver_update_install" value="999" />
    <int name="tutorial_ver_search" value="999" />
    <int name="tutorial_ver_message" value="999" />
    <int name="tutorial_ver_dynamic" value="999" />
    <int name="tutorial_ver_dynamic_info" value="999" />
    <int name="tutorial_ver_article" value="999" />
</map>
XML
adb push "$REPORT/prefs.xml" /data/local/tmp/rebili-ui-prefs.xml >/dev/null
adb shell "run-as $PKG sh -c 'mkdir -p shared_prefs && cp /data/local/tmp/rebili-ui-prefs.xml shared_prefs/default.xml && chmod 600 shared_prefs/default.xml'" >/dev/null

stage "disable animations / lock rotation"
for k in window_animation_scale transition_animation_scale animator_duration_scale; do
    adb shell settings put global "$k" 0 >/dev/null 2>&1 || true
done
adb shell settings put system accelerometer_rotation 0 >/dev/null 2>&1 || true
adb shell settings put system screen_off_timeout 1800000 >/dev/null 2>&1 || true
adb shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true
adb shell wm dismiss-keyguard >/dev/null 2>&1 || true
adb shell input keyevent 82 >/dev/null 2>&1 || true
adb shell svc power stayon true >/dev/null 2>&1 || true
adb shell settings put secure doze_always_on 0 >/dev/null 2>&1 || true
adb shell settings put system ambient_enabled 0 >/dev/null 2>&1 || true

stage "cold start app (real launcher alias)"
adb logcat -c || true
COLD_START_ARGS=()
if ! adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER \
    -n "$PKG/com.RobinNotBad.BiliClient.LauncherDefault" > "$REPORT/cold-start.txt" 2>&1 \
    || ! grep -q '^Status: ok' "$REPORT/cold-start.txt"; then
    COLD_START_ARGS=(--cold-start-failed)
    stage "冷启动失败，继续收集仪器化报告"
fi
sleep 6
adb shell dumpsys activity activities 2>/dev/null | grep -E 'mResumedActivity|topResumedActivity' > "$REPORT/resumed-activity.txt" || true
adb shell pidof "$PKG" > "$REPORT/pid.txt" 2>/dev/null || true
adb exec-out screencap -p > "$REPORT/screenshots/00-app-launch.png" 2>/dev/null || true
adb logcat -d -v threadtime > "$REPORT/logcat/00-cold-start.txt" 2>/dev/null || true
adb shell am force-stop "$PKG" >/dev/null 2>&1 || true

# Android 8 小屏机不跑 Toy WebView 回环用例；合成生命周期数据不依赖切换系统无线服务。
# 保持原本的设备网络配置，仍执行所有小屏测试且仍校验 JUnit 报告。
if [ "$UI_DEVICE_ID" = "small-phone" ]; then
    stage "prepare regression fixtures (retain API 26 network configuration)"
else
    # 在需要离线环境的独占模拟器上分别记录两条命令。Toy 的 loopback 不受影响。
    stage "prepare regression fixtures: disable Wi-Fi"
    adb shell svc wifi disable
    stage "prepare regression fixtures: disable mobile data"
    adb shell svc data disable
fi
TEST_PREFIX=com.RobinNotBad.BiliClient.ui
TEST_CLASSES=(UiSmokeTest RoundLayoutDeviceTest DanmakuRetirementDeviceTest P2LifecycleDeviceTest RotarySensitivityDeviceTest)
# 版本代号彩蛋（关于页入口 → 代号页）：所有矩阵设备都跑，顺带产出圆屏/方屏/高倍缩放截图
TEST_CLASSES+=(VersionCodenameDeviceTest HiwearAnnouncementDeviceTest HiwearAccountDeviceTest)
# Actual modal semantic clicks/lifecycle on one existing normal round-watch
# lane only. The existing physical HiWear account/attachment contracts remain.
if [[ -n "$METHOD_CONTRACT" && "$UI_DEVICE_ID" == round-watch && "$UI_API" == 30 ]]; then
    TEST_CLASSES+=(HiwearProfileLoginDeviceTest)
fi
TEST_ARGS=(-e p2_fixture 1)
# Optional evidence only on the explicitly opted-in exact Standard square PR lane.
# The guest's fresh install/pm clear above removes any previous receipt.
SORT_SQUARE_POST=false
if [[ -n "$METHOD_CONTRACT" && "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted &&
      "${GITHUB_JOB:-}" == ui-smoke && "${GITHUB_REPOSITORY:-}" == cyq114514/Re-BiliTerminal &&
      "${GITHUB_EVENT_NAME:-}" == pull_request && "$UI_DEVICE_ID" == square-watch &&
      "$UI_API" == 30 && "$UI_ROUND" == 0 && "$UI_SHAPE" == square &&
      "$UI_AVD" == square-watch && "$UI_PROFILE" == wearos_square &&
      "$PKG" == com.RobinNotBad.BiliClient.re.test && "${ANDROID_SERIAL:-}" == emulator-5554 &&
      "${CI_EXPECTED_SERIAL:-}" == emulator-5554 && "${CI_EXPECTED_ABI:-}" == x86 &&
      "${CI_EXPECTED_API:-}" == 30 ]] &&
      grep -Fxq 'wm_size=Physical size: 360x360' "$REPORT/device-info.txt" &&
      grep -Fxq 'wm_density=Physical density: 320' "$REPORT/device-info.txt" &&
      ! grep -Eq '^Override (size|density):' "$REPORT/device-info.txt" &&
      python3 -B scripts/ui/prepare-matrix.py --check-square-sort-post &&
      rm -f -- "$REPORT/sort-square-post.txt" "$REPORT/sort-square-post.png"; then
    SORT_SQUARE_POST=true
    TEST_ARGS+=(-e sortRepro square-v1)
fi
collect_square_sort_post() {
    # Some AndroidJUnitRunner assertion failures return process rc=0.
    # Only the exact failed XML case authorizes any private-file retrieval.
    if [[ "$SORT_SQUARE_POST" == true ]] &&
       python3 -B scripts/ui/sort_repro.py check-square-failure "$REPORT/TEST-ui-smoke.xml" 2>/dev/null; then
        local post_tmp
        if post_tmp=$(mktemp -d); then
            if timeout -k 1 4 adb exec-out run-as "$PKG" cat files/sort-square-post.txt > "$post_tmp/post.txt" &&
               timeout -k 1 4 adb exec-out run-as "$PKG" cat files/sort-square-post.png > "$post_tmp/post.png" &&
               python3 -B scripts/ui/sort_repro.py check-square-post "$REPORT/TEST-ui-smoke.xml" "$post_tmp" 2>/dev/null; then
                if ! { cp "$post_tmp/post.png" "$REPORT/sort-square-post.png" &&
                       cp "$post_tmp/post.txt" "$REPORT/sort-square-post.txt"; }; then
                    rm -f -- "$REPORT/sort-square-post.png" "$REPORT/sort-square-post.txt" || :
                fi
            fi
            rm -rf -- "$post_tmp" || :
        fi
    fi
    return 0
}
# Native screenrecord is evidence for the new codename, not a simulated
# animation. The hosted disposable watch profiles have no real account/data.
CLANNAD_RECORD=false
if [[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted &&
      ( "$UI_DEVICE_ID" == square-watch || "$UI_DEVICE_ID" == round-watch ) &&
      "$PKG" == com.RobinNotBad.BiliClient.re.test &&
      "$(adb get-serialno | tr -d '\r')" =~ ^emulator-555[46]$ ]]; then
    # Unlike UiAutomation's direct program execution, adb shell interprets
    # the fixed remote freshness check. Bound it before any recording starts.
    for theme in day night; do
        clip="/data/local/tmp/rebili-clannad-$theme-180.mp4"
        if ! witness=$(timeout -k 2 6 adb shell "test ! -e '$clip' && printf '%s\\n' CLANNAD_FRESH"); then
            stage "Clannad recording path is not fresh or could not be checked"
            exit 2
        fi
        if [[ "$witness" != CLANNAD_FRESH && "$witness" != $'CLANNAD_FRESH\r' ]]; then
            stage "Clannad recording freshness witness unavailable"
            exit 2
        fi
    done
    CLANNAD_RECORD=true
    TEST_ARGS+=(-e clannadRecord "$UI_DEVICE_ID")
fi
# Prepare Clannad native MP4 verifier for both hosted watch profiles.
# Standard has already verified it before the AVD and before APK install.
# Keep the existing bounded fallback only for the separate acceptance route.
if [[ "$CLANNAD_RECORD" == true ]]; then
    stage "prepare Clannad native recording verifier"
    if ! command -v ffprobe >/dev/null; then
        if [[ -n "${METHOD_CONTRACT:-}" ]]; then
            stage "Standard host media tool missing after pre-AVD verification (ffprobe)"
            exit 2
        fi
        stage "prepare Clannad native recording verifier: install ffmpeg"
        # 保留 runner 托管的 Acquire 重试/传输超时策略（同 prepare-media-tools.sh）。
        if ! timeout -k 5 180 sudo apt-get update -qq ||
           ! timeout -k 5 180 sudo apt-get install -y -qq ffmpeg; then
            stage "Clannad recording verifier provisioning failed (ffprobe)"
            exit 2
        fi
    fi
    command -v ffprobe >/dev/null || { stage "Clannad recording verifier missing (ffprobe)"; exit 2; }
    stage "Clannad native recording verifier ready"
fi
# Separate API30 test-only IME, never selected on real devices or the API28 rotary lane.
HIWEAR_WEAR_IME=none
HIWEAR_IME_SERIAL=
if [[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted &&
      "$UI_API" == 30 && ( "$UI_DEVICE_ID" == square-watch || "$UI_DEVICE_ID" == round-watch ) &&
      "$PKG" == com.RobinNotBad.BiliClient.re.test &&
      "$(adb get-serialno | tr -d '\r')" =~ ^emulator-555[46]$ &&
      "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" == 30 ]]; then
    HIWEAR_IME_SERIAL="$(adb get-serialno | tr -d '\r')"
    [[ "$HIWEAR_IME_SERIAL" =~ ^emulator-555[46]$ && "${ANDROID_SERIAL:-$HIWEAR_IME_SERIAL}" == "$HIWEAR_IME_SERIAL" ]]
    export ANDROID_SERIAL="$HIWEAR_IME_SERIAL"
    TEST_ARGS+=(-e hiwearFixtureIme hosted-wear-30)
    HIWEAR_WEAR_IME=hosted-wear-30
fi
if [[ "$WATCH_VISUAL_AUDIT" == true ]]; then
    TEST_CLASSES+=(WatchVisualAuditDeviceTest)
    if (( UI_API >= 29 )); then TEST_CLASSES+=(BuiltinImagePickerDeviceTest); fi
    TEST_ARGS+=(-e watchVisualAudit "${UI_SHAPE:?缺少 UI_SHAPE}")
elif [[ -n "$METHOD_CONTRACT" && "$UI_DEVICE_ID" == round-watch && "$UI_API" == 30 ]]; then
    # Standard hosted round Wear: cover the actual compose picker and local image
    # contract without another emulator or any change to local/legacy lanes.
    TEST_CLASSES+=(BuiltinImagePickerDeviceTest)
fi
# 在同一轮模拟器使用合成片源验证实际播放器，不连接 B 站。
if [[ "$UI_DEVICE_ID" == round-watch || "$UI_DEVICE_ID" == small-phone || "$WATCH_VISUAL_AUDIT" == true ]]; then
    stage "prepare offline player resume fixture"
    if ! command -v ffmpeg >/dev/null && [ "${GITHUB_ACTIONS:-false}" = "true" ] && [[ -z "${METHOD_CONTRACT:-}" ]]; then
        sudo apt-get update -qq
        sudo apt-get install -y -qq ffmpeg
    fi
    command -v ffmpeg >/dev/null || { stage "缺少 ffmpeg，未执行黑屏设备回归"; exit 2; }
    FIXTURE_DIR=$(mktemp -d "$REPORT/.player-fixture.XXXXXX")
    ffmpeg -hide_banner -loglevel error -f lavfi -i 'testsrc2=size=320x240:rate=12' \
        -t 45 -c:v libx264 -preset ultrafast -crf 30 -pix_fmt yuv420p -an \
        "$FIXTURE_DIR/player-resume-fixture.mp4"
    adb shell -T run-as "$PKG" mkdir -p files
    adb shell -T "run-as $PKG sh -c 'cat > files/player-resume-fixture.mp4'" \
        < "$FIXTURE_DIR/player-resume-fixture.mp4"
    # Use the same generated video for the live fallback: no network fixture or binary in Git.
    ffmpeg -hide_banner -loglevel error -i "$FIXTURE_DIR/player-resume-fixture.mp4" \
        -t 6 -c copy -f mpegts "$FIXTURE_DIR/live-route.ts"
    adb shell -T "run-as $PKG sh -c 'cat > files/live-route.ts'" < "$FIXTURE_DIR/live-route.ts"
    stage "prepare offline H.264+AAC battery audio fixture"
    ffmpeg -hide_banner -loglevel error -f lavfi -i 'testsrc2=size=240x180:rate=12' \
        -f lavfi -i 'sine=frequency=440:sample_rate=44100' -t 45 \
        -c:v libx264 -preset ultrafast -crf 34 -pix_fmt yuv420p -c:a aac -ac 1 -b:a 32k \
        -movflags +faststart "$FIXTURE_DIR/player-battery-audio-fixture.mp4"
    adb shell -T "run-as $PKG sh -c 'cat > files/player-battery-audio-fixture.mp4'" \
        < "$FIXTURE_DIR/player-battery-audio-fixture.mp4"
    # Separate distinguishable MP4/TS frames for the actual offline feed; preserve the existing
    # audio, live, short-video and cache fixtures above.
    python3 -B scripts/ui/test_check_offline_feed_log.py
    bash scripts/ui/prepare-offline-feed-fixtures.sh "$FIXTURE_DIR/player-battery-audio-fixture.mp4" "$FIXTURE_DIR"
    for name in offline-cache-fixture.mp4 offline-cache-fixture.ts offline-cache-fixture.sha256; do
        adb shell -T "run-as $PKG sh -c 'cat > files/$name'" < "$FIXTURE_DIR/$name"
    done
    cp "$FIXTURE_DIR/offline-cache-fixture.sha256" "$REPORT/offline-cache-fixture.sha256"
    rm -rf -- "$FIXTURE_DIR"
    TEST_CLASSES+=(PlayerResumeDeviceTest PlayerBatteryAudioDeviceTest PlayerResourceGrowthDeviceTest ShortVideoLoadDeviceTest OfflineFeedPlaybackDeviceTest)
    if [[ "${GITHUB_HEAD_REF:-}" == fix/live-verified-java-recovery && "$UI_DEVICE_ID" == small-phone ]]; then
        stage "play live FLV and sliding HLS through verified Java recovery"
        bash scripts/live-recovery-qa/run-device.sh "$PKG" "$TEST_PKG" "$REPORT/live-recovery"
    fi
fi
case "$UI_DEVICE_ID" in
    round-watch|square-watch)
        adb shell dumpsys battery unplug >/dev/null
        # 边缘动效尊重系统「移除动画」；保留转场为 0，只恢复属性动画比例。
        adb shell settings put global animator_duration_scale 1
        TEST_CLASSES+=(WearEdgeMotionDeviceTest UserInfoRotaryDeviceTest)
        if [[ "$UI_DEVICE_ID" == round-watch ]]; then
            # 圆屏内缩诊断用例只在圆屏有意义；方屏上 assertAssume 会记为 assumption-failed，
            # 被 make-report 判成"专项未执行"（INFRA_FAILED），故不加入方屏矩阵。
            TEST_CLASSES+=(RoundInsetLayoutLoopDeviceTest PrivateNicknameDeviceTest)
        fi
        if [[ "$WATCH_VISUAL_AUDIT" == true ]]; then
            TEST_CLASSES+=(PlayerLayoutEditorDeviceTest)
            if [[ "$UI_DEVICE_ID" == round-watch ]]; then
                TEST_CLASSES+=(QookieControlsDeviceTest)
            fi
        fi
        TEST_ARGS+=(-e shape "${UI_SHAPE:?缺少 UI_SHAPE}")
        ;;
    standard-phone)
        TEST_CLASSES+=(ToyCookieDeviceTest)
        TEST_ARGS+=(-e toy_fixture 1)
        ;;
esac

QUALIFIED_CLASSES=()
EXPECTED_ARGS=()
for test_class in "${TEST_CLASSES[@]}"; do
    QUALIFIED_CLASSES+=("$TEST_PREFIX.$test_class")
    EXPECTED_ARGS+=(--expect-class "$TEST_PREFIX.$test_class")
done
if [[ -n "$METHOD_CONTRACT" ]]; then
    EXPECTED_ARGS+=(--required --contract "$METHOD_CONTRACT")
fi
# 在 PR 的现有设备矩阵里实跑缓存回归；所有素材在 runner 本地合成，不依赖网络或账号。
if [[ "$UI_DEVICE_ID" == round-watch || "$UI_DEVICE_ID" == small-phone || "$WATCH_VISUAL_AUDIT" == true ]]; then
    stage "prepare offline 720p cache fixtures"
    if ! command -v ffmpeg >/dev/null && [ "${GITHUB_ACTIONS:-false}" = "true" ] && [[ -z "${METHOD_CONTRACT:-}" ]]; then
        stage "install ffmpeg for offline fixtures"
        sudo apt-get update -qq
        sudo apt-get install -y -qq ffmpeg
    fi
    command -v ffmpeg >/dev/null || { stage "缺少 ffmpeg，未执行缓存设备回归"; exit 2; }
    FIXTURES=$(mktemp -d "$REPORT/.dash-fixtures.XXXXXX")
    ffmpeg -hide_banner -loglevel error -f lavfi -i 'testsrc2=size=1280x720:rate=15' \
        -t 4 -c:v libx264 -pix_fmt yuv420p -bf 2 -an "$FIXTURES/dash-cache-video.mp4"
    ffmpeg -hide_banner -loglevel error -f lavfi -i 'sine=frequency=440:sample_rate=44100' \
        -t 4 -c:a aac "$FIXTURES/dash-cache-audio.m4a"
    adb shell -T run-as "$PKG" mkdir -p files
    for fixture in dash-cache-video.mp4 dash-cache-audio.m4a; do
        adb shell -T "run-as $PKG sh -c 'cat > files/$fixture'" < "$FIXTURES/$fixture"
    done
    rm -rf -- "$FIXTURES"
    CACHE_TEST=com.RobinNotBad.BiliClient.service.DownloadDashMergeDeviceTest
    QUALIFIED_CLASSES+=("$CACHE_TEST")
    EXPECTED_ARGS+=(--expect-class "$CACHE_TEST")
    TEST_ARGS+=(-e downloadDashFixture true)
fi
if [[ "$UI_DEVICE_ID" == round-watch || "$UI_DEVICE_ID" == square-watch ]]; then
    DM_TEST=com.RobinNotBad.BiliClient.activity.message.PrivateMsgHistoryGestureDeviceTest
    QUALIFIED_CLASSES+=("$DM_TEST")
    EXPECTED_ARGS+=(--expect-class "$DM_TEST")
fi
TEST_CSV=$(IFS=,; echo "${QUALIFIED_CLASSES[*]}")

# 若重复使用 host 报告目录，不允许上一轮 XML 使本轮未产出报告的运行通过。
rm -f -- "$REPORT/TEST-ui-smoke.xml" "$REPORT/ui-report/TEST-ui-smoke.xml"
stage "run instrumentation: $TEST_CSV"
OFFLINE_PATH_EXIT=0
OFFLINE_CAPTURE_ENABLED=false
if printf '%s\n' "${TEST_CLASSES[@]}" | grep -Fxq OfflineFeedPlaybackDeviceTest; then
    # Same single live stream, synchronized before instrumentation and drained after.
    # This temporary raw log is NOT uploaded; only numeric audit receipt is retained.
    source scripts/ui/offline-feed-log-capture.sh
    trap offline_log_cleanup EXIT
    OFFLINE_CAPTURE_ENABLED=true
    offline_log_start
else
    adb logcat -c || true
fi
HIWEAR_IME_HOST_EXIT=0
if [[ "$HIWEAR_WEAR_IME" == hosted-wear-30 ]]; then
    ANDROID_SERIAL="$HIWEAR_IME_SERIAL" HIWEAR_IME_PIN="$HIWEAR_IME_SERIAL" python3 -B scripts/ui/hiwear_fixture_ime_host.py prepare "$REPORT/hiwear-ime-host.json"
fi
# Bind the existing private log to its pre-instrumentation boundary. No new adb client.
API26_OBSERVE=false
API26_BOUNDARY=
if [[ "$UI_DEVICE_ID" == small-phone && "$UI_API" == 26 && "$OFFLINE_CAPTURE_ENABLED" == true &&
      "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted ]]; then
    API26_OBSERVE=true
    if [[ "${OFFLINE_CAPTURE_STATUS:-}" == ok && "${CI_EXPECTED_API:-}" == 26 &&
          "${ANDROID_SERIAL:-}" == emulator-5554 && "${CI_EXPECTED_SERIAL:-}" == emulator-5554 ]]; then
        API26_BOUNDARY=$(timeout -k 1 2 stat -c '%d:%i:%s' -- "${OFFLINE_LOG_RAW:-}" 2>/dev/null) || API26_BOUNDARY=
    fi
fi
INSTRUMENT_EXIT=0
# Explicitly capture expected command failures. set +e alone does not disable
# the ERR trap and previously discarded the original JUnit/diagnostics.
# Both Watch Later and HiWear now collect complete paired frames. Keep
# individual deadlines unchanged and reserve time for both suites.
INSTRUMENT_START=$SECONDS
timeout 1650 adb shell am instrument -w -r \
    -e class "$TEST_CSV" "${TEST_ARGS[@]}" \
    -e listener com.RobinNotBad.BiliClient.ui.UiReportListener \
    "$TEST_PKG/androidx.test.runner.AndroidJUnitRunner" > "$REPORT/instrumentation.txt" 2>&1 || INSTRUMENT_EXIT=$?
INSTRUMENT_ELAPSED=$((SECONDS - INSTRUMENT_START))
if (( INSTRUMENT_EXIT != 0 )) && [[ "$API26_OBSERVE" == true ]]; then
    hints=UNKNOWN
    if [[ "${OFFLINE_CAPTURE_STATUS:-}" == ok && -n "$API26_BOUNDARY" ]]; then
        hints=$(timeout -k 1 2 python3 -B scripts/ui/api26_guest.py "${OFFLINE_LOG_RAW:-}" \
            "${OFFLINE_CAPTURE_ID:-}" "$API26_BOUNDARY" 2>/dev/null) || hints=UNKNOWN
    fi
    stage "API26 rc=$INSTRUMENT_EXIT elapsed_s=$INSTRUMENT_ELAPSED untimed_log_hints=${hints:-UNKNOWN} same_guest=UNKNOWN cause=UNKNOWN" || :
fi
# The cold-start snapshot predates instrumentation. Sample the current guest
# before IME cleanup can change focus. Diagnostic failure must not replace rc.
if (( INSTRUMENT_EXIT != 0 )) && [[ "$UI_DEVICE_ID" == round-watch && "$UI_API" == 30 ]]; then
    foreground=$(timeout -k 1 3 adb shell dumpsys activity activities 2>/dev/null |
        python3 -B scripts/ui/interrupted_runner_summary.py --foreground 2>/dev/null) || foreground=UNKNOWN
    stage "round interruption elapsed_s=$INSTRUMENT_ELAPSED limit_s=1650 foreground=$foreground" || :
fi
if [[ "$HIWEAR_WEAR_IME" == hosted-wear-30 ]]; then
    ANDROID_SERIAL="$HIWEAR_IME_SERIAL" HIWEAR_IME_PIN="$HIWEAR_IME_SERIAL" python3 -B scripts/ui/hiwear_fixture_ime_host.py finish "$REPORT/hiwear-ime-host.json" "$INSTRUMENT_EXIT" || HIWEAR_IME_HOST_EXIT=$?
fi
ORIGINAL_FAILURE=$INSTRUMENT_EXIT
if (( ORIGINAL_FAILURE == 0 )); then ORIGINAL_FAILURE=$HIWEAR_IME_HOST_EXIT; fi
# Preserve the already-observed nonzero result even if an optional diagnostic
# or the host report filesystem subsequently fails.
if (( ORIGINAL_FAILURE != 0 )); then
    trap 'exit "$ORIGINAL_FAILURE"' ERR
    stage "instrumentation exit=$INSTRUMENT_EXIT; fixture IME host exit=$HIWEAR_IME_HOST_EXIT" || :
else
    stage "instrumentation exit=$INSTRUMENT_EXIT; fixture IME host exit=$HIWEAR_IME_HOST_EXIT"
fi
if [[ "$OFFLINE_CAPTURE_ENABLED" == true ]]; then
    offline_log_finish "$REPORT/offline-feed-path-audit.json" || OFFLINE_PATH_EXIT=$?
fi

# A command/fixture retirement failure is not a completed test suite. Capture
# bounded read-only evidence, keep the original nonzero rc, and do not launch
# fresh fixture work on a potentially failed guest. The ordinary success path
# still verifies every original mandatory receipt.
if (( ORIGINAL_FAILURE != 0 )); then
    stage "collect interrupted instrumentation evidence (no replay)" || :
    if mkdir -p "$REPORT/ui-report"; then
        if timeout -k 2 8 adb exec-out run-as "$PKG" cat files/ui-report/TEST-ui-smoke.xml \
            > "$REPORT/ui-report/TEST-ui-smoke.xml" 2> "$REPORT/ui-report-pull-error.txt" \
            && [[ -s "$REPORT/ui-report/TEST-ui-smoke.xml" ]]; then
            cp "$REPORT/ui-report/TEST-ui-smoke.xml" "$REPORT/TEST-ui-smoke.xml" || :
        else
            # Preserve any partial original separately; the strict reporter
            # must still see the real nonzero status even with valid XML.
            timeout -k 2 8 adb pull "/sdcard/Android/data/$PKG/files/ui-report/TEST-ui-smoke.xml" \
                "$REPORT/TEST-ui-smoke.xml" >> "$REPORT/ui-report-pull-error.txt" 2>&1 || :
        fi
        if [[ "${SORT_SQUARE_POST:-false}" == true ]]; then collect_square_sort_post; fi
        python3 -B scripts/ui/hiwear_failure_summary.py junit "$REPORT/TEST-ui-smoke.xml" >&2 || :
        python3 -B scripts/ui/standard_failure_summary.py "$REPORT/TEST-ui-smoke.xml" "$TEST_CSV" >&2 || :
        # An interrupted runner may have no complete XML. Emit only an exact
        # source-bound transcript observation; never infer the failure's cause
        # or change its original rc, and never replay a test.
        if (( INSTRUMENT_EXIT != 0 )) && [[ -n "${METHOD_CONTRACT:-}" ]]; then
            observation=$(python3 -B scripts/ui/interrupted_runner_summary.py "$REPORT/instrumentation.txt" \
                "$REPORT/TEST-ui-smoke.xml" "$METHOD_CONTRACT" "$TEST_CSV" 2>/dev/null) || \
                observation='Standard interrupted runner: cause=UNKNOWN last=NONE status=UNKNOWN terminal=UNKNOWN'
            if [[ -n "$observation" ]]; then
                stage "$observation" >&2 || :
            fi
        fi
        timeout -k 2 8 adb pull "/sdcard/Android/data/$PKG/files/ui-shots" "$REPORT/.interrupted-shots" >/dev/null 2>&1 || :
        if [[ -d "$REPORT/.interrupted-shots" ]]; then
            find "$REPORT/.interrupted-shots" -type f -name '*.png' -exec cp {} "$REPORT/screenshots/" \; 2>/dev/null || :
            rm -rf "$REPORT/.interrupted-shots" || :
        fi
        timeout -k 2 8 adb logcat -d -v threadtime > "$REPORT/logcat/all-threadtime.txt" 2>/dev/null || :
        timeout -k 2 8 adb logcat -d -b crash -v threadtime > "$REPORT/logcat/crash-buffer.txt" 2>/dev/null || :
    fi
    # The actual suite return and IME restoration return are separate. A
    # successful XML never overrides either one.
    INTERRUPTED_REPORT_EXIT=0
    python3 scripts/ui/make-report.py \
        --report-dir "$REPORT" --device-id "$UI_DEVICE_ID" --label "$UI_LABEL" --api "$UI_API" \
        --run-url "${GITHUB_SERVER_URL:-https://github.com}/${GITHUB_REPOSITORY:-}/actions/runs/${GITHUB_RUN_ID:-}" \
        --commit "${GITHUB_SHA:-}" --instrumentation-exit "$INSTRUMENT_EXIT" \
        --hiwear-ime-host-exit "$HIWEAR_IME_HOST_EXIT" "${EXPECTED_ARGS[@]}" ${COLD_START_ARGS[@]+"${COLD_START_ARGS[@]}"} \
        > "$REPORT/report-build.txt" 2>&1 || INTERRUPTED_REPORT_EXIT=$?
    cat "$REPORT/report-build.txt" || :
    if [[ -f "$REPORT/job-summary.md" ]]; then
        printf '\n- Original instrumentation exit %s; HiWear IME host exit %s; report exit %s. Mandatory subsequent screenshot/fixture acceptance UNVERIFIED; no replay.\n' \
            "$INSTRUMENT_EXIT" "$HIWEAR_IME_HOST_EXIT" "$INTERRUPTED_REPORT_EXIT" >> "$REPORT/job-summary.md" || :
        if [[ "$OFFLINE_CAPTURE_ENABLED" == true ]]; then
            printf '\n- Interrupted offline cached feed private-path audit: exit %s; see offline-feed-path-audit.json.\n' "$OFFLINE_PATH_EXIT" >> "$REPORT/job-summary.md" || :
        fi
    fi
    exit "$ORIGINAL_FAILURE"
fi

stage "pull screenshots / reports / logcat"
SHOT_TMP="$REPORT/.shots-tmp"
# Only the new Watch Later gate relies on SHA-bound originals. Clear any
# stale files with its synthetic names; leave every other screenshot untouched.
WATCH_LATER_EVIDENCE_EXIT=0
if [[ -n "$METHOD_CONTRACT" ]]; then
    find "$REPORT/screenshots" -maxdepth 1 -type f -name 'watch-later-*.png' -delete
    if [[ -d "$SHOT_TMP" ]]; then
        find "$SHOT_TMP" -type f -name 'watch-later-*.png' -delete
    fi
    rm -f "$REPORT/watch-later-evidence.json"
fi
adb pull "/sdcard/Android/data/$PKG/files/ui-shots" "$SHOT_TMP" >/dev/null 2>&1 || true
find "$SHOT_TMP" -type f -name '*.png' -exec cp {} "$REPORT/screenshots/" \; 2>/dev/null || true
rm -rf "$SHOT_TMP"
CLANNAD_RECORD_EXIT=0
if [[ "$CLANNAD_RECORD" == true ]]; then
    mkdir -p "$REPORT/clannad-recordings"
    for theme in day night; do
        name="rebili-clannad-$theme-180.mp4"
        output="$REPORT/clannad-recordings/$name"
        # Only the two known fresh paths from the isolated fixture. No fabricated
        # replacement, and do not relabel missing/invalid recordings as passed.
        failure=""
        if ! timeout -k 2 20 adb pull "/data/local/tmp/$name" "$output" >/dev/null 2>&1; then
            failure=pull-failed
        elif [[ ! -s "$output" || $(wc -c <"$output") -le 1000 || $(wc -c <"$output") -gt 32000000 ]]; then
            failure=invalid-size
        elif ! command -v ffprobe >/dev/null; then
            failure=ffprobe-missing
        elif ! timeout -k 2 20 ffprobe -v error -select_streams v:0 -show_entries stream=width,height:format=duration -of json "$output" >"$output.json"; then
            failure=ffprobe-failed
        elif ! python3 -B -c 'import json,sys; d=json.load(open(sys.argv[1])); streams=d["streams"]; assert len(streams)==1 and min(streams[0]["width"],streams[0]["height"])>0 and 1<=float(d["format"]["duration"])<=15' "$output.json"; then
            failure=invalid-metadata
        fi
        if [[ -z "$failure" ]]; then
            printf '%s verified original video container\n' "$name" >> "$REPORT/clannad-recordings/status.txt"
        else
            stage "Clannad $theme recording NOT VERIFIED ($failure)"
            printf '%s unavailable or invalid (%s); native recording NOT VERIFIED\n' "$name" "$failure" >> "$REPORT/clannad-recordings/status.txt"
            CLANNAD_RECORD_EXIT=2
        fi
    done
fi
# Classified existing exporter errors from the isolated synthetic run, no raw payload.
timeout 20 adb shell "logcat -d -v brief 'SettingsBackupUtil>exportToFile:E' 'System.out:I' '*:S'" |
    python3 -B scripts/legacy-resources/hiwear_backup_diag.py > "$REPORT/hiwear-backup-error-category.txt" || :
HIWEAR_CAPTURE_EXIT=$HIWEAR_IME_HOST_EXIT
mkdir -p "$REPORT/hiwear-manual"
for shape_scale in square-100 round-180; do
    shape=${shape_scale%-*}; scale=${shape_scale#*-}
    receipt="$REPORT/hiwear-manual/hiwear-$shape_scale.txt"
    adb exec-out run-as "$PKG" cat "files/hiwear-manual/hiwear-$shape_scale.txt" > "$receipt" || HIWEAR_CAPTURE_EXIT=2
    # Back diagnostic is never a successful receipt; capture the original
    # pre-cleanup state even when system Back failed to return to About.
    diag="$REPORT/hiwear-manual/hiwear-$shape_scale-back-diagnostics.txt"
    if adb exec-out run-as "$PKG" cat "files/hiwear-manual/hiwear-$shape_scale-back-diagnostics.txt" >"$diag.tmp" 2>/dev/null &&
        grep -Fxq "HIWEAR_BACK_DIAGNOSTIC_ONLY schema=1 tag=$shape_scale" "$diag.tmp" &&
        [[ $(wc -c <"$diag.tmp") -le 65536 ]]; then
        mv "$diag.tmp" "$diag"
    else
        rm -f "$diag.tmp"
    fi
    for marker_stage in loaded bottom; do
        stem="hiwear-$shape_scale-$marker_stage"
        diag="$REPORT/hiwear-manual/$stem-marker-diagnostics.txt"
        if adb exec-out run-as "$PKG" cat "files/hiwear-manual/$stem-marker-diagnostics.txt" >"$diag.tmp" 2>/dev/null &&
            grep -Fxq "HIWEAR_MARKER_DIAGNOSTIC_ONLY schema=1 tag=$shape_scale stage=$marker_stage" "$diag.tmp" &&
            [[ $(wc -c <"$diag.tmp") -le 16384 ]]; then
            mv "$diag.tmp" "$diag"
            adb exec-out run-as "$PKG" cat "files/hiwear-manual/$stem-first-failure.png.b64" 2>/dev/null |
                python3 -B scripts/legacy-resources/evidence.py screenshot "$REPORT/hiwear-manual/$stem-first-failure.png" ||
                printf 'HiWear marker failure PNG unavailable: %s\n' "$stem" >&2
        else
            rm -f "$diag.tmp"
        fi
    done
    for stage in entry before loaded bottom; do
        for suffix in -first ""; do
            name="hiwear-$shape_scale-$stage$suffix.png"
            adb exec-out run-as "$PKG" cat "files/hiwear-manual/$name.b64" | \
                python3 -B scripts/legacy-resources/evidence.py screenshot "$REPORT/screenshots/$name" || HIWEAR_CAPTURE_EXIT=2
        done
    done
    python3 -B scripts/legacy-resources/evidence.py hiwear-frames "$REPORT/screenshots" "$receipt" "$shape" "$scale" || HIWEAR_CAPTURE_EXIT=2
    # Failure-only raw geometry/ownership trace and exact compositor capture.
    # Missing optional diagnostics never count as a pass; required account proofs below
    # still independently enforce every frame, raw result and original PNG hash.
    mkdir -p "$REPORT/hiwear-account-diagnostics"
    diag="hiwear-account-$shape_scale-diagnostics.txt"
    tmp="$REPORT/hiwear-account-diagnostics/$diag.tmp"
    if adb exec-out run-as "$PKG" cat "files/hiwear-account/$diag" >"$tmp" 2>/dev/null &&
        python3 -B scripts/ui/hiwear_failure_summary.py account "$tmp" "$shape_scale" >&2; then
        # The helper emits only fixed failure categories from a complete envelope.
        mv "$tmp" "$REPORT/hiwear-account-diagnostics/$diag"
        name="hiwear-account-$shape_scale-first-failure.png"
        adb exec-out run-as "$PKG" cat "files/hiwear-account/$name.b64" 2>/dev/null |
            python3 -B scripts/legacy-resources/evidence.py screenshot "$REPORT/hiwear-account-diagnostics/$name" ||
            printf 'HiWear first-failure PNG unavailable: %s\n' "$name" >&2
    else
        rm -f "$tmp"
    fi
    for stage in remember trust remember-on provider challenge trust-on history-file history; do
        for suffix in -first ""; do
            name="hiwear-account-$shape_scale-$stage$suffix.png"
            adb exec-out run-as "$PKG" cat "files/hiwear-account/$name.b64" | \
                python3 -B scripts/legacy-resources/evidence.py screenshot "$REPORT/screenshots/$name" || HIWEAR_CAPTURE_EXIT=2
        done
    done
    account_receipt="$REPORT/hiwear-manual/hiwear-account-$shape_scale.txt"
    adb exec-out run-as "$PKG" cat "files/hiwear-account/hiwear-account-$shape_scale.txt" > "$account_receipt" || HIWEAR_CAPTURE_EXIT=2
    python3 -B scripts/legacy-resources/evidence.py hiwear-account-frames "$REPORT/screenshots" "$account_receipt" "$REPORT/instrumentation.txt" "$shape" "$scale" standard "$UI_ROUND" "$HIWEAR_WEAR_IME" || HIWEAR_CAPTURE_EXIT=2
done
WATCH_VISUAL_CAPTURE_EXIT=0
if [[ "$WATCH_VISUAL_AUDIT" == true ]]; then
    for shot in menu-enabled menu-hidden appearance wallpaper-library search-header-idle \
               player-subtitle-menu-before player-subtitle-off; do
        file="watch-audit-$shot.png"
        if [[ ! -s "$REPORT/screenshots/$file" ]]; then
            adb exec-out run-as "$PKG" cat "/sdcard/Android/data/$PKG/files/ui-shots/$file" \
                > "$REPORT/screenshots/$file" 2>/dev/null || true
        fi
        if ! python3 -c 'import sys; assert open(sys.argv[1], "rb").read(8) == b"\x89PNG\r\n\x1a\n"' "$REPORT/screenshots/$file"; then
            stage "missing watch-audit screenshot: $file"
            rm -f "$REPORT/screenshots/$file"
            WATCH_VISUAL_CAPTURE_EXIT=2
        fi
    done
fi
mkdir -p "$REPORT/ui-report"
# Android 11 可能阻止 adb pull 读取 Android/data，即使 app 已成功写入 XML。
if adb exec-out run-as "$PKG" cat files/ui-report/TEST-ui-smoke.xml \
    > "$REPORT/ui-report/TEST-ui-smoke.xml" 2> "$REPORT/ui-report-pull-error.txt" \
    && [ -s "$REPORT/ui-report/TEST-ui-smoke.xml" ]; then
    mv "$REPORT/ui-report/TEST-ui-smoke.xml" "$REPORT/TEST-ui-smoke.xml"
else
    # 允许手动用旧测试包复测，拉不到时仍由报告生成器按失败处理。
    adb pull "/sdcard/Android/data/$PKG/files/ui-report/TEST-ui-smoke.xml" \
        "$REPORT/TEST-ui-smoke.xml" >> "$REPORT/ui-report-pull-error.txt" 2>&1 || true
fi
if [[ "${SORT_SQUARE_POST:-false}" == true ]]; then collect_square_sort_post; fi
# Derive specific HiWear locations from the original unique failed JUnit
# method, with exact source bindings. Never print arbitrary stack messages.
python3 -B scripts/ui/hiwear_failure_summary.py junit "$REPORT/TEST-ui-smoke.xml" >&2 || :
python3 -B scripts/ui/standard_failure_summary.py "$REPORT/TEST-ui-smoke.xml" "$TEST_CSV" >&2 || :
adb exec-out run-as "$PKG" cat files/ui-report/summary.txt > "$REPORT/ui-report/summary.txt" 2>/dev/null || true
# Watch Later's method statuses and private original PNGs are mandatory on
# the four hosted standard lanes, including the before/after negative fixture.
# If ordinary instrumentation failed, retain that original result's priority.
if [[ -n "$METHOD_CONTRACT" ]]; then
    stage "verify Watch Later exact method/frame evidence"
    python3 -B scripts/ui/verify-watch-later-standard.py "$REPORT" "$PKG" \
        > "$REPORT/watch-later-evidence-run.txt" 2>&1 || WATCH_LATER_EVIDENCE_EXIT=$?
fi
adb logcat -d -v threadtime > "$REPORT/logcat/all-threadtime.txt" 2>/dev/null || true
adb logcat -d -b crash -v threadtime > "$REPORT/logcat/crash-buffer.txt" 2>/dev/null || true
adb shell dumpsys activity activities > "$REPORT/dumpsys-activities.txt" 2>/dev/null || true
adb shell dumpsys window > "$REPORT/dumpsys-window.txt" 2>/dev/null || true

stage "visual diff"
python3 scripts/ui/visual-diff.py \
    --current "$REPORT/screenshots" \
    --baseline "ui-baselines/$UI_DEVICE_ID" \
    --out "$REPORT/diff" > "$REPORT/diff-run.txt" 2>&1 || true

stage "write status + HTML"
REPORT_EXIT=0
python3 scripts/ui/make-report.py \
    --report-dir "$REPORT" \
    --device-id "$UI_DEVICE_ID" \
    --label "$UI_LABEL" \
    --api "$UI_API" \
    --run-url "${GITHUB_SERVER_URL:-https://github.com}/${GITHUB_REPOSITORY:-}/actions/runs/${GITHUB_RUN_ID:-}" \
    --commit "${GITHUB_SHA:-}" \
    --instrumentation-exit "$INSTRUMENT_EXIT" "${EXPECTED_ARGS[@]}" ${COLD_START_ARGS[@]+"${COLD_START_ARGS[@]}"} > "$REPORT/report-build.txt" 2>&1 || REPORT_EXIT=$?
cat "$REPORT/report-build.txt"
if (( REPORT_EXIT != 0 || WATCH_LATER_EVIDENCE_EXIT != 0 )); then
    # Only known fixture source filenames and line numbers from the original
    # execution; no user/device text, no replay, and no change to exit status.
    grep -Eo '(WatchLaterMenuContract|UiSmokeTest|QookieGeometryEvidence)\.java:[0-9]{1,6}\)' "$REPORT/instrumentation.txt" | sort -u | head -20 || :
fi
if [[ -n "$METHOD_CONTRACT" ]]; then
    printf '\n- Watch Later original screenshot integrity: exit %s; see watch-later-evidence.json and watch-later-evidence-run.txt.\n' \
        "$WATCH_LATER_EVIDENCE_EXIT" >> "$REPORT/job-summary.md"
fi
if [[ "$OFFLINE_CAPTURE_ENABLED" == true ]]; then
    printf '\n- Offline cached feed private-path audit: exit %s; see offline-feed-path-audit.json.\n' "$OFFLINE_PATH_EXIT" >> "$REPORT/job-summary.md"
fi
if [[ "$CLANNAD_RECORD" == true ]]; then
    printf '\n- Clannad device screenrecord (day/night at 1.8x): exit %s; see clannad-recordings/status.txt and original MP4s.\n' "$CLANNAD_RECORD_EXIT" >> "$REPORT/job-summary.md"
fi

# Reuse the already running hosted round-watch emulator; no other matrix entry/event changes.
# The existing UI suite must pass first, and the fixture itself is a real additional gate.
if [[ "$REPORT_EXIT" == 0 && "${GITHUB_ACTIONS:-}" == true &&
      "${GITHUB_EVENT_NAME:-}" == pull_request && "$UI_DEVICE_ID" == round-watch ]]; then
    stage "external MP4: separate UID, URI grant/revoke, native frame"
    mkdir -p "$REPORT/external-mp4"
    EXTERNAL_MP4_EXIT=0
    APP_ID="$PKG" ANDROID_SERIAL="${ANDROID_SERIAL:-emulator-5554}" EXPECTED_API="$UI_API" \
        OUT_DIR="$REPORT/external-mp4" bash scripts/ui/external-mp4-fixture/run.sh 2>&1 \
        | tee "$REPORT/external-mp4/run.txt" || EXTERNAL_MP4_EXIT=$?
    if [[ "$EXTERNAL_MP4_EXIT" == 0 ]]; then
        printf '\n- External MP4 (separate UID, API %s): PASS.\n' "$UI_API" >> "$REPORT/job-summary.md"
    else
        printf '\n- External MP4 (separate UID, API %s): FAILED (exit %s); see external-mp4/run.txt.\n' \
            "$UI_API" "$EXTERNAL_MP4_EXIT" >> "$REPORT/job-summary.md"
        stage "external MP4 FAILED (exit $EXTERNAL_MP4_EXIT)"
        exit "$EXTERNAL_MP4_EXIT"
    fi
fi

case "$REPORT_EXIT" in
    0) if (( WATCH_LATER_EVIDENCE_EXIT != 0 )); then
           stage "RESULT=FAILED（稍后再看原始截图证据未通过）"
       else stage "RESULT=PASS"; fi ;;
    1) stage "RESULT=FAILED（存在失败用例）" ;;
    *) stage "RESULT=INFRA_FAILED（仪器化未完成或专项未执行）" ;;
esac
# Finish and collect all existing smoke assertions first. If this checkout supplies the
# optional wallpaper test, use only the hosted PR's disposable small-phone Debug AVD.
# Local, release/tag, push and manual runs keep their original behavior.
FIXTURE_EXIT=0
WALLPAPER_FIXTURE=scripts/ui/run-wallpaper-picker-fixture.sh
WALLPAPER_TEST=app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/WallpaperPickerRoundTripDeviceTest.java
if [[ "${GITHUB_ACTIONS:-}" == true && "${GITHUB_EVENT_NAME:-}" == pull_request &&
      "$UI_DEVICE_ID" == small-phone && -f "$WALLPAPER_FIXTURE" && -f "$WALLPAPER_TEST" ]]; then
    stage "wallpaper fixture: provider result and independent cold starts"
    bash "$WALLPAPER_FIXTURE" "$PKG" "$TEST_PKG" \
        > "$REPORT/wallpaper-picker-fixture.txt" 2>&1 || FIXTURE_EXIT=$?
    cat "$REPORT/wallpaper-picker-fixture.txt"
    if (( FIXTURE_EXIT == 0 )); then
        stage "wallpaper fixture: PASS"
    else
        stage "wallpaper fixture: FAILED (exit $FIXTURE_EXIT)"
    fi
fi
# One isolated 1.8x instrumentation process AFTER the ordinary suite and its
# fixtures so a global density/configuration cache cannot affect unrelated tests.
MENU_GLYPH_EXIT=0
if [[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted &&
      ( "$UI_DEVICE_ID" == round-watch || "$UI_DEVICE_ID" == small-phone ) ]]; then
    stage "menu glyphs: fresh process, actual high-scale glyph frames and taps"
    bash scripts/ui/run-menu-glyph-fixture.sh "$PKG" "$TEST_PKG" "$REPORT" "$UI_ROUND" || MENU_GLYPH_EXIT=$?
    printf '\n- Isolated menu glyphs (API %s): exit %s; see menu-glyphs/.\n' "$UI_API" "$MENU_GLYPH_EXIT" >> "$REPORT/job-summary.md"
fi
if (( REPORT_EXIT != 0 )); then exit "$REPORT_EXIT"; fi
if (( CLANNAD_RECORD_EXIT != 0 )); then exit "$CLANNAD_RECORD_EXIT"; fi
if (( HIWEAR_CAPTURE_EXIT != 0 )); then exit "$HIWEAR_CAPTURE_EXIT"; fi
if (( WATCH_VISUAL_CAPTURE_EXIT != 0 )); then exit "$WATCH_VISUAL_CAPTURE_EXIT"; fi
if (( MENU_GLYPH_EXIT != 0 )); then exit "$MENU_GLYPH_EXIT"; fi
if (( OFFLINE_PATH_EXIT != 0 )); then exit "$OFFLINE_PATH_EXIT"; fi
if (( FIXTURE_EXIT != 0 )); then exit "$FIXTURE_EXIT"; fi
exit "$WATCH_LATER_EVIDENCE_EXIT"
