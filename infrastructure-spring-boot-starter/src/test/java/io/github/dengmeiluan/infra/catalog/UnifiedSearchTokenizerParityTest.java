package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.core.InfrastructureUnifiedSearchService;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 两份 phrase_prefix 切分器的等价守卫（Task 8b）。
 *
 * <p>{@code InfrastructureUnifiedSearchService#phrasePrefixTokens} 是
 * {@code InfrastructureResourceLocatorServiceImpl#phrasePrefixTokens} 的**有意副本**：
 * 两张表的 search_text 用的分析器不同（资源投影 {@code ::pdb.source_code}、
 * 统一文档 {@code ::pdb.jieba}），很可能需要分头演进，故不合并。</p>
 *
 * <p>但今天两者的切分规则应当逐字一致。本测试锁住这一点——**它一红不代表有 bug**，
 * 而是「两个分析器的切法此时开始有了分歧」的信号：那时候要么同步改另一份，
 * 要么在两处 javadoc 里写明分歧的理由，不要直接删掉这条断言了事。</p>
 *
 * <p>本类落在 {@code catalog} 测试包，因为 Locator 侧那份是包内可见的静态方法——
 * 这样跨包比对不需要为测试放开生产代码的可见性。</p>
 *
 * <p><b>唯一的有意分歧不在本测试范围内</b>：统一侧钉死 {@code Locale.ROOT}，
 * Locator 侧用无参 {@code toLowerCase()}（取决于宿主默认 locale）。故本测试的语料
 * 刻意避开土耳其语 I 这类 locale 敏感字符；那条分歧由
 * {@code InfrastructureUnifiedSearchQueryServiceTest#tokenizerDoesNotDependOnTheHostDefaultLocale}
 * 正面断言。</p>
 */
class UnifiedSearchTokenizerParityTest {

    /** 语料覆盖：多分隔符、混合大小写、中文、纯符号回退、单 token。 */
    private static final List<String> CORPUS = Arrays.asList(
            "send_exchange_bond_price_2021",
            "Quote-DB",
            "quote.tick.2026",
            "行情主库",
            "行情_tick_2026",
            "MySQL Node 3",
            "bo",
            "!!!",
            "10.20.3.11:3306");

    @Test
    void unifiedTokenizerMatchesTheLocatorTokenizerToday() {
        for (String keyword : CORPUS) {
            assertEquals(
                    InfrastructureResourceLocatorServiceImpl.phrasePrefixTokens(keyword),
                    InfrastructureUnifiedSearchService.phrasePrefixTokens(keyword),
                    "两份 phrase_prefix 切分器对 [" + keyword + "] 的切法出现分歧——"
                            + "读本类 javadoc 再决定怎么处理，别直接删断言");
        }
    }
}
