# infrastructure-console（内嵌控制台）

> 设计语言、令牌与验收纪律见仓根 README「控制台设计（微信级扁平 v3）」与
> [设计系统](../../docs/DESIGN-SYSTEM.md)。
> 多源接入契约见 [docs/SPI-CONTRACT.md](../../docs/SPI-CONTRACT.md)。

四面：连接中心（`#/connections`）、资源中心（`#/resource-locator`）、
平台链接（`#/platform-links`）、接入与规则（`#/sources`）。

## 命令

```bash
npm install

# 生产构建（产物直出 ../src/main/resources/static/infrastructure-console/，随 jar 发布）
npm run build

# 契约测试（Node ≥ 22.6；npm test 脚本不展开 glob，这里用 node --test 直跑）
node --test tests/*.test.ts

# 令牌再生成：改 src/design/tokens.ts 后必须跑（tokens.css 是生成物，手改会被测试抓红）
npm run tokens

# 离线预览：真实构建产物 + 合成数据（不连后端），打开 http://127.0.0.1:8899/
npm run preview

# 失败态预览：所有接口返回 500——加载失败/权限不可用面由此可评审
FLAT_PREVIEW_FAIL=1 npm run preview

# 首次使用态预览：MCP 台账与留档返回空——空态必须给出下一步动作，由此可评审
FLAT_PREVIEW_EMPTY_MCP=1 npm run preview

# 大留档量预览：把留档扩到 2000 条（后端单次上限），用来量渲染规模与筛选表现
#   实测（2026-11-18）：不分页时 2000 行 = 34,277 DOM 节点 / stage 高 82,891px / 首屏 812ms；
#   分页后 50 行 = 1,134 节点 / 2,432px / 101ms
FLAT_PREVIEW_CALLS=2000 npm run preview

# 设计评审取证：四面 × 1440/1024/390 × 亮/暗 = 24 张图 + 几何断言 manifest
#   需要一台带 --remote-debugging-port=9333 的 Chrome；产物进 .design-review/（不入库）
#   任一张出现横向溢出即退出码 1，可直接进 CI
APP_URL=http://127.0.0.1:8899/index.html npm run design-review

# 联系表：把 24 张图拼成一张可整屏浏览的大图 + review-index.md（含每张的几何断言）
#   Pillow 是可选增强（缺失时只产出 spec 与索引，不阻断评审）
npm run design-review:sheet

# 可达性核查：六页 × 三档视口（host 1440×606 = quotehub iframe 内高；
#   tablet 768×1024 = 断点之间最窄的桌面布局；mobile 390×844）
#   判据：页面级不滚 + scrollY=0 + 每个超出视口的元素都有可滚祖先
#        + 没有「内容比自身宽且自己不管溢出」的元素（已知 8 处冻结在 KNOWN_OVERFLOWS）
#   2026-11-18 实测它抓到两类真缺陷：MCP 页在 606px 下 44 个元素够不到；
#   资源中心在 390 宽下表格被压到 130px、底部（含分页器）被裁。
#   前置同上（preview 8899 + Chrome 9333）
APP_URL=http://127.0.0.1:8899/index.html npm run verify:host-height

# quotehub 嵌入体验（2026-11-23 v3.2）：同源 iframe 1440×606 跑 7 条——
#   无页面级滚动 / 首行可见 / 详情抽屉 ≤2s / 抽屉完整可见 / 开合不推表格 /
#   606↔720 往返零跳动；顺带把首屏截图写到 .design-review/quotehub-1440x606.png。
#   前置同上（preview 8899 + Chrome 9333）
npm run verify:quotehub

# 交互态取证：「接入与规则」页的匹配规则编辑面（会点开「调整规则」再截图）
#   与上面同款前置：预览 8899 + Chrome 9333
npm run design-review:rule-editor
```

首次预览需在控制台写入会话（合成 token），四页才会返回数据：

```js
localStorage.setItem('quote-hub-admin-auth',
  JSON.stringify({ state: { token: 'preview-token' }, version: 0 }));
```

（`design-review` 取证脚本已自动注入该 token，无需手工操作。）

## 设计契约守在哪

| 契约 | 守卫 |
|---|---|
| 令牌取值与量级（hero 30 / display 20 / group 12px、微信绿、灰底盘） | `tests/coordinateDeskTokens.test.ts` |
| CSS 单一导入序、无重复选择器、行数预算、零硬编码色 | `tests/cssStructure.test.ts` |
| 页面结构（左轨 / 页头 / 读数带 / 目录行 / 抽屉身份块 / 权限四态） | `tests/*PageContract.test.ts` |
| 真实几何（读数带高度、行高、读数行数、无横滚） | `npm run design-review` → `.design-review/manifest.json` |
| 演示数据的时间口径（`MIN/HOUR/DAY` 是**分钟**；禁止 `NOW_MS ± N * DAY` 毫秒算术；近 7 天日键必须真的分布在多天） | `tests/appCrossCuttingContracts.test.ts` |
| 可达性（host 1440×606 与 mobile 390×844 下，每页都不许出现「超出视口且无滚动祖先」的内容） | `npm run verify:host-height` |
| quotehub 嵌入（同源 iframe 1440×606：无页面滚动/首行可见/抽屉 ≤2s/开合不推表格/606↔720 零跳动） | `npm run verify:quotehub` |
| 源码文本断言前先剥注释（`tests/helpers/sourceText.ts` 的 `stripComments`；不剥会把「解释为什么改掉它」的注释当成违规，也可能被注释喂成假绿） | `tests/sourceTextHelper.test.ts` |

**演示数据的时间纪律**（2026-11-18 实际缺陷）：MCP 那批 mock 曾把分钟常量当毫秒减，
于是「12 天前」等于 17 秒前、`dailyCounts` 的七个日键塌成同一天互相覆盖——
演示站「近 7 天用量」只剩一根柱、审计四条调用时间完全相同，而**没有任何测试变红**。
时间戳一律走 `at(offsetMinutes)` / `minutesAgo(offsetMinutes)` / `utcDayKey(offsetMinutes)`。

**纪律**：设计类改动必须同时更新「设计稿 §对应小节 + 守卫断言 + 一张取证截图」——
三者缺一，下一个人就只剩「感觉不对」可依据。
