package io.github.dengmeiluan.infra.mapper;

import io.github.dengmeiluan.infra.entity.InfraConnectionPermissionProof;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface InfrastructureConnectionPermissionProofMapper {

    int upsertProof(@Param("proof") InfraConnectionPermissionProof proof);

    InfraConnectionPermissionProof selectByConnectionAndDomain(
            @Param("connectionId") String connectionId,
            @Param("credentialDomain") String credentialDomain);

    List<InfraConnectionPermissionProof> selectByConnectionIds(
            @Param("connectionIds") List<String> connectionIds);

    int deleteExpiredBefore(@Param("cutoff") LocalDateTime cutoff);
}
