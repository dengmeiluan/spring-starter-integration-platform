## 变更说明

<!-- 说明为什么改、影响哪个 starter / 哪块能力。关联 issue 如 #123。 -->

## 自检清单

- [ ] `cd <starter-目录> && mvn -o clean test` 通过（改动后端时）
- [ ] `cd <starter>/console && node --test tests/*.test.ts` 通过（改动 console 时）
- [ ] `cd <starter>/mcp && node --test tests/toolContract.test.mjs` 通过（改动 MCP 工具面时）
- [ ] 核字节：`unzip -l target/<artifactId>-<version>.jar | grep -c BOOT-INF/` = **0**
- [ ] 契约测试双锁 + 元验证（新增断言先回退被测代码确认变红）
- [ ] 未提交截图/日志/压缩包/凭据（pre-commit 钩子会拦）
- [ ] MCP 工具面变更时同步 `docs/MCP.md` 与 `mcp/tests/toolContract.test.mjs`
