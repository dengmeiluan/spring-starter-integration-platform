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
        // 只读凭据必须与连接中心同口径：那里 READ_ONLY_PREFIX 通道是放行 ro_passwd 的，
        // 配置原文若把它打码，同一个口令在两处自相矛盾。
        assertFalse(ConfigSecretMasker.isSecretKey("ro_passwd"), "ro_ 前缀只读凭据不应打码");
        assertFalse(ConfigSecretMasker.isSecretKey("public.mysql_conn.ro_passwd"), "带命名空间的 ro_ 键同理");
        assertTrue(ConfigSecretMasker.isSecretKey("rw_passwd"), "读写凭据仍须打码");
        assertTrue(ConfigSecretMasker.isSecretKey("public.mysql_conn.rw_passwd"), "带命名空间的读写凭据仍须打码");
    }
}
