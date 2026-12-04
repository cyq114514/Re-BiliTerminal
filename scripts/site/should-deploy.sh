#!/usr/bin/env bash
# 用途：官网（Netlify）部署闸门 —— 判断本次发版是否到了该部署的时机。
#
# 为什么用「记录器」而不是「release 总数 % 4」：总数会被撤销/删除的 Release 改变
# （本项目 2026-11-21 撤销过 v1.4.0），取模会让整个节奏前移或后退一格。这里记录的是
# 「上次成功部署对应的 release tag」，语义直接对应需求：距上次部署累积满 4 个 release
# （含当前这个，也就是中间隔了 3 次没部署）才部署。
#
# 输入（环境变量）：
#   TAG            当前 release tag（必填）
#   LAST_TAG       上次部署对应的 tag；读不到线上记录时传空串
#   RELEASES_FILE  release tag 列表文件，**最新的在前**（gh release list 的产物，每行一个）
#   EVERY          间隔阈值，默认 4（含当前 release）
#   FORCE          true = 跳过判断强制部署（workflow_dispatch 用）
# 输出：
#   should=true|false、pending=N、reason=... 追加写入 $GITHUB_OUTPUT；
#   未设置该变量（本地调试）时打到 stdout。同时始终打印人类可读的判断过程。
# 退出码：0 = 判断完成（should 可能为 false）；1 = 输入缺失/非法。
#
# 保守原则：读不到线上记录、或记录里的 tag 已不在 release 列表（被撤销），一律部署——
# 宁可多花一次 Netlify 额度，也不让官网停在旧文案上。

set -Eeuo pipefail

die() { printf '::error::%s\n' "$*" >&2; exit 1; }
info() { printf '[INFO] %s\n' "$*"; }

TAG=${TAG:-}
LAST_TAG=${LAST_TAG:-}
RELEASES_FILE=${RELEASES_FILE:-}
EVERY=${EVERY:-4}
FORCE=${FORCE:-false}

[ -n "$TAG" ] || die "TAG 为空"
[[ "$EVERY" =~ ^[0-9]+$ ]] || die "EVERY 不是数字：$EVERY"
[ "$EVERY" -ge 1 ] || die "EVERY 必须 >= 1"

should=false
pending=0
reason=""

info "当前 tag：$TAG"
info "上次部署：${LAST_TAG:-<无记录>}"
info "阈值：$EVERY 个 release（含当前）；FORCE=$FORCE"

if [ "$FORCE" = "true" ]; then
    should=true
    reason="手动强制部署（忽略节奏）"
elif [ -z "$LAST_TAG" ]; then
    should=true
    reason="读不到线上部署记录（首次部署或站点不可达），建立基线"
elif [ "$LAST_TAG" = "$TAG" ]; then
    should=false
    reason="版本 $TAG 已部署过（同 tag 补发不重复部署）"
else
    [ -n "$RELEASES_FILE" ] || die "RELEASES_FILE 未设置"
    [ -f "$RELEASES_FILE" ] || die "RELEASES_FILE 不存在：$RELEASES_FILE"
    # -x 整行精确匹配：v1.4.4 不能匹配到 v1.4.4fix
    last_line=$(grep -n -x -m1 -- "$LAST_TAG" "$RELEASES_FILE" | cut -d: -f1 || true)
    if [ -z "$last_line" ]; then
        should=true
        reason="上次部署的 $LAST_TAG 已不在 release 列表（被撤销/删除），保守部署"
    else
        # 行号从 1 开始、最新在前：行号 -1 就是「比上次部署更新（含当前）的 release 数」
        pending=$((last_line - 1))
        if [ "$pending" -ge "$EVERY" ]; then
            should=true
            reason="距上次部署（$LAST_TAG）已累积 $pending 个 release，达到阈值 $EVERY"
        else
            should=false
            reason="距上次部署（$LAST_TAG）只有 $pending 个 release，未达到阈值 $EVERY"
        fi
    fi
fi

info "pending=$pending"
info "结论：should=$should（$reason）"

if [ -n "${GITHUB_OUTPUT:-}" ]; then
    {
        echo "should=$should"
        echo "pending=$pending"
        echo "reason=$reason"
    } >> "$GITHUB_OUTPUT"
else
    echo "should=$should"
    echo "pending=$pending"
    echo "reason=$reason"
fi
