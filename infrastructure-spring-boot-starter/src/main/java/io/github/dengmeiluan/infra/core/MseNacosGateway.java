package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.model.MseCluster;
import io.github.dengmeiluan.infra.model.MseNamespace;
import io.github.dengmeiluan.infra.model.NacosConfigMetadata;
import io.github.dengmeiluan.infra.security.AliyunCredentialDomain;

import java.util.List;

public interface MseNacosGateway {

    List<MseCluster> listClusters(
            AliyunCredentialDomain domain, String regionId, int pageNum, int pageSize);

    List<MseNamespace> listNamespaces(
            AliyunCredentialDomain domain, String regionId, String instanceId);

    List<NacosConfigMetadata> listConfigs(
                                          AliyunCredentialDomain domain,
                                          String regionId, String instanceId,
                                          String namespaceId, String group,
                                          int pageNum, int pageSize);

    String getConfigContent(AliyunCredentialDomain domain,
                            String regionId, String instanceId, String namespaceId,
                            String group, String dataId);
}
