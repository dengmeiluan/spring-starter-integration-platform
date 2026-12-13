package io.github.dengmeiluan.infra.configcenter;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 配置原文脱敏的契约。
 *
 * <p>2026-11-17 宿主实测：未脱敏时读一份生产 {@code *_conn.properties} 会直接返回
 * {@code passwd=明文}——配置中心因此成了「凭据不外泄」纪律的旁路。这组测试锁住
 * 「键名保留、值打码、非凭据不动」三条。
 */
class ConfigSecretMaskerTests {

    @Test
    void masksPasswordButKeepsKeyAndStructure() {
        String masked = ConfigSecretMasker.mask(
                "public.mysql_conn.host=172.16.5.150\n"
                        + "public.mysql_conn.port=22\n"
                        + "public.mysql_conn.passwd=ZT4w3ocdt2fj\n");
        assertTrue(masked.contains("public.mysql_conn.host=172.16.5.150"), "非凭据值必须原样保留");
        assertTrue(masked.contains("public.mysql_conn.port=22"), "端口这类非凭据必须原样保留");
        assertTrue(masked.contains("public.mysql_conn.passwd=******"), "口令必须打码，键名保留");
        assertFalse(masked.contains("ZT4w3ocdt2fj"), "明文口令绝对不能出现在结果里");
    }

    @Test
    void masksColonYamlAndQuotedJson() {
        assertTrue(ConfigSecretMasker.mask("spring:\n  datasource:\n    password: s3cr3t")
                .contains("password: " + ConfigSecretMasker.MASK));
        assertTrue(ConfigSecretMasker.mask("{\"accessKeyId\": \"LTAI5t\", \"secretKey\": \"abc\"}")
                .contains("\"secretKey\": \"" + ConfigSecretMasker.MASK + "\""));
    }

    @Test
    void leavesOrdinaryValuesUntouchedAndIsIdempotent() {
        String plain = "app.name=quotehub\nserver.port=7788\n";
        assertEquals(plain, ConfigSecretMasker.mask(plain));
        String once = ConfigSecretMasker.mask("db.password=abc");
        assertEquals(once, ConfigSecretMasker.mask(once), "已打码的内容再脱敏不得二次变化");
    }

    @Test
    void recognisesCredentialKeyNames() {
        for (String key : new String[]{"password", "passwd", "db.pwd", "secret", "api-token",
                "accessKeyId", "access_key_secret", "privateKey", "api_key", "authorization"}) {
            assertTrue(ConfigSecretMasker.isSecretKey(key), key + " 应被视为凭据");
        }
        for (String key : new String[]{"host", "port", "url", "database", "username", "timeout"}) {
            assertFalse(ConfigSecretMasker.isSecretKey(key), key + " 不应被视为凭据");
        }
        // 2026-11-27 变更：ro_ 豁免移除——线上 intl-prd 实测 ro_passwd 明文泄露给所有
        // config:view 用户。配置原文是静默全量下发，与连接中心「显式显示+审计」风险不对等。
        assertTrue(ConfigSecretMasker.isSecretKey("ro_passwd"), "只读口令同样打码（生产凭据最小扩散）");
        assertTrue(ConfigSecretMasker.isSecretKey("public.mysql_conn.ro_passwd"), "带命名空间的只读口令同样打码");
        assertTrue(ConfigSecretMasker.isSecretKey("rw_passwd"), "读写凭据仍须打码");
        assertTrue(ConfigSecretMasker.isSecretKey("public.mysql_conn.rw_passwd"), "带命名空间的读写凭据仍须打码");
    }

    @Test
    void fullMaskLevelAlsoMasksEmbeddedUrlSecrets() {
        String body = "datasource.url=jdbc:mysql://app_rw:DbPass99!@10.0.0.1:3306/app\n"
                + "mssql.url=jdbc:sqlserver://10.0.0.1:1433;databaseName=app;user=sa;password=SqlPass88!\n"
                + "cache.uri=redis://:RedisSec88@10.0.0.2:6379/0\n"
                + "mongo.conn=mongodb://admin:MongoSec77@10.0.0.3:27017/biz\n"
                + "amqp.url=amqp://mq_u:AmqpSec66@10.0.0.4:5672/vhost\n"
                + "webhook.http=http://u1:HttpSec55@10.0.0.5:8080/hook\n"
                + "webhook.https=https://u2:HttpsSec44@10.0.0.5:8443/hook\n"
                + "safe.url=jdbc:mysql://10.0.0.1:3306/app?useSSL=false\n"
                + "safe.mssql=jdbc:sqlserver://10.0.0.1:1433;databaseName=app;encrypt=true\n";
        String masked = ConfigSecretMasker.mask(body);
        assertFalse(masked.contains("DbPass99!"), "FULL 档不得泄露 JDBC 内嵌密码");
        assertFalse(masked.contains("SqlPass88!"), "FULL 档不得泄露 SQL Server 分号连接串内嵌密码");
        assertFalse(masked.contains("RedisSec88"), "FULL 档不得泄露 Redis 内嵌密码");
        assertFalse(masked.contains("MongoSec77"), "FULL 档不得泄露 MongoDB 内嵌密码");
        assertFalse(masked.contains("AmqpSec66"), "FULL 档不得泄露 AMQP 内嵌密码");
        assertFalse(masked.contains("HttpSec55"), "FULL 档不得泄露 HTTP 内嵌密码");
        assertFalse(masked.contains("HttpsSec44"), "FULL 档不得泄露 HTTPS 内嵌密码");
        assertTrue(masked.contains("datasource.url=" + ConfigSecretMasker.MASK));
        assertTrue(masked.contains("mssql.url=" + ConfigSecretMasker.MASK));
        assertTrue(masked.contains("cache.uri=" + ConfigSecretMasker.MASK));
        assertTrue(masked.contains("mongo.conn=" + ConfigSecretMasker.MASK));
        assertTrue(masked.contains("amqp.url=" + ConfigSecretMasker.MASK));
        assertTrue(masked.contains("webhook.http=" + ConfigSecretMasker.MASK));
        assertTrue(masked.contains("webhook.https=" + ConfigSecretMasker.MASK));
        assertTrue(masked.contains("safe.url=jdbc:mysql://10.0.0.1:3306/app?useSSL=false"),
                "不含凭据的纯 URL 必须保留");
        assertTrue(masked.contains("safe.mssql=jdbc:sqlserver://10.0.0.1:1433;databaseName=app;encrypt=true"),
                "不含凭据的 SQL Server 连接串必须保留");
    }

    @Test
    void masksRequiredSecretVocabularyAndYamlListAndArrayKeysIdempotently() {
        String raw = "ro_passwd=ro1\n"
                + "rw_passwd=rw2\n"
                + "password=pw3\n"
                + "passwd=pw4\n"
                + "secretKey=sk5\n"
                + "accessKey=ak6\n"
                + "accessToken=at7\n"
                + "privateKey=pk8\n"
                + "oauth.clients[0].clientSecret=cs9\n"
                + "endpoints:\n"
                + "  - password: yamlListPass10\n"
                + "  - https://u:listUrlPass11@api.example.com/v1\n"
                + "  - https://api.example.com/public\n";
        String masked = ConfigSecretMasker.mask(raw);
        for (String leaked : new String[]{"ro1", "rw2", "pw3", "pw4", "sk5", "ak6", "at7",
                "pk8", "cs9", "yamlListPass10", "listUrlPass11"}) {
            assertFalse(masked.contains(leaked), "不得泄露: " + leaked);
        }
        assertTrue(masked.contains("ro_passwd=******"));
        assertTrue(masked.contains("rw_passwd=******"));
        assertTrue(masked.contains("password=******"));
        assertTrue(masked.contains("passwd=******"));
        assertTrue(masked.contains("secretKey=******"));
        assertTrue(masked.contains("accessKey=******"));
        assertTrue(masked.contains("accessToken=******"));
        assertTrue(masked.contains("privateKey=******"));
        assertTrue(masked.contains("oauth.clients[0].clientSecret=******"));
        assertTrue(masked.contains("  - password: ******"));
        assertTrue(masked.contains("  - ******"));
        assertTrue(masked.contains("  - https://api.example.com/public"));
        assertEquals(masked, ConfigSecretMasker.mask(masked), "脱敏后再次执行必须幂等");
        assertEquals("password: \"******\"", ConfigSecretMasker.mask("password: \"******\""),
                "已打码的带引号占位值保持幂等不误报变化");
    }

    @Test
    void masksYamlBlockScalarsPemPrivateKeysAndPropertiesLineContinuations() {
        String yamlBlock = "jwt:\r\n"
                + "  privateKey: | # signing key\r\n"
                + "    secret-line-1\r\n"
                + "\r\n"
                + "    secret-line-2\r\n"
                + "  issuer: quote-hub\r\n"
                + "items:\n"
                + "  - privateKey: >-\n"
                + "      folded-secret-a\n"
                + "      folded-secret-b\n"
                + "    host: 10.0.0.9\n";
        String maskedYaml = ConfigSecretMasker.mask(yamlBlock);
        for (String leak : new String[]{"secret-line-1", "secret-line-2", "folded-secret-a", "folded-secret-b"}) {
            assertFalse(maskedYaml.contains(leak), "YAML 块标量私钥不得泄露: " + leak);
        }
        assertTrue(maskedYaml.contains("  privateKey: | # signing key\r\n    ******\r\n\r\n    ******\r\n  issuer: quote-hub\r\n"));
        assertTrue(maskedYaml.contains("  - privateKey: >-\n      ******\n      ******\n    host: 10.0.0.9\n"));
        assertEquals(maskedYaml, ConfigSecretMasker.mask(maskedYaml), "YAML 块标量脱敏必须幂等");

        String pemYaml = "tls:\n"
                + "  cert: |\n"
                + "    -----BEGIN RSA PRIVATE KEY-----\n"
                + "    MIIEowIBAAKCAQEA7V_BODY_1\n"
                + "    SECOND_RSA_LINE_2\n"
                + "    -----END RSA PRIVATE KEY-----\n"
                + "  ec: |\n"
                + "    -----BEGIN EC PRIVATE KEY-----\n"
                + "    MHcCAQEEI_EC_BODY\n"
                + "    -----END EC PRIVATE KEY-----\n"
                + "  openssh: |\n"
                + "    -----BEGIN OPENSSH PRIVATE KEY-----\n"
                + "    b3BlbnNzaC1rZXktdjE_SSH_BODY\n"
                + "    -----END OPENSSH PRIVATE KEY-----\n"
                + "  publicCert: |\n"
                + "    -----BEGIN PUBLIC KEY-----\n"
                + "    MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8A\n"
                + "    -----END PUBLIC KEY-----\n";
        String maskedPem = ConfigSecretMasker.mask(pemYaml);
        for (String leak : new String[]{"MIIEowIBAAKCAQEA7V_BODY_1", "SECOND_RSA_LINE_2",
                "MHcCAQEEI_EC_BODY", "b3BlbnNzaC1rZXktdjE_SSH_BODY"}) {
            assertFalse(maskedPem.contains(leak), "PEM 私钥体不得泄露: " + leak);
        }
        assertTrue(maskedPem.contains("    -----BEGIN RSA PRIVATE KEY-----\n    ******\n    ******\n    -----END RSA PRIVATE KEY-----"));
        assertTrue(maskedPem.contains("    -----BEGIN OPENSSH PRIVATE KEY-----\n    ******\n    -----END OPENSSH PRIVATE KEY-----"));
        assertTrue(maskedPem.contains("MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8A"), "公钥 PEM 不应被误伤打码");
        assertEquals(maskedPem, ConfigSecretMasker.mask(maskedPem), "PEM 私钥块脱敏必须幂等");

        String propsContinuation = "db.password=partOneSecret\\\n"
                + "  partTwoSecret\\\\\\\n"
                + "  partThreeSecret\n"
                + "dir.path=C:\\\\temp\\\\\n"
                + "app.name=orders\n";
        String maskedProps = ConfigSecretMasker.mask(propsContinuation);
        for (String leak : new String[]{"partOneSecret", "partTwoSecret", "partThreeSecret"}) {
            assertFalse(maskedProps.contains(leak), ".properties 续行口令不得泄露: " + leak);
        }
        assertTrue(maskedProps.contains("db.password=******\n  ******\n  ******\n"));
        assertTrue(maskedProps.contains("dir.path=C:\\\\temp\\\\\napp.name=orders\n"),
                "偶反斜杠末尾与后续普通配置行不得误伤");
        assertEquals(maskedProps, ConfigSecretMasker.mask(maskedProps), ".properties 续行脱敏必须幂等");
    }

    @Test
    void masksYamlListUrlCommentsJsonArrayUrlsAndEscapedQuotesIdempotently() {
        String tricky = "endpoints:\n"
                + "  - https://user:yamlCommentPass@api.example.com/hook # qa\n"
                + "  - \"https://user:quotedCommaPass@api.example.com/hook\", # qa2\n"
                + "  - https://public.example.com/health # ok\n"
                + "[\n"
                + "  \"https://user:jsonArrayPass@api.example.com/hook\",\n"
                + "  \"redis://:redisArrayPass@10.0.0.1:6379\",\n"
                + "  \"https://safe.example.com/hook\"\n"
                + "]\n"
                + "{\"webhooks\": [\"https://u:nestedArrPass@api.example.com/v2\", \"https://ok.example.com\"]}\n"
                + "{\"password\": \"ab\\\"escapedJsonSecret\", \"name\": \"orders\"}\n"
                + "  \"password\": \"line\\\"escapedSecret\",\n";
        String masked = ConfigSecretMasker.mask(tricky);
        for (String leak : new String[]{"yamlCommentPass", "quotedCommaPass", "jsonArrayPass",
                "redisArrayPass", "nestedArrPass", "escapedJsonSecret", "line\\\"escapedSecret"}) {
            assertFalse(masked.contains(leak), "不得泄露明文: " + leak);
        }
        assertTrue(masked.contains("  - ****** # qa"));
        assertTrue(masked.contains("  - \"******\", # qa2"));
        assertTrue(masked.contains("  - https://public.example.com/health # ok"));
        assertTrue(masked.contains("  \"******\",\n  \"******\",\n  \"https://safe.example.com/hook\""));
        assertTrue(masked.contains("{\"webhooks\": [\"******\", \"https://ok.example.com\"]}"));
        assertTrue(masked.contains("{\"password\": \"******\", \"name\": \"orders\"}"));
        assertTrue(masked.contains("  \"password\": \"******\",\n"));
        assertEquals(masked, ConfigSecretMasker.mask(masked), "所有新增形态脱敏必须幂等");
    }
}
