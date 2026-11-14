package io.github.dengmeiluan.infra.configcenter;

import io.github.dengmeiluan.infra.configcenter.ConfigDiffEngine.DiffLine;
import io.github.dengmeiluan.infra.configcenter.ConfigDiffEngine.LineKind;
import io.github.dengmeiluan.infra.configcenter.ConfigDiffEngine.Summary;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigDiffEngineTest {

    @Test
    void identicalContentHasNoDifferences() {
        List<DiffLine> lines = ConfigDiffEngine.diff("a=1\nb=2", "a=1\nb=2");
        assertEquals(2, lines.size());
        assertTrue(ConfigDiffEngine.summarize(lines).identical());
    }

    @Test
    void crlfAndLfAreNotTreatedAsDifferentLines() {
        // 同一份配置在不同环境可能因编辑器不同而换行不同——那不是配置差异
        List<DiffLine> lines = ConfigDiffEngine.diff("a=1\r\nb=2", "a=1\nb=2");
        assertTrue(ConfigDiffEngine.summarize(lines).identical(),
                "换行符差异不应产生 diff");
    }

    @Test
    void aChangedValueBecomesOneChangedLineNotRemovePlusAdd() {
        // 排障时「这行从 A 改成了 B」比「删一行加一行」好读得多
        List<DiffLine> lines = ConfigDiffEngine.diff("a=1\nb=2", "a=1\nb=3");
        Summary summary = ConfigDiffEngine.summarize(lines);
        assertEquals(1, summary.changed);
        assertEquals(0, summary.removed);
        assertEquals(0, summary.added);
        DiffLine changed = lines.stream()
                .filter(line -> line.kind == LineKind.CHANGED).findFirst().orElseThrow(AssertionError::new);
        assertEquals("b=2", changed.left);
        assertEquals("b=3", changed.right);
    }

    @Test
    void addedAndRemovedLinesAreCountedSeparately() {
        List<DiffLine> lines = ConfigDiffEngine.diff("a=1", "a=1\nb=2\nc=3");
        Summary summary = ConfigDiffEngine.summarize(lines);
        assertEquals(2, summary.added);
        assertEquals(0, summary.removed);

        List<DiffLine> reversed = ConfigDiffEngine.diff("a=1\nb=2\nc=3", "a=1");
        assertEquals(2, ConfigDiffEngine.summarize(reversed).removed);
    }

    @Test
    void lineNumbersAlwaysPointAtRealLinesOnTheirOwnSide() {
        List<DiffLine> lines = ConfigDiffEngine.diff("a=1\nb=2", "a=1\nx=9\nb=2");
        for (DiffLine line : lines) {
            if (line.left != null) {
                assertTrue(line.leftNumber >= 1, "左侧有内容就必须有行号");
            }
            if (line.right != null) {
                assertTrue(line.rightNumber >= 1, "右侧有内容就必须有行号");
            }
        }
    }

    @Test
    void emptyVersusContentIsNotSilentlyIdentical() {
        assertNotEquals(0, ConfigDiffEngine.summarize(ConfigDiffEngine.diff("", "a=1")).added);
        assertNotEquals(0, ConfigDiffEngine.summarize(ConfigDiffEngine.diff("a=1", "")).removed);
    }

    // ── 跨环境 Data ID 归一化 ────────────────────────────────────────────────

    @Test
    void environmentPrefixIsStrippedForPairing() {
        assertEquals("order-service.properties",
                ConfigDiffEngine.normalizeDataId("qa-order-service.properties", "qa"));
        assertEquals("order-service.properties",
                ConfigDiffEngine.normalizeDataId("prd-order-service.properties", "prd"));
    }

    @Test
    void environmentSuffixIsStrippedForPairing() {
        assertEquals("order-service.properties",
                ConfigDiffEngine.normalizeDataId("order-service-qa.properties", "qa"));
    }

    @Test
    void environmentInsideAWordIsNotStripped() {
        // "prd" 出现在单词中间不能误伤——否则会把不相关的文件配成一对
        assertEquals("spreadsheet.properties",
                ConfigDiffEngine.normalizeDataId("spreadsheet.properties", "prd"));
        assertEquals("approval.properties",
                ConfigDiffEngine.normalizeDataId("approval.properties", "prd"));
    }

    @Test
    void normalizedNamesStillDifferWhenTheRealNameDiffers() {
        // 归一化不能把两个不同的文件合并成一个
        assertNotEquals(
                ConfigDiffEngine.normalizeDataId("qa-order.properties", "qa"),
                ConfigDiffEngine.normalizeDataId("qa-pay.properties", "qa"));
    }

    @Test
    void missingEnvironmentLeavesDataIdUntouched() {
        assertEquals("order.properties", ConfigDiffEngine.normalizeDataId("order.properties", null));
        assertEquals("order.properties", ConfigDiffEngine.normalizeDataId("order.properties", "  "));
    }
}
