package io.github.dengmeiluan.infra.catalog;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LogicalTableNameClassifierTest {

    private final LogicalTableNameClassifier classifier =
            new LogicalTableNameClassifier();

    @ParameterizedTest
    @CsvSource({
            "orders_00,orders,NUMERIC_SLOT",
            "orders_0001,orders,NUMERIC_SLOT",
            "orders_1,orders,NUMERIC_SLOT",
            "orders_9,orders,NUMERIC_SLOT",
            "orders_100,orders,NUMERIC_SLOT",
            "orders_2026,orders,NUMERIC_SLOT",
            "orders_202601,orders,MONTH",
            "orders_2026_01,orders,MONTH",
            "orders_20260131,orders,DAY",
            "orders_2026_01_31,orders,DAY",
            "dwd_cs_bond_implied_rating_p0,dwd_cs_bond_implied_rating,PARTITION",
            "quality_basic_w101,quality_basic,PARTITION",
            "dws_fund_performance_p2026,dws_fund_performance,PARTITION"
    })
    void classifiesSupportedSuffixes(
            String physicalName,
            String logicalName,
            InfrastructureShardPattern pattern) {
        LogicalTableNameClassifier.Match result =
                classifier.classify(physicalName);

        assertTrue(result.isCandidate());
        assertEquals(logicalName, result.getLogicalName());
        assertEquals(pattern, result.getPattern());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "report2",
            "01_audit_result",
            "01_audit_result_00",
            "orders_a8f2",
            "orders_202613",
            "orders_20260230",
            "orders",
            "tb_penghai_test_user1",
            "dwd_cs_bond_implied_rating_P0"
    })
    void keepsAmbiguousNamesPhysical(String physicalName) {
        LogicalTableNameClassifier.Match result =
                classifier.classify(physicalName);

        assertFalse(result.isCandidate());
        assertEquals(physicalName, result.getLogicalName());
        assertEquals(InfrastructureShardPattern.PHYSICAL_ONLY, result.getPattern());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" orders_00", "orders_00 ", "orders_\n00"})
    void rejectsUnsafeNames(String physicalName) {
        assertThrows(IllegalArgumentException.class,
                () -> classifier.classify(physicalName));
    }

    @Test
    void matchStringNeverExposesThePhysicalTableName() {
        LogicalTableNameClassifier.Match result =
                classifier.classify("sensitive_orders_00");

        assertFalse(result.toString().contains("sensitive_orders_00"));
    }

    @Test
    void classifiesTopicNamesWithDashDotSeparatorsAndDigitHeads() {
        LogicalTableNameClassifier.Match month = classifier.classifyTopicName(
                "bond_price_mix_trade_flow_2023_03");
        assertTrue(month.isCandidate());
        assertEquals("bond_price_mix_trade_flow", month.getLogicalName());
        assertEquals(InfrastructureShardPattern.MONTH, month.getPattern());

        LogicalTableNameClassifier.Match dash = classifier.classifyTopicName(
                "bond_price_consumer_group-bond_price_mix_trade_flow_2023_03");
        assertTrue(dash.isCandidate());
        assertEquals("bond_price_consumer_group-bond_price_mix_trade_flow",
                dash.getLogicalName());

        LogicalTableNameClassifier.Match dot = classifier.classifyTopicName(
                "app.trade.flow_2023_01");
        assertTrue(dot.isCandidate());
        assertEquals("app.trade.flow", dot.getLogicalName());

        LogicalTableNameClassifier.Match digitHead =
                classifier.classifyTopicName("01_audit_result_00");
        assertTrue(digitHead.isCandidate());
        assertEquals("01_audit_result", digitHead.getLogicalName());

        LogicalTableNameClassifier.Match slot =
                classifier.classifyTopicName("trade_flow_7");
        assertTrue(slot.isCandidate());
        assertEquals(InfrastructureShardPattern.NUMERIC_SLOT, slot.getPattern());

        assertFalse(classifier.classifyTopicName("%RETRY%GID_order").isCandidate());
        assertFalse(classifier.classifyTopicName("Order.Events").isCandidate());
    }

    @Test
    void tableClassifyKeepsRejectingDashDotDigitHeadBases() {
        LogicalTableNameClassifier.Match dash = classifier.classify(
                "bond_price_consumer_group-bond_price_mix_trade_flow_2023_03");
        assertFalse(dash.isCandidate());

        LogicalTableNameClassifier.Match digitHead =
                classifier.classify("01_audit_result_00");
        assertFalse(digitHead.isCandidate());
    }
}
