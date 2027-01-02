#!/usr/bin/env python3
"""Offline machine-readable specification & strict 10-round evaluator for CI 2.1 acceptance (M6 R2).

Encodes the ordered acceptance stages, strict 10-round identical-APK stability verifier
(sharing M5 R3's trusted GitHub service URI, manifest byte-hash verification, real raw
receipts, and parsed pre-APK INFRA evidence rules — never trusting boolean self-attestation),
per-device/shape/scale/feature test-class bindings, 8 fault-injection gates, and Phase 0
baseline comparison contract.

Never executes network calls, Actions runs, signing, or publishing.
Strictly separates TARGET thresholds from MEASURED evidence (unmeasured items stay NOT_RUN).
"""
from datetime import datetime, timezone
import hashlib
import importlib.util
import json
from pathlib import Path
from types import MappingProxyType
import re

ROOT = Path(__file__).resolve().parents[2]


def _load_verdict_primitives():
    path = ROOT / "scripts/ci_verdict/shadow.py"
    spec = importlib.util.spec_from_file_location("rebili_ci_verdict_shadow", path)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


v = _load_verdict_primitives()

TIMESTAMP = re.compile(r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z\Z")
ENTRY_PATH = re.compile(r"[A-Za-z0-9_][A-Za-z0-9_.-]*(?:/[A-Za-z0-9_][A-Za-z0-9_.-]*)*\Z")
ABIS = frozenset({"x86", "x86_64", "armeabi-v7a", "arm64-v8a"})
PRE_APK_INFRA_ROLE = "pre_apk_infra_failure"
PRE_APK_INFRA_SCHEMA = "ci21-pre-apk-infra-evidence-v1"
PRE_APK_INFRA_PROOFS = {
    "kitkat-acore-pre-apk": v.PROOFS["kitkat-acore-pre-apk"],
    "pre-apk-emulator-infra": frozenset({
        "first-failure",
        "pre-apk-infra-receipt",
        "no-app-installed",
        "no-product-execution",
        "retained-first-attempt",
    }),
}
CANONICAL_REPOSITORY = "cyq114514/Re-BiliTerminal"
ROUND_STATUSES = frozenset({
    "PASS", "PRODUCT_FAIL", "INFRA_FAIL", "FIXTURE_FAIL",
    "TIMEOUT", "FLAKY", "NOT_RUN", "NOT_REQUIRED", "CANCELLED", "UNKNOWN",
})

PHASE0_BASELINE = {
    "baseline_commit": "88fffb55d81257e561c4df842e80d8e2be286285",
    "baseline_tree": "e9dec31ee6622b26626ded8b2441cd66cbc8243a",
    "standard_recent_50_runs": 50,
    "standard_recent_50_pass": 24,
    "standard_recent_50_fail": 26,
    "standard_wall_p50_seconds": 1891,
    "standard_wall_p90_seconds": 1944,
    "standard_job_sum_p50_seconds": 3162,
    "standard_job_sum_p90_seconds": 5435,
    "failed_job_time_ratio_pct": 21.42,
    "ui_round_api30_runs": 45,
    "ui_round_api30_fails": 17,
    "ui_round_api30_p50_seconds": 1750,
    "ui_round_api30_p90_seconds": 1800,
    "source_doc": "docs/audit/ci-2.1-baseline-20261231.md",
}

TARGETS = {
    "ordinary_pr_wall_minutes_range": [10, 15],
    "high_risk_pr_wall_minutes_range": [20, 30],
    "long_term_infra_failure_rate_pct_lt": 2.0,
    "required_evidence_completeness_pct": 100.0,
    "achieved": False,
}

EXECUTION_ORDER = (
    {
        "stage": "A",
        "id": "freeze-and-preflight",
        "title": "冻结候选提交、验证不可变构建产物与离线自检全绿",
        "blocking": True,
        "requires_credentials": False,
    },
    {
        "stage": "B",
        "id": "ten-round-identical-apk-stability",
        "title": "同一可验证构建产物十轮核心设备稳定性复测（零重编译、独立全新 AVD）",
        "blocking": True,
        "requires_credentials": False,
    },
    {
        "stage": "C",
        "id": "full-device-scale-feature-matrix",
        "title": "全设备×形态×缩放×功能无缩域回归矩阵（含整套 vs R4 分片等价对照）",
        "blocking": True,
        "requires_credentials": False,
    },
    {
        "stage": "D",
        "id": "fault-injection-and-scope-shadow",
        "title": "8 大类故障注入验收 + Scope Planner 零漏测影子对照",
        "blocking": True,
        "requires_credentials": False,
    },
    {
        "stage": "E",
        "id": "release-permission-audit-and-rc",
        "title": "真实签名与发布权限隔离审计 + 完整无删减 RC 验收 + Phase 0 量化对照",
        "blocking": True,
        "requires_credentials": True,
        "maintainer_approval_required": True,
    },
)

# Independent fixed device policies for 10-round stability gates.
# NEVER trust bundle-supplied required_evidence or device specs as self-defining policy.
TEN_ROUND_DEVICE_POLICIES = {
    "round-watch": {
        "profile": "wearos_small_round",
        "api": 30,
        "abi": "x86",
        "required_evidence": ("preflight", "junit", "postgate_report", "watch_later", "hiwear", "mp4"),
    },
    "square-watch": {
        "profile": "wearos_square",
        "api": 30,
        "abi": "x86",
        "required_evidence": ("preflight", "junit", "postgate_report", "watch_later", "hiwear"),
    },
    "small-phone": {
        "profile": "Nexus One",
        "api": 26,
        "abi": "x86",
        "required_evidence": ("preflight", "junit", "postgate_report"),
    },
    "standard-phone": {
        "profile": "pixel_2",
        "api": 29,
        "abi": "x86",
        "required_evidence": ("preflight", "junit", "postgate_report"),
    },
    "indexed-dash-api19": {
        "profile": "Nexus One",
        "api": 19,
        "abi": "x86",
        "required_evidence": ("preflight", "dash_au_receipt", "dash_core_receipt"),
    },
    "indexed-dash-api21": {
        "profile": "Nexus One",
        "api": 21,
        "abi": "x86",
        "required_evidence": ("preflight", "dash_au_receipt", "dash_core_receipt"),
    },
    "indexed-dash-api28": {
        "profile": "Nexus 5",
        "api": 28,
        "abi": "x86",
        "required_evidence": ("preflight", "dash_au_receipt", "dash_core_receipt"),
    },
    "legacy-api19": {
        "profile": "Nexus One",
        "api": 19,
        "abi": "x86",
        "required_evidence": ("preflight", "legacy_receipt", "hiwear", "notification"),
    },
    "legacy-api21": {
        "profile": "Nexus One",
        "api": 21,
        "abi": "x86",
        "required_evidence": ("preflight", "legacy_receipt", "hiwear", "notification"),
    },
    "legacy-api28": {
        "profile": "wearos_small_round",
        "api": 28,
        "abi": "x86",
        "required_evidence": ("preflight", "legacy_receipt", "hiwear", "notification"),
    },
}
TEN_ROUND_DEVICE_POLICIES = MappingProxyType({
    name: MappingProxyType(policy) for name, policy in TEN_ROUND_DEVICE_POLICIES.items()
})

# Concrete (api, shape, scale, feature) combinations that MUST each be satisfied by a
# single concrete lane (never merely by taking global unions across unrelated lanes).
REQUIRED_COMBINATIONS = (
    (30, "round", "1.0x", "mp4"),
    (30, "round", "1.8x", "hiwear"),
    (30, "round", "1.0x", "watch-later"),
    (30, "round", "1.0x", "favorites-and-subscriptions"),
    (30, "round", "1.0x", "image-and-video-picker"),
    (30, "round", "1.0x", "vinland-clannad-easter-eggs"),
    (30, "square", "1.8x", "hiwear"),
    (30, "square", "1.0x", "image-and-video-picker"),
    (26, "small-phone", "1.0x", "range-resume"),
    (26, "small-phone", "1.0x", "cache-network"),
    (26, "small-phone", "1.0x", "comments-and-replies"),
    (29, "standard-phone", "1.0x", "player-controls"),
    (19, "square", "1.0x", "dash"),
    (21, "square", "1.0x", "dash"),
    (28, "round", "1.0x", "dash"),
    (19, "square", "1.0x", "ijk"),
    (19, "square", "1.0x", "short-video"),
    (21, "round", "1.0x", "short-video"),
    (28, "round", "1.0x", "short-video"),
    (19, "square", "1.0x", "myspace"),
    (19, "square", "1.0x", "image-and-video-picker"),
    (28, "round", "1.0x", "image-and-video-picker"),
    (19, "square", "1.5x", "recommend-cards"),
    (30, "round", "1.8x", "recommend-cards"),
    (19, "square", "1.5x", "settings-upgrade"),
    (21, "standard-phone", "1.8x", "settings-upgrade"),
    (28, "round", "1.8x", "settings-upgrade"),
    (30, "square", "1.5x", "settings-upgrade"),
    (19, "square", "1.5x", "legacy-resources-and-pull-refresh"),
    (19, "square", "1.8x", "legacy-resources-and-pull-refresh"),
    (19, "square", "1.0x", "notifications"),
    (21, "round", "1.0x", "notifications"),
    (28, "round", "1.0x", "notifications"),
    (19, "square", "1.0x", "comments-and-replies"),
    (21, "round", "1.0x", "comments-and-replies"),
    (19, "square", "1.0x", "animeko-source-playback"),
    (28, "standard-phone", "1.0x", "animeko-source-playback"),
)

REQUIRED_APIS = frozenset({19, 21, 26, 28, 29, 30})
REQUIRED_SHAPES = frozenset({"round", "square", "small-phone", "standard-phone"})
REQUIRED_SCALES = frozenset({"1.0x", "1.5x", "1.8x"})
REQUIRED_FEATURES = frozenset({
    "dash",
    "mp4",
    "ijk",
    "player-controls",
    "range-resume",
    "cache-network",
    "hiwear",
    "short-video",
    "vinland-clannad-easter-eggs",
    "myspace",
    "image-and-video-picker",
    "recommend-cards",
    "settings-upgrade",
    "comments-and-replies",
    "notifications",
    "favorites-and-subscriptions",
    "watch-later",
    "legacy-resources-and-pull-refresh",
    "animeko-source-playback",
})

# Every entry binds actual device x shape x scale x feature to concrete repo workflows,
# scripts, and Java androidTest classes verified on disk.
REGRESSION_LANES = (
    {
        "id": "standard-round-api30",
        "workflow": ".github/workflows/ci.yml",
        "apis": [30],
        "shapes": ["round"],
        "scales": ["1.0x", "1.8x"],
        "features": [
            "mp4", "dash", "player-controls", "hiwear", "short-video",
            "vinland-clannad-easter-eggs", "image-and-video-picker",
            "favorites-and-subscriptions", "watch-later", "comments-and-replies",
        ],
        "scripts": [
            "scripts/ui/run-on-device.sh",
            "scripts/ui/verify-watch-later-standard.py",
            "scripts/ui/run-menu-glyph-fixture.sh",
            "scripts/ui/external-mp4-fixture/run.sh",
            "scripts/ui/offline-feed-log-capture.sh",
        ],
        "test_classes": [
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/UiSmokeTest.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/RoundLayoutDeviceTest.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/BuiltinImagePickerDeviceTest.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/FavoriteSubscriptionScrollContract.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/WatchLaterMenuContract.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/HiwearAnnouncementDeviceTest.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/HiwearAccountDeviceTest.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/HiwearProfileLoginDeviceTest.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/VersionCodenameDeviceTest.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/PlayerResumeDeviceTest.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/ShortVideoLoadDeviceTest.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/OfflineFeedPlaybackDeviceTest.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/service/DownloadDashMergeDeviceTest.java",
        ],
        "ten_round_core": True,
        "parallel_r4_sharded_shadow": True,
    },
    {
        "id": "standard-square-api30",
        "workflow": ".github/workflows/ci.yml",
        "apis": [30],
        "shapes": ["square"],
        "scales": ["1.0x", "1.8x"],
        "features": [
            "mp4", "player-controls", "hiwear", "vinland-clannad-easter-eggs",
            "image-and-video-picker", "favorites-and-subscriptions", "watch-later",
        ],
        "scripts": [
            "scripts/ui/run-on-device.sh",
            "scripts/ui/run-wallpaper-picker-fixture.sh",
            "scripts/ui/verify-watch-later-standard.py",
        ],
        "test_classes": [
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/UiSmokeTest.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/BuiltinImagePickerDeviceTest.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/WallpaperPickerRoundTripDeviceTest.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/HiwearAccountDeviceTest.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/VersionCodenameDeviceTest.java",
        ],
        "ten_round_core": True,
        "parallel_r4_sharded_shadow": False,
    },
    {
        "id": "standard-small-phone-api26",
        "workflow": ".github/workflows/ci.yml",
        "apis": [26],
        "shapes": ["small-phone"],
        "scales": ["1.0x"],
        "features": [
            "mp4", "player-controls", "short-video", "vinland-clannad-easter-eggs",
            "favorites-and-subscriptions", "comments-and-replies", "watch-later",
        ],
        "scripts": ["scripts/ui/run-on-device.sh"],
        "test_classes": [
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/UiSmokeTest.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/PlayerResumeDeviceTest.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/ReplyComposerTouchContract.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/ReplyPreferencesDeviceContract.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/ShortVideoLoadDeviceTest.java",
        ],
        "ten_round_core": True,
        "parallel_r4_sharded_shadow": False,
    },
    {
        "id": "standard-phone-api29",
        "workflow": ".github/workflows/ci.yml",
        "apis": [29],
        "shapes": ["standard-phone"],
        "scales": ["1.0x"],
        "features": [
            "mp4", "player-controls", "vinland-clannad-easter-eggs",
            "image-and-video-picker", "favorites-and-subscriptions",
        ],
        "scripts": [
            "scripts/ui/run-on-device.sh",
            "scripts/ui/run-wallpaper-picker-fixture.sh",
        ],
        "test_classes": [
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/UiSmokeTest.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/BuiltinImagePickerDeviceTest.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/WallpaperPickerRoundTripDeviceTest.java",
        ],
        "ten_round_core": True,
        "parallel_r4_sharded_shadow": False,
    },
    {
        "id": "cache-pilot-api26",
        "workflow": ".github/workflows/ci.yml",
        "apis": [26],
        "shapes": ["small-phone"],
        "scales": ["1.0x"],
        "features": ["range-resume", "cache-network", "dash", "mp4"],
        "scripts": [
            "scripts/ui/cache_pilot.py",
            "scripts/ui/run-long-cache-acceptance.sh",
            "scripts/ui/make-long-cache-fixture.sh",
        ],
        "test_classes": [
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/service/DownloadCacheAcceptanceDeviceTest.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/service/CacheRangeEvidence.java",
        ],
        "ten_round_core": False,
        "parallel_r4_sharded_shadow": False,
    },
    {
        "id": "indexed-dash-api19-21-28",
        "workflow": ".github/workflows/indexed-dash-compat.yml",
        "apis": [19, 21, 28],
        "shapes": ["square", "round", "standard-phone"],
        "scales": ["1.0x"],
        "features": ["dash", "ijk", "player-controls", "cache-network", "short-video"],
        "scripts": [
            "scripts/dash-core-qa/run-device.sh",
            "scripts/dash-core-qa/kitkat-os-retry.py",
            "scripts/dash-core-qa/kitkat-shards.py",
        ],
        "test_classes": [
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/service/LegacyIjkPlaybackTest.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/service/DashPlaybackTest.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/activity/music/MusicDeviceAcceptance.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/service/AudioCacheBudgetDeviceAcceptance.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/service/AudioCacheOwnershipDeviceAcceptance.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/PlayerMoreSortTouch.java",
        ],
        "ten_round_core": True,
        "parallel_r4_sharded_shadow": False,
    },
    {
        "id": "legacy-resources-api19-21-28",
        "workflow": ".github/workflows/legacy-resource-compat.yml",
        "apis": [19, 21, 28],
        "shapes": ["square", "round"],
        "scales": ["1.0x", "1.8x"],
        "features": [
            "hiwear", "vinland-clannad-easter-eggs", "legacy-resources-and-pull-refresh",
            "cache-network", "comments-and-replies", "notifications", "watch-later", "player-controls",
        ],
        "scripts": [
            "scripts/legacy-resources/device.sh",
            "scripts/legacy-resources/evidence.py",
            "scripts/legacy-resources/notification-evidence.py",
        ],
        "test_classes": [
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/KitkatWatchUiDeviceTest.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/LegacyResourcesAcceptance.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/LegacyCommentPagingAcceptance.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/NotificationAcceptance.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/NotificationSettingsDeviceContract.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/WatchLaterMenuContract.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/WatchLaterFilterDrag.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/CodenameAcceptance.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/LegacyImageCacheBudgetAcceptance.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/PlayerMoreSortTouch.java",
        ],
        "ten_round_core": True,
        "parallel_r4_sharded_shadow": False,
    },
    {
        "id": "short-video-legacy-api19-21-28",
        "workflow": ".github/workflows/short-video-legacy.yml",
        "apis": [19, 21, 28],
        "shapes": ["square", "round"],
        "scales": ["1.0x"],
        "features": ["short-video", "ijk", "mp4", "cache-network"],
        "scripts": [
            "scripts/short-video-ci/pair.py",
            "scripts/ui/prepare-offline-feed-fixtures.sh",
            "scripts/ui/check_offline_feed_log.py",
        ],
        "test_classes": [
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/KitkatWatchUiDeviceTest.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/ShortVideoLoadDeviceTest.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/OfflineFeedPlaybackDeviceTest.java",
        ],
        "ten_round_core": False,
        "parallel_r4_sharded_shadow": False,
    },
    {
        "id": "myspace-kitkat-api19",
        "workflow": ".github/workflows/myspace-kitkat.yml",
        "apis": [19],
        "shapes": ["square"],
        "scales": ["1.0x"],
        "features": ["myspace"],
        "scripts": ["scripts/ui/myspace-kitkat.sh"],
        "test_classes": [
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/MySpaceGridAcceptance.java",
        ],
        "ten_round_core": False,
        "parallel_r4_sharded_shadow": False,
    },
    {
        "id": "watch-video-picker-api19-21-28",
        "workflow": ".github/workflows/watch-video-picker.yml",
        "apis": [19, 21, 28],
        "shapes": ["square", "round"],
        "scales": ["1.0x"],
        "features": ["image-and-video-picker"],
        "scripts": ["scripts/ui/watch-video-picker.sh"],
        "test_classes": [
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/WatchVideoPickerRunner.java",
        ],
        "ten_round_core": False,
        "parallel_r4_sharded_shadow": False,
    },
    {
        "id": "recommend-cards-api19-30",
        "workflow": ".github/workflows/recommend-card-layout.yml",
        "apis": [19, 30],
        "shapes": ["square", "round"],
        "scales": ["1.0x", "1.5x", "1.8x"],
        "features": ["recommend-cards"],
        "scripts": [
            "scripts/ci_pair/apk_pair.py",
            "scripts/ui/recommend-cards.sh",
        ],
        "test_classes": [
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/RecommendCardsAcceptance.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/RecommendDetailStability.java",
        ],
        "ten_round_core": False,
        "parallel_r4_sharded_shadow": False,
    },
    {
        "id": "settings-upgrade-api19-21-28-30",
        "workflow": ".github/workflows/settings-acceptance.yml",
        "apis": [19, 21, 28, 30],
        "shapes": ["square", "round", "standard-phone"],
        "scales": ["1.0x", "1.5x", "1.8x"],
        "features": ["settings-upgrade"],
        "scripts": [
            "scripts/ci_pair/apk_pair.py",
            "scripts/ui/settings-acceptance.sh",
        ],
        "test_classes": [
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/SettingsAcceptance.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/SettingsUpgradeConsentFixture.java",
        ],
        "ten_round_core": False,
        "parallel_r4_sharded_shadow": False,
    },
    {
        "id": "kitkat-pull-refresh-api19",
        "workflow": ".github/workflows/kitkat-pull-refresh.yml",
        "apis": [19],
        "shapes": ["square"],
        "scales": ["1.0x", "1.5x", "1.8x"],
        "features": ["legacy-resources-and-pull-refresh"],
        "scripts": ["scripts/ci-isolate-emulator.sh"],
        "test_classes": [
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/KitkatPullRefreshAcceptance.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/KitkatWatchUiDeviceTest.java",
        ],
        "ten_round_core": False,
        "parallel_r4_sharded_shadow": False,
    },
    {
        "id": "animeko-playback-api19-21-28",
        "workflow": ".github/workflows/animeko-playback-acceptance.yml",
        "apis": [19, 21, 28],
        "shapes": ["square", "round", "standard-phone"],
        "scales": ["1.0x"],
        "features": ["animeko-source-playback", "ijk"],
        "scripts": [
            "scripts/animeko-qa/run-device.sh",
            "scripts/animeko-qa/window-guard.py",
        ],
        "test_classes": [
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/source/play/EpisodeFrameAcceptance.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/source/SourceCatalogRestoreDeviceTest.java",
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/service/LegacyIjkPlaybackTest.java",
        ],
        "ten_round_core": False,
        "parallel_r4_sharded_shadow": False,
    },
)

FAULT_INJECTIONS = (
    {
        "id": "FI-01-system-infra",
        "category": "system-infra",
        "scenario": "API19 pre-APK android.process.acore boot race before app install",
        "expected_class": "INFRA_FAIL",
        "retry_allowed": True,
        "must_retain_first_failure": True,
        "must_block_if_unrecovered": True,
    },
    {
        "id": "FI-02-product-assertion",
        "category": "product-assertion",
        "scenario": "Product UI/playback assertion failure (and attempted rerun to PASS -> FLAKY)",
        "expected_class": "PRODUCT_FAIL_OR_FLAKY",
        "retry_allowed": False,
        "must_retain_first_failure": True,
        "must_block_if_unrecovered": True,
    },
    {
        "id": "FI-03-fixture-failure",
        "category": "fixture-failure",
        "scenario": "Local HTTP/HTTPS/FFmpeg/IME fixture setup or isolation failure",
        "expected_class": "FIXTURE_FAIL",
        "retry_allowed": False,
        "must_retain_first_failure": True,
        "must_block_if_unrecovered": True,
    },
    {
        "id": "FI-04-missing-evidence",
        "category": "missing-evidence",
        "scenario": "Missing required raw evidence receipt (e.g. extra_original_receipt omitted by shards) or missing shard member",
        "expected_class": "UNKNOWN_OR_INCOMPLETE_EVIDENCE",
        "retry_allowed": False,
        "must_retain_first_failure": True,
        "must_block_if_unrecovered": True,
    },
    {
        "id": "FI-05-duplicate-or-forged-evidence",
        "category": "duplicate-or-forged-evidence",
        "scenario": "Spoofed external source_uri, role-only INFRA stub, wrong workflow_sha, run_attempt=99, observed_at>collected_at, arbitrary 64-hex digest, duplicate check/receipt",
        "expected_class": "BLOCKED_CONFLICT_OR_UNTRUSTED",
        "retry_allowed": False,
        "must_retain_first_failure": True,
        "must_block_if_unrecovered": True,
    },
    {
        "id": "FI-06-bounded-retry-violation",
        "category": "bounded-retry-violation",
        "scenario": "Retry reusing same AVD guest, exceeding 1-retry budget, switching APK pair, or omitting first-attempt raw receipt",
        "expected_class": "UNKNOWN_OR_BLOCKED",
        "retry_allowed": False,
        "must_retain_first_failure": True,
        "must_block_if_unrecovered": True,
    },
    {
        "id": "FI-07-wrong-build-artifact",
        "category": "wrong-build-artifact",
        "scenario": "Cross-variant APK mix-up (Standard/IJK/Unsigned Release/Signed Release), missing/duplicate ZIP member, expired artifact, ../ or symlink traversal",
        "expected_class": "FAIL_CLOSED_PROVENANCE",
        "retry_allowed": False,
        "must_retain_first_failure": True,
        "must_block_if_unrecovered": True,
    },
    {
        "id": "FI-08-privilege-and-stopgap-mutation",
        "category": "privilege-isolation",
        "scenario": "Release if || true, actions/cache/save@v4, bracket secrets['...'] in ordinary job, stale/unapproved release grant",
        "expected_class": "HOLD_OR_SEMANTIC_REJECT",
        "retry_allowed": False,
        "must_retain_first_failure": True,
        "must_block_if_unrecovered": True,
    },
)


def parse_utc(value):
    v.check(type(value) is str and TIMESTAMP.fullmatch(value), "invalid-timestamp")
    try:
        return datetime.strptime(value, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=timezone.utc)
    except ValueError:
        raise v.Invalid("invalid-timestamp") from None


def nonzero_h64(value):
    v.token(value, v.H64)
    v.check(value != "0" * 64, "zero-sha256")


def canonical_service_uri(repository, run_id, run_attempt, job_id, artifact_id, entry_path):
    return (
        f"https://api.github.com/repos/{repository}/actions/runs/{run_id}"
        f"/attempts/{run_attempt}/jobs/{job_id}/artifacts/{artifact_id}/{entry_path}"
    )


def _verify_evidence_map(digests, repo, run_id, run_attempt, job_id, manifest, contents,
                         used_evidence, artifact_producers, artifact_entries, pair):
    """Check immutable logical artifact ownership, not server-authenticated provenance."""
    v.index(digests)
    problems = []
    for role, ev_sha in digests.items():
        v.token(role)
        if type(ev_sha) is not str or not re.fullmatch(v.H64, ev_sha) or ev_sha == "0" * 64:
            problems.append(f"invalid-evidence-sha:{role}")
            continue
        entry = manifest.get(ev_sha)
        if entry is None:
            problems.append(f"unlisted-evidence-digest:{role}")
            continue
        try:
            v.exact(
                entry,
                "role repository run_id run_attempt job_id artifact_id "
                "artifact_entry_path content_type byte_size sha256 source_uri",
            )
            for key in ("run_id", "run_attempt", "job_id", "artifact_id", "byte_size"):
                v.integer(entry[key])
            v.check(
                type(entry["artifact_entry_path"]) is str
                and ENTRY_PATH.fullmatch(entry["artifact_entry_path"]) is not None
                and ".." not in entry["artifact_entry_path"].split("/"),
                "unsafe-entry-path",
            )
        except v.Invalid:
            problems.append(f"malformed-manifest-entry:{role}")
            continue
        if (
            entry["role"] != role
            or entry["repository"] != repo
            or entry["run_id"] != run_id
            or entry["run_attempt"] != run_attempt
            or entry["job_id"] != job_id
            or entry["sha256"] != ev_sha
        ):
            problems.append(f"evidence-manifest-binding-mismatch:{role}")
            continue
        expected_uri = canonical_service_uri(
            repo, run_id, run_attempt, job_id, entry["artifact_id"], entry["artifact_entry_path"]
        )
        if entry["source_uri"] != expected_uri:
            problems.append(f"untrusted-evidence-source-uri:{role}")
            continue
        payload = contents.get(ev_sha)
        if type(payload) is not str:
            problems.append(f"missing-evidence-payload:{role}")
            continue
        raw_bytes = payload.encode("utf-8")
        if len(raw_bytes) != entry["byte_size"] or hashlib.sha256(raw_bytes).hexdigest() != ev_sha:
            problems.append(f"forged-evidence-digest:{role}")
            continue
        # An artifact ID is service-global for this repository; a fabricated URI
        # cannot make the same immutable object belong to another job or role.
        aid = entry["artifact_id"]
        owner = (repo, run_id, run_attempt, job_id)
        member = (aid, entry["artifact_entry_path"])
        if aid == pair["pair_artifact_id"] or ev_sha in (
                pair["archive_sha256"], pair["app_sha256"], pair["test_sha256"]):
            problems.append(f"build-artifact-reused-as-evidence:{role}")
            continue
        if aid in artifact_producers and artifact_producers[aid] != owner:
            problems.append(f"cross-job-artifact-id-reuse:{role}")
            continue
        if member in artifact_entries or ev_sha in used_evidence:
            problems.append(f"duplicate-artifact-entry-or-evidence:{role}")
            continue
        artifact_producers[aid] = owner
        artifact_entries.add(member)
        used_evidence.add(ev_sha)
    return problems


def _parse_and_verify_pre_apk_infra(
    raw_text, infra_sha, cand_sha, repo, first_raw, manifest, contents, used_evidence,
    artifact_producers, artifact_entries, pair
):
    """Parse pre-APK INFRA_FAIL payload AND verify all 5 proof digests via the shared evidence verifier."""
    try:
        doc = json.loads(raw_text, object_pairs_hook=v.pairs, parse_constant=lambda _: v.invalid_number())
        v.exact(
            doc,
            "schema classification failure_kind candidate run_id run_attempt job_id "
            "guest_sha256 pre_apk_proofs app_installed product_executed terminal_reached observed_at",
        )
        v.check(doc["schema"] == PRE_APK_INFRA_SCHEMA, "wrong-infra-schema")
        v.check(doc["classification"] == "INFRA_FAIL", "wrong-infra-classification")
        kind = doc["failure_kind"]
        v.check(type(kind) is str and kind in PRE_APK_INFRA_PROOFS, "unknown-pre-apk-kind")
        v.candidate(doc["candidate"])
        v.check(v.sha(doc["candidate"]) == cand_sha, "infra-candidate-mismatch")
        dev = first_raw["device"]
        for key in ("run_id", "run_attempt", "job_id"):
            v.integer(doc[key])
        v.check(
            doc["run_id"] == dev["run_id"]
            and doc["run_attempt"] == dev["run_attempt"]
            and doc["job_id"] == dev["job_id"]
            and doc["guest_sha256"] == dev["guest_sha256"],
            "infra-device-mismatch",
        )
        nonzero_h64(doc["guest_sha256"])
        v.check(doc["app_installed"] is False, "app-already-installed")
        v.check(doc["product_executed"] is False, "product-already-executed")
        v.check(doc["terminal_reached"] is False, "terminal-already-reached")
        v.check(doc["observed_at"] == first_raw["observed_at"], "infra-timestamp-mismatch")
        proofs = doc["pre_apk_proofs"]
        v.check(type(proofs) is dict and set(proofs) == set(PRE_APK_INFRA_PROOFS[kind]), "missing-pre-apk-proof-keys")
        for digest in proofs.values():
            nonzero_h64(digest)
        v.check(len(set(proofs.values())) == len(proofs), "duplicate-pre-apk-proof-digest")
        v.check(infra_sha not in set(proofs.values()), "self-referential-pre-apk-proof-digest")
        # Bind every proof digest to real raw bytes + manifest + canonical logical URI via shared verifier.
        proof_map = {f"pre_apk_proof_{k}": digest for k, digest in proofs.items()}
        proof_problems = _verify_evidence_map(
            proof_map, repo, dev["run_id"], dev["run_attempt"], dev["job_id"],
            manifest, contents, used_evidence, artifact_producers, artifact_entries, pair,
        )
        v.check(not proof_problems, ",".join(proof_problems))
        return True, None
    except (ValueError, TypeError, KeyError, RecursionError) as exc:
        return False, str(exc) if isinstance(exc, v.Invalid) else "malformed-pre-apk-infra-evidence"


def evaluate_ten_round_stability(bundle, bundle_pin, now_utc, device_policies=None):
    """Strictly verify 10-round identical-APK stability against independent fixed device policy.

    Never accepts boolean `evidence_complete` self-attestation, and NEVER trusts the input
    bundle to shrink `required_evidence` or redefine `target_device` specs: both are checked
    against independent fixed `TEN_ROUND_DEVICE_POLICIES`; callers cannot replace it.
    Note: GitHub API URIs are verified only as offline logical locators, NOT as proof of
    live server fetch (`online_server_fetch="NOT_RUN"`, `shadow_only=True`).
    """
    try:
        v.check(device_policies is None, "caller-device-policy-override-forbidden")
        now_dt = parse_utc(now_utc)
        nonzero_h64(bundle_pin)
        v.check(v.sha(bundle) == bundle_pin, "untrusted-bundle-digest")
        v.exact(
            bundle,
            "version candidate target_device required_evidence build_pair "
            "collected_at rounds evidence_manifest receipts evidence_contents",
        )
        v.check(type(bundle["version"]) is int and bundle["version"] == 2, "unsupported-version")

        cand = bundle["candidate"]
        v.candidate(cand)
        cand_sha = v.sha(cand)
        repo = cand["repository"]
        v.check(repo == CANONICAL_REPOSITORY, "unexpected-repository")
        v.check(all(cand[k] != "0" * 40 for k in ("base", "head", "merge", "tree")),
                "zero-candidate-sha")

        collected_dt = parse_utc(bundle["collected_at"])
        v.check(collected_dt <= now_dt, "future-collected-bundle")

        target_dev = bundle["target_device"]
        v.exact(target_dev, "device_id profile api abi")
        v.token(target_dev["device_id"])
        # Profiles are fixed labels (e.g. "Nexus One"), not generic token IDs.
        v.check(type(target_dev["profile"]) is str, "invalid-target-profile")
        v.integer(target_dev["api"], 19)
        v.check(target_dev["abi"] in ABIS, "invalid-target-abi")

        # Enforce independent fixed device policy (refuse unknown device or reduced required_evidence).
        fixed_policy = TEN_ROUND_DEVICE_POLICIES.get(target_dev["device_id"])
        v.check(fixed_policy is not None, "unknown-ten-round-device-policy")
        v.check(
            (target_dev["profile"], target_dev["api"], target_dev["abi"])
            == (fixed_policy["profile"], fixed_policy["api"], fixed_policy["abi"]),
            "target-device-policy-mismatch",
        )
        declared_req = v.names(bundle["required_evidence"])
        fixed_req = set(fixed_policy["required_evidence"])
        v.check(declared_req == fixed_req, "reduced-or-mismatched-required-evidence-policy")
        req_evidence = fixed_req

        pair = bundle["build_pair"]
        v.exact(pair, "pair_artifact_id archive_sha256 app_sha256 test_sha256")
        v.check(type(pair["pair_artifact_id"]) is int and 1 <= pair["pair_artifact_id"] <= 2**53 - 1, "invalid-pair-artifact-id")
        for k in ("archive_sha256", "app_sha256", "test_sha256"):
            nonzero_h64(pair[k])
        v.check(len({pair["archive_sha256"], pair["app_sha256"], pair["test_sha256"]}) == 3, "duplicate-apk-pair-digests")
        pair_sha = v.sha(pair)

        rounds = bundle["rounds"]
        v.check(type(rounds) is list and len(rounds) <= v.RANGE, "invalid-rounds-list")
        manifest = bundle["evidence_manifest"]
        receipts = bundle["receipts"]
        contents = bundle["evidence_contents"]
        for obj in (manifest, receipts, contents):
            v.index(obj)
    except (ValueError, TypeError, KeyError, RecursionError) as exc:
        return {
            "status": "BLOCKED",
            "shadow_only": True,
            "online_server_fetch": "NOT_RUN",
            "uri_check_scope": "offline-logical-locator-only",
            "structure_matches": False,
            "ready_for_acceptance": False,
            "device_checks": "NOT_RUN",
            "gate_authority": False,
            "merge_authorized": False,
            "release_authorized": False,
            "observed_infra_rate_pct": None,
            "evidence_completeness_pct": None,
            "reasons": [str(exc) if isinstance(exc, v.Invalid) else "malformed-bundle"],
            "round_count": 0,
        }

    reasons = []
    if len(rounds) < 10:
        reasons.append("fewer-than-10-rounds")

    seen_round_nums = set()
    seen_runs = set()
    artifact_producers = {}
    artifact_entries = set()
    reported_first_failures = []
    uninterrupted_first_pass_rounds = 0
    seen_guests = set()
    seen_jobs = set()
    used_receipts = set()
    used_evidence = set()
    infra_first_failures = 0
    verified_evidence_rounds = 0

    for idx, r in enumerate(rounds, 1):
        reasons_before_round = len(reasons)
        try:
            # Deliberately forbids any boolean `evidence_complete` field!
            v.exact(
                r,
                "round build_pair device attempts first_attempt_status "
                "first_attempt_receipt_sha256 final_status observed_at expires_at "
                "evidence_digests receipt_sha256",
            )
            rnum = r["round"]
            v.check(type(rnum) is int and rnum >= 1, "invalid-round-number")
            if rnum in seen_round_nums:
                reasons.append("duplicate-round-number")
            seen_round_nums.add(rnum)

            rpair = r["build_pair"]
            v.exact(rpair, "pair_artifact_id archive_sha256 app_sha256 test_sha256")
            v.check(type(rpair["pair_artifact_id"]) is int and 1 <= rpair["pair_artifact_id"] <= 2**53 - 1, "invalid-round-pair-id")
            for k in ("archive_sha256", "app_sha256", "test_sha256"):
                nonzero_h64(rpair[k])
            if v.sha(rpair) != pair_sha:
                reasons.append("non-identical-apk-across-rounds")

            dev = r["device"]
            v.exact(dev, "device_id profile api abi run_id run_attempt job_id guest_sha256")
            v.token(dev["device_id"])
            v.check(type(dev["profile"]) is str, "invalid-device-profile")
            v.integer(dev["api"], 19)
            v.check(dev["abi"] in ABIS, "invalid-device-abi")
            v.integer(dev["run_id"])
            v.integer(dev["run_attempt"])
            v.integer(dev["job_id"])
            nonzero_h64(dev["guest_sha256"])

            if (dev["device_id"], dev["profile"], dev["api"], dev["abi"]) != (
                target_dev["device_id"], target_dev["profile"], target_dev["api"], target_dev["abi"]
            ):
                reasons.append(f"round-{rnum}-device-target-mismatch")

            if dev["run_id"] in seen_runs:
                reasons.append("reused-workflow-run-across-rounds")
            seen_runs.add(dev["run_id"])

            if dev["guest_sha256"] in seen_guests:
                reasons.append("reused-avd-guest-across-rounds")
            seen_guests.add(dev["guest_sha256"])

            if dev["job_id"] in seen_jobs:
                reasons.append("reused-job-id-across-rounds")
            seen_jobs.add(dev["job_id"])

            obs_dt = parse_utc(r["observed_at"])
            exp_dt = parse_utc(r["expires_at"])
            if not (obs_dt <= collected_dt <= now_dt < exp_dt):
                reasons.append(f"round-{rnum}-invalid-timestamp-chain")

            v.check(type(r["attempts"]) is int and r["attempts"] in (1, 2), "invalid-attempt-count")
            v.check(r["final_status"] in ROUND_STATUSES, "invalid-final-status")
            if dev["run_attempt"] > 2:
                reasons.append(f"round-{rnum}-unauthorized-run-attempt")
            if r["attempts"] == 1:
                v.check(r["first_attempt_status"] is None and r["first_attempt_receipt_sha256"] is None, "unexpected-first-attempt-fields")
                if dev["run_attempt"] != 1:
                    reasons.append(f"round-{rnum}-single-attempt-wrong-run-attempt")
            else:
                v.check(r["first_attempt_status"] in ROUND_STATUSES, "invalid-first-attempt-status")

            # Verify final raw receipt binding
            rsha = r["receipt_sha256"]
            nonzero_h64(rsha)
            if rsha in used_receipts:
                reasons.append(f"round-{rnum}-duplicate-receipt")
            used_receipts.add(rsha)
            raw = receipts.get(rsha)
            if raw is None or v.sha(raw) != rsha:
                reasons.append(f"round-{rnum}-missing-or-tampered-receipt")
                continue
            v.exact(raw, "candidate round build_pair device status evidence_digests observed_at expires_at")
            v.check(
                v.sha(raw["candidate"]) == cand_sha
                and type(raw["round"]) is int and raw["round"] == rnum
                and v.sha(raw["build_pair"]) == v.sha(rpair)
                and v.sha(raw["device"]) == v.sha(dev)
                and raw["status"] == r["final_status"]
                and v.sha(raw["evidence_digests"]) == v.sha(r["evidence_digests"])
                and raw["observed_at"] == r["observed_at"]
                and raw["expires_at"] == r["expires_at"],
                "round-receipt-mismatch",
            )

            # Verify all required raw evidence via trusted service URI + real byte SHA-256
            v.index(r["evidence_digests"])
            round_ev_ok = True
            if not req_evidence <= set(r["evidence_digests"]):
                reasons.append(f"round-{rnum}-missing-required-evidence")
                round_ev_ok = False
            ev_problems = _verify_evidence_map(
                r["evidence_digests"], repo, dev["run_id"], dev["run_attempt"], dev["job_id"],
                manifest, contents, used_evidence, artifact_producers, artifact_entries, pair,
            )
            if ev_problems:
                reasons.extend(f"round-{rnum}-{p}" for p in ev_problems)
                round_ev_ok = False
            if round_ev_ok:
                verified_evidence_rounds += 1

            # Strict retry & classification enforcement (aligned with M5 R3)
            if r["attempts"] == 2:
                first_st = r["first_attempt_status"]
                first_sha = r["first_attempt_receipt_sha256"]
                if first_st != "PASS":
                    reported_first_failures.append({"round": rnum, "status": first_st})
                if first_st == "PRODUCT_FAIL":
                    reasons.append(f"round-{rnum}-product-failure-retried-to-pass-flaky")
                elif first_st != "INFRA_FAIL":
                    reasons.append(f"round-{rnum}-unauthorized-retry-status:{first_st}")
                elif first_sha is None:
                    reasons.append(f"round-{rnum}-missing-first-attempt-raw-receipt")
                else:
                    nonzero_h64(first_sha)
                    if first_sha == rsha or first_sha in used_receipts:
                        reasons.append(f"round-{rnum}-duplicate-first-attempt-receipt")
                    used_receipts.add(first_sha)
                    first_raw = receipts.get(first_sha)
                    if first_raw is None or v.sha(first_raw) != first_sha:
                        reasons.append(f"round-{rnum}-missing-or-tampered-first-attempt-receipt")
                    else:
                        v.exact(first_raw, "candidate round build_pair device status evidence_digests observed_at expires_at")
                        fdev = first_raw["device"]
                        v.exact(fdev, "device_id profile api abi run_id run_attempt job_id guest_sha256")
                        for key in ("api", "run_id", "run_attempt", "job_id"):
                            v.integer(fdev[key])
                        v.token(fdev["device_id"])
                        v.check(type(fdev["profile"]) is str, "invalid-first-device-profile")
                        v.check(fdev["abi"] in ABIS, "invalid-first-device-abi")
                        if fdev["job_id"] != dev["job_id"]:
                            if fdev["job_id"] in seen_jobs:
                                reasons.append("reused-job-id-across-rounds")
                            seen_jobs.add(fdev["job_id"])
                        nonzero_h64(fdev["guest_sha256"])
                        if fdev["guest_sha256"] in seen_guests:
                            reasons.append("reused-avd-guest-across-rounds")
                        seen_guests.add(fdev["guest_sha256"])
                        fobs_dt = parse_utc(first_raw["observed_at"])
                        fexp_dt = parse_utc(first_raw["expires_at"])
                        lineage_ok = (
                            v.sha(first_raw["candidate"]) == cand_sha
                            and type(first_raw["round"]) is int and first_raw["round"] == rnum
                            and v.sha(first_raw["build_pair"]) == pair_sha
                            and (fdev["device_id"], fdev["profile"], fdev["api"], fdev["abi"]) == (
                                dev["device_id"], dev["profile"], dev["api"], dev["abi"]
                            )
                            and fdev["run_id"] == dev["run_id"]
                            and fdev["run_attempt"] == 1
                            and fdev["run_attempt"] <= dev["run_attempt"]
                            and ((dev["run_attempt"] == 1 and fdev["job_id"] == dev["job_id"])
                                 or (dev["run_attempt"] == 2 and fdev["job_id"] != dev["job_id"]))
                            and first_raw["status"] == "INFRA_FAIL"
                            and fobs_dt < obs_dt <= collected_dt <= now_dt < fexp_dt
                        )
                        if not lineage_ok:
                            reasons.append(f"round-{rnum}-first-attempt-lineage-invalid")
                        fev_problems = _verify_evidence_map(
                            first_raw["evidence_digests"], repo, fdev["run_id"], fdev["run_attempt"],
                            fdev["job_id"], manifest, contents, used_evidence,
                            artifact_producers, artifact_entries, pair,
                        )
                        if fev_problems or PRE_APK_INFRA_ROLE not in first_raw["evidence_digests"]:
                            reasons.append(f"round-{rnum}-missing-or-unverified-first-attempt-infra-evidence")
                        else:
                            infra_sha = first_raw["evidence_digests"][PRE_APK_INFRA_ROLE]
                            ok_infra, infra_err = _parse_and_verify_pre_apk_infra(
                                contents[infra_sha],
                                infra_sha,
                                cand_sha,
                                repo,
                                first_raw,
                                manifest,
                                contents,
                                used_evidence,
                                artifact_producers, artifact_entries, pair,
                            )
                            if ok_infra:
                                infra_first_failures += 1
                            else:
                                reasons.append(f"round-{rnum}-invalid-pre-apk-infra-payload:{infra_err}")

            if r["final_status"] != "PASS":
                reasons.append(f"round-{rnum}-non-pass-status:{r['final_status']}")
                if r["attempts"] == 1:
                    reported_first_failures.append({"round": rnum, "status": r["final_status"]})
            elif r["attempts"] == 1 and len(reasons) == reasons_before_round:
                uninterrupted_first_pass_rounds += 1
        except (ValueError, TypeError, KeyError, RecursionError) as exc:
            reasons.append(f"round-{idx}-schema-or-value-error:{exc}")

    if rounds and seen_round_nums != set(range(1, len(rounds) + 1)):
        reasons.append("noncontiguous-or-duplicate-round-numbers")
    if set(receipts) != used_receipts:
        reasons.append("extra-unreferenced-receipts")
    if set(manifest) != used_evidence or set(contents) != used_evidence:
        reasons.append("extra-unreferenced-evidence")

    total = len(rounds)
    infra_rate_pct = round(100.0 * infra_first_failures / total, 2) if total else 0.0
    evidence_rate_pct = round(100.0 * verified_evidence_rounds / total, 2) if total else 0.0
    matches = not reasons
    return {
        "status": "STRUCTURAL_MATCH" if matches else "BLOCKED",
        "shadow_only": True,
        "online_server_fetch": "NOT_RUN",
        "uri_check_scope": "offline-logical-locator-only",
        "structure_matches": matches,
        "ready_for_acceptance": False,
        "device_checks": "NOT_RUN",
        "gate_authority": False,
        "merge_authorized": False,
        "release_authorized": False,
        "reasons": sorted(set(reasons)),
        "round_count": total,
        "distinct_runs": len(seen_runs),
        "distinct_guests": len(seen_guests),
        "distinct_jobs": len(seen_jobs),
        "infra_first_failures": infra_first_failures,
        "offline_bundle_uninterrupted_first_pass_rounds": uninterrupted_first_pass_rounds,
        "reported_first_failures": reported_first_failures,
        "metrics_scope": "untrusted-offline-bundle-only",
        "offline_bundle_infra_rate_pct": infra_rate_pct,
        "offline_bundle_evidence_completeness_pct": evidence_rate_pct,
        "observed_infra_rate_pct": None,
        "evidence_completeness_pct": None,
        "long_term_target_pct_lt": TARGETS["long_term_infra_failure_rate_pct_lt"],
    }


def validate_matrix_completeness(lanes=REGRESSION_LANES, required_combinations=REQUIRED_COMBINATIONS):
    """Verify concrete (api, shape, scale, feature) combinations AND repo file bindings."""
    # Caller-supplied diagnostic variants must not remove a fixed lane or
    # combination from the documented coverage floor. A static file binding
    # is not execution or proof of a real device/test result.
    lanes = tuple(lanes)
    requested = set(tuple(combo) for combo in required_combinations)
    fixed = set(REQUIRED_COMBINATIONS)
    policy_missing = sorted(fixed - requested)
    required_combinations = sorted(fixed | requested)
    by_id = {}
    lane_policy_errors = []
    for lane in lanes:
        if lane["id"] in by_id:
            lane_policy_errors.append(lane["id"])
        by_id[lane["id"]] = lane
    for expected_lane in REGRESSION_LANES:
        actual = by_id.get(expected_lane["id"])
        if actual is None or v.sha(actual) != v.sha(expected_lane):
            lane_policy_errors.append(expected_lane["id"])
    covered_apis = set()
    covered_shapes = set()
    covered_scales = set()
    covered_features = set()
    missing_files = []
    for lane in lanes:
        covered_apis.update(lane["apis"])
        covered_shapes.update(lane["shapes"])
        covered_scales.update(lane["scales"])
        covered_features.update(lane["features"])
        for rel in [lane["workflow"], *lane["scripts"], *lane["test_classes"]]:
            if not (ROOT / rel).is_file():
                missing_files.append(rel)

    missing_combinations = []
    for combo in required_combinations:
        api, shape, scale, feature = combo
        matched = any(
            api in lane["apis"]
            and shape in lane["shapes"]
            and scale in lane["scales"]
            and feature in lane["features"]
            for lane in lanes
        )
        if not matched:
            missing_combinations.append(list(combo))

    missing = {
        "apis": sorted(REQUIRED_APIS - covered_apis),
        "shapes": sorted(REQUIRED_SHAPES - covered_shapes),
        "scales": sorted(REQUIRED_SCALES - covered_scales),
        "features": sorted(REQUIRED_FEATURES - covered_features),
        "combinations": missing_combinations,
        "repo_files": sorted(set(missing_files)),
        "required_combinations_floor": [list(combo) for combo in policy_missing],
        "lane_policy": sorted(set(lane_policy_errors)),
    }
    return {
        "complete": all(not val for val in missing.values()),
        "coverage_scope": "static-plan-only",
        "device_checks": "NOT_RUN",
        "ready_for_acceptance": False,
        "gate_authority": False,
        "merge_authorized": False,
        "release_authorized": False,
        "missing": missing,
        "stage_count": len(EXECUTION_ORDER),
        "lane_count": len(lanes),
        "required_combination_count": len(required_combinations),
        "fault_injection_count": len(FAULT_INJECTIONS),
        "targets_achieved": TARGETS["achieved"],
    }


if __name__ == "__main__":
    print(json.dumps(validate_matrix_completeness(), sort_keys=True, indent=2))
