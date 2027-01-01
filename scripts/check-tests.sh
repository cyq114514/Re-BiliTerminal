#!/usr/bin/env bash
# 用途：测试体系不变量检查（只读，不联网、不运行测试）。
#
# 检查两类问题：
#   1) 关键业务约束被测试/重构悄悄破坏（例：收藏夹音频播放「不请求 Audio Focus」的设计）；
#   2) 测试本身不合规（真实 B 站地址、真实凭据、测试依赖误进 release、@Ignore 吞用例…）。
#
# 用法：scripts/check-tests.sh
# 退出码：0 = 通过（允许 WARN）；1 = 存在 FAIL。
# 说明：这是质量门禁的一部分，与 JUnit 互补；断言都基于源码文本，不执行被测代码。

set -u

ROOT=$(git -C "$(dirname "$0")" rev-parse --show-toplevel 2>/dev/null) || {
    echo "FAIL: 当前目录不在 git 仓库内" >&2
    exit 1
}
cd "$ROOT" || exit 1

fail=0
warn=0
ok()   { printf '[ OK ] %s\n' "$*"; }
info() { printf '[INFO] %s\n' "$*"; }
no()   { printf '[WARN] %s\n' "$*"; warn=$((warn + 1)); }
bad()  { printf '[FAIL] %s\n' "$*"; fail=$((fail + 1)); }

TEST_DIR=app/src/test/java
ANDROID_TEST_DIR=app/src/androidTest/java
AUDIO_SERVICE=app/src/main/java/com/RobinNotBad/BiliClient/service/AudioPlayerService.java
WF=.github/workflows/ci.yml
WF_DIR=.github/workflows

echo "== 测试体系不变量检查 =="

# 1. 测试基础设施
if [ -d "$TEST_DIR" ]; then
    test_count=$(find "$TEST_DIR" -name '*Test.java' -type f 2>/dev/null | wc -l | tr -d ' ')
    ok "JVM 测试目录存在（$test_count 个 *Test.java）"
    if [ "$test_count" -lt 10 ]; then
        no "测试文件只有 $test_count 个：核心业务覆盖可能不完整（预期 ≥10）"
    fi
else
    bad "缺少 ${TEST_DIR}（JVM 单元测试目录）"
fi

if grep -qE "^[[:space:]]*testImplementation[[:space:]]+'junit:junit" app/build.gradle 2>/dev/null; then
    ok "JUnit 使用 testImplementation（不会进 release）"
else
    bad "app/build.gradle 缺少 testImplementation junit（测试依赖未隔离）"
fi

if grep -qE "^[[:space:]]*implementation[[:space:]]+'junit:junit" app/build.gradle 2>/dev/null; then
    bad "JUnit 被写成 implementation：测试依赖会进入运行时/APK"
fi

if grep -qE "^[[:space:]]*testImplementation[[:space:]]+'org.robolectric:robolectric" app/build.gradle 2>/dev/null; then
    ok "Robolectric 使用 testImplementation（仅 JVM 测试）"
else
    info "未使用 Robolectric（若测试不需要 Android 框架可接受）"
fi

# 2. 音频播放设计约束：收藏夹音频与视频并行，刻意不请求 Audio Focus。
#    任何 requestAudioFocus/abandonAudioFocus 调用都会让音乐打断其它音频，属于设计红线。
if [ -f "$AUDIO_SERVICE" ]; then
    if grep -nE 'requestAudioFocus|abandonAudioFocus|AudioManager\.AUDIOFOCUS' "$AUDIO_SERVICE" >/dev/null 2>&1; then
        bad "AudioPlayerService 出现 Audio Focus 调用：违反「收藏夹音频与视频并行/不抢焦点」设计"
        grep -nE 'requestAudioFocus|abandonAudioFocus|AudioManager\.AUDIOFOCUS' "$AUDIO_SERVICE" | sed 's/^/       /'
    else
        ok "AudioPlayerService 未请求 Audio Focus（与视频并行播放的设计保持不变）"
    fi
else
    bad "缺少 ${AUDIO_SERVICE}（无法校验音频焦点设计约束）"
fi

# 3. 测试不得依赖真实线上服务/凭据
real_net=$(grep -rnE 'https?://(api|app|api\.live|passport|space|www)\.bilibili\.com|https?://[^"[:space:]]*supabase|b23\.tv' "$TEST_DIR" 2>/dev/null || true)
if [ -n "$real_net" ]; then
    bad "测试源码出现真实 B 站/Supabase 地址（测试必须离线、用虚构数据）："
    printf '%s\n' "$real_net" | head -10 | sed 's/^/       /'
else
    ok "测试源码未出现真实 B 站/Supabase 地址"
fi

creds=$(grep -rnE 'SESSDATA=|bili_jct=|access_key=[A-Za-z0-9]{8,}|-----BEGIN [A-Z ]*PRIVATE KEY-----' "$TEST_DIR" 2>/dev/null || true)
if [ -n "$creds" ]; then
    bad "测试源码出现疑似真实凭据/私钥："
    printf '%s\n' "$creds" | head -5 | sed 's/^/       /'
else
    ok "测试源码未包含真实凭据"
fi

# 仅是文本提示（保留 WARN）：直接/全限定 @Ignore 和常见 Kotlin Ignore 别名导入。
# 不解析 Java/Kotlin 符号、注释或字符串；其他间接/别名声明仍需代码审核。
ignored=""
ignore_scan_failed=0
for dir in "$TEST_DIR" app/src/test/kotlin "$ANDROID_TEST_DIR" app/src/androidTest/kotlin; do
    [ -d "$dir" ] || continue
    hits=$(grep -rnE --include='*.java' --include='*.kt' \
        '@([A-Za-z_$][A-Za-z0-9_$]*\.)*Ignore([^[:alnum:]_$]|$)|^[[:space:]]*import[[:space:]]+(org\.junit|kotlin\.test)\.Ignore[[:space:]]+as[[:space:]]+' \
        "$dir" 2>/dev/null)
    scan_rc=$?
    if [ "$scan_rc" -gt 1 ]; then
        no "无法完整扫描 $dir 中的 Ignore 文本"
        ignore_scan_failed=1
    fi
    [ -z "$hits" ] || ignored="${ignored}${ignored:+
}${hits}"
done
if [ -n "$ignored" ]; then
    no "存在 @Ignore 跳过用例或别名导入的文本线索（JVM 与 androidTest 均检查）：必须说明原因，不能用来让门禁变绿"
    printf '%s\n' "$ignored" | head -8 | sed 's/^/       /'
elif [ "$ignore_scan_failed" -eq 0 ]; then
    ok "JVM 与 androidTest 均没有 @Ignore 跳过用例的文本命中（Java/Kotlin；非语义证明）"
fi

# 4. 播放页「底部文字贴底」不得绕开 PlayerBottomTextPolicy
#    1.4.4 的旧版布局开关（activity_player_legacy）没有 bottom_text_bar 这一层容器；
#    贴底位移一旦只认它，旧版下 delta 恒为 0、进度/在线人数卡在画面中间——正是 1.4.2
#    修过的问题。锚点回退与位移口径收在策略类里，fadeControls 必须走它；
#    这里防止后来的重构把这处回退又拆掉（纯 JVM 测试覆盖不到这行接线）。
PLAYER_ACTIVITY=app/src/main/java/com/RobinNotBad/BiliClient/activity/player/PlayerActivity.java
PLAYER_TEXT_POLICY=app/src/main/java/com/RobinNotBad/BiliClient/activity/player/PlayerBottomTextPolicy.java

if [ -f "$PLAYER_ACTIVITY" ]; then
    if grep -q 'PlayerBottomTextPolicy.stickAnchor' "$PLAYER_ACTIVITY" \
        && grep -q 'PlayerBottomTextPolicy.stickDelta' "$PLAYER_ACTIVITY"; then
        ok "播放页底部文字贴底走 PlayerBottomTextPolicy（旧版布局有锚点回退）"
    else
        bad "fadeControls 未使用 PlayerBottomTextPolicy：旧版布局（无 bottom_text_bar）下贴底会失效"
    fi
    inline_anchor=$(grep -nE 'bottom_text_bar\.getBottom\(\)' "$PLAYER_ACTIVITY" 2>/dev/null || true)
    if [ -n "$inline_anchor" ]; then
        bad "播放页仍直接用 bottom_text_bar.getBottom() 算贴底位移：旧版布局下它是 null，贴底被静默跳过"
        printf '%s\n' "$inline_anchor" | sed 's/^/       /'
    else
        ok "播放页没有绕过策略类直接用 bottom_text_bar 算位移"
    fi
else
    bad "缺少 ${PLAYER_ACTIVITY}（无法校验贴底锚点回退）"
fi

if [ ! -f "$PLAYER_TEXT_POLICY" ]; then
    bad "缺少 ${PLAYER_TEXT_POLICY}（贴底锚点回退的收口处）"
fi

# 5. CI 必须真的跑测试，且不得用 continue-on-error 吞核心失败
if [ -f "$WF" ]; then
    if grep -qE ':app:testDebugUnitTest' "$WF"; then
        ok "CI 执行 :app:testDebugUnitTest"
    else
        bad "CI 未执行 :app:testDebugUnitTest（测试无法成为质量门禁）"
    fi
    if grep -nE 'continue-on-error:[[:space:]]*true' "$WF" >/dev/null 2>&1; then
        bad "CI 使用 continue-on-error: true：可能隐藏核心测试/构建失败"
    else
        ok "CI 未使用 continue-on-error 隐藏失败"
    fi
else
    bad "缺少 $WF"
fi
# GitHub Actions 的 job/step continue-on-error 可掩盖失败；本仓库只允许显式 false。
# 官方语法：https://docs.github.com/en/actions/reference/workflows-and-actions/workflow-syntax
# 使用现有 CI Scope Planner 同款 PyYAML 依赖；无法读取/解析绝不视为通过。
if hidden=$(python3 -B - "$WF_DIR" 2>&1 <<'PY'
from pathlib import Path
import sys

try:
    import yaml
except ImportError:
    print("检查 workflow 需要 Python 3 和 PyYAML（CI Scope Planner 已使用）")
    sys.exit(1)

MAP, SEQ, BOOL = ("tag:yaml.org,2002:" + t for t in ("map", "seq", "bool"))


class Unverified(ValueError):
    def __init__(self, node, reason):
        self.line = getattr(getattr(node, "start_mark", None), "line", 0) + 1
        super().__init__(reason)


def mapping(node, where):
    if not isinstance(node, yaml.MappingNode) or node.tag != MAP:
        raise Unverified(node, where + " 必须是 mapping")
    fields = {}
    for key, value in node.value:
        if not isinstance(key, yaml.ScalarNode) or key.value == "<<":
            raise Unverified(key, where + " 含未知/合并键")
        # 不依赖 YAML 1.1 对 on/off 等普通键的隐式类型；歧义/重复配置不能放行。
        name = key.value.casefold()
        if name in fields:
            raise Unverified(key, where + " 含重复键")
        fields[name] = value
    return fields


def check_policy(fields, where):
    if "continue-on-error" not in fields:
        return
    node = fields["continue-on-error"]
    # 只接受 YAML 的布尔 false，不接受字符串、表达式或 YAML 1.1 的 no/off。
    if not (isinstance(node, yaml.ScalarNode) and node.tag == BOOL
            and node.style is None and node.value.lower() == "false"):
        raise Unverified(node, "存在 workflow 使用 continue-on-error: true 或其他非字面量 false（" + where + "）")


def check_steps(node, depth=0, active=None, checked=None):
    if not isinstance(node, yaml.SequenceNode) or node.tag != SEQ or depth > 16:
        raise Unverified(node, "steps/parallel 必须是明确的有限列表")
    # alias 可共享节点；拒绝循环，且不反复展开已检查的子列表。
    active = set() if active is None else active
    checked = set() if checked is None else checked
    if id(node) in active:
        raise Unverified(node, "steps/parallel 存在循环 alias")
    if id(node) in checked:
        return
    active.add(id(node))
    for item in node.value:
        fields = mapping(item, "step")
        check_policy(fields, "step")
        # 官方 parallel 语法在一个 step 下包含实际子 steps，不能漏扫。
        if "parallel" in fields:
            check_steps(fields["parallel"], depth + 1, active, checked)
    active.remove(id(node))
    checked.add(id(node))


def check_workflow(path):
    # compose + SafeLoader 保留标量原始类型/拼写、行号、重复键，不执行构造器。
    root = yaml.compose(path.read_text(encoding="utf-8"), Loader=yaml.SafeLoader)
    fields = mapping(root, "workflow")
    jobs = mapping(fields.get("jobs"), "jobs")
    if not jobs:
        raise Unverified(fields.get("jobs"), "jobs 不能为空")
    for node in jobs.values():
        job = mapping(node, "job")
        check_policy(job, "job")
        if "steps" in job:
            check_steps(job["steps"])
        elif "uses" not in job:
            raise Unverified(node, "job 没有 steps 或 reusable workflow uses")


try:
    # GitHub workflow 文件位于 .github/workflows 根目录；只处理实际 YAML 文件名。
    paths = sorted(p for p in Path(sys.argv[1]).iterdir() if p.suffix in (".yml", ".yaml"))
except OSError:
    print("无法读取 workflow 目录")
    sys.exit(1)
if not paths:
    print("没有可检查的 workflow")
    sys.exit(1)

failed = False
for path in paths:
    try:
        check_workflow(path)
    except Unverified as exc:
        print(f"{path}:{exc.line}: {exc}")
        failed = True
    except (OSError, UnicodeError, yaml.YAMLError, RecursionError):
        # 不回显 YAML 内容（可能含凭据/表达式），只报告文件无法验证。
        print(f"{path}: 无法读取或解析 workflow YAML")
        failed = True
sys.exit(1 if failed else 0)
PY
); then
    ok "全部 workflow 未使用 continue-on-error 隐藏失败"
else
    # 现有主 CI 检查保持阻塞。新增的跨工作流规则先报告，独立复核可显式严格执行。
    if [ "${1:-}" = "--strict-workflows" ]; then
        bad "workflow 失败门禁配置不合规或无法验证"
    else
        no "workflow 失败门禁配置不合规或无法验证（影子检查）"
    fi
    printf '%s\n' "$hidden" | head -10 | sed 's/^/       /'
fi

# 6. 旧版 Android（minSdk 19）兼容性守卫
BUILD_GRADLE=app/build.gradle
COMPAT_TEST=app/src/test/java/com/RobinNotBad/BiliClient/compat/LegacyApiGuardTest.java
if [ -f "$BUILD_GRADLE" ] && grep -qE '^[[:space:]]*minSdk[[:space:]]+19([[:space:]]|$)' "$BUILD_GRADLE"; then
    ok "minSdk 保持 19（Android 4.4），未被抬高"
else
    bad "minSdk 不再是 19：不得通过提高 minSdk 规避兼容问题"
fi
if [ -f "$BUILD_GRADLE" ]; then
    if grep -q 'coreLibraryDesugaring' "$BUILD_GRADLE"; then
        no "已启用 coreLibraryDesugaring：Java8 标准库 API 守卫假设需重新评估"
    else
        ok "未启用 coreLibraryDesugaring（Java8 标准库 API 由 LegacyApiGuardTest 守门）"
    fi
fi
if [ -f "$COMPAT_TEST" ]; then
    ok "API19 兼容性守卫测试存在（随 CI unit-test 执行）"
else
    bad "缺少 ${COMPAT_TEST}（API19 兼容性守卫未接入测试体系）"
fi
if [ -f "app/src/test/java/com/RobinNotBad/BiliClient/compat/LegacyApiGuardSelfTest.java" ]; then
    ok "兼容性守卫自带正向/反向自测"
else
    bad "缺少 LegacyApiGuardSelfTest（无法证明守卫本身有效）"
fi

echo
echo "== 汇总：FAIL $fail 项，WARN $warn 项 =="
if [ "$fail" -gt 0 ]; then
    echo "测试体系不变量检查未通过。" >&2
    exit 1
fi
echo "测试体系不变量检查通过。"
exit 0