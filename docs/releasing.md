# 发布流程（初版 · 滚动更新）

`spring-starter-integration-platform` 只有一条公开发布线：**「初版（滚动更新）」**。版本号按 `x.y.z.RELEASE` 递增，但公开仓库始终只保留**一个初版提交、一个标签和一个滚动更新的 Release**；每次发布直接覆盖旧内容，不追加历史 commit / tag / release 噪音。

## 发布前检查

1. `master` 在 GitHub Actions CI 中全部 10 项作业全绿（Backend 5,574 单测 / Console 2,631 契约 + Vitest + Knip / Reachability 240 + 一致性 6 + 无障碍 11 / Jar Contract / Demo Host 真机拉起 / MCP Parity / Windows·Linux·macOS-15 三端 SEA 可执行文件 / 产物卫生）。
2. `CHANGELOG.md` 与 [`docs/release-body.md`](./release-body.md) 的「初版（滚动更新）」条目已同步到当前版本，且通过自检：
   ```bash
   cd infrastructure-spring-boot-starter/console
   npm run check:release-body
   ```
3. 以下 5 处版本号严格一致（Maven 用 `x.y.z.RELEASE`，npm 包用对应 semver `x.y.z`）：
   - `infrastructure-spring-boot-starter/pom.xml`
   - `infrastructure-demo-host/pom.xml`
   - `CITATION.cff`
   - `infrastructure-spring-boot-starter/console/package.json`
   - `infrastructure-spring-boot-starter/mcp/package.json`
4. 本地通过 `-P release` 供应链档案构建与库 JAR 契约核验：
   ```bash
   cd infrastructure-spring-boot-starter/console && npm ci && npm run build
   cd .. && mvn -B -P release clean verify -DskipTests -Dconsole.build.skip=true
   jar tf target/infrastructure-spring-boot-starter-3.0.0.RELEASE.jar | grep -c "BOOT-INF/"   # 必须为 0
   ```
   确认 `target/` 同时产出主库 JAR、`-sources.jar`、`-javadoc.jar` 与 CycloneDX SBOM（`infrastructure-spring-boot-starter-sbom.json`）。
5. 仓库卫生门禁清零：无内部生产 IP、无公司私有域名硬编码、无凭据/截图/归档文件入库。

## 覆盖式推送（单一初版提交 + 单一标签）

```bash
# 1. 把干净工作树压成唯一一个「初版」提交（保留完整工作树，不携带过程历史）
git checkout --orphan initial
git add -A
git commit -m "初版：spring-starter-integration-platform 3.0.0.RELEASE（滚动更新）"
git branch -M master

# 2. 强制覆盖公开分支 master
git push --force origin master

# 3. 单一标签指向同一个初版提交（必须等于 v + starter pom 版本，否则 release.yml 拒发）
git tag -f -a v3.0.0.RELEASE -m "spring-starter-integration-platform 初版（滚动更新）"
git push --force origin refs/tags/v3.0.0.RELEASE
```

触发 `.github/workflows/release.yml` 后，流水线自动完成：
- 校验 `v<pom.version>` 标签与 5 处版本号完全一致；
- 校验 [`docs/release-body.md`](./release-body.md) 标题、首段版本与指纹；
- 以 `-P release` 构建主库 JAR、`-sources.jar`、`-javadoc.jar`、CycloneDX SBOM 并发布至 **GitHub Packages**（Maven，幂等探测防重复 409）；
- 在 Windows / Linux / macOS-15 三端构建并端到端自检单文件 MCP stdio 桥可执行文件；
- 公开仓库自动附加 `actions/attest-build-provenance@v2` 构建溯源证明；
- 直接刷新唯一滚动 Release 资产与 `SHA256SUMS`，回读校验非草稿状态、标题与正文指纹；
- **自动清理历史旧 Release 与远程旧标签**，保持仓库恒为单提交 / 单标签 / 单 Release。

## Release 正文与资产

- 正文以 [`docs/release-body.md`](./release-body.md) 为唯一事实源，Release 标题固定为 `spring-starter-integration-platform · 初版（滚动更新）`。
- 在线演示站由 `.github/workflows/pages.yml` 自动构建零后端静态演示并部署至 GitHub Pages（仓库设为 Public 后自动生效）。

| 发行资产 | 说明 |
|---|---|
| `infrastructure-spring-boot-starter-<version>.jar` | 可嵌入 Spring Boot 3.4 Starter 库 JAR（含内嵌 React 19 控制台，`BOOT-INF=0`） |
| `infrastructure-spring-boot-starter-<version>-sources.jar` | 源码包 |
| `infrastructure-spring-boot-starter-<version>-javadoc.jar` | Javadoc API 文档包 |
| `infrastructure-spring-boot-starter-sbom.json` | CycloneDX 1.6 SBOM 软件物料清单 |
| `infra-mcp-windows-x64.exe` | Windows x64 单文件 MCP stdio 桥 |
| `infra-mcp-linux-x64` | Linux x64 单文件 MCP stdio 桥 |
| `infra-mcp-darwin-arm64` | macOS Apple Silicon（ad-hoc 签名）单文件 MCP stdio 桥 |
| `SHA256SUMS` | 全部发行资产的 SHA-256 校验和 |

## 回滚

- **代码问题**：修复并验证 CI 全绿后，重新执行覆盖式推送与打标，不追加补丁历史。
- **安全问题**：按 [`SECURITY.md`](../SECURITY.md) 响应，修复覆盖发布后再公开披露。
