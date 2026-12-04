#!/usr/bin/env bash
# 用途：把 site/ 组装成可直接发布的产物目录（CI 的 deploy-site 与 pages-deploy 共用）。
#
# 为什么不直接把 site/ 发布出去：
#   1) 部署记录器 deploy-manifest.json 必须只存在于产物里，绝不能进 site/ 源目录——
#      否则手工 `netlify deploy --dir=site` 会把旧值一起发布，闸门判据就失真；
#   2) GitHub Pages 没有 Functions，页面在 Pages 上读不到 /api/update.json 函数反代，
#      需要把当前 release 的 update.json 作为静态快照塞进 api/ 目录（Netlify 仍走函数）；
#   3) Pages 是项目子路径（https://<owner>.github.io/<repo>/），需要 .nojekyll 跳过
#      Jekyll 处理；备用站也不该和主站抢搜索收录，所以覆盖一份 Disallow 的 robots.txt。
#
# 用法：
#   TAG=v1.4.5 PENDING=4 scripts/site/assemble.sh netlify site-dist
#   TAG=v1.4.5 scripts/site/assemble.sh pages pages-dist --update-json /tmp/update.json
#
# 环境变量：
#   TAG      必填，本次部署对应的 release tag（写进 deploy-manifest.json）
#   PENDING  可选，距上次部署累积的 release 数（仅记录，便于排查节奏）
# 退出码：0 = 产物就绪；1 = 参数缺失/前置文件不全/产物断言失败。

set -Eeuo pipefail

die() { printf '::error::%s\n' "$*" >&2; exit 1; }
info() { printf '[INFO] %s\n' "$*"; }
ok() { printf '[ OK ] %s\n' "$*"; }

if [ $# -lt 2 ]; then
    cat >&2 <<'USAGE'
用法：scripts/site/assemble.sh <netlify|pages> <输出目录> [--update-json <文件>]
  netlify  产物用于 Netlify：版本数据走 /api/update.json 函数反代，不需要静态快照
  pages    产物用于 GitHub Pages：必须用 --update-json 提供当前 release 的 update.json
USAGE
    exit 1
fi

TARGET=$1
OUTDIR=$2
shift 2

UPDATE_JSON=""
while [ $# -gt 0 ]; do
    case "$1" in
        --update-json)
            [ $# -ge 2 ] || die "--update-json 缺少文件参数"
            UPDATE_JSON=$2
            shift 2
            ;;
        *)
            die "未知参数：$1"
            ;;
    esac
done

case "$TARGET" in
    netlify | pages) ;;
    *) die "目标类型只能是 netlify 或 pages（当前：$TARGET）" ;;
esac

[ -n "${TAG:-}" ] || die "TAG 为空：deploy-manifest.json 必须记录本次部署对应的 release"
# tag 会被写进 JSON 字符串，出现引号/反斜杠说明调用方传错了东西，直接拒绝而不是产出坏 JSON
case "$TAG" in
    *\"* | *\\*) die "TAG 含非法字符：$TAG" ;;
esac

ROOT=$(cd "$(dirname "$0")/../.." && pwd)
SITE_DIR="$ROOT/site"
[ -f "$SITE_DIR/index.html" ] || die "缺少 $SITE_DIR/index.html"

rm -rf "$OUTDIR"
mkdir -p "$OUTDIR"
# -R 复制目录内容（含 _redirects 这种下划线开头的文件）；不用 --exclude，源目录本来就干净
cp -R "$SITE_DIR/." "$OUTDIR/"
info "已复制 site/ → $OUTDIR"

DEPLOYED_AT=$(date -u +%Y-%m-%dT%H:%M:%SZ)
cat > "$OUTDIR/deploy-manifest.json" <<EOF
{
  "releaseTag": "${TAG}",
  "pending": ${PENDING:-0},
  "target": "${TARGET}",
  "deployedAt": "${DEPLOYED_AT}"
}
EOF
info "写入 deploy-manifest.json（releaseTag=${TAG} pending=${PENDING:-0}）"

if [ "$TARGET" = "pages" ]; then
    [ -n "$UPDATE_JSON" ] || die "pages 产物必须用 --update-json 提供当前 release 的 update.json"
    [ -f "$UPDATE_JSON" ] || die "update.json 不存在：$UPDATE_JSON"
    mkdir -p "$OUTDIR/api"
    cp "$UPDATE_JSON" "$OUTDIR/api/update.json"
    : > "$OUTDIR/.nojekyll"
    printf 'User-agent: *\nDisallow: /\n' > "$OUTDIR/robots.txt"
    info "Pages 附加：api/update.json（静态快照）+ .nojekyll + robots.txt(Disallow)"
fi

# 产物断言：缺一个都等于线上 404 / 版本号读不到，所以在这里硬失败
[ -f "$OUTDIR/index.html" ] || die "产物缺少 index.html"
[ -f "$OUTDIR/deploy-manifest.json" ] || die "产物缺少 deploy-manifest.json"
if [ "$TARGET" = "netlify" ]; then
    [ -f "$OUTDIR/_redirects" ] || die "产物缺少 _redirects（/api/update.json 反代会失效）"
    grep -q '/api/update.json' "$OUTDIR/_redirects" || die "_redirects 里没有 /api/update.json 规则"
    ok "Netlify 产物就绪（含 _redirects 反代规则）"
else
    [ -f "$OUTDIR/api/update.json" ] || die "产物缺少 api/update.json（Pages 上版本号会退回内置快照）"
    [ -f "$OUTDIR/.nojekyll" ] || die "产物缺少 .nojekyll"
    if command -v node >/dev/null 2>&1; then
        node -e 'JSON.parse(require("fs").readFileSync(process.argv[1], "utf8"))' "$OUTDIR/api/update.json" \
            || die "api/update.json 不是合法 JSON"
    else
        info "未找到 node，跳过 api/update.json 的 JSON 语法校验（CI runner 自带 node）"
    fi
    ok "Pages 产物就绪（含 api/update.json 静态快照）"
fi
