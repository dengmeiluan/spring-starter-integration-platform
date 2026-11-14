# 平台链接（Platform Links）实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在 infrastructure-spring-boot-starter 新增独立页面 `#/platform-links`，团队共享地手动维护公司内部平台（hermes/loki/sonar 等）的跳转地址与凭据，凭据走 AES-GCM 加密落库 + reveal TTL + 审计纪律。

**Architecture:** 后端新增 `io.github.dengmeiluan.infra.platform` 域（entity+mapper+Cipher+Service+Controller），存储走 starter 内置 Flyway 迁移 `infra-schema/V3__platform_link.sql`（宿主零手工 DDL），错误码并入 `InfrastructureCatalogErrorCode` 统一分层；前端 console 新增 PlatformLinksPage + platformLinksView 纯函数层，壳导航并列第三 tab，资源中心/连接中心零改动。

**Tech Stack:** Java 17 / Spring Boot 2.x 惯例 / MyBatis（接口+XML）/ Flyway（infrastructure_schema_history）/ React 19 + antd v6 + TS / node:test。

**Spec:** `docs/superpowers/specs/2026-08-11-platform-links-design.md`（已批准，commit 47e2884）

**基线:** 后端 2327 测试绿（`mvn -o test`，Windows PowerShell 全程用 `;` 分隔命令，不用 `&&`）；前端 480 测试绿（`cd console; npm test`）；`npm run build` 通过。

**纪律（每个 Task 通用，后文不再重复）：**
- 全程 TDD：先红→实现→绿→元验证（Step 5）→提交（Step 6）。
- 所有 Maven 命令必须先 `cd infrastructure-spring-boot-starter`（仓根无 pom，必失败）。
- 后端命令形如 `mvn -o test -Dtest=XxxTest`；计数被 DEBUG 日志吞没时读 `target/surefire-reports/*.txt` 头部。
- 提交用 conventional commit + 精确 pathspec（各 Step 6 给出）。
- 页面文案中文、可归因、含下一步；错误码统一 `Result` code/message。

---

## W1 后端基座

### Task 1: 迁移 V3 + entity + mapper + XML

**Files:**
- Create: `infrastructure-spring-boot-starter/src/main/resources/infra-schema/V3__platform_link.sql`
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/entity/InfrastructurePlatformLink.java`
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mapper/InfrastructurePlatformLinkMapper.java`
- Create: `infrastructure-spring-boot-starter/src/main/resources/mapper/infrastructure/InfrastructurePlatformLinkMapper.xml`
- Test: `infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/entity/InfrastructurePlatformLinkTest.java`

说明（执行期勘误，Task 1 质量评审闭环）：本计划此前声称「mapper/XML/SQL 无单测是先例」与仓库事实不符——既有 6 组 mapper 每组都有 *ContractTest（DDL 锚点/statement ID 清单/无 ${} 注入防线/XML 可解析注册断言，模板见 InfrastructureConnectionPermissionProofMapperContractTest）。本 Task 的 TDD 载体仍是 entity 防泄漏契约测试；mapper 契约测试并入 Task 3 一并补齐（计数随之上调，Task 5/11/12 的 2344 基线相应改为 2344+N，以 surefire 汇总为准）；spec §7 的「mapper H2 集成」条目在 Task 11 一并勘误。

- [ ] **Step 1: 写失败测试**

创建 `InfrastructurePlatformLinkTest.java`：

```java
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
```

- [ ] **Step 2: 运行确认失败**

Run: `cd infrastructure-spring-boot-starter; mvn -o test -Dtest=InfrastructurePlatformLinkTest`
Expected: 编译失败（`InfrastructurePlatformLink` 不存在）。

- [ ] **Step 3: 实现 entity + 迁移 + mapper + XML**

创建 `entity/InfrastructurePlatformLink.java`：

```java
package io.github.dengmeiluan.infra.entity;

import lombok.Data;
import lombok.ToString;

import java.time.LocalDateTime;

@Data
public class InfrastructurePlatformLink {

    private Long id;
    private String platformGroup;
    private String linkName;
    private String environment;
    private String url;
    private String account;
    @ToString.Exclude
    private String secretCipher;
    private String remark;
    private Integer sortNo;
    private String createdBy;
    private String updatedBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private Integer deleted;
}
```

创建 `infra-schema/V3__platform_link.sql`（风格对齐 V2：幂等、utf8mb4、DATETIME(3)、全列注释）：

```sql
-- ============================================================================
-- V3__platform_link.sql
-- 平台链接表：团队共享的公司内部平台跳转入口与凭据（手动维护数据域，
-- 与 Provider 扫描数据域无关）。密文列为 AES-GCM Base64，密钥来自宿主配置
-- infrastructure.platform-link.secret-key，永不落明文。
-- 幂等设计：CREATE TABLE IF NOT EXISTS，与 V2 同一惯例。
-- ============================================================================

CREATE TABLE IF NOT EXISTS infra_platform_link (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    platform_group VARCHAR(64) NOT NULL COMMENT '平台分组（hermes/loki/sonar 等，自由文本）',
    link_name VARCHAR(128) NOT NULL COMMENT '条目名（如 Hermes 大盘-QA）',
    environment VARCHAR(32) NOT NULL DEFAULT '' COMMENT '环境（qa/uat/prd；无环境语义留空）',
    url VARCHAR(512) NOT NULL COMMENT '跳转地址（仅 http/https）',
    account VARCHAR(128) NULL COMMENT '账号（可空：SSO 类平台无独立凭据）',
    secret_cipher VARCHAR(1024) NULL COMMENT '密码密文（AES-GCM Base64；永不直出）',
    remark VARCHAR(512) NULL COMMENT '备注',
    sort_no INT NOT NULL DEFAULT 0 COMMENT '组内排序号',
    created_by VARCHAR(64) NULL COMMENT '创建人（审计上下文用户名）',
    updated_by VARCHAR(64) NULL COMMENT '最近修改人',
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
        ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除标记（0=正常 1=已删）',
    PRIMARY KEY (id),
    KEY idx_infra_platform_link_group_env (platform_group, environment, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='Infrastructure manually maintained platform links';
```

创建 `mapper/InfrastructurePlatformLinkMapper.java`：

```java
package io.github.dengmeiluan.infra.mapper;

import io.github.dengmeiluan.infra.entity.InfrastructurePlatformLink;
import org.apache.ibatis.annotations.Param;

import java.util.List;

public interface InfrastructurePlatformLinkMapper {

    List<InfrastructurePlatformLink> selectAllActive();

    InfrastructurePlatformLink selectActiveById(@Param("id") Long id);

    int insert(@Param("link") InfrastructurePlatformLink link);

    int updateActive(@Param("link") InfrastructurePlatformLink link);

    int logicalDelete(@Param("id") Long id, @Param("updatedBy") String updatedBy);
}
```

创建 `mapper/infrastructure/InfrastructurePlatformLinkMapper.xml`：

```xml
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE mapper PUBLIC "-//mybatis.org//DTD Mapper 3.0//EN"
        "http://mybatis.org/dtd/mybatis-3-mapper.dtd">
<mapper namespace="io.github.dengmeiluan.infra.mapper.InfrastructurePlatformLinkMapper">

    <resultMap id="InfrastructurePlatformLinkMap"
               type="io.github.dengmeiluan.infra.entity.InfrastructurePlatformLink">
        <id column="id" property="id"/>
        <result column="platform_group" property="platformGroup"/>
        <result column="link_name" property="linkName"/>
        <result column="environment" property="environment"/>
        <result column="url" property="url"/>
        <result column="account" property="account"/>
        <result column="secret_cipher" property="secretCipher"/>
        <result column="remark" property="remark"/>
        <result column="sort_no" property="sortNo"/>
        <result column="created_by" property="createdBy"/>
        <result column="updated_by" property="updatedBy"/>
        <result column="created_at" property="createdAt"/>
        <result column="updated_at" property="updatedAt"/>
        <result column="deleted" property="deleted"/>
    </resultMap>

    <sql id="BaseColumns">
        id, platform_group, link_name, environment, url, account, secret_cipher,
        remark, sort_no, created_by, updated_by, created_at, updated_at, deleted
    </sql>

    <select id="selectAllActive" resultMap="InfrastructurePlatformLinkMap">
        select <include refid="BaseColumns"/>
        from infra_platform_link
        where deleted = 0
        order by platform_group asc, sort_no asc, id asc
    </select>

    <select id="selectActiveById" resultMap="InfrastructurePlatformLinkMap">
        select <include refid="BaseColumns"/>
        from infra_platform_link
        where deleted = 0 and id = #{id}
    </select>

    <insert id="insert" useGeneratedKeys="true" keyProperty="link.id">
        INSERT INTO infra_platform_link
            (platform_group, link_name, environment, url, account, secret_cipher,
             remark, sort_no, created_by, updated_by, created_at, updated_at, deleted)
        VALUES
            (#{link.platformGroup}, #{link.linkName}, #{link.environment},
             #{link.url}, #{link.account}, #{link.secretCipher},
             #{link.remark}, #{link.sortNo}, #{link.createdBy}, #{link.updatedBy},
             #{link.createdAt}, #{link.updatedAt}, 0)
    </insert>

    <update id="updateActive">
        UPDATE infra_platform_link
        SET platform_group = #{link.platformGroup},
            link_name = #{link.linkName},
            environment = #{link.environment},
            url = #{link.url},
            account = #{link.account},
            secret_cipher = #{link.secretCipher},
            remark = #{link.remark},
            sort_no = #{link.sortNo},
            updated_by = #{link.updatedBy},
            updated_at = #{link.updatedAt}
        WHERE id = #{link.id} AND deleted = 0
    </update>

    <update id="logicalDelete">
        UPDATE infra_platform_link
        SET deleted = 1, updated_by = #{updatedBy}, updated_at = NOW(3)
        WHERE id = #{id} AND deleted = 0
    </update>
</mapper>
```

注意：`updateActive` 全字段覆盖（含 `secret_cipher`）——「留空不改密码」的三态语义由 Service 层在调用前把旧密文回填进 entity 来保证（见 Task 3），mapper 保持哑语义。

- [ ] **Step 4: 运行确认通过**

Run: `cd infrastructure-spring-boot-starter; mvn -o test -Dtest=InfrastructurePlatformLinkTest`
Expected: PASS（1 测试）。随后 `mvn -o test -Dtest=InfrastructureMyBatisHostCoexistenceTest,InfrastructureSchemaConfig*` 确认 flyway/共存测试不受 V3 新增影响（若存在扫描迁移目录计数的断言测试而变红，按测试意图同步更新预期值）。

- [ ] **Step 5: 元验证**

注释掉 entity 的 `@ToString.Exclude`，重跑 Step 4 命令，确认测试变红（`toString 不得包含密文片段` 断言失败）；还原后再跑确认绿。

- [ ] **Step 6: 提交**

```bash
git add infrastructure-spring-boot-starter/src/main/resources/infra-schema/V3__platform_link.sql infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/entity/InfrastructurePlatformLink.java infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mapper/InfrastructurePlatformLinkMapper.java infrastructure-spring-boot-starter/src/main/resources/mapper/infrastructure/InfrastructurePlatformLinkMapper.xml infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/entity/InfrastructurePlatformLinkTest.java
git commit -m "feat(infra): platform link persistence — V3 migration, entity, mapper"
```

---

### Task 2: AES-GCM Cipher + properties 配置

**Files:**
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/platform/InfrastructurePlatformLinkCipher.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/config/InfrastructureModuleProperties.java`（字段区 L40-45 附近 + 文件尾内部类区）
- Test: `infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/platform/InfrastructurePlatformLinkCipherTest.java`

- [ ] **Step 1: 写失败测试**

创建 `InfrastructurePlatformLinkCipherTest.java`：

```java
package io.github.dengmeiluan.infra.platform;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class InfrastructurePlatformLinkCipherTest {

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
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd infrastructure-spring-boot-starter; mvn -o test -Dtest=InfrastructurePlatformLinkCipherTest`
Expected: 编译失败（`getPlatformLink` / `InfrastructurePlatformLinkCipher` 不存在；且 `PLATFORM_LINK_SECRET_NOT_CONFIGURED` 错误码不存在——Task 3 才批量加错误码，本 Task 先把这一个码加上，见 Step 3）。

- [ ] **Step 3: 实现**

① `InfrastructureModuleProperties.java` 两处修改——字段区（`private Snapshots snapshots = new Snapshots();` 行后）追加：

```java
    private PlatformLink platformLink = new PlatformLink();
```

文件尾内部类区追加（`@Data` 生成 toString，`secretKey` 必须 `@ToString.Exclude`）：

```java
    @Data
    public static class PlatformLink {
        /** AES-GCM 密钥材料（宿主 yml infrastructure.platform-link.secret-key 注入）。 */
        @ToString.Exclude
        private String secretKey;
        /** reveal 明文前端展示 TTL 秒数。 */
        private int revealSeconds = 30;
    }
```

② `InfrastructureCatalogErrorCode.java` 在 `INTERNAL_ERROR` 前插入（本 Task 只用这一个码；Task 3 再补其余）：

```java
    PLATFORM_LINK_SECRET_NOT_CONFIGURED("The platform link secret key is not configured"),
```

③ 创建 `platform/InfrastructurePlatformLinkCipher.java`：

```java
package io.github.dengmeiluan.infra.platform;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * 平台链接凭据加密组件：AES-256/GCM（随机 IV，密文=Base64(iv+cipher+tag)）。
 * 密钥材料仅来自宿主配置；未配置时涉密操作诚实报错（章程：不静默降级为明文）。
 */
@Component
public class InfrastructurePlatformLinkCipher {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final byte[] keyBytes;
    private final SecureRandom random = new SecureRandom();

    public InfrastructurePlatformLinkCipher(InfrastructureModuleProperties properties) {
        String secretKey = properties.getPlatformLink().getSecretKey();
        this.keyBytes = hasText(secretKey) ? sha256(secretKey) : null;
    }

    public boolean isConfigured() {
        return keyBytes != null;
    }

    public String encrypt(String plain) {
        byte[] key = requireKey();
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(TAG_BITS, iv));
            byte[] encrypted = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] blob = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, blob, 0, iv.length);
            System.arraycopy(encrypted, 0, blob, iv.length, encrypted.length);
            return Base64.getEncoder().encodeToString(blob);
        } catch (Exception exception) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.INTERNAL_ERROR);
        }
    }

    public String decrypt(String cipherText) {
        byte[] key = requireKey();
        try {
            byte[] blob = Base64.getDecoder().decode(cipherText);
            byte[] iv = Arrays.copyOfRange(blob, 0, IV_BYTES);
            byte[] encrypted = Arrays.copyOfRange(blob, IV_BYTES, blob.length);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (Exception exception) {
            // 密文损坏/密钥不匹配：诚实归因内部错误，不回显密文细节
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.INTERNAL_ERROR);
        }
    }

    private byte[] requireKey() {
        if (keyBytes == null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.PLATFORM_LINK_SECRET_NOT_CONFIGURED);
        }
        return keyBytes;
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }
}
```

- [ ] **Step 4: 运行确认通过**

Run: `cd infrastructure-spring-boot-starter; mvn -o test -Dtest=InfrastructurePlatformLinkCipherTest`
Expected: PASS（5 测试）。

- [ ] **Step 5: 元验证**

把 `encrypt` 里 `random.nextBytes(iv)` 改为固定 IV（`new byte[IV_BYTES]` 不填充），重跑：`encryptProducesDistinctCipherTextPerInvocation` 应变红；还原确认绿。

- [ ] **Step 6: 提交**

```bash
git add infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/platform/InfrastructurePlatformLinkCipher.java infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/config/InfrastructureModuleProperties.java infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/catalog/InfrastructureCatalogErrorCode.java infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/platform/InfrastructurePlatformLinkCipherTest.java
git commit -m "feat(infra): platform link AES-GCM cipher with honest unconfigured degradation"
```

---

### Task 3: 错误码补齐 + DTO + Service CRUD

**Files:**
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/vo/InfrastructurePlatformLinkVO.java`
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/dto/InfrastructurePlatformLinkSaveRequest.java`
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/platform/InfrastructurePlatformLinkService.java`
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/platform/InfrastructurePlatformLinkServiceImpl.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/catalog/InfrastructureCatalogErrorCode.java`（补 3 码）
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/web/InfrastructureExceptionHandler.java`（statusFor 补分支）
- Test: `infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/platform/InfrastructurePlatformLinkServiceImplTest.java`
- Test（评审闭环增补）: `infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/mapper/InfrastructurePlatformLinkMapperContractTest.java`——照既有 *MapperContractTest 模板：V3 表/列/索引锚点 + 5 statement ID + XML 无 `${}` + 可解析注册断言；测试数 +N 以实际为准。

- [ ] **Step 1: 写失败测试**

创建 `InfrastructurePlatformLinkServiceImplTest.java`（mock 形态对齐既有 Store 测试先例）：

```java
package io.github.dengmeiluan.infra.platform;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkSaveRequest;
import io.github.dengmeiluan.infra.entity.InfrastructurePlatformLink;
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

class InfrastructurePlatformLinkServiceImplTest {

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
                    mapper, cipher, properties, clock, securityContext);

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
        link.setDeleted(0);
        return link;
    }

    @Test
    void listNeverExposesSecretCipherButExposesHasSecret() {
        InfrastructurePlatformLink withSecret = entity(1L);
        withSecret.setSecretCipher("cipher-blob");
        InfrastructurePlatformLink withoutSecret = entity(2L);
        when(mapper.selectAllActive())
                .thenReturn(Arrays.asList(withSecret, withoutSecret));

        List<InfrastructurePlatformLinkVO> vos = service.list();

        assertEquals(2, vos.size());
        assertTrue(vos.get(0).isHasSecret());
        assertFalse(vos.get(1).isHasSecret());
        // VO 结构性防泄漏：不存在 secret 字段，序列化键集合无 secret
        String json = new com.fasterxml.jackson.databind.ObjectMapper()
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
        properties.getPlatformLink().setSecretKey("test-key-001");
        when(securityContext.currentUser())
                .thenReturn(new InfraUser(58L, "deng_test", Collections.emptySet()));
        when(mapper.insert(any())).thenReturn(1);

        service.create(request("https://hermes-qa.example.com"));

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
        service.create(withPassword);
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
        properties.getPlatformLink().setSecretKey("test-key-001");
        InfrastructurePlatformLink existing = entity(9L);
        String originalCipher = cipher.encrypt("old-secret");
        existing.setSecretCipher(originalCipher);
        when(mapper.selectActiveById(9L)).thenReturn(existing);
        when(mapper.updateActive(any())).thenReturn(1);

        // password 缺省（null）= 不改动原密文
        service.update(9L, request("https://hermes-qa.example.com"));
        ArgumentCaptor<InfrastructurePlatformLink> captor =
                ArgumentCaptor.forClass(InfrastructurePlatformLink.class);
        verify(mapper).updateActive(captor.capture());
        assertEquals(originalCipher, captor.getValue().getSecretCipher());

        // password 显式空串 = 清除凭据
        InfrastructurePlatformLinkSaveRequest clearing =
                request("https://hermes-qa.example.com");
        clearing.setPassword("");
        service.update(9L, clearing);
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
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd infrastructure-spring-boot-starter; mvn -o test -Dtest=InfrastructurePlatformLinkServiceImplTest`
Expected: 编译失败（Service/DTO/VO/错误码不存在）。

- [ ] **Step 3: 实现**

① `InfrastructureCatalogErrorCode.java` 在 `INTERNAL_ERROR` 前补齐三码：

```java
    PLATFORM_LINK_NOT_FOUND("The platform link was not found"),
    PLATFORM_LINK_NO_SECRET("The platform link has no secret"),
    PLATFORM_LINK_INVALID_URL("The platform link url is invalid"),
```

② `InfrastructureExceptionHandler.java` 的 `statusFor` 三处补分支：

- `case INVALID_REQUEST:` 组内加 `case PLATFORM_LINK_INVALID_URL:`（→ 400）
- `case RESOURCE_NOT_FOUND:` 组内加 `case PLATFORM_LINK_NOT_FOUND:` 与 `case PLATFORM_LINK_NO_SECRET:`（→ 404）
- `case SOURCE_DISABLED:` 所在 503 组内加 `case PLATFORM_LINK_SECRET_NOT_CONFIGURED:`（→ 503，配置未就绪语义）

③ 创建 `vo/InfrastructurePlatformLinkVO.java`（结构性防泄漏：根本没有 secret 字段）：

```java
package io.github.dengmeiluan.infra.vo;

import lombok.Value;

import java.time.Instant;

@Value
public class InfrastructurePlatformLinkVO {
    Long id;
    String platformGroup;
    String linkName;
    String environment;
    String url;
    String account;
    boolean hasSecret;
    String remark;
    Integer sortNo;
    String updatedBy;
    Instant updatedAt;
}
```

④ 创建 `dto/InfrastructurePlatformLinkSaveRequest.java`：

```java
package io.github.dengmeiluan.infra.dto;

import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;

@Data
public class InfrastructurePlatformLinkSaveRequest {

    @NotBlank
    @Size(max = 64)
    private String platformGroup;

    @NotBlank
    @Size(max = 128)
    private String linkName;

    @Size(max = 32)
    private String environment;

    @NotBlank
    @Size(max = 512)
    private String url;

    @Size(max = 128)
    private String account;

    /**
     * 入参明文密码，仅存在于请求体：create 时非空=设置凭据；update 时
     * null=不改动、空串=清除、非空=重设。永不落日志/toString。
     */
    @lombok.ToString.Exclude
    @Size(max = 256)
    private String password;

    @Size(max = 512)
    private String remark;

    private Integer sortNo;
}
```

注意：`@NotBlank` 的包名按项目既有 import 对齐（先看 `InfrastructureSecretRevealRequest` 用的是 `javax.validation` 还是 `jakarta.validation`，跟随之）。

⑤ 创建 `platform/InfrastructurePlatformLinkService.java`：

```java
package io.github.dengmeiluan.infra.platform;

import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkSaveRequest;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSecretVO;

import java.util.List;

public interface InfrastructurePlatformLinkService {

    List<InfrastructurePlatformLinkVO> list();

    InfrastructurePlatformLinkVO create(InfrastructurePlatformLinkSaveRequest request);

    InfrastructurePlatformLinkVO update(Long id, InfrastructurePlatformLinkSaveRequest request);

    void delete(Long id);

    /** reveal 与 copy 共用同一解密语义；审计差异由 Controller 层 action 区分。 */
    InfrastructureSecretVO reveal(Long id);
}
```

⑥ 创建 `platform/InfrastructurePlatformLinkServiceImpl.java`：

```java
package io.github.dengmeiluan.infra.platform;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkSaveRequest;
import io.github.dengmeiluan.infra.entity.InfrastructurePlatformLink;
import io.github.dengmeiluan.infra.mapper.InfrastructurePlatformLinkMapper;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSecretVO;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Service
public class InfrastructurePlatformLinkServiceImpl
        implements InfrastructurePlatformLinkService {

    private final InfrastructurePlatformLinkMapper mapper;
    private final InfrastructurePlatformLinkCipher cipher;
    private final InfrastructureModuleProperties properties;
    private final Clock clock;
    private final InfrastructureSecurityContext securityContext;

    public InfrastructurePlatformLinkServiceImpl(
            InfrastructurePlatformLinkMapper mapper,
            InfrastructurePlatformLinkCipher cipher,
            InfrastructureModuleProperties properties,
            Clock clock,
            InfrastructureSecurityContext securityContext) {
        this.mapper = mapper;
        this.cipher = cipher;
        this.properties = properties;
        this.clock = clock;
        this.securityContext = securityContext;
    }

    @Override
    public List<InfrastructurePlatformLinkVO> list() {
        List<InfrastructurePlatformLinkVO> result = new ArrayList<>();
        List<InfrastructurePlatformLink> rows = mapper.selectAllActive();
        if (rows != null) {
            for (InfrastructurePlatformLink row : rows) {
                result.add(toVO(row));
            }
        }
        return result;
    }

    @Override
    public InfrastructurePlatformLinkVO create(
            InfrastructurePlatformLinkSaveRequest request) {
        requireHttpUrl(request.getUrl());
        InfrastructurePlatformLink link = new InfrastructurePlatformLink();
        applyEditableFields(link, request);
        link.setSecretCipher(resolveCipherForSave(null, request.getPassword()));
        link.setCreatedBy(currentUsername());
        link.setUpdatedBy(link.getCreatedBy());
        link.setCreatedAt(LocalDateTime.now(clock));
        link.setUpdatedAt(link.getCreatedAt());
        mapper.insert(link);
        InfrastructurePlatformLink persisted = mapper.selectActiveById(link.getId());
        return toVO(persisted == null ? link : persisted);
    }

    @Override
    public InfrastructurePlatformLinkVO update(
            Long id, InfrastructurePlatformLinkSaveRequest request) {
        requireHttpUrl(request.getUrl());
        InfrastructurePlatformLink existing = requireExisting(id);
        InfrastructurePlatformLink link = new InfrastructurePlatformLink();
        link.setId(id);
        applyEditableFields(link, request);
        link.setSecretCipher(
                resolveCipherForSave(existing.getSecretCipher(), request.getPassword()));
        link.setUpdatedBy(currentUsername());
        link.setUpdatedAt(LocalDateTime.now(clock));
        mapper.updateActive(link);
        return toVO(requireExisting(id));
    }

    @Override
    public void delete(Long id) {
        if (mapper.logicalDelete(id, currentUsername()) == 0) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.PLATFORM_LINK_NOT_FOUND);
        }
    }

    @Override
    public InfrastructureSecretVO reveal(Long id) {
        InfrastructurePlatformLink existing = requireExisting(id);
        if (!hasText(existing.getSecretCipher())) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.PLATFORM_LINK_NO_SECRET);
        }
        String value = cipher.decrypt(existing.getSecretCipher());
        long ttl = Math.max(1, properties.getPlatformLink().getRevealSeconds());
        return new InfrastructureSecretVO(value,
                Instant.now(clock).plusSeconds(ttl));
    }

    private InfrastructurePlatformLink requireExisting(Long id) {
        InfrastructurePlatformLink existing = mapper.selectActiveById(id);
        if (existing == null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.PLATFORM_LINK_NOT_FOUND);
        }
        return existing;
    }

    private void applyEditableFields(InfrastructurePlatformLink link,
                                     InfrastructurePlatformLinkSaveRequest request) {
        link.setPlatformGroup(request.getPlatformGroup().trim());
        link.setLinkName(request.getLinkName().trim());
        link.setEnvironment(request.getEnvironment() == null
                ? "" : request.getEnvironment().trim());
        link.setUrl(request.getUrl().trim());
        link.setAccount(trimToNull(request.getAccount()));
        link.setRemark(trimToNull(request.getRemark()));
        link.setSortNo(request.getSortNo() == null ? 0 : request.getSortNo());
    }

    /** 密码三态：null=沿用原密文；空串=清除；非空=重新加密。 */
    private String resolveCipherForSave(String existingCipher, String password) {
        if (password == null) {
            return existingCipher;
        }
        if (password.isEmpty()) {
            return null;
        }
        return cipher.encrypt(password);
    }

    private static void requireHttpUrl(String url) {
        String value = url == null ? "" : url.trim().toLowerCase();
        if (!(value.startsWith("http://") || value.startsWith("https://"))) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.PLATFORM_LINK_INVALID_URL);
        }
    }

    private InfrastructurePlatformLinkVO toVO(InfrastructurePlatformLink row) {
        return new InfrastructurePlatformLinkVO(
                row.getId(), row.getPlatformGroup(), row.getLinkName(),
                row.getEnvironment(), row.getUrl(), row.getAccount(),
                hasText(row.getSecretCipher()), row.getRemark(), row.getSortNo(),
                row.getUpdatedBy(),
                row.getUpdatedAt() == null ? null
                        : row.getUpdatedAt().atZone(clock.getZone()).toInstant());
    }

    private String currentUsername() {
        if (securityContext == null) {
            return null;
        }
        InfraUser user = securityContext.currentUser();
        return user == null ? null : user.getUsername();
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }
}
```

`InfrastructureSecurityContext` 若是接口且既有 Service 均以 `@Nullable`/判空方式注入（连接 Service 先例 L292），跟随同一判空形态；若构造器注入报缺少 bean，看 `InfrastructureConnectionServiceImpl` 的对应参数声明照抄。

- [ ] **Step 4: 运行确认通过**

Run: `cd infrastructure-spring-boot-starter; mvn -o test -Dtest=InfrastructurePlatformLinkServiceImplTest`
Expected: PASS（7 测试）。

- [ ] **Step 5: 元验证**

把 `resolveCipherForSave` 的 `if (password.isEmpty()) { return null; }` 改为 `return existingCipher;`，重跑：`updateKeepsCipherWhenPasswordAbsentAndClearsWhenEmpty` 的清除断言应变红；还原确认绿。

- [ ] **Step 6: 提交**

```bash
git add infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/vo/InfrastructurePlatformLinkVO.java infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/dto/InfrastructurePlatformLinkSaveRequest.java infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/platform/InfrastructurePlatformLinkService.java infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/platform/InfrastructurePlatformLinkServiceImpl.java infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/catalog/InfrastructureCatalogErrorCode.java infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/web/InfrastructureExceptionHandler.java infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/platform/InfrastructurePlatformLinkServiceImplTest.java
git commit -m "feat(infra): platform link CRUD service with password tri-state semantics"
```

---

### Task 4: reveal/copy 审计语义测试补强

**Files:**
- Modify: `infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/platform/InfrastructurePlatformLinkServiceImplTest.java`

说明：reveal 的 Service 实现已在 Task 3 落好，本 Task 补齐 reveal 路径的全部行为测试（红→绿的载体是「尚无 reveal 测试」这一缺口；实现已存在时 Step 2 直接为绿属正常，此时元验证（Step 5）承担反向证明）。

- [ ] **Step 1: 写失败测试**

在 `InfrastructurePlatformLinkServiceImplTest` 追加：

```java
    @Test
    void revealReturnsPlaintextWithConfiguredTtl() {
        properties.getPlatformLink().setSecretKey("test-key-001");
        properties.getPlatformLink().setRevealSeconds(30);
        InfrastructurePlatformLink existing = entity(3L);
        existing.setSecretCipher(cipher.encrypt("Xk9#mQ2vL8pR"));
        when(mapper.selectActiveById(3L)).thenReturn(existing);

        io.github.dengmeiluan.infra.vo.InfrastructureSecretVO vo = service.reveal(3L);

        assertEquals("Xk9#mQ2vL8pR", vo.getValue());
        assertEquals(NOW.plusSeconds(30), vo.getExpiresAt());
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
        // 密钥未配置时 requireKey 先炸；配置了但解不开（另一把密钥写的密文）落 INTERNAL_ERROR
        assertTrue(exception.getErrorCode()
                        == InfrastructureCatalogErrorCode.PLATFORM_LINK_SECRET_NOT_CONFIGURED
                || exception.getErrorCode()
                        == InfrastructureCatalogErrorCode.INTERNAL_ERROR);
    }
```

- [ ] **Step 2: 运行确认**

Run: `cd infrastructure-spring-boot-starter; mvn -o test -Dtest=InfrastructurePlatformLinkServiceImplTest`
Expected: PASS（11 测试）。若红，按断言修正 Service（不允许改测试迁就实现）。

- [ ] **Step 3: 实现**

（实现已在 Task 3 落地；本步仅在 Step 2 见红时补缺。）

- [ ] **Step 4: 复跑确认通过**

Run: `cd infrastructure-spring-boot-starter; mvn -o test -Dtest=InfrastructurePlatformLinkServiceImplTest`
Expected: PASS（11 测试）。

- [ ] **Step 5: 元验证**

把 Service `reveal` 中 `plusSeconds(ttl)` 改为 `plusSeconds(ttl * 2)`，重跑：`revealReturnsPlaintextWithConfiguredTtl` 应变红；还原确认绿。

- [ ] **Step 6: 提交**

```bash
git add infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/platform/InfrastructurePlatformLinkServiceImplTest.java
git commit -m "test(infra): platform link reveal TTL and honest failure paths"
```

---

### Task 5: Controller + W1 全量回归

**Files:**
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/web/InfrastructurePlatformLinkController.java`

说明：Controller 无单测是先例（全仓无 *ControllerTest）；端点正确性由本 Task 全量回归（编译+组件扫描装配）与 Task 12 浏览器取证兜底。审计遵循既有惯例：`auditEnrichment.setResource("action=X;status=STARTED/SUCCESS")`，永不含秘密本体。

- [ ] **Step 1: 装配断言（红）**

无独立测试文件；以编译+全量测试为红绿闸：先跑 `cd infrastructure-spring-boot-starter; mvn -o test -Dtest=InfrastructurePlatformLinkServiceImplTest` 确认当前绿（基线），Controller 未建时下一步的全量装配不受影响——本 Task 的「红」是手工核对清单：端点未注册时 Task 12 的取证脚本必然 404。此形态与既往 Controller 任务一致。

- [ ] **Step 2: 实现 Controller**

创建 `InfrastructurePlatformLinkController.java`：

```java
package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkSaveRequest;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSecretVO;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import javax.validation.Valid;
import java.util.List;

import static io.github.dengmeiluan.infra.web.InfrastructureResponseUtils.noStore;

@RestController
@RequestMapping("/api/infrastructure/platform-links")
public class InfrastructurePlatformLinkController {

    private static final String VIEW = "infra:resource-locator:view";
    private static final String CONFIG = "infra:resource-locator:config";

    private final InfrastructurePlatformLinkService service;
    private final InfrastructureAuditEnrichment auditEnrichment;

    public InfrastructurePlatformLinkController(
            InfrastructurePlatformLinkService service,
            InfrastructureAuditEnrichment auditEnrichment) {
        this.service = service;
        this.auditEnrichment = auditEnrichment;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('infra:resource-locator:view')")
    public ResponseEntity<Result<List<InfrastructurePlatformLinkVO>>> list(
            HttpServletRequest request) {
        InfrastructureRequestFieldGuard.requireOnly(request);
        auditEnrichment.setResource("action=PLATFORM_LINK_LIST;status=STARTED");
        List<InfrastructurePlatformLinkVO> result = service.list();
        auditEnrichment.setResource("action=PLATFORM_LINK_LIST;status=SUCCESS");
        return noStore(Result.ok(result));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('infra:resource-locator:config')")
    public ResponseEntity<Result<InfrastructurePlatformLinkVO>> create(
            @Valid @RequestBody InfrastructurePlatformLinkSaveRequest request) {
        auditEnrichment.setResource("action=PLATFORM_LINK_CREATE;status=STARTED");
        InfrastructurePlatformLinkVO result = service.create(request);
        auditEnrichment.setResource("action=PLATFORM_LINK_CREATE;id=" + result.getId()
                + ";group=" + result.getPlatformGroup() + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('infra:resource-locator:config')")
    public ResponseEntity<Result<InfrastructurePlatformLinkVO>> update(
            @PathVariable Long id,
            @Valid @RequestBody InfrastructurePlatformLinkSaveRequest request) {
        auditEnrichment.setResource(
                "action=PLATFORM_LINK_UPDATE;id=" + id + ";status=STARTED");
        InfrastructurePlatformLinkVO result = service.update(id, request);
        auditEnrichment.setResource("action=PLATFORM_LINK_UPDATE;id=" + id
                + ";group=" + result.getPlatformGroup() + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('infra:resource-locator:config')")
    public ResponseEntity<Result<Void>> delete(@PathVariable Long id) {
        auditEnrichment.setResource(
                "action=PLATFORM_LINK_DELETE;id=" + id + ";status=STARTED");
        service.delete(id);
        auditEnrichment.setResource(
                "action=PLATFORM_LINK_DELETE;id=" + id + ";status=SUCCESS");
        return noStore(Result.ok(null));
    }

    @PostMapping("/{id}/secret/reveal")
    @PreAuthorize("hasAuthority('infra:resource-locator:config')")
    public ResponseEntity<Result<InfrastructureSecretVO>> reveal(@PathVariable Long id) {
        auditEnrichment.setResource(
                "action=PLATFORM_LINK_SECRET_REVEAL;id=" + id + ";status=STARTED");
        InfrastructureSecretVO result = service.reveal(id);
        auditEnrichment.setResource(
                "action=PLATFORM_LINK_SECRET_REVEAL;id=" + id + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }

    @PostMapping("/{id}/secret/copy")
    @PreAuthorize("hasAuthority('infra:resource-locator:config')")
    public ResponseEntity<Result<InfrastructureSecretVO>> copy(@PathVariable Long id) {
        auditEnrichment.setResource(
                "action=PLATFORM_LINK_SECRET_COPY;id=" + id + ";status=STARTED");
        InfrastructureSecretVO result = service.reveal(id);
        auditEnrichment.setResource(
                "action=PLATFORM_LINK_SECRET_COPY;id=" + id + ";status=SUCCESS");
        return noStore(Result.ok(result));
    }
}
```

注意（实现时逐条核对，均为既有文件事实）：
- `noStore` 的真实出处：看 `InfrastructureResourceLocatorController` 的 import（可能是 `InfrastructureResponseUtils` 或本类私有静态方法），照抄其 import/写法。
- `InfrastructureRequestFieldGuard.requireOnly(request)` 无参形态与 `InfrastructureResourceLocatorController.options()` 一致；POST/PUT 走 `@Valid @RequestBody` 不需要 FieldGuard（与连接 reveal 端点一致）。
- `Result.ok(null)` 若不接受 null，看既有删除/动作端点先例改用 `Result.ok((Void) null)` 或对应形态。
- `javax.servlet` vs `jakarta.servlet`：照 `InfrastructureResourceLocatorController` 的 import 包名。

- [ ] **Step 3: 全量回归**

Run: `cd infrastructure-spring-boot-starter; mvn -o clean test`
Expected: BUILD SUCCESS，总数 2327+17=**2344** 绿（Task 1 +1、Task 2 +5、Task 3 +7、Task 4 +4；最终以 surefire 汇总为准）。若红：读 `target/surefire-reports/` 定位，按测试意图修实现或更新受影响的旧断言（组件扫描新增 bean 不应影响任何既有测试）。

- [ ] **Step 4: 提交**

```bash
git add infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/web/InfrastructurePlatformLinkController.java
git commit -m "feat(infra): platform link controller with permission and audit discipline"
```

---

## W2 前端页面

### Task 6: api 封装 + 错误文案映射

**Files:**
- Modify: `infrastructure-spring-boot-starter/console/src/api/infrastructure.ts`（文件尾追加）
- Create: `infrastructure-spring-boot-starter/console/src/pages/platformLinksView.ts`（本 Task 只落错误文案映射；纯函数 Task 7 追加）
- Test: `infrastructure-spring-boot-starter/console/tests/platformLinksApiContract.test.ts`

- [ ] **Step 1: 写失败测试**

创建 `platformLinksApiContract.test.ts`：

```ts
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

const api = readFileSync(
  new URL('../src/api/infrastructure.ts', import.meta.url),
  'utf8',
);
const view = readFileSync(
  new URL('../src/pages/platformLinksView.ts', import.meta.url),
  'utf8',
);

test('platform link api wraps the six backend endpoints with suppressed global errors', () => {
  assert.match(api, /export function listPlatformLinks\(\)/);
  assert.match(api, /export function createPlatformLink\(/);
  assert.match(api, /export function updatePlatformLink\(/);
  assert.match(api, /export function deletePlatformLink\(/);
  assert.match(api, /export function revealPlatformLinkSecret\(/);
  assert.match(api, /export function copyPlatformLinkSecret\(/);
  assert.match(api, /\/infrastructure\/platform-links/);
  assert.match(api, /secret\/reveal/);
  assert.match(api, /secret\/copy/);
  // 六个函数全部 suppressGlobalError：页面自渲染归因错误态，不打全局提示
  const section = api.slice(api.indexOf('InfrastructurePlatformLinkVO'));
  const suppressed = section.match(/suppressGlobalError:\s*true/g) || [];
  assert.ok(suppressed.length >= 6, `期望 >=6 处 suppressGlobalError，实际 ${suppressed.length}`);
});

test('list VO structurally has no secret field (防泄漏契约)', () => {
  const start = api.indexOf('export interface InfrastructurePlatformLinkVO');
  const end = api.indexOf('export interface InfrastructurePlatformLinkSavePayload');
  assert.ok(start >= 0 && end > start, '两个 interface 都应存在且 VO 在前');
  const contract = api.slice(start, end).toLowerCase();
  assert.equal(contract.includes('secretcipher'), false, 'VO 不得含 secretCipher 字段');
  assert.equal(contract.includes('password'), false, 'VO 不得含 password 字段');
  assert.match(api, /interface InfrastructurePlatformLinkVO[\s\S]*hasSecret: boolean/);
});

test('error text mapping covers every user-reachable platform link code', () => {
  assert.match(view, /PLATFORM_LINK_NOT_FOUND/);
  assert.match(view, /PLATFORM_LINK_NO_SECRET/);
  assert.match(view, /PLATFORM_LINK_SECRET_NOT_CONFIGURED/);
  assert.match(view, /PLATFORM_LINK_INVALID_URL/);
  assert.match(view, /INVALID_REQUEST/);
  assert.match(view, /infrastructure\.platform-link\.secret-key/);
  assert.match(view, /export function platformLinkErrorText/);
});
```

- [ ] **Step 2: 运行确认失败**

Run: `cd infrastructure-spring-boot-starter/console; npm test`
Expected: 该文件 3 条全红（`platformLinksView.ts` 不存在，readFileSync 抛 ENOENT）。

- [ ] **Step 3: 实现**

① `infrastructure.ts` 文件尾追加（`request`/`InfrastructureSecretVO` 同文件已有，无需新 import）：

```ts
// ---------- 平台链接（Platform Links） ----------
// 与后端 InfrastructurePlatformLinkVO 对齐：结构性防泄漏——没有 secret 字段，
// 凭据只有 hasSecret 布尔位；明文只可能来自 reveal/copy 端点的 InfrastructureSecretVO。
export interface InfrastructurePlatformLinkVO {
  id: number;
  platformGroup: string;
  linkName: string;
  environment: string;
  url: string;
  account: string | null;
  hasSecret: boolean;
  remark: string | null;
  sortNo: number;
  updatedBy: string | null;
  updatedAt: string | null;
}

// 与后端 InfrastructurePlatformLinkSaveRequest 对齐，password 三态：
// undefined/null=不改动（create=不设凭据）、''=清除、非空=重设。
export interface InfrastructurePlatformLinkSavePayload {
  platformGroup: string;
  linkName: string;
  environment: string;
  url: string;
  account: string | null;
  password?: string | null;
  remark: string | null;
  sortNo: number;
}

export function listPlatformLinks() {
  return request.get<unknown, InfrastructurePlatformLinkVO[]>(
    '/infrastructure/platform-links',
    { suppressGlobalError: true },
  );
}

export function createPlatformLink(payload: InfrastructurePlatformLinkSavePayload) {
  return request.post<unknown, InfrastructurePlatformLinkVO>(
    '/infrastructure/platform-links', payload,
    { suppressGlobalError: true },
  );
}

export function updatePlatformLink(
  id: number,
  payload: InfrastructurePlatformLinkSavePayload,
) {
  return request.put<unknown, InfrastructurePlatformLinkVO>(
    `/infrastructure/platform-links/${encodeURIComponent(id)}`, payload,
    { suppressGlobalError: true },
  );
}

export function deletePlatformLink(id: number) {
  return request.delete<unknown, null>(
    `/infrastructure/platform-links/${encodeURIComponent(id)}`,
    { suppressGlobalError: true },
  );
}

export function revealPlatformLinkSecret(id: number) {
  return request.post<unknown, InfrastructureSecretVO>(
    `/infrastructure/platform-links/${encodeURIComponent(id)}/secret/reveal`, {},
    { suppressGlobalError: true },
  );
}

export function copyPlatformLinkSecret(id: number) {
  return request.post<unknown, InfrastructureSecretVO>(
    `/infrastructure/platform-links/${encodeURIComponent(id)}/secret/copy`, {},
    { suppressGlobalError: true },
  );
}
```

② 创建 `pages/platformLinksView.ts`（本 Task 只落文案映射）：

```ts
// 平台链接用户可达错误码文案：与后端 InfrastructureCatalogErrorCode 的
// PLATFORM_LINK_* 一一对应；后端新增用户可达码时必须同步本表
// （纪律对齐 connectionCapabilities.ts 的 WS_ACTION_ERROR_TEXTS）。
export const PLATFORM_LINK_ERROR_TEXTS: Record<string, string> = {
  PLATFORM_LINK_NOT_FOUND: '该平台链接不存在或已被删除，请刷新列表',
  PLATFORM_LINK_NO_SECRET: '该条目未登记密码',
  PLATFORM_LINK_SECRET_NOT_CONFIGURED:
    '未配置平台链接加密密钥，请联系管理员在宿主配置 infrastructure.platform-link.secret-key',
  PLATFORM_LINK_INVALID_URL: '链接地址仅支持 http/https，请检查后重试',
  INVALID_REQUEST: '提交内容未通过校验，请检查必填项与长度后重试',
};

// code 来自 ApiError.domainCode，fallback 来自 ApiError.message（后端安全归因文案）。
export function platformLinkErrorText(code: string, fallback?: string): string {
  const raw = (code || '').trim();
  if (raw && Object.prototype.hasOwnProperty.call(PLATFORM_LINK_ERROR_TEXTS, raw)) {
    return PLATFORM_LINK_ERROR_TEXTS[raw];
  }
  if (fallback && /[一-龥]/.test(fallback) && fallback.length <= 60) {
    return fallback;
  }
  if (/^[A-Z0-9_]{3,64}$/.test(raw)) {
    return `操作未能完成（未知状态：${raw}）`;
  }
  return '操作未能完成，请检查网络后重试';
}
```

- [ ] **Step 4: 运行确认通过**

Run: `cd infrastructure-spring-boot-starter/console; npm test`
Expected: 全绿，总数 480+3=**483**。

- [ ] **Step 5: 元验证**

把 `copyPlatformLinkSecret` 的 URL 尾段改成 `/secret/reveal`，重跑：第一条用例的 `secret\/copy` 断言应变红；还原确认绿。

- [ ] **Step 6: 提交**

```bash
git add infrastructure-spring-boot-starter/console/src/api/infrastructure.ts infrastructure-spring-boot-starter/console/src/pages/platformLinksView.ts infrastructure-spring-boot-starter/console/tests/platformLinksApiContract.test.ts
git commit -m "feat(infra-console): platform link api wrappers and error text mapping"
```

---

### Task 7: 分组/过滤/环境色调/提交载荷纯函数

**Files:**
- Modify: `infrastructure-spring-boot-starter/console/src/pages/platformLinksView.ts`（头部加 import，尾部追加纯函数）
- Test: `infrastructure-spring-boot-starter/console/tests/platformLinksView.test.ts`

- [ ] **Step 1: 写失败测试**

创建 `platformLinksView.test.ts`：

```ts
import assert from 'node:assert/strict';
import test from 'node:test';
import type { InfrastructurePlatformLinkVO } from '../src/api/infrastructure.ts';
import {
  buildPlatformLinkSavePayload,
  filterPlatformLinks,
  groupPlatformLinks,
  platformLinkEnvironmentTone,
} from '../src/pages/platformLinksView.ts';

function link(overrides: Partial<InfrastructurePlatformLinkVO> = {}): InfrastructurePlatformLinkVO {
  return {
    id: 1,
    platformGroup: 'hermes',
    linkName: 'Hermes 大盘-QA',
    environment: 'qa',
    url: 'https://hermes-qa.example.com',
    account: 'hermes_qa_ro',
    hasSecret: true,
    remark: null,
    sortNo: 0,
    updatedBy: 'deng_test',
    updatedAt: '2026-08-11T02:00:00Z',
    ...overrides,
  };
}

test('groupPlatformLinks sorts groups lexicographically and items by sortNo then id', () => {
  const groups = groupPlatformLinks([
    link({ id: 3, platformGroup: 'sonar', linkName: 'SonarQube' }),
    link({ id: 2, platformGroup: 'hermes', linkName: 'B', sortNo: 1 }),
    link({ id: 1, platformGroup: 'hermes', linkName: 'A', sortNo: 0 }),
    link({ id: 4, platformGroup: 'hermes', linkName: 'C', sortNo: 0 }),
  ]);
  assert.deepEqual(groups.map((group) => group.group), ['hermes', 'sonar']);
  assert.deepEqual(groups[0].items.map((item) => item.id), [1, 4, 2]);
});

test('filterPlatformLinks matches group/name/environment/url case-insensitively', () => {
  const items = [
    link({ id: 1, platformGroup: 'hermes', linkName: 'Hermes 大盘-QA', environment: 'qa' }),
    link({
      id: 2, platformGroup: 'loki', linkName: 'Loki 日志', environment: '',
      url: 'https://loki.example.com',
    }),
  ];
  assert.deepEqual(filterPlatformLinks(items, '  HERMES ').map((item) => item.id), [1]);
  assert.deepEqual(filterPlatformLinks(items, '日志').map((item) => item.id), [2]);
  assert.deepEqual(filterPlatformLinks(items, 'qa').map((item) => item.id), [1]);
  assert.deepEqual(filterPlatformLinks(items, 'loki.example').map((item) => item.id), [2]);
  assert.equal(filterPlatformLinks(items, '').length, 2);
  assert.equal(filterPlatformLinks(items, '不存在的平台').length, 0);
});

test('platformLinkEnvironmentTone aligns with the production environment convention', () => {
  assert.equal(platformLinkEnvironmentTone('prd'), 'production');
  assert.equal(platformLinkEnvironmentTone('PROD'), 'production');
  assert.equal(platformLinkEnvironmentTone('qa'), 'test');
  assert.equal(platformLinkEnvironmentTone('uat'), 'test');
  assert.equal(platformLinkEnvironmentTone(''), 'neutral');
  assert.equal(platformLinkEnvironmentTone('staging'), 'neutral');
});

test('buildPlatformLinkSavePayload encodes the password tri-state honestly', () => {
  const base = {
    platformGroup: ' hermes ',
    linkName: ' Hermes 大盘-QA ',
    environment: ' qa ',
    url: ' https://hermes-qa.example.com ',
    account: '  ',
    remark: '',
    sortNo: undefined,
  };
  // 留空（缺省）= 不改动/不设置：password 为 null；account/remark 空白归一为 null
  assert.deepEqual(buildPlatformLinkSavePayload(base), {
    platformGroup: 'hermes',
    linkName: 'Hermes 大盘-QA',
    environment: 'qa',
    url: 'https://hermes-qa.example.com',
    account: null,
    remark: null,
    sortNo: 0,
    password: null,
  });
  // clearSecret=true = 显式清除：password 为空串（即使同时填了新密码，清除优先）
  assert.equal(
    buildPlatformLinkSavePayload({ ...base, clearSecret: true, password: 'ignored' }).password,
    '',
  );
  // 非空 = 重设：原样透传（密码不去首尾空白，trim 只用于判空）
  assert.equal(
    buildPlatformLinkSavePayload({ ...base, password: 'Xk9# mQ' }).password,
    'Xk9# mQ',
  );
});
```

- [ ] **Step 2: 运行确认失败**

Run: `cd infrastructure-spring-boot-starter/console; npm test`
Expected: 该文件 4 条全红（`groupPlatformLinks` 等尚未导出）。

- [ ] **Step 3: 实现**

`platformLinksView.ts` 文件**头部**加 import：

```ts
import type {
  InfrastructurePlatformLinkSavePayload,
  InfrastructurePlatformLinkVO,
} from '../api/infrastructure';
```

尾部追加纯函数：

```ts
export interface PlatformLinkGroup {
  group: string;
  items: InfrastructurePlatformLinkVO[];
}

// 后端虽已按 platform_group+sort_no+id 排序输出，前端防御性重排：
// 分组字典序、组内 sortNo 升序、同号按 id 升序（先建先排）。
export function groupPlatformLinks(
  links: InfrastructurePlatformLinkVO[],
): PlatformLinkGroup[] {
  const byGroup = new Map<string, InfrastructurePlatformLinkVO[]>();
  for (const item of links) {
    const key = item.platformGroup || '';
    const bucket = byGroup.get(key);
    if (bucket) {
      bucket.push(item);
    } else {
      byGroup.set(key, [item]);
    }
  }
  return [...byGroup.entries()]
    .sort((a, b) => a[0].localeCompare(b[0]))
    .map(([group, items]) => ({
      group,
      items: [...items].sort((a, b) => (a.sortNo - b.sortNo) || (a.id - b.id)),
    }));
}

export function filterPlatformLinks(
  links: InfrastructurePlatformLinkVO[],
  keyword: string,
): InfrastructurePlatformLinkVO[] {
  const needle = (keyword || '').trim().toLowerCase();
  if (!needle) {
    return links;
  }
  return links.filter((item) => [
    item.platformGroup, item.linkName, item.environment, item.url,
  ].some((field) => (field || '').toLowerCase().includes(needle)));
}

export type PlatformLinkEnvironmentTone = 'production' | 'test' | 'neutral';

// 生产环境口径对齐 connectionsView.ts 的 PRODUCTION_ENVIRONMENTS
export function platformLinkEnvironmentTone(environment: string): PlatformLinkEnvironmentTone {
  const normalized = (environment || '').trim().toLowerCase();
  if (['prd', 'prod', 'production'].includes(normalized)) {
    return 'production';
  }
  if (['dev', 'test', 'qa', 'uat'].includes(normalized)) {
    return 'test';
  }
  return 'neutral';
}

export interface PlatformLinkFormValues {
  platformGroup: string;
  linkName: string;
  environment?: string;
  url: string;
  account?: string;
  password?: string;
  clearSecret?: boolean;
  remark?: string;
  sortNo?: number;
}

function blankToNull(value: string | undefined): string | null {
  const trimmed = (value || '').trim();
  return trimmed === '' ? null : trimmed;
}

// 密码三态（与后端 SaveRequest 语义一一对应）：
// clearSecret=true → ''（清除）；留空 → null（create=不设凭据 / edit=不改动）；
// 非空 → 原样透传（密码允许含空格，trim 只用于判空）。
export function buildPlatformLinkSavePayload(
  values: PlatformLinkFormValues,
): InfrastructurePlatformLinkSavePayload {
  const rawPassword = values.password ?? '';
  return {
    platformGroup: values.platformGroup.trim(),
    linkName: values.linkName.trim(),
    environment: (values.environment ?? '').trim(),
    url: values.url.trim(),
    account: blankToNull(values.account),
    remark: blankToNull(values.remark),
    sortNo: values.sortNo ?? 0,
    password: values.clearSecret ? '' : (rawPassword.trim() === '' ? null : rawPassword),
  };
}
```

- [ ] **Step 4: 运行确认通过**

Run: `cd infrastructure-spring-boot-starter/console; npm test`
Expected: 全绿，总数 483+4=**487**。

- [ ] **Step 5: 元验证**

把组内排序的 `(a.id - b.id)` 改成 `(b.id - a.id)`，重跑：第一条用例的 `[1, 4, 2]` 断言应变红；还原确认绿。

- [ ] **Step 6: 提交**

```bash
git add infrastructure-spring-boot-starter/console/src/pages/platformLinksView.ts infrastructure-spring-boot-starter/console/tests/platformLinksView.test.ts
git commit -m "feat(infra-console): platform link grouping, filter and payload pure functions"
```

---

### Task 8: 平台链接页面 + 壳导航第三 tab + 契约锁

**Files:**
- Create: `infrastructure-spring-boot-starter/console/src/pages/PlatformLinksPage.tsx`
- Create: `infrastructure-spring-boot-starter/console/src/pages/PlatformLinkEditModal.tsx`（**最小占位**：props 接口定型，组件返回 null，Task 9 填完整实现——保证本 Task 可编译、可提交）
- Modify: `infrastructure-spring-boot-starter/console/src/ConsoleApp.tsx`（整文件替换：ROUTES 注册 + header 三 tab 导航）
- Modify: `infrastructure-spring-boot-starter/console/src/pages/infrastructure.css`（追加导航与页面样式）
- Test: `infrastructure-spring-boot-starter/console/tests/platformLinksPageContract.test.ts`

- [ ] **Step 1: 写失败测试**

创建 `platformLinksPageContract.test.ts`：

```ts
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

const page = readFileSync(
  new URL('../src/pages/PlatformLinksPage.tsx', import.meta.url),
  'utf8',
);
const shell = readFileSync(
  new URL('../src/ConsoleApp.tsx', import.meta.url),
  'utf8',
);

test('permission gates reuse the resource-locator view/config permission points', () => {
  assert.match(page, /'infra:resource-locator:view'/);
  assert.match(page, /'infra:resource-locator:config'/);
  assert.match(page, /hasPermission\(VIEW_PERMISSION\)/);
  assert.match(page, /PermissionButton/);
  // 无 view 权限的诚实 403 态（starter console hasPermission 恒 true，服务端裁决兜底）
  assert.match(page, /无平台链接查看权限/);
});

test('copy goes through the dedicated copy endpoint so audit records reveal and copy separately', () => {
  // 复制纪律：拿 copy 端点的响应写剪贴板，绝不复用 reveal 结果
  // （对齐连接域 /secret/copy 先例，显示与复制各写一条审计）
  const copyHandler = page.slice(page.indexOf('handleCopySecret'));
  assert.match(copyHandler, /copyPlatformLinkSecret\(link\.id\)/);
  assert.match(copyHandler, /writeClipboardText\(secret\.value\)/);
});

test('reveal follows the TTL discipline: mask, countdown, auto-hide and manual hide', () => {
  assert.match(page, /MASKED_SECRET/);
  assert.match(page, /remainingSeconds\(/);
  assert.match(page, /isSecretExpired\(/);
  assert.match(page, /立即隐藏/);
  assert.match(page, /秒后自动隐藏/);
});

test('three states are self-explanatory: skeleton, empty with next step, error with retry', () => {
  assert.match(page, /Skeleton/);
  assert.match(page, /还没有平台链接/);
  assert.match(page, /新增第一条/);
  assert.match(page, /平台链接加载失败/);
  assert.match(page, /重试/);
});

test('external links open in a new window with noopener,noreferrer', () => {
  assert.match(page, /window\.open\(link\.url, '_blank', 'noopener,noreferrer'\)/);
});

test('shell registers the platform links route as the third nav tab', () => {
  assert.match(shell, /PlatformLinksPage/);
  assert.match(shell, /'#\/platform-links'/);
  assert.match(shell, /平台链接/);
  assert.match(shell, /连接中心/);
  assert.match(shell, /资源中心/);
});
```

- [ ] **Step 2: 运行确认失败**

Run: `cd infrastructure-spring-boot-starter/console; npm test`
Expected: 该文件 6 条全红（`PlatformLinksPage.tsx` 不存在，readFileSync 抛 ENOENT）。

- [ ] **Step 3: 实现**

① 创建 `pages/PlatformLinksPage.tsx`：

```tsx
import React, { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Button,
  Card,
  Empty,
  Input,
  Popconfirm,
  Result,
  Skeleton,
  Space,
  Tag,
  Tooltip,
  Typography,
  message,
} from 'antd';
import {
  CopyOutlined,
  EyeInvisibleOutlined,
  EyeOutlined,
  LinkOutlined,
  PlusOutlined,
  ReloadOutlined,
} from '@ant-design/icons';
import {
  copyPlatformLinkSecret,
  deletePlatformLink,
  listPlatformLinks,
  revealPlatformLinkSecret,
} from '../api/infrastructure';
import type { InfrastructurePlatformLinkVO } from '../api/infrastructure';
import { ApiError } from '../api/request';
import PermissionButton from '../components/PermissionButton';
import { useAuthStore } from '../store/auth';
import { writeClipboardText } from '../utils/clipboard';
import PlatformLinkEditModal from './PlatformLinkEditModal';
import {
  filterPlatformLinks,
  groupPlatformLinks,
  platformLinkEnvironmentTone,
  platformLinkErrorText,
} from './platformLinksView';
import type { PlatformLinkEnvironmentTone } from './platformLinksView';
import { MASKED_SECRET, isSecretExpired, remainingSeconds } from './secretVisibility';

const VIEW_PERMISSION = 'infra:resource-locator:view';
const CONFIG_PERMISSION = 'infra:resource-locator:config';

const ENV_TAG_COLOR: Record<PlatformLinkEnvironmentTone, string> = {
  production: 'volcano',
  test: 'geekblue',
  neutral: 'default',
};

const NO_CREDENTIAL_TEXT = '无独立凭据（如 SSO 域账号登录）';

interface RevealedSecret {
  value: string;
  expiresAt: string;
}

export default function PlatformLinksPage() {
  const canView = useAuthStore((state) => state.hasPermission(VIEW_PERMISSION));
  const canConfig = useAuthStore((state) => state.hasPermission(CONFIG_PERMISSION));
  const [messageApi, contextHolder] = message.useMessage();
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState('');
  const [links, setLinks] = useState<InfrastructurePlatformLinkVO[]>([]);
  const [keyword, setKeyword] = useState('');
  const [revealed, setRevealed] = useState<Record<number, RevealedSecret>>({});
  const [revealPendingId, setRevealPendingId] = useState<number | null>(null);
  const [now, setNow] = useState(Date.now());
  const [modalOpen, setModalOpen] = useState(false);
  const [editing, setEditing] = useState<InfrastructurePlatformLinkVO | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setLoadError('');
    try {
      const data = await listPlatformLinks();
      setLinks(Array.isArray(data) ? data : []);
    } catch (error) {
      const apiError = error instanceof ApiError ? error : null;
      setLoadError(platformLinkErrorText(apiError?.domainCode ?? '', apiError?.message));
      setLinks([]);
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    load();
  }, [load]);

  // TTL 纪律：有揭示项时每秒推进倒计时，到期自动隐藏（复用连接域 secretVisibility 语义）
  useEffect(() => {
    if (Object.keys(revealed).length === 0) {
      return undefined;
    }
    const timer = window.setInterval(() => {
      const current = Date.now();
      setNow(current);
      setRevealed((prev) => {
        const next = { ...prev };
        let changed = false;
        Object.entries(prev).forEach(([id, secret]) => {
          if (isSecretExpired(secret.expiresAt, current)) {
            delete next[Number(id)];
            changed = true;
          }
        });
        return changed ? next : prev;
      });
    }, 1000);
    return () => window.clearInterval(timer);
  }, [revealed]);

  const groups = useMemo(
    () => groupPlatformLinks(filterPlatformLinks(links, keyword)),
    [links, keyword],
  );
  const existingGroups = useMemo(
    () => [...new Set(links.map((item) => item.platformGroup))],
    [links],
  );

  const errorTextOf = (error: unknown) => {
    const apiError = error instanceof ApiError ? error : null;
    return platformLinkErrorText(apiError?.domainCode ?? '', apiError?.message);
  };

  const handleReveal = async (link: InfrastructurePlatformLinkVO) => {
    setRevealPendingId(link.id);
    try {
      const secret = await revealPlatformLinkSecret(link.id);
      setRevealed((prev) => ({
        ...prev,
        [link.id]: { value: secret.value, expiresAt: secret.expiresAt },
      }));
    } catch (error) {
      messageApi.error(errorTextOf(error));
    } finally {
      setRevealPendingId(null);
    }
  };

  const hideSecret = (id: number) => {
    setRevealed((prev) => {
      const next = { ...prev };
      delete next[id];
      return next;
    });
  };

  const handleCopySecret = async (link: InfrastructurePlatformLinkVO) => {
    try {
      // 复制一律走 copy 端点（不复用 reveal 结果）：显示与复制各写一条审计
      const secret = await copyPlatformLinkSecret(link.id);
      await writeClipboardText(secret.value);
      messageApi.success('密码已复制到剪贴板');
    } catch (error) {
      messageApi.error(errorTextOf(error));
    }
  };

  const copyText = async (value: string, label: string) => {
    try {
      await writeClipboardText(value);
      messageApi.success(`${label}已复制`);
    } catch {
      messageApi.error(`${label}复制失败，请手动选择复制`);
    }
  };

  const handleDelete = async (link: InfrastructurePlatformLinkVO) => {
    try {
      await deletePlatformLink(link.id);
      messageApi.success(`已删除「${link.linkName}」`);
      hideSecret(link.id);
      await load();
    } catch (error) {
      messageApi.error(errorTextOf(error));
    }
  };

  const openCreate = () => {
    setEditing(null);
    setModalOpen(true);
  };
  const openEdit = (link: InfrastructurePlatformLinkVO) => {
    setEditing(link);
    setModalOpen(true);
  };

  const renderCredential = (link: InfrastructurePlatformLinkVO) => {
    if (!link.account && !link.hasSecret) {
      return <div className="platform-link-field">{NO_CREDENTIAL_TEXT}</div>;
    }
    const secret = revealed[link.id];
    return (
      <>
        {link.account && (
          <div className="platform-link-field">
            账号：{link.account}
            <Button
              size="small" type="text" icon={<CopyOutlined />}
              onClick={() => copyText(link.account || '', '账号')}
            />
          </div>
        )}
        {link.hasSecret && (
          <div className="platform-link-field">
            密码：
            {secret ? (
              <Space size={8}>
                <Typography.Text code>{secret.value}</Typography.Text>
                <Tooltip title="到期自动隐藏">
                  <span>{remainingSeconds(secret.expiresAt, now)} 秒后自动隐藏</span>
                </Tooltip>
                <Button size="small" icon={<EyeInvisibleOutlined />} onClick={() => hideSecret(link.id)}>
                  立即隐藏
                </Button>
                <Button size="small" icon={<CopyOutlined />} onClick={() => handleCopySecret(link)}>
                  复制
                </Button>
              </Space>
            ) : (
              <Space size={8}>
                <span>{MASKED_SECRET}</span>
                <Button
                  size="small" icon={<EyeOutlined />}
                  loading={revealPendingId === link.id}
                  onClick={() => handleReveal(link)}
                >
                  显示
                </Button>
                <Button size="small" icon={<CopyOutlined />} onClick={() => handleCopySecret(link)}>
                  复制
                </Button>
              </Space>
            )}
          </div>
        )}
      </>
    );
  };

  const renderCard = (link: InfrastructurePlatformLinkVO) => (
    <Card key={link.id} className="platform-link-card" size="small">
      <Space size={8} wrap>
        <Typography.Text strong>{link.linkName}</Typography.Text>
        {link.environment && (
          <Tag color={ENV_TAG_COLOR[platformLinkEnvironmentTone(link.environment)]}>
            {link.environment}
          </Tag>
        )}
      </Space>
      <div className="platform-link-field">
        <LinkOutlined />
        <Typography.Text className="platform-link-url">{link.url}</Typography.Text>
        <Button
          size="small" type="link"
          onClick={() => window.open(link.url, '_blank', 'noopener,noreferrer')}
        >
          打开
        </Button>
        <Button
          size="small" type="text" icon={<CopyOutlined />}
          onClick={() => copyText(link.url, '链接')}
        />
      </div>
      {renderCredential(link)}
      {link.remark && <div className="platform-link-field">备注：{link.remark}</div>}
      <div className="platform-link-footer">
        <Typography.Text type="secondary">
          {link.updatedBy ? `最近由 ${link.updatedBy} 更新` : '尚未记录更新人'}
        </Typography.Text>
        <Space size={4}>
          <PermissionButton permission={CONFIG_PERMISSION} size="small" onClick={() => openEdit(link)}>
            编辑
          </PermissionButton>
          <Popconfirm
            title="删除平台链接"
            description={`删除后「${link.linkName}」将从列表移除（逻辑删除，后台留痕可追）`}
            okText="删除"
            cancelText="取消"
            onConfirm={() => handleDelete(link)}
          >
            <PermissionButton permission={CONFIG_PERMISSION} size="small" danger>
              删除
            </PermissionButton>
          </Popconfirm>
        </Space>
      </div>
    </Card>
  );

  if (!canView) {
    return (
      <div className="platform-links-page">
        {contextHolder}
        <Result
          status="403"
          title="无平台链接查看权限"
          subTitle="当前账号缺少 infra:resource-locator:view 权限，请联系管理员授权后刷新"
        />
      </div>
    );
  }

  return (
    <div className="platform-links-page">
      {contextHolder}
      <div className="platform-links-header">
        <div>
          <Typography.Title level={4}>平台链接</Typography.Title>
          <Typography.Paragraph type="secondary">
            集中维护公司内部平台（hermes / loki / 代码扫描等）的跳转地址与凭据；凭据加密存储，显示与复制均留审计
          </Typography.Paragraph>
        </div>
        <Space wrap>
          <Input
            allowClear
            placeholder="搜索平台 / 名称 / 环境 / 地址"
            value={keyword}
            onChange={(event) => setKeyword(event.target.value)}
            style={{ width: 260 }}
          />
          <PermissionButton
            permission={CONFIG_PERMISSION} type="primary" icon={<PlusOutlined />} onClick={openCreate}
          >
            新增链接
          </PermissionButton>
        </Space>
      </div>

      {loading && (
        <div className="platform-links-grid">
          {[0, 1, 2].map((index) => (
            <Card key={index} size="small"><Skeleton active paragraph={{ rows: 3 }} /></Card>
          ))}
        </div>
      )}

      {!loading && loadError && (
        <Result
          status="warning"
          title="平台链接加载失败"
          subTitle={loadError}
          extra={<Button icon={<ReloadOutlined />} onClick={load}>重试</Button>}
        />
      )}

      {!loading && !loadError && links.length === 0 && (
        <Empty
          description={canConfig
            ? '还没有平台链接：登记公司内部平台（如 hermes、loki、代码扫描）的地址与凭据后，团队即可在此一站跳转'
            : '还没有平台链接；如需登记，请联系有配置权限的管理员'}
        >
          {canConfig && (
            <Button type="primary" icon={<PlusOutlined />} onClick={openCreate}>
              新增第一条
            </Button>
          )}
        </Empty>
      )}

      {!loading && !loadError && links.length > 0 && groups.length === 0 && (
        <Empty description={`没有匹配「${keyword.trim()}」的平台链接，换个关键词试试`} />
      )}

      {!loading && !loadError && groups.map((group) => (
        <section key={group.group} className="platform-link-group">
          <Typography.Title level={5}>
            {group.group} <Typography.Text type="secondary">×{group.items.length}</Typography.Text>
          </Typography.Title>
          <div className="platform-links-grid">{group.items.map(renderCard)}</div>
        </section>
      ))}

      <PlatformLinkEditModal
        open={modalOpen}
        editing={editing}
        existingGroups={existingGroups}
        onCancel={() => setModalOpen(false)}
        onSaved={() => {
          setModalOpen(false);
          load();
        }}
      />
    </div>
  );
}
```

② 创建 `pages/PlatformLinkEditModal.tsx`（最小占位，props 接口本 Task 定型）：

```tsx
import type { InfrastructurePlatformLinkVO } from '../api/infrastructure';

export interface PlatformLinkEditModalProps {
  open: boolean;
  /** null=新增；非 null=编辑该条目 */
  editing: InfrastructurePlatformLinkVO | null;
  /** 既有分组建议值（页面从列表数据去重得到） */
  existingGroups: string[];
  onCancel: () => void;
  onSaved: () => void;
}

// 占位实现：Task 9 填充完整表单。先定型 props 契约，保证页面可编译。
export default function PlatformLinkEditModal(_props: PlatformLinkEditModalProps) {
  return null;
}
```

③ `ConsoleApp.tsx` 整文件替换为：

```tsx
import React, { useEffect, useState } from 'react';
import { ConfigProvider, theme as antdTheme } from 'antd';
import ConnectionsPage from './pages/ConnectionsPage';
import PlatformLinksPage from './pages/PlatformLinksPage';
import ResourceLocatorPage from './pages/ResourceLocatorPage';
import { startUserEventSocket, stopUserEventSocket } from './socket/infraSocket';

const ROUTES: Record<string, React.ReactNode> = {
  '#/connections': <ConnectionsPage />,
  '#/resource-locator': <ResourceLocatorPage />,
  '#/platform-links': <PlatformLinksPage />,
};

const NAV_ITEMS = [
  { hash: '#/connections', label: '连接中心' },
  { hash: '#/resource-locator', label: '资源中心' },
  { hash: '#/platform-links', label: '平台链接' },
];

export default function ConsoleApp() {
  const [hash, setHash] = useState(window.location.hash || '#/connections');
  useEffect(() => {
    const onHash = () => setHash(window.location.hash || '#/connections');
    window.addEventListener('hashchange', onHash);
    return () => window.removeEventListener('hashchange', onHash);
  }, []);
  // 壳内等价物：quotehub 中基础设施 WS 由 AdminLayout 挂载启动、卸载关闭。
  useEffect(() => {
    startUserEventSocket();
    return () => stopUserEventSocket();
  }, []);
  return (
    <ConfigProvider theme={{ algorithm: antdTheme.darkAlgorithm, token: { colorPrimary: '#3574f0' } }}>
      <div className="infra-console-shell">
        <header className="infra-console-header">
          <span>基础设施控制台</span>
          <nav className="infra-console-nav">
            {NAV_ITEMS.map((item) => (
              <a
                key={item.hash}
                href={item.hash}
                className={hash === item.hash
                  ? 'infra-console-nav-item active'
                  : 'infra-console-nav-item'}
              >
                {item.label}
              </a>
            ))}
          </nav>
        </header>
        <main className="infra-console-body">{ROUTES[hash] ?? ROUTES['#/connections']}</main>
      </div>
    </ConfigProvider>
  );
}
```

④ `pages/infrastructure.css` 文件尾追加：

```css
/* 壳导航（连接中心 / 资源中心 / 平台链接 三 tab） */
.infra-console-nav {
  display: inline-flex;
  gap: 20px;
  margin-left: 28px;
}
.infra-console-nav-item {
  color: rgba(255, 255, 255, 0.65);
  text-decoration: none;
}
.infra-console-nav-item:hover {
  color: rgba(255, 255, 255, 0.9);
}
.infra-console-nav-item.active {
  color: #fff;
  font-weight: 600;
}

/* 平台链接页 */
.platform-links-page {
  padding: 16px 24px;
}
.platform-links-header {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 16px;
  flex-wrap: wrap;
}
.platform-links-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(360px, 1fr));
  gap: 16px;
}
.platform-link-group {
  margin-top: 8px;
}
.platform-link-card .ant-card-body {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.platform-link-field {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.platform-link-url {
  word-break: break-all;
}
.platform-link-footer {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
}
```

- [ ] **Step 4: 运行确认通过**

Run: `cd infrastructure-spring-boot-starter/console; npm test`
Expected: 全绿，总数 487+6=**493**。

- [ ] **Step 5: 元验证**

把页面里 `'noopener,noreferrer'` 改成 `'noopener'`，重跑：第 5 条用例应变红；还原确认绿。

- [ ] **Step 6: 提交**

```bash
git add infrastructure-spring-boot-starter/console/src/pages/PlatformLinksPage.tsx infrastructure-spring-boot-starter/console/src/pages/PlatformLinkEditModal.tsx infrastructure-spring-boot-starter/console/src/ConsoleApp.tsx infrastructure-spring-boot-starter/console/src/pages/infrastructure.css infrastructure-spring-boot-starter/console/tests/platformLinksPageContract.test.ts
git commit -m "feat(infra-console): platform links page with shell nav third tab"
```

执行期增补（Task 8 质量评审闭环，fix commit 落实）：
1. **页面自管滚动（Critical）**：壳 `.infra-console-body` 定高且 `overflow: hidden`（theme.css 既定不变量「body 不外滚、页面内部滚动」，两个兄弟页面均各自承担滚动）。`.platform-links-page` 必须追加 `box-sizing: border-box; height: 100%; overflow-y: auto;`，否则列表超一屏被永久裁剪；契约锁钉 `overflow-y` 断言。
2. **sessionExpired 守卫（Important，D1 不变量）**：401 时 request.ts 置 `sessionExpired` 且不弹全局提示，而本页端点全部 `suppressGlobalError`——加载失败态的「重试」必败成死胡同。页面须订阅 `useAuthStore((s) => s.sessionExpired)`，loadError 态以「门户会话已失效，请回到门户重新进入本控制台」替换重试按钮（对齐 ConnectionsPage 先例），动作类 handler 前置同一守卫；契约锁补 `/sessionExpired/` 断言。
3. **一并闭环的 Minor**：handleReveal 写入时 `setNow(Date.now())`（修首次倒计时虚高）；页面补 `import './infrastructure.css'`（对齐两个兄弟页面，防 code-splitting 后样式静默丢失）；reveal/copy pending 守卫按卡片维度（防连点重复打端点、刷审计流）；契约锁钉第三 tab 顺序（indexOf 递增）+ 测试头注记静态锁定位（行为正确性由评审/e2e 兜底）；纯图标复制按钮补 aria-label。

---

### Task 9: 编辑 Modal 完整实现

**Files:**
- Modify: `infrastructure-spring-boot-starter/console/src/pages/PlatformLinkEditModal.tsx`（保留 Task 8 的 props 接口，占位组件替换为完整表单实现）
- Test: `infrastructure-spring-boot-starter/console/tests/platformLinksEditModal.test.ts`

- [ ] **Step 1: 写失败测试**

创建 `platformLinksEditModal.test.ts`（结构锁：静态源码断言，与既有 *PageContract 同形态）：

```ts
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

const modal = readFileSync(
  new URL('../src/pages/PlatformLinkEditModal.tsx', import.meta.url),
  'utf8',
);

test('group field is an AutoComplete seeded with existing groups but free-input', () => {
  assert.match(modal, /existingGroups\.map/);
  assert.match(modal, /AutoComplete/);
  // 自由输入：不限制只能选建议值（无 Select 的 showSearch 强制语义）
  assert.match(modal, /可输入新分组/);
});

test('environment field suggests common values but stays free-input and clearable', () => {
  assert.match(modal, /ENVIRONMENT_SUGGESTIONS/);
  assert.match(modal, /'qa'/);
  assert.match(modal, /'uat'/);
  assert.match(modal, /'prd'/);
  assert.match(modal, /无环境语义可留空/);
});

test('password field states the keep-when-blank semantics honestly in edit mode', () => {
  assert.match(modal, /Input\.Password/);
  assert.match(modal, /留空则不修改密码/);
  assert.match(modal, /autoComplete="new-password"/);
});

test('clear-secret checkbox only renders when editing an entry that has a secret', () => {
  assert.match(modal, /editing\?\.hasSecret/);
  assert.match(modal, /clearSecret/);
  assert.match(modal, /清除已登记的密码/);
});

test('submit pre-validates http/https and goes through buildPlatformLinkSavePayload', () => {
  assert.match(modal, /跳转地址仅支持 http\/https/);
  assert.match(modal, /buildPlatformLinkSavePayload\(values\)/);
  assert.match(modal, /createPlatformLink\(payload\)/);
  assert.match(modal, /updatePlatformLink\(editing\.id, payload\)/);
});
```

- [ ] **Step 2: 运行确认失败**

Run: `cd infrastructure-spring-boot-starter/console; npm test`
Expected: 该文件 5 条全红（占位实现无表单）。

- [ ] **Step 3: 实现**

`PlatformLinkEditModal.tsx` 保留 props 接口，占位组件整段替换为：

```tsx
import React, { useEffect, useState } from 'react';
import {
  AutoComplete,
  Checkbox,
  Form,
  Input,
  InputNumber,
  Modal,
  message,
} from 'antd';
import { createPlatformLink, updatePlatformLink } from '../api/infrastructure';
import type { InfrastructurePlatformLinkVO } from '../api/infrastructure';
import { ApiError } from '../api/request';
import {
  buildPlatformLinkSavePayload,
  platformLinkErrorText,
} from './platformLinksView';
import type { PlatformLinkFormValues } from './platformLinksView';

export interface PlatformLinkEditModalProps {
  open: boolean;
  /** null=新增；非 null=编辑该条目 */
  editing: InfrastructurePlatformLinkVO | null;
  /** 既有分组建议值（页面从列表数据去重得到） */
  existingGroups: string[];
  onCancel: () => void;
  onSaved: () => void;
}

// 常用环境建议值：与 platformLinkEnvironmentTone 的口径对齐；允许自由输入
const ENVIRONMENT_SUGGESTIONS = ['dev', 'qa', 'uat', 'prd'];

export default function PlatformLinkEditModal({
  open,
  editing,
  existingGroups,
  onCancel,
  onSaved,
}: PlatformLinkEditModalProps) {
  const [form] = Form.useForm<PlatformLinkFormValues>();
  const [messageApi, contextHolder] = message.useMessage();
  const [submitting, setSubmitting] = useState(false);

  useEffect(() => {
    if (!open) {
      return;
    }
    if (editing) {
      form.setFieldsValue({
        platformGroup: editing.platformGroup,
        linkName: editing.linkName,
        environment: editing.environment,
        url: editing.url,
        account: editing.account ?? '',
        password: '',
        clearSecret: false,
        remark: editing.remark ?? '',
        sortNo: editing.sortNo,
      });
    } else {
      form.resetFields();
    }
  }, [open, editing, form]);

  const handleOk = async () => {
    const values = await form.validateFields();
    const payload = buildPlatformLinkSavePayload(values);
    setSubmitting(true);
    try {
      if (editing) {
        await updatePlatformLink(editing.id, payload);
        messageApi.success(`已保存「${payload.linkName}」`);
      } else {
        await createPlatformLink(payload);
        messageApi.success(`已新增「${payload.linkName}」`);
      }
      onSaved();
    } catch (error) {
      const apiError = error instanceof ApiError ? error : null;
      messageApi.error(
        platformLinkErrorText(apiError?.domainCode ?? '', apiError?.message),
      );
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <Modal
      title={editing ? `编辑平台链接：${editing.linkName}` : '新增平台链接'}
      open={open}
      onCancel={onCancel}
      onOk={handleOk}
      confirmLoading={submitting}
      okText={editing ? '保存' : '新增'}
      cancelText="取消"
    >
      {contextHolder}
      <Form
        form={form}
        layout="vertical"
        initialValues={{ sortNo: 0, clearSecret: false }}
      >
        <Form.Item
          name="platformGroup"
          label="平台分组"
          rules={[
            { required: true, message: '请填写平台分组，如 hermes / loki / sonar' },
            { max: 64, message: '平台分组不超过 64 字符' },
          ]}
        >
          <AutoComplete
            options={existingGroups.map((value) => ({ value }))}
            placeholder="如 hermes / loki / sonar；可输入新分组"
            filterOption={(input, option) =>
              (option?.value ?? '').toLowerCase().includes(input.toLowerCase())}
          />
        </Form.Item>
        <Form.Item
          name="linkName"
          label="条目名"
          rules={[
            { required: true, message: '请填写条目名' },
            { max: 128, message: '条目名不超过 128 字符' },
          ]}
        >
          <Input placeholder="如 Hermes 大盘-QA" />
        </Form.Item>
        <Form.Item
          name="environment"
          label="环境"
          rules={[{ max: 32, message: '环境不超过 32 字符' }]}
        >
          <AutoComplete
            options={ENVIRONMENT_SUGGESTIONS.map((value) => ({ value }))}
            placeholder="如 qa / uat / prd；无环境语义可留空"
            allowClear
            filterOption={(input, option) =>
              (option?.value ?? '').toLowerCase().includes(input.toLowerCase())}
          />
        </Form.Item>
        <Form.Item
          name="url"
          label="跳转地址"
          rules={[
            { required: true, message: '请填写跳转地址' },
            { max: 512, message: '跳转地址不超过 512 字符' },
            {
              validator: (_rule, value: string) => {
                const normalized = (value || '').trim().toLowerCase();
                if (normalized.startsWith('http://') || normalized.startsWith('https://')) {
                  return Promise.resolve();
                }
                return Promise.reject(new Error('跳转地址仅支持 http/https'));
              },
            },
          ]}
        >
          <Input placeholder="https://…（仅支持 http/https）" />
        </Form.Item>
        <Form.Item
          name="account"
          label="账号"
          rules={[{ max: 128, message: '账号不超过 128 字符' }]}
        >
          <Input placeholder="可留空（SSO 类平台无独立凭据）" autoComplete="off" />
        </Form.Item>
        <Form.Item
          name="password"
          label="密码"
          rules={[{ max: 256, message: '密码不超过 256 字符' }]}
        >
          <Input.Password
            placeholder={editing ? '留空则不修改密码' : '可留空（不登记凭据）'}
            autoComplete="new-password"
          />
        </Form.Item>
        {editing?.hasSecret && (
          <Form.Item name="clearSecret" valuePropName="checked">
            <Checkbox>清除已登记的密码（保存后该条目无凭据）</Checkbox>
          </Form.Item>
        )}
        <Form.Item
          name="remark"
          label="备注"
          rules={[{ max: 512, message: '备注不超过 512 字符' }]}
        >
          <Input.TextArea rows={2} placeholder="如：只读账号，写操作走个人域账号" />
        </Form.Item>
        <Form.Item name="sortNo" label="组内排序号（小在前）">
          <InputNumber min={0} max={99999} precision={0} style={{ width: 160 }} />
        </Form.Item>
      </Form>
    </Modal>
  );
}
```

注意（实现时逐条核对）：
- `Form.Item` 的 `rules` 长度上限与后端 SaveRequest 的 `@Size` 一一对应（64/128/32/512/128/256/512）。
- Modal 不设 `destroyOnHidden`：打开时 `useEffect` 已按 editing 重置/回填，关闭后残留值不影响下次打开。
- `validateFields` 失败（必填/格式不过）会 reject——antd 自动在字段下方红字呈现，不需要 catch。

- [ ] **Step 4: 运行确认通过**

Run: `cd infrastructure-spring-boot-starter/console; npm test`
Expected: 全绿，总数 493+5=**498**。

- [ ] **Step 5: 元验证**

把密码 `placeholder` 的「留空则不修改密码」改成「请输入密码」，重跑：第 3 条用例应变红；还原确认绿。

- [ ] **Step 6: 提交**

```bash
git add infrastructure-spring-boot-starter/console/src/pages/PlatformLinkEditModal.tsx infrastructure-spring-boot-starter/console/tests/platformLinksEditModal.test.ts
git commit -m "feat(infra-console): platform link edit modal with tri-state password semantics"
```

执行期增补（Task 9 质量评审闭环，fix commit 落实）：
1. **Modal 保存路径 sessionExpired 前置守卫（Important）**：本页无 SessionExpiredNotice 常驻横幅、写动作纪律为 guard-warning，Modal 保存是唯一无守卫写路径；401+suppressGlobalError 下 catch 归因会误导为「检查网络后重试」且重试必败。修法：组件内订阅 `useAuthStore((s) => s.sessionExpired)`，`handleOk` 开头前置 warning 守卫（文案与页面三处一致），契约锁补 `/sessionExpired/` 断言。
2. **handleOk 改 `.then().catch(() => {})` 形态（Minor）**：消 `validateFields` 失败产生的 unhandledrejection 噪音；上文「validateFields 失败不需要 catch」的表述仅覆盖 UX 面（antd 字段红字），以本增补为准（catch 只吞校验 rejection，保存段自带 try/catch）。
3. **契约锁补强（Minor）**：environment 用例补 `/allowClear/` 与 `/'dev'/` 断言；新增 rules 上限组断言（`max: 64/128/32/512/256`，与后端 @Size 对应关系从人工核实升级为机器锁）；platformGroup 字段与 AutoComplete 做邻近切片锚定（消除 import 块兜底匹配）。
遗留记录（不阻塞，后续候选）：提交中取消入口未锁（影响低）；PlatformLinksPage 中期可补挂 SessionExpiredNotice 与兄弟域形态对齐。

---

### Task 10: 前端全量回归 + 产物构建闸

**Files:** 无新文件（纯验证闸）。

- [ ] **Step 1: 全量回归**

Run: `cd infrastructure-spring-boot-starter/console; npm test`
Expected: 全绿，总数 **498**（480 基线 +18：Task 6 +3、Task 7 +4、Task 8 +6、Task 9 +5）。若既有用例变红：优先怀疑 `ConsoleApp.tsx` 结构变化影响壳类契约（`crossModuleNav.test.ts` 只锁 URL 纯函数，不锁 tab，预期无冲突），按测试意图修实现，不许改测试迁就。

- [ ] **Step 2: 产物构建**

Run: `cd infrastructure-spring-boot-starter/console; npm run build`
Expected: `vite build` 成功。产物落 `src/main/resources/static/infrastructure-console/`（仓根 .gitignore 排除，**不手工提交**）。

- [ ] **Step 3: 提交**

无新文件，无需提交（本 Task 是门禁）。

---

## W3 文档同步 + 波末取证

### Task 11: spec 例行勘误 + README 接入节 + 后端全量回归

**Files:**
- Modify: `docs/superpowers/specs/2026-08-11-platform-links-design.md`（两处勘误：spec 写于发现内置 Flyway 之前，DDL 接入方式以本计划 Task 1 为准）
- Modify: `infrastructure-spring-boot-starter/README.md`（三处增补）

- [ ] **Step 1: spec 勘误两处（确切替换）**

勘误①——§3 尾句，原文：

> 索引：`idx_group_env (platform_group, environment, deleted)`。DDL 样例附 starter README 接入节；宿主侧 `scripts/sql/20260811_infra_platform_link.sql` 执行；starter `src/test/resources` 测试 schema 同步补表（H2）。

替换为：

> 索引：`idx_group_env (platform_group, environment, deleted)`。建表由 starter 内置 Flyway 迁移 `infra-schema/V3__platform_link.sql` 自动完成（独立 history 表 `infrastructure_schema_history`，测试库同享，宿主零手工 DDL）；仅当宿主显式配置 `infrastructure.flyway.enabled=false` 时，才需按 README 接入节的样例手工建表。

勘误②——§8 第 1 条，原文：

> 1. 执行 DDL：`scripts/sql/20260811_infra_platform_link.sql`（样例附 README）。

替换为：

> 1. 建表：默认零操作——starter 内置 Flyway 自动执行 `V3__platform_link.sql`（独立 history 表）；仅 `infrastructure.flyway.enabled=false` 的宿主需手工执行 DDL（样例即仓内迁移脚本，README 端点清单的平台链接节有指引）。

- [ ] **Step 2: README 三处增补**

① `### 业务键`表尾（`max-resources-per-source` 行后、`### 其他键`前）追加两行：

```markdown
| `infrastructure.platform-link.secret-key` | 空 | 平台链接凭据 AES-GCM 密钥材料；未配置时涉密写/reveal 诚实报 `PLATFORM_LINK_SECRET_NOT_CONFIGURED`（`@ToString.Exclude` 不回显） |
| `infrastructure.platform-link.reveal-seconds` | `30` | 平台链接密码 reveal 有效秒数 |
```

② `## 端点清单` 的资源中心表后（`| POST | `/console-link` | view | 云控制台跳转链接 |` 行与 `### WebSocket` 之间）插入：

```markdown
### HTTP：平台链接 `/api/infrastructure/platform-links`

团队共享的公司内部平台跳转目录（hermes / loki / 代码扫描等手动登记，与 Provider 扫描数据域无关）。建表由内置 Flyway `V3__platform_link.sql` 自动完成（仅 `infrastructure.flyway.enabled=false` 的宿主需手工建表，样例即仓内该迁移脚本）；宿主菜单登记 `#/platform-links` 入口即完成前端接入，权限点复用资源中心两枚、零新增。

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | （根路径） | `infra:resource-locator:view` | 全量列表（绝不含密文，仅 `hasSecret` 布尔位） |
| POST | （根路径） | `infra:resource-locator:config` | 新增；password 明文仅在请求体，AES-GCM 加密落库 |
| PUT | `/{id}` | config | 更新；password 缺省=不改动、空串=清除、非空=重设 |
| DELETE | `/{id}` | config | 逻辑删除 |
| POST | `/{id}/secret/reveal` | config | 解密揭示密码（TTL=`platform-link.reveal-seconds`，逐次审计） |
| POST | `/{id}/secret/copy` | config | 复制审计端点（对齐连接域 `/secret/copy` 先例） |

```

③ `### Console 页面`表追加一行：

```markdown
| `/infrastructure-console/index.html#/platform-links` | 平台链接 |
```

执行期增补（Task 1/2 质量评审闭环，随本 Task 一并落地）：

④ README 业务键表 `platform-link.secret-key` 行附近补一句密钥生成要求：建议使用高熵随机材料（如 `openssl rand -base64 32`），不要用低熵短口令（GCM tag 可被持库攻击者当离线验证预言机）。

⑤ spec 追加两处勘误（同 Step 1 的确切替换形态）：
- §4.1 若写有「独立 `InfrastructurePlatformLinkProperties`」表述：实际实现为 `InfrastructureModuleProperties.PlatformLink` 嵌套类（配置键 `infrastructure.platform-link.*` 不变），照实修订。
- §7 测试策略的「mapper H2 集成（测试 schema 补表）」条目：修订为「mapper 契约测试（DDL 锚点/statement 清单/无 `${}`/可解析注册，对齐既有 *MapperContractTest 先例）」——与 Task 3 增补的 `InfrastructurePlatformLinkMapperContractTest` 对应。
- §4.2「统一纪律」的「含 id 与 platform_group」：对齐为「create/update 审计串含 id 与 group（group 经 safeAuditValue 消毒）；delete/reveal/copy 仅含 id」（返回路径本无 group，Task 5 评审确认）。

⑥ README 宿主接入清单补一条：「实现 `InfrastructureAuditEnrichment` SPI」——无适配器时审计增强静默缺位（仅启动 WARN），D7 审计可能落空而无人察觉（Task 5 评审闭环）。

- [ ] **Step 3: 后端全量回归**

Run: `cd infrastructure-spring-boot-starter; mvn -o clean test`
Expected: BUILD SUCCESS，总数 **2344** 绿（文档改动不应影响任何测试；此步同时验证最终装配态）。

- [ ] **Step 4: 提交**

```bash
git add docs/superpowers/specs/2026-08-11-platform-links-design.md infrastructure-spring-boot-starter/README.md
git commit -m "docs(infra): platform links onboarding section and spec flyway errata"
```

---

### Task 12: 冒烟环境全链路取证 + 验收矩阵

**Files:**
- Create: `infra-w3-audit/w5-platform-links.js`（仓根既有取证目录，形态对齐 `w4-audit2.js`）
- Create: `infra-w3-audit/w5-verdict.md`

**前置（两阶段，缺一不开跑）：**
1. 5174 vite dev：`cd infrastructure-spring-boot-starter/console; npm run dev -- --port 5174`（若既往会话已在跑，确认热更新已含本波代码）。
2. 7788 宿主后端（既往波次同款 quotehub worktree backend）。**两阶段配置**：
   - Stage A：宿主 yml **不配** `infrastructure.platform-link.secret-key` 启动 → 跑 M4（降级验证）；
   - Stage B：配上 `infrastructure.platform-link.secret-key: w5-smoke-key-20260811` 重启 → 跑 M1/M2/M3/M5/M6。Stage B 首次启动会自动执行 Flyway V3 建表，启动日志可见 `infrastructure_schema_history` 新增 V3 记录——截图留证。
3. 有效 token：沿用既往注入形态（localStorage `quote-hub-admin-auth`）；执行时若过期重新签发，经环境变量 `W5_TOKEN` 传入，不落盘。

- [ ] **Step 1: 写取证脚本**

创建 `infra-w3-audit/w5-platform-links.js`：

```js
/**
 * W5 平台链接波末取证（对应 spec §9 验收四条）。
 * 前置：5174 vite dev + 7788 宿主后端（quotehub worktree，既往波次同款）。
 * 两阶段：Stage A=宿主不配 platform-link.secret-key（$env:W5_STAGE='A'，只跑 M4）；
 *         Stage B=配上该键重启（默认，跑 M1/M2/M3/M5/M6）。
 * 用法：$env:NODE_PATH='D:\nvm\node_global\node_modules'; $env:W5_TOKEN='<新签 token>';
 *       node infra-w3-audit\w5-platform-links.js
 * 产出：infra-w3-audit/w5-report.json + w5-*.png。
 */
const { chromium } = require('playwright');
const fs = require('fs');
const path = require('path');

const BASE = 'http://localhost:5174';
const OUT = path.resolve(__dirname);
const STAGE = process.env.W5_STAGE || 'B';
const TOKEN = process.env.W5_TOKEN || '';
const SMOKE_PASSWORD = 'W5smoke#2026';
const LINK_NAME = 'Hermes 冒烟-QA';

const report = { stage: STAGE, items: [], startedAt: new Date().toISOString() };
function record(id, verdict, evidence, note) {
  report.items.push({ id, verdict, evidence, note: note || '' });
  console.log(`\n=== ${id}: ${verdict} ===`);
  evidence.forEach((e, i) => console.log(`  证据${i + 1}: ${e}`));
  if (note) console.log(`  备注: ${note}`);
}
const shot = async (page, name) => {
  const p = path.join(OUT, name);
  try { await page.screenshot({ path: p, timeout: 15000 }); return name; } catch (e) { return `截图失败: ${e.message.slice(0, 80)}`; }
};
const bodyText = async (page) => ((await page.evaluate(
  () => document.body.innerText,
).catch(() => '')) || '').replace(/\s+/g, ' ');
// message 生命周期 3s：一律 1s 紧轮询（W4 教训）
async function waitText(page, needle, timeoutMs = 15000) {
  const t0 = Date.now();
  while (Date.now() - t0 < timeoutMs) {
    if ((await bodyText(page)).includes(needle)) return true;
    await page.waitForTimeout(1000);
  }
  return false;
}

(async () => {
  if (!TOKEN) {
    console.log('缺少 W5_TOKEN（新签 token 经环境变量传入，不落盘）');
    process.exit(2);
  }
  const browser = await chromium.launch();
  const ctx = await browser.newContext({ viewport: { width: 1440, height: 900 } });
  await ctx.addInitScript((t) => {
    localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token: t }, version: 0 }));
  }, TOKEN);
  const page = await ctx.newPage();
  // 全程录证：list 响应体（防泄漏反断言用）+ 全部 platform-links 请求轨迹
  const listBodies = [];
  const apiTrace = [];
  page.on('response', (r) => {
    const url = r.url();
    if (!url.includes('/infrastructure/platform-links')) return;
    apiTrace.push(`${r.status()} ${url.slice(-90)}`);
    if (r.request().method() === 'GET' && r.status() === 200) {
      r.text().then((t) => listBodies.push(t)).catch(() => {});
    }
  });

  const gotoPage = async () => {
    await page.goto(`${BASE}/#/platform-links`, { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(2500);
  };
  const openCreateModal = async () => {
    await page.getByRole('button', { name: /新增链接|新增第一条/ }).first().click();
    await page.waitForSelector('.ant-modal', { timeout: 10000 });
  };
  const fillBaseForm = async (url, password) => {
    await page.locator('.ant-modal #platformGroup').fill('hermes');
    await page.locator('.ant-modal #linkName').fill(LINK_NAME);
    await page.locator('.ant-modal #environment').fill('qa');
    await page.locator('.ant-modal #url').fill(url);
    await page.locator('.ant-modal #account').fill('hermes_qa_ro');
    if (password !== null) await page.locator('.ant-modal #password').fill(password);
  };

  // ---------- M4（Stage A）：密钥未配置诚实降级 ----------
  if (STAGE === 'A') {
    const evidence = [];
    let verdict = 'PASS';
    try {
      await gotoPage();
      await openCreateModal();
      await fillBaseForm('https://hermes-qa.example.internal', SMOKE_PASSWORD);
      await page.locator('.ant-modal').getByRole('button', { name: '新 增' }).click()
        .catch(() => page.locator('.ant-modal').getByRole('button', { name: /新增/ }).click());
      const degraded = await waitText(page, '未配置平台链接加密密钥');
      evidence.push(`带密码提交降级文案=${degraded}`);
      if (!degraded) verdict = 'FAIL';
      evidence.push(`配置项指引=${(await bodyText(page)).includes('infrastructure.platform-link.secret-key')}`);
      await page.locator('.ant-modal').getByRole('button', { name: '取 消' }).click()
        .catch(() => page.keyboard.press('Escape'));
      // 无密码条目功能正常
      await page.waitForTimeout(800);
      await openCreateModal();
      await fillBaseForm('https://hermes-qa.example.internal', null);
      await page.locator('.ant-modal').getByRole('button', { name: /新增/ }).click();
      const created = await waitText(page, `已新增「${LINK_NAME}」`);
      evidence.push(`无密码条目新增成功=${created}`);
      if (!created) verdict = 'FAIL';
      evidence.push(await shot(page, 'w5-m4-degraded.png'));
    } catch (e) {
      verdict = 'FAIL';
      evidence.push(`异常: ${e.message.slice(0, 120)}`);
    }
    record('M4', verdict, evidence, 'Stage A：宿主未配 secret-key');
  }

  if (STAGE !== 'A') {
    // ---------- M1：config 全链路（增→reveal→复制→编辑留空不变→清除→删） ----------
    {
      const evidence = [];
      let verdict = 'PASS';
      try {
        await gotoPage();
        await openCreateModal();
        await fillBaseForm('https://hermes-qa.example.internal', SMOKE_PASSWORD);
        await page.locator('.ant-modal').getByRole('button', { name: /新增/ }).click();
        const created = await waitText(page, `已新增「${LINK_NAME}」`);
        evidence.push(`新增成功=${created}`);
        if (!created) verdict = 'FAIL';
        const card = page.locator('.platform-link-card', { hasText: LINK_NAME });
        // reveal：明文 + TTL 倒计时
        await card.getByRole('button', { name: /显示/ }).click();
        const revealedOk = await waitText(page, SMOKE_PASSWORD, 10000);
        const ttlOk = (await bodyText(page)).match(/\d+ 秒后自动隐藏/);
        evidence.push(`reveal 明文=${revealedOk}，倒计时=${ttlOk ? ttlOk[0] : '未检出'}`);
        if (!revealedOk || !ttlOk) verdict = 'FAIL';
        evidence.push(await shot(page, 'w5-m1-reveal.png'));
        // 复制（走 copy 端点）
        await card.getByRole('button', { name: /^复制$/ }).first().click();
        evidence.push(`复制提示=${await waitText(page, '密码已复制')}`);
        // 编辑留空密码 → reveal 仍为原密码
        await card.getByRole('button', { name: '编 辑' }).click()
          .catch(() => card.getByRole('button', { name: /编辑/ }).click());
        await page.waitForSelector('.ant-modal', { timeout: 10000 });
        await page.locator('.ant-modal #remark').fill('冒烟编辑留空密码');
        await page.locator('.ant-modal').getByRole('button', { name: /保存/ }).click();
        await waitText(page, `已保存「${LINK_NAME}」`);
        await page.waitForTimeout(1500);
        await card.getByRole('button', { name: /显示/ }).click();
        const stillSame = await waitText(page, SMOKE_PASSWORD, 10000);
        evidence.push(`编辑留空后 reveal 仍为原密码=${stillSame}`);
        if (!stillSame) verdict = 'FAIL';
        await card.getByRole('button', { name: /立即隐藏/ }).click();
        // 清除密码 → hasSecret=false（DOM 密码行消失 + list 响应体断言）
        await card.getByRole('button', { name: /编辑/ }).click();
        await page.waitForSelector('.ant-modal', { timeout: 10000 });
        await page.locator('.ant-modal').getByText('清除已登记的密码').click();
        await page.locator('.ant-modal').getByRole('button', { name: /保存/ }).click();
        await waitText(page, `已保存「${LINK_NAME}」`);
        await page.waitForTimeout(1500);
        const cardText = ((await card.innerText()) || '').replace(/\s+/g, ' ');
        const secretRowGone = !cardText.includes('密码：');
        evidence.push(`清除后密码行消失=${secretRowGone}，卡片文本="${cardText.slice(0, 80)}"`);
        if (!secretRowGone) verdict = 'FAIL';
        // 删除
        await card.getByRole('button', { name: /删除/ }).click();
        await page.locator('.ant-popconfirm').getByRole('button', { name: /删除/ }).click()
          .catch(() => page.getByRole('button', { name: '删 除' }).last().click());
        const deleted = await waitText(page, `已删除「${LINK_NAME}」`);
        await page.waitForTimeout(1500);
        const gone = !(await bodyText(page)).includes(LINK_NAME);
        evidence.push(`删除提示=${deleted}，列表已消失=${gone}`);
        if (!deleted || !gone) verdict = 'FAIL';
      } catch (e) {
        verdict = 'FAIL';
        evidence.push(`异常: ${e.message.slice(0, 120)}`);
      }
      record('M1', verdict, evidence);
    }

    // ---------- M2：url 前端校验 + 空态 ----------
    {
      const evidence = [];
      let verdict = 'PASS';
      try {
        await gotoPage();
        await openCreateModal();
        await fillBaseForm('ftp://hermes.internal', null);
        await page.locator('.ant-modal').getByRole('button', { name: /新增/ }).click();
        const rejected = await waitText(page, '跳转地址仅支持 http/https', 8000);
        evidence.push(`ftp 被前端校验拦截=${rejected}`);
        if (!rejected) verdict = 'FAIL';
        evidence.push(await shot(page, 'w5-m2-url-rejected.png'));
        await page.keyboard.press('Escape');
        await page.waitForTimeout(800);
        const text = await bodyText(page);
        const emptyOk = text.includes('还没有平台链接') && text.includes('新增第一条');
        evidence.push(`空态自解释=${emptyOk}`);
        if (!emptyOk) verdict = 'FAIL';
        evidence.push(await shot(page, 'w5-m2-empty.png'));
      } catch (e) {
        verdict = 'FAIL';
        evidence.push(`异常: ${e.message.slice(0, 120)}`);
      }
      record('M2', verdict, evidence);
    }

    // ---------- M3：无会话诚实降级（view-only 视角的环境限制如实登记） ----------
    {
      const evidence = [];
      let verdict = 'PASS';
      try {
        await page.evaluate(() => localStorage.removeItem('quote-hub-admin-auth'));
        await gotoPage();
        const text = await bodyText(page);
        const honest = text.includes('平台链接加载失败') || text.includes('会话')
          || text.includes('登录') || text.includes('权限');
        const notBlank = text.trim().length > 10;
        evidence.push(`无 token 错误态可归因=${honest}，页面非白屏=${notBlank}`);
        evidence.push(await shot(page, 'w5-m3-no-session.png'));
        if (!honest || !notBlank) verdict = 'FAIL';
      } catch (e) {
        verdict = 'FAIL';
        evidence.push(`异常: ${e.message.slice(0, 120)}`);
      }
      record('M3', verdict, evidence,
        '环境限制：standalone console hasPermission 恒 true（服务端裁决哲学）+ 冒烟单 admin 账号，'
        + 'view-only 只读形态无法浏览器级复现；权限矩阵由 @PreAuthorize 注解与前端契约锁兜底');
      // 恢复会话供后续用例
      await page.evaluate((t) => {
        localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token: t }, version: 0 }));
      }, TOKEN);
    }

    // ---------- M5：list 响应体防泄漏反断言 ----------
    {
      const evidence = [];
      let verdict = 'PASS';
      const joined = listBodies.join('\n');
      const leak = joined.includes(SMOKE_PASSWORD) || joined.includes('secretCipher');
      evidence.push(`list 响应 ${listBodies.length} 份，含密码明文/密文键=${leak}`);
      evidence.push(`hasSecret 布尔位存在=${joined.includes('hasSecret')}`);
      if (leak || listBodies.length === 0) verdict = 'FAIL';
      record('M5', verdict, evidence);
    }

    // ---------- M6：壳导航三 tab + 两既有页回归 ----------
    {
      const evidence = [];
      let verdict = 'PASS';
      try {
        await gotoPage();
        const nav = await bodyText(page);
        const navOk = nav.includes('连接中心') && nav.includes('资源中心') && nav.includes('平台链接');
        evidence.push(`三 tab 导航=${navOk}`);
        if (!navOk) verdict = 'FAIL';
        await page.getByRole('link', { name: '连接中心' }).click();
        await page.waitForTimeout(3000);
        const connOk = (await bodyText(page)).includes('连接');
        evidence.push(`连接中心回归=${connOk}`);
        evidence.push(await shot(page, 'w5-m6-connections.png'));
        await page.getByRole('link', { name: '资源中心' }).click();
        await page.waitForTimeout(3000);
        const resOk = (await bodyText(page)).length > 50;
        evidence.push(`资源中心回归=${resOk}`);
        evidence.push(await shot(page, 'w5-m6-locator.png'));
        await page.getByRole('link', { name: '平台链接' }).click();
        await page.waitForTimeout(2000);
        evidence.push(await shot(page, 'w5-m6-platform-links.png'));
        if (!connOk || !resOk) verdict = 'FAIL';
      } catch (e) {
        verdict = 'FAIL';
        evidence.push(`异常: ${e.message.slice(0, 120)}`);
      }
      record('M6', verdict, evidence);
    }

    report.apiTrace = apiTrace;
  }

  report.finishedAt = new Date().toISOString();
  fs.writeFileSync(path.join(OUT, 'w5-report.json'), JSON.stringify(report, null, 2));
  console.log(`\n报告写出 w5-report.json（stage=${STAGE}）`);
  await browser.close();
})();
```

注意（执行时逐条核对，均为既往取证教训）：
- antd 按钮 accessible name 会带上 icon aria-label，`getByRole('button', { name: '复制' })` exact 永不命中——一律 `name: /复制/` 正则形态（既往 W4 教训）。
- message 生命周期 3s，轮询必须 ≤1s（脚本已封装 `waitText` 1s 紧轮询）。
- Modal 按钮文本 antd 会自动插空格（「新 增」），正则 `/新增/` 兼容两种形态。
- js click 对 disabled 按钮静默无效：提交前若按钮 disabled（校验中），先等 800ms 再点。

- [ ] **Step 2: Stage A 跑 M4**

宿主不配 `secret-key` 启动后：
Run: `$env:NODE_PATH='D:\nvm\node_global\node_modules'; $env:W5_TOKEN='<新签>'; $env:W5_STAGE='A'; node infra-w3-audit\w5-platform-links.js`
Expected: M4 PASS（降级文案含配置项指引 + 无密码条目新增成功）。

- [ ] **Step 3: Stage B 跑 M1/M2/M3/M5/M6**

宿主配上 `secret-key` 重启（确认启动日志有 V3 迁移记录）后：
Run: `$env:NODE_PATH='D:\nvm\node_global\node_modules'; $env:W5_TOKEN='<新签>'; node infra-w3-audit\w5-platform-links.js`
Expected: M1/M2/M3/M5/M6 全 PASS。若红：按 systematic-debugging 取证定位，不许改脚本迁就。

- [ ] **Step 4: 写验收矩阵**

创建 `infra-w3-audit/w5-verdict.md`（对 spec §9 四条逐条登记，占位处的实际结果以运行产出为准填写）：

```markdown
# W5 平台链接验收矩阵（对 spec §9）

| # | 验收标准 | 结果 | 证据 |
|---|---|---|---|
| 1 | config 全链路：登记（含密码）→ 列表可见 → reveal TTL 倒计时 → 复制 → 编辑留空 reveal 不变 → 清除后 hasSecret=false → 删除消失 | （PASS/FAIL） | w5-report.json M1 + w5-m1-reveal.png |
| 2 | 密钥未配置：涉密写报 PLATFORM_LINK_SECRET_NOT_CONFIGURED 且文案指引配置项；无密码条目全功能正常 | （PASS/FAIL） | M4（Stage A）+ w5-m4-degraded.png |
| 3 | 回归全绿：后端 2344 / 前端 498 / vite build 通过；资源中心/连接中心零改动 | （PASS/FAIL） | Task 10/11 输出 + M6 截图 |
| 4 | 审计可见 PLATFORM_LINK_* 事件；任何响应体/页面无明文泄漏（reveal/copy 端点除外且仅单次返回） | （PASS/FAIL） | M5 反断言 + 宿主审计台 PLATFORM_LINK_* 记录截图 |

环境限制如实登记：view-only 只读形态未做浏览器级复现（standalone console hasPermission 恒 true、
冒烟单 admin 账号），权限矩阵由后端 @PreAuthorize 注解与前端契约锁（Task 8 第 1 条）兜底；
无会话降级已由 M3 验证。
```

- [ ] **Step 5: 终提交**

```bash
git add infra-w3-audit/w5-platform-links.js infra-w3-audit/w5-verdict.md infra-w3-audit/w5-report.json
git commit -m "test(infra): platform links smoke evidence and acceptance matrix"
```

（截图 png 是否入库跟随既往波次惯例；token 经环境变量传入，脚本与报告均不含会话凭据。）

---

## 自审记录（writing-plans 收尾，对 spec 逐节回溯）

**1. Spec 覆盖映射**

| Spec 条目 | 承接 Task |
|---|---|
| D1 团队共享（新表+mapper） | Task 1 |
| D2 AES-GCM 加密落库 + reveal | Task 2（Cipher）/ Task 3（三态写库）/ Task 4（reveal 路径） |
| D3 仅独立页面 + 壳第三 tab | Task 8（页面+导航）/ Task 9（Modal） |
| D4 starter 内置 mapper + Flyway V3 自动建表 | Task 1 + Task 11（spec 两处勘误 + README） |
| D5 权限复用 view/config | Task 5（@PreAuthorize）/ Task 8（PermissionButton+403 态契约锁） |
| D6 密钥未配置诚实降级 | Task 2/3（实现+单测）/ Task 12 M4（冒烟实证） |
| D7 审计（增删改/reveal/copy 各一条，永不含秘密） | Task 5（Controller）/ Task 8（copy 端点纪律契约锁）/ Task 12 M1+M5 |
| §4.2 六端点契约 | Task 5 + Task 6（api 封装一一对应） |
| §4.3 五错误码 + statusFor 分层 | Task 2（SECRET_NOT_CONFIGURED）/ Task 3（其余三码+三分支）/ Task 6（前端文案映射） |
| §5 list 防泄漏/toString 防泄漏 | Task 1（entity 契约）/ Task 3（VO 无 secret 字段+JSON 断言）/ Task 6（TS 侧契约）/ Task 12 M5 |
| §6 三态/搜索/分组/环境 Tag/reveal 呈现纪律/Modal 语义 | Task 7（纯函数）/ Task 8（页面）/ Task 9（Modal） |
| §7 测试策略（红绿+元验证+冒烟） | 全部 Task 的 Step 1-5 + Task 12 |
| §8 宿主接入清单 | Task 11（README 三处） |
| §9 验收四条 | Task 12（M1-M6 + verdict 矩阵） |

无遗漏项；§10 范围外三条（资源中心内嵌/绑定联动/批量导入导出）本计划零触碰，与 D3 一致。

**2. 占位扫描**：无 TBD/TODO/「类似 Task N」；每个代码 Step 含完整代码，文档 Step 含确切原文与替换文本。

**3. 类型一致性**（三处对齐已逐字段核对）

- Java `InfrastructurePlatformLinkVO`（Task 3，@Value 11 字段）↔ TS `InfrastructurePlatformLinkVO`（Task 6，11 字段）：id/platformGroup/linkName/environment/url/account/hasSecret/remark/sortNo/updatedBy/updatedAt 一一对应；`Instant updatedAt` 序列化为 ISO 串 ↔ TS `string | null`（与连接域 reveal 的 `InfrastructureSecretVO.expiresAt` 同链路，已被既有页面证明可用）。
- Java `SaveRequest.password` 三态（null=不动/空串=清除/非空=重设）↔ TS `SavePayload.password?` ↔ `buildPlatformLinkSavePayload`（Task 7）三态编码 ↔ Modal 的「留空则不修改密码」+clearSecret Checkbox（Task 9）。
- `PlatformLinkFormValues`（Task 7 定义）↔ Modal `Form.useForm<PlatformLinkFormValues>`（Task 9）↔ 测试工厂字段名（Task 7 测试）。

**4. 有意前向引用（两处，均为保证每 Task 可独立编译提交）**

- Task 8 页面 import 的 `PlatformLinkEditModal` 是占位实现（props 接口 Task 8 定型，组件返回 null），Task 9 原地填充完整表单——Task 8 结束时新增/编辑入口可见但点开无表单，属中间态，Task 9 闭环。
- Task 6 创建 `platformLinksView.ts` 只含文案映射；Task 7 向其追加纯函数。Task 6 测试不断言纯函数，无跨 Task 测试依赖。

**5. 既有契约冲突排查**

- `crossModuleNav.test.ts` 只锁 URL 纯函数，不锁壳 tab——ConsoleApp 加第三 tab 无冲突。
- `shellShim.test.ts` 锁 reactRouterShim 行为，与 ConsoleApp 导航无涉。
- 前端无 `request.put/delete` 现存调用先例（平台链接是首个 PUT/DELETE 消费方）——axios 实例原生支持，形态与 get/post 封装一致。
- 后端 `InfrastructureSecurityContext` 构造器注入若报缺 bean：按 `InfrastructureConnectionServiceImpl` 对应参数声明照抄（Task 3 注意条已注明）。
