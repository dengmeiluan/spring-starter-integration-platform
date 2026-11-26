package io.github.dengmeiluan.infra.core;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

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
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSnapshotRecord;
import io.github.dengmeiluan.infra.entity.InfrastructureFacetValue;
import io.github.dengmeiluan.infra.entity.InfrastructureSavedView;
import io.github.dengmeiluan.infra.entity.InfrastructureUserRecent;
import io.github.dengmeiluan.infra.mapper.InfrastructureFacetValueMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureSavedViewMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureUserRecentMapper;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructureSavedViewVO;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import com.fasterxml.jackson.databind.JsonNode;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashSet;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * ConnectionCalibrationTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see ConnectionFileCalibrationMatrixTest
 * @see SidePathRoundTripScalingGuardTest
 * @see SpringBoot2312PropertiesTemplateRendererTest
 * @see InfrastructureAdditionalTemplateRendererTest
 */
@Suite
@SelectClasses({ConnectionCalibrationTests.ConnectionFileCalibrationMatrixTest.class, ConnectionCalibrationTests.SidePathRoundTripScalingGuardTest.class, ConnectionCalibrationTests.SpringBoot2312PropertiesTemplateRendererTest.class, ConnectionCalibrationTests.InfrastructureAdditionalTemplateRendererTest.class})
public final class ConnectionCalibrationTests {
    private ConnectionCalibrationTests() {
    }

    // ──── ConnectionFileCalibrationMatrixTest ────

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
    static class ConnectionFileCalibrationMatrixTest {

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


    // ──── SidePathRoundTripScalingGuardTest ────

    /**
     * 🔴 <b>主干之外三条路径的往返数与行数无关。</b>
     *
     * <p>Task 11b 只给<b>连接列表</b>的资源计数上了 {@code times(1)} 锁
     * （{@code ConnectionServerPageTest#theWholePageIsCountedInOneBatchCallCarryingEveryConnectionId}），
     * 而同一个失效模式在其余几条路径上一条都没被守住。本类逐条补上：</p>
     * <ul>
     *   <li><b>facet 值域重算</b>（快照发布事务内）—— 记录数 → 写入次数；</li>
     *   <li><b>最近使用</b>（命令面板空态）—— 行数 → 读取次数；</li>
     *   <li><b>常用视图列表</b> —— 行数 → 读取次数，外加 {@code save} 的三次往返定额。</li>
     * </ul>
     *
     * <h3>统一搜索文档维护为什么不在本类里</h3>
     * <p>它<b>已经被锁住了</b>，不需要第二份：
     * {@code InfraUnifiedSearchDocMaintainerTest#oversizedConnectionSnapshotIsSplitIntoNonEmptyBatches}
     * 用 501 行断言恰好 2 次 {@code upsertBatch}（500 + 1），逐行写会得到 501 次。
     * 查询侧 {@code InfrastructureUnifiedSearchQueryService#search} 是一条 SQL 到底、
     * 无按行回查。重复加锁只会制造两处会一起漂移的判据。</p>
     *
     * <h3>本类验不到什么（必须说清）</h3>
     * <p>它数的是<b>往返次数</b>，不是执行代价。一条 {@code INSERT ... VALUES} 带 3000 元组
     * 在这里与带 3 元组记作同一次；单条语句的绑定变量上限、真实耗时、执行计划
     * <b>本仓库原理上无法自证</b>（无生产数据、无可连真库）。
     * 边界见 {@code docs/ARCHITECTURE.md}。</p>
     *
     * <p>Java 8：无 {@code var} / {@code List.of} / {@code Set.of} / 文本块。</p>
     */
    static class SidePathRoundTripScalingGuardTest {

        // ------------------------------------------------------- facet 值域重算

        /**
         * 🔴 <b>整批一次写，写入次数与记录数、与产出的 facet 行数都无关。</b>
         *
         * <p>本路径挂在<b>快照发布事务内</b>（{@code InfrastructureConnectionSnapshotStoreImpl}
         * 的 publish 回调）。逐行 INSERT 在这里不只是慢——它把发布事务的持有时间乘上行数，
         * 而 instance 维的基数与连接数同阶（类注释原话），千条连接就是千次往返卡在同一个
         * 写事务里。</p>
         *
         * <p>探针刻意给每条记录不同的 instanceName，让产出行数<b>随记录数增长</b>：
         * 若产出恒定，那「1 次写入」就是碰巧成立，而不是被批量形态保证的。</p>
         */
        @Test
        void facetRebuildWritesOnceNoMatterHowManyRecordsAndFacetRowsItProduces() {
            CountingFacetMapper small = new CountingFacetMapper();
            CountingFacetMapper large = new CountingFacetMapper();

            rebuildService(small).rebuild("snapshot-v1", records(3));
            rebuildService(large).rebuild("snapshot-v1", records(300));

            // 判据自守：探针真的把行数拉开了，否则下面的相等是空对空
            assertTrue(large.insertedRows > small.insertedRows + 100,
                    "探针没能让 facet 行数随记录数增长（小 " + small.insertedRows
                            + " / 大 " + large.insertedRows + "），本条断言失去意义");

            assertEquals(1, small.deleteCalls, "清旧值域应恰好一次");
            assertEquals(1, small.batchInsertCalls, "写入应恰好一次");
            assertEquals(1, large.deleteCalls,
                    "清旧值域次数随记录数变了: " + large.deleteCalls);
            assertEquals(1, large.batchInsertCalls,
                    "写入次数随记录数变了（" + large.batchInsertCalls + " 次 / "
                            + large.insertedRows + " 行）——逐行写会把快照发布事务拖成 N 次往返");
        }

        /** 空快照只清不写：空集合会生成 {@code VALUES} 后悬空的非法 SQL。 */
        @Test
        void anEmptySnapshotClearsTheDomainWithoutIssuingAnEmptyInsert() {
            CountingFacetMapper mapper = new CountingFacetMapper();

            rebuildService(mapper).rebuild("snapshot-v1",
                    new ArrayList<InfrastructureConnectionSnapshotRecord>());

            assertEquals(1, mapper.deleteCalls);
            assertEquals(0, mapper.batchInsertCalls, "空值域不该发一条空 INSERT");
        }

        // ----------------------------------------------------------- 最近使用

        /**
         * <b>命令面板空态一次查库，不按行回查。</b>
         *
         * <p>今天的 {@code InfrastructureUserRecentMapper} 接口上<b>没有</b>按 id 取单行的
         * 方法，所以 N+1 眼下写不出来——但那是<b>接口形状</b>给的保障，不是断言给的。
         * 哪天有人为了给「最近使用」补上标题/健康态而加一个按 objectKey 的单行查询并放进
         * 循环里，本条会红。</p>
         */
        @Test
        void theRecentListReadsOnceRegardlessOfHowManyRowsComeBack() {
            CountingRecentMapper few = new CountingRecentMapper(3);
            CountingRecentMapper many = new CountingRecentMapper(50);

            int fewSize = recentService(few).listRecent().size();
            int manySize = recentService(many).listRecent().size();

            // 判据自守：两次真的读到了行，且大的那次确实被截到展示上限
            assertEquals(3, fewSize, "探针没读到行，往返计数失去意义");
            assertEquals(InfrastructureUserRecentService.RECENT_LIMIT, manySize);

            assertEquals(1, few.listCalls);
            assertEquals(1, many.listCalls,
                    "最近使用的读取次数随行数变了: " + many.listCalls);
        }

        // --------------------------------------------------------- 常用视图

        /** <b>视图列表一次查库</b>——逐行解码 {@code filter_json} 全在 Java 侧，不回库。 */
        @Test
        void theSavedViewListReadsOnceRegardlessOfHowManyViewsTheUserHas() {
            CountingSavedViewMapper few = savedViews(2);
            CountingSavedViewMapper many = savedViews(60);

            List<InfrastructureSavedViewVO> fewViews = savedViewService(few).list(
                    InfrastructureSavedViewCodec.SCOPE_CONNECTIONS);
            List<InfrastructureSavedViewVO> manyViews = savedViewService(many).list(
                    InfrastructureSavedViewCodec.SCOPE_CONNECTIONS);

            // 判据自守：行数真的拉开了
            assertEquals(2, fewViews.size(), "探针没读到视图，往返计数失去意义");
            assertEquals(60, manyViews.size());

            assertEquals(1, few.listCalls);
            assertEquals(1, many.listCalls,
                    "视图列表的读取次数随行数变了: " + many.listCalls);
        }

        /**
         * <b>保存一个视图恒定三次往返：读（封顶判定）→ upsert → 再读（取 id）。</b>
         *
         * <p>这不是 N+1（与行数无关），但它是主干之外<b>确实存在</b>的额外往返，理由写在
         * {@code InfrastructureSavedViewService#save} 上：upsert 命中冲突分支时
         * {@code useGeneratedKeys} 回填的是「本次没插入的那行」的主键，各方言行为还不一致。
         * 把这个 3 钉住，是为了让「顺手再读一次」这种增量不会无人裁决地漏进来。</p>
         */
        @Test
        void savingOneViewCostsExactlyThreeRoundTrips() {
            CountingSavedViewMapper mapper = savedViews(0);

            savedViewService(mapper).save(
                    InfrastructureSavedViewCodec.SCOPE_CONNECTIONS, "生产异常", null);

            assertEquals(2, mapper.listCalls, "保存路径的读次数变了（封顶判定 1 + 取 id 1）");
            assertEquals(1, mapper.upsertCalls);
            assertEquals(3, mapper.listCalls + mapper.upsertCalls + mapper.deleteCalls,
                    "保存一个视图的往返总数不再是 3，请重新裁决");
        }

        // ------------------------------------------------------------- 装配

        private static InfrastructureFacetValueRebuildService rebuildService(
                InfrastructureFacetValueMapper mapper) {
            return new InfrastructureFacetValueRebuildService(
                    mapper, new InfrastructureConnectionSnapshotCodec(new ObjectMapper()));
        }

        private static InfrastructureUserRecentService recentService(
                InfrastructureUserRecentMapper mapper) {
            return new InfrastructureUserRecentService(mapper, securityContext());
        }

        private static InfrastructureSavedViewService savedViewService(
                InfrastructureSavedViewMapper mapper) {
            return new InfrastructureSavedViewService(mapper, securityContext());
        }

        private static InfrastructureSecurityContext securityContext() {
            final InfraUser user = new InfraUser(77L, "deng", new HashSet<String>(
                    Arrays.asList(InfrastructureUnifiedSearchService.PERMISSION_CONNECTION_VIEW)));
            return new InfrastructureSecurityContext() {
                @Override
                public InfraUser currentUser() {
                    return user;
                }

                @Override
                public InfraUser authenticateToken(String token) {
                    throw new UnsupportedOperationException();
                }
            };
        }

        /** 每条记录一个独立 instanceName —— 让 facet 行数随记录数线性增长。 */
        private static List<InfrastructureConnectionSnapshotRecord> records(int size) {
            List<InfrastructureConnectionSnapshotRecord> rows =
                    new ArrayList<InfrastructureConnectionSnapshotRecord>();
            for (int i = 0; i < size; i++) {
                InfrastructureConnectionSnapshotRecord row =
                        new InfrastructureConnectionSnapshotRecord();
                row.setEnvironment("uat");
                row.setProductType("MYSQL");
                row.setHealthState("HEALTHY");
                row.setInstanceName("mysql-node-" + i);
                row.setNamespaceName("ns-" + i);
                rows.add(row);
            }
            return rows;
        }

        private static CountingSavedViewMapper savedViews(int size) {
            CountingSavedViewMapper mapper = new CountingSavedViewMapper();
            for (int i = 0; i < size; i++) {
                InfrastructureSavedView view = new InfrastructureSavedView();
                view.setUserId("77");
                view.setScope(InfrastructureSavedViewCodec.SCOPE_CONNECTIONS);
                // 补零让名字的字典序与插入序一致，读回顺序稳定
                view.setName(String.format("view-%03d", i));
                view.setFilterJson("{}");
                mapper.seed(view);
            }
            return mapper;
        }

        // ------------------------------------------------------------- 计次桩

        private static final class CountingFacetMapper implements InfrastructureFacetValueMapper {
            int deleteCalls;
            int batchInsertCalls;
            int insertedRows;

            @Override
            public int deleteBySnapshotVersion(String snapshotVersion) {
                deleteCalls++;
                return 0;
            }
            @Override
            public int deleteBySnapshotVersions(java.util.List<String> versions) {
                return 0;
            }

            @Override
            public int batchInsert(List<InfrastructureFacetValue> rows) {
                batchInsertCalls++;
                insertedRows += rows.size();
                return rows.size();
            }

            @Override
            public List<InfrastructureFacetValue> searchByLabelPrefix(
                    String snapshotVersion, String keyword, int limit) {
                throw new UnsupportedOperationException();
            }
        }

        private static final class CountingRecentMapper implements InfrastructureUserRecentMapper {
            private final List<InfrastructureUserRecent> rows =
                    new ArrayList<InfrastructureUserRecent>();
            int listCalls;

            CountingRecentMapper(int size) {
                for (int i = 0; i < size; i++) {
                    InfrastructureUserRecent row = new InfrastructureUserRecent();
                    row.setUserId("77");
                    row.setObjectType("CONNECTION");
                    row.setObjectKey("conn-" + i);
                    row.setUseCount(Long.valueOf(i + 1));
                    // 显式固定时间戳：同毫秒会让排序不确定（Task 9 记录的同一个坑）
                    row.setLastUsedAt(LocalDateTime.of(2026, 8, 1, 0, 0).plusMinutes(i));
                    rows.add(row);
                }
            }

            @Override
            public int touch(String userId, String objectType, String objectKey) {
                throw new UnsupportedOperationException();
            }

            @Override
            public int prune(String userId, int keep) {
                throw new UnsupportedOperationException();
            }

            @Override
            public List<InfrastructureUserRecent> listRecent(String userId, List<String> objectTypes,
                                                             LocalDateTime since, int limit) {
                listCalls++;
                return rows;
            }
        }

        /** 按 {@code (userId, scope)} 过滤并按名升序的内存表，语义同 XML；顺带计次。 */
        private static final class CountingSavedViewMapper implements InfrastructureSavedViewMapper {
            private final List<InfrastructureSavedView> rows =
                    new ArrayList<InfrastructureSavedView>();
            private long nextId = 1L;
            int listCalls;
            int upsertCalls;
            int deleteCalls;

            void seed(InfrastructureSavedView view) {
                view.setId(Long.valueOf(nextId++));
                rows.add(view);
            }

            @Override
            public int upsert(InfrastructureSavedView view) {
                upsertCalls++;
                for (InfrastructureSavedView row : rows) {
                    if (row.getUserId().equals(view.getUserId())
                            && row.getScope().equals(view.getScope())
                            && row.getName().equals(view.getName())) {
                        row.setFilterJson(view.getFilterJson());
                        return 1;
                    }
                }
                InfrastructureSavedView stored = new InfrastructureSavedView();
                stored.setId(Long.valueOf(nextId++));
                stored.setUserId(view.getUserId());
                stored.setScope(view.getScope());
                stored.setName(view.getName());
                stored.setFilterJson(view.getFilterJson());
                rows.add(stored);
                return 1;
            }

            @Override
            public List<InfrastructureSavedView> listByUserAndScope(String userId, String scope) {
                listCalls++;
                List<InfrastructureSavedView> hit = new ArrayList<InfrastructureSavedView>();
                for (InfrastructureSavedView row : rows) {
                    if (row.getUserId().equals(userId) && row.getScope().equals(scope)) {
                        hit.add(row);
                    }
                }
                return hit;
            }

            @Override
            public int deleteByIdAndUser(Long id, String userId) {
                deleteCalls++;
                for (Iterator<InfrastructureSavedView> it = rows.iterator(); it.hasNext(); ) {
                    InfrastructureSavedView row = it.next();
                    if (row.getId().equals(id) && row.getUserId().equals(userId)) {
                        it.remove();
                        return 1;
                    }
                }
                return 0;
            }
        }
    }


    // ──── SpringBoot2312PropertiesTemplateRendererTest ────

    static class SpringBoot2312PropertiesTemplateRendererTest {

        private static final InfrastructureTemplateKey KEY = new InfrastructureTemplateKey(
                "NACOS", "SPRING_BOOT", "2.3.12.RELEASE", "PROPERTIES", "ENV_REFERENCE");

        @Test
        void rendersExactHoxtonCompatiblePropertiesWithoutConfigImportOrLiteralCredentials()
                throws Exception {
            SpringBoot2312PropertiesTemplateRenderer renderer =
                    new SpringBoot2312PropertiesTemplateRenderer();

            Map<String, byte[]> files;
            try (InfrastructureTemplateContext context = context()) {
                files = renderer.render(context);
            }

            assertEquals(KEY, renderer.key());
            assertEquals(InfrastructureTemplateCompatibility.NATIVE_TEMPLATE,
                    renderer.compatibility());
            assertFalse(renderer.requiresCredential());
            assertEquals(new LinkedHashSet<>(Arrays.asList(
                            "bootstrap.properties",
                            "application-dev.properties",
                            "connection-manifest.json")),
                    files.keySet());

            String expectedBootstrap = String.join("\n",
                    "spring.application.name=synthetic-app",
                    "spring.profiles.active=dev",
                    "spring.cloud.bootstrap.enabled=true",
                    "spring.cloud.nacos.config.server-addr=nacos.example.test:8848",
                    "spring.cloud.nacos.config.namespace=synthetic-namespace-id",
                    "spring.cloud.nacos.config.group=synthetic-group",
                    "spring.cloud.nacos.config.file-extension=properties",
                    "spring.cloud.nacos.config.extension-configs[0].data-id=synthetic.properties",
                    "spring.cloud.nacos.config.extension-configs[0].group=synthetic-group",
                    "spring.cloud.nacos.config.extension-configs[0].refresh=true",
                    "spring.cloud.nacos.config.username=${NACOS_USERNAME:}",
                    "spring.cloud.nacos.config.password=${NACOS_PASSWORD:}");
            String bootstrap = text(files, "bootstrap.properties");
            assertEquals(expectedBootstrap, bootstrap);
            assertFalse(bootstrap.contains("spring.config.import"));
            assertFalse(bootstrap.contains("synthetic-nacos-password"));
            assertFalse(bootstrap.contains("synthetic-user:nacos"));

            JsonNode manifest = new ObjectMapper().readTree(text(files,
                    "connection-manifest.json"));
            assertEquals("synthetic-connection", manifest.path("connectionId").asText());
            assertEquals("dev", manifest.path("environment").asText());
            assertEquals("ALIYUN_MSE", manifest.path("provider").asText());
            assertEquals("nacos.example.test:8848",
                    manifest.path("nacosServerAddress").asText());
            assertEquals("synthetic-namespace-id", manifest.path("namespaceId").asText());
            assertEquals("PROPERTIES", manifest.path("targetFormat").asText());
            assertEquals("ENV_REFERENCE", manifest.path("credentialMode").asText());
            assertEquals("NATIVE_TEMPLATE", manifest.path("compatibility").asText());

            String allFiles = files.values().stream()
                    .map(value -> new String(value, StandardCharsets.UTF_8))
                    .reduce("", String::concat);
            assertFalse(allFiles.contains("synthetic-nacos-password"));
            assertFalse(allFiles.contains("synthetic-access-key"));
            assertFalse(allFiles.contains("@nacos.example.test"));
        }

        @Test
        void rejectsCredentialBearingNacosAddressEvenWithoutAScheme() {
            InfrastructureTemplateContext context = InfrastructureTemplateContext.builder()
                    .connection(connection(
                            "synthetic-user:synthetic-password@nacos.example.test:8848"))
                    .applicationName("synthetic-app")
                    .profile("dev")
                    .requestedDataIds(Collections.singletonList("synthetic.properties"))
                    .refreshFlags(Collections.singletonMap("synthetic.properties", true))
                    .build();

            try (InfrastructureTemplateContext ignored = context) {
                assertThrows(io.github.dengmeiluan.infra.common.BizException.class,
                        () -> new SpringBoot2312PropertiesTemplateRenderer().render(context));
            }
        }

        @Test
        void clearsCallbackScopedResolvedFieldsOnClose() {
            InfrastructureTemplateContext context = context();
            assertEquals("synthetic-nacos-password",
                    context.getResolvedField("password"));

            context.close();

            assertNull(context.getResolvedField("password"));
            assertEquals(Collections.emptyMap(), context.getResolvedFields());
        }

        static InfrastructureTemplateContext context() {
            Map<String, String> resolvedFields = new LinkedHashMap<>();
            resolvedFields.put("username", "synthetic-user");
            resolvedFields.put("password", "synthetic-nacos-password");
            resolvedFields.put("accessKey", "synthetic-access-key");
            return InfrastructureTemplateContext.builder()
                    .connection(connection())
                    .resolvedFields(resolvedFields)
                    .applicationName("synthetic-app")
                    .profile("dev")
                    .requestedDataIds(Collections.singletonList("synthetic.properties"))
                    .refreshFlags(Collections.singletonMap("synthetic.properties", true))
                    .build();
        }

        static InfrastructureConnectionVO connection() {
            return connection("nacos.example.test:8848");
        }

        private static InfrastructureConnectionVO connection(String nacosServerAddress) {
            return InfrastructureConnectionVO.builder()
                    .connectionId("synthetic-connection")
                    .environment("dev")
                    .providerType("ALIYUN_MSE")
                    .productType("NACOS")
                    .nacosServerAddress(nacosServerAddress)
                    .namespaceId("synthetic-namespace-id")
                    .namespaceName("synthetic-namespace")
                    .group("synthetic-group")
                    .dataId("synthetic.properties")
                    .configFormat("properties")
                    .secretState(SecretState.AVAILABLE)
                    .reasonCode("APPROVED_TEST_READ_WRITE")
                    .allowedExportFormats(Collections.singletonList(
                            "SPRING_BOOT_2_3_PROPERTIES"))
                    .allowedActions(Arrays.asList(
                            "GENERATE_TEMPLATE", "EXPORT_CREDENTIALS"))
                    .build();
        }

        private static String text(Map<String, byte[]> files, String name) {
            return new String(files.get(name), StandardCharsets.UTF_8);
        }
    }


    // ──── InfrastructureAdditionalTemplateRendererTest ────

    static class InfrastructureAdditionalTemplateRendererTest {

        @Test
        void springBoot24UsesConfigImportWithoutLeakingIntoThe2312BootstrapFamily() {
            SpringBoot24ConfigImportTemplateRenderer renderer =
                    new SpringBoot24ConfigImportTemplateRenderer();

            Map<String, byte[]> files;
            try (InfrastructureTemplateContext context = context()) {
                files = renderer.render(context);
            }

            assertEquals(new InfrastructureTemplateKey(
                            "NACOS", "SPRING_BOOT", "2.4+",
                            "PROPERTIES", "ENV_REFERENCE"),
                    renderer.key());
            assertEquals(new LinkedHashSet<>(Arrays.asList(
                            "application-dev.properties",
                            "connection-manifest.json")),
                    files.keySet());
            String application = text(files, "application-dev.properties");
            assertTrue(application.contains("spring.config.import=optional:nacos:"));
            assertFalse(application.contains("spring.cloud.bootstrap.enabled"));
            assertFalse(files.containsKey("bootstrap.properties"));
        }

        @Test
        void nativeDeveloperSnippetsUseEnvironmentReferencesForSupportedClients() {
            List<DeveloperClientTemplateRenderer> renderers = Arrays.asList(
                    DeveloperClientTemplateRenderer.jdbcProperties(),
                    DeveloperClientTemplateRenderer.jdbcYaml(),
                    DeveloperClientTemplateRenderer.pythonSqlAlchemy(),
                    DeveloperClientTemplateRenderer.pythonRedis(),
                    DeveloperClientTemplateRenderer.pythonElasticsearch(),
                    DeveloperClientTemplateRenderer.pythonKafka(),
                    DeveloperClientTemplateRenderer.nodeEnv(),
                    DeveloperClientTemplateRenderer.nodeJson(),
                    DeveloperClientTemplateRenderer.redisUri(),
                    DeveloperClientTemplateRenderer.kafkaClientProperties(),
                    DeveloperClientTemplateRenderer.rocketMqClientProperties());

            for (DeveloperClientTemplateRenderer renderer : renderers) {
                Map<String, byte[]> files;
                try (InfrastructureTemplateContext context = context()) {
                    files = renderer.render(context);
                }
                assertEquals(InfrastructureTemplateCompatibility.NATIVE_TEMPLATE,
                        renderer.compatibility(), renderer.key().toString());
                assertFalse(renderer.requiresCredential(), renderer.key().toString());
                assertEquals(1, files.size(), renderer.key().toString());
                String content = text(files, files.keySet().iterator().next());
                assertTrue(content.contains("${"), renderer.key().toString());
                assertFalse(content.contains("synthetic-nacos-password"),
                        renderer.key().toString());
                assertFalse(content.contains("synthetic-access-key"),
                        renderer.key().toString());
            }
        }

        @Test
        void desktopToolOutputsStayAssistedCopyUntilVersionedImportIsValidated() {
            List<DeveloperClientTemplateRenderer> renderers = Arrays.asList(
                    DeveloperClientTemplateRenderer.dataGripAssistedCopy(),
                    DeveloperClientTemplateRenderer.dBeaverAssistedCopy(),
                    DeveloperClientTemplateRenderer.redisDesktopAssistedCopy(),
                    DeveloperClientTemplateRenderer.elasticsearchDesktopAssistedCopy(),
                    DeveloperClientTemplateRenderer.navicatAssistedCopy());

            for (DeveloperClientTemplateRenderer renderer : renderers) {
                assertEquals(InfrastructureTemplateCompatibility.ASSISTED_COPY,
                        renderer.compatibility(), renderer.key().toString());
                try (InfrastructureTemplateContext context = context()) {
                    String content = text(renderer.render(context),
                            "assisted-copy.txt");
                    assertTrue(content.contains("辅助复制"), renderer.key().toString());
                    assertFalse(content.contains("一键导入"), renderer.key().toString());
                    assertFalse(content.contains("synthetic-nacos-password"),
                            renderer.key().toString());
                }
            }
        }

        @Test
        void nacosCoordinatesManifestContainsOnlySafeSourceCoordinates() {
            NacosCoordinatesTemplateRenderer renderer =
                    new NacosCoordinatesTemplateRenderer();

            String content;
            try (InfrastructureTemplateContext context = context()) {
                content = text(renderer.render(context), "nacos-coordinates.json");
            }

            assertTrue(content.contains("nacos.example.test:8848"));
            assertTrue(content.contains("synthetic-namespace-id"));
            assertTrue(content.contains("synthetic-group"));
            assertTrue(content.contains("synthetic.properties"));
            assertFalse(content.contains("synthetic-nacos-password"));
            assertFalse(content.contains("synthetic-access-key"));
        }

        private static InfrastructureTemplateContext context() {
            return SpringBoot2312PropertiesTemplateRendererTest.context();
        }

        private static String text(Map<String, byte[]> files, String name) {
            return new String(files.get(name), StandardCharsets.UTF_8);
        }
    }

}
