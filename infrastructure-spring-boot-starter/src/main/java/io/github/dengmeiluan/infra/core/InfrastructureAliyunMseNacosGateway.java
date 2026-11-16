package io.github.dengmeiluan.infra.core;

import com.aliyun.mse20190531.Client;
import com.aliyun.mse20190531.models.GetNacosConfigRequest;
import com.aliyun.mse20190531.models.GetNacosConfigResponse;
import com.aliyun.mse20190531.models.GetNacosConfigResponseBody;
import com.aliyun.mse20190531.models.ListClustersRequest;
import com.aliyun.mse20190531.models.ListClustersResponse;
import com.aliyun.mse20190531.models.ListClustersResponseBody;
import com.aliyun.mse20190531.models.ListEngineNamespacesRequest;
import com.aliyun.mse20190531.models.ListEngineNamespacesResponse;
import com.aliyun.mse20190531.models.ListEngineNamespacesResponseBody;
import com.aliyun.mse20190531.models.ListNacosConfigsRequest;
import com.aliyun.mse20190531.models.ListNacosConfigsResponse;
import com.aliyun.mse20190531.models.ListNacosConfigsResponseBody;
import com.aliyun.tea.TeaException;
import com.aliyun.teaopenapi.models.Config;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.model.MseCluster;
import io.github.dengmeiluan.infra.model.MseNamespace;
import io.github.dengmeiluan.infra.model.NacosConfigMetadata;
import io.github.dengmeiluan.infra.security.AliyunCredentialDomain;
import io.github.dengmeiluan.infra.security.InfrastructureAliyunCredentialProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Component
public class InfrastructureAliyunMseNacosGateway implements MseNacosGateway {
    private static final String READ_FAILURE_MESSAGE = "读取 MSE/Nacos 失败";
    private static final String DIAGNOSTIC_UNAVAILABLE = "unavailable";
    private static final Pattern SAFE_DIAGNOSTIC_VALUE =
            Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$");
    private static final Logger log = LoggerFactory.getLogger(InfrastructureAliyunMseNacosGateway.class);

    private final InfrastructureModuleProperties properties;
    private final InfrastructureAliyunCredentialProvider credentialProvider;
    private final ClientFactory clientFactory;
    private final Map<ClientKey, Client> clients = new ConcurrentHashMap<>();
    private final Map<ClientKey, Object> clientLocks = new ConcurrentHashMap<>();

    @Autowired
    public InfrastructureAliyunMseNacosGateway(
            InfrastructureModuleProperties properties,
            InfrastructureAliyunCredentialProvider credentialProvider) {
        this.properties = properties;
        this.credentialProvider = credentialProvider;
        this.clientFactory = this::createClient;
    }

    InfrastructureAliyunMseNacosGateway(InfrastructureModuleProperties properties, ClientFactory clientFactory) {
        this.properties = properties;
        this.credentialProvider = null;
        this.clientFactory = clientFactory;
    }

    @Override
    public List<MseCluster> listClusters(
            AliyunCredentialDomain domain,
            String regionId,
            int pageNum,
            int pageSize) {
        return invoke(domain, "listClusters", regionId, null, client -> {
            ListClustersResponseBody body = requireSuccessful(client.listClusters(new ListClustersRequest()
                        .setRegionId(regionId)
                        .setPageNum(pageNum)
                        .setPageSize(pageSize)));
            if (body.getData() == null) {
                return Collections.emptyList();
            }
            return body.getData().stream()
                .map(cluster -> new MseCluster(
                        cluster.getInstanceId(), cluster.getClusterName(), regionId))
                .collect(Collectors.toList());
        });
    }

    @Override
    public List<MseNamespace> listNamespaces(
            AliyunCredentialDomain domain, String regionId, String instanceId) {
        return invoke(domain, "listNamespaces", regionId, instanceId, client -> {
            ListEngineNamespacesResponseBody body = requireSuccessful(
                    client.listEngineNamespaces(new ListEngineNamespacesRequest()
                            .setInstanceId(instanceId)));
            if (body.getData() == null) {
                return Collections.emptyList();
            }
            return body.getData().stream()
                .map(namespace -> new MseNamespace(
                        namespace.getNamespace(), namespace.getNamespaceShowName()))
                .collect(Collectors.toList());
        });
    }

    @Override
    public List<NacosConfigMetadata> listConfigs(
                                                 AliyunCredentialDomain domain,
                                                 String regionId, String instanceId,
                                                 String namespaceId, String group,
                                                 int pageNum, int pageSize) {
        return invoke(domain, "listConfigs", regionId, instanceId, client -> {
            ListNacosConfigsResponseBody body = requireSuccessful(client.listNacosConfigs(new ListNacosConfigsRequest()
                        .setRegionId(regionId)
                        .setInstanceId(instanceId)
                        .setNamespaceId(namespaceId)
                        .setGroup(group)
                        .setPageNum(pageNum)
                        .setPageSize(pageSize)));
            if (body.getConfigurations() == null) {
                return Collections.emptyList();
            }
            return body.getConfigurations().stream()
                .map(config -> new NacosConfigMetadata(
                        config.getDataId(), config.getGroup(), formatOf(config.getDataId())))
                .collect(Collectors.toList());
        });
    }

    @Override
    public String getConfigContent(AliyunCredentialDomain domain,
                                   String regionId, String instanceId, String namespaceId,
                                   String group, String dataId) {
        return invoke(domain, "getConfigContent", regionId, instanceId, client -> {
            GetNacosConfigResponseBody body = requireSuccessful(client.getNacosConfig(new GetNacosConfigRequest()
                        .setInstanceId(instanceId)
                        .setNamespaceId(namespaceId)
                        .setGroup(group)
                        .setDataId(dataId)));
            if (body.getConfiguration() == null) {
                throw new GatewayResponseException(body.getRequestId());
            }
            return body.getConfiguration().getContent();
        });
    }

    private ListClustersResponseBody requireSuccessful(ListClustersResponse response) {
        ListClustersResponseBody body = response == null ? null : response.getBody();
        if (body == null || !Boolean.TRUE.equals(body.getSuccess())) {
            throw new GatewayResponseException(body == null ? null : body.getRequestId());
        }
        return body;
    }

    private ListEngineNamespacesResponseBody requireSuccessful(ListEngineNamespacesResponse response) {
        ListEngineNamespacesResponseBody body = response == null ? null : response.getBody();
        if (body == null || !Boolean.TRUE.equals(body.getSuccess())) {
            throw new GatewayResponseException(body == null ? null : body.getRequestId());
        }
        return body;
    }

    private ListNacosConfigsResponseBody requireSuccessful(ListNacosConfigsResponse response) {
        ListNacosConfigsResponseBody body = response == null ? null : response.getBody();
        if (body == null || !Boolean.TRUE.equals(body.getSuccess())) {
            throw new GatewayResponseException(body == null ? null : body.getRequestId());
        }
        return body;
    }

    private GetNacosConfigResponseBody requireSuccessful(GetNacosConfigResponse response) {
        GetNacosConfigResponseBody body = response == null ? null : response.getBody();
        if (body == null || !Boolean.TRUE.equals(body.getSuccess())) {
            throw new GatewayResponseException(body == null ? null : body.getRequestId());
        }
        return body;
    }

    private String formatOf(String dataId) {
        if (dataId == null) {
            return "";
        }
        int separator = dataId.lastIndexOf('.');
        if (separator < 0 || separator == dataId.length() - 1) {
            return "";
        }
        return dataId.substring(separator + 1).toLowerCase(Locale.ROOT);
    }

    private <T> T invoke(
            AliyunCredentialDomain domain,
            String action,
            String regionId,
            String instanceId,
            ClientOperation<T> operation) {
        if (domain == null) {
            throw new BizException(READ_FAILURE_MESSAGE);
        }
        try {
            return operation.execute(clientFor(domain, regionId));
        } catch (Exception exception) {
            warnFailure(action, regionId, instanceId, exception);
            throw new BizException(READ_FAILURE_MESSAGE);
        }
    }

    private void warnFailure(String action, String regionId, String instanceId, Exception exception) {
        String requestId = requestIdFrom(exception);
        String statusCode = statusCodeFrom(exception);
        String errorCode = errorCodeFrom(exception);
        boolean hasProviderDiagnostic = !DIAGNOSTIC_UNAVAILABLE.equals(statusCode)
                || !DIAGNOSTIC_UNAVAILABLE.equals(errorCode);
        if (instanceId == null) {
            if (hasProviderDiagnostic) {
                log.warn("MSE/Nacos read failed action={} region={} statusCode={} errorCode={} requestId={}",
                        action, safeDiagnosticValue(regionId), statusCode, errorCode, requestId);
                return;
            }
            log.warn("MSE/Nacos read failed action={} region={} requestId={}",
                    action, safeDiagnosticValue(regionId), requestId);
            return;
        }
        if (hasProviderDiagnostic) {
            log.warn("MSE/Nacos read failed action={} region={} instanceId={} "
                            + "statusCode={} errorCode={} requestId={}",
                    action, safeDiagnosticValue(regionId), safeDiagnosticValue(instanceId),
                    statusCode, errorCode, requestId);
            return;
        }
        log.warn("MSE/Nacos read failed action={} region={} instanceId={} requestId={}",
                action, safeDiagnosticValue(regionId), safeDiagnosticValue(instanceId), requestId);
    }

    private String statusCodeFrom(Exception exception) {
        if (!(exception instanceof TeaException)) {
            return DIAGNOSTIC_UNAVAILABLE;
        }
        Integer statusCode = ((TeaException) exception).getStatusCode();
        if (statusCode == null || statusCode < 100 || statusCode > 599) {
            return DIAGNOSTIC_UNAVAILABLE;
        }
        return statusCode.toString();
    }

    private String errorCodeFrom(Exception exception) {
        if (!(exception instanceof TeaException)) {
            return DIAGNOSTIC_UNAVAILABLE;
        }
        return safeDiagnosticValue(((TeaException) exception).getCode());
    }

    private String requestIdFrom(Exception exception) {
        String requestId = null;
        if (exception instanceof GatewayResponseException) {
            requestId = ((GatewayResponseException) exception).requestId;
        } else if (exception instanceof TeaException) {
            Map<String, Object> data = ((TeaException) exception).getData();
            if (data != null) {
                for (Map.Entry<String, Object> entry : data.entrySet()) {
                    if (entry.getKey() != null
                            && "requestId".equalsIgnoreCase(entry.getKey())
                            && entry.getValue() instanceof String) {
                        requestId = (String) entry.getValue();
                        break;
                    }
                }
            }
        }
        return safeDiagnosticValue(requestId);
    }

    private String safeDiagnosticValue(String value) {
        if (value == null || !SAFE_DIAGNOSTIC_VALUE.matcher(value).matches()) {
            return DIAGNOSTIC_UNAVAILABLE;
        }
        return value;
    }

    private Client clientFor(
            AliyunCredentialDomain domain, String regionId) throws Exception {
        ClientKey key = new ClientKey(domain, regionId);
        Client existing = clients.get(key);
        if (existing != null) {
            return existing;
        }
        Object regionLock = clientLocks.computeIfAbsent(key, ignored -> new Object());
        synchronized (regionLock) {
            existing = clients.get(key);
            if (existing == null) {
                existing = clientFactory.create(domain, regionId);
                clients.put(key, existing);
            }
            return existing;
        }
    }

    private Client createClient(
            AliyunCredentialDomain domain, String regionId) throws Exception {
        com.aliyun.credentials.Client credential = credentialProvider.create(domain);
        Config config = new Config()
                .setCredential(credential)
                .setRegionId(regionId)
                .setConnectTimeout(properties.getRequestTimeoutSeconds() * 1000)
                .setReadTimeout(properties.getRequestTimeoutSeconds() * 1000);
        return new Client(config);
    }

    @FunctionalInterface
    interface ClientFactory {
        Client create(AliyunCredentialDomain domain, String regionId) throws Exception;
    }

    @FunctionalInterface
    private interface ClientOperation<T> {
        T execute(Client client) throws Exception;
    }

    private static final class ClientKey {
        private final AliyunCredentialDomain domain;
        private final String regionId;

        private ClientKey(AliyunCredentialDomain domain, String regionId) {
            this.domain = domain;
            this.regionId = regionId;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof ClientKey)) {
                return false;
            }
            ClientKey key = (ClientKey) other;
            return domain == key.domain && regionId.equals(key.regionId);
        }

        @Override
        public int hashCode() {
            return 31 * domain.hashCode() + regionId.hashCode();
        }
    }

    private static class GatewayResponseException extends RuntimeException {
        private final String requestId;

        GatewayResponseException(String requestId) {
            this.requestId = requestId;
        }
    }
}
