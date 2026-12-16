package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionResourceLocationProjection;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSnapshotRecord;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionSnapshotMapper;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourcesVO;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InfrastructureConnectionRelationLimitedTest {

    @Test
    void relatedResourcesPagePushesDownLimitAndUsesFastCountWhenTruncated() {
        InfrastructureConnectionSnapshotMapper mapper = mock(InfrastructureConnectionSnapshotMapper.class);
        InfrastructureSecurityContext security = mock(InfrastructureSecurityContext.class);
        InfrastructureCatalogRuntime runtime = mock(InfrastructureCatalogRuntime.class);
        when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.REAL);

        InfrastructureConnectionSnapshotRecord rec = new InfrastructureConnectionSnapshotRecord();
        rec.setConnectionId("conn-40k");
        when(mapper.selectPublishedRecordByConnectionId("conn-40k")).thenReturn(rec);

        List<InfrastructureConnectionResourceLocationProjection> limitedRows = new ArrayList<>();
        for (int i = 1; i <= 11; i++) {
            InfrastructureConnectionResourceLocationProjection row =
                    new InfrastructureConnectionResourceLocationProjection();
            row.setResourceKey("rk-" + i);
            row.setResourceName("tbl_" + i);
            row.setProductType("MYSQL");
            row.setEnvironment("prod");
            limitedRows.add(row);
        }
        when(mapper.selectResourceLocationsByConnectionIdLimited("REAL", "conn-40k", 11))
                .thenReturn(limitedRows);
        when(mapper.countDistinctResourcesByConnectionId("REAL", "conn-40k"))
                .thenReturn(40795L);

        InfrastructureConnectionRelationService service =
                new InfrastructureConnectionRelationService(mapper, security, runtime);
        InfrastructureConnectionRelatedResourcesVO vo =
                service.relatedResourcesPage("conn-40k", 10, true);

        assertEquals(40795, vo.getTotal());
        assertTrue(vo.isTruncated());
        assertEquals(10, vo.getRows().size());
        verify(mapper).selectResourceLocationsByConnectionIdLimited("REAL", "conn-40k", 11);
        verify(mapper).countDistinctResourcesByConnectionId("REAL", "conn-40k");
    }
}
