package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigSnapshotStore;
import io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InfraUnifiedSearchConfigProjectionTest {

    @Test
    void writesOnlyMaskedConfigSnapshotFieldsIntoUnifiedSearchDocument() {
        InfrastructureUnifiedSearchDocMapper mapper = mock(InfrastructureUnifiedSearchDocMapper.class);
        InfraUnifiedSearchDocMaintainer maintainer = maintainer(mapper);
        InfrastructureConfigSnapshotStore.SnapshotRow row =
                InfrastructureConfigSnapshotStore.SnapshotRow.of(
                        "ns-qa", "qa", "DEFAULT_GROUP", "orders.yml", "yaml", "md5-1",
                        "spring.datasource.password=******\nspring.datasource.host=db.qa.internal",
                        Collections.emptyList(), "db.qa.internal:5432", 1L);

        assertTrue(maintainer.refreshConfigDocsQuietly(Collections.singletonList(row)));

        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<List<InfrastructureUnifiedSearchDoc>> docs =
                org.mockito.ArgumentCaptor.forClass(List.class);
        verify(mapper).upsertBatch(docs.capture());
        InfrastructureUnifiedSearchDoc doc = docs.getValue().get(0);
        assertEquals("CONFIG", doc.getObjectType());
        assertEquals("ns-qa|DEFAULT_GROUP|orders.yml", doc.getObjectKey());
        assertEquals("orders.yml", doc.getTitle());
        assertEquals("ns-qa / DEFAULT_GROUP", doc.getSubtitle());
        assertEquals("qa", doc.getEnvironment());
        assertTrue(doc.getSearchText().contains("db.qa.internal:5432"));
        assertTrue(doc.getSearchText().contains("password=******"));
        assertFalse(doc.getSearchText().contains("md5-1"));
        assertFalse(doc.getSearchText().contains("real-password"));
    }

    @Test
    void deletesRemovedConfigDocumentsInBatchesAndBackfillsOnlyAnEmptyPartition() {
        InfrastructureUnifiedSearchDocMapper mapper = mock(InfrastructureUnifiedSearchDocMapper.class);
        InfraUnifiedSearchDocMaintainer maintainer = maintainer(mapper);
        when(mapper.countByObjectType("CONFIG")).thenReturn(0L);

        assertTrue(maintainer.deleteConfigDocsQuietly(Arrays.asList("ns|g|old.yml")));
        assertTrue(maintainer.backfillConfigDocsIfEmptyQuietly());

        verify(mapper).deleteByObjectKeys("CONFIG", Collections.singletonList("ns|g|old.yml"));
        verify(mapper).rebuildConfigDocsFromSnapshots();
        verify(mapper).countByObjectType("CONFIG");
    }

    @Test
    void startupBackfillLeavesAnExistingConfigPartitionUntouched() {
        InfrastructureUnifiedSearchDocMapper mapper = mock(InfrastructureUnifiedSearchDocMapper.class);
        when(mapper.countByObjectType("CONFIG")).thenReturn(2L);
        InfraUnifiedSearchDocMaintainer maintainer = maintainer(mapper);

        assertFalse(maintainer.backfillConfigDocsIfEmptyQuietly());

        verify(mapper).countByObjectType("CONFIG");
        verify(mapper, org.mockito.Mockito.never()).rebuildConfigDocsFromSnapshots();
        verify(mapper, org.mockito.Mockito.never()).upsertBatch(anyList());
    }

    private static InfraUnifiedSearchDocMaintainer maintainer(
            InfrastructureUnifiedSearchDocMapper mapper) {
        PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(org.mockito.ArgumentMatchers.any(TransactionDefinition.class)))
                .thenReturn(new SimpleTransactionStatus());
        return new InfraUnifiedSearchDocMaintainer(mapper,
                new TransactionTemplate(transactionManager));
    }
}
