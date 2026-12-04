# 官网 Netlify 部署教程

> 适用：`site/` 目录下的纯静态站点（5 个页面 + 静态资源，无构建步骤）。
> 免费额度：100GB 流量/月、300 分钟构建/月，对静态站够用；**Netlify 积分紧张，所以
> 2026-12-05 起主站改为「每 4 个 release 部署一次」（见第 6 节），并新增 GitHub Pages
> 备用站（见第 9 节）**。

---

## 0. 前置检查

部署前确认 `site/` 目录结构完整：

```
site/
├── index.html          首页
├── faq.html            常见问题
├── changelog.html      更新日志
├── privacy.html        隐私说明
├── _redirects          /api/update.json 反向代理（关键）
├── robots.txt
├── sitemap.xml
└── assets/
    ├── style.css
    ├── site.js
    └── icon.png
```

> `_redirects` 必须在**发布目录的根**，且文件名不能带扩展名。它负责把
> `/api/update.json` 代理到 GitHub Release 资产，页面版本号才能自动跟随发版。

---

## 1. 注册 / 登录

1. 打开 <https://app.netlify.com>
2. 点 **Sign up** → 选 **GitHub**（用 GitHub 账号授权登录，最省事）
3. 授权后进入控制台

---

## 2. 部署方式

### 方式 A：拖拽部署（最快，不用先推 Git）

1. 控制台 → **Sites** → 右侧 **Add new site** → **Deploy manually**
2. 页面出现虚线框（"Drag and drop your site output folder here"）
3. 把本地 `site` **文件夹**整个拖进去（注意：拖文件夹本身，不是里面的文件）
4. 等待 10~30 秒，出现 `Site deploy in progress` → `Published`
5. 点 **Open production deploy** 打开站点

> 缺点：以后改内容要重新拖一次，不会自动更新。

### 方式 B：连接 GitHub（推荐长期使用）

1. **前提**：仓库已推送到 GitHub（`cyq114514/Re-BiliTerminal`）
2. 控制台 → **Add new site** → **Import an existing project**
3. 选 **GitHub** → 授权 → 在列表里选 `Re-BiliTerminal`
4. 填写构建配置（**关键，别填错**）：

| 配置项 | 填什么 |
|---|---|
| Branch to deploy | `main` |
| Base directory | 留空 |
| **Build command** | **留空**（纯静态，不需要构建） |
| **Publish directory** | `site` |

5. 点 **Deploy site**
6. 首次上线需要手动发布一次：仓库里的 `netlify.toml` 会跳过所有自动构建（官网只由 tag
   发版流程部署），所以请在本地按第 6 节末尾的 `netlify deploy` 命令发布一次，
   或暂时删掉 `netlify.toml` 再让 Netlify 构建；成功后再按第 6 节完成常驻配置。

> 注意：**push 到 `main` 不会自动部署官网**。官网只在推 `v*` tag 发版时由 CI 部署，
> 首次接入需要按第 6 节配置 Netlify 停止自动构建 + GitHub Secrets。

---

## 3. 修改站点名（拿到固定网址）

默认网址形如 `https://random-name-123456.netlify.app`，建议改掉：

1. 站点页 → **Site configuration** → **Site details**
2. 点 **Change site name**
3. 输入 `re-biliterminal` → **Save**
4. 得到 **`https://re-biliterminal.netlify.app`**

> 站点名全局唯一，被别人占用就换一个（如 `rebili-terminal`、`re-biliterminal-cn`）。
> 确定后同步修改 `sitemap.xml` 与 `robots.txt` 里的域名。

---

## 4. 部署后验证清单

按顺序逐条确认：

| # | 检查 | 预期 |
|---|---|---|
| 1 | 打开首页 | 深色页面正常显示，标题「Re：哔哩终端」 |
| 2 | 下载区版本号 | 显示 `v1.2.1` 等**真实版本**（说明代理生效） |
| 3 | 直接访问 `/api/update.json` | 返回一段 JSON（含 `versionName` / `fileName` / `sha256`） |
| 4 | 点「下载 APK」 | 跳转 GitHub Releases 并开始下载 |
| 5 | 点「镜像 · ghfast.top」 | 通过镜像开始下载 |
| 6 | 依次打开 `faq.html` / `changelog.html` / `privacy.html` | 均正常，无 404 |
| 7 | 手机浏览器打开 | 排版不横向滚动（页面已做 `overflow-x: hidden`） |
| 8 | 点「复制」按钮 | 复制到 SHA-256 |

**第 3 条最关键**：它决定版本号是否自动跟随发版。

---

## 5. 绑定自定义域名（可选）

有域名之后再做：

1. 站点页 → **Domain management** → **Add a domain**
2. 输入域名（如 `re.example.com`）→ **Verify** → **Add domain**
3. 到域名服务商后台添加解析：

| 类型 | 主机记录 | 记录值 |
|---|---|---|
| CNAME | `re` | `<你的站点名>.netlify.app` |

4. 等 DNS 生效（几分钟到几小时）
5. Netlify 会自动签发 HTTPS 证书（Let's Encrypt）

> 参考站 `biliterminal.zsapp.asia` 就是这么做的：CNAME 到 `rebiterminal.netlify.app`。

---

## 6. 日常更新流程（官网只在发版时更新，且每 4 个 release 一次）

官网的发布时机是：**普通 commit / PR 不部署，只有推 `v*` tag 发版才可能部署；
而且距上次部署累积满 4 个 release 才会真的部署**（省 Netlify 额度）。

| 场景 | 会不会更新官网 |
|---|---|
| push commit 到 `main` / 合并 PR | 否（Netlify 跳过构建） |
| push tag `v*` 且 CI 发布成功，但距上次部署不足 4 个 release | 否（`deploy-site` 闸门跳过，Step Summary 写原因） |
| push tag `v*` 且距上次部署已累积 4 个 release | 是（CI 的 `deploy-site` job 用 Netlify CLI 部署） |
| Actions 手动勾选 `deploy_netlify` | 是（强制部署，忽略节奏） |
| 本地手动 `netlify deploy --prod` | 是（应急用，见本节末尾） |

发版时 CI 的顺序是：`release` job 构建签名 APK → 创建/更新 GitHub Release 与 `update.json`
→ `deploy-site` job（按节奏）部署 `site-dist/` + `netlify/functions/`
→ `pages-deploy` job 部署 GitHub Pages 备用站（每次发版都部署）。

### 部署记录器与强制部署

- 每次部署都会在产物里写一份 `deploy-manifest.json`（`releaseTag` / `pending` / `target` / `deployedAt`），
  线上可以直接打开 <https://re-biliterminal.netlify.app/deploy-manifest.json> 看上次部署对应哪个版本。
- 下次发版时闸门读它，算「比它更新的 release 数（含当前）」，`>= 4` 才部署。
  判断逻辑在 `scripts/site/should-deploy.sh`（纯文本输入，可本地跑）。
- 读不到 manifest、或记录里的 tag 已被撤销 → **照常部署**（保守，宁可多花一次额度）。
- 同一个 tag 补发不会重复部署；要同步文案就用手动入口。

### 应急：立刻同步官网文案（不等第 4 个 release）

仓库 → **Actions** → **CI** → **Run workflow** → 勾选 **`deploy_netlify`** → 运行。
它会取 `releases/latest` 的 tag 直接部署一次，产物同样带新的 `deploy-manifest.json`。

> 另一种旁路（不经 CI）：`netlify deploy --prod --dir=site --functions=netlify/functions`。
> 注意这条路**不会**更新 `deploy-manifest.json`，闸门下次会认为「上次部署记录仍是旧的」，
> 可能导致下一次发版提前部署一次（只多花额度，不会漏部署）。

> **版本信息只有一个地址：`/api/update.json`**（Functions 反代）。它在服务端实时回源
> GitHub 的 `releases/latest`，所以**即使官网文案很久没重新部署、或积分耗尽后再也部署不了，
> 页面显示的最新版本与下载链接依然是最新的**（这条特性不要破坏）。
>
> 该函数已加 CDN 边缘缓存 5 分钟（`netlify-cdn-cache-control`），发版后最长 5 分钟页面才切到新版。
>
> ⚠️ 不要把版本信息改成「发版时生成静态 `update.json`、页面优先读静态文件」：静态文件只在
> 部署成功时才更新，某次部署失败（积分耗尽 / secrets 失效 / CI 红灯）就会让页面停在旧版本、
> 把下载链到旧 APK。2026-11-28 曾这样改过，当天已回退。

### 一次性配置（新站点 / 换账号时做一次）

1. **停止自动构建**（防止 push 就更新线上）：
   站点 → **Project configuration** → **Developer settings** →
   **Continuous deployment** → **Build settings** → **Configure** →
   **Build status** 选 **Stopped builds**。
   > 停止构建只停「git push / build hook / 后台按钮」触发的构建；
   > CI 里用 CLI 的手动部署仍然可以正常发布，不受影响。
   > 仓库里的 `netlify.toml` 还写了 `ignore = "exit 0"` 兜底：即使有人把自动构建重新打开，
   > 普通 push 也只会得到一个 Skipped，不会更新线上。
2. **创建访问令牌**：
   Netlify 右上角头像 → **User settings** → **Applications** →
   **Personal access tokens** → **New access token**，名字填 `github-actions`，
   复制生成的值（只显示一次）。
3. **找到 Site ID**：
   站点 → **Project configuration** → **Site details**（或 **Site information**）→
   **Site ID**，复制形如 `xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx` 的值。
4. **加到 GitHub Secrets**：
   仓库 → **Settings** → **Secrets and variables** → **Actions** →
   **New repository secret**，新增两条：
   - `NETLIFY_AUTH_TOKEN` = 第 2 步的令牌
   - `NETLIFY_SITE_ID` = 第 3 步的 Site ID

配置完推一个 `v*` tag 验证：Actions 里 `官网部署（Netlify / 每 4 个 release）` job
（跳过时仍是绿色，但 Summary 会写「本次跳过」），Netlify 的 **Deploys** 列表出现一条
`release vX.Y.Z` 的生产部署；接着 `curl https://re-biliterminal.netlify.app/deploy-manifest.json`
应返回本次 tag。

---

## 7. 常见问题

| 现象 | 原因 | 解决 |
|---|---|---|
| push 了 commit，官网没变化 | 预期行为：官网只在 tag 发版时部署 | 等下次发版；急着改文案用第 6 节的手动入口 |
| tag 发版了，官网也没变化 | 预期行为：距上次部署不足 4 个 release | 看该 run 的 Step Summary（会写原因）；要立刻更新就勾 `deploy_netlify` |
| Actions 的 `官网部署（Netlify / 每 4 个 release）` 报缺少 NETLIFY_AUTH_TOKEN | 还没配 GitHub Secrets | 按第 6 节「一次性配置」补齐两条 secret |
| `/api/update.json` 返回 404 | `_redirects` 没进发布目录，或发布目录填错 | 确认 Publish directory = `site`；确认 `site/_redirects` 存在且无扩展名 |
| `/deploy-manifest.json` 返回 404 | 站点还是「每 4 个 release」改造前的旧部署 | 下一次部署会自动写入；急的话勾 `deploy_netlify` 部署一次 |
| 页面没有样式（纯文字） | 上传的是外层目录，`assets/` 路径对不上 | 重新拖 `site` 文件夹本身 |
| 打开是 404 页 | Publish directory 填成了 `site/index.html` | 改成 `site` |
| 版本号一直是旧值 | 浏览器缓存，或代理未生效 | 强制刷新；检查第 3 条 |
| 国内打开很慢/打不开 | Netlify 节点在境外 | 属正常现象，可改用 GitHub Pages 备用站（见第 9 节） |
| 部署失败提示 build command | 构建命令没留空 | 清空 Build command 后重新部署 |
| 部署报 `403 Account credit usage exceeded - new deploys are blocked until credits are added` | Netlify 账户额度耗尽（2026-12-05 实测），与流水线无关 | 充值恢复；期间官网靠 GitHub Pages 备用站（第 9 节），主站可能整站 503 |

---

## 8. 回滚

站点页 → **Deploys** → 找到上一次成功的部署 → **Publish deploy**。
秒级生效，不需要重新构建。

> 回滚只影响静态文案；`deploy-manifest.json` 也会跟着回滚，闸门会按回滚后的 tag 重新计算节奏
> （可能让下一次发版提前部署一次，只多花额度，不会漏部署）。

---

## 9. GitHub Pages 备用站

Netlify 额度不够、或境外线路打不开时的备用官网：<https://cyq114514.github.io/Re-BiliTerminal/>。

| 项 | 说明 |
|---|---|
| 部署频率 | **每次 tag 发版都部署**（Pages 不消耗 Netlify 额度，所以不做闸门） |
| 触发条件 | `pages-deploy` job：`release` 成功 + tag `v*` |
| 产物 | `site/` + `api/update.json`（当前 Release 的静态快照）+ `.nojekyll` + `robots.txt`(Disallow) |
| 版本数据 | Pages 没有 Functions，页面读到的就是部署时的快照；主站仍是实时回源 |
| 搜索收录 | 产物里 `robots.txt` 覆盖为 `Disallow: /`，避免和主站重复收录 |

### 一次性配置（只需做一次）

仓库 → **Settings** → **Pages** → **Build and deployment** → **Source** 选
**GitHub Actions**（不要选 Deploy from a branch）。

> 没配置时 `pages-deploy` job 会在 `configure-pages` 步骤报
> `Get Pages site failed`，整条 run 变红——但它**不影响** APK / Release 发布。
> 这是刻意不做 `continue-on-error` 的：配置缺失要能看见。

### 手动部署（不等发版）

仓库 → **Actions** → **CI** → **Run workflow** → 勾选 **`deploy_pages`** → 运行。
它取 `releases/latest` 的 tag，用该 Release 的 `update.json` 作快照部署一次。

### 与主站的关系

- App 端的更新检查与崩溃上报仍然打 Netlify 域名（`UpdateManager.OFFICIAL_UPDATE_JSON_URL`、
  `CrashUploader.PROXY_ENDPOINT`），备用站只解决「网页打不开」这一层。
- 改 `site/` 内容时两边同时生效（同一份源目录），不需要分别维护。
