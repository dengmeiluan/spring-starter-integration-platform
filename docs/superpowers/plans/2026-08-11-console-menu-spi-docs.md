# Console 菜单 SPI 细粒度授权 + 接入文档入口 + 宿主主题跟随 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把 ES Console 的 12 组 53 页菜单结构以 `es-console-pages.json` 唯一事实源注册进宿主 RBAC（页面级授权落到后端 API 拦截），顶栏新增自带版本号的接入文档抽屉，并支持宿主明暗主题经 URL 参数 + postMessage 双通道跟随；随 es-rebuild-spring-boot-starter **2.5.0.RELEASE** 发布。

**Architecture:** 契约文件 `META-INF/es-console-pages.json` 三端共用——Java `ConsolePageCatalog`（最长前缀+段边界匹配，拦截器页面门先于角色门）/ console 前端（构建期 import 派生 `NAV_GROUPS`/`NAV_ITEMS`，导航过滤+路由守卫）/ quotehub 注册器（读 catalog 幂等写 sys_menu：12 目录 type=0 + 53 按钮 type=2 perms=`ops:es-console:page:{key}`）。`ConsolePrincipal` 新增 `grantedPages` 三态（null=不启用 / 空集=全拒 / 非空=白名单）。主题跟随经 `?hostTheme=` 首屏防闪 + `es-console-host-theme` 消息热切，`settings.theme` 新增第四档 `host`。

**Tech Stack:** Java 8 + Spring Boot 2.x（JUnit 4.13.2，无 mockito——servlet 桩用 JDK 动态代理）/ Vue 3 + pinia + vue-router 4 + naive-ui + vitest 4（happy-dom）/ quotehub 侧 Spring Boot + MyBatis + JUnit 5 + Mockito / React + antd。

**Spec:** `docs/superpowers/specs/2026-08-11-console-menu-spi-docs-design.md`（已获批准，2026-08-11 验证闭环）

---

## 执行前必读（环境纪律）

1. **仓根没有 pom，所有 mvn 命令必须 `cd es-rebuild-spring-boot-starter` 后执行**（AGENTS.md 硬约束）。前端命令在 `es-rebuild-spring-boot-starter/console` 内执行。quotehub 命令在 `d:\idea_project\quotehub\backend` / `frontend` 内执行。
2. 本机 PowerShell 5.1：不支持 `&&`，用 `;` 连接命令。
3. 本地 Maven 仓是 `D:\mvn_repository`（不是 `~/.m2/repository`）。
4. starter 测试栈是 **JUnit 4 + spring-boot-test（无 spring-test mockweb、无 mockito）**——servlet 请求/响应桩用本计划 Task 3 给出的 JDK 动态代理工具方法，不要引入新测试依赖。
5. starter 版本形态必须 `x.y.z.RELEASE`；`spring-boot-maven-plugin` 的 `<skip>true</skip>` 不许删。
6. 每完成一个 Task 立即按该 Task 末尾的 commit 步骤提交（当前分支直提，与既往一致）。

## 文件结构总览

**starter 后端（Java）**
- 新建 `es-rebuild-spring-boot-starter/src/main/resources/META-INF/es-console-pages.json` — 页面契约唯一事实源
- 新建 `es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/auth/ConsolePageCatalog.java` — 契约加载 + 最长前缀匹配
- 修改 `es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/auth/ConsolePrincipal.java` — +grantedPages
- 修改 `es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/auth/ConsoleAuthInterceptor.java` — 页面门
- 修改 `es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/auth/ConsoleAuthController.java` — me 输出 grantedPages/pages
- 修改 `es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/config/EsRebuildProperties.java` — +Console.PageAuth
- 修改 `es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/config/EsRebuildAutoConfiguration.java` — catalog bean + 装配传参
- 新建测试 `src/test/java/com/innodealing/es/rebuild/auth/ConsolePageCatalogTest.java`、`ConsolePrincipalTest.java`、`ConsoleAuthInterceptorPageAuthTest.java`、`ConsoleAuthControllerMeTest.java`

**console 前端（Vue）**
- 修改 `console/vite.config.ts`、`console/vitest.config.ts` — define `__STARTER_VERSION__`
- 新建 `console/src/env.d.ts`
- 修改 `console/src/router.ts` — 从 JSON 派生导航 + Forbidden 路由 + 守卫
- 修改 `console/src/stores/auth.ts` — grantedPages
- 修改 `console/src/components/SideNav.vue` — 导航过滤
- 新建 `console/src/views/ForbiddenView.vue`
- 修改 `console/src/App.vue` — host-theme 消息 + probe 后路由复核
- 修改 `console/src/stores/app.ts` — theme 第四档 host
- 修改 `console/index.html` — hostTheme 首屏防闪
- 修改 `console/src/components/TopBar.vue` — host 图标 + 接入文档按钮
- 新建 `console/src/data/integrationGuide.ts`、`console/src/components/IntegrationGuide.vue`
- 新建测试 `console/src/__tests__/pagesContract.spec.ts`、`pageAccess.spec.ts`、`components/__tests__/integrationGuide.spec.ts`、`stores/__tests__/hostTheme.spec.ts`

**quotehub 宿主（`d:\idea_project\quotehub`）**
- 修改 `backend/pom.xml` — es-rebuild 2.4.0→2.5.0.RELEASE
- 修改 `backend/src/main/java/com/quotehub/admin/config/EsConsoleMenuInitializer.java` — catalog 驱动的目录+按钮注册
- 修改 `backend/src/main/java/com/quotehub/admin/security/EsConsoleAuthDelegate.java` — grantedPages 提取
- 修改 `frontend/src/theme/ThemeProvider.tsx` — export DARK_THEMES
- 修改 `frontend/src/pages/operations/EsConsolePage.tsx` — hostTheme URL 参数 + 热切推送
- 新建测试 `backend/src/test/java/com/quotehub/admin/config/EsConsoleMenuInitializerTest.java`、`backend/src/test/java/com/quotehub/admin/security/EsConsoleAuthDelegatePagesTest.java`

---

## apiPrefixes 归属裁决（Task 1 的契约依据，已逐端点双向对账）

**共享端点**（不进任何页面 apiPrefixes，维持现有三档角色拦截，页面级不查）：

- 全局引导：`/internal/es/index/keys`、`/internal/es/index/health`、`/internal/es/index/cluster/indices`、`/internal/es/index/cluster/health`、`/internal/es/index/cluster/raw`（app store 版本探测 `api.raw('GET','/')` 全局用）
- 鉴权与首连：`/internal/es/index/auth/login`、`/auth/me`、`/auth/change-password`、`/internal/es/index/setup/**`
- client 模式端点：`/internal/es/index/desired-state`（+.html）
- 多页共用只读：`/cluster/query`（search+indices）、`/cluster/search-dsl`、`/cluster/search-raw`（rank 三页+useTermsSuggest）、`/cluster/profile`（search+profile-flame）、`/cluster/explain-doc`（rank-debug 等）、`/cluster/shards`（indices+topology+cluster-map）、`/cluster/aliases`（aliases+indices）、`/cluster/analyze`（analyze+analyzer-lab）、`/cluster/scripts*`（search-templates+painless-lab）、`/cluster/tasks`+`/cluster/task-detail`（tasks+task-tree）、`/cluster/nodes-stats-brief`（cluster-map+liveMonitor+CmdPalette）、`/cluster/templates`（GET）、`/cluster/ilm/policies`（ilm+lifecycle）、`/cluster/mapping-detail`、`/cluster/index-settings`(GET)
- 多页共用写（角色档已兜住，单属会打断兄弟页）：`/cluster/doc`(GET/POST)、`/cluster/doc/update`、`/cluster/delete-by-id`、`/cluster/update-document`、`/cluster/update-partial`、`/cluster/delete-by-query`、`/cluster/index-settings/update`、`/cluster/analysis-settings`、`/cluster/reload-analyzers`
- 连接档案与护栏：`/internal/es/index/clusters/**`（顶栏切换器全局）、`/internal/es/index/insight/**`（R39 跨页内嵌）

**段边界匹配规则**（防误吞）：前缀不以 `/` 结尾时，仅当路径「等于前缀」或「以 前缀+`/` 开头」算命中——`/cluster/nodes-stats`（diag 页）不会吞掉共享的 `/cluster/nodes-stats-brief`。带尾斜杠前缀（`/cluster/pit/`）纯 startsWith。

---

### Task 1: 页面契约 es-console-pages.json + ConsolePageCatalog（starter）

**Files:**
- Create: `es-rebuild-spring-boot-starter/src/main/resources/META-INF/es-console-pages.json`
- Create: `es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/auth/ConsolePageCatalog.java`
- Test: `es-rebuild-spring-boot-starter/src/test/java/com/innodealing/es/rebuild/auth/ConsolePageCatalogTest.java`

- [ ] **Step 1: 写失败测试**（此时 ConsolePageCatalog 不存在，编译失败即红）

```java
package com.innodealing.es.rebuild.auth;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * 2.5.0 菜单 SPI：页面契约是 Java 拦截 / console 前端 / 宿主菜单注册三端的唯一事实源，
 * 本类钉死它的结构（12 组 53 页、key 唯一）与匹配语义（最长前缀 + 段边界）。
 */
public class ConsolePageCatalogTest {

    private final ConsolePageCatalog catalog = ConsolePageCatalog.load();

    @Test
    public void 契约加载_12组53页() {
        assertEquals(12, catalog.getGroups().size());
        assertEquals(53, catalog.getPages().size());
    }

    @Test
    public void 页面key全唯一且分组按sort升序() {
        Set<String> keys = new HashSet<>();
        for (ConsolePageCatalog.Page p : catalog.getPages()) {
            assertTrue("页面 key 重复: " + p.getKey(), keys.add(p.getKey()));
        }
        int prev = Integer.MIN_VALUE;
        for (ConsolePageCatalog.Group g : catalog.getGroups()) {
            assertTrue("分组 sort 必须升序", g.getSort() > prev);
            prev = g.getSort();
        }
    }

    @Test
    public void 每组页面数合计53_core6_rank6() {
        int sum = 0;
        for (ConsolePageCatalog.Group g : catalog.getGroups()) {
            sum += catalog.pagesOf(g.getId()).size();
        }
        assertEquals(53, sum);
        assertEquals(6, catalog.pagesOf("core").size());
        assertEquals(6, catalog.pagesOf("rank").size());
        assertEquals(3, catalog.pagesOf("devx").size());
    }

    @Test
    public void pageOf_精确命中页面专属端点() {
        assertEquals("adhoc-rebuild", catalog.pageOf("/internal/es/index/adhoc-rebuild/prepare").getKey());
        assertEquals("adhoc-rebuild", catalog.pageOf("/internal/es/index/adhoc-rebuild").getKey());
        assertEquals("xmigrate", catalog.pageOf("/internal/es/xmigrate/jobs").getKey());
        assertEquals("security", catalog.pageOf("/internal/es/index/auth/users").getKey());
        assertEquals("security", catalog.pageOf("/internal/es/index/auth/users/upsert").getKey());
        assertEquals("security", catalog.pageOf("/internal/es/index/auth/ops-audit").getKey());
        assertEquals("indices", catalog.pageOf("/internal/es/index/status").getKey());
        assertEquals("indices", catalog.pageOf("/internal/es/index/cluster/delete-index").getKey());
        assertEquals("optimizer", catalog.pageOf("/internal/es/index/cluster/force-merge").getKey());
        assertEquals("overview", catalog.pageOf("/internal/es/index/overview").getKey());
    }

    @Test
    public void pageOf_共享端点返回null() {
        assertNull(catalog.pageOf("/internal/es/index/auth/me"));
        assertNull(catalog.pageOf("/internal/es/index/auth/login"));
        assertNull(catalog.pageOf("/internal/es/index/auth/change-password"));
        assertNull(catalog.pageOf("/internal/es/index/setup/status"));
        assertNull(catalog.pageOf("/internal/es/index/keys"));
        assertNull(catalog.pageOf("/internal/es/index/health"));
        assertNull(catalog.pageOf("/internal/es/index/cluster/indices"));
        assertNull(catalog.pageOf("/internal/es/index/cluster/health"));
        assertNull(catalog.pageOf("/internal/es/index/cluster/raw"));
        assertNull(catalog.pageOf("/internal/es/index/cluster/query"));
        assertNull(catalog.pageOf("/internal/es/index/cluster/tasks"));
        assertNull(catalog.pageOf("/internal/es/index/cluster/task-detail"));
        assertNull(catalog.pageOf("/internal/es/index/cluster/templates"));
        assertNull(catalog.pageOf("/internal/es/index/cluster/shards"));
        assertNull(catalog.pageOf("/internal/es/index/clusters"));
        assertNull(catalog.pageOf("/internal/es/index/clusters/save"));
        assertNull(catalog.pageOf("/internal/es/index/insight/settings-impact"));
        assertNull(catalog.pageOf("/internal/es/index/desired-state"));
        assertNull(catalog.pageOf("/internal/es/index/cluster/doc"));
        assertNull(catalog.pageOf("/internal/es/index/cluster/delete-by-query"));
    }

    @Test
    public void pageOf_段边界不误吞() {
        // nodes-stats-brief 是共享端点（liveMonitor/CmdPalette 全局用），不得被 diag 页前缀 /nodes-stats 吞掉
        assertNull(catalog.pageOf("/internal/es/index/cluster/nodes-stats-brief"));
        assertEquals("diag", catalog.pageOf("/internal/es/index/cluster/nodes-stats").getKey());
        // rebuild-empty 属 indices 页（契约显式列了），且 /rebuild 前缀不得吞 /rebuildx 这类词
        assertEquals("indices", catalog.pageOf("/internal/es/index/rebuild-empty").getKey());
        assertNull(catalog.pageOf("/internal/es/index/rebuildx"));
    }

    @Test
    public void pageOf_尾斜杠前缀纯startsWith() {
        assertEquals("search", catalog.pageOf("/internal/es/index/cluster/pit/open").getKey());
        assertEquals("search", catalog.pageOf("/internal/es/index/cluster/pit/close").getKey());
        assertEquals("snapshots", catalog.pageOf("/internal/es/index/cluster/snapshot/repos").getKey());
        assertEquals("snapshots", catalog.pageOf("/internal/es/index/cluster/snapshot/status").getKey());
        assertEquals("slm", catalog.pageOf("/internal/es/index/cluster/slm/policies").getKey());
    }

    @Test
    public void pageOf_同族前缀各归其页() {
        assertEquals("cluster-settings", catalog.pageOf("/internal/es/index/cluster/settings").getKey());
        assertEquals("cluster-settings", catalog.pageOf("/internal/es/index/cluster/settings/put").getKey());
        assertEquals("mapping", catalog.pageOf("/internal/es/index/cluster/index-settings-defaults").getKey());
        assertEquals("ilm", catalog.pageOf("/internal/es/index/cluster/ilm/explain").getKey());
        assertNull(catalog.pageOf("/internal/es/index/cluster/ilm/policies")); // ilm+lifecycle 共用 → 共享
        assertEquals("lifecycle", catalog.pageOf("/internal/es/index/cluster/ilm/move").getKey());
        assertEquals("templates", catalog.pageOf("/internal/es/index/cluster/templates/put").getKey());
    }

    /** 反向对照：契约缺 key 重复时 load 必须拒载（否则上面的全量断言可能因恒真校验而无意义）。 */
    @Test
    public void 非法契约_重复key_拒载() {
        String bad = "{\"version\":1,\"groups\":[{\"id\":\"g\",\"name\":\"G\",\"sort\":1}],"
                + "\"pages\":["
                + "{\"key\":\"a\",\"name\":\"A\",\"group\":\"g\",\"route\":\"/a\",\"icon\":\"I\",\"hotkey\":\"\",\"apiPrefixes\":[],\"minVer\":null},"
                + "{\"key\":\"a\",\"name\":\"A2\",\"group\":\"g\",\"route\":\"/a2\",\"icon\":\"I\",\"hotkey\":\"\",\"apiPrefixes\":[],\"minVer\":null}]}";
        try {
            ConsolePageCatalog.parse(new ByteArrayInputStream(bad.getBytes(StandardCharsets.UTF_8)));
            fail("重复 key 必须拒载");
        } catch (IllegalStateException expected) {
            assertTrue(expected.getMessage().contains("重复"));
        }
    }

    /** 反向对照：页面引用不存在的分组必须拒载。 */
    @Test
    public void 非法契约_悬空分组_拒载() {
        String bad = "{\"version\":1,\"groups\":[{\"id\":\"g\",\"name\":\"G\",\"sort\":1}],"
                + "\"pages\":[{\"key\":\"a\",\"name\":\"A\",\"group\":\"nope\",\"route\":\"/a\",\"icon\":\"I\",\"hotkey\":\"\",\"apiPrefixes\":[],\"minVer\":null}]}";
        try {
            ConsolePageCatalog.parse(new ByteArrayInputStream(bad.getBytes(StandardCharsets.UTF_8)));
            fail("悬空分组必须拒载");
        } catch (IllegalStateException expected) {
            // 通过
        }
    }
}
```

- [ ] **Step 2: 跑测试确认红（编译错误：类不存在）**

Run: `cd es-rebuild-spring-boot-starter; mvn -o test -Dtest=ConsolePageCatalogTest`
Expected: FAIL（`ConsolePageCatalog cannot be resolved` 编译错误）

- [ ] **Step 3: 写契约 JSON**（`src/main/resources/META-INF/es-console-pages.json`，53 页全量，与 router.ts 现有 NAV_ITEMS 逐字段对应）

```json
{
  "version": 1,
  "groups": [
    { "id": "core", "name": "总览与工作台", "sort": 1 },
    { "id": "search", "name": "查询与检索", "sort": 2 },
    { "id": "index", "name": "索引结构", "sort": 3 },
    { "id": "quality", "name": "模板与配置质量", "sort": 4 },
    { "id": "data", "name": "文档与数据", "sort": 5 },
    { "id": "text", "name": "分词与文本", "sort": 6 },
    { "id": "rank", "name": "相关性实验室", "sort": 7 },
    { "id": "rebuild", "name": "重建与迁移", "sort": 8 },
    { "id": "protect", "name": "备份与生命周期", "sort": 9 },
    { "id": "health", "name": "健康与诊断", "sort": 10 },
    { "id": "cluster", "name": "集群管理", "sort": 11 },
    { "id": "devx", "name": "开发者工具", "sort": 12 }
  ],
  "pages": [
    { "key": "overview", "name": "概览", "group": "core", "route": "/overview", "icon": "LayoutDashboard", "hotkey": "1", "apiPrefixes": ["/internal/es/index/overview"], "minVer": null },
    { "key": "indices", "name": "索引工作区", "group": "core", "route": "/indices", "icon": "Boxes", "hotkey": "gg", "apiPrefixes": ["/internal/es/index/inspect", "/internal/es/index/query", "/internal/es/index/status", "/internal/es/index/progress", "/internal/es/index/rebuild", "/internal/es/index/rebuild-empty", "/internal/es/index/force-merge", "/internal/es/index/replicas", "/internal/es/index/cluster/inspect", "/internal/es/index/cluster/delete-index"], "minVer": null },
    { "key": "workspace", "name": "工作台", "group": "core", "route": "/workspace", "icon": "LayoutGrid", "hotkey": "h", "apiPrefixes": [], "minVer": null },
    { "key": "live", "name": "实时大屏", "group": "core", "route": "/live", "icon": "MonitorSpeaker", "hotkey": "", "apiPrefixes": [], "minVer": null },
    { "key": "favorites", "name": "收藏夹", "group": "core", "route": "/favorites", "icon": "Star", "hotkey": "b", "apiPrefixes": [], "minVer": null },
    { "key": "security", "name": "安全中心", "group": "core", "route": "/security", "icon": "ShieldCheck", "hotkey": "", "apiPrefixes": ["/internal/es/index/auth/users", "/internal/es/index/auth/ops-audit"], "minVer": null },
    { "key": "search", "name": "查询工作台", "group": "search", "route": "/search", "icon": "TerminalSquare", "hotkey": "2", "apiPrefixes": ["/internal/es/index/cluster/sql", "/internal/es/index/cluster/count", "/internal/es/index/cluster/lucene-search", "/internal/es/index/cluster/resolve-schema", "/internal/es/index/cluster/pit/"], "minVer": null },
    { "key": "search-templates", "name": "搜索模板中心", "group": "search", "route": "/search-templates", "icon": "LayoutTemplate", "hotkey": "", "apiPrefixes": ["/internal/es/index/cluster/render-template", "/internal/es/index/cluster/search-template"], "minVer": null },
    { "key": "browser", "name": "数据浏览器", "group": "search", "route": "/browser", "icon": "Database", "hotkey": "4", "apiPrefixes": [], "minVer": null },
    { "key": "mapping", "name": "Mapping", "group": "index", "route": "/mapping", "icon": "Braces", "hotkey": "3", "apiPrefixes": ["/internal/es/index/cluster/put-mapping", "/internal/es/index/cluster/update-settings", "/internal/es/index/cluster/index-settings-defaults"], "minVer": null },
    { "key": "mapping-designer", "name": "Mapping 设计器", "group": "index", "route": "/mapping-designer", "icon": "FolderTree", "hotkey": "", "apiPrefixes": ["/internal/es/index/cluster/mapping-put"], "minVer": null },
    { "key": "index-settings", "name": "热Setting", "group": "index", "route": "/index-settings", "icon": "Sliders", "hotkey": "k", "apiPrefixes": [], "minVer": null },
    { "key": "aliases", "name": "别名管控", "group": "index", "route": "/aliases", "icon": "Link2", "hotkey": "l", "apiPrefixes": ["/internal/es/index/cluster/alias-actions"], "minVer": null },
    { "key": "system", "name": "系统索引", "group": "index", "route": "/system", "icon": "Settings2", "hotkey": "0", "apiPrefixes": ["/internal/es/index/system-inspect", "/internal/es/index/system-query"], "minVer": null },
    { "key": "templates", "name": "索引模板", "group": "quality", "route": "/templates", "icon": "FileCode2", "hotkey": "e", "apiPrefixes": ["/internal/es/index/cluster/templates/put", "/internal/es/index/cluster/templates/delete"], "minVer": null },
    { "key": "templates-gallery", "name": "模板画廊", "group": "quality", "route": "/templates-gallery", "icon": "BookOpen", "hotkey": "w", "apiPrefixes": [], "minVer": null },
    { "key": "config-validator", "name": "配置校验器", "group": "quality", "route": "/config-validator", "icon": "ShieldCheck", "hotkey": "", "apiPrefixes": ["/internal/es/index/config-lab/validate", "/internal/es/index/cluster/create-index"], "minVer": null },
    { "key": "config-drift", "name": "配置漂移", "group": "quality", "route": "/config-drift", "icon": "GitCompareArrows", "hotkey": "", "apiPrefixes": ["/internal/es/index/config-lab/drift"], "minVer": null },
    { "key": "optimizer", "name": "优化向导", "group": "quality", "route": "/optimizer", "icon": "Wand2", "hotkey": "z", "apiPrefixes": ["/internal/es/index/cluster/force-merge"], "minVer": null },
    { "key": "bulk", "name": "Bulk 编辑", "group": "data", "route": "/bulk", "icon": "Rows3", "hotkey": "m", "apiPrefixes": ["/internal/es/index/cluster/bulk"], "minVer": null },
    { "key": "update-by-query", "name": "UpdateByQuery", "group": "data", "route": "/update-by-query", "icon": "Pencil", "hotkey": "o", "apiPrefixes": ["/internal/es/index/cluster/update-by-query"], "minVer": null },
    { "key": "doc-diff", "name": "文档 Diff", "group": "data", "route": "/doc-diff", "icon": "FileCode2", "hotkey": "d", "apiPrefixes": [], "minVer": null },
    { "key": "analyze", "name": "分词验证", "group": "text", "route": "/analyze", "icon": "FlaskConical", "hotkey": "a", "apiPrefixes": [], "minVer": null },
    { "key": "analyzer-lab", "name": "分词实验室", "group": "text", "route": "/analyzer-lab", "icon": "FlaskConical", "hotkey": "", "apiPrefixes": [], "minVer": null },
    { "key": "synonyms", "name": "同义词字典", "group": "text", "route": "/synonyms", "icon": "BookText", "hotkey": "", "apiPrefixes": ["/internal/es/index/cluster/synonyms-upsert"], "minVer": null },
    { "key": "analysis-settings", "name": "Analysis 全景", "group": "text", "route": "/analysis-settings", "icon": "Sliders", "hotkey": "", "apiPrefixes": ["/internal/es/index/cluster/analysis-update"], "minVer": null },
    { "key": "score-explain", "name": "打分解剖", "group": "rank", "route": "/score-explain", "icon": "Microscope", "hotkey": "", "apiPrefixes": [], "minVer": null },
    { "key": "rank-debug", "name": "排名侦探", "group": "rank", "route": "/rank-debug", "icon": "SearchCheck", "hotkey": "", "apiPrefixes": [], "minVer": null },
    { "key": "boost-tuner", "name": "Boost 调参沙盒", "group": "rank", "route": "/boost-tuner", "icon": "SlidersHorizontal", "hotkey": "", "apiPrefixes": [], "minVer": null },
    { "key": "match-matrix", "name": "子句命中矩阵", "group": "rank", "route": "/match-matrix", "icon": "Grid3x3", "hotkey": "", "apiPrefixes": [], "minVer": null },
    { "key": "query-xray", "name": "查询 X 光", "group": "rank", "route": "/query-xray", "icon": "ScanSearch", "hotkey": "", "apiPrefixes": ["/internal/es/index/cluster/validate-query", "/internal/es/index/cluster/term-vectors"], "minVer": null },
    { "key": "profile-flame", "name": "Profile 火焰图", "group": "rank", "route": "/profile-flame", "icon": "Flame", "hotkey": "", "apiPrefixes": [], "minVer": null },
    { "key": "adhoc-rebuild", "name": "托管重建", "group": "rebuild", "route": "/adhoc-rebuild", "icon": "Hammer", "hotkey": "", "apiPrefixes": ["/internal/es/index/adhoc-rebuild", "/internal/es/index/cluster/date-forms"], "minVer": null },
    { "key": "xmigrate", "name": "跨集群迁移", "group": "rebuild", "route": "/xmigrate", "icon": "Rocket", "hotkey": "9", "apiPrefixes": ["/internal/es/xmigrate"], "minVer": null },
    { "key": "reindex-advanced", "name": "Reindex高级", "group": "rebuild", "route": "/reindex-advanced", "icon": "Wand2", "hotkey": "x", "apiPrefixes": ["/internal/es/index/cluster/reindex-advanced"], "minVer": null },
    { "key": "reindex-preview", "name": "Reindex预估", "group": "rebuild", "route": "/reindex-preview", "icon": "Calculator", "hotkey": "y", "apiPrefixes": ["/internal/es/index/cluster/reindex-preview"], "minVer": null },
    { "key": "snapshots", "name": "快照", "group": "protect", "route": "/snapshots", "icon": "Camera", "hotkey": "n", "apiPrefixes": ["/internal/es/index/cluster/snapshot/"], "minVer": null },
    { "key": "slm", "name": "SLM 快照策略", "group": "protect", "route": "/slm", "icon": "ShieldCheck", "hotkey": "q", "apiPrefixes": ["/internal/es/index/cluster/slm/"], "minVer": "7.4" },
    { "key": "ilm", "name": "ILM", "group": "protect", "route": "/ilm", "icon": "Recycle", "hotkey": "i", "apiPrefixes": ["/internal/es/index/cluster/ilm/explain"], "minVer": "6.6" },
    { "key": "lifecycle", "name": "生命周期", "group": "protect", "route": "/lifecycle", "icon": "Layers", "hotkey": "", "apiPrefixes": ["/internal/es/index/cluster/ilm/move", "/internal/es/index/cluster/ilm/start", "/internal/es/index/cluster/ilm/stop", "/internal/es/index/cluster/ilm/status", "/internal/es/index/cluster/rollover"], "minVer": null },
    { "key": "diag", "name": "诊断", "group": "health", "route": "/diag", "icon": "Stethoscope", "hotkey": "8", "apiPrefixes": ["/internal/es/index/cluster/allocation-explain", "/internal/es/index/cluster/hot-threads", "/internal/es/index/cluster/pending-tasks", "/internal/es/index/cluster/nodes-stats"], "minVer": null },
    { "key": "health-report", "name": "一键体检", "group": "health", "route": "/health-report", "icon": "HeartPulse", "hotkey": "v", "apiPrefixes": ["/internal/es/index/cluster/health-report"], "minVer": null },
    { "key": "topology", "name": "拓扑", "group": "health", "route": "/topology", "icon": "Network", "hotkey": "c", "apiPrefixes": [], "minVer": null },
    { "key": "cluster-map", "name": "集群拓扑图", "group": "health", "route": "/cluster-map", "icon": "Network", "hotkey": "", "apiPrefixes": [], "minVer": null },
    { "key": "watcher", "name": "Watcher 告警", "group": "health", "route": "/watcher", "icon": "BellRing", "hotkey": "u", "apiPrefixes": ["/internal/es/index/cluster/watcher"], "minVer": null },
    { "key": "tasks", "name": "任务", "group": "cluster", "route": "/tasks", "icon": "ListTodo", "hotkey": "t", "apiPrefixes": [], "minVer": null },
    { "key": "task-tree", "name": "任务树", "group": "cluster", "route": "/task-tree", "icon": "GitBranch", "hotkey": "j", "apiPrefixes": [], "minVer": null },
    { "key": "cluster-settings", "name": "集群设置", "group": "cluster", "route": "/cluster-settings", "icon": "GaugeCircle", "hotkey": "f", "apiPrefixes": ["/internal/es/index/cluster/settings"], "minVer": null },
    { "key": "plugins", "name": "插件矩阵", "group": "cluster", "route": "/plugins", "icon": "PackageOpen", "hotkey": "", "apiPrefixes": ["/internal/es/index/cluster/plugins"], "minVer": null },
    { "key": "remote-clusters", "name": "远程集群", "group": "cluster", "route": "/remote-clusters", "icon": "Network", "hotkey": "r", "apiPrefixes": ["/internal/es/index/cluster/remote-clusters"], "minVer": null },
    { "key": "rest", "name": "REST 直连", "group": "devx", "route": "/rest", "icon": "Zap", "hotkey": "5", "apiPrefixes": [], "minVer": null },
    { "key": "devtools", "name": "Dev Tools", "group": "devx", "route": "/devtools", "icon": "TerminalSquare", "hotkey": "", "apiPrefixes": [], "minVer": null },
    { "key": "painless-lab", "name": "Painless 沙盒", "group": "devx", "route": "/painless-lab", "icon": "FlaskConical", "hotkey": "", "apiPrefixes": ["/internal/es/index/cluster/painless/execute"], "minVer": "6.3" }
  ]
}
```

- [ ] **Step 4: 写 ConsolePageCatalog**

```java
package com.innodealing.es.rebuild.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 控制台页面目录（2.5.0 菜单 SPI）：页面契约 {@code META-INF/es-console-pages.json} 的 Java 侧读取口。
 *
 * <p>契约是<b>唯一事实源</b>：console 前端导航（构建期 import 派生）、后端页面级拦截（本类）、
 * 宿主菜单注册器（如 quotehub 经 classpath 直读）三端共用，结构性消灭漂移。</p>
 *
 * <p>契约不可或缺：加载/解析/校验任一失败即抛 {@link IllegalStateException}（启动 fail-fast），
 * 不许静默降级为空目录——那会让页面级授权「看起来像开了其实什么都没拦」。</p>
 *
 * @author aicoding
 */
public class ConsolePageCatalog {

    /** 契约资源路径（classpath 相对）。 */
    public static final String RESOURCE = "META-INF/es-console-pages.json";

    private final List<Group> groups;
    private final List<Page> pages;

    private ConsolePageCatalog(List<Group> groups, List<Page> pages) {
        this.groups = Collections.unmodifiableList(groups);
        this.pages = Collections.unmodifiableList(pages);
    }

    /** 从当前线程 context ClassLoader 加载契约（starter 与宿主读到同一份）。 */
    public static ConsolePageCatalog load() {
        ClassLoader cl = Thread.currentThread().getContextClassLoader();
        if (cl == null) {
            cl = ConsolePageCatalog.class.getClassLoader();
        }
        InputStream in = cl.getResourceAsStream(RESOURCE);
        if (in == null) {
            throw new IllegalStateException("控制台页面契约缺失: classpath:" + RESOURCE
                    + "（es-rebuild-spring-boot-starter 构建产物不完整）");
        }
        try {
            return parse(in);
        } finally {
            try {
                in.close();
            } catch (IOException ignore) {
                // 关流失败不影响加载结果
            }
        }
    }

    /** 解析 + 校验契约流（包私有重载供单测喂非法样本做反向对照）。 */
    static ConsolePageCatalog parse(InputStream in) {
        final JsonNode root;
        try {
            root = new ObjectMapper().readTree(in);
        } catch (IOException e) {
            throw new IllegalStateException("控制台页面契约解析失败: " + RESOURCE, e);
        }
        List<Group> groups = new ArrayList<>();
        for (JsonNode g : root.required("groups")) {
            groups.add(new Group(g.required("id").asText(), g.required("name").asText(), g.required("sort").asInt()));
        }
        List<Page> pages = new ArrayList<>();
        for (JsonNode p : root.required("pages")) {
            List<String> prefixes = new ArrayList<>();
            for (JsonNode a : p.required("apiPrefixes")) {
                prefixes.add(a.asText());
            }
            pages.add(new Page(
                    p.required("key").asText(),
                    p.required("name").asText(),
                    p.required("group").asText(),
                    p.required("route").asText(),
                    p.required("icon").asText(),
                    p.has("hotkey") ? p.get("hotkey").asText() : "",
                    prefixes,
                    p.has("minVer") && !p.get("minVer").isNull() ? p.get("minVer").asText() : null));
        }
        validate(groups, pages);
        return new ConsolePageCatalog(groups, pages);
    }

    private static void validate(List<Group> groups, List<Page> pages) {
        Set<String> groupIds = new HashSet<>();
        for (Group g : groups) {
            if (!groupIds.add(g.getId())) {
                throw new IllegalStateException("控制台页面契约非法：分组 id 重复: " + g.getId());
            }
        }
        Set<String> keys = new HashSet<>();
        for (Page p : pages) {
            if (!keys.add(p.getKey())) {
                throw new IllegalStateException("控制台页面契约非法：页面 key 重复: " + p.getKey());
            }
            if (!groupIds.contains(p.getGroup())) {
                throw new IllegalStateException("控制台页面契约非法：页面 " + p.getKey()
                        + " 引用了不存在的分组: " + p.getGroup());
            }
        }
    }

    public List<Group> getGroups() {
        return groups;
    }

    public List<Page> getPages() {
        return pages;
    }

    /** 指定分组下的页面（契约声明序）。宿主菜单注册器按组建目录用。 */
    public List<Page> pagesOf(String groupId) {
        List<Page> out = new ArrayList<>();
        for (Page p : pages) {
            if (p.getGroup().equals(groupId)) {
                out.add(p);
            }
        }
        return out;
    }

    /**
     * 请求路径 → 归属页面（最长前缀匹配）。
     *
     * <p>返回 {@code null} 表示<b>共享端点</b>（不落在任何页面 apiPrefixes 内：auth/setup、
     * 全局引导、多页共用端点）——维持现有三档角色拦截，不吃页面级。</p>
     *
     * <p><b>段边界</b>：不带尾斜杠的前缀仅在「路径等于前缀」或「以 前缀+{@code /} 开头」时命中——
     * {@code /cluster/nodes-stats}（diag 页）不会误吞共享的 {@code /cluster/nodes-stats-brief}；
     * 带尾斜杠前缀（如 {@code /cluster/pit/}）是纯 startsWith。</p>
     *
     * @param path 已剥 context-path 的请求路径（如 {@code /internal/es/index/overview}）
     */
    public Page pageOf(String path) {
        Page best = null;
        int bestLen = -1;
        for (Page p : pages) {
            for (String prefix : p.getApiPrefixes()) {
                if (prefix.length() > bestLen && matches(path, prefix)) {
                    best = p;
                    bestLen = prefix.length();
                }
            }
        }
        return best;
    }

    private static boolean matches(String path, String prefix) {
        if (prefix.endsWith("/")) {
            return path.startsWith(prefix);
        }
        return path.equals(prefix) || path.startsWith(prefix + "/");
    }

    /** 分组（console 侧栏组 / 宿主菜单目录）。 */
    public static class Group {
        private final String id;
        private final String name;
        private final int sort;

        Group(String id, String name, int sort) {
            this.id = id;
            this.name = name;
            this.sort = sort;
        }

        public String getId() { return id; }
        public String getName() { return name; }
        public int getSort() { return sort; }
    }

    /** 页面（一个控制台功能页 = 一组专属 API 前缀组成的授权单元）。 */
    public static class Page {
        private final String key;
        private final String name;
        private final String group;
        private final String route;
        private final String icon;
        private final String hotkey;
        private final List<String> apiPrefixes;
        private final String minVer;

        Page(String key, String name, String group, String route, String icon, String hotkey,
             List<String> apiPrefixes, String minVer) {
            this.key = key;
            this.name = name;
            this.group = group;
            this.route = route;
            this.icon = icon;
            this.hotkey = hotkey;
            this.apiPrefixes = Collections.unmodifiableList(new ArrayList<>(apiPrefixes));
            this.minVer = minVer;
        }

        public String getKey() { return key; }
        public String getName() { return name; }
        public String getGroup() { return group; }
        public String getRoute() { return route; }
        public String getIcon() { return icon; }
        public String getHotkey() { return hotkey; }
        public List<String> getApiPrefixes() { return apiPrefixes; }
        public String getMinVer() { return minVer; }
    }
}
```

- [ ] **Step 5: 跑测试确认绿**

Run: `cd es-rebuild-spring-boot-starter; mvn -o test -Dtest=ConsolePageCatalogTest`
Expected: `Tests run: 9, Failures: 0, Errors: 0` + `BUILD SUCCESS`

- [ ] **Step 6: Commit**

```bash
git add es-rebuild-spring-boot-starter/src/main/resources/META-INF/es-console-pages.json es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/auth/ConsolePageCatalog.java es-rebuild-spring-boot-starter/src/test/java/com/innodealing/es/rebuild/auth/ConsolePageCatalogTest.java
git commit -m "feat(es-rebuild): 2.5.0 菜单 SPI——页面契约 es-console-pages.json + ConsolePageCatalog（12 组 53 页唯一事实源）"
```

---

### Task 2: ConsolePrincipal 扩展 grantedPages（starter）

**Files:**
- Modify: `es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/auth/ConsolePrincipal.java`
- Test: `es-rebuild-spring-boot-starter/src/test/java/com/innodealing/es/rebuild/auth/ConsolePrincipalTest.java`

- [ ] **Step 1: 写失败测试**

```java
package com.innodealing.es.rebuild.auth;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** 2.5.0 菜单 SPI：ConsolePrincipal 的 grantedPages 三态语义（null=不启用 / 空集=全拒 / 非空=白名单）。 */
public class ConsolePrincipalTest {

    @Test
    public void 旧构造器链_grantedPages为null_不启用页面级() {
        ConsolePrincipal p3 = new ConsolePrincipal("u", ConsoleRole.ADMIN, false);
        ConsolePrincipal p4 = new ConsolePrincipal("u", ConsoleRole.ADMIN, false, true);
        ConsolePrincipal p6 = new ConsolePrincipal("u", ConsoleRole.ADMIN, false, true, "张三", null);
        assertNull(p3.getGrantedPages());
        assertNull(p4.getGrantedPages());
        assertNull(p6.getGrantedPages());
    }

    @Test
    public void 全参构造器_白名单原样保留() {
        Set<String> pages = new HashSet<>(Arrays.asList("overview", "search"));
        ConsolePrincipal p = new ConsolePrincipal("u", ConsoleRole.VIEWER, false, true, null, null, pages);
        assertEquals(new HashSet<>(Arrays.asList("overview", "search")), p.getGrantedPages());
    }

    @Test
    public void 全参构造器_空集是全拒而非不启用() {
        ConsolePrincipal p = new ConsolePrincipal("u", ConsoleRole.VIEWER, false, true, null, null,
                Collections.<String>emptySet());
        assertTrue("空集必须原样保留（语义=全拒），不得折叠成 null", p.getGrantedPages() != null);
        assertTrue(p.getGrantedPages().isEmpty());
    }

    @Test
    public void grantedPages不可变_防御性拷贝() {
        Set<String> pages = new HashSet<>(Collections.singleton("overview"));
        ConsolePrincipal p = new ConsolePrincipal("u", ConsoleRole.VIEWER, false, true, null, null, pages);
        pages.add("search"); // 改源集合不得影响 principal
        assertEquals(1, p.getGrantedPages().size());
        try {
            p.getGrantedPages().add("bulk");
            fail("grantedPages 必须不可变");
        } catch (UnsupportedOperationException expected) {
            // 通过
        }
    }
}
```

- [ ] **Step 2: 跑测试确认红（编译错误：7 参构造器/getGrantedPages 不存在）**

Run: `cd es-rebuild-spring-boot-starter; mvn -o test -Dtest=ConsolePrincipalTest`
Expected: FAIL（编译错误）

- [ ] **Step 3: 扩展 ConsolePrincipal**（按 R63 惯例：新增全参构造器，旧构造器委托，向后兼容）

类 javadoc 首行改为：

```java
 * 控制台已认证身份（R34；R63 增身份档案位；2.5.0 增页面级授权）。
```

在 `attributes` 字段声明后新增字段：

```java
    /**
     * 页面级授权白名单（2.5.0 菜单 SPI，页面 key 集合）。三态语义：
     * <ul>
     *   <li>{@code null}：不启用页面级（内置 token 身份 / 宿主未下发 / 逃生阀关闭）——全量放行，向后兼容；</li>
     *   <li>空集：delegated 但宿主一个页面都没授——页面端点全拒；</li>
     *   <li>非空：白名单，仅放行集合内页面。</li>
     * </ul>
     */
    private final Set<String> grantedPages;
```

import 区新增 `java.util.LinkedHashSet;`、`java.util.Set;`。

6 参构造器改为委托 7 参，并新增 7 参构造器：

```java
    public ConsolePrincipal(String username, ConsoleRole role, boolean fallback, boolean delegated,
                            String displayName, Map<String, String> attributes) {
        this(username, role, fallback, delegated, displayName, attributes, null);
    }

    public ConsolePrincipal(String username, ConsoleRole role, boolean fallback, boolean delegated,
                            String displayName, Map<String, String> attributes, Set<String> grantedPages) {
        this.username = username;
        this.role = role;
        this.fallback = fallback;
        this.delegated = delegated;
        this.displayName = displayName == null || displayName.trim().isEmpty() ? null : displayName.trim();
        this.attributes = attributes == null ? Collections.emptyMap()
                : Collections.unmodifiableMap(attributes);
        // 空集必须原样保留（语义=全拒），不得折叠成 null（语义=不启用）
        this.grantedPages = grantedPages == null ? null
                : Collections.unmodifiableSet(new LinkedHashSet<>(grantedPages));
    }
```

getter 加在 `getAttributes()` 之后：

```java
    public Set<String> getGrantedPages() { return grantedPages; }
```

- [ ] **Step 4: 跑测试确认绿**

Run: `cd es-rebuild-spring-boot-starter; mvn -o test -Dtest=ConsolePrincipalTest`
Expected: `Tests run: 4, Failures: 0, Errors: 0` + `BUILD SUCCESS`

- [ ] **Step 5: Commit**

```bash
git add es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/auth/ConsolePrincipal.java es-rebuild-spring-boot-starter/src/test/java/com/innodealing/es/rebuild/auth/ConsolePrincipalTest.java
git commit -m "feat(es-rebuild): ConsolePrincipal 增 grantedPages 三态（null=不启用/空集=全拒/非空=白名单），旧构造器全保留"
```

---

### Task 3: ConsoleAuthInterceptor 页面门 + PageAuth 配置 + 装配（starter）

**Files:**
- Modify: `es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/auth/ConsoleAuthInterceptor.java`
- Modify: `es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/config/EsRebuildProperties.java`
- Modify: `es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/config/EsRebuildAutoConfiguration.java`
- Test: `es-rebuild-spring-boot-starter/src/test/java/com/innodealing/es/rebuild/auth/ConsoleAuthInterceptorPageAuthTest.java`

- [ ] **Step 1: 写失败测试**（拦截矩阵 9 条。servlet 桩用 JDK 动态代理——仓内无 mockito/spring-test；`ConsoleOpsAuditStore` 是接口直接匿名实现；`ControlClusterResolver` 匿名子类覆写 `bound()`）

```java
package com.innodealing.es.rebuild.auth;

import com.innodealing.es.rebuild.control.ControlClusterResolver;
import org.junit.Test;

import javax.servlet.ServletOutputStream;
import javax.servlet.WriteListener;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * 2.5.0 菜单 SPI 页面门：delegated + 宿主下发 grantedPages 时，页面专属端点必须在白名单内。
 * 矩阵钉死三态语义（null=不启用 / 空集=全拒 / 非空=白名单）、共享端点豁免、逃生阀、
 * 页面门先于角色门、context-path 剥离。
 */
public class ConsoleAuthInterceptorPageAuthTest {

    /* ---------------- 桩设施（JDK 动态代理，仓内无 mockito/spring-test） ---------------- */

    /** 只实现拦截器用到的方法：URI/contextPath/method/queryString + attribute 存取。 */
    private static HttpServletRequest stubRequest(String method, String uri, String contextPath) {
        Map<String, Object> attrs = new HashMap<>();
        InvocationHandler h = (proxy, m, args) -> {
            switch (m.getName()) {
                case "getRequestURI": return uri;
                case "getContextPath": return contextPath;
                case "getMethod": return method;
                case "getQueryString": return null;
                case "getAttribute": return attrs.get(args[0]);
                case "setAttribute": attrs.put((String) args[0], args[1]); return null;
                case "getHeader": return null;
                default: return defaultValue(m.getReturnType());
            }
        };
        return (HttpServletRequest) Proxy.newProxyInstance(
                ConsoleAuthInterceptorPageAuthTest.class.getClassLoader(),
                new Class<?>[]{HttpServletRequest.class}, h);
    }

    /** 捕获 status + body 的响应桩。 */
    private static class StubResponse {
        int status = 200;
        final ByteArrayOutputStream body = new ByteArrayOutputStream();
        final HttpServletResponse proxy;

        StubResponse() {
            InvocationHandler h = (p, m, args) -> {
                switch (m.getName()) {
                    case "setStatus": status = (Integer) args[0]; return null;
                    case "getStatus": return status;
                    case "setContentType": case "setCharacterEncoding": return null;
                    case "getOutputStream":
                        return new ServletOutputStream() {
                            @Override public void write(int b) { body.write(b); }
                            @Override public boolean isReady() { return true; }
                            @Override public void setWriteListener(WriteListener l) { }
                        };
                    default: return defaultValue(m.getReturnType());
                }
            };
            proxy = (HttpServletResponse) Proxy.newProxyInstance(
                    ConsoleAuthInterceptorPageAuthTest.class.getClassLoader(),
                    new Class<?>[]{HttpServletResponse.class}, h);
        }

        String bodyText() { return new String(body.toByteArray(), StandardCharsets.UTF_8); }
    }

    private static Object defaultValue(Class<?> rt) {
        if (rt == boolean.class) return false;
        if (rt == int.class || rt == long.class || rt == short.class || rt == byte.class) return 0;
        if (rt == double.class || rt == float.class) return 0d;
        return null;
    }

    /** 审计捕获桩（ConsoleOpsAuditStore 是接口）。 */
    private static class CapturingAudit implements ConsoleOpsAuditStore {
        String action; int httpStatus; String uri;
        @Override public void record(String username, String displayName, String role, String method,
                                     String uri, String action, int httpStatus, String detail) {
            this.uri = uri; this.action = action; this.httpStatus = httpStatus;
        }
        @Override public Map<String, Object> search(String u, String a, int s) { return Collections.emptyMap(); }
    }

    private static ConsolePrincipal delegated(Set<String> grantedPages) {
        return new ConsolePrincipal("host-u1", ConsoleRole.ADMIN, false, true, "宿主用户", null, grantedPages);
    }

    private static ConsoleAuthInterceptor interceptor(ConsolePrincipal principal, boolean pageAuthEnabled,
                                                      CapturingAudit audit) {
        EsConsoleAuthorizer authorizer = req -> principal;
        ControlClusterResolver resolver = new ControlClusterResolver(null, null, null, null, null, "auto") {
            @Override public boolean bound() { return true; }
        };
        return new ConsoleAuthInterceptor(authorizer, audit, resolver, ConsolePageCatalog.load(), pageAuthEnabled);
    }

    /* ---------------- 拦截矩阵 ---------------- */

    @Test
    public void 内置身份_grantedPages为null_页面端点放行() throws Exception {
        CapturingAudit audit = new CapturingAudit();
        ConsoleAuthInterceptor it = interceptor(
                new ConsolePrincipal("admin", ConsoleRole.ADMIN, true, false), true, audit);
        assertTrue(it.preHandle(stubRequest("GET", "/internal/es/index/overview", ""), new StubResponse().proxy, null));
    }

    @Test
    public void 委托身份_宿主未下发null_放行_向后兼容() throws Exception {
        CapturingAudit audit = new CapturingAudit();
        ConsoleAuthInterceptor it = interceptor(delegated(null), true, audit);
        assertTrue(it.preHandle(stubRequest("GET", "/internal/es/index/overview", ""), new StubResponse().proxy, null));
    }

    @Test
    public void 委托身份_白名单含目标页_放行() throws Exception {
        CapturingAudit audit = new CapturingAudit();
        ConsoleAuthInterceptor it = interceptor(delegated(new HashSet<>(Arrays.asList("overview", "search"))), true, audit);
        assertTrue(it.preHandle(stubRequest("GET", "/internal/es/index/overview", ""), new StubResponse().proxy, null));
    }

    @Test
    public void 委托身份_白名单不含目标页_403带page且审计PAGE_DENIED() throws Exception {
        CapturingAudit audit = new CapturingAudit();
        ConsoleAuthInterceptor it = interceptor(delegated(Collections.singleton("search")), true, audit);
        StubResponse resp = new StubResponse();
        assertFalse(it.preHandle(stubRequest("GET", "/internal/es/index/overview", ""), resp.proxy, null));
        assertEquals(403, resp.status);
        assertTrue(resp.bodyText().contains("\"page\":\"overview\""));
        // preHandle 返回 false 后 afterCompletion 不回调，拒绝事件必须在页面门内显式落审计
        assertEquals("PAGE_DENIED", audit.action);
        assertEquals(403, audit.httpStatus);
        assertEquals("/internal/es/index/overview", audit.uri);
    }

    @Test
    public void 委托身份_空集_页面端点全拒() throws Exception {
        CapturingAudit audit = new CapturingAudit();
        ConsoleAuthInterceptor it = interceptor(delegated(Collections.<String>emptySet()), true, audit);
        StubResponse resp = new StubResponse();
        assertFalse(it.preHandle(stubRequest("GET", "/internal/es/index/overview", ""), resp.proxy, null));
        assertEquals(403, resp.status);
    }

    @Test
    public void 委托身份_空集_共享端点放行() throws Exception {
        CapturingAudit audit = new CapturingAudit();
        ConsoleAuthInterceptor it = interceptor(delegated(Collections.<String>emptySet()), true, audit);
        // /cluster/health 是全局引导共享端点（pageOf=null），不吃页面级
        assertTrue(it.preHandle(stubRequest("GET", "/internal/es/index/cluster/health", ""), new StubResponse().proxy, null));
        // /auth/me 共享（角色档 VIEWER 兜底）
        assertTrue(it.preHandle(stubRequest("GET", "/internal/es/index/auth/me", ""), new StubResponse().proxy, null));
    }

    @Test
    public void 逃生阀关闭_空集也放行() throws Exception {
        CapturingAudit audit = new CapturingAudit();
        ConsoleAuthInterceptor it = interceptor(delegated(Collections.<String>emptySet()), false, audit);
        assertTrue(it.preHandle(stubRequest("GET", "/internal/es/index/overview", ""), new StubResponse().proxy, null));
        assertNull("逃生阀关闭时页面门不得落审计", audit.action);
    }

    @Test
    public void 页面门先于角色门_报page而非required() throws Exception {
        CapturingAudit audit = new CapturingAudit();
        // VIEWER + 白名单仅 search：POST /cluster/bulk 页面不在白名单（角色档 OPERATOR 也不够）
        ConsolePrincipal p = new ConsolePrincipal("u", ConsoleRole.VIEWER, false, true, null, null,
                Collections.singleton("search"));
        ConsoleAuthInterceptor it = interceptor(p, true, audit);
        StubResponse resp = new StubResponse();
        assertFalse(it.preHandle(stubRequest("POST", "/internal/es/index/cluster/bulk", ""), resp.proxy, null));
        assertEquals(403, resp.status);
        assertTrue(resp.bodyText().contains("\"page\":\"bulk\""));
        assertFalse("页面门必须先于角色门响", resp.bodyText().contains("\"required\""));
    }

    @Test
    public void contextPath剥离后才匹配页面() throws Exception {
        CapturingAudit audit = new CapturingAudit();
        ConsoleAuthInterceptor it = interceptor(delegated(Collections.singleton("overview")), true, audit);
        assertTrue(it.preHandle(stubRequest("GET", "/quotehub/internal/es/index/overview", "/quotehub"),
                new StubResponse().proxy, null));
        ConsoleAuthInterceptor it2 = interceptor(delegated(Collections.<String>emptySet()), true, audit);
        StubResponse resp = new StubResponse();
        assertFalse(it2.preHandle(stubRequest("GET", "/quotehub/internal/es/index/overview", "/quotehub"),
                resp.proxy, null));
        assertEquals(403, resp.status);
    }
}
```

- [ ] **Step 2: 跑测试确认红（编译错误：5 参构造器不存在）**

Run: `cd es-rebuild-spring-boot-starter; mvn -o test -Dtest=ConsoleAuthInterceptorPageAuthTest`
Expected: FAIL（`ConsoleAuthInterceptor` 5 参构造器编译错误）

- [ ] **Step 3: EsRebuildProperties 加 PageAuth**

在 `Console` 类的 `private String store = "control-es";` 字段后新增字段：

```java
        /** 2.5.0 菜单 SPI：页面级授权（仅 delegated 身份 + 宿主下发 grantedPages 时生效）。 */
        private PageAuth pageAuth = new PageAuth();
```

在 `Console` 类 getter/setter 区末尾（`setStore` 之后）加：

```java
        public PageAuth getPageAuth() { return pageAuth; }
        public void setPageAuth(PageAuth pageAuth) { this.pageAuth = pageAuth; }
```

在 `Console` 类结束大括号后、`Auth` 类定义前新增嵌套类：

```java
    /**
     * 控制台页面级授权参数（前缀 {@code es.rebuild.console.page-auth}）。2.5.0 菜单 SPI 新增。
     *
     * <p>仅对 delegated 身份且宿主下发了 grantedPages 的请求生效；内置身份 / 宿主未下发 / 本开关关闭
     * 时退化为 R34 三档角色拦截，行为与 2.4.0 完全一致（向后兼容）。</p>
     */
    public static class PageAuth {
        /** 页面级授权开关（默认 true）。false = 逃生阀：线上异常时紧急回退纯角色档，无需回滚版本。 */
        private boolean enabled = true;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
    }
```

- [ ] **Step 4: ConsoleAuthInterceptor 加页面门**

类 javadoc 的 `<ul>` 分级规则后追加一行说明：

```java
 *   <li>2.5.0 页面门（菜单 SPI）：delegated 身份且宿主下发 grantedPages 时，页面专属端点须命中白名单，
 *   先于角色门判定；共享端点（auth/setup/全局引导/多页共用）不吃页面级</li>
```

字段区新增：

```java
    private final ConsolePageCatalog pageCatalog;
    private final boolean pageAuthEnabled;
```

构造器 3 参改 5 参（全仓唯一调用点是 EsRebuildAutoConfiguration，Step 5 同步改）：

```java
    public ConsoleAuthInterceptor(EsConsoleAuthorizer authorizer, ConsoleOpsAuditStore opsAuditStore,
                                  com.innodealing.es.rebuild.control.ControlClusterResolver resolver,
                                  ConsolePageCatalog pageCatalog, boolean pageAuthEnabled) {
        this.authorizer = authorizer;
        this.opsAuditStore = opsAuditStore;
        this.resolver = resolver;
        this.pageCatalog = pageCatalog;
        this.pageAuthEnabled = pageAuthEnabled;
    }
```

在 `preHandle` 的 `request.setAttribute(ATTR_PRINCIPAL, principal);` 之后、`ConsoleRole required = requiredRole(...)` 之前插入页面门：

```java
        // 2.5.0 菜单 SPI 页面门（先于角色门）：delegated 且宿主下发了白名单（含空集=全拒）时，
        // 页面专属端点必须在白名单内；共享端点（pageOf 返回 null）不吃页面级，维持角色档
        if (pageAuthEnabled && principal.isDelegated() && principal.getGrantedPages() != null) {
            String stripped = stripContextPath(request);
            ConsolePageCatalog.Page page = pageCatalog.pageOf(stripped);
            if (page != null && !principal.getGrantedPages().contains(page.getKey())) {
                // preHandle 返回 false 后 afterCompletion 不会回调本拦截器——拒绝事件在此显式落审计
                opsAuditStore.record(principal.getUsername(), principal.getDisplayName(), principal.getRole().name(),
                        request.getMethod(), stripped, "PAGE_DENIED", 403, "page=" + page.getKey());
                deny(response, 403, "{\"code\":\"FORBIDDEN\",\"page\":\"" + page.getKey()
                        + "\",\"message\":\"暂无「" + jsonEscape(page.getName())
                        + "」功能权限，请联系管理员在宿主系统中授权\"}");
                return false;
            }
        }
```

- [ ] **Step 5: EsRebuildAutoConfiguration 装配（本 Task 只做三处，consoleAuthController bean 改动留到 Task 4）**

> **顺序说明**：把 `consoleAuthController` 改成 4 参构造调用后，若 `ConsoleAuthController` 新构造器（Task 4）还没加，主代码无法编译。为避免「半个可编译状态」，本 Step 只做：import、catalog bean、`esConsoleAuthWebMvcConfigurer` 三处；`consoleAuthController` bean 的改动在 Task 4 Step 3 与 Controller 同提交。

import 区新增 `com.innodealing.es.rebuild.auth.ConsolePageCatalog;`。

在 `consoleAuthController` bean 上方新增 catalog bean：

```java
        @Bean
        @ConditionalOnMissingBean
        public ConsolePageCatalog consolePageCatalog() {
            // 2.5.0：页面契约唯一事实源；宿主注册自定义 Bean 可覆盖（如裁剪页面集）
            return ConsolePageCatalog.load();
        }
```

`esConsoleAuthWebMvcConfigurer` 方法签名加两参、拦截器构造改 5 参：

```java
        public org.springframework.web.servlet.config.annotation.WebMvcConfigurer esConsoleAuthWebMvcConfigurer(
                EsConsoleAuthorizer esConsoleAuthorizer, ConsoleOpsAuditStore consoleOpsAuditStore,
                ControlClusterResolver controlClusterResolver,
                ObjectProvider<ConsoleAuthDelegate> delegateProvider,
                ConsolePageCatalog consolePageCatalog, EsRebuildProperties properties) {
            // R37：宿主注册 ConsoleAuthDelegate 则组合之——委托先行（iframe 嵌入带宿主凭证）、内置兜底（独立开页登录）
            ConsoleAuthDelegate delegate = delegateProvider.getIfAvailable();
            EsConsoleAuthorizer effective = delegate == null ? esConsoleAuthorizer
                    : new DelegatingConsoleAuthorizer(delegate, esConsoleAuthorizer);
            ConsoleAuthInterceptor interceptor = new ConsoleAuthInterceptor(effective, consoleOpsAuditStore,
                    controlClusterResolver, consolePageCatalog,
                    properties.getConsole().getPageAuth().isEnabled());
            // ……WebMvcConfigurer 匿名实现（addInterceptors，order 10，两条路径模式）不变……
        }
```

- [ ] **Step 6: 跑测试确认绿**

Run: `cd es-rebuild-spring-boot-starter; mvn -o test -Dtest=ConsoleAuthInterceptorPageAuthTest`
Expected: `Tests run: 9, Failures: 0, Errors: 0` + `BUILD SUCCESS`

- [ ] **Step 7: Commit**

```bash
git add es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/auth/ConsoleAuthInterceptor.java es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/config/EsRebuildProperties.java es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/config/EsRebuildAutoConfiguration.java es-rebuild-spring-boot-starter/src/test/java/com/innodealing/es/rebuild/auth/ConsoleAuthInterceptorPageAuthTest.java
git commit -m "feat(es-rebuild): 拦截器页面门（先于角色门）+ es.rebuild.console.page-auth.enabled 逃生阀 + catalog 装配"
```

---

### Task 4: auth/me 输出 grantedPages + 页面契约（starter）

**Files:**
- Modify: `es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/auth/ConsoleAuthController.java`
- Modify: `es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/config/EsRebuildAutoConfiguration.java`（Task 3 留置的 consoleAuthController bean）
- Test: `es-rebuild-spring-boot-starter/src/test/java/com/innodealing/es/rebuild/auth/ConsoleAuthControllerMeTest.java`

- [ ] **Step 1: 写失败测试**

```java
package com.innodealing.es.rebuild.auth;

import org.junit.Test;

import javax.servlet.http.HttpServletRequest;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.HashSet;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** 2.5.0 菜单 SPI：/auth/me 下发 grantedPages 三态 + 页面契约全量（前端导航过滤/Forbidden 取名用）。 */
public class ConsoleAuthControllerMeTest {

    /** hasAnyUser 固定 true 的桩（client supplier 给 null——me 路径不触 ES）。 */
    private static BuiltinConsoleAuthService stubAuthService() {
        return new BuiltinConsoleAuthService(() -> null, "es_console_user", "admin", "es-console", 1000L, "s") {
            @Override public boolean hasAnyUser() { return true; }
        };
    }

    private static final ConsoleOpsAuditStore NOOP_AUDIT = new ConsoleOpsAuditStore() {
        @Override public void record(String u, String d, String r, String m, String uri,
                                     String a, int s, String detail) { }
        @Override public Map<String, Object> search(String u, String a, int s) { return Collections.emptyMap(); }
    };

    private static HttpServletRequest requestWith(ConsolePrincipal p) {
        InvocationHandler h = (proxy, m, args) -> {
            if ("getAttribute".equals(m.getName())
                    && ConsoleAuthInterceptor.ATTR_PRINCIPAL.equals(args[0])) return p;
            Class<?> rt = m.getReturnType();
            return rt == boolean.class ? false : rt == int.class ? 0 : null;
        };
        return (HttpServletRequest) Proxy.newProxyInstance(
                ConsoleAuthControllerMeTest.class.getClassLoader(),
                new Class<?>[]{HttpServletRequest.class}, h);
    }

    private static ConsoleAuthController controller(boolean pageAuthEnabled) {
        return new ConsoleAuthController(stubAuthService(), NOOP_AUDIT, ConsolePageCatalog.load(), pageAuthEnabled);
    }

    @Test
    @SuppressWarnings("unchecked")
    public void 委托身份_白名单_下发排序数组() throws Exception {
        ConsolePrincipal p = new ConsolePrincipal("u", ConsoleRole.VIEWER, false, true, null, null,
                new HashSet<>(Arrays.asList("search", "overview")));
        Map<String, Object> out = controller(true).me(requestWith(p));
        assertEquals(Arrays.asList("overview", "search"), out.get("grantedPages"));
        Map<String, Object> pages = (Map<String, Object>) out.get("pages");
        assertEquals(12, ((List<Object>) pages.get("groups")).size());
    }

    @Test
    public void 委托身份_空集_下发空数组不折叠成null() throws Exception {
        ConsolePrincipal p = new ConsolePrincipal("u", ConsoleRole.VIEWER, false, true, null, null,
                Collections.<String>emptySet());
        Map<String, Object> out = controller(true).me(requestWith(p));
        // 前端 Array.isArray([]) === true → 全拒语义生效；折叠成 null 会变成「未启用」全量放行
        assertEquals(Collections.emptyList(), out.get("grantedPages"));
    }

    @Test
    public void 委托身份_未下发null_输出null() throws Exception {
        ConsolePrincipal p = new ConsolePrincipal("u", ConsoleRole.VIEWER, false, true, null, null, null);
        assertNull(controller(true).me(requestWith(p)).get("grantedPages"));
    }

    @Test
    public void 内置身份_即使带集合也不下发() throws Exception {
        ConsolePrincipal p = new ConsolePrincipal("admin", ConsoleRole.ADMIN, true, false, null, null,
                Collections.singleton("overview"));
        assertNull(controller(true).me(requestWith(p)).get("grantedPages"));
    }

    @Test
    public void 逃生阀关闭_输出null() throws Exception {
        ConsolePrincipal p = new ConsolePrincipal("u", ConsoleRole.VIEWER, false, true, null, null,
                Collections.singleton("overview"));
        assertNull(controller(false).me(requestWith(p)).get("grantedPages"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void pages契约全量下发_组带页_页带route() throws Exception {
        ConsolePrincipal p = new ConsolePrincipal("u", ConsoleRole.ADMIN, false, true, null, null, null);
        Map<String, Object> out = controller(true).me(requestWith(p));
        Map<String, Object> pages = (Map<String, Object>) out.get("pages");
        List<Map<String, Object>> groups = (List<Map<String, Object>>) pages.get("groups");
        assertEquals(12, groups.size());
        int total = 0;
        for (Map<String, Object> g : groups) {
            List<Map<String, Object>> ps = (List<Map<String, Object>>) g.get("pages");
            total += ps.size();
            for (Map<String, Object> pm : ps) {
                assertTrue(pm.get("key") != null && pm.get("route") != null && pm.get("name") != null);
            }
        }
        assertEquals(53, total);
    }
}
```

- [ ] **Step 2: 跑测试确认红（编译错误：4 参构造器不存在）**

Run: `cd es-rebuild-spring-boot-starter; mvn -o test -Dtest=ConsoleAuthControllerMeTest`
Expected: FAIL（编译错误）

- [ ] **Step 3: ConsoleAuthController 扩展 + 完成 Task 3 留置的 bean 装配**

`ConsoleAuthController` import 区新增 `java.util.ArrayList;`、`java.util.Collections;`、`java.util.TreeSet;`。

字段与构造器 2 参改 4 参 + 预建契约载荷：

```java
    private final BuiltinConsoleAuthService authService;
    private final ConsoleOpsAuditStore opsAuditStore;
    private final boolean pageAuthEnabled;
    /** 页面契约全量载荷（组→页），构造期预建；前端 Forbidden 页取名 / 运行时对账用。 */
    private final Map<String, Object> pagesPayload;

    public ConsoleAuthController(BuiltinConsoleAuthService authService, ConsoleOpsAuditStore opsAuditStore,
                                 ConsolePageCatalog pageCatalog, boolean pageAuthEnabled) {
        this.authService = authService;
        this.opsAuditStore = opsAuditStore;
        this.pageAuthEnabled = pageAuthEnabled;
        this.pagesPayload = buildPagesPayload(pageCatalog);
    }

    /** 页面契约 → me 响应载荷（apiPrefixes 不下发：授权判定在后端，前缀属内部实现；hotkey/icon 前端走构建期 JSON）。 */
    private static Map<String, Object> buildPagesPayload(ConsolePageCatalog catalog) {
        List<Map<String, Object>> groups = new ArrayList<>();
        for (ConsolePageCatalog.Group g : catalog.getGroups()) {
            Map<String, Object> gm = new LinkedHashMap<>();
            gm.put("id", g.getId());
            gm.put("name", g.getName());
            gm.put("sort", g.getSort());
            List<Map<String, Object>> ps = new ArrayList<>();
            for (ConsolePageCatalog.Page p : catalog.pagesOf(g.getId())) {
                Map<String, Object> pm = new LinkedHashMap<>();
                pm.put("key", p.getKey());
                pm.put("name", p.getName());
                pm.put("route", p.getRoute());
                pm.put("minVer", p.getMinVer());
                ps.add(pm);
            }
            gm.put("pages", ps);
            groups.add(gm);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("groups", groups);
        return Collections.unmodifiableMap(out);
    }
```

`me()` 在 `out.put("authSource", ...)` 行后插入：

```java
        // 2.5.0 菜单 SPI：页面白名单三态下发（null=不启用；空列表=全拒，不得折叠成 null）+ 契约全量
        out.put("grantedPages", pageAuthEnabled && p.isDelegated() && p.getGrantedPages() != null
                ? new ArrayList<>(new TreeSet<>(p.getGrantedPages())) : null);
        out.put("pages", pagesPayload);
```

**同步完成 Task 3 留置的 `EsRebuildAutoConfiguration.consoleAuthController` bean 改动**：

```java
        @Bean
        @ConditionalOnMissingBean
        @ConditionalOnBean(BuiltinConsoleAuthService.class)
        @ConditionalOnProperty(prefix = "es.rebuild", name = "web-enabled", matchIfMissing = true)
        public ConsoleAuthController consoleAuthController(BuiltinConsoleAuthService builtinConsoleAuthService,
                                                           ConsoleOpsAuditStore consoleOpsAuditStore,
                                                           ConsolePageCatalog consolePageCatalog,
                                                           EsRebuildProperties properties) {
            return new ConsoleAuthController(builtinConsoleAuthService, consoleOpsAuditStore, consolePageCatalog,
                    properties.getConsole().getPageAuth().isEnabled());
        }
```

- [ ] **Step 4: 跑测试确认绿（2.5.0 全部后端测试一并回归）**

Run: `cd es-rebuild-spring-boot-starter; mvn -o test -Dtest=ConsoleAuthControllerMeTest,ConsoleAuthInterceptorPageAuthTest,ConsolePageCatalogTest,ConsolePrincipalTest`
Expected: `Tests run: 28, Failures: 0, Errors: 0` + `BUILD SUCCESS`（6+9+9+4）

- [ ] **Step 5: Commit**

```bash
git add es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/auth/ConsoleAuthController.java es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/config/EsRebuildAutoConfiguration.java es-rebuild-spring-boot-starter/src/test/java/com/innodealing/es/rebuild/auth/ConsoleAuthControllerMeTest.java
git commit -m "feat(es-rebuild): /auth/me 下发 grantedPages 三态 + 页面契约全量（Forbidden 取名/前端对账）"
```

---

### Task 5: console 构建接线——版本注入 + 导航从契约派生（console 前端）

**Files:**
- Modify: `es-rebuild-spring-boot-starter/console/vite.config.ts`
- Modify: `es-rebuild-spring-boot-starter/console/vitest.config.ts`
- Create: `es-rebuild-spring-boot-starter/console/src/env.d.ts`
- Modify: `es-rebuild-spring-boot-starter/console/src/router.ts`
- Test: `es-rebuild-spring-boot-starter/console/src/__tests__/pagesContract.spec.ts`

- [ ] **Step 1: 写失败测试**（此时 NAV_ITEMS 无 pageKey 字段，find 全 undefined → 红）

```ts
/* 2.5.0 菜单 SPI：router 导航必须从页面契约 JSON 派生——本测试钉死派生关系，防手工改回造成三端漂移 */
import { describe, expect, it } from 'vitest';
import contract from '../../../src/main/resources/META-INF/es-console-pages.json';
import { NAV_GROUPS, NAV_ITEMS } from '../router';

describe('页面契约 → 导航派生', () => {
  it('组/页数量与契约一致（12 组 53 页）', () => {
    expect(contract.groups.length).toBe(12);
    expect(contract.pages.length).toBe(53);
    expect(NAV_GROUPS.length).toBe(contract.groups.length);
    expect(NAV_ITEMS.length).toBe(contract.pages.length);
  });

  it('每个契约页面派生出导航项：route/hotkey/icon/group/minVer 逐字段同源', () => {
    for (const p of contract.pages) {
      const n = NAV_ITEMS.find(i => i.pageKey === p.key);
      expect(n, `页面 ${p.key} 必须有导航项`).toBeTruthy();
      expect(n!.path).toBe(p.route);
      expect(n!.name).toBe(p.name);
      expect(n!.key).toBe(p.hotkey);
      expect(n!.icon).toBe(p.icon);
      expect(n!.group).toBe(p.group);
      expect(n!.minVer).toBe(p.minVer ?? undefined);
    }
  });

  it('组按 sort 升序、页面 group 引用均存在', () => {
    expect(NAV_GROUPS.map(g => g.id)).toEqual(
      [...contract.groups].sort((a, b) => a.sort - b.sort).map(g => g.id));
    const ids = NAV_GROUPS.map(g => g.id);
    for (const n of NAV_ITEMS) expect(ids).toContain(n.group);
  });
});
```

- [ ] **Step 2: 跑测试确认红**

Run: `cd es-rebuild-spring-boot-starter/console; npm run test -- pagesContract`
Expected: FAIL（`页面 overview 必须有导航项`——pageKey 尚未存在）

- [ ] **Step 3: 构建期注入 __STARTER_VERSION__（vite + vitest 双份）**

`vite.config.ts` 全文替换为：

```ts
import { defineConfig } from 'vite';
import vue from '@vitejs/plugin-vue';
import { readFileSync } from 'node:fs';

/* 2.5.0：starter 版本构建期注入（接入文档抽屉展示 Maven 坐标用）。
   ESM 配置无 __dirname，用 import.meta.url 定位；锁定本 starter artifactId 后 300 字符窗口内的
   version，防误抓 parent（dm-boot-parent）的版本。 */
function starterVersion(): string {
  const pom = readFileSync(new URL('../pom.xml', import.meta.url), 'utf8');
  const i = pom.indexOf('<artifactId>es-rebuild-spring-boot-starter</artifactId>');
  const m = i >= 0 ? pom.slice(i, i + 300).match(/<version>([^<]+)<\/version>/) : null;
  return m ? m[1] : 'unknown';
}

export default defineConfig({
  plugins: [vue()],
  base: './',
  define: { __STARTER_VERSION__: JSON.stringify(starterVersion()) },
  resolve: { alias: { '@': '/src' } },
  build: {
    outDir: '../src/main/resources/static/console',
    emptyOutDir: true,
    chunkSizeWarningLimit: 6000,
    rollupOptions: {
      output: {
        /* R92-B2：必须用函数形式——对象形式下 vite 的 preload-helper 虚拟模块会被 Rollup 塞进
           monaco chunk（monaco esm 内部也有动态 import），入口因此静态依赖 monaco，
           index.html 被注入 modulepreload，首屏白驮 2.8MB（产线 1.30.4 实锤） */
        manualChunks(id) {
          if (id.includes('vite/preload-helper')) return 'vendor'; // 共享 helper 钉进 vendor，断入口→monaco 静态链
          if (id.includes('node_modules/monaco-editor')) return 'monaco';
          if (/node_modules[\\/](vue|@vue|vue-router|pinia|naive-ui)[\\/]/.test(id)) return 'vendor';
        },
      },
    },
  },
  /* 2.5.0：页面契约 JSON 在 console/ 之外（../src/main/resources），dev 服务器放行上层目录 */
  server: { port: 5174, fs: { allow: ['..'] } },
});
```

`vitest.config.ts` 全文替换为（define 必须双份——vitest 不读 vite.config.ts，缺了跑集成测试会 `__STARTER_VERSION__ is not defined`）：

```ts
import { defineConfig } from 'vitest/config';
import vue from '@vitejs/plugin-vue';
import { readFileSync } from 'node:fs';

/* R57：单测设施 0→1。happy-dom 提供 window/localStorage/sessionStorage，
   覆盖 api 头合并（R55 P0 回归防御）、favReplay 分发矩阵（R54/R56）、纯函数工具。
   秒级反馈，部署链（build-console-starter.ps1）红了即中止。

   #68：加 vue() 插件，让 .vue 能被单测直接挂载。缺陷 #68 的两个成因都只在
   「真组件跑起来」时才现形（一个是模板 v-if 的 step 门，一个是状态更新时序），
   纯函数单测无论写多少条都照不到 —— 61 条 diffConfig 全绿而界面 0 行就是实证。
   @vitejs/plugin-vue 本来就是 devDependency（vite build 在用），零新增依赖。 */
function starterVersion(): string {
  const pom = readFileSync(new URL('../pom.xml', import.meta.url), 'utf8');
  const i = pom.indexOf('<artifactId>es-rebuild-spring-boot-starter</artifactId>');
  const m = i >= 0 ? pom.slice(i, i + 300).match(/<version>([^<]+)<\/version>/) : null;
  return m ? m[1] : 'unknown';
}

export default defineConfig({
  plugins: [vue()],
  define: { __STARTER_VERSION__: JSON.stringify(starterVersion()) },
  server: { fs: { allow: ['..'] } }, // 2.5.0：契约 JSON 在 console/ 之外
  test: {
    environment: 'happy-dom',
    include: ['src/**/*.spec.ts'],
  },
});
```

新建 `src/env.d.ts`：

```ts
/* 2.5.0：vite.config.ts / vitest.config.ts define 构建期注入的全局常量（接入文档抽屉展示 starter 版本） */
declare const __STARTER_VERSION__: string;
```

- [ ] **Step 4: router.ts 导航从契约派生**

文件顶部（第 1 行 import 后）加：

```ts
import pagesContract from '../../src/main/resources/META-INF/es-console-pages.json';
```

用以下内容**整体替换**原第 4~98 行（`/* 侧边栏分组…` 注释块 + `NAV_GROUPS` + `NavItem` 接口 + `NAV_ITEMS` 全表）：

```ts
/* 侧边栏分组与导航项（2.5.0 起）从页面契约 es-console-pages.json 派生——
   契约是 Java 拦截器 / 本前端 / 宿主菜单注册器三端的唯一事实源，禁止回到手工维护（防漂移）。
   组序 = 契约 sort 升序；NavItem.key = 契约 hotkey（vim 跳转与 ⌘K 沿用）。
   R48 IA 分组语义、R64 查询入口收敛等历史决策已固化进契约文件。 */
export const NAV_GROUPS: readonly { id: string; name: string }[] =
  [...pagesContract.groups].sort((a, b) => a.sort - b.sort).map(g => ({ id: g.id, name: g.name }));

/* R42 §8.4：导航项类型——minVer 为功能要求的最低 ES 版本（major.minor），
   当前集群版本低于它时侧边栏入口显示「需 x.x+」降级徽标（预警不禁止，不允许点进去才 400）。
   2.5.0 增 pageKey：页面级授权（菜单 SPI）的判定单元，与契约 pages[].key 一一对应。 */
export interface NavItem {
  path: string; name: string; icon: string; key: string; group: string;
  pageKey: string; minVer?: string;
}

export const NAV_ITEMS: readonly NavItem[] = pagesContract.pages.map(p => ({
  path: p.route, name: p.name, icon: p.icon, key: p.hotkey, group: p.group,
  pageKey: p.key, minVer: p.minVer ?? undefined,
}));
```

（路由表、onError、afterEach 等其余部分不动。`tsconfig.json` 已有 `resolveJsonModule: true`，无需改。）

- [ ] **Step 5: 跑测试确认绿 + typecheck**

Run: `cd es-rebuild-spring-boot-starter/console; npm run test -- pagesContract; npm run typecheck`
Expected: 3 passed；typecheck 无错误

- [ ] **Step 6: Commit**

```bash
git add es-rebuild-spring-boot-starter/console/vite.config.ts es-rebuild-spring-boot-starter/console/vitest.config.ts es-rebuild-spring-boot-starter/console/src/env.d.ts es-rebuild-spring-boot-starter/console/src/router.ts es-rebuild-spring-boot-starter/console/src/__tests__/pagesContract.spec.ts
git commit -m "feat(console): 导航从 es-console-pages.json 派生（三端唯一事实源）+ 构建期注入 __STARTER_VERSION__"
```

---

### Task 6: 前端页面授权态——store + 路由守卫 + Forbidden 页 + 侧栏过滤（console 前端）

**Files:**
- Modify: `es-rebuild-spring-boot-starter/console/src/stores/auth.ts`
- Modify: `es-rebuild-spring-boot-starter/console/src/router.ts`
- Create: `es-rebuild-spring-boot-starter/console/src/views/ForbiddenView.vue`
- Modify: `es-rebuild-spring-boot-starter/console/src/components/SideNav.vue`
- Modify: `es-rebuild-spring-boot-starter/console/src/App.vue`
- Test: `es-rebuild-spring-boot-starter/console/src/__tests__/pageAccess.spec.ts`

- [ ] **Step 1: 写失败测试**

```ts
/* 2.5.0 菜单 SPI：页面级授权前端判定矩阵——pageAllowed 纯函数（守卫/侧栏/App 复核共用）
   + auth store grantedPages 三态透出（null=未启用 / []=全拒 / 白名单） */
import { beforeEach, describe, expect, it } from 'vitest';
import { createPinia, setActivePinia } from 'pinia';
import { pageAllowed, NAV_ITEMS } from '../router';
import { useAuthStore } from '../stores/auth';

describe('pageAllowed 三态', () => {
  it('null=未启用：全量放行', () => {
    expect(pageAllowed(null, '/overview')).toBe(true);
    expect(pageAllowed(null, '/bulk')).toBe(true);
  });

  it('空数组=全拒：页面路由全灭；非页面路由（/forbidden/未知路径）不拦', () => {
    expect(pageAllowed([], '/overview')).toBe(false);
    expect(pageAllowed([], '/forbidden')).toBe(true);
    expect(pageAllowed([], '/no-such-path')).toBe(true);
  });

  it('白名单：只放行集合内页面', () => {
    expect(pageAllowed(['overview', 'search'], '/overview')).toBe(true);
    expect(pageAllowed(['overview', 'search'], '/search')).toBe(true);
    expect(pageAllowed(['overview', 'search'], '/bulk')).toBe(false);
  });

  it('每个导航项都有 pageKey（守卫取数前提）', () => {
    for (const n of NAV_ITEMS) expect(n.pageKey).toBeTruthy();
  });
});

describe('auth store grantedPages 三态透出', () => {
  beforeEach(() => { setActivePinia(createPinia()); localStorage.clear(); });

  it('me=null（未探测）→ null', () => {
    expect(useAuthStore().grantedPages).toBeNull();
  });

  it('grantedPages 数组 → 原样透出', () => {
    const a = useAuthStore();
    a.me = { username: 'u', role: 'VIEWER', fallback: false, delegated: true, grantedPages: ['search'] };
    expect(a.grantedPages).toEqual(['search']);
  });

  it('grantedPages=[] → []（全拒语义不得折叠成 null）', () => {
    const a = useAuthStore();
    a.me = { username: 'u', role: 'VIEWER', fallback: false, delegated: true, grantedPages: [] };
    expect(a.grantedPages).toEqual([]);
  });

  it('grantedPages=null（宿主未下发/内置身份）→ null', () => {
    const a = useAuthStore();
    a.me = { username: 'admin', role: 'ADMIN', fallback: false, grantedPages: null };
    expect(a.grantedPages).toBeNull();
  });
});
```

- [ ] **Step 2: 跑测试确认红（pageAllowed 未导出）**

Run: `cd es-rebuild-spring-boot-starter/console; npm run test -- pageAccess`
Expected: FAIL（`pageAllowed` 不存在 / 类型错误）

- [ ] **Step 3: auth store 加 grantedPages**

`stores/auth.ts` 第 2 行 `import { ref } from 'vue';` 改为：

```ts
import { computed, ref } from 'vue';
```

`me` 的 ref 类型声明加一行字段：

```ts
  const me = ref<{
    username: string; role: string; fallback: boolean; hasAnyUser?: boolean; delegated?: boolean;
    displayName?: string | null; authSource?: string; attributes?: Record<string, string>;
    grantedPages?: string[] | null; // 2.5.0 菜单 SPI：null=未启用 / []=全拒 / 非空=白名单
  } | null>(null);
```

`isAdmin` 定义上方新增：

```ts
  /** 2.5.0 页面级授权白名单（三态）。路由守卫 / SideNav 过滤 / App.vue 复核共用同一真源。 */
  const grantedPages = computed<readonly string[] | null>(() => {
    const gp = me.value?.grantedPages;
    return Array.isArray(gp) ? gp : null;
  });
```

return 语句尾部追加 grantedPages：

```ts
  return { me, showLogin, probed, probe, login, logout, requireLogin, isAdmin, atLeastOperator, grantedPages };
```

- [ ] **Step 4: router.ts 加 pageAllowed + Forbidden 路由 + 守卫**

文件顶部 import 区加：

```ts
import { useAuthStore } from './stores/auth';
```

`NAV_ITEMS` 导出之后、`createRouter` 之前加：

```ts
/* 2.5.0 页面级授权判定（纯函数，守卫/侧栏/App.vue 复核共用）：
   grantedPages=null 未启用（内置身份/宿主未下发/逃生阀/probe 未完成）→ 全量放行；
   非页面路由（/forbidden、404、legacy 重定向）不拦——否则全拒用户连提示页都进不去。 */
export function pageAllowed(grantedPages: readonly string[] | null, path: string): boolean {
  if (grantedPages == null) return true;
  const item = NAV_ITEMS.find(n => n.path === path);
  if (!item) return true;
  return grantedPages.includes(item.pageKey);
}
```

NotFound 兜底路由前加 Forbidden 路由：

```ts
    /* 2.5.0：页面级授权拒绝落地页（不进 NAV_ITEMS——守卫对非页面路由不拦，全拒用户可达） */
    { path: '/forbidden', component: () => import('./views/ForbiddenView.vue') },
```

`router.onError` 块之后、`router.afterEach` 之前加守卫：

```ts
/* 2.5.0 页面级授权守卫：probe 完成前 grantedPages=null（未启用语义）首屏不拦，
   身份到达后由 App.vue probe().then 复核当前路由兜底纠正 */
router.beforeEach((to) => {
  const auth = useAuthStore();
  if (pageAllowed(auth.grantedPages, to.path)) return true;
  const item = NAV_ITEMS.find(n => n.path === to.path);
  return { path: '/forbidden', query: { page: item!.pageKey, name: item!.name } };
});
```

（`main.ts` 中 pinia 先于 router 挂载已确认，守卫内 `useAuthStore()` 安全。）

- [ ] **Step 5: ForbiddenView.vue**

```vue
<template>
  <div class="forbidden-wrap">
    <NResult status="403" :title="'暂无「' + pageName + '」功能权限'"
             description="当前账号未被授予该功能页面。请联系管理员在宿主系统的角色权限中勾选对应菜单后刷新重试。">
      <template #footer>
        <NButton @click="goHome">回到概览</NButton>
      </template>
    </NResult>
  </div>
</template>

<script setup lang="ts">
/* 2.5.0 菜单 SPI：页面级授权拒绝落地页。pageName 来自守卫 query（契约页面名） */
import { computed } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { NButton, NResult } from 'naive-ui';

const route = useRoute();
const router = useRouter();
const pageName = computed(() => String(route.query.name || '该页面'));
function goHome() { router.replace('/'); }
</script>

<style scoped>
.forbidden-wrap { display: flex; align-items: center; justify-content: center; min-height: 60vh; }
</style>
```

- [ ] **Step 6: SideNav 过滤 + App.vue 复核**

`SideNav.vue` script import 区（`import { useAppStore } from '../stores/app';` 附近）加：

```ts
import { useAuthStore } from '../stores/auth';
```

`const route = useRoute();` 后加：

```ts
const auth = useAuthStore();
```

`grouped` computed 改为（加授权过滤条件——组内全灭时 `.filter(g => g.items.length)` 天然整组隐藏）：

```ts
const grouped = computed(() => {
  const q = navQuery.value.trim().toLowerCase();
  const gp = auth.grantedPages; // 2.5.0：null=未启用全量可见；白名单外页面连入口都不露
  return NAV_GROUPS
    .map(g => ({
      id: g.id as string, name: g.name,
      items: NAV_ITEMS.filter(i => i.group === g.id
        && (gp == null || gp.includes(i.pageKey))
        && (!q || i.name.toLowerCase().includes(q) || i.path.toLowerCase().includes(q))),
    }))
    .filter(g => g.items.length);
});
```

`App.vue` 第 73 行 `import { NAV_ITEMS } from './router';` 改为：

```ts
import { NAV_ITEMS, pageAllowed } from './router';
```

`onMounted` 中 `auth.probe().finally(() => store.loadIndices());` 一行改为：

```ts
  // R34：先探身份再拉索引，401 会自动弹登录遮罩
  // 2.5.0：probe 完成前守卫按「未启用」放行，身份到达后复核当前路由（迟到白名单补救）
  auth.probe().then(() => {
    const item = NAV_ITEMS.find(n => n.path === router.currentRoute.value.path);
    if (item && !pageAllowed(auth.grantedPages, item.path)) {
      router.replace({ path: '/forbidden', query: { page: item.pageKey, name: item.name } });
    }
  }).finally(() => store.loadIndices());
```

- [ ] **Step 7: 跑测试确认绿 + typecheck + 全量 vitest 回归**

Run: `cd es-rebuild-spring-boot-starter/console; npm run test -- pageAccess; npm run typecheck; npm run test`
Expected: pageAccess 8 passed；typecheck 无错误；全量 vitest 无新增失败

- [ ] **Step 8: Commit**

```bash
git add es-rebuild-spring-boot-starter/console/src/stores/auth.ts es-rebuild-spring-boot-starter/console/src/router.ts es-rebuild-spring-boot-starter/console/src/views/ForbiddenView.vue es-rebuild-spring-boot-starter/console/src/components/SideNav.vue es-rebuild-spring-boot-starter/console/src/App.vue es-rebuild-spring-boot-starter/console/src/__tests__/pageAccess.spec.ts
git commit -m "feat(console): 页面级授权前端态——grantedPages 三态 + 路由守卫 + Forbidden 页 + 侧栏过滤 + probe 复核"
```

---

### Task 7: 宿主主题跟随——settings 第四档 `host` + URL/postMessage 双通道（console 前端）

**Files:**
- Create: `es-rebuild-spring-boot-starter/console/src/utils/hostTheme.ts`
- Modify: `es-rebuild-spring-boot-starter/console/src/stores/app.ts`
- Modify: `es-rebuild-spring-boot-starter/console/index.html`
- Modify: `es-rebuild-spring-boot-starter/console/src/App.vue`
- Modify: `es-rebuild-spring-boot-starter/console/src/components/TopBar.vue`
- Test: `es-rebuild-spring-boot-starter/console/src/__tests__/hostTheme.spec.ts`

**语义定稿（实现前必读）：**
- `host` 是**设置第四档**，与 dark/light/auto 平级：选中即「跟随宿主」；宿主未接入时按 dark 兜底，永不裸奔
- **用户覆盖反超**：`setHostTheme` 只在当前档位为 `host` 时重应用主题；用户手切其他档后宿主热推不再生效——「我点了就该听我的」
- 嵌入态（iframe）默认档=host（localStorage 已有显式选择者优先——用户上次的覆盖选择要活过刷新）；非嵌入态行为与 2.4.x 完全一致（默认 dark）
- 首屏防闪：宿主在 iframe src 拼 `?hostTheme=dark|light`，`index.html` 内联 script 首帧前落底色
- 热切换：宿主主题变化时 postMessage `{ type:'es-console-host-theme', mode:'dark'|'light' }`；首握 token 消息可顺带带 `theme` 字段

- [ ] **Step 1: 写失败测试**

```ts
/* 2.5.0 宿主主题跟随：readUrlHostTheme 纯函数 + app store host 档矩阵。
   注意边界：happy-dom 中 window.parent===window 不可桩，「嵌入态默认 host 档」分支
   无法单测——此处只覆盖纯函数与显式 setTheme('host') 后的行为，嵌入默认档列入 Task 13 真机验证。 */
import { beforeEach, describe, expect, it } from 'vitest';
import { createPinia, setActivePinia } from 'pinia';
import { readUrlHostTheme } from '../utils/hostTheme';
import { useAppStore } from '../stores/app';

describe('readUrlHostTheme', () => {
  it('dark → dark', () => { expect(readUrlHostTheme('?hostTheme=dark')).toBe('dark'); });
  it('light → light', () => { expect(readUrlHostTheme('?hostTheme=light')).toBe('light'); });
  it('混在其他参数中也能命中', () => { expect(readUrlHostTheme('?a=1&hostTheme=light&b=2')).toBe('light'); });
  it('非法值 → null（dark 兜底由调用方做，不在纯函数里藏默认值）', () => {
    expect(readUrlHostTheme('?hostTheme=blue')).toBeNull();
  });
  it('无参数 → null', () => {
    expect(readUrlHostTheme('')).toBeNull();
    expect(readUrlHostTheme('?a=1')).toBeNull();
  });
});

describe('app store host 档', () => {
  beforeEach(() => {
    setActivePinia(createPinia());
    localStorage.clear();
    delete document.documentElement.dataset.theme;
    document.documentElement.style.background = '';
  });

  it('setTheme(\'host\') 后 effectiveTheme 跟随 hostTheme 值，applyTheme 落 dataset', () => {
    const s = useAppStore();
    s.setTheme('host');
    expect(s.settings.theme).toBe('host');
    expect(['dark', 'light']).toContain(s.effectiveTheme);
    expect(document.documentElement.dataset.theme).toBe(s.effectiveTheme);
  });

  it('host 档：setHostTheme 切换立即重应用（dataset 翻转 + style.background 同步）', () => {
    const s = useAppStore();
    s.setTheme('host');
    const before = s.effectiveTheme;
    s.setHostTheme(before === 'dark' ? 'light' : 'dark');
    expect(s.effectiveTheme).toBe(before === 'dark' ? 'light' : 'dark');
    expect(document.documentElement.dataset.theme).toBe(s.effectiveTheme);
    expect(document.documentElement.style.background).toBeTruthy();
  });

  it('用户覆盖反超：切到 dark 后宿主热推不再生效', () => {
    const s = useAppStore();
    s.setTheme('host');
    s.setHostTheme('light');
    s.setTheme('dark'); // 用户手动选择
    s.setHostTheme('light'); // 宿主再热推
    expect(s.effectiveTheme).toBe('dark');
    expect(document.documentElement.dataset.theme).toBe('dark');
  });

  it('localStorage 已有显式选择时保持该选择（覆盖选择要活过刷新）', () => {
    localStorage.setItem('es_theme', 'light');
    setActivePinia(createPinia()); // 触发 store 重新初始化
    const s = useAppStore();
    expect(s.settings.theme).toBe('light');
  });

  it('非法 hostTheme 值被钳回 dark', () => {
    const s = useAppStore();
    s.setTheme('host');
    s.setHostTheme('blue' as any);
    expect(s.effectiveTheme).toBe('dark');
  });

  it('cycleTheme 四档循环含 host，且从 host 能继续切走', () => {
    const s = useAppStore();
    s.setTheme('host');
    s.cycleTheme();
    expect(s.settings.theme).not.toBe('host');
    expect(['dark', 'light', 'auto']).toContain(s.settings.theme);
  });
});
```

- [ ] **Step 2: 跑测试确认红**

Run: `cd es-rebuild-spring-boot-starter/console; npm run test -- hostTheme`
Expected: FAIL（`../utils/hostTheme` 模块不存在 / `setHostTheme` 不存在 / `setTheme` 不接受 `'host'`）

- [ ] **Step 3: utils/hostTheme.ts + app.ts 改造**

新建 `es-rebuild-spring-boot-starter/console/src/utils/hostTheme.ts`：

```ts
/* 2.5.0 宿主主题跟随（菜单 SPI 配套）：嵌入 iframe 时 console 可跟随宿主明暗。
   双通道：URL ?hostTheme= 防首屏闪（index.html 内联 script 与本 store 初始化各读一次）；
   postMessage es-console-host-theme 做运行期热切。用户手切主题档即反超（见 app store setHostTheme）。 */
export type HostThemeMode = 'dark' | 'light';

/** 从查询串解析 hostTheme（非法/缺省 → null，调用方兜底）。 */
export function readUrlHostTheme(search?: string): HostThemeMode | null {
  const raw = typeof search === 'string' ? search
    : (typeof window !== 'undefined' ? window.location.search : '');
  const v = new URLSearchParams(raw).get('hostTheme');
  return v === 'dark' || v === 'light' ? v : null;
}
```

`app.ts` 文件顶部 import 区加：

```ts
import { readUrlHostTheme } from '../utils/hostTheme';
import type { HostThemeMode } from '../utils/hostTheme';
```

`/* 主题：dark/light/auto（auto 跟随系统 prefers-color-scheme） */` 注释与 `systemDark` 定义之间插入：

```ts
  /* 2.5.0 宿主主题跟随：settings.theme 第四档 'host'（跟随宿主明暗）。
     hostTheme 初始值取 URL 参数（与 index.html 防闪脚本同源），非法/缺省钳回 dark——
     宿主未接入时按深色兜底，永不出现无主题裸奔。 */
  const hostTheme = ref<HostThemeMode>(readUrlHostTheme() ?? 'dark');
  const embedded = typeof window !== 'undefined' && window.parent !== window;
```

settings 初始化中 theme 一行（第 264 行）改为：

```ts
    theme: (localStorage.getItem('es_theme') as 'dark' | 'light' | 'auto' | 'host')
      || (embedded ? 'host' : 'dark'),
```

`effectiveTheme` 定义改为：

```ts
  const effectiveTheme = computed<'dark' | 'light'>(() => {
    const t = settings.value.theme;
    if (t === 'host') return hostTheme.value;
    return t === 'auto' ? (systemDark.value ? 'dark' : 'light') : t;
  });
```

`setTheme` / `cycleTheme` 整段（第 290~299 行）替换为：

```ts
  function setTheme(t: 'dark' | 'light' | 'auto' | 'host') {
    settings.value.theme = t;
    localStorage.setItem('es_theme', t);
    applyTheme();
  }
  function cycleTheme() {
    const order: ('dark' | 'light' | 'auto' | 'host')[] = ['dark', 'light', 'auto', 'host'];
    const i = order.indexOf(settings.value.theme);
    setTheme(order[(i + 1) % order.length]);
  }
  /* 宿主热切主题：仅当前档位为 host 时重应用——用户手切其他档即反超，宿主热推不再生效。
     非法值钳回 dark（与初始化同策略）。 */
  function setHostTheme(mode: string) {
    hostTheme.value = mode === 'light' ? 'light' : 'dark';
    if (settings.value.theme === 'host') applyTheme();
  }
```

return 语句（第 336 行）中 `effectiveTheme, setTheme, cycleTheme` 之后加 `, hostTheme, setHostTheme`（即 `... setTheme, cycleTheme, hostTheme, setHostTheme, target, ...`）。

- [ ] **Step 4: index.html 防闪扩展**

第 11 行内联 script 整行替换为：

```html
  <script>try{var ht=new URLSearchParams(location.search).get('hostTheme');var t=localStorage.getItem('es_theme');var light=ht==='light'||(!ht&&(t==='light'||(t==='auto'&&!matchMedia('(prefers-color-scheme: dark)').matches)));if(light){document.documentElement.style.background='#f7f8fa';}}catch(e){}</script>
```

（语义：iframe 带 `hostTheme=light` 时无论本地档位如何首帧即浅底；无参数时维持 2.4.x 的本地档位判定。`hostTheme=dark` 无需动作——默认深底。）

- [ ] **Step 5: App.vue onHostMessage 扩展**

`onHostMessage` 函数（第 275~281 行）整段替换为：

```ts
/* iframe 嵌入：宿主 postMessage 下发凭证与主题。
   token 消息可顺带带 theme 字段（首握一次到位）；es-console-host-theme 是运行期热切通道。
   用户手切主题档后宿主热推不再生效（反超语义在 store.setHostTheme）。 */
function onHostMessage(e: MessageEvent) {
  const d = e.data;
  if (!d || typeof d !== 'object') return;
  if (d.type === 'es-console-host-token' && typeof d.token === 'string') {
    setToken(d.token);
    if (d.theme === 'dark' || d.theme === 'light') store.setHostTheme(d.theme);
    auth.probe().then(() => store.loadIndices());
  } else if (d.type === 'es-console-host-theme') {
    store.setHostTheme(String(d.mode || ''));
  }
}
```

确认 `onMounted` 中 `window.addEventListener('message', onHostMessage)` 已存在（2.4.x 已有），无需新增。

- [ ] **Step 6: TopBar host 档图标与文案**

第 67 行 lucide import 中 `Monitor,` 后加 `MonitorSmartphone,`。

`themeIcon` / `themeLabel`（第 111~118 行）替换为：

```ts
const themeIcon = computed(() => {
  const t = store.settings.theme;
  return t === 'light' ? Sun : t === 'auto' ? Monitor : t === 'host' ? MonitorSmartphone : Moon;
});
const themeLabel = computed(() => {
  const t = store.settings.theme;
  return t === 'light' ? '浅色' : t === 'auto' ? '跟随系统 (当前 ' + store.effectiveTheme + ')'
    : t === 'host' ? '跟随宿主 (当前 ' + store.effectiveTheme + ')' : '深色';
});
```

- [ ] **Step 7: 跑测试确认绿 + typecheck + 全量 vitest 回归**

Run: `cd es-rebuild-spring-boot-starter/console; npm run test -- hostTheme; npm run typecheck; npm run test`
Expected: hostTheme 11 passed；typecheck 无错误；全量 vitest 无新增失败

- [ ] **Step 8: Commit**

```bash
git add es-rebuild-spring-boot-starter/console/src/utils/hostTheme.ts es-rebuild-spring-boot-starter/console/src/stores/app.ts es-rebuild-spring-boot-starter/console/index.html es-rebuild-spring-boot-starter/console/src/App.vue es-rebuild-spring-boot-starter/console/src/components/TopBar.vue es-rebuild-spring-boot-starter/console/src/__tests__/hostTheme.spec.ts
git commit -m "feat(console): 宿主主题跟随——settings 第四档 host + URL 防闪 + postMessage 热切 + 用户覆盖反超"
```

---

### Task 8: 接入文档抽屉——integrationGuide 数据 + NDrawer 组件 + TopBar 入口（console 前端）

**Files:**
- Create: `es-rebuild-spring-boot-starter/console/src/data/integrationGuide.ts`
- Create: `es-rebuild-spring-boot-starter/console/src/components/IntegrationGuide.vue`
- Modify: `es-rebuild-spring-boot-starter/console/src/components/TopBar.vue`
- Test: `es-rebuild-spring-boot-starter/console/src/__tests__/integrationGuide.spec.ts`

**设计要点：**
- 文档内容是**数据文件**而非散落模板字符串：5 节（Maven 依赖/静态页接入/iframe 嵌入与鉴权委托/菜单 SPI 细粒度授权/宿主主题跟随），版本号从 `__STARTER_VERSION__`（Task 5 构建期注入）单点拼装，升级版本无需改文案
- 宿主侧对接片段（quotehub 形态）作为参考代码内嵌在 menu-spi 节——接入方复制后改包名即可用
- 入口放 TopBar 主题按钮左侧（BookOpen 图标），抽屉宽 560px

- [ ] **Step 1: 写失败测试**

```ts
/* 2.5.0 接入文档抽屉：节结构完整 + 版本号形态钉死（防构建注入回归成 SNAPSHOT 或变量名裸奔）
   + Maven 坐标与当前注入版本一致（防文档与产物脱节） */
import { describe, expect, it } from 'vitest';
import { GUIDE_SECTIONS, STARTER_VERSION, mavenCoordinate } from '../data/integrationGuide';

describe('integrationGuide 数据', () => {
  it('5 节齐备且 id 稳定（宿主/用户可能按 id 锚点分享）', () => {
    expect(GUIDE_SECTIONS.map(s => s.id)).toEqual([
      'maven', 'static-page', 'iframe', 'auth', 'menu-spi',
    ]);
  });

  it('每节有标题与正文，正文非空', () => {
    for (const s of GUIDE_SECTIONS) {
      expect(s.title.length).toBeGreaterThan(0);
      expect(s.body.trim().length).toBeGreaterThan(0);
    }
  });

  it('STARTER_VERSION 是 RELEASE 形态（构建期注入真实版本，非占位符）', () => {
    expect(STARTER_VERSION).toMatch(/^\d+\.\d+\.\d+\.RELEASE$/);
  });

  it('mavenCoordinate 坐标 = com.innodealing:es-rebuild-spring-boot-starter:<注入版本>', () => {
    expect(mavenCoordinate()).toBe(
      'com.innodealing:es-rebuild-spring-boot-starter:' + STARTER_VERSION);
  });

  it('menu-spi 节包含 perms 前缀约定（接入方契约）', () => {
    const spi = GUIDE_SECTIONS.find(s => s.id === 'menu-spi')!;
    expect(spi.body).toContain('ops:es-console:page:');
  });
});
```

- [ ] **Step 2: 跑测试确认红**

Run: `cd es-rebuild-spring-boot-starter/console; npm run test -- integrationGuide`
Expected: FAIL（`../data/integrationGuide` 模块不存在）

- [ ] **Step 3: data/integrationGuide.ts**

```ts
/* 2.5.0 接入文档（顶栏抽屉展示）：内容是数据不是模板——5 节覆盖接入全路径，
   版本号从 __STARTER_VERSION__（vite define 构建期注入，见 Task 5）单点拼装，
   升版本只改 pom，文档自动跟随。宿主侧代码片段按 quotehub 形态给出，接入方复制改包名即可。 */

export interface GuideSection {
  id: string;
  title: string;
  body: string;
}

/** starter 当前版本（构建期注入；vitest 同样经 define 注入，见 vitest.config.ts） */
export const STARTER_VERSION: string = __STARTER_VERSION__;

/** Maven 坐标单点拼装——所有节的坐标引用统一走这里 */
export function mavenCoordinate(): string {
  return 'com.innodealing:es-rebuild-spring-boot-starter:' + STARTER_VERSION;
}

export const GUIDE_SECTIONS: GuideSection[] = [
  {
    id: 'maven',
    title: '1. 引入 Maven 依赖',
    body: `在宿主工程 pom.xml 中加入：

<dependency>
  <groupId>com.innodealing</groupId>
  <artifactId>es-rebuild-spring-boot-starter</artifactId>
  <version>${STARTER_VERSION}</version>
</dependency>

坐标：${mavenCoordinate()}

注意：宿主若自带 ES 客户端栈，版本决定权在宿主（starter 侧 ES 依赖为 provided）。
目标集群 ES 7.10 时建议钉住 <elasticsearch.version>7.10.2</elasticsearch.version>，
否则 Spring Boot 默认仲裁到 7.17.x 与服务端存在兼容风险。`,
  },
  {
    id: 'static-page',
    title: '2. 静态页接入（免登录直达）',
    body: `starter 自带两个直达页（无需前端工程即可用）：

  /es-rebuild.html   —— ES 控制台（本面板）
  /es-xmigrate.html  —— 跨集群迁移向导

宿主 Security 只需放行静态路径与 API 前缀，鉴权由 starter 的 ConsoleAuthInterceptor 完成：

  .antMatchers("/internal/es/**").permitAll()
  .antMatchers("/es-rebuild.html", "/es-xmigrate.html", "/console/**").permitAll()

默认开启内置 token 鉴权（兜底账号 admin），可通过 es.rebuild.console.auth.enabled=false 关闭。`,
  },
  {
    id: 'iframe',
    title: '3. iframe 嵌入与鉴权委托',
    body: `嵌入宿主页面后，可实现「宿主登录态直通控制台、免二次登录」：

① 宿主后端实现 com.innodealing.es.rebuild.auth.ConsoleAuthDelegate 并注册为 Spring Bean：
   - 从请求头 X-Es-Host-Token 读宿主凭证，认出则返回 ConsolePrincipal（含角色映射）
   - 认不出返回 null，自动交回控制台内置 token 鉴权（不视为失败）

② 宿主前端在 iframe 就绪握手后下发凭证：
   window.addEventListener('message', (e) => {
     if (e.data?.type === 'es-console-ready') {
       iframe.contentWindow.postMessage(
         { type: 'es-console-host-token', token: <宿主JWT> }, '*');
     }
   });

③ 凭证变化（重新登录）时重发同一消息即可，控制台会重新探测身份。`,
  },
  {
    id: 'auth',
    title: '4. 角色与页面级权限（菜单 SPI）',
    body: `控制台两级权限：

角色级（内置）：VIEWER 只读 / OPERATOR 可执行写操作 / ADMIN 全部 + 用户管理。
宿主委托鉴权时在 ConsolePrincipal 中下发 ConsoleRole。

页面级（2.5.0 菜单 SPI）：宿主可按 53 个功能页粒度授权。
ConsolePrincipal 第 7 参 grantedPages：
  null      —— 不启用页面级（全量放行，默认）
  空集合    —— 全拒（只看到 Forbidden 页）
  非空集合  —— 页面 key 白名单（key 清单见 META-INF/es-console-pages.json）

逃生阀：es.rebuild.console.page-auth.enabled=false 可整体关闭页面级拦截。`,
  },
  {
    id: 'menu-spi',
    title: '5. 菜单注册与主题跟随（宿主侧对接）',
    body: `【菜单注册】starter classpath 提供 com.innodealing.es.rebuild.console.ConsolePageCatalog，
宿主启动时直读契约注册菜单（12 目录 + 53 页面按钮），perms 约定：
  ops:es-console:page:{页面key}

授权查询：从用户权限集合中筛 ops:es-console:page: 前缀、剥前缀即 grantedPages。
参考实现（quotehub 形态，复制后改包名）：

  Set<String> granted = new LinkedHashSet<>();
  for (String p : permsOfUser) {
    if (p.startsWith("ops:es-console:page:")) {
      granted.add(p.substring("ops:es-console:page:".length()));
    }
  }
  return new ConsolePrincipal(username, role, false, true, nickname, attrs, granted);

【主题跟随】iframe src 拼 ?hostTheme=dark|light 防首屏闪；
主题切换时 postMessage { type:'es-console-host-theme', mode:'dark'|'light' } 热切。
用户也可在控制台顶栏手切主题档反超宿主（host 档才吃热推）。`,
  },
];
```

- [ ] **Step 4: IntegrationGuide.vue 组件**

```vue
<template>
  <NDrawer :show="show" :width="560" placement="right" @update:show="v => emit('update:show', v)">
    <NDrawerContent title="接入文档" closable>
      <div class="ig-meta mono">{{ coordinate }}</div>
      <div v-for="s in sections" :key="s.id" class="ig-sec">
        <div class="ig-sec-t">{{ s.title }}</div>
        <pre class="ig-sec-b">{{ s.body }}</pre>
      </div>
    </NDrawerContent>
  </NDrawer>
</template>

<script setup lang="ts">
/* 2.5.0 接入文档抽屉：内容来自 data/integrationGuide.ts（数据与展示分离，版本号构建期注入） */
import { computed } from 'vue';
import { NDrawer, NDrawerContent } from 'naive-ui';
import { GUIDE_SECTIONS, mavenCoordinate } from '../data/integrationGuide';

defineProps<{ show: boolean }>();
const emit = defineEmits<{ (e: 'update:show', v: boolean): void }>();

const sections = GUIDE_SECTIONS;
const coordinate = computed(() => mavenCoordinate());
</script>

<style scoped>
.ig-meta { font-size: 11px; color: var(--tx2); margin-bottom: 12px; user-select: all; }
.ig-sec { margin-bottom: 18px; }
.ig-sec-t { font-size: 13px; font-weight: 600; margin-bottom: 6px; }
.ig-sec-b {
  margin: 0; padding: 10px 12px; font-size: 11.5px; line-height: 1.7;
  font-family: var(--mono); white-space: pre-wrap; word-break: normal; overflow-wrap: anywhere;
  background: var(--code-bg); border: 1px solid var(--line); border-radius: 6px;
}
</style>
```

- [ ] **Step 5: TopBar 入口**

第 67 行 lucide import 中 `BellRing,` 前加 `BookOpen,`；naive-ui import 行加 NDrawer 不需要（抽屉在子组件内）。

主题按钮（`store.cycleTheme()` 那个 button）**之前**插入：

```vue
      <button class="btn ghost sm" title="接入文档（Maven 坐标 / iframe 嵌入 / 菜单 SPI）" @click="showGuide = true">
        <BookOpen :size="13" />
      </button>
```

`</header>` 结束前（`</div>` 之后）挂抽屉：

```vue
    <IntegrationGuide v-model:show="showGuide" />
```

script 中加：

```ts
import IntegrationGuide from './IntegrationGuide.vue';

const showGuide = ref(false);
```

（`ref` 已在第 64 行 import 中，无需新增。）

- [ ] **Step 6: 跑测试确认绿 + typecheck + 全量 vitest 回归**

Run: `cd es-rebuild-spring-boot-starter/console; npm run test -- integrationGuide; npm run typecheck; npm run test`
Expected: integrationGuide 5 passed；typecheck 无错误；全量 vitest 无新增失败

- [ ] **Step 7: Commit**

```bash
git add es-rebuild-spring-boot-starter/console/src/data/integrationGuide.ts es-rebuild-spring-boot-starter/console/src/components/IntegrationGuide.vue es-rebuild-spring-boot-starter/console/src/components/TopBar.vue es-rebuild-spring-boot-starter/console/src/__tests__/integrationGuide.spec.ts
git commit -m "feat(console): 接入文档抽屉——5 节接入指南（坐标构建期注入）+ TopBar 入口"
```

---

### Task 9: 发布 2.5.0.RELEASE——版本升级 + 全量回归 + 核字节 + deploy（starter）

**Files:**
- Modify: `es-rebuild-spring-boot-starter/pom.xml`
- Modify: `es-rebuild-spring-boot-starter/README.md`
- Modify: `README.md`（仓根 starter 索引表）

- [ ] **Step 1: 版本号 2.4.0.RELEASE → 2.5.0.RELEASE**

`es-rebuild-spring-boot-starter/pom.xml` 第 18 行：

```xml
<version>2.5.0.RELEASE</version>
```

（版本形态纪律：`x.y.z.RELEASE`——nexus thirdparty 只收 release，SNAPSHOT 一律 400。）

- [ ] **Step 2: starter README 增补 2.5.0 说明**

`es-rebuild-spring-boot-starter/README.md` 的「功能」或变更记录区追加：

```markdown
## 2.5.0.RELEASE 新增

- **菜单 SPI（页面级授权）**：`META-INF/es-console-pages.json` 为 12 组 53 页唯一事实源；
  `ConsolePageCatalog` 供宿主启动期直读注册菜单；`ConsolePrincipal` 第 7 参 `grantedPages`
  下发页面白名单（null=不启用 / 空集=全拒 / 非空=白名单）；拦截器页面门先于角色门，
  逃生阀 `es.rebuild.console.page-auth.enabled=false`。
- **接入文档入口**：控制台顶栏书本图标打开接入文档抽屉（Maven 坐标 / 静态页 / iframe
  鉴权委托 / 菜单 SPI / 主题跟随），版本号构建期注入与产物一致。
- **宿主主题跟随**：iframe src 拼 `?hostTheme=dark|light` 防首屏闪；postMessage
  `es-console-host-theme` 热切；控制台主题第四档「跟随宿主」，用户手切即反超。
```

- [ ] **Step 3: 仓根 README 索引表更新**

仓根 `README.md` starter 索引表中 `es-rebuild-spring-boot-starter` 一行的版本列改为
`2.5.0.RELEASE`，用途列补「菜单 SPI / 接入文档 / 宿主主题跟随」。

- [ ] **Step 4: 前端全量回归**

Run: `cd es-rebuild-spring-boot-starter/console; npm run test; npm run typecheck; npm run build`
Expected: vitest 全绿（含新增 pagesContract 3 + pageAccess 8 + hostTheme 11 + integrationGuide 5）；
typecheck 无错误；build 成功（产物在 `../src/main/resources/static/console/`）

- [ ] **Step 5: 后端全量构建**

Run: `cd es-rebuild-spring-boot-starter; mvn -o clean package`
Expected: `BUILD SUCCESS`（含 Task 1/3/4 新增测试；若因父 pom 未在本地仓失败，去掉 `-o` 重跑）

- [ ] **Step 6: 核字节（本仓最该守住的一条，务必实跑而非目测）**

```powershell
cd es-rebuild-spring-boot-starter
jar tf target/es-rebuild-spring-boot-starter-2.5.0.RELEASE.jar | Select-String "BOOT-INF/"   # 期望 0 条
jar tf target/es-rebuild-spring-boot-starter-2.5.0.RELEASE.jar | Select-String "es-console-pages.json"  # 期望 1 条
jar tf target/es-rebuild-spring-boot-starter-2.5.0.RELEASE.jar | Select-String "static/console/index.html"  # 期望 1 条
```

期望：BOOT-INF **0 条**（fat jar 则宿主一个类都找不到，必须回查 spring-boot-maven-plugin
的 `<skip>true</skip>`）；契约 JSON 与 console 静态资产都在 jar 内。

- [ ] **Step 7: Commit + deploy**

```bash
git add es-rebuild-spring-boot-starter/pom.xml es-rebuild-spring-boot-starter/README.md README.md es-rebuild-spring-boot-starter/src
git commit -m "release: es-rebuild-spring-boot-starter 2.5.0.RELEASE——菜单 SPI + 接入文档 + 宿主主题跟随"
cd es-rebuild-spring-boot-starter; mvn clean deploy
```

Expected: deploy 成功（nexus thirdparty 收到 2.5.0.RELEASE）。

- [ ] **Step 8: 验证 nexus 已上架**

```powershell
(Invoke-WebRequest "http://nexus.innodealing.com/nexus/content/repositories/thirdparty/com/innodealing/es-rebuild-spring-boot-starter/2.5.0.RELEASE/" -UseBasicParsing).StatusCode
```

Expected: 200

---

### Task 10: quotehub 菜单注册升级——12 目录 + 53 页面按钮（quotehub 后端）

**Files:**
- Modify: `d:\idea_project\quotehub\backend\pom.xml`（starter 2.4.0 → 2.5.0）
- Modify: `d:\idea_project\quotehub\backend\src\main\java\com\quotehub\admin\config\EsConsoleMenuInitializer.java`
- Test: `d:\idea_project\quotehub\backend\src\test\java\com\quotehub\admin\config\EsConsoleMenuInitializerTest.java`（新建）

**设计定稿：**
- 入口菜单（component=operations/es-console，perms=`ops:es-console:view`）**保留不动**——iframe 页面本体的可见性仍由它控制
- 新增 **12 目录**（type=0，perms=`ops:es-console:dir:{groupId}`，title=契约组名）+ **53 按钮**（type=2，perms=`ops:es-console:page:{key}`，title=`{组名}/{页面名}`）——这些是纯权限载体（不进宿主导航树显示），只供角色管理勾选
- 幂等：按 perms 查重；已存在则同步 title（契约改名跟涨）；admin/manager 两角色全量补授（与现状等价——当前 admin/manager 都能看到整个控制台）
- 旧版本若已注册过入口菜单，不删不动，只补新节点

- [ ] **Step 1: 写失败测试**

```java
package com.quotehub.admin.config;

import com.quotehub.admin.entity.SysMenu;
import com.quotehub.admin.entity.SysRole;
import com.quotehub.admin.mapper.SysMenuMapper;
import com.quotehub.admin.mapper.SysRoleMapper;
import com.quotehub.admin.mapper.SysRoleMenuMapper;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/* 2.5.0 菜单 SPI：EsConsoleMenuInitializer 升级 catalog 驱动——
   12 目录（type=0）+ 53 按钮（type=2）幂等注册，入口菜单保留，admin/manager 补授。
   Mapper 用 JDK 动态代理桩（工程无 mockito），内存表模拟 sys_menu/sys_role_menu。 */
class EsConsoleMenuInitializerTest {

    /** 内存菜单表桩：selectAll/insert/update 走内存 List，id 自增。 */
    static class MenuStore implements InvocationHandler {
        final List<SysMenu> rows = new ArrayList<>();
        private long seq = 0;

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            switch (method.getName()) {
                case "selectAll":
                    return new ArrayList<>(rows);
                case "insert": {
                    SysMenu m = (SysMenu) args[0];
                    m.setId(++seq);
                    rows.add(m);
                    return 1;
                }
                case "update": {
                    SysMenu m = (SysMenu) args[0];
                    for (int i = 0; i < rows.size(); i++) {
                        if (rows.get(i).getId().equals(m.getId())) {
                            rows.set(i, m);
                            return 1;
                        }
                    }
                    return 0;
                }
                default:
                    throw new UnsupportedOperationException(method.getName());
            }
        }

        SysMenuMapper proxy() {
            return (SysMenuMapper) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{SysMenuMapper.class}, this);
        }
    }

    /** 角色桩：admin/manager 两角色。 */
    static class RoleStore implements InvocationHandler {
        final Map<String, SysRole> byKey = new HashMap<>();

        RoleStore() {
            SysRole admin = new SysRole();
            admin.setId(1L);
            admin.setRoleKey("admin");
            byKey.put("admin", admin);
            SysRole manager = new SysRole();
            manager.setId(2L);
            manager.setRoleKey("manager");
            byKey.put("manager", manager);
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            if ("selectByRoleKey".equals(method.getName())) {
                return byKey.get(args[0]);
            }
            throw new UnsupportedOperationException(method.getName());
        }

        SysRoleMapper proxy() {
            return (SysRoleMapper) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{SysRoleMapper.class}, this);
        }
    }

    /** 角色-菜单关联桩：记录 insertBatch 的授权。 */
    static class RoleMenuStore implements InvocationHandler {
        final Map<Long, List<Long>> byRole = new HashMap<>();

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            switch (method.getName()) {
                case "selectMenuIdsByRoleId":
                    return new ArrayList<>(byRole.getOrDefault(args[0], new ArrayList<>()));
                case "insertBatch": {
                    Long roleId = (Long) args[0];
                    @SuppressWarnings("unchecked")
                    List<Long> menuIds = (List<Long>) args[1];
                    byRole.computeIfAbsent(roleId, k -> new ArrayList<>()).addAll(menuIds);
                    return menuIds.size();
                }
                default:
                    throw new UnsupportedOperationException(method.getName());
            }
        }

        SysRoleMenuMapper proxy() {
            return (SysRoleMenuMapper) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{SysRoleMenuMapper.class}, this);
        }
    }

    private EsConsoleMenuInitializer newInitializer(MenuStore menus, RoleStore roles, RoleMenuStore roleMenus) {
        return new EsConsoleMenuInitializer(menus.proxy(), roles.proxy(), roleMenus.proxy());
    }

    @Test
    void 首次运行_注册入口菜单与12目录与53按钮_并授权admin与manager() throws Exception {
        MenuStore menus = new MenuStore();
        RoleStore roles = new RoleStore();
        RoleMenuStore roleMenus = new RoleMenuStore();

        newInitializer(menus, roles, roleMenus).run(null);

        // 1 入口 + 12 目录 + 53 按钮 = 66
        assertEquals(66, menus.rows.size());
        long dirs = menus.rows.stream().filter(m -> Integer.valueOf(0).equals(m.getType())).count();
        long buttons = menus.rows.stream().filter(m -> Integer.valueOf(2).equals(m.getType())).count();
        assertEquals(12, dirs);
        assertEquals(53, buttons);
        // perms 约定
        assertTrue(menus.rows.stream().anyMatch(m -> "ops:es-console:view".equals(m.getPerms())));
        assertTrue(menus.rows.stream().anyMatch(m -> "ops:es-console:dir:search".equals(m.getPerms())));
        assertTrue(menus.rows.stream().anyMatch(m -> "ops:es-console:page:search".equals(m.getPerms())));
        assertTrue(menus.rows.stream().anyMatch(m -> "ops:es-console:page:painless-lab".equals(m.getPerms())));
        // 按钮 title = 组名/页面名
        SysMenu searchBtn = menus.rows.stream()
                .filter(m -> "ops:es-console:page:search".equals(m.getPerms())).findFirst().orElseThrow(AssertionError::new);
        assertTrue(searchBtn.getTitle().contains("/"), "按钮 title 应含 组名/页面名: " + searchBtn.getTitle());
        // admin 与 manager 都被授予全部节点
        assertEquals(66, roleMenus.byRole.get(1L).size());
        assertEquals(66, roleMenus.byRole.get(2L).size());
    }

    @Test
    void 二次运行_幂等不产生重复节点也不重复授权() throws Exception {
        MenuStore menus = new MenuStore();
        RoleStore roles = new RoleStore();
        RoleMenuStore roleMenus = new RoleMenuStore();
        EsConsoleMenuInitializer init = newInitializer(menus, roles, roleMenus);

        init.run(null);
        init.run(null);

        assertEquals(66, menus.rows.size());
        assertEquals(66, roleMenus.byRole.get(1L).stream().distinct().count());
    }

    @Test
    void 既有入口菜单保留_只补新增节点() throws Exception {
        MenuStore menus = new MenuStore();
        // 预置旧版本已注册的入口菜单
        SysMenu legacy = new SysMenu();
        legacy.setParentId(0L);
        legacy.setTitle("ES 控制台");
        legacy.setPath("/operations/es-console");
        legacy.setComponent("operations/es-console");
        legacy.setIcon("DatabaseOutlined");
        legacy.setPerms("ops:es-console:view");
        legacy.setType(1);
        legacy.setSort(98);
        legacy.setVisible(1);
        legacy.setStatus(1);
        menus.proxy().insert(legacy);

        RoleStore roles = new RoleStore();
        RoleMenuStore roleMenus = new RoleMenuStore();
        newInitializer(menus, roles, roleMenus).run(null);

        // 入口不重复建，只新增 12+53
        assertEquals(66, menus.rows.size());
        assertEquals(1, menus.rows.stream().filter(m -> "ops:es-console:view".equals(m.getPerms())).count());
    }

    @Test
    void 契约改名的按钮_已有节点同步title而不新建() throws Exception {
        MenuStore menus = new MenuStore();
        RoleStore roles = new RoleStore();
        RoleMenuStore roleMenus = new RoleMenuStore();
        EsConsoleMenuInitializer init = newInitializer(menus, roles, roleMenus);
        init.run(null);
        // 模拟历史 title（契约后来改名）
        SysMenu btn = menus.rows.stream()
                .filter(m -> "ops:es-console:page:search".equals(m.getPerms())).findFirst().orElseThrow(AssertionError::new);
        btn.setTitle("旧名字");

        init.run(null);

        assertEquals(66, menus.rows.size());
        SysMenu after = menus.rows.stream()
                .filter(m -> "ops:es-console:page:search".equals(m.getPerms())).findFirst().orElseThrow(AssertionError::new);
        assertTrue(after.getTitle().contains("/"), "应同步回契约 title: " + after.getTitle());
    }

    @Test
    void 目录与按钮的父子关系_按钮挂在对应目录下() throws Exception {
        MenuStore menus = new MenuStore();
        RoleStore roles = new RoleStore();
        RoleMenuStore roleMenus = new RoleMenuStore();
        newInitializer(menus, roles, roleMenus).run(null);

        Map<String, Long> dirIdByPerms = new HashMap<>();
        for (SysMenu m : menus.rows) {
            if (Integer.valueOf(0).equals(m.getType())) {
                dirIdByPerms.put(m.getPerms(), m.getId());
            }
        }
        SysMenu searchBtn = menus.rows.stream()
                .filter(m -> "ops:es-console:page:search".equals(m.getPerms())).findFirst().orElseThrow(AssertionError::new);
        assertEquals(dirIdByPerms.get("ops:es-console:dir:search"), searchBtn.getParentId());
    }
}
```

（`SysRole` 为 @Data 实体（`setId/setRoleKey` 由 Lombok 生成），测试桩可直接用；quotehub 测试栈无 mockito，与现有 12 个测试一致，故全部用 JDK 动态代理桩。）

- [ ] **Step 2: 跑测试确认红**

Run: `cd d:\idea_project\quotehub\backend; mvn -o test -Dtest=EsConsoleMenuInitializerTest`
Expected: FAIL（66 节点断言失败——现实现只注册 1 个入口菜单）

- [ ] **Step 3: backend pom 升级 starter 版本**

`pom.xml` 中：

```xml
<dependency>
    <groupId>com.innodealing</groupId>
    <artifactId>es-rebuild-spring-boot-starter</artifactId>
    <version>2.5.0.RELEASE</version>
</dependency>
```

- [ ] **Step 4: EsConsoleMenuInitializer 升级 catalog 驱动**

整文件替换为：

```java
package com.quotehub.admin.config;

import com.innodealing.es.rebuild.console.ConsolePageCatalog;
import com.quotehub.admin.entity.SysMenu;
import com.quotehub.admin.entity.SysRole;
import com.quotehub.admin.mapper.SysMenuMapper;
import com.quotehub.admin.mapper.SysRoleMapper;
import com.quotehub.admin.mapper.SysRoleMenuMapper;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * ES 控制台菜单幂等注册（2.5.0 菜单 SPI 升级）。
 *
 * <p>结构：入口菜单（type=1，iframe 页面本体可见性）保留不动；新增 12 目录（type=0）
 * + 53 页面按钮（type=2）作为<b>纯权限载体</b>——不进宿主导航树显示，只供角色管理勾选，
 * 勾选结果经 {@code selectPermissionsByUserId} 进入 EsConsoleAuthDelegate 下发控制台。</p>
 *
 * <p>页面/目录清单唯一事实源 = starter classpath 的 es-console-pages.json
 * （{@link ConsolePageCatalog} 直读），与控制台导航/拦截器三端同源，契约改名此处 title 跟涨。</p>
 *
 * <p>perms 约定：目录 {@code ops:es-console:dir:{groupId}}、按钮 {@code ops:es-console:page:{key}}；
 * 幂等 = 按 perms 查重，已存在则同步 title；admin/manager 全量补授（与升级前可见性等价）。</p>
 */
@Component
public class EsConsoleMenuInitializer implements ApplicationRunner {

    private static final String COMPONENT = "operations/es-console";
    /** 入口菜单 perms（iframe 页面本体可见性，2.4.x 既有，保留） */
    private static final String ENTRY_PERMS = "ops:es-console:view";
    /** 页面级 perms 前缀（与 EsConsoleAuthDelegate / 控制台接入文档同一约定） */
    public static final String PAGE_PERMS_PREFIX = "ops:es-console:page:";
    public static final String DIR_PERMS_PREFIX = "ops:es-console:dir:";

    private final SysMenuMapper menuMapper;
    private final SysRoleMapper roleMapper;
    private final SysRoleMenuMapper roleMenuMapper;

    public EsConsoleMenuInitializer(SysMenuMapper menuMapper,
                                    SysRoleMapper roleMapper,
                                    SysRoleMenuMapper roleMenuMapper) {
        this.menuMapper = menuMapper;
        this.roleMapper = roleMapper;
        this.roleMenuMapper = roleMenuMapper;
    }

    @Override
    public void run(ApplicationArguments args) {
        ConsolePageCatalog catalog = ConsolePageCatalog.load();
        List<SysMenu> existing = menuMapper.selectAll();
        List<Long> allIds = new ArrayList<>();

        // ① 入口菜单（既有语义不变）
        SysMenu entry = findByPerms(existing, ENTRY_PERMS);
        if (entry == null) {
            entry = createEntryMenu();
            existing.add(entry);
        }
        allIds.add(entry.getId());

        // ② 12 目录（type=0）+ 53 按钮（type=2）
        for (ConsolePageCatalog.Group g : catalog.getGroups()) {
            String dirPerms = DIR_PERMS_PREFIX + g.getId();
            SysMenu dir = findByPerms(existing, dirPerms);
            if (dir == null) {
                dir = createDir(g);
                existing.add(dir);
            } else if (!g.getName().equals(dir.getTitle())) {
                dir.setTitle(g.getName());
                menuMapper.update(dir);
            }
            allIds.add(dir.getId());

            for (ConsolePageCatalog.Page p : catalog.pagesOf(g.getId())) {
                String pagePerms = PAGE_PERMS_PREFIX + p.getKey();
                String title = g.getName() + "/" + p.getName();
                SysMenu btn = findByPerms(existing, pagePerms);
                if (btn == null) {
                    btn = createPageButton(dir, p, title);
                    existing.add(btn);
                } else if (!title.equals(btn.getTitle()) || !dir.getId().equals(btn.getParentId())) {
                    btn.setTitle(title);
                    btn.setParentId(dir.getId());
                    menuMapper.update(btn);
                }
                allIds.add(btn.getId());
            }
        }

        // ③ admin/manager 全量补授（与升级前「两角色可见整个控制台」等价；细粒度裁剪由管理员在角色管理里做）
        assignToRole("admin", allIds);
        assignToRole("manager", allIds);
    }

    private SysMenu findByPerms(List<SysMenu> menus, String perms) {
        for (SysMenu m : menus) {
            if (perms.equals(m.getPerms())) {
                return m;
            }
        }
        return null;
    }

    private SysMenu createEntryMenu() {
        SysMenu menu = new SysMenu();
        menu.setParentId(0L);
        menu.setTitle("ES 控制台");
        menu.setPath("/operations/es-console");
        menu.setComponent(COMPONENT);
        menu.setIcon("DatabaseOutlined");
        menu.setPerms(ENTRY_PERMS);
        menu.setType(1);
        menu.setSort(98);
        menu.setVisible(1);
        menu.setStatus(1);
        menuMapper.insert(menu);
        return menu;
    }

    private SysMenu createDir(ConsolePageCatalog.Group g) {
        SysMenu menu = new SysMenu();
        menu.setParentId(0L);
        menu.setTitle(g.getName());
        menu.setPerms(DIR_PERMS_PREFIX + g.getId());
        menu.setType(0);
        menu.setSort(100 + g.getSort());
        menu.setVisible(0); // 纯权限载体，不进宿主导航树
        menu.setStatus(1);
        menuMapper.insert(menu);
        return menu;
    }

    private SysMenu createPageButton(SysMenu dir, ConsolePageCatalog.Page p, String title) {
        SysMenu menu = new SysMenu();
        menu.setParentId(dir.getId());
        menu.setTitle(title);
        menu.setPerms(PAGE_PERMS_PREFIX + p.getKey());
        menu.setType(2);
        menu.setSort(0);
        menu.setVisible(0);
        menu.setStatus(1);
        menuMapper.insert(menu);
        return menu;
    }

    private void assignToRole(String roleKey, List<Long> menuIds) {
        SysRole role = roleMapper.selectByRoleKey(roleKey);
        if (role == null || role.getId() == null) {
            return;
        }
        List<Long> owned = roleMenuMapper.selectMenuIdsByRoleId(role.getId());
        List<Long> missing = new ArrayList<>();
        for (Long id : menuIds) {
            if (id != null && (owned == null || !owned.contains(id))) {
                missing.add(id);
            }
        }
        if (!missing.isEmpty()) {
            roleMenuMapper.insertBatch(role.getId(), missing);
        }
    }
}
```

（import 中 `Collections` 不再使用可删；若 SysRoleMenuMapper.insertBatch 对空列表敏感，missing 判空已覆盖。）

- [ ] **Step 5: 跑测试确认绿**

Run: `cd d:\idea_project\quotehub\backend; mvn -o test -Dtest=EsConsoleMenuInitializerTest`
Expected: 5 passed

- [ ] **Step 6: Commit**

```bash
cd d:\idea_project\quotehub
git add backend/pom.xml backend/src/main/java/com/quotehub/admin/config/EsConsoleMenuInitializer.java backend/src/test/java/com/quotehub/admin/config/EsConsoleMenuInitializerTest.java
git commit -m "feat(admin): ES 控制台菜单 SPI——12 目录 + 53 页面按钮幂等注册（catalog 驱动，admin/manager 全量补授）"
```

---

### Task 11: quotehub 鉴权委托下发 grantedPages（quotehub 后端）

**Files:**
- Modify: `d:\idea_project\quotehub\backend\src\main\java\com\quotehub\admin\security\EsConsoleAuthDelegate.java`
- Test: `d:\idea_project\quotehub\backend\src\test\java\com\quotehub\admin\security\EsConsoleAuthDelegateTest.java`（新建）

**设计定稿：**
- 构造器注入 `SysMenuMapper`；`resolveGrantedPages(userId)` = `selectPermissionsByUserId` → 筛 `ops:es-console:page:` 前缀 → 剥前缀 → `LinkedHashSet`
- **空集原样传递**（语义=全拒，用户没有任何页面勾选）——不得折叠成 null（null=不启用页面级）
- admin/manager 默认在 Task 10 已被全量补授，所以只有管理员主动裁剪后用户才会收到子集/空集

- [ ] **Step 1: 写失败测试**

```java
package com.quotehub.admin.security;

import com.innodealing.es.rebuild.auth.ConsolePrincipal;
import com.innodealing.es.rebuild.auth.ConsoleRole;
import com.quotehub.admin.entity.SysRole;
import com.quotehub.admin.entity.SysUser;
import com.quotehub.admin.mapper.SysMenuMapper;
import com.quotehub.admin.mapper.SysRoleMapper;
import com.quotehub.admin.mapper.SysUserMapper;
import com.quotehub.admin.service.OnlineSessionService;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;

import javax.crypto.SecretKey;
import javax.servlet.http.HttpServletRequest;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/* 2.5.0 菜单 SPI：EsConsoleAuthDelegate 下发 grantedPages——
   selectPermissionsByUserId → 筛 ops:es-console:page: 前缀 → 剥前缀 → Set，空集原样=全拒。
   Mapper 用 JDK 动态代理桩；JWT 用真实 JwtTokenProvider（JJWT 在测试 classpath）。 */
class EsConsoleAuthDelegateTest {

    private static final String SECRET = "es-console-delegate-test-secret-key-0123456789abcdef";

    /* ---------- 通用代理桩 ---------- */
    private interface Stub extends InvocationHandler {
        default Object notSupported(Method m) { throw new UnsupportedOperationException(m.getName()); }
    }

    private static JwtTokenProvider newTokenProvider() {
        JwtProperties props = new JwtProperties();
        props.setSecret(SECRET);
        props.setExpirationMinutes(60);
        return new JwtTokenProvider(props);
    }

    private static String newToken(String username) {
        SecretKey key = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
        return Jwts.builder().setId("tid-1").setSubject(username)
                .setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + 3600_000))
                .signWith(key, SignatureAlgorithm.HS256).compact();
    }

    private static HttpServletRequest requestWithToken(String token) {
        return (HttpServletRequest) Proxy.newProxyInstance(
                EsConsoleAuthDelegateTest.class.getClassLoader(),
                new Class<?>[]{HttpServletRequest.class},
                (proxy, method, args) -> {
                    if ("getHeader".equals(method.getName())) {
                        return "X-Es-Host-Token".equals(args[0]) ? token : null;
                    }
                    Class<?> rt = method.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class || rt == long.class) return 0;
                    return null;
                });
    }

    private static SysUserMapper userMapperReturning(SysUser user) {
        return (SysUserMapper) Proxy.newProxyInstance(
                EsConsoleAuthDelegateTest.class.getClassLoader(), new Class<?>[]{SysUserMapper.class},
                (proxy, method, args) -> {
                    if ("selectByUsername".equals(method.getName())) return user;
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static SysRoleMapper roleMapperReturning(List<SysRole> roles) {
        return (SysRoleMapper) Proxy.newProxyInstance(
                EsConsoleAuthDelegateTest.class.getClassLoader(), new Class<?>[]{SysRoleMapper.class},
                (proxy, method, args) -> {
                    if ("selectByUserId".equals(method.getName())) return roles;
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static SysMenuMapper menuMapperReturning(List<String> perms) {
        return (SysMenuMapper) Proxy.newProxyInstance(
                EsConsoleAuthDelegateTest.class.getClassLoader(), new Class<?>[]{SysMenuMapper.class},
                (proxy, method, args) -> {
                    if ("selectPermissionsByUserId".equals(method.getName())) return perms;
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static OnlineSessionService noBlacklist() {
        // OnlineSessionService 是普通类（非接口），JDK 代理不适用——匿名子类覆写；
        // 构造器 4 参（RedisTemplate/SysUserMapper/LoginLogService/UserEventPushService）
        // 强转 null 传参，测试只走被覆写的 isTokenBlacklisted
        return new OnlineSessionService((RedisTemplate<String, Object>) null, null, null, null) {
            @Override
            public boolean isTokenBlacklisted(String tokenId) {
                return false;
            }
        };
    }

    private static SysUser activeUser() {
        SysUser u = new SysUser();
        u.setId(7L);
        u.setUsername("bond.ops");
        u.setNickname("债券运营");
        u.setStatus(1);
        return u;
    }

    private static SysRole role(String key) {
        SysRole r = new SysRole();
        r.setRoleKey(key);
        return r;
    }

    private EsConsoleAuthDelegate delegate(SysUser user, List<SysRole> roles, List<String> perms) {
        return new EsConsoleAuthDelegate(newTokenProvider(), noBlacklist(),
                userMapperReturning(user), roleMapperReturning(roles), menuMapperReturning(perms));
    }

    @Test
    void 白名单用户_下发页面key集合() {
        EsConsoleAuthDelegate d = delegate(activeUser(),
                Collections.singletonList(role("viewer")),
                Arrays.asList("ops:es-console:page:search", "ops:es-console:page:bulk", "sys:user:list"));

        ConsolePrincipal p = d.authenticate(requestWithToken(newToken("bond.ops")));

        assertNotNull(p);
        Set<String> granted = p.getGrantedPages();
        assertNotNull(granted, "delegated 用户应下发 grantedPages（空集也不能折叠成 null）");
        assertEquals(2, granted.size());
        assertTrue(granted.contains("search"));
        assertTrue(granted.contains("bulk"));
        // 非 es-console perms 不得混入
        assertTrue(!granted.contains("sys:user:list"));
    }

    @Test
    void 无任何页面勾选_下发空集_全拒语义不折叠() {
        EsConsoleAuthDelegate d = delegate(activeUser(),
                Collections.singletonList(role("viewer")),
                Arrays.asList("sys:user:list", "ops:other:view"));

        ConsolePrincipal p = d.authenticate(requestWithToken(newToken("bond.ops")));

        assertNotNull(p);
        assertNotNull(p.getGrantedPages());
        assertEquals(0, p.getGrantedPages().size());
    }

    @Test
    void 角色映射保持现状_admin映射ADMIN() {
        EsConsoleAuthDelegate d = delegate(activeUser(),
                Collections.singletonList(role("admin")),
                Collections.singletonList("ops:es-console:page:overview"));

        ConsolePrincipal p = d.authenticate(requestWithToken(newToken("bond.ops")));

        assertNotNull(p);
        assertEquals(ConsoleRole.ADMIN, p.getRole());
        assertTrue(p.isDelegated());
    }

    @Test
    void 无token或用户禁用_返回null交回内置鉴权() {
        EsConsoleAuthDelegate d = delegate(activeUser(), Collections.emptyList(), Collections.emptyList());
        assertNull(d.authenticate(requestWithToken(null)));

        SysUser disabled = activeUser();
        disabled.setStatus(0);
        EsConsoleAuthDelegate d2 = delegate(disabled, Collections.emptyList(), Collections.emptyList());
        assertNull(d2.authenticate(requestWithToken(newToken("bond.ops"))));
    }

    @Test
    void perms含null与空串_健壮跳过() {
        EsConsoleAuthDelegate d = delegate(activeUser(),
                Collections.singletonList(role("manager")),
                new ArrayList<>(Arrays.asList(null, "", "ops:es-console:page:search")));

        ConsolePrincipal p = d.authenticate(requestWithToken(newToken("bond.ops")));

        assertNotNull(p);
        assertEquals(Collections.singleton("search"), p.getGrantedPages());
        assertEquals(ConsoleRole.OPERATOR, p.getRole());
    }
}
```

（`OnlineSessionService` 是非 final 普通类，测试用匿名子类覆写 `isTokenBlacklisted`（见 noBlacklist 实现）。`ConsolePrincipal.isDelegated()` 为既有方法、`getGrantedPages()` 为 Task 2 新增，访问器名已钉死。）

- [ ] **Step 2: 跑测试确认红**

Run: `cd d:\idea_project\quotehub\backend; mvn -o test -Dtest=EsConsoleAuthDelegateTest`
Expected: 编译失败（构造器只有 4 参 / `getGrantedPages` 不存在于旧 jar）→ 确认 Task 10 pom 已升 2.5.0 后重跑，FAIL（现实现构造器 4 参、无 grantedPages 下发）

- [ ] **Step 3: EsConsoleAuthDelegate 改造**

import 区加：

```java
import com.quotehub.admin.mapper.SysMenuMapper;
import java.util.LinkedHashSet;
import java.util.Set;
```

字段与构造器改为 5 参：

```java
    private final JwtTokenProvider tokenProvider;
    private final OnlineSessionService onlineSessionService;
    private final SysUserMapper userMapper;
    private final SysRoleMapper roleMapper;
    private final SysMenuMapper menuMapper;

    public EsConsoleAuthDelegate(JwtTokenProvider tokenProvider,
                                 OnlineSessionService onlineSessionService,
                                 SysUserMapper userMapper,
                                 SysRoleMapper roleMapper,
                                 SysMenuMapper menuMapper) {
        this.tokenProvider = tokenProvider;
        this.onlineSessionService = onlineSessionService;
        this.userMapper = userMapper;
        this.roleMapper = roleMapper;
        this.menuMapper = menuMapper;
    }
```

`return new ConsolePrincipal(...)` 一行（第 74~75 行）改为 7 参：

```java
        return new ConsolePrincipal(user.getUsername(), resolveRole(user.getId()), false, true,
                user.getNickname(), attributes.isEmpty() ? null : attributes,
                resolveGrantedPages(user.getId()));
```

`resolveRole` 之后新增：

```java
    /**
     * 2.5.0 菜单 SPI：从用户权限集合提取控制台页面白名单。
     * 筛 {@code ops:es-console:page:} 前缀、剥前缀得页面 key 集合；
     * <b>空集原样返回</b>（语义=全拒，用户一个页面都没勾选），不得折叠成 null（null=不启用页面级）。
     */
    private Set<String> resolveGrantedPages(Long userId) {
        List<String> perms = menuMapper.selectPermissionsByUserId(userId);
        Set<String> granted = new LinkedHashSet<>();
        if (perms != null) {
            for (String p : perms) {
                if (p != null && p.startsWith(EsConsoleMenuInitializer.PAGE_PERMS_PREFIX)) {
                    granted.add(p.substring(EsConsoleMenuInitializer.PAGE_PERMS_PREFIX.length()));
                }
            }
        }
        return granted;
    }
```

import 区再加：

```java
import com.quotehub.admin.config.EsConsoleMenuInitializer;
```

- [ ] **Step 4: 跑测试确认绿**

Run: `cd d:\idea_project\quotehub\backend; mvn -o test -Dtest=EsConsoleAuthDelegateTest`
Expected: 5 passed

- [ ] **Step 5: Commit**

```bash
cd d:\idea_project\quotehub
git add backend/src/main/java/com/quotehub/admin/security/EsConsoleAuthDelegate.java backend/src/test/java/com/quotehub/admin/security/EsConsoleAuthDelegateTest.java
git commit -m "feat(admin): ES 控制台鉴权委托下发页面白名单——perms 前缀过滤，空集=全拒不折叠"
```

---

### Task 12: quotehub 主题下发——iframe src 拼参 + 主题热切（quotehub 前端）

**Files:**
- Modify: `d:\idea_project\quotehub\frontend\src\theme\ThemeProvider.tsx`（导出 DARK_THEMES）
- Modify: `d:\idea_project\quotehub\frontend\src\pages\operations\EsConsolePage.tsx`

**设计定稿：**
- `DARK_THEMES` 从模块局部常量改为 `export`（EsConsolePage 需要判定当前主题明暗）
- iframe src 首屏拼 `?hostTheme=dark|light`（console 端 index.html 内联 script 防首帧闪）
- `themeKey` 变化时 postMessage `es-console-host-theme` 热切（console 端仅 host 档吃热推）

- [ ] **Step 1: ThemeProvider 导出 DARK_THEMES**

第 16 行：

```ts
const DARK_THEMES: ThemeKey[] = ['islands-dark'];
```

改为：

```ts
export const DARK_THEMES: ThemeKey[] = ['islands-dark'];
```

- [ ] **Step 2: EsConsolePage 接入主题**

import 区加：

```ts
import { DARK_THEMES, useQuoteTheme } from '../../theme/ThemeProvider';
```

组件内 `const src = useMemo(...)` 与 `token` 定义改为：

```ts
export default function EsConsolePage() {
  const { themeKey } = useQuoteTheme();
  // 2.5.0 宿主主题跟随：iframe src 拼 hostTheme 防首屏闪（console index.html 内联脚本首帧前读参）
  const hostTheme = DARK_THEMES.includes(themeKey) ? 'dark' : 'light';
  // 后端与前端同域部署（dev 走 vite 代理），es-rebuild.html 会自跳到 ./console/index.html
  const src = useMemo(() => '/quotehub/es-rebuild.html?hostTheme=' + hostTheme, []);
  const iframeRef = useRef<HTMLIFrameElement>(null);
  const token = useAuthStore((state) => state.token);

  // 2.5.0：宿主主题切换时热推 console（仅当 console 主题档为「跟随宿主」时生效，用户手切即反超）
  useEffect(() => {
    const win = iframeRef.current?.contentWindow;
    if (win) {
      win.postMessage({ type: 'es-console-host-theme', mode: hostTheme }, '*');
    }
  }, [hostTheme]);
```

（src 的 useMemo 依赖保持 `[]`：首帧参数固定即可，运行期主题变化走 postMessage 热切，不重建 iframe。）

- [ ] **Step 3: 前端构建验证**

Run: `cd d:\idea_project\quotehub\frontend; npm run build`
Expected: 构建成功，无 TS 错误

- [ ] **Step 4: Commit**

```bash
cd d:\idea_project\quotehub
git add frontend/src/theme/ThemeProvider.tsx frontend/src/pages/operations/EsConsolePage.tsx
git commit -m "feat(admin): ES 控制台主题跟随——iframe src 拼 hostTheme 防闪 + 主题切换 postMessage 热推"
```

---

### Task 13: quotehub 全量回归 + 部署 + 真机验证清单（quotehub）

**Files:**
- 无新文件；执行回归、部署脚本与人工验证

- [ ] **Step 1: 后端全量测试**

Run: `cd d:\idea_project\quotehub\backend; mvn -o clean test`
Expected: 全绿（含新增 EsConsoleMenuInitializerTest 5 + EsConsoleAuthDelegateTest 5）

- [ ] **Step 2: 按部署说明打包发布**

Run: `cd d:\idea_project\quotehub; python release.py`（以 quotehub 仓部署说明为准）
Expected: 发布成功；远端服务重启后菜单表新增 12 目录 + 53 按钮

- [ ] **Step 3: 真机验证清单（逐项勾选）**

**菜单 SPI（页面级授权）：**
- [ ] 用 admin 登录 quotehub → 系统管理 → 角色管理：新建角色 `es-readonly`，菜单权限只勾选「ES 控制台」入口 + `ops:es-console:dir:search` 目录下全部按钮
- [ ] 新建测试用户挂 `es-readonly` → 登录 → 打开 ES 控制台：
  - 侧栏只剩「查询工作台」组（其余组整组隐藏）
  - 手敲 hash 跳 `#/bulk` → 进 Forbidden 页（提示未被授予）
  - F12 直接调 `POST /internal/es/index/cluster/bulk` → 403，body 含 `"page":"bulk"`
  - 共享端点（如 `/internal/es/index/cluster/nodes-stats-brief`）正常 200（不受页面级影响）
- [ ] 把 `es-readonly` 的所有页面按钮取消勾选 → 该用户进控制台：侧栏全空 + 任何页面路由都进 Forbidden（空集=全拒）
- [ ] 内置账号（admin token 直接登录控制台，不走宿主委托）→ 53 页全部可见（null=不启用，逃生语义）

**接入文档：**
- [ ] 控制台顶栏书本图标 → 抽屉打开，5 节齐备，Maven 坐标版本 = 2.5.0.RELEASE

**宿主主题跟随：**
- [ ] quotehub 深色主题下打开控制台：首帧即深色（无白闪）；控制台顶栏主题档显示「跟随宿主 (当前 深色)」
- [ ] quotehub 切浅色 → 控制台无刷新热切浅色
- [ ] 控制台内手切主题为「深色」→ quotehub 再切主题，控制台不再跟随（反超）；刷新后保持深色（localStorage 覆盖存活）

**回归：**
- [ ] onshore-bond-basic 等使用内置 token 直开 `/es-rebuild.html` 的接入方：行为与 2.4.x 一致（53 页全量、无 hostTheme 参数时深色默认）

- [ ] **Step 4: 验证通过后打 tag（两仓）**

```bash
cd d:\idea_project\spring-starter-integration-platform
git tag es-rebuild-v2.5.0.RELEASE
cd d:\idea_project\quotehub
git tag es-console-spi-2.5.0
```

---

## 完成判定（Definition of Done）

1. starter 2.5.0.RELEASE 已 deploy 至 nexus thirdparty，jar 核字节 BOOT-INF=0、契约 JSON 与静态资产在位
2. console 前端 vitest 全绿（新增 27 条：pagesContract 3 + pageAccess 8 + hostTheme 11 + integrationGuide 5）+ typecheck 零错误
3. starter 后端 JUnit 全绿（新增 28 条：catalog 9 + principal 4 + 页面门 9 + me 输出 6）
4. quotehub 后端新增 10 条测试全绿；菜单表 12 目录 + 53 按钮注册成功且幂等
5. Task 13 真机验证清单全部勾选
6. 两仓 commit + tag 完成
