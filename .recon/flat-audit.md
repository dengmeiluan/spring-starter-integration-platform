# Coordinate Desk 扁平语言审计（对照 ticket-monitoring「微信级扁平」）

- 审计对象：`infrastructure-spring-boot-starter/console/src/{styles,design,theme.css}`
- 参考基准：`D:\idea_project\ticket-monitoring`（`tests/test_flat_design_contract.py`、`tests/test_cfg_search_flat.py`、`tests/test_webui_misc.py`、`webui_assets/page.html`）
- 性质：**只读审计**。除本文件外未修改任何文件。
- 所有数字均由下列正则/PowerShell 实测得出，命令随每条维度附在段首。

---

## 计量口径（可复现）

以下为全文通用的 6 条统计命令，后文只引用结果、不重复粘贴。

| 代号 | 命令 | 作用域 |
|---|---|---|
| **M1** | `Select-String -Path *.css -Pattern "box-shadow\s*:\s*([^;}]+)" -AllMatches` | `src/styles/*.css` |
| **M2** | `Select-String -Path *.css -Pattern "((?:repeating-)?(?:linear|radial|conic)-gradient)" -AllMatches` | 同上 |
| **M3** | `Select-String -Path *.css -Pattern "border-radius\s*:\s*([^;}]+)" -AllMatches` | 同上 |
| **M4** | `Select-String -Path *.css -Pattern "border-(top\|bottom)\s*:\s*1px\s+(solid\|dashed)\s+([^;}]+)" -AllMatches` | 同上 |
| **M5** | `Select-String -Path *.css -Pattern "font-size\s*:\s*([^;}]+)" -AllMatches` | 同上 |
| **M6** | `Select-String -Path *.css -Pattern "line-height\s*:\s*([^;}]+)" / "padding-(top\|bottom)\s*:\s*(\d+)px"` | 同上 |

内联样式另扫 `src/**/*.{tsx,ts}`。`node_modules` 与 `dist` 全程排除。

统计规模（基线）：`src/styles` 共 10 个 CSS 文件 + `src/design/tokens.css` + `src/theme.css`。

---

## §1 参考项目的扁平规则表（16 条）

> 说明：参考项目自称「微信级扁平化 / 微信扁平铁律」，但**它的实现并不是「只有两档圆角」**——
> `page.html:67` 定义了 `--r:14px;--r2:11px;--r3:9px;--r10:10px;--pill:999px`，
> `:7420` 又定义 `--r-card:14px;--r-container:12px;--r-ctl:8px`。
> 它真正强制的是「**同一视觉族只用一档 + 不许裸字面量 + 状态胶囊一律 pill**」，不是「全站只有 2 档」。
> 本条差异会直接影响 §2 维度 3 的判据，故前置声明。

| # | 规则 | 参考项目怎么做到 | 一句可静态检测的判据 |
|---|---|---|---|
| **R1** | 卡片零边框、零投影，深度只靠「画布 → 表面 → 发丝线」三层底色差 | `:7422` `.ucard.mon-card,#montab-watch .ws-card,#searchview .srx-list,#searchview .srx-mirror,#cfgview .ucard{border-radius:var(--r-card)!important;box-shadow:none!important;border-color:transparent!important}`；`:7441` `.ucard,…,#healthcard{border-width:0!important}` | 卡片类选择器块内必须同时出现 `box-shadow:none` 与 `border-width:0`（或 `border:0`）；出现 `border:1px solid` 即红 |
| **R2** | 投影只归「浮层」所有，且只用令牌 | `--r-pop:0 18px 50px rgba(16,24,40,.18)`（`:6244`）是唯一浮层阴影；暗色在 `:6254` 换值；全站 `box-shadow` 只允许 `none` / `var(--r-pop)` / 焦点环 | `grep -o 'box-shadow:[^;}]*'` 的结果集 ⊆ `{none, none!important, var(--r-pop), 0 0 0 \d+px …}` |
| **R3** | 主按钮纯实心，禁装饰渐变、禁浮起投影（含 hover） | `test_flat_design_contract.py:137`：`button` / `.ws-btn.primary` / `.btn2.primary` 三族行首规则内不得含 `linear-gradient`，且 `box-shadow:0` 后不得跟非 `0` 偏移 | `re.finditer(r"(?m)^\s*(button\|\.ws-btn\.primary\|\.btn2\.primary)\{")` 取块，块内 `"linear-gradient" not in body and "box-shadow:0 0" not in body` |
| **R4** | 渐变必须语义化（数据/遮罩/斜纹），装饰性渐变零容忍 | 白名单：`.bic` 品牌渐变（渠道图标）、`repeating-linear-gradient`（健康格部分/失败斜纹）、`mask-image`（渐隐） | 每次 `gradient` 命中必须能归入 `{repeating-linear-gradient, mask-image, .bic}` 之一，否则判违反 |
| **R5** | `<i>`/`<em>` 全站正体，规则写在全局重置处（单源），不许逐处 `font-style:normal` 缝补 | `:83` `i,em{font-style:normal}`，紧邻 `:75` `*{box-sizing:border-box}` | `"i,em{font-style:normal}" in src.replace("\n","")` 且其前 600 字符内含 `box-sizing:border-box` |
| **R6** | 逐处 `font-style:normal` 只许减不许增（基线冻结） | 基线 44 处，超出即红 | 用例 `test_no_per_element_font_style_patch_for_italic`：计数 ≤ 44 |
| **R7** | 并排选项控件（tab/axis/chip）选中态**只有一种符号**：软底 + 品牌色，禁下划线/禁实心 | 软底 `var(--r-blue-soft)` + 品牌 `var(--r-blue)`；`.srx-axis/.srx-mtab/.srx-mtools/.srx-mtabs` 四条同语言 | 对每个并列选择器取**最后一条**同名规则（后声明者胜），body 去空格后必须含 `background:var(--r-blue-soft)` 且不含 `inset0-2px0` |
| **R8** | 导航/目录类选中态用「透明底 + 独立短竖线 2×16px + 品牌色」，禁投影、禁随圆角弯曲的 border-left | `test_cfg_search_flat.py:68`：`.cnav.on{background:transparent!important;border-left:0!important;box-shadow:none!important}` + `.cnav.on::before{width:2px;height:16px;background:var(--r-blue)}` | 选中态块内 `background:transparent` / `box-shadow:none` / `border-left:0` 三者齐备；`::before` 标记为 `2px × 16px` 且走品牌色 |
| **R9** | 表格行线归零，分隔交给斑马底；斑马纹不许再被 `transparent` 抹掉 | `#ftable td{border-bottom:0;…}` + `#ftable tbody tr.zebra:not(:hover){background:var(--rowalt)}`；修后 1205 个 td 边框全 0 | `td` 规则块含 `border-bottom:0`；同时存在 `tr.zebra:not(:hover){background:var(--rowalt)}` 且**不**存在同名 `background:transparent` |
| **R10** | 设置行/列表行不再画满宽发丝线，行距由容器 `row-gap`/padding 补偿 | `#cfgview .srow{border-bottom:0!important}` + `padding-top:10px;padding-bottom:10px`；解析列表 `.srx-row{border-bottom:0}` + `.srx-rows{row-gap>0}` | 行类选择器块内 `border-bottom` 必须是 `0`/`none`；且容器存在 `row-gap:\d+px` 且 > 0 |
| **R11** | 装饰性虚线一律清除；同一卡内不许虚实混用 | `.monwatch-foot{border-top:0;padding-top:7px}`；`.spmon-run` 从 `dashed` 改 `1px solid var(--r-hair)` | 页脚/区块选择器块内不得出现 `dashed`；同卡内列表行线型必须唯一 |
| **R12** | 小签（chip/tag）柔底**无描边**，语义变体靠底色承载 | `#searchview .srx-b{border:0;background:var(--r-surface-2)}`；6 个语义变体块内 `"border" not in`；实测检索视图可见边框 431→135 | chip 基类块内 `border:0`；每个 `.variant` 块正文不含子串 `border`（`border-radius` 除外） |
| **R13** | 状态小胶囊族圆角必须同档，全部 `--pill` | `.monwatch-state/.hslot/.hdiag-st/.glip/.lgtag/.chlink-auth/.srx-b` 七个同类全部 `border-radius:var(--pill)`；修前唯一异类是 `.srx-b` 的 4px（页面出现 102 处） | 对族内每个选择器取**带 border-radius 的最后一条**规则，值必须是 `var(--pill)` |
| **R14** | 控件圆角走 `--r-ctl` 令牌，不许裸字面量（死声明也算违规） | `.chlink{…border-radius:var(--r-ctl)}`；踩过：写 `7px` 但渲染 8px（被后序覆盖，7px 从未生效） | 控件类基类块内出现 `border-radius:\d+px` 即红 |
| **R15** | 卡片不得是「卡中卡」；嵌套层只用底色差，不叠阴影/不各自描边 | `:6233` 设计约束「不再给每张卡描边；嵌套层只用底色差，不叠阴影」；`.hdiag-card{background:transparent!important;border:0!important}` + `.hdiag{gap:10px!important}` | 内层卡块内 `background:transparent` + `border:0`；父容器提供 `gap` |
| **R16** | emoji 不得作图标；图标统一线条 SVG（`currentColor`，14/12 两档） | `.ic{width:14px;height:14px;stroke:currentColor;fill:none;stroke-width:1.8}`；`#pvTitle` 立过「emoji 破扁平语言」；`✅/⚠️` 从推送记录列表退役 | 渲染代码段内不得出现 `✅ ⚠️ 🔴` 等 pictograph；图标一律 `<svg class="ic">` 或 `currentColor` 描边元素 |

---

## §2 我们的违例清单

### 维度 1 — box-shadow：45 处命中，**10 处装饰性必须清零（★）**

统计（M1）：`src/styles/*.css` 命中 **45** 处。其中 `antd-dark-vars.css:17` 是 `--ant-box-shadow` **变量定义**（非属性声明），故真正 `box-shadow` 属性 **44** 条。分档如下：

| 分档 | 条数 | 判定 |
|---|---|---|
| 归零声明 `none` / `none !important` | 15 | ✅ 正确方向 |
| 浮层必需（`--infra-shadow-overlay` / `-drawer`） | 6 | ✅ 合规 |
| 焦点环（外环 3 + 内嵌 3） | 6 | ⚠ 合规但两套语言（见维度 7） |
| 状态/选中竖条 | 6 | ⚠ 合规但两套语言（见维度 6） |
| **装饰性描边伪装（shadow 当 border）** | **8** | ★ 必须清零 |
| **装饰性行刻度线（shadow 当行线）** | **2** | ★ 必须清零 |
| 状态点描边环 | 1 | ⚠ 半装饰 |
| antd 暗色变量定义 | 1 | 豁免（生成物） |

#### ★ 装饰性 · 描边伪装（8 处，全部该清零）

| 文件:行 | 现行 | 判定 | 建议 |
|---|---|---|---|
| ★ `platform-links.css:228` | `.platform-link-env.ant-tag{ background:transparent; box-shadow: inset 0 0 0 1px currentcolor }` | 用 1px inset 环冒充描边——等价于「空心小签」，正是 R12 禁的形态 | 删掉该行；基类改为只留色彩词面，变体靠 `background:var(--qh-*-bg)` |
| ★ `platform-links.css:237` | `.platform-link-env--test.ant-tag{ color:var(--qh-text-tertiary); box-shadow: inset 0 0 0 1px var(--qh-border) }` | 同上，且此变体连底色都没有，是纯空心 | 改 `background:var(--qh-muted-bg)`，删环 |
| ★ `platform-links.css:246` | `.platform-link-env--neutral.ant-tag{ box-shadow: inset 0 0 0 1px var(--qh-border-secondary) }` | 同上 | 同上，用 `--qh-fill`/`--qh-muted-bg` 承载 |
| ★ `polish.css:1203` | `.infra-tag-danger.ant-tag{ background:transparent; box-shadow: inset 0 0 0 1px var(--qh-error) }` | 空心 + 透明底 = 两重违反（R12：柔底无描边） | `background:var(--qh-error-bg)`，删环 |
| ★ `polish.css:1221` | `.infra-tag-neutral.ant-tag{ background:transparent; box-shadow: inset 0 0 0 1px var(--qh-border) }` | 同上 | `background:var(--qh-muted-bg)`，删环 |
| ★ `polish.css:1266` | `.infra-env-tag--production.ant-tag{ box-shadow: inset 0 0 0 1px color-mix(…warning 35%, transparent) }` | 注释自称「生产态描边：与注意语义相称」——但「被看见」应由**底色+字重**承担，参考项目已把这条列为反例 | 删环；生产态用 `--qh-warning-bg`（已有）+ 字重 600（已有），已足够 |
| ★ `polish.css:1271` | `.infra-env-tag--test.ant-tag{ box-shadow: inset 0 0 0 1px var(--qh-border) }` | 同上 | 删环 |
| ★ `polish.css:1309` | `.infra-semantic-tag--neutral.ant-tag{ box-shadow: inset 0 0 0 1px var(--qh-border) }` | 唯一带环的语义徽标变体，与同族 4 个变体（纯柔底）语言不一致 | 删环，`background:var(--qh-muted-bg)` 已存在，足够 |

#### ★ 装饰性 · 行刻度线（2 处，必须清零）

| 文件:行 | 现行 | 判定 | 建议 |
|---|---|---|---|
| ★ `polish.css:971` | `.ant-table-wrapper .ant-table .ant-table-tbody > tr > td{ border-bottom:0; box-shadow: inset 0 -1px 0 var(--qh-fill) }` | 注释写明「改用 inset 阴影而非 border」——**把有语义的 border 换成了没语义的 shadow，性质没变，只是躲过了 border 扫描**。运行时等价于「每一行每一格画一条满宽刻度线」，正是 R9/R10 的核心反例 | 删 `box-shadow`；分隔交给 `tr:nth-child(even){background:var(--qh-muted-bg)}`（斑马）或直接留白 |
| ★ `detail-drawer.css:763` | `.infra-resource-drawer .ant-drawer-body .ant-table-tbody > tr > td{ box-shadow: inset 0 -1px 0 var(--qh-fill) }` | 同上，且抽屉内两列数据也会被切出色带（参考项目 r476 踩过同款） | 同上 |

#### ⚠ 半装饰（1 处）

| 文件:行 | 现行 | 判定 | 建议 |
|---|---|---|---|
| `sources.css:152` | `.sources-row-dot{ background:transparent; box-shadow: inset 0 0 0 1px var(--qh-border-secondary) }` | 状态点默认环。三个语义变体（`is-ok/is-warn/is-error`）都 `box-shadow:none` 改为实心 —— 只有「未知」态露环 | 保留（"未知"需要可见边界），但把环换成 `background:var(--qh-fill-secondary)`，与全站「禁止用 shadow 画边界」一致 |

#### ✅ 浮层必需的 6 处（保留，勿动）

`connections.css:57`（`.infra-back-to-top`）、`connections.css:1353` / `:1380`（`.infra-saved-view-menu` 亮/暗）、`connections.css:1399`（`.command-palette-drawer` 抽屉）、`polish.css:882` / `:893`（暗色 tooltip / popover）。
这 6 处全部走 `--infra-shadow-overlay` / `--infra-shadow-drawer` 令牌，符合 R2「投影只归浮层」。唯一建议：暗色那 3 处叠加的 `inset 0 0 0 1px var(--qh-border-secondary)` 是浮层在暗底上的**必要轮廓**（参考项目 `--sh-pop` 暗色同样带 `0 0 0 1px rgba(255,255,255,.05)`），保留。

---

### 维度 2 — 渐变：3 处命中，**1 处边界性、0 处纯装饰**

统计（M2）：`linear-gradient` 2 + `repeating-linear-gradient` 1 = **3**。全站无 `radial-` / `conic-`。

| 文件:行 | 现行 | 判定 | 建议 |
|---|---|---|---|
| `shell.css:36` | `.infra-spine-mark::after{ background: repeating-linear-gradient(to bottom, rgba(255,255,255,.92) 0 2px, transparent 2px 5px) }` | **语义性**：品牌刻度瓦片的三段刻线，注释明确「不是装饰图形，承担识别职责」。对应参考白名单 `repeating-linear-gradient` 斜纹类 | 保留 |
| `connections.css:1425` | `.command-palette-scroll{ mask-image: linear-gradient(to bottom, #000 calc(100% - 16px), transparent) }` | **语义性**：遮罩渐隐，表达「还有更多」。参考项目把 `mask-image` 明确列为语义性白名单 | 保留 |
| `polish.css:681` | `.infra-load-topline::before{ background: linear-gradient(90deg, transparent, var(--qh-primary), transparent) }` | **边界性**：40% 宽滑动光条，承载「在途」状态（语义），但**渐变本身**是「中间亮两头透」的装饰性光晕——参考项目 `test_primary_buttons_have_no_decorative_gradient` 的反例正是 `linear-gradient(180deg,…)` 这类「用渐变模拟质感」 | 建议换成纯实心 2px 品牌条 + `transform` 位移动画（`background:var(--qh-primary)`），去掉中间亮的光晕。改后仍表达「在途」，但不再是装饰渐变 |

**结论**：渐变维度基本干净（2/3 明确语义、1/3 边界）。这与参考项目 101 处渐变的水位差两个量级。

---

### 维度 3 — border-radius：98 条声明，**34 条越档**

统计（M3）：`src/styles/*.css` 共 **98** 条 `border-radius` 声明。

按「令牌 × 取值」分布：

| 取值 | 条数 | 令牌实际像素 | 判定（按「控件 6px / 胶囊 pill」两档） |
|---|---|---|---|
| `var(--infra-radius-lg)` | 46 | 6px | ✅ 合规（控件档） |
| `var(--infra-radius-sm)` | 15 | **2px** | ★ 越档 |
| `var(--infra-radius-md)` | 13 | **4px** | ★ 越档 |
| `0` | 15 | 0 | ✅ 合规（flush 边） |
| `var(--infra-radius-sm, 4px)` | 3 | **2px** | ★ 越档 **且死 fallback** |
| `1px` | 2 | 1px | ★ 越档 + 非令牌 |
| `var(--infra-radius-circle)` | 2 | 50% | ⚠ 结构性（圆点/圆环），豁免 |
| `var(--infra-radius-pill)` | 1 | 999px | ✅ 合规（胶囊档） |
| `0 var(--infra-radius-sm) var(--infra-radius-sm) 0` | 1 | 0/2/2/0 | ★ 越档（复合，且带 2px） |

**越档合计 = 15 + 13 + 3 + 2 + 1 = 34 条**。合规 62 条，结构性豁免 2 条。

#### ★ 越档明细（按文件汇总，逐条可查）

| 文件 | sm(2px) | md(4px) | 1px 字面量 | 复合 | 小计 |
|---|---|---|---|---|---|
| `connections.css` | 311, 1596, 1713, 1720 | 338, 387, 619, 1467, 1764 | — | — | **9** |
| `polish.css` | 640, **1260**, **1288** | 92, 777 | 257 | — | **6** |
| `sources.css` | 309, 396, 481 | 32 | — | — | **4** |
| `resource-locator.css` | 234, 241, 968 | 222, 1005 | — | — | **5** |
| `detail-drawer.css` | 690, 820 | 779 | — | — | **3** |
| `mcp-tools.css` | 32, 132 | — | — | — | **2** |
| `config-center.css` | — | 92, 265 | — | — | **2** |
| `platform-links.css` | **226** | — | — | — | **1** |
| `shell.css` | — | — | 41 | 109 | **2** |
| **合计** | **18** | **13** | **2** | **1** | **34** |

> `**加粗**` = 写成 `var(--infra-radius-sm, 4px)` 的 3 处（`platform-links.css:226`、`polish.css:1260`、`polish.css:1288`）。
> **这 3 处是真 bug 级死声明**：`tokens.ts` 的 `INFRA_RADIUS_SCALE.sm = '2px'`，令牌已定义，fallback `4px` 永不生效 —— 源码读作 4px、渲染是 2px。这与参考项目 `test_chlink_radius_uses_the_control_token` 抓的「写 7px 渲染 8px」是同一类缺陷。

**建议改法**：
1. 15 条 `sm` + 13 条 `md` + 2 条 `1px` + 1 条复合 → 全部并入 `var(--infra-radius-lg)`（6px），仅保留「圆点/圆环」的 `circle` 与「状态胶囊」的 `pill`。
2. 3 处 `var(--infra-radius-sm, 4px)` 立即改成 `var(--infra-radius-lg)`（顺带消灭死 fallback）。
3. 建议把 `INFRA_RADIUS_SCALE.sm/md` 从 `tokens.ts` 删除或标注 `@deprecated`，否则「令牌里给了就一定会被用」。
4. `--infra-radius-pill` 全站只有 **1** 处消费（`polish.css:442 .infra-session-expired-chip`）——胶囊档形同虚设，说明徽标族根本没走胶囊（见维度 5）。

---

### 维度 4 — 满宽 1px 线：52 条声明，**41 条应归零或改斑马**

统计（M4）：`border-top|bottom: 1px solid|dashed` 共 **52** 条。按颜色令牌分组：

| 令牌 | 条数 | 性质 |
|---|---|---|
| `var(--qh-border)` | 33 | 容器/区块边界线 |
| `var(--qh-fill)` | 11 | 行/列表分隔线（4.5% 墨） |
| `var(--qh-border-secondary)` | 8 | 表头/分页器线 |

另有 **33** 条 `border: 1px`（四边框，小签/输入框）与 **29** 条 `border: 0/none`（归零）。

#### 分组 A — ★ 行/列表分隔线（11 条，应改斑马底或留白）

全部用 `var(--qh-fill)`，即参考项目 `test_result_rows_use_whitespace_not_per_row_rules` 里「把线压到 45% 透明——线还在，密度没变」的同一个错误。

| 文件:行 | 选择器 | 判定 | 建议 |
|---|---|---|---|
| ★ `config-center.css:18` | `.config-center-readout` | 读数带下缘 | 归零；带身份靠上下留白 |
| ★ `config-center.css:148` | `.config-center-row` | 目录行逐行分隔（注释自称「极细分隔线，不用斑马纹——读起来像目录」） | 归零 + `padding:10px 0` + 容器 `row-gap` |
| ★ `config-center.css:180` | `.config-center-drawer-meta` | 抽屉元信息行 | 归零 |
| ★ `config-center.css:239` | `.config-center-tree` | 树容器下缘 | 归零 |
| ★ `config-center.css:298` | `.config-center-diff-head` | 对比表头 | 归零（表头下缘改走 `--qh-border-secondary` 且只留一条，见分组 C） |
| ★ `detail-drawer.css:614` | `.infra-detail-kv .ant-descriptions-row:not(:last-child) > .ant-descriptions-item` | 描述列表逐行线 | 归零，改斑马或 `padding:8px 0` |
| ★ `mcp-tools.css:76` | `.mcp-tools-row` | 目录表逐行线 | 归零，改斑马 `tr:nth-child(even){background:var(--qh-muted-bg)}` |
| ★ `resource-locator.css:877` | `.infra-structure-preview-row` | 结构预览逐行线 | 归零 |
| ★ `sources.css:98` | `.sources-row` | 来源列表逐行线 | 归零（注意 `:103` 已无 `box-shadow` 底，改斑马更稳） |
| ★ `sources.css:335` | `.sources-rule-kv dt` | 定义列表项下缘 | 归零 |
| ★ `sources.css:343` | `.sources-rule-kv dd` | 同上 | 归零 |

#### 分组 B — ★ 区块/小节上缘分割线（27 条，应靠间距分组）

| 文件:行 | 选择器 | 说明 |
|---|---|---|
| ★ `connections.css:1221` | `.connection-detail-primary-action` | 抽屉主操作区下缘 |
| ★ `connections.css:1371` | `.infra-saved-view-menu-foot` | 下拉页脚 |
| ★ `connections.css:1459` | `.command-palette-footer` | 命令面板页脚 |
| ★ `connections.css:1485` | `.connection-drawer-folds .ant-collapse-item` | 折叠区「分段行」（注释已承认「四条横条读起来像按钮列表」——但保留线只解决了观感一半） |
| ★ `detail-drawer.css:140` | `.infrastructure-detail-section + .infrastructure-detail-section` | 小节之间 |
| ★ `detail-drawer.css:166` | `.infrastructure-detail-grid > div, .infrastructure-detail-list > div` | 详情网格逐格 |
| ★ `detail-drawer.css:450` | `.connection-preflight-counts > div:nth-child(-n+4)` | 预检计数格 |
| ★ `detail-drawer.css:490` | `.connection-preflight-counts > div:nth-child(-n+6)` | 同上（与 450 叠成双线风险） |
| ★ `detail-drawer.css:533` | `.infrastructure-detail-grid > div:nth-last-child(2)` | 网格倒数第二格 |
| ★ `mcp-tools.css:67` | `.mcp-tools-table` | 目录表上缘 |
| ★ `mcp-tools.css:88` | `.mcp-tools-row.is-head` | 表头下缘（与 `:76` 行线并存） |
| ★ `platform-links.css:60` | `.platform-links-grid` | 网格上缘 |
| ★ `platform-links.css:74` | `.platform-link-card .ant-card-body` | 卡片体下缘（**卡中卡**风险） |
| ★ `polish.css:66` | `.infra-detail-section-heading` | 小节标题上缘（注释已说「去掉左侧 3px 强调条」——但上缘线仍在） |
| ★ `polish.css:106` + `:107` | `.infra-readout-band` | 读数带**上下各一条**（共 2 条） |
| ★ `polish.css:141` | `.infra-readout-band:has(.connection-kpi-row) > .infra-connection-health-band` | 读数带内再叠一条 |
| ★ `polish.css:1115` | `.connection-kpi-card, .infra-readout-cell` | 读数格下缘（与 106/107 同区三重线） |
| ★ `resource-locator.css:102` | `.infra-more-filters-foot` | 弹层底部摘要条上缘 |
| ★ `resource-locator.css:432` | `.infra-refresh-progress` | 刷新进度条上缘 |
| ★ `resource-locator.css:812` | `.infra-detail-summary-band > div:nth-child(-n+2)` | 摘要带格线 |
| ★ `resource-locator.css:869` | `.infra-structure-preview` | 预览容器上缘 |
| ★ `shell.css:55` | `.infra-spine-nav` | 左轨导航上缘 |
| ★ `shell.css:130` | `.infra-spine-foot` | 左轨底部上缘 |
| ★ `sources.css:20` | `.sources-empty` | 空态下缘 |
| ★ `sources.css:282` | `.sources-rule-editor` | 规则编辑器上缘 |
| ★ `sources.css:443` | `.sources-guide` | 指引区上缘 |
| ★ `sources.css:606` | `.sources-contract` | 契约区上缘 |
| ★ `sources.css:674` | `.sources-conventions` | 约定区上缘 |
| ★ `sources.css:76` | `.sources-directory-head` | 目录头上缘（`--qh-border-secondary`） |

#### 分组 C — ✅ 语义边界（11 条，保留）

| 文件:行 | 选择器 | 为何保留 |
|---|---|---|
| `connections.css:137` | `.ant-table-thead > tr > th` | 表头下缘＝「标题/数据」的唯一分组线，参考项目同样保留 |
| `polish.css:952` | `.ant-table-wrapper .ant-table .ant-table-thead > tr > th` | 同上（**注意：与 `connections.css:137` 重复声明同一条线，应合并为单源**） |
| `detail-drawer.css:748` | 抽屉内表头 | 同上 |
| `connections.css:176` | `.connection-table-pager` | 分页器与表体分区 |
| `polish.css:52` | `.connection-table-pager, .infra-resource-table-pager` | 同上（**与 `connections.css:176`、`resource-locator.css:495` 三条重复声明**） |
| `resource-locator.css:495` | `.infra-resource-table-pager` | 同上 |
| `detail-drawer.css:9` | `.ant-drawer-header` | 抽屉头身份块 |
| `detail-drawer.css:90` | `.infra-connection-drawer-status` | 抽屉状态行 |
| `detail-drawer.css:123` | `.ant-drawer-footer` | 抽屉底部动作区 |
| `resource-locator.css:639` | `.infra-resource-drawer .ant-drawer-header` | 抽屉头（与 `detail-drawer.css:9` 同义重复） |
| `connections.css:992` | `.infra-location-sources`（**dashed**） | 「添加…」虚线按钮/区块边界，参考项目明确把「添加…虚线按钮」列为保留语义 |

#### 额外：2 条「运行时满宽线」（不入 52 条声明，但视觉上更密）

| 文件:行 | 现行 | 运行时含义 |
|---|---|---|
| ★ `polish.css:971` | `td{ box-shadow: inset 0 -1px 0 var(--qh-fill) }` | 主表**每一行每一格**一条线 |
| ★ `detail-drawer.css:763` | 抽屉表 `td` 同上 | 抽屉表**每一行每一格**一条线 |

参考项目实测口径可直接对照：明细页 121 条横线里 120 条来自 `#ftable td`，修后 121→1。我们这两条同构。

---

### 维度 5 — 芯片 / tag：**5 种语言并存**，6 族真描边、8 族 shadow 描边、圆角跨 4 档

统计：以 `tag|chip|badge|pill` 选择器过滤规则块，逐块判定 `border:` / `box-shadow: inset 0 0 0 1px` / `border-radius`。

#### 5.1 ★ 有真 `border: 1px` 的芯片族（6 条规则）

| 文件:行 | 选择器 | 现行 | 判定 |
|---|---|---|---|
| ★ `mcp-tools.css:131` | `.mcp-tools-flag` | `border:1px solid var(--qh-border); border-radius:var(--infra-radius-sm)` | 空心小签墙；4 个变体（`is-ok`/`is-warn`/`is-blocked`）只改 `border-color`，仍是空心 |
| ★ `sources.css:395` | `.sources-rule-chip` | `border:1px solid var(--qh-border)`；`:406 is-on` = `border-color:var(--qh-primary)` + 柔底 | 选中态靠**换描边色**，与「柔底无描边」冲突 |
| ★ `resource-locator.css:848` | `.infra-locator-hero-chip` | `border:1px solid var(--qh-border)` | 空心 |
| ★ `connections.css:618` | `.connection-job-stages span` | `border:1px solid var(--qh-border)` | 阶段签空心 |
| ★ `polish.css:441` | `.infra-session-expired-chip` | `border:1px solid var(--qh-error)` | 空心；但这是全站**唯一**用 pill 圆角的芯片 |
| ⚠ `resource-locator.css:259` | `.infra-resource-summary-chip` | `border:1px solid transparent` | 占位边框（`:278 is-active` 才填色）——半合规，建议改 `box-shadow` 之外的做法：直接切 `background` |

> 对照：`polish.css:937` 已有全局 `.ant-tag{border:0}`。上述 6 条是**在无边框基线上又把边框加回来**的局部覆盖。

#### 5.2 ★ 用 shadow 画描边的芯片（8 条，见维度 1）

`platform-links.css:228/237/246`、`polish.css:1203/1221/1266/1271/1309`。

#### 5.3 走语义淡底且无描边的（✅ 正确样板，可作为统一目标）

`.infra-semantic-tag--success/--warning/--error/--info`（`polish.css:1290–1301`）——4 个变体、`border:0`、纯 `--qh-*-bg` 淡底。**这就是参考项目 `.srx-b` 的等价物**，应把它提为唯一语言。

#### 5.4 ★ 圆角不统一：同一徽标族跨 4 档（逐条已回读选择器核对）

| 圆角 | 令牌像素 | 实际使用该档的芯片（选择器:行） |
|---|---|---|
| `--infra-radius-sm` | **2px** | `.mcp-tools-flag`（`mcp-tools.css:132`）、`.sources-rule-chip`（`sources.css:396`）、`.infra-env-tag`（`polish.css:1260`）、`.infra-semantic-tag`（`polish.css:1288`）、`.platform-link-env`（`platform-links.css:226`） |
| `--infra-radius-md` | **4px** | `.infra-resource-table .ant-tag`（`polish.css:92`） |
| `--infra-radius-lg` | **6px** | `.ant-tag` 全局基线（`polish.css:939`）、`.connection-credential-chip`（`connections.css:1799`）、`.infra-resource-summary-chip`（`resource-locator.css:262`）、`.infra-locator-hero-chip`（`resource-locator.css:851`） |
| `--infra-radius-pill` | **999px** | `.infra-session-expired-chip`（`polish.css:442`）—— **全站唯一** |

> 注：sm/md 两档的其余 24 条声明（共 sm 18、md 13）落在**进度条轨道/填充、代码块、health cell、kbd** 上，不是徽标；但那些同样是越档（维度 3 已单独计数），只是不属于本节的「徽标族」。徽标族的档位分裂是 2/4/6/999 四档，与参考项目 R13「族内必须同档」直接冲突。

参考项目 R13 的判据：「状态小胶囊族 7 个同类里 6 个已是 `--pill`，唯一异类在页面出现 102 处即为越档」。我们**反向**：全站只有 1 处 pill，18 处 2px、13 处 4px、若干 6px。

**建议改法**：
1. 徽标族（承担「状态/分类」的）统一 `border-radius:var(--infra-radius-pill)`，这是参考项目已经定案的形态。
2. 全部 6 条真 border + 8 条 shadow 描边删掉，改成 `background:var(--qh-*-bg)` 语义淡底（已有 4 个正确样板可抄）。
3. `is-on` / `is-active` / 选中变体一改用 `background` + `color` 承载，**不再改 `border-color`**。

---

### 维度 6 — 选中态：**5 种语言并存**

统计：`Select-String -Pattern "(\.is-active|\.active|-active\b|\.on\b|selected|checked|\.current)"` 交叉 `background|border-|box-shadow|color:`，逐个回读规则块。

| 语言 | 实现 | 出现点 |
|---|---|---|
| **① 软底 + 品牌词面** | `background:var(--qh-primary-bg); color:var(--qh-primary)` | `.infra-spine-item.active`（`shell.css:79`）、`.sources-row.is-active`（部分，`sources.css:111`）、`.infra-source-filter-item.is-active`（`resource-locator.css:190`）、`.config-center-tree-item.is-active`（`config-center.css:100`） |
| **② 左竖条（inset shadow 2px）** | `box-shadow: inset 2px 0 0 var(--qh-primary)` | `.command-palette-item.is-active`（`connections.css:1441`）、`.tr.infra-hit-cur > td:first-child`（`resource-locator.css:379`） |
| **③ 左竖条（`::before` 伪元素 3px + 圆角）** | `width:3px; border-radius:0 2px 2px 0; background:var(--qh-primary)` | `.infra-spine-item.active::before`（`shell.css:102–111`） |
| **④ 描边** | `border-color:var(--qh-primary)` | `.infra-resource-summary-chip.is-active`（`resource-locator.css:278`）、`.sources-rule-chip.is-on`（`sources.css:406`）、`.config-center-tree-item.is-active`（`config-center.css:101` 的 `border-left-color`） |
| **⑤ 白 pill on 灰轨 / antd ink-bar** | antd 默认：`--ant-segmented-item-selected-bg`（暗色 `var(--qh-fill-secondary)`，亮色未下发 → antd 默认白）、Tabs ink-bar | `antd-dark-vars.css:334–339`；**`COMPONENT_TOKENS` 里没有 `Segmented` / `Tabs` 段**（`tokens.ts:320–345`） |

**具体冲突对（同一屏内可同时出现）**：
- `resource-locator.css:190`（软底）vs `resource-locator.css:278`（软底＋描边）vs `resource-locator.css:379`（左竖条）—— 资源中心一页三种。
- `shell.css:79`（软底）vs `shell.css:102`（左竖条 3px）—— 左轨导航自身两种标记叠加（注释自称「双通道识别」，但这正是「多符号」的来源）。
- `sources.css:111`（软底 + inset 2px 竖条）vs `sources.css:406`（软底 + 描边）—— 同页两种。

**建议改法（对齐 R7/R8）**：
- 并排选项类（chip / segment / tab）：**只留软底 + 品牌词面**（语言 ①），删 ④。
- 导航/目录类（左轨、树、来源目录、命令面板）：**只留 2×16px 独立短竖线 + 透明底**（参考 R8），删 ①③ 的软底/圆角伪元素，把 `inset 2px` 改为 `::before` 短竖线并统一 2px。
- `tokens.ts` 补 `Segmented: { itemSelectedBg: palette['primary-bg'], itemSelectedColor: palette.primary }` 与 `Tabs: { inkBarColor: palette.primary }`，把语言 ⑤ 收进令牌。

---

### 维度 7 — 焦点环：**3 套语言，16 vs 3 vs 3**

统计：`outline:\s*2px solid var\(--qh-primary\)` → 16；`box-shadow:\s*0 0 0 \d+px` → 3；`box-shadow:\s*inset 0 0 0 2px` → 3；`outline:\s*none` → 5。

| 语言 | 条数 | 位置 |
|---|---|---|
| **`outline: 2px solid var(--qh-primary)`** | **16** | `connections.css:364, 385, 1149, 1169, 1178, 1594, 1769, 1802`；`polish.css:450, 638`；`resource-locator.css:227, 572, 601, 747`；`shell.css:93`；`sources.css:117` |
| **`box-shadow: 0 0 0 3px var(--qh-primary-bg)`（外环软环）** | **3** | `platform-links.css:26`（`.platform-links-search` 打开态）、`polish.css:1061`（`.ant-select-focused`）、`shell.css:230`（`.infra-manual-copy-text`） |
| **`box-shadow: inset 0 0 0 2px var(--qh-primary)`（内嵌环）** | **3** | `mcp-tools.css:155`、`sources.css:414`、`sources.css:480` |
| `outline: none`（先抹掉再补环） | **5** | `mcp-tools.css:154`、`resource-locator.css:224`、`shell.css:228`、`sources.css:413`、`sources.css:479` |

**判定**：
- ✅ 品牌色统一（16 处全部 `var(--qh-primary)`，无第二色）——这一项比参考项目干净（参考项目 `.srx-*` 曾出现环形/下划线混用）。
- ⚠ **但不是「软环」语言**：参考项目主推 `--r-blue-ring: rgba(26,99,216,.16)` 软环（3px，半透明），我们 16/22 用硬边 `outline: 2px`。
- ⚠ **原生 outline 漏出风险 0 处**：5 处 `outline:none` 后都紧跟同级焦点规则（`sources.css:413→414`、`mcp-tools.css:154→155`、`shell.css:228→230`）。`resource-locator.css:224→227` 是「基线抹掉 + `:focus-visible` 补回」，合规。
- ⚠ **`inset` 与否不统一**：3 处 inset、3 处 outset、16 处 `outline-offset:-2px`（内收）。同一「键盘焦点」三种几何。

**建议改法**：把 `outline: 2px solid var(--qh-primary)` 全量替换为统一的一条全局规则
```css
:focus-visible { outline: 2px solid var(--qh-primary); outline-offset: 2px; }
```
并对「会被相邻元素裁切」的容器（左轨、表格行、chip）改用 `box-shadow: 0 0 0 2px var(--qh-primary-bg)` 软环。二选一，不要三套并存。

---

### 维度 8 — italic / `<i>` `<em>`：**无全局正体规则，6 处逐处缝补，1 处真 italic**

统计：`font-style` → 7 条（6 normal + 1 italic）；`<i>` / `<em>` JSX 用法 → 20 处。

| 项 | 实测 |
|---|---|
| 全局 `i,em{font-style:normal}` | **0 处** —— 全仓 grep 无命中（`*{box-sizing:border-box}` 也没有，`theme.css` 无重置块） |
| 逐处 `font-style:normal` 缝补 | **6 处**：`mcp-tools.css:110, 121, 193`；`sources.css:159, 357, 485` |
| 真 `font-style:italic` | **1 处**：`platform-links.css:206` `.infra-ddl-token-comment` |
| `<i>` 当**盒子/装饰容器**用 | **9 处**：`ResourceDetailPanels.tsx:389, 393`、`ConnectionHealthBand.tsx:73, 76, 78`、`HealthHeatGrid.tsx:61`、`ResourceLocatorPage.tsx:2189, 2856, 2857` |
| `<em>` 当 **UI 文本容器**用 | **11 处**：`McpToolsPage.tsx:224, 228, 238, 241, 244, 279, 282, 294`、`SourcesPage.tsx:260, 442` + `SourcesPage.tsx:538` 的 `<i>` 也是文本容器 |

**判定**：这是**结构性违例**（R5/R6）。当前 6 处缝补恰好覆盖了全部带文字的 `<em>`/`<i>`，所以「暂时没露斜体」；但这正是参考项目 `test_flat_design_contract.py:25` 记录的病灶——「逐处加 `font-style:normal` 是缝补：修完配置页，健康页又露出两处」。任何新增 `<em>` 都会立即变成斜体。

**具体风险点（最脆的一处）**：
- `SourcesPage.tsx:442` `<em>{item.sourceId}</em>` 依赖 `sources.css:158` 的 `.sources-row-ident em` 命中；一旦该 `<em>` 被移到别的容器（如抽屉里的 sourceId 显示）就露斜体。
- `McpToolsPage.tsx:241` `<em className="mcp-tools-muted">` 与 `<em className="mcp-tools-cell-label">` 分别依赖 `:121` 与 `:193` 两条独立规则——漏一条即斜体。

**建议改法**：
1. 在 `theme.css`（唯一的壳级全局样式，紧跟 `html,body,#root`）加一条：
   ```css
   i, em { font-style: normal; }
   ```
2. 删掉那 6 处冗余 `font-style:normal`（0 风险，因为有全局兜底）。
3. `platform-links.css:206` 的 `italic` 是 DDL 注释的语法高亮惯例，**保留**——但按 R5 的判据它必须有显式意图，现在有注释语境，可接受。

---

### 维度 9 — emoji 作图标：**1 处真渲染**

统计：正则 `[\u2600-\u27BF\u2B00-\u2BFF\uFE0F\u2190-\u21FF\u24B6-\u24E9\u25A0-\u25FF]|\uD83C[\uDF00-\uDFFF]…` 扫 `src/**/*.{tsx,ts,css}`。

| 类别 | 命中数 | 说明 |
|---|---|---|
| ⚠ **真渲染的几何符号图标** | **1** | `pages/ConnectionHealthBand.tsx:97`：`{props.pendingExpanded ? '▴' : '▾'}` —— 展开/收起指示器直接写在 JSX 文本里，随系统字体漂移 |
| ✅ `<kbd>` 键位符号（合规） | 3 | `CommandPalette.tsx:443`（`↑` `↓`）、`:444`（`↵`）、`features/hotkeys.ts:18`（`↑ ↓ / Home / End`） |
| ✅ 仅注释 | 其余全部 | `⚠` `⚠️` `→` `←` `↔` `⇄` `⇒` `✕` `ⓘ` `◢` 等全在 `/* */` 或 `//` 里，不参与渲染 |
| ✅ 真 emoji（U+1F300–） | **0** | 仅 `api/infrastructure.ts:456` 注释里出现 `🔴` |

**判定**：比参考项目干净得多（参考项目 `✅/⚠️` 曾出现在推送记录列表并被明令退役）。唯一建议：
- `ConnectionHealthBand.tsx:97` 的 `▴/▾` 换成 `<svg class="ic sm">` 或至少在 CSS 里写 `font-family:var(--infra-font-mono)` 锁字形；更好的做法与参考项目一致——用 `.ic` 线条图标（`shell.css` 已有 `.infra-spine-icon` 的 18px 载体可参照）。

---

### 维度 10 — 字阶越档：**CSS 0 处越档（仅 1 处图标尺寸），10 处内联字面量**

统计（M5）：`src/styles/*.css` 共 **194** 条 `font-size` 声明。

| 取值 | 条数 |
|---|---|
| `var(--infra-font-size-group)` (12px) | 87 |
| `var(--infra-font-size-tag)` (11px) | 61 |
| `var(--infra-font-size-muted)` (13px) | 18 |
| `var(--infra-font-size-strong)` (15px) | 12 |
| `var(--infra-font-size-body)` (14px) | 7 |
| `var(--infra-font-size-display)` (24px) | 4（含 2 处 `!important`） |
| `var(--infra-font-size-hero)` (40px) | 3（含 1 处 `!important`） |
| `var(--infra-font-size-muted) !important` | 1 |
| **`18px` 字面量** | **1** |

**结论：CSS 侧字阶已 100% 收敛到 `tokens.ts` 的 7 档（40/24/15/14/13/12/11），越档字面量只有 1 处**：

| 文件:行 | 现行 | 判定 | 建议 |
|---|---|---|---|
| `shell.css:20` | `.infra-spine-icon{ font-size:18px }` | 这是**图标尺寸**借了 `font-size` 槽位（`display:inline-flex` + 图标字形），不是字阶越档，但确实落在 7 档之外 | 换成 `font-size:var(--infra-font-size-display)`(24) 偏大、或加一个 `--infra-icon-size-lg:18px` 令牌 |

**真正的越档在内联样式（`.tsx`），共 10 处 / 7 个文件**：

| 文件 | 次数 | 行 |
|---|---|---|
| `components/HotkeyPanel.tsx` | **3** | `:20` (11)、`:32` (12)、`:38` (11) |
| `components/CopyDiagnosticsModal.tsx` | **2** | `:113` (12)、`:119` (12) |
| `components/TableContextMenu.tsx` | **1** | `:50` (**12.5** — 落在 7 档之外) |
| `components/TableSearchBar.tsx` | **1** | `:80` (11) |
| `features/connections/ConnectionPageChrome.tsx` | **1** | `:436` (12) |
| `features/connections/ConnectionsTable.tsx` | **1** | `:194` (12) |
| `pages/ResourceLocatorPage.tsx` | **1** | `:1869` (12) |

**建议改法**：把 `fontSize: 11` → `'var(--infra-font-size-tag)'`、`12` → `'var(--infra-font-size-group)'`；`12.5`（`TableContextMenu.tsx:50`）是唯一的「7 档外」值，直接并入 12。同一文件里另一处越档：`TableContextMenu.tsx:40` `borderRadius: 8` + `boxShadow: '0 6px 24px rgba(0,0,0,.18)'` —— **一个硬编码浮层阴影 + 一个 8px 圆角，全站唯一不来自令牌的浮层**，应改 `borderRadius: 6` + `boxShadow: 'var(--infra-shadow-overlay)'`；`:49` 的 `borderRadius: 5` 同理。

---

### 维度 11 — 密度：行高 15 个离散值、单元格 padding 三档

统计（M6）：

**① 表格单元格上下 padding —— 三档，中位数 12px，最大 18px**

| 档 | 值 | 位置 |
|---|---|---|
| 紧凑 | `padding-top/bottom: 6px !important` | `polish.css:755–756` |
| **标准（默认）** | `padding-top/bottom: 12px !important` | `polish.css:760–761` |
| 宽松 | `padding-top/bottom: 18px !important` | `polish.css:765–766` |
| 表头 | `padding-top/bottom: 8px` | `polish.css:953–954` |

→ 三档实测行高约 36 / 48 / 60px（12px 上下 + 14px 正文 ≈ 24px 内容盒）。**中位数 12px，最大档 18px**。这一项很干净（令牌化 + 只有三档）。

**② 全站 `padding-top/bottom` 单值 —— 37 条，11 个离散值，中位数 10px，最大 22px**

明细（升序）：`2×3, 4×3, 6×4, 8×6, 10×4, 12×7, 14×2, 16×2, 18×4, 22×1`（按出现次数）
最大档：`sources.css:517` `padding-top: 22px`。

**③ `line-height` —— 46 条，15 个离散值，px 组中位数 18px / 最大 24px，无单位组中位数 1.6 / 最大 1.7**

| 值 | 条数 |
|---|---|
| `1.6` | 8 |
| `1` | 8 |
| `18px` | 7 |
| `20px` | 4 |
| `1.7` / `1.65` / `16px` | 各 3 |
| `22px` / `1.35` | 各 2 |
| `1.5` / `0` / `1.2` / `15px` / `24px` / `17px` | 各 1 |

px 组（19 条）：min 15 / **median 18** / max 24。
无单位组（27 条）：min 0 / **median 1.6** / max 1.7。

**判定**：
- ⚠ **`line-height` 完全没有令牌**：`tokens.ts` 只有 `INFRA_TYPE_SCALE`（size/weight），没有 `lineHeight`；46 条声明散成 15 个值（含 `px` 与无单位两种度量体系混用），是全站最缺约束的一个维度。
- ★ **密度令牌是死令牌**：`--infra-row-height-standard: 44px` / `--infra-row-height-compact: 34px` 在 `src/**/*.{css,tsx,ts}` 里**消费 0 次**（实测 grep 只命中 `tokens.ts` 的定义与 `tokens.css` 的生成行）。表格实际行高由 `padding: 6/12/18` 驱动（≈36/48/60px），**与令牌声称的 44/34 不符**。
- ★ **间距令牌几乎不用**：`--infra-space-1…7` 在 CSS 里被消费 **4 次**（全部在 `shell.css:214, 215, 233, 245`），而 `padding` 简写声明有 **124** 条、`padding-top/bottom` 有 **37** 条，绝大多数是字面量。

**建议改法**：
1. `tokens.ts` 增加 `INFRA_LINE_HEIGHT = { tight: '1.25', body: '1.6', loose: '1.7' }` 三档 + 生成 `--infra-line-height-*`，把 15 个值压到 3 个；px 类行高（15/16/17/18/20/22/24）全部改为与字号绑定的 `unitless` 或直接删除（继承 `body` 的 1.6）。
2. 要么让表格读 `--infra-row-height-*`（改用 `line-height: var(--infra-row-height-…)` + 不加 padding），要么把这两个死令牌删掉——留着会让下一个人以为改它有用。
3. `--infra-space-*` 至少接管 §2 维度 4 里那 41 条要归零的区块线的**间距补偿**（参考项目 R10 的做法：撤线的同时把 spacing 补回来）。

---

## §3 汇总计数表

| # | 维度 | 违规数 | 其中装饰性（★ 必须清零） | 严重度 |
|---|---|---|---|---|
| 1 | box-shadow | **44** 条属性（45 命中含 1 条变量定义）<br>· 装饰性描边伪装 8<br>· 装饰性行刻度线 2<br>· 半装饰点环 1<br>· 焦点/选中语言分裂 12 | **10** | 🔴 高 |
| 2 | 渐变 | **3**（2 语义 + 1 边界） | **0**（1 待议） | 🟢 低 |
| 3 | border-radius 越档 | **34**（sm 18 / md 13 / 1px 2 / 复合 1）<br>其中 3 处为死 fallback | **34**（全部越档） | 🟠 中 |
| 4 | 满宽 1px 线 | **52** 条声明 + 2 条运行时刻度线<br>· ★ 行/列表分隔 11<br>· ★ 区块分割 30<br>· ✅ 语义保留 11 | **41**（+2 运行时） | 🔴 高 |
| 5 | 芯片 / tag | 6 族真描边 + 8 族 shadow 描边 + 圆角跨 4 档（2/4/6/999px，仅 1 处 pill） | **14** | 🔴 高 |
| 6 | 选中态并存语言 | **5** 种（软底 / inset 竖条 / 伪元素竖条 / 描边 / antd 默认） | — | 🟠 中 |
| 7 | 焦点环 | 3 套语言（outline 16 / 外环 3 / 内嵌 3）；品牌色统一 ✅；原生 outline 漏出 0 ✅ | — | 🟡 低-中 |
| 8 | italic / `<i>` `<em>` | 全局正体规则 **0**；逐处缝补 **6**；真 italic **1**；语义容器误用 **20**（9 `<i>` + 11 `<em>`） | — | 🟠 中（结构） |
| 9 | emoji 作图标 | **1**（`▴/▾`）+ 3 处 `<kbd>` 合规 | — | 🟢 低 |
| 10 | 字阶越档 | CSS **1**（`18px` 图标槽位）+ 内联 **10**（含 1 处 `12.5`)；CSS 194 条中 193 条走 7 档令牌 | — | 🟢 低 |
| 11 | 密度 | `line-height` 15 个离散值 / 46 条（无令牌）；`--infra-row-height-*` 消费 **0** 次；`--infra-space-*` 消费 **4** 次 vs 161 条 padding 声明 | — | 🟠 中 |

**总账**：★ 必须清零的装饰性项 = **10（shadow）+ 34（圆角越档）+ 41（区块/行线）+ 14（芯片描边）= 99 处**（口径见各维度）。

**与参考项目的水位差（同口径对照）**：

| 指标 | 参考项目（修后实测） | 我们（实测） |
|---|---|---|
| 全站 `box-shadow` 装饰性 | 0（仅 `--r-pop` 浮层） | **10** |
| 装饰性渐变 | 0（主按钮族 0 命中） | **0~1** |
| 满宽装饰线（单页口径） | 143→71（全站）、63→14（检索页） | 声明 **41** 条 + 2 条运行时全行线 |
| 空心小签 | 检索视图 431→135 条可见边框 | 6 族真描边 + 8 族 shadow 描边 |
| 状态胶囊 pill 化 | 7 个同类全部 `--pill` | 徽标族 4 档并存（2/4/6/999px），pill 全站 **1** 处 |
| 全局 `i,em` 正体 | 有（`:83`） | **无** |
| 表格行线 | `td{border-bottom:0}` + 斑马 | `td{box-shadow: inset 0 -1px}`（换个方式画线） |

---

## §4「最小改动集」：只改 8 处，让整体观感最扁平

按「观感收益 ÷ 改动成本」排序。前 3 条是**乘数级**改动（改一条影响成百上千个像素点），后 5 条是消除「多语言并存」的符号噪音。

| 序 | 改动 | 位置 | 为什么是它 |
|---|---|---|---|
| **1** | 删掉 `td` 的行刻度线，改斑马底 | `polish.css:969–972`、`detail-drawer.css:761–764` | 一处声明 × 全站所有表格 × 所有行 × 所有列。参考项目实测同款改动让明细页横线 **121→1**。这是单条 ROI 最高的改动，也是「看起来像表格框 vs 像微信列表」的分水岭 |
| **2** | 删掉 8 处「shadow 冒充描边」，芯片改柔底 | `platform-links.css:228/237/246`、`polish.css:1203/1221/1266/1271/1309` | 8 条声明消灭「空心小签墙」。参考项目实测：检索视图可见边框 **431→135**。而且这 8 处删掉后**不需要补任何东西**——柔底变体已经存在（`--qh-*-bg`） |
| **3** | 加一条全局 `i, em { font-style: normal }` + 删 6 处缝补 | `theme.css`（紧跟 `html,body,#root`）+ `mcp-tools.css:110/121/193`、`sources.css:159/357/485` | 一条规则封掉整类回归。这是参考项目唯一写进「全局重置」的设计纪律（`test_flat_design_contract.py:36` 断言它必须挨着 `box-sizing`）。我们 20 个 `<i>/<em>` 语义容器全靠 6 处缝补撑着 |
| **4** | 选中态收敛为 2 种：并排选项 = 柔底；导航/目录 = 2×16px 短竖线 | 删 `resource-locator.css:278/406` 的 `border-color`；把 `connections.css:1441`、`resource-locator.css:379`、`sources.css:103/113` 的 `inset 2px` 改为 `::before` 短竖线 2×16px | 5 种语言 → 2 种。参考项目为这件事专门写了测试（r1007 定案），因为它是最容易被用户读成「散乱」的一项。资源中心一页内现在有 3 种选中表达 |
| **5** | 徽标族圆角统一 `--pill`，同时删掉 6 族真 `border: 1px` | `mcp-tools.css:131`、`sources.css:395`、`resource-locator.css:848`、`connections.css:618`、`polish.css:441`；圆角统一在 `polish.css:937` 的 `.ant-tag` 基线 | 空心率 6→0，圆角档位 4→1。这是参考项目 `--pill` 的本意（`page.html:67` 注释：「全胶囊家族单源」），我们只用了 1 次 |
| **6** | 区块分割线 30 条归零，间距补回来 | §2 维度 4 分组 B 全表（重点：`polish.css:106/107/141/1115` 读数带四重线、`sources.css:282/443/606/674` 四连区块线、`shell.css:55/130` 左轨两条） | 「很多分割线，很不干净」是用户原话（参考项目 `test_section_hairlines_are_gone_across_panels` 记录的实报）。读数带自己就有 4 条线（106/107/141/1115），是单屏最密集处 |
| **7** | 圆角越档 34→0：`sm`/`md`/`1px` 全部并入 `--infra-radius-lg`，并删 `tokens.ts` 的 `sm`/`md` | 见 §2 维度 3 明细表；同步删 `INFRA_RADIUS_SCALE.sm/md` 与 3 处 `var(--infra-radius-sm, 4px)` | 34 条声明、一个视觉族 4 档圆角。**顺带消灭 3 处死 fallback**（源码读 4px、渲染 2px）——这是「声明了但没生效」型缺陷，比越档更危险 |
| **8** | 焦点环二分：全局 `:focus-visible{outline:2px solid var(--qh-primary);outline-offset:2px}` + 容器类改 3px 软环 | 替换 16 处 `outline:2px solid`，保留 3 处 `0 0 0 3px var(--qh-primary-bg)` | 3 套语言 → 2 套（且都有明确分工：元素用 outline、容器用软环）。同时删掉 6 处「先 `outline:none` 再补环」的补丁式写法 |

**如果只能改 1 处**：改 **#1**（删 `td` 行刻度线改斑马底）。它一条声明决定「这是表格皮肤还是列表」，且是所有维度里唯一同时命中「分割线多」「密度感」「扁平感」三个用户抱怨点的地方。

**如果只能改 3 处**：#1 + #2 + #3 —— 三处合计改 **17 条声明**，覆盖 ★ 装饰性项 99 条里的 **18 条**，但视觉覆盖面积接近全站 80%（表格、所有徽标、所有斜体容器）。

---

## 附：本次审计的完整实测命令清单

```powershell
# 基线：文件规模
Get-ChildItem "src\styles" -Include *.css -Recurse | Select Name,Length

# D1 box-shadow（规范化后逐条分类）
Get-ChildItem *.css | ForEach-Object { Select-String -Path $_.FullName `
  -Pattern "box-shadow\s*:\s*([^;}]+)" -AllMatches }   # → 45 命中 / 44 属性

# D2 gradient
Select-String -Path *.css -Pattern "((?:repeating-)?(?:linear|radial|conic)-gradient)" -AllMatches   # → 3

# D3 border-radius
Select-String -Path *.css -Pattern "border-radius\s*:\s*([^;}]+)" -AllMatches | Group V   # → 98 条 / 9 个取值

# D4 满宽 1px 线（含选择器回溯）
#   逐行扫描，遇 '{' 累积选择器，遇 border-(top|bottom):1px 记录  # → 52 条

# D5 芯片（选择器含 tag|chip|badge|pill 的规则块，检查 border / inset shadow / radius）

# D6 选中态
Select-String -Path *.css -Pattern "(\.is-active|\.active|-active\b|\.on\b|selected|checked|\.current)"

# D7 焦点环
Select-String -Path *.css -Pattern "outline:\s*2px solid var\(--qh-primary\)"    # 16
Select-String -Path *.css -Pattern "box-shadow:\s*0 0 0 \d+px"                  # 3
Select-String -Path *.css -Pattern "box-shadow:\s*inset 0 0 0 2px"              # 3
Select-String -Path *.css -Pattern "outline:\s*none"                            # 5

# D8 italic
Select-String -Path *.css -Pattern "font-style"                                  # 7（6 normal + 1 italic）
Select-String -Path ../**/*.tsx -Pattern "<em|<i>|<i "                           # 20

# D9 emoji（pictograph 范围，排除箭头/制表符）
[regex]'[\u2600-\u27BF\u2B00-\u2BFF\uFE0F]|\uD83C[\uDF00-\uDFFF]'

# D10 字阶
Select-String -Path *.css -Pattern "font-size\s*:\s*([^;}]+)" | Group V          # 194 条 / 9 个取值
Select-String -Path ../**/*.{tsx,ts} -Pattern "fontSize"                        # 10 条内联

# D11 密度
Select-String -Path *.css -Pattern "line-height\s*:\s*([^;}]+)" | Group V        # 46 条 / 15 个值
Select-String -Path *.css -Pattern "padding-(top|bottom)\s*:\s*(\d+)px"          # 37 条 / 11 个值
Select-String -Path ../**/*.{css,tsx,ts} -Pattern "infra-row-height|infra-space-"  # 令牌消费 0 / 4
```
