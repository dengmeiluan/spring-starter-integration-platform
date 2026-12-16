package io.github.dengmeiluan.infra.mapper;

import io.github.dengmeiluan.infra.entity.InfrastructurePlatformLink;
import org.apache.ibatis.annotations.Param;

import java.util.List;

public interface InfrastructurePlatformLinkMapper {

    List<InfrastructurePlatformLink> selectAllActive();

    InfrastructurePlatformLink selectActiveById(@Param("id") Long id);

    int insert(@Param("link") InfrastructurePlatformLink link);

    int updateActive(@Param("link") InfrastructurePlatformLink link);

    int logicalDelete(@Param("id") Long id, @Param("updatedBy") String updatedBy);
}
