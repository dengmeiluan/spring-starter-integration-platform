# infrastructure-console（内嵌控制台）

> 设计语言、令牌体系与验收纪律见 [设计系统](../../docs/DESIGN-SYSTEM.md)（精密控制面 v4）。
> 多源接入契约见 [docs/SPI-CONTRACT.md](../../docs/SPI-CONTRACT.md)。

七个核心视图：连接中心（`#/connections`）、资源中心（`#/resource-locator`）、平台链接（`#/platform-links`）、接入与规则（`#/sources`）、同步与健康（`#/pipeline`）、服务配置中心（`#/config-center`）、MCP 接入（`#/mcp-access`）。

## 常用命令

```bash
npm install

# 生产构建（产物输出至 ../src/main/resources/static/infrastructure-console/，随 jar 发布）
npm run build

# 全量契约测试（Node ≥ 22.6，两阶段执行：只读并行 + 源码改写守卫串行）
npm test

# 静态质量门禁（类型 / 孤儿模块 / ESLint / Vitest / Knip）
npm run typecheck:guard
npm run dead-modules:guard
npm run lint:guard
npx vitest run
npx knip

# 令牌再生成：修改 src/design/tokens.ts 后必须执行（tokens.css 为生成物）
npm run tokens

# 离线预览：真实构建产物 + 合成数据（无需后端），默认监听 http://127.0.0.1:8899/
npm run preview

# 失败态预览：所有接口返回 500，用于评审错误态与权限不可用面
FLAT_PREVIEW_FAIL=1 npm run preview

# 首次使用态预览：MCP 台账与留档返回空，用于评审空态引导
FLAT_PREVIEW_EMPTY_MCP=1 npm run preview

# 大留档量预览：把留档扩至 2000 条（后端单次上限），用于实测渲染与分页性能
#   对比基线：不分页 2000 行 = 34,277 DOM 节点 / stage 高 82,891px / 首屏 812ms；
#   分页后 50 行 = 1,134 节点 / 2,432px / 101ms
FLAT_PREVIEW_CALLS=2000 npm run preview

# 设计评审取证：六面 × 1440/1024/390 × 亮/暗 = 36 张图 + 几何断言 manifest
#   需本机 Chrome 开启 --remote-debugging-port=9333；产物写入 .design-review/（不入库）
APP_URL=http://127.0.0.1:8899/index.html npm run design-review

# 生成视觉取证联系表 + review-index.md（Pillow 为可选增强）
npm run design-review:sheet

# 可达性核查：路由 × 多档视口（含宿主 1440×606 / 平板 768×1024 / 移动 390×844）
#   校验页面级不滚、scrollY=0、视口外内容均有可滚祖先、无内容横向裁切
npm run verify:reachability
APP_URL=http://127.0.0.1:8899/index.html npm run verify:host-height

# 交互态取证：「接入与规则」页匹配规则编辑面（前置：preview 8899 + Chrome 9333）
npm run design-review:rule-editor
```

离线预览如需写入合成会话（`design-review` 脚本会自动注入，无需手工操作）：

```js
localStorage.setItem('infra-console-auth',
  JSON.stringify({ state: { token: 'preview-token' }, version: 0 }));
```

## 设计契约守卫

| 契约 | 守卫 |
|---|---|
| 令牌取值与量级（`hero 28 / display 18 / group 12px`、冷灰石板 + 精密钴蓝） | `tests/designTokenContracts.test.ts` / `tests/coordinateDeskTokens.test.ts` |
| 全站唯一表格 `ConsoleTable` 与共享原语单源约束 | `tests/tableSingleton.test.ts` / `tests/componentSingleton.test.ts` |
| CSS 单一导入序、无重复选择器、行数预算、零硬编码色 | `tests/cssStructure.test.ts` |
| 页面结构（左轨 / 页头 / 读数带 / 目录行 / 抽屉身份块 / 权限四态） | `tests/*PageContract.test.ts` |
| 真实几何（读数带高度、行高、无横滚） | `npm run design-review` → `.design-review/manifest.json` |
| 演示数据时间口径（`MIN/HOUR/DAY` 为分钟；禁止毫秒算术；近 7 天日键真实分布） | `tests/appCrossCuttingContracts.test.ts` |
| 多视口可达性（含宿主 1440×606、平板 768×1024 与移动 390×844） | `npm run verify:reachability` / `npm run verify:host-height` |
| 源码文本断言前剥离注释（`tests/helpers/sourceText.ts` 的 `stripComments`） | `tests/sourceTextHelper.test.ts` |

**演示数据时间口径**：合成数据模块统一使用分钟粒度，时间戳一律经 `at(offsetMinutes)` / `minutesAgo(offsetMinutes)` / `utcDayKey(offsetMinutes)` 生成，避免将分钟常量当作毫秒相减导致趋势图与审计时间戳折叠到同一天。

**变更纪律**：设计类改动须同步更新「设计系统对应小节 + 守卫断言 + 视觉取证截图」，保证规范、实现与验证闭环一致。
