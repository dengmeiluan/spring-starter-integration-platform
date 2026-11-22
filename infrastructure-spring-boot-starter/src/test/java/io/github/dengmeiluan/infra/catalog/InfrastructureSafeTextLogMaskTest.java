package io.github.dengmeiluan.infra.catalog;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 2026-11-21 波10 R182：日志文案兜底打码（{@code maskCredentialShaped}）。
 *
 * <p>日志族（扫描协调器/数据库扫描器/配置中心服务）的 WARN/ERROR 文案此前直接拼
 * {@code ex.getMessage()}——MySQL 的 {@code Access denied for user 'app'@'10.x'
 * (using password: YES)}、Nacos SDK 报文（serverAddr/userName 坐标）整条进日志。
 * 堆栈本身无凭据（保留 throwable 参数不动），**文案才有**——本 helper 把呈凭据形态的
 * 文案整值 {@code ***}，普通报文（Connection refused 等）原样保留排障价值。</p>
 */
class InfrastructureSafeTextLogMaskTest {

    @Test
    void mysqlAccessDeniedTextIsMaskedAsCredentialShaped() {
        assertEquals("***", InfrastructureSafeText.maskCredentialShaped(
                "Access denied for user 'app'@'10.1.2.3' (using password: YES)"),
                "MySQL 拒绝形态（账号/来源 IP/using password）整值打码——文案才有凭据，堆栈没有");
    }

    @Test
    void keyValueCredentialFormsAreMasked() {
        assertEquals("***", InfrastructureSafeText.maskCredentialShaped(
                "ErrCode:403, ErrMsg:user not found, userName:nacos"),
                "user: value 坐标形态命中");
        assertEquals("***", InfrastructureSafeText.maskCredentialShaped(
                "connect failed: password=Hunter2"),
                "password= 形态命中");
    }

    @Test
    void plainOperationalMessagesStayReadable() {
        assertEquals("Connection refused: connect/10.2.3.4:8848",
                InfrastructureSafeText.maskCredentialShaped("Connection refused: connect/10.2.3.4:8848"),
                "普通网络报文原样保留——打码只兜凭据形态，不毁排障价值");
        assertEquals("Read timeout",
                InfrastructureSafeText.maskCredentialShaped("Read timeout"));
        assertEquals("scan budget exceeded: 1000 items",
                InfrastructureSafeText.maskCredentialShaped("scan budget exceeded: 1000 items"));
    }

    /**
     * 2026-11-22 波10 R186（兵蚁「宽词误报」清尾）：{@code token} 是词表里最宽的词，
     * 解析器/求值器的语法错误固定搭配（unexpected/unknown/unrecognized token）会被它
     * 误吞——token 在这些搭配里指**语法符号**（'}'、SELECT），不是凭据；吞掉等于把
     * 语法错误现场整条抹成 ***。豁免的是搭配点本身，同串真凭据仍吞（保守方向不变）。
     */
    @Test
    void parserSyntaxErrorTokenPhrasesStayReadable() {
        assertEquals("Unexpected token: '}' in expression",
                InfrastructureSafeText.maskCredentialShaped("Unexpected token: '}' in expression"),
                "表达式求值器报错里的 token 是语法符号——宽词误报的唯一实测形态，豁免");
        assertEquals("Syntax error: unexpected token = abc at line 3",
                InfrastructureSafeText.maskCredentialShaped("Syntax error: unexpected token = abc at line 3"));
        assertEquals("Unrecognized token 'abc' 本就不命中（token 后无 :=），行为不变",
                InfrastructureSafeText.maskCredentialShaped("Unrecognized token 'abc' 本就不命中（token 后无 :=），行为不变"));
        assertEquals("***",
                InfrastructureSafeText.maskCredentialShaped(
                        "Unexpected token: '}' then password=hunter2"),
                "豁免只剥搭配点：同串还有真凭据形态照样整值打码——宁可多吞不少吞");
        assertEquals("***",
                InfrastructureSafeText.maskCredentialShaped("Invalid token: eyJhbGciOiJIUzI1NiJ9"),
                "无语法限定词前缀的 token: 是真凭据片段（JWT 等），照吞");
    }

    /** user 一词的同批语料验证：它没有语法搭配型误报，不需豁免（钉住不扩大豁免面）。 */
    @Test
    void userWordKeepsExistingJudgementWithoutExemption() {
        assertEquals("user guide: see http://example.com",
                InfrastructureSafeText.maskCredentialShaped("user guide: see http://example.com"),
                "「user guide:」天然不命中（词后必须紧跟 :=，中间隔了别的词）");
        assertEquals("***",
                InfrastructureSafeText.maskCredentialShaped(
                        "Cannot acquire connection: jdbc:mysql://h/db?user=root"),
                "JDBC URL 的 user=root 是账号坐标（与 userName:nacos 同判例），照吞");
    }

    @Test
    void nullAndEmptyPassThroughUntouched() {
        assertNull(InfrastructureSafeText.maskCredentialShaped(null), "null 安全");
        assertEquals("", InfrastructureSafeText.maskCredentialShaped(""));
    }
}
