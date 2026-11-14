package io.github.dengmeiluan.infra.mapper;

import io.github.dengmeiluan.infra.entity.InfrastructureConnectionVerificationAudit;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface InfrastructureConnectionVerificationAuditMapper {

    int insert(@Param("record") InfrastructureConnectionVerificationAudit record);

    InfrastructureConnectionVerificationAudit selectLatestReusable(
            @Param("sourceKey") String sourceKey,
            @Param("targetFingerprint") String targetFingerprint,
            @Param("now") LocalDateTime now);

    List<InfrastructureConnectionVerificationAudit> selectHistory(
            @Param("sourceKey") String sourceKey,
            @Param("limit") int limit);

    List<InfrastructureConnectionVerificationAudit> selectTrend(
            @Param("sourceKey") String sourceKey,
            @Param("since") LocalDateTime since);

    int deleteExpired(@Param("before") LocalDateTime before, @Param("limit") int limit);
}
