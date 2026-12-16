package io.github.dengmeiluan.infra.configcenter;

import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.config.InfrastructureConfigCenterProperties;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.MseNacosGateway;
import io.github.dengmeiluan.infra.core.NacosDataPlaneClient;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigDiffVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigHistoryDiffVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 任意两历史版本互 diff（2026-11-22 回滚安全链最后一块）的行为锁：
 * <ul>
 *   <li>两版差异行：行级 diff 段（kind/leftNumber/rightNumber/left/right）与计数、
 *       两版 md5（对参与比对的出参内容计算）与 sizeBytes；</li>
 *   <li>同版（同内容）零差异：identical=true、差异计数全 0、两侧 md5 相等；</li>
 *   <li>{@code current} 哨兵：一侧走当前版读链（getConfig），一侧走历史读链；</li>
 *   <li><b>脱敏取舍（定案）</b>：两侧同链脱敏后比对——生产命名空间两版口令不同但都打码
 *       成 {@code ******} 时 identical=true（比对口径如实的打码后结果），VO 必须
 *       masked=true 且 honestNote 非空说明真实差异可能被掩盖，<b>不得伪造</b>；</li>
 *   <li>非法 nid（非正整数且非哨兵）→ BizException（REST→400）；
 *       HISTORY_NOT_AVAILABLE / NAMESPACE_NOT_VISIBLE 沿用既有读链语义。</li>
 * </ul>
 * 数据面在服务测试里一律 mock（判例同 ConfigCenterRollbackTest / ConfigCenterReadTests）。
 */
class ConfigCenterHistoryDiffTest {

    private static final long FROM_NID = 101L;
    private static final long TO_NID = 102L;

    private MseNacosGateway gateway;
    private NacosDataPlaneClient client;
    private InfrastructureConfigCenterProperties props;
    private DefaultInfrastructureConfigCenterService service;

    @BeforeEach
    void setUp() {
        gateway = mock(MseNacosGateway.class);
        client = mock(NacosDataPlaneClient.class);
        props = new InfrastructureConfigCenterProperties();
        props.setEnabled(true);
        props.setScope(InfrastructureConfigCenterProperties.ConfigCenterScope.REGISTERED);
        props.setNamespaces(Collections.singletonList(ns("n-qa", "qa")));
        InfrastructureModuleProperties module = new InfrastructureModuleProperties();
        module.setNacosDataPlaneInstances(instances("qa"));
        service = new DefaultInfrastructureConfigCenterService(props, module, gateway, client);
    }

    @Test
    void twoHistoryVersionsDiffCarriesLinesCountsAndPerSideMd5() {
        when(client.getConfigHistoryContent(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq(FROM_NID)))
                .thenReturn("k=v1\ncommon=1\n");
        when(client.getConfigHistoryContent(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq(TO_NID)))
                .thenReturn("k=v2\ncommon=1\nnew=3\n");

        InfrastructureConfigHistoryDiffVO result = service.diffHistory(
                "n-qa", null, "app.properties", "101", "102");

        assertEquals("n-qa", result.getNamespaceId());
        assertEquals("DEFAULT_GROUP", result.getGroup(), "空分组归一为 DEFAULT_GROUP（与 getConfig 同口径）");
        assertEquals("app.properties", result.getDataId());
        assertEquals("101", result.getFromNid(), "fromNid 归一回显（数字串）");
        assertEquals("102", result.getToNid());
        assertEquals(DefaultInfrastructureConfigCenterService.md5Hex("k=v1\ncommon=1\n"),
                result.getFromMd5(), "fromMd5 对参与比对的出参内容计算（取码通道同算法）");
        assertEquals(DefaultInfrastructureConfigCenterService.md5Hex("k=v2\ncommon=1\nnew=3\n"),
                result.getToMd5());
        assertEquals("k=v1\ncommon=1\n".length(), result.getFromSizeBytes());
        assertFalse(result.isIdentical());
        assertFalse(result.isMasked(), "非生产环境不脱敏（与 getConfig 同口径）");
        assertNull(result.getHonestNote(), "未脱敏时 honestNote 为 null——没有需要说明的边界");

        InfrastructureConfigDiffVO.DiffLineVO changed = findLine(result, "k=v1", "k=v2");
        assertNotNull(changed, "k=v1→k=v2 应并排成一行 CHANGED");
        assertEquals("CHANGED", changed.getKind());
        assertEquals(1, changed.getLeftNumber());
        assertEquals(1, changed.getRightNumber());
        assertNotNull(findLine(result, null, "new=3"));
        assertEquals(1, result.getAddedLines());
        assertEquals(0, result.getRemovedLines());
        assertEquals(1, result.getChangedLines());
    }

    @Test
    void sameContentVersionsReportIdenticalWithZeroDiffsAndEqualMd5s() {
        when(client.getConfigHistoryContent(any(), anyString(), anyString(), eq("n-qa"),
                anyString(), eq("app.properties"), anyLong())).thenReturn("k=v\n");

        InfrastructureConfigHistoryDiffVO result = service.diffHistory(
                "n-qa", "DEFAULT_GROUP", "app.properties", "101", "102");

        assertTrue(result.isIdentical(), "两版内容一致 → identical=true（真比过，不是没比）");
        assertEquals(0, result.getAddedLines());
        assertEquals(0, result.getRemovedLines());
        assertEquals(0, result.getChangedLines());
        assertEquals(result.getFromMd5(), result.getToMd5(), "identical=true 时两版 md5 必相等");
        // "k=v\n" 拆两行（末尾换行产生一个空行）——SAME 行保留（并排展示需要行号连续的上下文）
        assertEquals(2, result.getLines().size());
        assertEquals("SAME", result.getLines().get(0).getKind());
        assertEquals("SAME", result.getLines().get(1).getKind());
    }

    @Test
    void currentSentinelComparesLiveConfigAgainstHistoryVersion() {
        // 回滚安全链主形态：diff(current, 目标 nid) = 这次回滚会改掉的全部内容
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("k=v2\n");
        when(client.getConfigHistoryContent(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq(TO_NID))).thenReturn("k=v\n");

        InfrastructureConfigHistoryDiffVO result = service.diffHistory(
                "n-qa", null, "app.properties", "current", "102");

        assertEquals("current", result.getFromNid(), "哨兵原样回显（调用方对账「比的是哪两版」）");
        assertEquals(DefaultInfrastructureConfigCenterService.md5Hex("k=v2\n"), result.getFromMd5(),
                "from 侧走当前版读链（getConfig）");
        assertEquals(DefaultInfrastructureConfigCenterService.md5Hex("k=v\n"), result.getToMd5());
        assertEquals(1, result.getChangedLines());
        assertNotNull(findLine(result, "k=v2", "k=v"));
    }

    @Test
    void productionMaskingProducesHonestNoteInsteadOfFabricatingNoDiff() {
        setUpProduction();
        // 两版口令真实不同（old-secret / new-secret），同链脱敏后都打码成 ******
        when(client.getConfigHistoryContent(any(), anyString(), anyString(), eq("n-prd"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq(FROM_NID)))
                .thenReturn("password=old-secret\nk=1\n");
        when(client.getConfigHistoryContent(any(), anyString(), anyString(), eq("n-prd"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq(TO_NID)))
                .thenReturn("password=new-secret\nk=1\n");

        InfrastructureConfigHistoryDiffVO result = service.diffHistory(
                "n-prd", "DEFAULT_GROUP", "app.properties", "101", "102");

        assertTrue(result.isMasked(), "生产命名空间两侧同链脱敏");
        assertTrue(result.isIdentical(), "打码后内容一致——identical 是「打码口径」的真值");
        assertNotNull(result.getHonestNote(), "脱敏会污染 diff 结果时必须带 honestNote 说明，不得伪造");
        assertTrue(result.getHonestNote().contains("真实差异"),
                "honestNote 要说清「真实差异可能被掩盖」，实际=" + result.getHonestNote());
        // 打码不外泄：两侧口令原值绝不出现在出参里
        for (InfrastructureConfigDiffVO.DiffLineVO line : result.getLines()) {
            assertFalse(String.valueOf(line.getLeft()).contains("old-secret"));
            assertFalse(String.valueOf(line.getRight()).contains("new-secret"));
        }
        // 而脱敏关闭时（宿主显式决策），同一对内容必须报出真实差异
        props.setMaskAllSecrets(false);
        props.setMaskProductionSecrets(false);
        InfrastructureConfigHistoryDiffVO raw = service.diffHistory(
                "n-prd", "DEFAULT_GROUP", "app.properties", "101", "102");
        assertFalse(raw.isIdentical());
        assertFalse(raw.isMasked());
        assertNull(raw.getHonestNote());
        assertEquals(1, raw.getChangedLines());
        assertNotNull(findLine(raw, "password=old-secret", "password=new-secret"));
    }

    @Test
    void truncationIsFlaggedWhenEitherSideExceedsMaxContentChars() {
        props.setMaxContentChars(5);
        when(client.getConfigHistoryContent(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq(FROM_NID)))
                .thenReturn("k=v1\ncommon=1\n");
        when(client.getConfigHistoryContent(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq(TO_NID)))
                .thenReturn("k=v1\ncommon=2\n");

        InfrastructureConfigHistoryDiffVO result = service.diffHistory(
                "n-qa", "DEFAULT_GROUP", "app.properties", "101", "102");

        assertTrue(result.isTruncated(), "任一侧被截断 → 比对只是「已取到的部分」，必须标注");
        assertEquals(5, result.getFromSizeBytes(), "sizeBytes=参与比对内容（截断后）的长度");
    }

    @Test
    void illegalNidsAreRejectedAsBadRequest() {
        for (String bad : new String[]{"abc", "0", "-5", "1.5", null, " "}) {
            assertThrows(BizException.class,
                    () -> service.diffHistory("n-qa", "DEFAULT_GROUP", "app.properties", bad, "102"),
                    "fromNid=" + bad + " 应按参数错 400");
            assertThrows(BizException.class,
                    () -> service.diffHistory("n-qa", "DEFAULT_GROUP", "app.properties", "101", bad),
                    "toNid=" + bad + " 应按参数错 400");
        }
        verifyNoInteractions(client);
    }

    @Test
    void historyNotAvailableAndInvisibleNamespaceKeepTheirChainSemantics() {
        // 历史能力缺失：与 /history、/history-content 同语义（REST→409），绝不伪装成「零差异」
        when(client.getConfigHistoryContent(any(), anyString(), anyString(), eq("n-qa"),
                anyString(), anyString(), anyLong()))
                .thenThrow(new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.HISTORY_NOT_AVAILABLE));
        InfrastructureConfigCenterException unavailable = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.diffHistory("n-qa", "DEFAULT_GROUP", "app.properties", "101", "102"));
        assertEquals(InfrastructureConfigCenterErrorCode.HISTORY_NOT_AVAILABLE,
                unavailable.getErrorCode());

        // 命名空间可见性守卫同链（requireVisibleNamespace 在任何数据面调用之前）
        InfrastructureConfigCenterException invisible = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.diffHistory("n-unknown", "DEFAULT_GROUP", "app.properties", "101", "102"));
        assertEquals(InfrastructureConfigCenterErrorCode.NAMESPACE_NOT_VISIBLE,
                invisible.getErrorCode());
    }

    // ── 夹具 ──────────────────────────────────────────────────────────────

    private static InfrastructureConfigDiffVO.DiffLineVO findLine(
            InfrastructureConfigHistoryDiffVO result, String left, String right) {
        for (InfrastructureConfigDiffVO.DiffLineVO line : result.getLines()) {
            boolean leftMatches = left == null ? line.getLeft() == null : left.equals(line.getLeft());
            boolean rightMatches = right == null ? line.getRight() == null : right.equals(line.getRight());
            if (leftMatches && rightMatches) {
                return line;
            }
        }
        return null;
    }

    private void setUpProduction() {
        props.setNamespaces(Collections.singletonList(ns("n-prd", "prod")));
        InfrastructureModuleProperties module = new InfrastructureModuleProperties();
        module.setNacosDataPlaneInstances(instances("prod"));
        service = new DefaultInfrastructureConfigCenterService(props, module, gateway, client);
    }

    private static InfrastructureConfigCenterProperties.Namespace ns(
            String namespaceId, String environment) {
        InfrastructureConfigCenterProperties.Namespace namespace =
                new InfrastructureConfigCenterProperties.Namespace();
        namespace.setNamespaceId(namespaceId);
        namespace.setNamespaceName(environment);
        namespace.setEnvironment(environment);
        return namespace;
    }

    private static Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> instances(
            String environment) {
        InfrastructureModuleProperties.NacosDataPlaneInstance instance =
                new InfrastructureModuleProperties.NacosDataPlaneInstance();
        instance.setEnabled(true);
        instance.setEnvironment(environment);
        instance.setInstanceId("mse-1");
        instance.setRegionId("cn-hangzhou");
        instance.setServerAddress("mse-" + environment + ".example.com:8848");
        Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> map =
                new LinkedHashMap<String, InfrastructureModuleProperties.NacosDataPlaneInstance>();
        map.put(environment, instance);
        return map;
    }
}
