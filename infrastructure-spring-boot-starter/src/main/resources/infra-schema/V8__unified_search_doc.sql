-- ============================================================================
-- V8__unified_search_doc.sql （MySQL 8.0）
-- 与 PG 侧 infra-schema-pg/V11__unified_search_doc.sql 同批，完整语义见 PG 文件头：
-- 连接 / 资源 / 平台链接三类对象共用一张检索表，支撑命令面板一次查询多分组返回。
-- 生命周期：按 (object_type, object_key) upsert 整行重写——**本表会 UPDATE 单行**。
-- 幂等：CREATE TABLE IF NOT EXISTS。
--
-- 双方言差异（非静默降级，逐条列明；与 PG 文件头逐条对应）：
--   1) 全文检索机制不同：MySQL 走 FULLTEXT + ngram 分词器（ngram 为 5.7.6+ 内置，
--      适配中文按 n 元切分）；PG 侧走 pg_search 的 bm25 + pdb.jieba。两侧都能切开
--      中文，但**相关性打分算法不同**，同一查询的候选排序可能不完全一致。
--   2) health_state 索引：MySQL 无部分索引语法，用全量 B-Tree；PG 侧是排除
--      HEALTHY/NULL 的部分索引。筛选结果一致，仅本侧索引体积更大，无正确性差异。
--   3) update_time 自动刷新：本侧写了 ON UPDATE CURRENT_TIMESTAMP(3)，PG 无此列级语法。
--      **本表会 UPDATE 单行，该差异可观测**：本侧随每次 upsert 前进，PG 侧停在插入时刻。
--      缓解办法是维护方 upsert 时显式写入 update_time，两侧即一致。刻意写明不静默降级。
--   4) object_type 取值域 CHECK：MySQL 自 8.0.16 起真正强制 CHECK（此前语法接受但忽略）。
--      本 starter 被多个宿主依赖，未统一声明 MySQL 版本下限；若某宿主 < 8.0.16，该约束被
--      静默忽略——失败模式良性（不崩，且应用层枚举仍在约束取值），与 V5 同款注意点。
-- ============================================================================

CREATE TABLE IF NOT EXISTS infra_unified_search_doc (
    id BIGINT NOT NULL AUTO_INCREMENT,
    object_type VARCHAR(24) NOT NULL COMMENT 'CONNECTION/RESOURCE/PLATFORM_LINK，前端据此决定跳转目标',
    object_key VARCHAR(256) NOT NULL COMMENT '对象在其自身域内的主键（connectionId/resourceKey/linkId）',
    title VARCHAR(512) NOT NULL,
    subtitle VARCHAR(512) NULL,
    search_text TEXT NOT NULL,
    environment VARCHAR(32) NULL,
    product_type VARCHAR(64) NULL,
    health_state VARCHAR(16) NULL COMMENT '仅连接有值，供「待处理」分组筛异常',
    update_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_infra_unified_search_doc (object_type, object_key),
    KEY idx_infra_unified_search_health (health_state),
    FULLTEXT KEY ft_infra_unified_search_text (search_text) WITH PARSER ngram,
    CONSTRAINT chk_infra_unified_search_doc_type
        CHECK (object_type IN ('CONNECTION', 'RESOURCE', 'PLATFORM_LINK'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4
  COMMENT = '统一搜索文档（命令面板跨对象混排；三类对象共表）';
