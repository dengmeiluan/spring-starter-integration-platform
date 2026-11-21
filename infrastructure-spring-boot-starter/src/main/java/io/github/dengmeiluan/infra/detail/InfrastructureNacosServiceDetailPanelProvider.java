package io.github.dengmeiluan.infra.detail;

import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.naming.NamingFactory;
import com.alibaba.nacos.api.naming.NamingService;
import com.alibaba.nacos.api.naming.pojo.Instance;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/**
 * 第五十六轮（Nacos 立项批次 3）：Nacos 服务实例面板——概览 KV（实例数/健康/
 * 健康率）+ 实例明细子表（实例 ID/IP/端口/健康/权重）。providerType=NACOS
 * 直连；ALIYUN/MSE 来源 fail-closed（与扫描器同纪律）。NamingService 工厂
 * seam 注入（与 InfrastructureNacosServiceResourceScanner 同款，测试传 fake）。
 *
 * <p><b>面板 VO 护栏（2026-11-21 波9）</b>：当前面板条目=结构事实（名称/状态/计数/
 * 实例明细），<b>无凭据字段是契约</b>——host/endpoint/账号/凭据的可见性由 MCP 侧按
 * {@code McpCredentialPolicy} 口径裁剪（对齐 McpToolInvoker 统一搜索投影处的同类注释），
 * 面板不经手那道裁剪；往本 provider 的面板 Entry 加 host/endpoint/账号/凭据类字段前
 * 必须同步评估 MCP 口径裁剪，否则面板就是绕过口径的旁路。
 */
@Component
public class InfrastructureNacosServiceDetailPanelProvider implements ResourceDetailPanelProvider {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureNacosServiceDetailPanelProvider.class);

    private static final long TTL_SECONDS = 60;

    private final InfrastructureConnectionResolver resolver;
    private final InfrastructureModuleProperties properties;

    /** 测试 seam：默认 nacos-client 静态工厂。 */
    private NamingServiceFactory namingServiceFactory = NamingFactory::createNamingService;

    /** NamingService 工厂 seam（包私有，测试覆写）。 */
    interface NamingServiceFactory {
        NamingService create(Properties properties) throws NacosException;
    }

    void setNamingServiceFactory(NamingServiceFactory factory) {
        this.namingServiceFactory = factory;
    }

    public InfrastructureNacosServiceDetailPanelProvider(
            InfrastructureConnectionResolver resolver,
            InfrastructureModuleProperties properties) {
        if (resolver == null || properties == null) {
            throw new IllegalArgumentException("Nacos panel provider dependencies are required");
        }
        this.resolver = resolver;
        this.properties = properties;
    }

    @Override
    public Set<InfrastructureProductType> productTypes() {
        return Collections.singleton(InfrastructureProductType.NACOS);
    }

    @Override
    public Set<InfrastructureResourceType> supportedResourceTypes(
            InfrastructureProductType productType) {
        if (productType == InfrastructureProductType.NACOS) {
            return Collections.unmodifiableSet(EnumSet.of(InfrastructureResourceType.SERVICE));
        }
        return Collections.emptySet();
    }

    @Override
    public InfrastructureResourcePanelVO buildPanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        if (source == null || target == null) {
            throw new UnsupportedOperationException("Nacos panels require a target");
        }
        if (target.getResourceType() != InfrastructureResourceType.SERVICE) {
            throw new UnsupportedOperationException("Nacos panels support SERVICE only");
        }
        if (source.getConnectionLocator() == null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        return resolver.withResolvedConnection(source.getConnectionLocator(), connection -> {
            if (connection == null) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            Map<String, String> fields = connection.getSafeFields();
            String host = fields.get("host");
            String port = fields.get("port");
            if (!hasText(host) || !digitsOnly(port)) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            String namespace = trimToNull(fields.get("namespace"));
            String username = trimToNull(fields.get("username"));
            char[] password = connection.supportsReveal("password")
                    ? connection.reveal("password").toCharArray() : new char[0];
            try {
                Properties namingProperties = new Properties();
                namingProperties.setProperty("serverAddr", host + ":" + port);
                if (namespace != null) {
                    namingProperties.setProperty("namespace", namespace);
                }
                if (username != null) {
                    namingProperties.setProperty("username", username);
                }
                if (password.length > 0) {
                    namingProperties.setProperty("password", new String(password));
                }
                NamingService naming = namingServiceFactory.create(namingProperties);
                List<Instance> instances = naming.getAllInstances(target.getResourceName());
                return buildPanel(target.getResourceName(), instances);
            } catch (NacosException exception) {
                log.warn("[NACOS-SERVICE-PANEL] naming API failed sourceKey={} service={} "
                                + "errCode={} msg={}", source.getSourceKey(),
                        target.getResourceName(), exception.getErrCode(),
                        exception.getMessage());
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
            } finally {
                Arrays.fill(password, '\0');
            }
        });
    }

    private InfrastructureResourcePanelVO buildPanel(
            String serviceName, List<Instance> instances) {
        int total = instances.size();
        int healthy = 0;
        for (Instance instance : instances) {
            if (instance.isHealthy()) {
                healthy += 1;
            }
        }
        String healthRate = total > 0
                ? Math.round(healthy * 100.0 / total) + "%" : "—";

        List<InfrastructureResourcePanelVO.Entry> overview = new ArrayList<>();
        overview.add(new InfrastructureResourcePanelVO.Entry(
                "服务名", serviceName, null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        overview.add(new InfrastructureResourcePanelVO.Entry(
                "实例数", String.valueOf(total), null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        overview.add(new InfrastructureResourcePanelVO.Entry(
                "健康实例", healthy + " / " + total, null,
                total > 0 && healthy == total
                        ? InfrastructureResourcePanelVO.EntryState.OK
                        : total > 0 ? InfrastructureResourcePanelVO.EntryState.WARN
                            : InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        overview.add(new InfrastructureResourcePanelVO.Entry(
                "健康率", healthRate, null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));

        List<String> columns = Arrays.asList("实例 ID", "IP", "端口", "健康", "权重");
        List<List<String>> rows = new ArrayList<>();
        for (Instance instance : instances) {
            rows.add(Arrays.asList(
                    nullSafe(instance.getInstanceId()),
                    nullSafe(instance.getIp()),
                    instance.getPort() > 0 ? String.valueOf(instance.getPort()) : "—",
                    instance.isHealthy() ? "健康" : "不健康",
                    String.valueOf(instance.getWeight())));
        }

        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(new InfrastructureResourcePanelVO.Section(
                "overview", "服务概览",
                InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                overview, null, null, null, null));
        sections.add(new InfrastructureResourcePanelVO.Section(
                "instances", "实例明细",
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null, columns, rows,
                instances.isEmpty() ? "服务存在但当前无实例" : null));
        return new InfrastructureResourcePanelVO(
                "NACOS_SERVICE", System.currentTimeMillis(), TTL_SECONDS, sections);
    }

    private static String nullSafe(String value) {
        return value == null || value.trim().isEmpty() ? "—" : value;
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private static boolean digitsOnly(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        for (char c : value.toCharArray()) {
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
