# 基础设施连接解析失败清零盘点报告（2026-07-31）

本报告依据 Plan 2 Task 8（PARSE-01、PARSE-02、PARSE-12）对当前已发布快照的解析失败逐项归类。
所有数字仅来自 infra_connection_snapshot_record 的安全状态列（parse_status、reason_code、
product_type、category、environment、config_format）按快照 PUBLISHED 聚合；
未读取 record_json、定位列或任何配置正文，报告中不出现端点、命名空间取值或字段值。

## 快照基线

| 项 | 值 |
|----|----|
| 快照版本 | snapshot-20260731-102422-1（id=9，PUBLISHED） |
| 发布时间 | 2026-07-31 18:24:30 |
| 记录总数 | 483 |
| 环境分布 | qa 203 / uat 184 / prd 96（状态列计数） |
| 扫描范围 | application.yml 登记的 4 个 Nacos 实例与其配置的命名空间（较早期单实例基线扩大，新增来源带入本次盘点的失败记录） |

parse_status 总分布：SUCCESS 459、ERROR 14、METADATA_ONLY 10。
connectivity_status 全部为 NOT_VERIFIED（连通性事实与解析事实分离，见 Task 2）。

说明：SUCCESS 记录上出现的 CREDENTIAL_CAPABILITY_NOT_AVAILABLE（148）、
PRODUCTION_READ_ONLY_APPROVAL_REQUIRED（21）、VERIFICATION_NOT_APPLICABLE（19）
是能力/交付门控原因码，不属于解析失败，不计入本盘点。

## 按 reasonCode 的失败清单（PARSE-12）

| reasonCode | parse_status | 文件数 | 环境分布 | 归类 | 覆盖测试（脱敏夹具） | 已修复 | 仍需外部信息 |
|------------|--------------|--------|----------|------|----------------------|--------|--------------|
| ROCKETMQ_NAMESERVER_FORMAT_UNSUPPORTED | ERROR | 5 | qa 4 / uat 1 | PARSE-04（NameServer 格式不支持，与空值/凭据缺失/不可达区分） | AdditionalConnectionParsingTest#parserRegistryPreservesRocketMqAndMilvusActionableReasons | 0 | 5：解析器当前接受 host:port(;host:port)*；需来源配置维护方提供脱敏后的真实 nameserver 形态才能判定是扩展解析器还是修正源配置 |
| ORACLE_SERVICE_NAME_EMPTY | ERROR | 3 | qa 2 / prd 1 | PARSE-09 数据库适配 + PARSE-02 可行动字段提示 | AdditionalConnectionParsingTest#parserRegistryPreservesDatabaseAndElasticsearchActionableReasons | 0 | 3：源配置缺 service_name 值，需配置责任人补齐 |
| SQLSERVER_DATABASE_EMPTY | ERROR | 3 | qa 2 / prd 1 | PARSE-09 + PARSE-02 | 同上（同一测试覆盖 SQLSERVER_DATABASE_EMPTY） | 0 | 3：源配置缺 database 值 |
| ELASTICSEARCH_ENDPOINT_EMPTY | ERROR | 1 | uat 1 | PARSE-09 + PARSE-02 | 同上（同一测试覆盖 ELASTICSEARCH_ENDPOINT_EMPTY） | 0 | 1：源配置缺 host 值 |
| OSS_ENDPOINT_EMPTY | ERROR | 1 | qa 1 | PARSE-09 + PARSE-02 | AdditionalConnectionParsingTest#parserRegistryPreservesServiceIntegrationActionableReasons | 0 | 1：源配置缺 endpoint 值 |
| MILVUS_HOST_EMPTY | ERROR | 1 | uat 1 | PARSE-09 + PARSE-02 | AdditionalConnectionParsingTest#parserRegistryPreservesRocketMqAndMilvusActionableReasons | 0 | 1：源配置缺 host 值 |
| ENVIRONMENT_NOT_CONFIGURED | METADATA_ONLY | 10 | uat 10（CANAL 2 / KETTLEPACK 2 / ORACLE 2 / SQLSERVER 2 / DINGTALK 2） | PARSE-06 设计内分类：文件存在但全部有效值为空 → 环境未配置实例/可能未购买，不是解析失败，不要求补账号（UX-04） | AdditionalConnectionParsingTest#parserRegistryClassifiesAllBlankObservedValuesAsEnvironmentNotConfigured、InfrastructureConnectionServiceImplTest#allBlankEnvironmentPlaceholderIsMetadataInsteadOfParseFailure、#allBlankEnvironmentPlaceholderReplacesPreviousUsableSnapshot | — | — |

结论：14 条 ERROR 全部落在已有具名 reasonCode 上，无 UNKNOWN / REQUIRED_FIELDS_MISSING
之类的兜底覆盖（PARSE-01）；每个非零类别均已有脱敏夹具测试（PARSE-12）。
13 条属于源配置缺必填字段值（需配置责任人补齐），5 条 RocketMQ 格式类需要脱敏样本才能闭环，
均记为“仍需外部信息”，本任务未做无凭据的猜测性修复。

## 分类与安全性通用证据

| 需求 | 证据（测试类#方法） |
|------|--------------------|
| PARSE-01 原因码不降级 | InfrastructureParsingTest#parserSpecificReasonVocabularyIsAllowlistedWithoutDowngrade |
| PARSE-02 失败仅暴露解析器名与字段名、不含字段值 | InfrastructureParsingTest#registryReportsOnlyParserAndFieldNamesWhenParsingFails、InfrastructureConnectionServiceImplTest#parseFailureRecordCarriesSafeFieldNameDiagnosticsWithoutValues |
| PARSE-06 全空 key-only → 未配置实例 | 见上表 ENVIRONMENT_NOT_CONFIGURED 行 |
| PARSE-07 / ENV-08 来源可用性与目标可达性分离 | EndpointReachabilityConnectionVerifierTest（TARGET_UNREACHABLE 独立原因码）、InfrastructureConnectionServiceImplTest#partialRefreshCarriesForwardOnlyTheFailedSourceAsStale；快照中 connectivity_status 独立于 parse_status 存储 |
| PARSE-11 全量刷新不继承页面筛选 | InfrastructureConnectionServiceImplTest#filteredRefreshPublishesFullSnapshotBeforeProjectingResponse（带筛选触发 refresh 仍发布完整快照）、#keywordQueriesShareOneFullSnapshotAndRefreshRebuildsIt |
| UX-04 仅真正缺字段才提示补配置 | 上表各 *_EMPTY 类原因码携带受限字段名提示；ENVIRONMENT_NOT_CONFIGURED 与来源下架均不产生补账号要求 |

## 后续动作

1. 13 条 *_EMPTY 类失败：由各配置责任人补齐对应必填字段后，下一次全量刷新自动清零，无代码改动。
2. 5 条 ROCKETMQ_NAMESERVER_FORMAT_UNSUPPORTED：待获得脱敏 nameserver 样本后，按 RED→GREEN 流程在
   AdditionalConnectionParsingTest 增加夹具再最小化扩展 RocketMqConnectionParser / HostPortListParser。
3. ENVIRONMENT_NOT_CONFIGURED 10 条为设计内状态，保持现状，不列入失败清零目标。
