# 资源详情 DDL 展示实施计划（Navicat 风格，在线拉取）

> **For agentic workers:** REQUIRED SUB-SKILL: superpowers:executing-plans（inline 本会话连续执行）。
> Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 详情抽屉「表结构」Tab 展示 Navicat 级完整 DDL（MySQL SHOW CREATE 直通 / PG pg_dump 级
拼装），KAFKA TOPIC 配置与 ES INDEX mapping 定义区同波落地；全部在线只读拉取，零存储零扫描链改动。

**Architecture:** table-metadata 通道 VO 增 `ddl`/`ddlSections`/`ddlTruncated`；PG 拼装器
`PgDdlBuilder`（catalog 系统函数分段拉取 + 段级降级）；KAFKA/ES 各一个懒加载定义端点。
前端 DDL 卡片（自研 SQL tokenizer 高亮 + 复制 + 换行自适应）。

**Tech Stack:** Java 8 + Spring Boot 2.7 + MyBatis + JUnit5 + Mockito；React+TS console。

**Spec:** `docs/superpowers/specs/2026-08-14-resource-detail-ddl-design.md`

**版本：本波发布 1.0.5.RELEASE**（1.0.4 已发 nexus，pom 在 Task 1 bump）。

**纪律：** ① cd infrastructure-spring-boot-starter 跑 mvn；② 输出 Out-File 落盘 + exit 权威；
③ PowerShell 用 `;`；④ TDD 红→绿→变异→提交；⑤ 前端 `cd console && node --test tests/<file>`，
全量 `npm test` + `npx tsc --noEmit`。

**基线（不许回退）：** 后端 2449 / 前端 534 / tsc 绿。

---

## W1 后端 DDL 核心

### Task 1: 版本 bump + VO 扩展 + scanner 接口默认方法

**Files:**
- Modify: `infrastructure-spring-boot-starter/pom.xml`（1.0.4.RELEASE → 1.0.5.RELEASE）
- Modify: `infrastructure-spring-boot-starter/README.md`（坐标引用同步）
- Modify: `src/main/java/io/github/dengmeiluan/infra/vo/InfrastructureTableMetadataVO.java`
- Create: `src/main/java/io/github/dengmeiluan/infra/vo/InfrastructureResourceDefinitionVO.java`
- Modify: `src/main/java/io/github/dengmeiluan/infra/scanner/InfrastructureResourceScanner.java`
- Test: `src/test/java/io/github/dengmeiluan/infra/vo/InfrastructureTableMetadataVOTest.java`（新建）

- [ ] **Step 1: 失败测试**——VO 新字段不可变性 + 旧构造器委托兼容：

```java
@Test
void ddlFieldsAreImmutableAndLegacyConstructorDelegates() {
    InfrastructureTableMetadataVO legacy = new InfrastructureTableMetadataVO(
            "t", "qa", InfrastructureProviderType.NACOS, "i1", "n1", "db",
            Instant.now(), "c", Collections.emptyList(), Collections.emptyList());
    assertNull(legacy.getDdl());           // 旧构造器委托：ddl 空
    assertNull(legacy.getDdlSections());
    assertFalse(legacy.isDdlTruncated());
    InfrastructureTableMetadataVO full = new InfrastructureTableMetadataVO(
            "t", "qa", InfrastructureProviderType.NACOS, "i1", "n1", "db",
            Instant.now(), "c", Collections.emptyList(), Collections.emptyList(),
            "CREATE TABLE t (id bigint);",
            Collections.singletonList(new NameText("trg_a", "CREATE TRIGGER ...")), true);
    assertEquals("CREATE TABLE t (id bigint);", full.getDdl());
    assertThrows(UnsupportedOperationException.class,
            () -> full.getDdlSections().add(new NameText("x", "y")));
    assertTrue(full.isDdlTruncated());
}
```

- [ ] **Step 2: 跑红**（`mvn -o test -Dtest=InfrastructureTableMetadataVOTest` → 编译错）
- [ ] **Step 3: 实现**——VO 加三字段 + 13 参构造器，旧 10 参委托传 null/null/false；
  `NameText` 为 `vo` 包新 @Value 类（name/text 两字段）；
  `InfrastructureResourceDefinitionVO` @Value：`String definitionText`；
  scanner 接口加：

```java
default InfrastructureResourceDefinitionVO topicConfigs(
        InfrastructureSource source, InfrastructureVerificationTarget target) {
    throw new UnsupportedOperationException();
}
default InfrastructureResourceDefinitionVO indexMapping(
        InfrastructureSource source, InfrastructureVerificationTarget target) {
    throw new UnsupportedOperationException();
}
```

- [ ] **Step 4: 跑绿**；pom/README bump 1.0.5
- [ ] **Step 5: 提交** `feat(infra): table-metadata VO ddl fields + scanner definition hooks (1.0.5)`

### Task 2: MySQL 系 SHOW CREATE 直通

**Files:**
- Modify: `src/main/java/io/github/dengmeiluan/infra/scanner/DatabaseResourceScanner.java`
  （`readTableMetadata` L981 return 前 + 新方法 `readMysqlDdl`）
- Test: `src/test/java/io/github/dengmeiluan/infra/scanner/DatabaseResourceScannerTest.java`

- [ ] **Step 1: 失败测试**（mock Connection 形态沿用该类现有夹具）：

```java
@Test
void mysqlTableMetadataCarriesShowCreateDdl() throws Exception {
    // 现有夹具：列/索引查询桩照旧；新增 SHOW CREATE 桩——
    // 语句必须是 SHOW CREATE TABLE `db`.`t`（反引号包裹），返回第二列为 DDL 文本
    // 断言 vo.getDdl() 为 DDL 原文；ddlTruncated=false
}

@Test
void mysqlDdlFailureLeavesFieldsAndIndexesIntact() throws Exception {
    // SHOW CREATE 抛 SQLException → vo.ddl==null，columns/indexes 正常返回（降级不断链）
}

@Test
void mysqlDdlOverLimitIsTruncatedWithFlag() throws Exception {
    // DDL 文本 > 512KB → ddl 截断至 512KB 且 ddlTruncated=true
}
```

- [ ] **Step 2: 跑红**
- [ ] **Step 3: 实现**：

```java
private static final int MAX_DDL_CHARS = 512 * 1024;

private String readMysqlDdl(InfrastructureVerificationTarget target, Connection connection) {
    String sql = "SHOW CREATE TABLE `" + target.getParentPath() + "`.`"
            + target.getResourceName() + "`";
    try (Statement statement = connection.createStatement();
         ResultSet rows = statement.executeQuery(sql)) {
        if (!rows.next()) {
            return null;
        }
        String ddl = rows.getString(2);
        return ddl == null ? null : truncateDdl(ddl);  // truncateDdl 返回原文或截断
    } catch (SQLException exception) {
        log.warn("[DEEP-SCAN] mysql ddl fetch failed table={}: {}",
                target.getResourceName(), exception.getMessage());
        return null;
    }
}
```

截断标记经由成员变量/小结果对象传出（`readMysqlDdl` 返回 `DdlFetch{text, truncated}` 小值对象，
readTableMetadata 组装进 VO）。PG 分支本 Task 传 null（Task 3-5 接入拼装器）。

- [ ] **Step 4: 跑绿 + DatabaseResourceScannerTest 全套件无回退**
- [ ] **Step 5: 变异验证**：把 `rows.getString(2)` 改 `getString(1)` → 测试必红 → 还原
- [ ] **Step 6: 提交** `feat(infra): mysql show-create DDL in table-metadata with truncation guard`

### Task 3: PgDdlBuilder——列段（serial/identity/默认值/非空）

**Files:**
- Create: `src/main/java/io/github/dengmeiluan/infra/scanner/PgDdlBuilder.java`
- Test: `src/test/java/io/github/dengmeiluan/infra/scanner/PgDdlBuilderTest.java`

设计：PgDdlBuilder 为**纯函数拼装器**——输入是「已查好的 catalog 行集」（列/约束/索引/分区/
reloptions/注释各段的 List<Map> 或专用行记录），输出 DDL 文本。DB 查询在 DatabaseResourceScanner
侧（Task 5 接入），builder 无 JDBC 依赖可纯单测。

- [ ] **Step 1: 失败测试**（列段全要素）：

```java
@Test
void columnSerialFoldsNextvalDefault() {
    // att: id int8 default nextval('orders_id_seq') 且序列 owned_by=id
    // → 输出 "id bigserial NOT NULL"（不再输出 DEFAULT nextval）
}
@Test
void columnIdentityRendersGeneratedClause() {
    // attidentity='d' → "GENERATED BY DEFAULT AS IDENTITY"；'a' → ALWAYS
}
@Test
void columnDefaultAndNullableRender() {
    // DEFAULT now() / DEFAULT 'x'::text（单引号原样）/ NOT NULL 省略与保留
}
@Test
void columnTypeFormatsFromPgType() {
    // varchar(32) / numeric(10,2) / timestamp without time zone / text[] 数组
}
```

列行输入结构（`PgDdlBuilder.ColumnRow` record 不可用——Java 8 用静态 final 类）：
`name, typeName, typeModifier(atttypmod), notNull, defaultExpr, identity(''/'a'/'d'), isSerial, comment`

类型渲染规则：`format_type(atttypid, atttypmod)` 在 DB 侧算好（SQL 直接 SELECT format_type——
builder 拿到的 typeName 已是完整形态如 `character varying(32)`，builder 不自己拼 typmod）。

- [ ] **Step 2: 跑红**
- [ ] **Step 3: 实现列段**（`buildCreateTable(...)` 先只含列，后续 Task 加段）
- [ ] **Step 4: 跑绿**
- [ ] **Step 5: 变异**：serial 折叠条件删 `isSerial` 判断 → 红 → 还原
- [ ] **Step 6: 提交** `feat(infra): PgDdlBuilder column section with serial/identity folding`

### Task 4: PgDdlBuilder——约束/索引/注释段

**Files:** 同 Task 3

- [ ] **Step 1: 失败测试**：

```java
@Test
void constraintsRenderTableLevelDefinitions() {
    // pg_get_constraintdef 文本直接作为表级约束行：
    // CONSTRAINT pk_orders PRIMARY KEY (id) / CONSTRAINT uk_email UNIQUE (email)
    // CONSTRAINT fk_org FOREIGN KEY (org_id) REFERENCES orgs(id) ON DELETE CASCADE
    // CONSTRAINT ck_age CHECK (age > 0)——按 PK→UK→FK→CHECK 排序（pg_dump 顺序）
}
@Test
void secondaryIndexesRenderAsSeparateStatements() {
    // 非约束自带索引 → CREATE INDEX 语句段（pg_get_indexdef 原文 + ;）
    // 约束索引（conindid）必须被排除——由查询侧 WHERE 保证，builder 断言不重复
}
@Test
void commentsRenderEscaped() {
    // 表注释含单引号 → COMMENT ON TABLE x IS 'it''s';（双写转义）
}
```

- [ ] **Step 2-6**: 红→实现→绿→变异（删 FK 排序必红）→提交
  `feat(infra): PgDdlBuilder constraint/index/comment sections`

### Task 5: PgDdlBuilder——分区/继承/存储参数 + 附加段 + DB 接入

**Files:**
- Modify: `PgDdlBuilder.java` / `PgDdlBuilderTest.java`
- Modify: `DatabaseResourceScanner.java`（PG 分支 DDL 查询链 + 接入 readTableMetadata）

- [ ] **Step 1: 失败测试**：

```java
@Test
void partitionByRendersFromPartkeydef() { /* PARTITION BY RANGE (created_at) */ }
@Test
void inheritsAndTablespaceRenderOnlyWhenNonDefault() { /* INHERITS/TABLESPACE 条件输出 */ }
@Test
void triggerAndRuleSectionsGoToDdlSectionsNotBody() { /* 附加段分离 */ }
@Test
void missingPartitionDataStillProducesValidCreateTable() { /* 段级降级：null 输入段跳过 */ }
```

DB 查询链（DatabaseResourceScanner.readPostgresDdl，每段独立 try/catch 降级）：

```sql
-- 段1 列+类型+默认+identity（format_type 在 DB 侧完成）
SELECT a.attname, format_type(a.atttypid, a.atttypmod) AS type,
       a.attnotnull, pg_get_expr(d.adbin, d.adrelid) AS default_expr,
       a.attidentity,
       EXISTS (SELECT 1 FROM pg_depend dep JOIN pg_class s ON s.oid = dep.objid
               WHERE dep.refobjid = a.attrelid AND dep.refobjsubid = a.attnum
                 AND s.relkind = 'S' AND dep.deptype IN ('a','i')) AS is_serial_owned,
       col_description(a.attrelid, a.attnum) AS col_comment
FROM pg_attribute a
LEFT JOIN pg_attrdef d ON d.adrelid = a.attrelid AND d.adnum = a.attnum
WHERE a.attrelid = ?::regclass AND a.attnum > 0 AND NOT a.attisdropped
ORDER BY a.attnum;

-- 段2 约束（含定义文本与类别，PK→UK→FK→CHECK 序由 contype 排序）
SELECT conname, contype, pg_get_constraintdef(oid) AS def
FROM pg_constraint WHERE conrelid = ?::regclass
ORDER BY CASE contype WHEN 'p' THEN 0 WHEN 'u' THEN 1 WHEN 'f' THEN 2 ELSE 3 END, conname;

-- 段3 二级索引（排除约束自带）
SELECT pg_get_indexdef(i.indexrelid) AS def
FROM pg_index i WHERE i.indrelid = ?::regclass
  AND NOT EXISTS (SELECT 1 FROM pg_constraint c WHERE c.conindid = i.indexrelid)
ORDER BY i.indexrelid::regclass::text;

-- 段4 分区键/继承/reloptions/表空间/RLS
SELECT pg_get_partkeydef(c.oid) AS partkey, c.reloptions,
       t.spcname AS tablespace, c.relrowsecurity,
       (SELECT string_agg(pn.nspname || '.' || p.relname, ', ' ORDER BY 1)
          FROM pg_inherits inh JOIN pg_class p ON p.oid = inh.inhparent
          JOIN pg_namespace pn ON pn.oid = p.relnamespace
         WHERE inh.inhrelid = c.oid) AS parents
FROM pg_class c LEFT JOIN pg_tablespace t ON t.oid = c.reltablespace
WHERE c.oid = ?::regclass;

-- 段5 表注释
SELECT obj_description(?::regclass, 'pg_class');

-- 段6 触发器/规则（附加段；系统触发器排除）
SELECT tgname, pg_get_triggerdef(oid) FROM pg_trigger
WHERE tgrelid = ?::regclass AND NOT tgisinternal ORDER BY tgname;
SELECT r.rulename, pg_get_ruledef(r.oid) FROM pg_rewrite r
WHERE r.ev_class = ?::regclass AND r.rulename <> '_RETURN' ORDER BY r.rulename;
```

`?::regclass` 传 `'schema.table'` 串（防注入：schema/table 来自 catalog 行且
identityValidator 已约束字符集；PolarDB 无 regclass 风险——42883 教训：若 PolarDB 对该
转换报错，段级降级留白并 WARN）。

- [ ] **Step 2-6**: 红→实现（builder 完段 + scanner 接入 PG 分支）→绿（两个测试类）→
  变异（删 NOT tgisinternal 必红）→提交
  `feat(infra): PgDdlBuilder full sections + scanner PG ddl chain`

### Task 6: 前端类型定义 + view 辅助（ddl 区块数据整形）

**Files:**
- Modify: `console/src/api/infrastructure.ts`（`InfrastructureTableMetadataVO` 加
  `ddl?: string | null; ddlSections?: {name,text}[] | null; ddlTruncated?: boolean`；
  新增 `InfrastructureResourceDefinitionVO { definitionText: string }` + 两个 api 函数）
- Modify: `console/src/pages/resourceLocatorView.ts`（`sqlHighlightTokens` 纯函数 +
  ddl 卡片数据整形）
- Test: `console/tests/resourceLocatorView.test.ts`

- [ ] **Step 1: 失败测试**：

```ts
test('sql highlight tokenizes keywords/types/strings/comments', () => {
  const tokens = sqlHighlightTokens("CREATE TABLE t (\n  id bigint NOT NULL, -- 主键\n  name text DEFAULT 'x'\n);");
  // CREATE/TABLE/NOT NULL/DEFAULT → keyword；bigint/text → type；
  // 'x' → string；-- 注释 → comment；单引号内关键字不着色（"DEFAULT 'NOT NULL'" 的串内不标 keyword）
});
```

tokenizer 规则（自研轻量，~60 行）：先切注释（`--` 至行尾 + `/* */`）与字符串（`'` 双写转义），
剩余按词边界匹配关键字表（CREATE/TABLE/CONSTRAINT/PRIMARY/KEY/FOREIGN/REFERENCES/UNIQUE/CHECK/
DEFAULT/NOT/NULL/INDEX/PARTITION/BY/RANGE/LIST/HASH/INHERITS/WITH/TABLESPACE/COMMENT/ON/IS/
GENERATED/ALWAYS/IDENTITY/AS/EXISTS/TRIGGER/RULE/ENABLE/DISABLE/ACTION/DELETE/UPDATE/CASCADE/
SET/ENGINE/AUTO_INCREMENT/CHARACTER/COLLATE 等）与类型表（bigint/int/integer/smallint/text/
varchar/character varying/numeric/decimal/timestamp/timestamptz/date/time/boolean/json/jsonb/
uuid/bytea/serial/bigserial/real/double precision/mysql 系 int/double/datetime/varchar/tinyint 等）。

- [ ] **Step 2-6**: 红→实现→绿→变异（关键字表删 PRIMARY 必红）→提交
  `feat(console): sql highlight tokenizer + ddl view shaping`

### Task 7: 前端 DDL 卡片 + 定义区

**Files:**
- Modify: `console/src/pages/ResourceLocatorPage.tsx`（表结构 Tab 加 DDL 卡片；
  TOPIC/INDEX 详情加懒加载定义区）
- Modify: `console/src/pages/infrastructure.css`
- Test: `console/tests/resourceLocatorPageContract.test.ts`

- [ ] **Step 1: 失败测试**（页面源码级契约，沿用该文件模式）：

```ts
test('structure tab renders ddl card with copy and truncation notice', () => {
  assert.match(pageSource, /infra-ddl-card/);
  assert.match(pageSource, /复制 DDL/);
  assert.match(pageSource, /ddlTruncated/);
  assert.match(pageSource, /sqlHighlightTokens/);
});
test('topic and index detail expose lazy definition region', () => {
  assert.match(pageSource, /topic-config|indexMapping|定义/);
});
```

- [ ] **Step 2-6**: 实现（卡片：等宽 pre-wrap 块 + tokens 着色 + CopyButton + truncated Alert +
  PG 附加段折叠；定义区：点击展开才请求 topic-config/index-mapping，复用 errorPresentation
  错误位）→ 绿 → 全量 npm test → tsc → 提交 `feat(console): ddl card + topic/index definition regions`

---

## W2 KAFKA/ES 定义端点

### Task 8: topic-config 端点全链

**Files:**
- Modify: `core/KafkaCatalogDataPlane.java`（加 `describeTopicConfigs(...)` 签名，参数风格跟随
  `listTopics`：bootstrapServers/securityProtocol/saslMechanism/username/password/timeouts；
  返回 `Map<String,String>` 白名单过滤后键值）
- Modify: 实现类（AdminClient describeConfigs，ConfigResource TOPIC；白名单：
  retention.ms, retention.bytes, cleanup.policy, min.insync.replicas, max.message.bytes,
  segment.ms, segment.bytes, compression.type, message.timestamp.type, delete.retention.ms）
- Modify: `scanner/KafkaResourceScanner.java`（实现 topicConfigs：validateTarget TOPIC +
  provider 闸 + dataPlane 调用 + definitionText 整形 `key = value` 等宽行）
- Modify: `catalog/InfrastructureResourceLocatorServiceImpl.java`（`topicConfigs(resourceKey,
  access)`：权限链与 tableMetadata 同构——requireView/requirePersisted/资源类型 TOPIC 校验/
  allowedGroupLocations/requireProductionLocation → scannerRegistry.require(KAFKA).topicConfigs）
- Modify: `web/InfrastructureResourceLocatorController.java`（`GET /{resourceKey}/topic-config`，
  @PreAuthorize view，audit action=TOPIC_CONFIG）
- Test: `KafkaResourceScannerTest.java` + `InfrastructureResourceLocatorServiceImplTest.java`

- [ ] **Step 1: 失败测试**——scanner 层（dataPlane mock 返回 configs → definitionText 含
  retention.ms 行；非 TOPIC 类型 invalidRequest）+ locator 层（权限链：无权限 location 空 →
  sourceDisabled；正常 → 透传定义文本）
- [ ] **Step 2-6**: 红→实现→绿→变异（白名单删 retention.ms 必红）→提交
  `feat(infra): kafka topic-config definition endpoint`

### Task 9: index-mapping 端点全链

**Files:** 同 Task 8 对偶（`ElasticsearchCatalogDataPlane.getMapping(baseUri, user, password,
timeoutSeconds, index)` 返回原文 String；scanner `indexMapping`；locator `indexMapping(...)`
类型 INDEX 校验；controller `GET /{resourceKey}/index-mapping` audit action=INDEX_MAPPING）

- [ ] **Step 1-6**: 同 Task 8 节奏 → 提交 `feat(infra): es index-mapping definition endpoint`

---

## W3 实测验收与发布

### Task 10: PG 真实表对拍 pg_dump（本地 dev 库硬证据）

**Files:**
- Create: `infra-w3-audit/w5-pg-ddl-parity.py`

- [ ] **Step 1**: 在 dev_quotehub 所在 PG（本地 .env 的 PG 连接从 quotehub 库同源配置取——
  若无 PG 源，挑 dev 环境 pg 实例连接串）选 3 张表：① 普通表（含 serial/默认值/注释）
  ② 声明式分区父表 ③ 含外键+二级索引表。无合适表则先 `CREATE TABLE` 造样例再对拍。
- [ ] **Step 2**: 脚本跑 `pg_dump --schema-only -t <t>`（pg_dump 需可用；否则用 Navicat 导出
  或手工基准）与 7788 端点返回的 DDL 做要素比对：列数/列名序/约束数与类型/索引数/分区键/
  注释逐一对等（文本全等不做——措辞顺序允许差异）。输出 parity 报告落盘
  `infra-w3-audit/w5-pg-ddl-parity.md`。
- [ ] **Step 3**: MySQL 表对拍：端点 DDL vs `SHOW CREATE TABLE` 直查文本必须**完全相等**。
- [ ] **Step 4**: 提交 `test(infra): pg/mysql ddl parity evidence`

### Task 11: 全量基线 + UI 实测截图

- [ ] **Step 1**: 后端 `mvn -o clean test`（基线 2449 + 新增锁全绿）+ 前端 `npm test` +
  tsc——落盘 w5-*.log。
- [ ] **Step 2**: install + quotehub 重打包 + 重启（local-run-quotehub.py），
  playwright 截图：MySQL 表 DDL 卡片（含索引/自增）/ PG 分区表 DDL（PARTITION BY 可见）/
  KAFKA topic 配置区 / ES mapping 区——`infra-w3-audit/w5-ddl-*.png`。
- [ ] **Step 3**: 提交 `chore(infra): ddl ui acceptance evidence`

### Task 12: 1.0.5 打包 deploy + 发布门槛更新

- [ ] **Step 1**: `mvn clean deploy`（全量测试随跑）+ 核字节（BOOT-INF=0、PgDdlBuilder 等
  新类在 jar、console 产物当次 hash）。
- [ ] **Step 2**: README/BACKLOG 清偿：BACKLOG #15 ②（topic configs）标记清偿；README
  端点表加 topic-config/index-mapping。
- [ ] **Step 3**: 产线恢复检查单更新：以 1.0.5 为恢复版本（覆盖 1.0.4）；向用户呈现等待拍板。

---

## 自审记录

- Spec 覆盖：D1→Task 1/2/6/7；D2→Task 2；D3→Task 3/4/5；D4→Task 8/9；D5→Task 6/7；
  D6→Task 10/11；版本与发布→Task 12。
- 无 TBD/TODO；PG catalog SQL 全量给出（段级降级语义明确）；tokenizer 关键字表给出。
- 类型一致性：NameText / InfrastructureResourceDefinitionVO / ddlSections /
  definitionText / topicConfigs / indexMapping 全计划拼写一致；VO 旧构造器委托模式
  与 T4/Task 4 先例一致。
- 关键风险复核：regclass 转换失败走段级降级（42883 教训）；DDL 512KB 截断；
  scanner 接口默认 UnsupportedOperationException 与现有 tableMetadata 默认方法同模式。
