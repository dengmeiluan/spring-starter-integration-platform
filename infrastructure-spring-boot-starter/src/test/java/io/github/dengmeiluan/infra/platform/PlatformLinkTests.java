package io.github.dengmeiluan.infra.platform;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkSaveRequest;
import io.github.dengmeiluan.infra.entity.InfrastructurePlatformLink;
import io.github.dengmeiluan.infra.catalog.InfraUnifiedSearchDocMaintainer;
import io.github.dengmeiluan.infra.mapper.InfrastructurePlatformLinkMapper;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkVO;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * PlatformLinkTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructurePlatformLinkServiceImplTest
 * @see InfrastructurePlatformLinkCipherTest
 */
@Suite
@SelectClasses({PlatformLinkTests.InfrastructurePlatformLinkServiceImplTest.class, PlatformLinkTests.InfrastructurePlatformLinkCipherTest.class})
public final class PlatformLinkTests {
    private PlatformLinkTests() {
    }

    // ──── InfrastructurePlatformLinkServiceImplTest ────

    static class InfrastructurePlatformLinkServiceImplTest {

        private static final Instant NOW = Instant.parse("2026-08-11T02:00:00Z");

        private final InfrastructurePlatformLinkMapper mapper =
                mock(InfrastructurePlatformLinkMapper.class);
        private final InfrastructureModuleProperties properties =
                new InfrastructureModuleProperties();
        private final InfrastructurePlatformLinkCipher cipher =
                new InfrastructurePlatformLinkCipher(properties);
        private final Clock clock = Clock.fixed(NOW, ZoneId.of("UTC"));
        private final InfrastructureSecurityContext securityContext =
                mock(InfrastructureSecurityContext.class);
        private final InfrastructurePlatformLinkServiceImpl service =
                new InfrastructurePlatformLinkServiceImpl(
                        mapper, cipher, properties, clock, securityContext,
                        mock(InfraUnifiedSearchDocMaintainer.class));

        private InfrastructurePlatformLinkSaveRequest request(String url) {
            InfrastructurePlatformLinkSaveRequest request =
                    new InfrastructurePlatformLinkSaveRequest();
            request.setPlatformGroup("hermes");
            request.setLinkName("Hermes 大盘-QA");
            request.setEnvironment("qa");
            request.setUrl(url);
            request.setAccount("hermes_qa_ro");
            request.setRemark("只读账号");
            request.setSortNo(1);
            return request;
        }

        private InfrastructurePlatformLink entity(Long id) {
            InfrastructurePlatformLink link = new InfrastructurePlatformLink();
            link.setId(id);
            link.setPlatformGroup("hermes");
            link.setLinkName("Hermes 大盘-QA");
            link.setEnvironment("qa");
            link.setUrl("https://hermes-qa.example.com");
            link.setAccount("hermes_qa_ro");
            link.setRemark("只读账号");
            link.setSortNo(1);
            link.setUpdatedAt(LocalDateTime.now(ZoneId.of("UTC")));
            link.setDeleted(Boolean.FALSE);
            return link;
        }

        /**
         * Cipher 在构造时固化密钥材料（eager），配置 secretKey 后必须重建
         * cipher 与 service 才生效——与 InfrastructurePlatformLinkCipherTest 同形态。
         */
        private InfrastructurePlatformLinkCipher keyedCipher(String secretKey) {
            properties.getPlatformLink().setSecretKey(secretKey);
            return new InfrastructurePlatformLinkCipher(properties);
        }

        /**
         * 与 keyedCipher 同源的带密钥 Service（create/update/reveal 涉密路径专用）；
         * 与 keyedCipher 各自构造独立 Cipher 实例，同密钥材料（随机 IV 下跨实例兼容）。
         */
        private InfrastructurePlatformLinkServiceImpl keyedService(String secretKey) {
            return new InfrastructurePlatformLinkServiceImpl(
                    mapper, keyedCipher(secretKey), properties, clock, securityContext,
                    mock(InfraUnifiedSearchDocMaintainer.class));
        }

        @Test
        void listNeverExposesSecretCipherButExposesHasSecret() throws Exception {
            InfrastructurePlatformLink withSecret = entity(1L);
            withSecret.setSecretCipher("cipher-blob");
            InfrastructurePlatformLink withoutSecret = entity(2L);
            when(mapper.selectAllActive())
                    .thenReturn(Arrays.asList(withSecret, withoutSecret));

            List<InfrastructurePlatformLinkVO> vos = service.list();

            assertEquals(2, vos.size());
            assertTrue(vos.get(0).isHasSecret());
            assertFalse(vos.get(1).isHasSecret());
            // VO 结构性防泄漏：不存在 secret 字段，序列化键集合无 secret。
            // 注册 JSR-310 以对齐运行时 ObjectMapper（Boot 2.7 起裸 new ObjectMapper 不认 LocalDateTime，
            // 会让这条「泄漏面」断言因为序列化失败而假红，而不是因为它真的泄漏了）。
            String json = new com.fasterxml.jackson.databind.ObjectMapper()
                    .registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule())
                    .writeValueAsString(vos.get(0));
            assertFalse(json.contains("secretCipher"));
            assertFalse(json.toLowerCase().contains("password"));
        }

        @Test
        void createRejectsNonHttpUrl() {
            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> service.create(request("ftp://hermes.example.com")));
            assertEquals(InfrastructureCatalogErrorCode.PLATFORM_LINK_INVALID_URL,
                    exception.getErrorCode());
            verify(mapper, never()).insert(any());
        }

        @Test
        void createEncryptsPasswordAndPersistsOperator() {
            InfrastructurePlatformLinkServiceImpl keyedService = keyedService("test-key-001");
            when(securityContext.currentUser())
                    .thenReturn(new InfraUser(58L, "deng_test", Collections.emptySet()));
            when(mapper.insert(any())).thenReturn(1);

            keyedService.create(request("https://hermes-qa.example.com"));

            ArgumentCaptor<InfrastructurePlatformLink> captor =
                    ArgumentCaptor.forClass(InfrastructurePlatformLink.class);
            verify(mapper).insert(captor.capture());
            InfrastructurePlatformLink persisted = captor.getValue();
            assertTrue(persisted.getSecretCipher() == null,
                    "request 未带 password 时不得写入密文");
            assertEquals("deng_test", persisted.getCreatedBy());

            InfrastructurePlatformLinkSaveRequest withPassword =
                    request("https://hermes-qa.example.com");
            withPassword.setPassword("Xk9#mQ2vL8pR");
            keyedService.create(withPassword);
            verify(mapper, org.mockito.Mockito.times(2)).insert(captor.capture());
            InfrastructurePlatformLink withCipher = captor.getValue();
            assertTrue(withCipher.getSecretCipher() != null
                    && !withCipher.getSecretCipher().contains("Xk9#"),
                    "密文落库且不含明文片段");
        }

        @Test
        void createWithPasswordFailsHonestlyWhenKeyMissing() {
            InfrastructurePlatformLinkSaveRequest withPassword =
                    request("https://hermes-qa.example.com");
            withPassword.setPassword("secret");
            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class, () -> service.create(withPassword));
            assertEquals(InfrastructureCatalogErrorCode.PLATFORM_LINK_SECRET_NOT_CONFIGURED,
                    exception.getErrorCode());
            verify(mapper, never()).insert(any());
        }

        @Test
        void updateKeepsCipherWhenPasswordAbsentAndClearsWhenEmpty() {
            InfrastructurePlatformLinkCipher keyedCipher = keyedCipher("test-key-001");
            InfrastructurePlatformLinkServiceImpl keyedService =
                    keyedService("test-key-001");
            InfrastructurePlatformLink existing = entity(9L);
            String originalCipher = keyedCipher.encrypt("old-secret");
            existing.setSecretCipher(originalCipher);
            when(mapper.selectActiveById(9L)).thenReturn(existing);
            when(mapper.updateActive(any())).thenReturn(1);

            // password 缺省（null）= 不改动原密文
            keyedService.update(9L, request("https://hermes-qa.example.com"));
            ArgumentCaptor<InfrastructurePlatformLink> captor =
                    ArgumentCaptor.forClass(InfrastructurePlatformLink.class);
            verify(mapper).updateActive(captor.capture());
            assertEquals(originalCipher, captor.getValue().getSecretCipher());

            // password 显式空串 = 清除凭据
            InfrastructurePlatformLinkSaveRequest clearing =
                    request("https://hermes-qa.example.com");
            clearing.setPassword("");
            keyedService.update(9L, clearing);
            verify(mapper, org.mockito.Mockito.times(2)).updateActive(captor.capture());
            assertNull(captor.getValue().getSecretCipher());
        }

        @Test
        void updateMissingRowFailsNotFound() {
            when(mapper.selectActiveById(99L)).thenReturn(null);
            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> service.update(99L, request("https://hermes-qa.example.com")));
            assertEquals(InfrastructureCatalogErrorCode.PLATFORM_LINK_NOT_FOUND,
                    exception.getErrorCode());
        }

        @Test
        void deleteIsLogicalAndMissingRowFailsNotFound() {
            when(mapper.logicalDelete(org.mockito.ArgumentMatchers.eq(9L), any()))
                    .thenReturn(1);
            service.delete(9L);
            verify(mapper).logicalDelete(org.mockito.ArgumentMatchers.eq(9L), any());

            when(mapper.logicalDelete(org.mockito.ArgumentMatchers.eq(99L), any()))
                    .thenReturn(0);
            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class, () -> service.delete(99L));
            assertEquals(InfrastructureCatalogErrorCode.PLATFORM_LINK_NOT_FOUND,
                    exception.getErrorCode());
        }

        @Test
        void revealReturnsPlaintextWithConfiguredTtl() {
            properties.getPlatformLink().setRevealSeconds(45);
            InfrastructurePlatformLinkCipher keyedCipher = keyedCipher("test-key-001");
            InfrastructurePlatformLinkServiceImpl keyedService =
                    keyedService("test-key-001");
            InfrastructurePlatformLink existing = entity(3L);
            existing.setSecretCipher(keyedCipher.encrypt("Xk9#mQ2vL8pR"));
            when(mapper.selectActiveById(3L)).thenReturn(existing);

            io.github.dengmeiluan.infra.vo.InfrastructureSecretVO vo = keyedService.reveal(3L);

            assertEquals("Xk9#mQ2vL8pR", vo.getValue());
            assertEquals(NOW.plusSeconds(45), vo.getExpiresAt());
            assertFalse(vo.toString().contains("Xk9#"),
                    "InfrastructureSecretVO toString 不得泄漏明文");
        }

        @Test
        void revealWithoutSecretFailsNoSecret() {
            when(mapper.selectActiveById(4L)).thenReturn(entity(4L));
            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class, () -> service.reveal(4L));
            assertEquals(InfrastructureCatalogErrorCode.PLATFORM_LINK_NO_SECRET,
                    exception.getErrorCode());
        }

        @Test
        void revealMissingRowFailsNotFound() {
            when(mapper.selectActiveById(404L)).thenReturn(null);
            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class, () -> service.reveal(404L));
            assertEquals(InfrastructureCatalogErrorCode.PLATFORM_LINK_NOT_FOUND,
                    exception.getErrorCode());
        }

        @Test
        void revealFailsHonestlyWhenKeyMissing() {
            InfrastructurePlatformLink existing = entity(5L);
            existing.setSecretCipher("cipher-written-under-another-key");
            when(mapper.selectActiveById(5L)).thenReturn(existing);
            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class, () -> service.reveal(5L));
            // 无密钥时 requireKey() 在 try 前抛出，确定落 PLATFORM_LINK_SECRET_NOT_CONFIGURED；
            // 密钥在但解不开的情形见 revealWithUndecryptableCipherFailsInternalError
            assertEquals(InfrastructureCatalogErrorCode.PLATFORM_LINK_SECRET_NOT_CONFIGURED,
                    exception.getErrorCode());
        }

        @Test
        void revealWithUndecryptableCipherFailsInternalError() {
            // 密钥已配置但密文损坏/出自另一把密钥：catch-all 落 INTERNAL_ERROR（service 级映射）
            InfrastructurePlatformLinkServiceImpl keyed = keyedService("test-key-001");
            InfrastructurePlatformLink existing = entity(6L);
            existing.setSecretCipher("cipher-written-under-another-key");
            when(mapper.selectActiveById(6L)).thenReturn(existing);
            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class, () -> keyed.reveal(6L));
            assertEquals(InfrastructureCatalogErrorCode.INTERNAL_ERROR,
                    exception.getErrorCode());
        }
    }


    // ──── InfrastructurePlatformLinkCipherTest ────

    static class InfrastructurePlatformLinkCipherTest {

        private InfrastructurePlatformLinkCipher cipherWithKey(String key) {
            InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
            properties.getPlatformLink().setSecretKey(key);
            return new InfrastructurePlatformLinkCipher(properties);
        }

        @Test
        void encryptDecryptRoundTrip() {
            InfrastructurePlatformLinkCipher cipher = cipherWithKey("test-key-001");
            String cipherText = cipher.encrypt("Xk9#mQ2vL8pR");
            assertNotEquals("Xk9#mQ2vL8pR", cipherText);
            assertEquals("Xk9#mQ2vL8pR", cipher.decrypt(cipherText));
        }

        @Test
        void encryptProducesDistinctCipherTextPerInvocation() {
            InfrastructurePlatformLinkCipher cipher = cipherWithKey("test-key-001");
            assertNotEquals(cipher.encrypt("same-plain"), cipher.encrypt("same-plain"));
        }

        @Test
        void decryptRejectsTamperedCipherText() {
            InfrastructurePlatformLinkCipher cipher = cipherWithKey("test-key-001");
            String cipherText = cipher.encrypt("secret");
            String tampered = cipherText.substring(0, cipherText.length() - 2) + "AA";
            assertThrows(InfrastructureCatalogException.class, () -> cipher.decrypt(tampered));
        }

        @Test
        void missingKeyFailsHonestly() {
            InfrastructurePlatformLinkCipher cipher = cipherWithKey("  ");
            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class, () -> cipher.encrypt("secret"));
            assertEquals(InfrastructureCatalogErrorCode.PLATFORM_LINK_SECRET_NOT_CONFIGURED,
                    exception.getErrorCode());
            assertFalse(cipher.isConfigured());
        }

        @Test
        void propertiesToStringNeverLeaksSecretKey() {
            InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
            properties.getPlatformLink().setSecretKey("super-secret-key-material");
            assertFalse(properties.getPlatformLink().toString().contains("super-secret-key"));
        }

        @Test
        void decryptRejectsMalformedInput() {
            InfrastructurePlatformLinkCipher cipher = cipherWithKey("test-key-001");
            // 非法 Base64 与过短 blob 均落 catch-all → INTERNAL_ERROR，不得抛非受控异常
            assertThrows(InfrastructureCatalogException.class, () -> cipher.decrypt("!!!not-base64!!!"));
            assertThrows(InfrastructureCatalogException.class,
                    () -> cipher.decrypt(java.util.Base64.getEncoder().encodeToString(new byte[3])));
        }
    }

}
