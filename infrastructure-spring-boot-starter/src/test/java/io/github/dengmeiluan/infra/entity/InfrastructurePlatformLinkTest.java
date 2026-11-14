package io.github.dengmeiluan.infra.entity;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 契约：entity 的 toString 永不输出密文列（日志/异常堆栈防泄漏的结构防线）。
 */
class InfrastructurePlatformLinkTest {

    @Test
    void toStringNeverLeaksSecretCipher() {
        InfrastructurePlatformLink link = new InfrastructurePlatformLink();
        link.setId(7L);
        link.setPlatformGroup("hermes");
        link.setLinkName("Hermes 大盘-QA");
        link.setEnvironment("qa");
        link.setUrl("https://hermes-qa.example.com");
        link.setAccount("hermes_qa_ro");
        link.setSecretCipher("c2VjcmV0LWNpcGhlci1ibG9iLXRlc3Q=");
        link.setRemark("只读账号");
        link.setSortNo(1);

        String rendered = link.toString();

        assertFalse(rendered.contains("c2VjcmV0"), "toString 不得包含密文片段");
        assertTrue(rendered.contains("hermes"), "toString 仍应包含非敏感字段");
    }
}
