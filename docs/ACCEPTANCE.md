# 交付验收报告

> 生成时间：2026-11-15。此文档的每一条都可用仓库内命令复现。

## 一、功能需求（17/17）

```bash
node infrastructure-spring-boot-starter/console/scripts/verify-original-goal.mjs
```

| # | 需求 | 证据 |
|---|---|---|
| 1 | 包名开源化（无 `com.innodealing`） | 源码零残留（历史说明注释豁免） |
| 2 | 父 POM 用公共坐标 | `spring-boot-starter-parent:2.7.18`（Maven Central） |
| 3 | 无私有仓库声明 | 依赖全走公共仓库，clone 即可构建 |
| 4 | **nexus 发布通道保留** | `deploy.repository.id=nexus` → thirdparty，可用 `-D` 覆盖 |
| 5 | 版本形态 `x.y.z.RELEASE` | `2.0.100.RELEASE` |
| 6–8 | **服务配置中心**（端点 / 页面 / MCP 工具） | `InfrastructureConfigCenterController` + `ConfigCenterPage` + `infra_config_center` |
| 9 | **多命名空间查看** | `requireVisibleNamespace` 隔离；未登记命名空间与「不存在」返回同一错误码 |
| 10–11 | **MCP 生产写禁令** | `McpProductionGuard` + 6 个真 HTTP 端到端用例 |
| 12–13 | 匹配规则自定义（注册表 + 声明式） | `InfrastructureMatchRuleRegistry`（fail-fast）+ yml 声明 |
| 14 | SPI 契约 | 见 [SPI-CONTRACT.md](SPI-CONTRACT.md) |
| 15 | 六个页面 | 连接 / 资源 / 平台链接 / 接入与规则 / 服务配置 / MCP |
| 16–17 | 开源文档齐全 + CI | 8 份文档 + 索引；6 个 CI job |

## 二、视觉质量（50 项自动检查）

```bash
cd infrastructure-spring-boot-starter/console
node scripts/verify-visual-quality.mjs    # 15 项
node scripts/verify-error-state.mjs       # 10 项
node scripts/verify-fault-matrix.mjs      # 16 项
node scripts/verify-density.mjs           # 4 项
node scripts/verify-readout-consistency.mjs  # 2 项
node scripts/verify-typography.mjs        # 3 项
node scripts/verify-capability-visible.mjs  # 23 项（可见性 + 点击 + 编辑面 + 配置原文 + 详情抽屉 + 焦点可见）
```

| 维度 | 实测 |
|---|---|
| **对比度**（亮 / 暗） | 各 681 个文本节点，**0 处不达标**（WCAG AA） |
| 字号层级 | 8 种（健康区间 5–9） |
| 间距中位数 | 4–8px（曾低至 2px） |
| 超宽行（>90 字符） | **0 处**（曾 107 字符/行） |
| 视觉层次 | 判断依据字重 ≥ 表头（曾倒置） |
| 读数带一致性 | 六页全部 40px / 300 / 行高 40px |
| 数字对齐 | tabular-nums 96% |
| 故障形态（4 种 × 6 页） | 16/16 有可用界面 + 重试入口 |
| 窄视口 768 / 1024 / 1280 | 无页面级溢出 |

## 三、契约测试（1183 个）

```bash
cd infrastructure-spring-boot-starter/console
npm test
```

后端 3458 个（`mvn -o clean test`）+ console 1205 个。

## 四、关键守卫「会咬」的证明

```bash
node infrastructure-spring-boot-starter/console/scripts/verify-guards-bite.mjs
```

对三处最硬的安全约束做**反向验证**（注入破坏 → 断言检查必须变红 → 还原）：

| 守卫 | 注入的破坏 | 结果 |
|---|---|---|
| **MCP 生产写禁令** | `isProduction` 改 fail-open | 14 个用例红 ✓ |
| **包名开源化** | groupId 改回 `com.innodealing` | 自检红 ✓ |
| 库 jar 不得是 fat jar | 打开 `repackage` | BOOT-INF 变非 0 ✓ |

> 这三项如果破坏后检查仍绿，说明那条守卫是空转的——脚本会直接报失败。

## 五、线上状态

| 项 | 值 |
|---|---|
| 仓库 | https://github.com/dengmeiluan/spring-starter-integration-platform |
| 在线演示 | https://dengmeiluan.github.io/spring-starter-integration-platform/ |
| 提交 / 文件 | 1 / 1170 |
| 许可 | Apache-2.0 |
| topics | 20 |
| CI | 最近两次均全绿 |

## 六、仍然未验证的（诚实清单）

| 项 | 为什么 |
|---|---|
| 真实后端故障的多样形态 | 只模拟了「所有接口 500 / 504 / 超时 / 部分失败」四种，真实环境的慢响应、间歇性失败未覆盖 |
| 移动端（<768） | 设计上不承诺移动端；768 平板竖屏已修复并纳入常规验证 |
| **主观审美** | 上面所有指标都是我自己定的。**好不好看、够不够大气，得人看过说了算** |

## 七、这一版的视觉主张

**克制派：大留白 + 字阶秩序 + 单一品牌色。**

不靠渐变、投影、圆角卡片显高级——那些是模板语言。靠三件事：

1. **留白分区**：段落之间 32–40px，让分组靠距离说话而不是靠 1px 线；
2. **字阶成比例**：7 级（11→40px），每级职责明确，不出现「11.5px」这种凑数值；
3. **一个品牌色**：墨绿 `#0b6b5f`，**只用于可操作与当前态**，绝不做装饰。

读数带是页面唯一的大号元素：**40px 细体（300 字重）**——粗体大数字是仪表盘套路，
细体才有「读数」的冷静感。

详见 [DESIGN-SYSTEM.md](DESIGN-SYSTEM.md)。
