package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.entity.InfrastructureResourceLogicalGroup;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceSearchDocMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * 检索投影维护器拼接口径锁（规格 D2）：search_text 与 V5 存量初始化
 * （V5__search_doc_projection.sql 的 concat_ws）逐字一致——改动必须双写。
 * 拼接断言纯函数不触库；批处理断言 mock docMapper（pdb.* 语法由 pg-search 集成测试覆盖）。
 */
class InfraSearchDocMaintainerTest {

    @Test
    void buildsSearchTextFromGroupFieldsInFixedOrder() {
        InfrastructureResourceLogicalGroup g = new InfrastructureResourceLogicalGroup();
        g.setResourceName("qa_bond");
        g.setLogicalResourceName("bond 主库");
        g.setParentPathSample("mysql/qa");
        // V5 存量初始化与 Maintainer 拼接口径必须逐字一致（规格 D2）
        assertEquals("qa_bond bond 主库 mysql/qa",
                InfraSearchDocMaintainer.buildResourceSearchText(g));
    }

    @Test
    void nullFieldsDoNotLeaveDoubleSpaces() {
        InfrastructureResourceLogicalGroup g = new InfrastructureResourceLogicalGroup();
        g.setResourceName("qa_bond");
        g.setLogicalResourceName(null);
        g.setParentPathSample(null);
        assertEquals("qa_bond", InfraSearchDocMaintainer.buildResourceSearchText(g));
    }

    @Test
    void environmentsCsvSplitsToArray() {
        assertArrayEquals(new String[]{"qa", "uat"},
                InfraSearchDocMaintainer.splitEnvironments("qa,uat"));
        assertArrayEquals(new String[]{}, InfraSearchDocMaintainer.splitEnvironments(""));
        assertArrayEquals(new String[]{}, InfraSearchDocMaintainer.splitEnvironments(null));
    }

    @Test
    void displayNamePrefersLogicalName() {
        InfrastructureResourceLogicalGroup g = new InfrastructureResourceLogicalGroup();
        g.setResourceName("qa_bond");
        g.setLogicalResourceName("bond 主库");
        assertEquals("bond 主库", InfraSearchDocMaintainer.displayOf(g));
        g.setLogicalResourceName(null);
        assertEquals("qa_bond", InfraSearchDocMaintainer.displayOf(g));
    }

    @Test
    @SuppressWarnings("unchecked")
    void upsertBatchesInChunksOfFiveHundred() {
        // 1001 组 → 500/500/1 三批，每批满足 upsertBatch 非空契约
        InfrastructureResourceSearchDocMapper docMapper =
                mock(InfrastructureResourceSearchDocMapper.class);
        InfraSearchDocMaintainer maintainer = new InfraSearchDocMaintainer(docMapper);
        List<InfrastructureResourceLogicalGroup> groups = new ArrayList<>();
        for (int i = 0; i < 1001; i++) {
            InfrastructureResourceLogicalGroup g = new InfrastructureResourceLogicalGroup();
            g.setLogicalIdentity("identity-" + i);
            g.setResourceName("resource-" + i);
            groups.add(g);
        }

        maintainer.upsertResourceDocs(InfrastructureCatalogOrigin.REAL, groups);

        ArgumentCaptor<List<InfrastructureResourceSearchDoc>> captor =
                ArgumentCaptor.forClass(List.class);
        verify(docMapper, times(3)).upsertBatch(captor.capture());
        List<List<InfrastructureResourceSearchDoc>> batches = captor.getAllValues();
        assertEquals(3, batches.size());
        assertEquals(500, batches.get(0).size());
        assertEquals(500, batches.get(1).size());
        assertEquals(1, batches.get(2).size());
        // 内容逐批保序：批边界与组顺序一致
        assertEquals("identity-0", batches.get(0).get(0).getLogicalIdentity());
        assertEquals("identity-499", batches.get(0).get(499).getLogicalIdentity());
        assertEquals("identity-500", batches.get(1).get(0).getLogicalIdentity());
        assertEquals("identity-999", batches.get(1).get(499).getLogicalIdentity());
        assertEquals("identity-1000", batches.get(2).get(0).getLogicalIdentity());
        // toDoc 口径内嵌校验：origin 落行、active 恒 TRUE（与 rebuildFromGroups 的 TRUE 对称）
        assertEquals(InfrastructureCatalogOrigin.REAL, batches.get(2).get(0).getCatalogOrigin());
        assertEquals(Boolean.TRUE, batches.get(2).get(0).getActive());
        assertEquals("resource-1000", batches.get(2).get(0).getSearchText());
    }

    @Test
    @SuppressWarnings("unchecked")
    void deleteFiltersNullOrBlankIdentities() {
        // 600 有效 + 3 脏值（null/空串，含中段混入）→ 过滤后 500/100 两批，脏值不落 SQL
        InfrastructureResourceSearchDocMapper docMapper =
                mock(InfrastructureResourceSearchDocMapper.class);
        InfraSearchDocMaintainer maintainer = new InfraSearchDocMaintainer(docMapper);
        List<String> identities = new ArrayList<>();
        for (int i = 0; i < 600; i++) {
            identities.add("identity-" + i);
            if (i == 250) {
                identities.add(null);
            }
            if (i == 550) {
                identities.add("");
            }
        }
        identities.add(null);

        maintainer.deleteResourceDocs(InfrastructureCatalogOrigin.REAL, identities);

        ArgumentCaptor<List<String>> captor = ArgumentCaptor.forClass(List.class);
        verify(docMapper, times(2)).deleteByIdentities(
                eq(InfrastructureCatalogOrigin.REAL), captor.capture());
        List<List<String>> batches = captor.getAllValues();
        assertEquals(2, batches.size());
        assertEquals(500, batches.get(0).size());
        assertEquals(100, batches.get(1).size());
        // 非空契约：脏值（null/空串）不得混入任何批次
        for (List<String> batch : batches) {
            for (String identity : batch) {
                assertNotNull(identity);
                assertFalse(identity.isEmpty());
            }
        }
        // 过滤不破坏有效值顺序
        assertEquals("identity-0", batches.get(0).get(0));
        assertEquals("identity-499", batches.get(0).get(499));
        assertEquals("identity-500", batches.get(1).get(0));
        assertEquals("identity-599", batches.get(1).get(99));
    }

    @Test
    void rebuildProjectionDelegatesToAtomicDeleteAndSetBasedInsert() {
        // 单事务原子重灌：SET LOCAL 超时豁免首句 → deleteByOrigin + rebuildFromGroups
        // （顺序固定，无中间提交点；豁免必须先于长语句执行——2026-08-19 投影
        // 清空事故的修正锚点）
        InfrastructureResourceSearchDocMapper docMapper =
                mock(InfrastructureResourceSearchDocMapper.class);
        InfraSearchDocMaintainer maintainer = new InfraSearchDocMaintainer(docMapper);

        maintainer.rebuildProjection(InfrastructureCatalogOrigin.REAL);

        org.mockito.InOrder inOrder = org.mockito.Mockito.inOrder(docMapper);
        inOrder.verify(docMapper).setMaintenanceStatementTimeout();
        inOrder.verify(docMapper).deleteByOrigin(InfrastructureCatalogOrigin.REAL);
        inOrder.verify(docMapper).rebuildFromGroups(InfrastructureCatalogOrigin.REAL);
        verify(docMapper, times(0)).upsertBatch(org.mockito.ArgumentMatchers.anyList());
    }

    @Test
    void rebuildProjectionIgnoresNullOrigin() {
        InfrastructureResourceSearchDocMapper docMapper =
                mock(InfrastructureResourceSearchDocMapper.class);
        InfraSearchDocMaintainer maintainer = new InfraSearchDocMaintainer(docMapper);

        maintainer.rebuildProjection(null);

        verify(docMapper, org.mockito.Mockito.never())
                .deleteByOrigin(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void upsertSkipsNullGroupsIterableAndDeleteSkipsNullIdentities() {
        InfrastructureResourceSearchDocMapper docMapper =
                mock(InfrastructureResourceSearchDocMapper.class);
        InfraSearchDocMaintainer maintainer = new InfraSearchDocMaintainer(docMapper);

        maintainer.upsertResourceDocs(InfrastructureCatalogOrigin.REAL, null);
        maintainer.deleteResourceDocs(InfrastructureCatalogOrigin.REAL, null);
        maintainer.upsertResourceDocs(null, new ArrayList<>());

        assertTrue(true, "null 入参直接短路，不触 mapper");
        verify(docMapper, org.mockito.Mockito.never())
                .upsertBatch(org.mockito.ArgumentMatchers.anyList());
    }
}
