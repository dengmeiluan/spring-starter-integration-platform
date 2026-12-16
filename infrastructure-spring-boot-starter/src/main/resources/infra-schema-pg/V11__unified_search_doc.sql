-- ============================================================================
-- V11__unified_search_doc.sql （PostgreSQL / PolarDB pg_search 方言）
-- 统一搜索文档：连接 / 资源 / 平台链接三类对象共用一张检索表，
-- 支撑命令面板一次查询返回多分组结果——替代前端并发三接口再自行合并排序
--   （合并排序在前端做，跨类型相关性无法比较，且三次往返吃满 150ms 预算）。
-- object_key 是对象在其自身域内的主键（connectionId / resourceKey / linkId），
--   前端据 object_type 决定跳转目标；object_type 的取值域由 CHECK 兜住，
--   多出一个未登记的类型会在渲染层变成一条点不开的死条目。
-- health_state 仅连接有值，用于命令面板「待处理」分组直接筛异常。
-- 生命周期：按 (object_type, object_key) upsert 整行重写。**与 infra_facet_value
--   不同，本表会 UPDATE 单行**，故下方 update_time 的方言差异在本表是可观测的。
-- 幂等：CREATE TABLE IF NOT EXISTS + CREATE INDEX IF NOT EXISTS；
--   唯一键 (object_type, object_key)。
-- 对应 MySQL 侧 infra-schema/V8__unified_search_doc.sql。
--
-- 双方言差异（非静默降级，逐条列明）：
--   1) 全文检索机制不同：PG 侧走 pg_search 的 bm25 索引 + pdb.jieba 分词，与 V5 的
--      infra_resource_search_doc / infra_connection_search_doc 两张检索投影同款；
--      MySQL 侧无对应物，走 FULLTEXT + ngram 分词器。两侧都能切开中文，但**相关性
--      打分算法不同**，同一查询的候选排序可能不完全一致。这不是降级选择——PG 侧
--      pg_search 是本方言的硬依赖（InfrastructurePgSearchGuard 启动 fail-fast），
--      而 to_tsvector('simple', ...) 不做中文分词，中文只能整串命中，等于没有检索。
--      PolarDB 硬约束照 V5：key 列必须 UNIQUE 且为 bm25 索引第一列，每表仅一个 bm25 索引。
--   2) health_state 索引：PG 用部分索引（排除 HEALTHY / NULL），MySQL 无部分索引语法，
--      用全量 B-Tree。筛选结果一致，仅 MySQL 侧索引体积更大，无正确性差异。
--   3) update_time 自动刷新：MySQL 侧写了 ON UPDATE CURRENT_TIMESTAMP(3)，PG 无此列级
--      语法（需触发器）。**本表会 UPDATE 单行，该差异可观测**：PG 侧 update_time 停在
--      插入时刻，MySQL 侧随每次 upsert 前进。缓解办法是维护方在 upsert 时**显式写入
--      update_time**，两侧即一致；此处不引入触发器（V9 已立同款取舍，触发器是这张
--      派生表唯一的过程式对象，运维成本与收益不成比例）。维护方未落地前该差异存在，
--      刻意写明而不静默降级。
-- ============================================================================

CREATE TABLE IF NOT EXISTS infra_unified_search_doc (
    id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY,
    object_type VARCHAR(24) NOT NULL,
    object_key VARCHAR(256) NOT NULL,
    title VARCHAR(512) NOT NULL,
    subtitle VARCHAR(512) NULL,
    search_text TEXT NOT NULL,
    environment VARCHAR(32) NULL,
    product_type VARCHAR(64) NULL,
    health_state VARCHAR(16) NULL,
    update_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    CONSTRAINT uk_infra_unified_search_doc UNIQUE (object_type, object_key),
    CONSTRAINT chk_infra_unified_search_doc_type
        CHECK (object_type IN ('CONNECTION', 'RESOURCE', 'PLATFORM_LINK'))
);
COMMENT ON TABLE infra_unified_search_doc IS '统一搜索文档（命令面板跨对象混排；三类对象共表）';
COMMENT ON COLUMN infra_unified_search_doc.object_type IS 'CONNECTION/RESOURCE/PLATFORM_LINK，前端据此决定跳转目标';
COMMENT ON COLUMN infra_unified_search_doc.object_key IS '对象在其自身域内的主键（connectionId/resourceKey/linkId）';
COMMENT ON COLUMN infra_unified_search_doc.health_state IS '仅连接有值，供「待处理」分组筛异常';

-- 检索主路径：search_text 走 jieba 分词（中文可切词），title 走 literal（整串精确档）。
-- key_field 必须是 UNIQUE 且为索引第一列（PolarDB pg_search 硬约束，照 V5 惯例）。
CREATE INDEX IF NOT EXISTS idx_infra_unified_search_bm25 ON infra_unified_search_doc
    USING bm25 (id,
        (search_text::pdb.jieba),
        (title::pdb.literal),
        object_type, environment, product_type, health_state)
    WITH (key_field = 'id');

-- 「待处理」分组：只关心非健康行，用部分索引避免为大量 HEALTHY 行付索引代价。
CREATE INDEX IF NOT EXISTS idx_infra_unified_search_health
    ON infra_unified_search_doc (health_state)
    WHERE health_state IS NOT NULL AND health_state <> 'HEALTHY';
