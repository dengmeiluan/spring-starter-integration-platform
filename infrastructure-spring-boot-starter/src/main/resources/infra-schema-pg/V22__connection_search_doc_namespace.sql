-- V21（2026-11-25）：连接检索投影补 namespace 列。
--
-- 为什么必须补：per-key 命名空间作用域（「一键环境标识」）此前只能作用于
-- instances / related 两条走服务端作用域参数的链；分页列表 selectPage 靠
-- connectionWhere 下推，而投影表没有 namespace 列 → 作用域写进 query 后被忽略。
-- 生产实测：key 圈定 qa/uat/intl-qa/qa-spider 后，infra_connections.list 仍返回
-- 全量 329 条（其中生产行 35、scopeSummary.production=115），等于作用域被旁路。
--
-- 列值口径：lower(coalesce(namespace_id, namespace_name))。选择 namespace_id 优先
-- 是因为 key 作用域绑定的是 namespaceId（签发面板「命名空间 tags」的取值）；
-- 回退 namespace_name 覆盖只登记了显示名的历史来源。lower 与 appendInFilter 的
-- lower(col) in (...) 片段同口径。

ALTER TABLE infra_connection_search_doc ADD COLUMN IF NOT EXISTS namespace VARCHAR(128);

-- 表达式索引必须与 connectionWhere 走出的谓词逐字同形（lower(namespace) in (...）），
-- 否则 ConnectionFilterIndexBindingGuardTest 会判「下推维度没有索引支撑」。
CREATE INDEX IF NOT EXISTS idx_infra_conn_search_doc_ns_lower
    ON infra_connection_search_doc ((lower(namespace)));

-- 存量回填：按「该连接最新一条记录」取值，避免同连接多条历史记录放大 UPDATE 行数。
-- 幂等：只填 namespace IS NULL 的行；重跑不覆盖新写入值。
UPDATE infra_connection_search_doc d
   SET namespace = src.namespace
  FROM (
        SELECT DISTINCT ON (r.connection_id) r.connection_id,
               lower(coalesce(r.namespace_id, r.namespace_name)) AS namespace
          FROM infra_connection_snapshot_record r
         ORDER BY r.connection_id, r.id DESC
       ) src
 WHERE d.connection_id = src.connection_id
   AND d.namespace IS NULL
   AND src.namespace IS NOT NULL;
