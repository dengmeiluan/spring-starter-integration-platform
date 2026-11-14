package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.parser.DatabaseConnectionParser;
import io.github.dengmeiluan.infra.parser.ElasticsearchConnectionParser;
import io.github.dengmeiluan.infra.parser.InfrastructureConnectionParser;
import io.github.dengmeiluan.infra.parser.InfrastructureConnectionParserRegistry;
import io.github.dengmeiluan.infra.parser.KafkaConnectionParser;
import io.github.dengmeiluan.infra.parser.MilvusConnectionParser;
import io.github.dengmeiluan.infra.parser.RabbitMqConnectionParser;
import io.github.dengmeiluan.infra.parser.RedisConnectionParser;
import io.github.dengmeiluan.infra.parser.RocketMqConnectionParser;
import io.github.dengmeiluan.infra.parser.ServiceIntegrationConnectionParser;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 连接中心全量连接文件校准矩阵（20260921，运维实报账号显示根治后的全形态扫盲）。
 * 每个产品 × 每种真实配置文件形态（properties/yaml 全文 → 真实 ConfigDocumentDecoder
 * 摊平 → 全量八解析器注册表），锁死四件事：
 * ①解析成功；②端点正确；③账号摘要如实（自定义前缀/URL 内嵌凭据不再漏收）；
 * ④秘钥状态如实且交付面（safeFields/detailFields）永无明文密码。
 * 文件形态取自运维实际写法：扁平键 / spring.* / spring.datasource.hikari.* /
 * 业务前缀（jdbc.*、rocketmq.*、es.*、rmq.*、canal.*、prod.*）/ ro_rw_ 约定 /
 * URL 内嵌凭据 / ${...} 占位 / ENC(...) 加密 / 免密合法态。
 */
class ConnectionFileCalibrationMatrixTest {

    private final ConfigDocumentDecoder decoder = new ConfigDocumentDecoder();
    private final InfrastructureSecretClassifier classifier = new InfrastructureSecretClassifier();
    private final InfrastructureConnectionParserRegistry registry = new InfrastructureConnectionParserRegistry(
            Arrays.<InfrastructureConnectionParser>asList(
                    new DatabaseConnectionParser(classifier),
                    new RedisConnectionParser(classifier),
                    new ElasticsearchConnectionParser(classifier),
                    new KafkaConnectionParser(classifier),
                    new RocketMqConnectionParser(classifier),
                    new RabbitMqConnectionParser(classifier),
                    new MilvusConnectionParser(classifier),
                    new ServiceIntegrationConnectionParser(classifier)));

    // ---- MYSQL 族（MYSQL/POLARDB_MYSQL/POSTGRESQL/POLARDB_POSTGRESQL） ----

    @Test
    void mysqlFlatPropertiesFileParsesEndpointPrincipalAndState() {
        ResolvedInfrastructureConnection resolved = parseFile("MYSQL", "properties",
                "url=jdbc:mysql://rm-mysql.mysql.rds.aliyuncs.com:3306/inter_db\n"
                + "username=inter_ro\n"
                + "password=cal-secret-1\n");
        assertEquals("jdbc:mysql://rm-mysql.mysql.rds.aliyuncs.com:3306/inter_db",
                resolved.getEndpointSummary());
        assertEquals("inter_ro", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
        assertDeliveredFieldsContainNoSecret(resolved, "cal-secret-1");
    }

    @Test
    void mysqlSpringDatasourcePropertiesFileParses() {
        ResolvedInfrastructureConnection resolved = parseFile("MYSQL", "properties",
                "spring.datasource.url=jdbc:mysql://rm-a.mysql.rds.aliyuncs.com:3306/order_db\n"
                + "spring.datasource.username=order_rw\n"
                + "spring.datasource.password=cal-secret-2\n");
        assertEquals("order_rw", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
    }

    @Test
    void mysqlHikariPoolKeyFormParses() {
        ResolvedInfrastructureConnection resolved = parseFile("MYSQL", "properties",
                "spring.datasource.url=jdbc:mysql://rm-b.mysql.rds.aliyuncs.com:3306/risk_db\n"
                + "spring.datasource.hikari.username=risk_ro\n"
                + "spring.datasource.hikari.password=cal-secret-3\n");
        assertEquals("risk_ro", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
        assertEquals("cal-secret-3", resolved.reveal("password"));
    }

    @Test
    void mysqlJdbcPrefixPropertiesFileParses() {
        ResolvedInfrastructureConnection resolved = parseFile("MYSQL", "properties",
                "jdbc.url=jdbc:mysql://rm-c.mysql.rds.aliyuncs.com:3306/inter_db\n"
                + "jdbc.username=inter_ro\n"
                + "jdbc.password=cal-secret-4\n");
        assertEquals("jdbc:mysql://rm-c.mysql.rds.aliyuncs.com:3306/inter_db",
                resolved.getEndpointSummary());
        assertEquals("inter_ro", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
    }

    @Test
    void mysqlUrlEmbeddedCredentialPropertiesFileParsesAndDeliversCleanUrl() {
        ResolvedInfrastructureConnection resolved = parseFile("MYSQL", "properties",
                "url=jdbc:mysql://rm-d.mysql.rds.aliyuncs.com:3306/inter_db"
                + "?user=inter_ro&password=cal-secret-5&useSSL=true\n");
        assertEquals("inter_ro", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
        assertEquals("cal-secret-5", resolved.reveal("password"));
        assertFalse(resolved.copy("CONNECTION_URL").contains("cal-secret-5"));
        assertFalse(resolved.copy("CONNECTION_URL").contains("user="));
    }

    @Test
    void mysqlReadOnlyPrefixConventionFileParses() {
        ResolvedInfrastructureConnection resolved = parseFile("MYSQL", "properties",
                "ro_host=rm-e.mysql.rds.aliyuncs.com:3306\n"
                + "ro_user=polarpg_ro\n"
                + "ro_passwd=cal-secret-6\n");
        assertEquals("rm-e.mysql.rds.aliyuncs.com:3306",
                resolved.getEndpointSummary());
        assertEquals("polarpg_ro", resolved.getPrincipalSummary());
        assertEquals("READ_ONLY_PREFIX", resolved.getSafeFields().get("credentialMode"));
    }

    @Test
    void mysqlPlaceholderPasswordYieldsPrincipalWithExternalReferenceState() {
        ResolvedInfrastructureConnection resolved = parseFile("MYSQL", "yaml",
                "spring:\n"
                + "  datasource:\n"
                + "    url: jdbc:mysql://rm-f.mysql.rds.aliyuncs.com:3306/app_db\n"
                + "    username: app_rw\n"
                + "    password: ${VAULT_MYSQL_PASSWORD}\n");
        assertEquals("app_rw", resolved.getPrincipalSummary());
        assertEquals(SecretState.EXTERNAL_REFERENCE, resolved.getState());
    }

    @Test
    void mysqlEncryptedPasswordYieldsEncryptedState() {
        ResolvedInfrastructureConnection resolved = parseFile("MYSQL", "properties",
                "url=jdbc:mysql://rm-g.mysql.rds.aliyuncs.com:3306/app_db\n"
                + "username=app_rw\n"
                + "password=ENC(ciphertextabc)\n");
        assertEquals("app_rw", resolved.getPrincipalSummary());
        assertEquals(SecretState.ENCRYPTED, resolved.getState());
    }

    @Test
    void mysqlUrlOnlyFileStaysHonestWithNoPrincipal() {
        ResolvedInfrastructureConnection resolved = parseFile("MYSQL", "properties",
                "url=jdbc:mysql://rm-h.mysql.rds.aliyuncs.com:3306/bare_db\n"
                + "driver-class-name=com.mysql.cj.jdbc.Driver\n");
        assertEquals("jdbc:mysql://rm-h.mysql.rds.aliyuncs.com:3306/bare_db",
                resolved.getEndpointSummary());
        assertEquals(null, resolved.getPrincipalSummary());
        assertEquals(SecretState.MISSING, resolved.getState());
    }

    @Test
    void polardbMysqlAndPostgresqlSpringFilesParse() {
        ResolvedInfrastructureConnection polardb = parseFile("POLARDB_MYSQL", "properties",
                "spring.datasource.url=jdbc:mysql://pc-a.mysql.rds.aliyuncs.com:3306/polardb\n"
                + "spring.datasource.username=polardb_rw\n"
                + "spring.datasource.password=cal-secret-7\n");
        assertEquals("polardb_rw", polardb.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, polardb.getState());

        ResolvedInfrastructureConnection postgres = parseFile("POSTGRESQL", "properties",
                "spring.datasource.url=jdbc:postgresql://pc-b.pg.rds.aliyuncs.com:5432/bond_db\n"
                + "spring.datasource.username=bond_ro\n"
                + "spring.datasource.password=cal-secret-8\n");
        assertEquals("bond_ro", postgres.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, postgres.getState());
    }

    @Test
    void oracleAndSqlserverHostPortFilesParseWithPrefixedCredentials() {
        ResolvedInfrastructureConnection oracle = parseFile("ORACLE", "properties",
                "host=oracle.example.test\n"
                + "port=1521\n"
                + "service_name=ORCL\n"
                + "oracle.user=oracle_ro\n"
                + "oracle.passwd=cal-secret-9\n");
        assertEquals("oracle.example.test:1521", oracle.getEndpointSummary());
        assertEquals("oracle_ro", oracle.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, oracle.getState());

        ResolvedInfrastructureConnection sqlserver = parseFile("SQLSERVER", "properties",
                "host=sqlserver.example.test\n"
                + "port=1433\n"
                + "database=trade\n"
                + "db.user=trade_ro\n"
                + "db.passwd=cal-secret-10\n");
        assertEquals("sqlserver.example.test:1433", sqlserver.getEndpointSummary());
        assertEquals("trade_ro", sqlserver.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, sqlserver.getState());
    }

    // ---- REDIS ----

    @Test
    void redisUrlUserInfoFileParses() {
        ResolvedInfrastructureConnection resolved = parseFile("REDIS", "properties",
                "url=redis://:cal-secret-11@redis.example.test:6379/0\n");
        assertEquals(SecretState.AVAILABLE, resolved.getState());
        assertFalse(resolved.getEndpointSummary().contains("cal-secret-11"));
    }

    @Test
    void redisSpringDataRedisFormParses() {
        ResolvedInfrastructureConnection resolved = parseFile("REDIS", "properties",
                "spring.data.redis.host=redis-b.example.test\n"
                + "spring.data.redis.port=6379\n"
                + "spring.data.redis.password=cal-secret-12\n");
        assertEquals("redis://redis-b.example.test:6379/0", resolved.getEndpointSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
        assertEquals("cal-secret-12", resolved.reveal("password"));
    }

    @Test
    void redisNoPasswordStaysLegalNoneState() {
        ResolvedInfrastructureConnection resolved = parseFile("REDIS", "properties",
                "host=redis-c.example.test\nport=6379\ndatabase=0\n");
        assertEquals(SecretState.NONE, resolved.getState());
    }

    // ---- ELASTICSEARCH ----

    @Test
    void elasticsearchUrisFileParses() {
        ResolvedInfrastructureConnection resolved = parseFile("ELASTICSEARCH", "properties",
                "uris=http://es-a.example.test:9200\n"
                + "username=elastic_ro\n"
                + "password=cal-secret-13\n");
        assertEquals("elastic_ro", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
    }

    @Test
    void elasticsearchPrefixedCredentialFormParses() {
        ResolvedInfrastructureConnection resolved = parseFile("ELASTICSEARCH", "properties",
                "uris=http://es-b.example.test:9200\n"
                + "es.username=searcher\n"
                + "es.password=cal-secret-14\n");
        assertEquals("searcher", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
        assertEquals("cal-secret-14", resolved.reveal("password"));
    }

    // ---- KAFKA ----

    @Test
    void kafkaSaslJaasFileParses() {
        ResolvedInfrastructureConnection resolved = parseFile("KAFKA", "properties",
                "bootstrap.servers=kafka-a.example.test:9092\n"
                + "security.protocol=SASL_PLAINTEXT\n"
                + "sasl.mechanism=PLAIN\n"
                + "sasl.jaas.config=org.apache.kafka.common.security.plain.PlainLoginModule "
                + "required username=\"kafka_user\" password=\"cal-secret-15\";\n");
        assertEquals("kafka_user", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
    }

    @Test
    void kafkaSpringBootPropertiesPrefixFormParses() {
        ResolvedInfrastructureConnection resolved = parseFile("KAFKA", "properties",
                "bootstrap.servers=kafka-b.example.test:9092\n"
                + "spring.kafka.properties.security.protocol=SASL_SSL\n"
                + "spring.kafka.properties.sasl.mechanism=PLAIN\n"
                + "spring.kafka.properties.sasl.jaas.config="
                + "org.apache.kafka.common.security.plain.PlainLoginModule required "
                + "username=\"kafka_spring_user\" password=\"cal-secret-16\";\n");
        assertEquals("kafka_spring_user", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
        assertEquals("cal-secret-16", resolved.reveal("password"));
    }

    @Test
    void kafkaPlaintextWithoutCredentialsStaysNone() {
        ResolvedInfrastructureConnection resolved = parseFile("KAFKA", "properties",
                "bootstrap.servers=kafka-c.example.test:9092\n");
        assertEquals(SecretState.NONE, resolved.getState());
    }

    // ---- ROCKETMQ ----

    @Test
    void rocketMqFlatAccessKeyFileParses() {
        ResolvedInfrastructureConnection resolved = parseFile("ROCKETMQ", "properties",
                "namesrvaddr=rmq-a.example.test:9876\n"
                + "accesskey=rocketmq_ak\n"
                + "secretkey=cal-secret-17\n");
        assertEquals("rocketmq_ak", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
    }

    @Test
    void rocketMqHyphenPrefixedAccessKeyFormParses() {
        ResolvedInfrastructureConnection resolved = parseFile("ROCKETMQ", "properties",
                "namesrvaddr=rmq-b.example.test:9876\n"
                + "rocketmq.access-key=mq_ak\n"
                + "rocketmq.secret-key=cal-secret-18\n");
        assertEquals("mq_ak", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
        assertEquals("cal-secret-18", resolved.reveal("secretKey"));
    }

    @Test
    void rocketMqCredentialFreeNameserverStaysNone() {
        ResolvedInfrastructureConnection resolved = parseFile("ROCKETMQ", "properties",
                "namesrvaddr=rmq-c.example.test:9876\n");
        assertEquals(SecretState.NONE, resolved.getState());
    }

    // ---- RABBITMQ ----

    @Test
    void rabbitMqSpringFormParses() {
        ResolvedInfrastructureConnection resolved = parseFile("RABBITMQ", "properties",
                "spring.rabbitmq.host=rabbit-a.example.test\n"
                + "spring.rabbitmq.port=5672\n"
                + "spring.rabbitmq.username=mq_user\n"
                + "spring.rabbitmq.password=cal-secret-19\n"
                + "spring.rabbitmq.virtual-host=vh\n");
        assertEquals("mq_user", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
    }

    @Test
    void rabbitMqShortPrefixFormParses() {
        ResolvedInfrastructureConnection resolved = parseFile("RABBITMQ", "properties",
                "rabbitmq.host=rabbit-b.example.test\n"
                + "rmq.username=rmq_user\n"
                + "rmq.password=cal-secret-20\n");
        assertEquals("rmq_user", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
    }

    // ---- MILVUS ----

    @Test
    void milvusRoRwConventionFileParses() {
        ResolvedInfrastructureConnection resolved = parseFile("MILVUS", "properties",
                "host=milvus-a.example.test\n"
                + "proxy_port=19530\n"
                + "ro_user=vec_ro\n"
                + "ro_passwd=cal-secret-21\n"
                + "rw_user=vec_rw\n"
                + "rw_passwd=cal-secret-22\n");
        assertEquals("vec_ro", resolved.getPrincipalSummary());
        assertEquals("READ_ONLY_PREFIX", resolved.getSafeFields().get("credentialMode"));
    }

    @Test
    void milvusGenericUsernamePasswordFileFallsBackReadWrite() {
        ResolvedInfrastructureConnection resolved = parseFile("MILVUS", "properties",
                "host=milvus-b.example.test\n"
                + "proxy_port=19530\n"
                + "username=vec_user\n"
                + "password=cal-secret-23\n");
        assertEquals("vec_user", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
        assertEquals("READ_WRITE_PREFIX", resolved.getSafeFields().get("credentialMode"));
    }

    // ---- 服务集成（CANAL/KETTLEPACK/OSS/DINGTALK） ----

    @Test
    void canalFileParses() {
        ResolvedInfrastructureConnection resolved = parseFile("CANAL", "properties",
                "host=canal-a.example.test\n"
                + "port=11111\n"
                + "user=canal_user\n"
                + "passwd=cal-secret-24\n");
        assertEquals("canal_user", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
    }

    @Test
    void canalPrefixedCredentialFormParses() {
        ResolvedInfrastructureConnection resolved = parseFile("CANAL", "properties",
                "host=canal-b.example.test\n"
                + "port=11111\n"
                + "canal.user=canal_admin\n"
                + "canal.passwd=cal-secret-25\n");
        assertEquals("canal_admin", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
        assertEquals("cal-secret-25", resolved.reveal("password"));
    }

    @Test
    void ossAliyunPrefixedFileParses() {
        ResolvedInfrastructureConnection resolved = parseFile("OSS", "properties",
                "aliyun.oss.endpoint=https://oss-cn-shanghai.aliyuncs.com\n"
                + "aliyun.oss.bucket=bond-doc\n"
                + "aliyun.access-key=oss_ak\n"
                + "aliyun.secret-key=cal-secret-26\n");
        assertEquals("oss_ak", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
    }

    @Test
    void ossCustomBusinessPrefixFormParses() {
        ResolvedInfrastructureConnection resolved = parseFile("OSS", "properties",
                "endpoint=https://oss-cn-shanghai.aliyuncs.com\n"
                + "bucket=bond-doc\n"
                + "prod.accesskey=oss_ak2\n"
                + "prod.secretkey=cal-secret-27\n");
        assertEquals("oss_ak2", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
        assertEquals("cal-secret-27", resolved.reveal("secretKey"));
    }

    @Test
    void dingTalkTokenFileParses() {
        ResolvedInfrastructureConnection resolved = parseFile("DINGTALK", "properties",
                "access_token=cal-token-28\n");
        assertEquals(SecretState.AVAILABLE, resolved.getState());
    }

    // ---- 20260921 真实产线文件残面校准（301 全量扫描实测发现） ----

    @Test
    void oracleDatasyncPasswFileParsesWithoutServiceName() {
        // 真实文件 qa__oracle_datasync_conn：host/port/user/passw，无 service_name
        ResolvedInfrastructureConnection resolved = parseFile("ORACLE", "properties",
                "host=192.0.2.242\n"
                + "port=1521\n"
                + "user=dmetl_qa\n"
                + "passw=cal-secret-29\n");
        assertEquals("192.0.2.242:1521", resolved.getEndpointSummary());
        assertEquals("dmetl_qa", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
        assertEquals("cal-secret-29", resolved.reveal("password"));
    }

    @Test
    void sqlserverDatasyncPasswFileParsesWithoutDatabase() {
        // 真实文件 qa__sqlserver_datasync_conn：host/port/user/passw，无 database
        ResolvedInfrastructureConnection resolved = parseFile("SQLSERVER", "properties",
                "host=192.0.2.185\n"
                + "port=1433\n"
                + "user=SA\n"
                + "passw=cal-secret-30\n");
        assertEquals("192.0.2.185:1433", resolved.getEndpointSummary());
        assertEquals("SA", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
    }

    @Test
    void readOnlyPasswVariantFileParses() {
        // 真实文件 prd__polar_tool_conn：dataId 是 polar_，内部前缀是 polarpg_，
        // 凭据键是 ro_passw/rw_passw 变体（带下划线前缀，后缀匹配不可达）
        ResolvedInfrastructureConnection resolved = parseFile("POLARDB_MYSQL", "properties",
                "host=pc-tool.rwlb.rds.aliyuncs.com\n"
                + "port=5432\n"
                + "rw_user=innodealing\n"
                + "rw_passw=cal-secret-31\n"
                + "ro_user=ops_readonly\n"
                + "ro_passw=cal-secret-32\n"
                + "id=pc-tool\n"
                + "ro_host=pc-tool.rwlb.rds.aliyuncs.com\n");
        assertEquals("ops_readonly", resolved.getPrincipalSummary());
        assertEquals("READ_ONLY_PREFIX", resolved.getSafeFields().get("credentialMode"));
        assertEquals("cal-secret-32", resolved.reveal("ro_passwd"));
    }

    @Test
    void readOnlyBlankCredentialFileParsesHonestlyMissing() {
        // 真实文件 prd__polar_coze_conn：ro_ 键存在但值全空（rw 凭据被注释），
        // 校准后应诚实解析出端点+MISSING（补配置），而不是解析失败
        ResolvedInfrastructureConnection resolved = parseFile("POLARDB_MYSQL", "properties",
                "host=pc-coze.rwlb.rds.aliyuncs.com\n"
                + "port=3306\n"
                + "ro_user=\n"
                + "ro_passwd=\n"
                + "id=pc-coze\n"
                + "ro_host=pc-coze.rwlb.rds.aliyuncs.com\n");
        assertEquals("pc-coze.rwlb.rds.aliyuncs.com:3306",
                resolved.getEndpointSummary());
        assertEquals(null, resolved.getPrincipalSummary());
        assertEquals(SecretState.MISSING, resolved.getState());
    }

    @Test
    void rocketMqTencentTdmqNameserverWithBareSecretKeyParses() {
        // 真实文件 uat__rocketmq_datasync_conn：腾讯 TDMQ nameserver + 裸 secret 键
        ResolvedInfrastructureConnection resolved = parseFile("ROCKETMQ", "properties",
                "nameserver=rocketmq-mmjpjvvekvke.rmqnamesrv-mmjpjvvekvke"
                + ".rocketmq.sh.qcloud.tencenttdmq.com:9876\n"
                + "accesskey=rkadmin\n"
                + "secret=cal-secret-33\n");
        assertTrue(resolved.getEndpointSummary().contains("qcloud.tencenttdmq.com:9876"),
                resolved.getEndpointSummary());
        assertEquals("rkadmin", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
        assertEquals("cal-secret-33", resolved.reveal("secretKey"));
    }

    @Test
    void milvusPasswVariantCredentialsParse() {
        // 真实形态（uat__milvus_general_conn）：凭据键是 ro_passw/rw_passw 变体
        ResolvedInfrastructureConnection resolved = parseFile("MILVUS", "properties",
                "host=milvus-c.example.test\n"
                + "proxy_port=19530\n"
                + "ro_user=ops_readonly\n"
                + "ro_passw=cal-secret-34\n");
        assertEquals("ops_readonly", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
        assertEquals("cal-secret-34", resolved.reveal("ro_passwd"));
    }

    @Test
    void urlBranchWithBarePasswKeyParses() {
        ResolvedInfrastructureConnection resolved = parseFile("MYSQL", "properties",
                "url=jdbc:mysql://rm-datasync.mysql.rds.aliyuncs.com:3306/sync_db\n"
                + "user=sync_rw\n"
                + "passw=cal-secret-35\n");
        assertEquals("sync_rw", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
        assertEquals("cal-secret-35", resolved.reveal("password"));
    }

    @Test
    void readOnlyEmptyCredentialsFallBackToReadWriteAccount() {
        // 真实文件 qa__mysql_innodealing_conn：ro_ 键是空壳、rw_ 凭据完好——
        // 不能因为 ro_ 形态在先就丢掉真实账号，应回落读写解析
        ResolvedInfrastructureConnection resolved = parseFile("MYSQL", "properties",
                "host=db.example.test\n"
                + "port=3306\n"
                + "rw_user=ops_root\n"
                + "rw_passwd=cal-secret-36\n"
                + "ro_user=\n"
                + "ro_passwd=\n"
                + "ro_host=db.example.test\n");
        assertEquals("ops_root", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
        assertEquals("READ_WRITE_PREFIX", resolved.getSafeFields().get("credentialMode"));
        assertEquals("cal-secret-36", resolved.reveal("password"));
    }

    @Test
    void hybridRoRwCredentialsWithoutReadOnlyHostExposeReadOnlyAccount() {
        // 真实文件 prd__mysql_inter_conn（20260921 运维二次实报）：键含
        // ro_user/ro_passwd（真值 ops_readonly）但无 ro_host——此前读写分支静默
        // 丢弃只读账号，账号摘要只出 rw 账号。口径=有只读凭据即暴露：账号摘要
        // 翻转只读账号+只读直通交付通道，rw 制品保留由策略按只读标注收敛。
        ResolvedInfrastructureConnection resolved = parseFile("MYSQL", "properties",
                "host=rm-uf645p17481sk9bns.mysql.rds.aliyuncs.com\n"
                + "port=3306\n"
                + "rw_user=ops_ops\n"
                + "rw_passwd=cal-secret-37\n"
                + "ro_user=ops_readonly\n"
                + "ro_passwd=cal-secret-38\n"
                + "flink_user=flink\n"
                + "flink_passwd=cal-secret-39\n"
                + "id=inter_db\n");
        assertEquals("rm-uf645p17481sk9bns.mysql.rds.aliyuncs.com:3306",
                resolved.getEndpointSummary());
        assertEquals("ops_readonly", resolved.getPrincipalSummary());
        assertEquals("ops_readonly", resolved.getSafeFields().get("roUser"));
        assertEquals("ops_ops", resolved.getSafeFields().get("rwUser"));
        assertEquals("inter_db", resolved.getSafeFields().get("database"));
        assertEquals(SecretState.AVAILABLE, resolved.getState());
        assertEquals("READ_ONLY_PREFIX", resolved.getSafeFields().get("credentialMode"));
        assertEquals("cal-secret-38", resolved.reveal("ro_passwd"));
        assertDeliveredFieldsContainNoSecret(resolved, "cal-secret-37");
        assertDeliveredFieldsContainNoSecret(resolved, "cal-secret-38");
        assertDeliveredFieldsContainNoSecret(resolved, "cal-secret-39");
    }

    // ---- helpers ----

    private ResolvedInfrastructureConnection parseFile(
            String productType, String format, String content) {
        Map<String, String> values = decoder.decode(format, content);
        return registry.parse(source(productType), values);
    }

    private void assertDeliveredFieldsContainNoSecret(
            ResolvedInfrastructureConnection resolved, String secret) {
        for (Map.Entry<String, String> entry : resolved.getSafeFields().entrySet()) {
            assertFalse(String.valueOf(entry.getValue()).contains(secret),
                    "safeFields[" + entry.getKey() + "] 泄漏明文秘钥");
        }
    }

    private SourceLocator source(String productType) {
        return new SourceLocator(
                "connection-" + productType, "source-" + productType,
                "cn-test", "instance-id", "Synthetic instance",
                "namespace-id", "Synthetic namespace", "public",
                productType.toLowerCase() + "_calibration_conn.properties", "properties",
                "SYNTHETIC", productType);
    }

    private Map<String, String> values(String... entries) {
        Map<String, String> result = new LinkedHashMap<>();
        for (int index = 0; index < entries.length; index += 2) {
            result.put(entries[index], entries[index + 1]);
        }
        return result;
    }
}
