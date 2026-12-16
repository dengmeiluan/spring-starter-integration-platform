package io.github.dengmeiluan.infra.core;

import com.alibaba.nacos.api.PropertyKeyConst;
import com.alibaba.nacos.client.auth.ram.RamClientAuthServiceImpl;
import com.alibaba.nacos.client.auth.ram.utils.SpasAdapter;
import com.alibaba.nacos.plugin.auth.api.LoginIdentityContext;
import com.alibaba.nacos.plugin.auth.api.RequestResource;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.model.NacosConfigHistoryItem;
import io.github.dengmeiluan.infra.model.NacosConfigListenerItem;
import io.github.dengmeiluan.infra.model.NacosConfigMetadata;
import io.github.dengmeiluan.infra.security.AliyunCredentialDomain;
import io.github.dengmeiluan.infra.security.InfrastructureAliyunCredentialProvider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.regex.Pattern;

@Slf4j
@Component
public class DefaultInfrastructureNacosDataPlaneClient implements NacosDataPlaneClient {

    private static final String CONFIG_PATH = "/nacos/v1/cs/configs";
    /** Nacos v1 配置历史端点（列表 search=accurate 与单条 nid 共用）。 */
    private static final String HISTORY_PATH = "/nacos/v1/cs/history";
    /**
     * Nacos v1 监听者查询端点（2026-11-20）。不同版本形态不一：控制台「按配置查监听」
     * 走 GET；部分部署只收 POST。实现先 GET、405 再 POST——其余非 200 / 形态不对
     * 一律 LISTENER_NOT_AVAILABLE（诚实降级，判例同 history）。
     */
    private static final String LISTENER_PATH = "/nacos/v1/cs/listener";
    /** 监听者条数护栏：正常实例量级远低于此，超过按畸形响应处理（防 total 异常时失控）。 */
    private static final int LISTENER_MAX_ITEMS = 1000;
    private static final String MSE_HOST_SUFFIX = "-nacos-ans.mse.aliyuncs.com:8848";
    private static final String SEARCH_TERM = "*_conn.*";
    private static final String WILDCARD_GROUP = "*";
    private static final int MAX_PAGE_SIZE = 100;
    /**
     * 浏览语义的单页上限。与服务配置中心的 MAX_PAGE_SIZE 必须一致——
     * 2026-11-13 事故：service 允许 200、client 硬上限 100，页面按 200 请求 → 每次都抛，
     * 列表永远加载不出来。两处上限现在钉在同一个数上（浏览用 500，数据面通常也支持）。
     */
    private static final int BROWSER_MAX_PAGE_SIZE = 500;
    /** 历史查询单页上限：MSE 是否开放 history 端点尚不确定，取保守值（服务层上限须 ≤ 此值）。 */
    private static final int HISTORY_MAX_PAGE_SIZE = 100;
    private static final int MAX_LIST_RESPONSE_BYTES = 8 * 1024 * 1024;
    private static final int MAX_CONFIG_RESPONSE_BYTES = 2 * 1024 * 1024;
    private static final Pattern INSTANCE_ID = Pattern.compile("^mse-[a-z0-9]{8,64}$");
    private static final Pattern COORDINATE = Pattern.compile("^[A-Za-z0-9._-]{1,256}$");
    private static final Pattern TEST_NAMESPACE = Pattern.compile(
            "^(dev|qa|uat|intl-qa|qa-spider)$");
    private static final Pattern CONNECTION_DATA_ID = Pattern.compile(
            "^[A-Za-z0-9._-]+_conn\\.(properties|yaml|yml|json)$",
            Pattern.CASE_INSENSITIVE);
    private static final String[] AUTH_HEADERS = {
            "Spas-AccessKey", "Spas-Signature", "Timestamp"
    };

    private final InfrastructureModuleProperties properties;
    private final InfrastructureAliyunCredentialProvider credentialProvider;
    private final ConnectionFactory connectionFactory;
    private final JsonFactory jsonFactory = new JsonFactory()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);

    @Autowired
    public DefaultInfrastructureNacosDataPlaneClient(
            InfrastructureModuleProperties properties,
            InfrastructureAliyunCredentialProvider credentialProvider) {
        this(properties, credentialProvider,
                (url, proxy) -> (HttpURLConnection) url.openConnection(proxy));
    }

    DefaultInfrastructureNacosDataPlaneClient(
            InfrastructureModuleProperties properties,
            InfrastructureAliyunCredentialProvider credentialProvider,
            ConnectionFactory connectionFactory) {
        this.properties = properties;
        this.credentialProvider = credentialProvider;
        this.connectionFactory = connectionFactory;
    }

    @Override
    public List<NacosConfigMetadata> listConfigs(
            AliyunCredentialDomain domain,
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            int pageNum,
            int pageSize) {
        return requestMetadata(domain, serverAddress, instanceId, namespaceId, group,
                SEARCH_TERM, pageNum, pageSize, true);
    }

    /**
     * 列配置的唯一实现，两种语义只差两个开关：<b>检索词</b>与<b>是否按连接规则过筛</b>。
     *
     * <p>把它抽成一个方法是为了让这条边界可被测试（子类覆写本方法记录实际参数），
     * 也为了让后人一眼看到「两种语义的唯一差别在哪」——当初事故就是因为它们被写成两份。
     *
     * @param pattern                 数据面模糊检索词
     * @param filterConnectionDataIds true=连接语义（只留 *_conn.*）
     */
    protected List<NacosConfigMetadata> requestMetadata(
            AliyunCredentialDomain domain,
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String pattern,
            int pageNum,
            int pageSize,
            boolean filterConnectionDataIds) {
        return requestMetadataPage(domain, serverAddress, instanceId, namespaceId, group,
                pattern, pageNum, pageSize, filterConnectionDataIds).getItems();
    }

    /**
     * 与 {@link #requestMetadata} 同一条请求，但把数据面声明的总数一起带出来。
     *
     * <p>服务配置中心的分页需要真实总数（调用方据此判断「还有没有下一页」）；
     * {@code totalCount} 为 -1 表示数据面这次没给，调用方不得把它当成 0。
     */
    protected PageMetadata requestMetadataPage(
            AliyunCredentialDomain domain,
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String pattern,
            int pageNum,
            int pageSize,
            boolean filterConnectionDataIds) {
        validateListCoordinates(domain, serverAddress, instanceId, namespaceId, group);
        int maxPageSize = filterConnectionDataIds ? MAX_PAGE_SIZE : BROWSER_MAX_PAGE_SIZE;
        if (pageNum < 1 || pageSize < 1 || pageSize > maxPageSize) {
            throw registrationInvalid();
        }
        // 通配分组按**字面 `*`** 发给数据面，绝不翻译成空 group。
        // 2026-11-17 宿主实测（阿里云 MSE 三个实例，逐条签名比对）：
        //   · `group=*`            → 200，返回该命名空间**全部分组**的配置
        //                            （prd 443 条 / 约 130 个分组，qa 486，uat 406）；
        //   · `group=`（空值）     → prd 403 unauthorized，qa/uat 也会漏掉非 public 分组；
        //   · 不带 group 参数      → 400 "Parameter 'group' is missing"。
        // 早前把它翻成空 group，直接导致「prd 只能看到 public 的 150 条」这类漏看。
        String requestGroup = group;

        // Nacos blur 检索**只认带通配的 dataId**：`conn` → 0 条，`*conn*` → 109 条
        // （2026-11-17 宿主实测，prd 命名空间 group=*）。调用方给的是「关键字」，
        // 这里必须补成 `*关键字*`，否则页面的搜索框永远是空结果。
        // 已经自带通配的（连接语义里写死的 `*_conn.*` 之类）保持原样，避免二次包裹。
        String requestPattern = pattern == null ? "" : pattern.trim();
        if (requestPattern.isEmpty()) {
            requestPattern = "*";
        } else if (!requestPattern.contains("*")) {
            requestPattern = "*" + requestPattern + "*";
        }
        URL url = requestUrl(CONFIG_PATH, serverAddress,
                "search", "blur",
                "dataId", requestPattern,
                "group", requestGroup,
                "tenant", namespaceId,
                "pageNo", String.valueOf(pageNum),
                "pageSize", String.valueOf(pageSize));
        HttpURLConnection connection = null;
        int statusCode = -1;
        try {
            // 签名必须用**实际发出去的 group**（requestGroup），不能用原始值：
            // 2026-11-17 生产实测，通配 `*` 在请求里被翻译成空 group，这里原本仍拿 `*`
            // 当签名资源 → 客户端算 `ns+*+ts`、服务端算 `ns++ts` → MSE 403
            // `Check Signature failed`，表现为数据面 ACCESS_DENIED（与「没有权限」难以区分）。
            connection = openSigned(domain, url, namespaceId, requestGroup, pattern);
            statusCode = connection.getResponseCode();
            if (statusCode != HttpURLConnection.HTTP_OK) {
                log.warn("Nacos data plane list failed "
                                + "reasonCode=SOURCE_DISCOVERY_FAILED "
                                + "statusClass={} outcome={}",
                        statusClass(statusCode), statusOutcome(statusCode));
                throw discoveryFailed();
            }
            requireContentLength(connection, MAX_LIST_RESPONSE_BYTES);
            try (InputStream input = new BoundedInputStream(
                    connection.getInputStream(), MAX_LIST_RESPONSE_BYTES)) {
                PageMetadata page = parseMetadataPage(
                        input, group, pageSize, filterConnectionDataIds);
                log.info("Nacos data plane list completed "
                                + "statusClass={} metadataCount={} totalCount={} filterConnectionDataIds={}",
                        statusClass(statusCode), page.getItems().size(),
                        page.getTotalCount(), filterConnectionDataIds);
                return page;
            }
        } catch (InfrastructureCatalogException exception) {
            if (statusCode == HttpURLConnection.HTTP_OK) {
                logInvalidListResponse();
            }
            throw exception;
        } catch (Exception exception) {
            if (statusCode == HttpURLConnection.HTTP_OK) {
                logInvalidListResponse();
            }
            throw discoveryFailed();
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private void logInvalidListResponse() {
        log.warn("Nacos data plane list failed "
                + "reasonCode=SOURCE_DISCOVERY_FAILED "
                + "statusClass=HTTP_2XX outcome=INVALID_RESPONSE");
    }

    // ── 配置浏览语义（服务配置中心）─────────────────────────────────────────
    // 与上面两个连接语义的方法**刻意分开**：检索词由调用方给、Data ID 不过筛。
    // 2026-11-13 事故：配置中心复用连接语义，application.yml 一个都看不到。

    @Override
    public List<NacosConfigMetadata> browseConfigs(
            AliyunCredentialDomain domain,
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataIdPattern,
            int pageNum,
            int pageSize) {
        return browseConfigPage(domain, serverAddress, instanceId, namespaceId, group,
                dataIdPattern, pageNum, pageSize).getItems();
    }

    @Override
    public ConfigPage browseConfigPage(
            AliyunCredentialDomain domain,
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataIdPattern,
            int pageNum,
            int pageSize) {
        String searchTerm = dataIdPattern == null || dataIdPattern.trim().isEmpty()
                ? "*"
                : dataIdPattern.trim();
        // 唯一的差别就在这两个参数：检索词由调用方给、不过筛
        return requestMetadataPage(domain, serverAddress, instanceId, namespaceId, group,
                searchTerm, pageNum, pageSize, false);
    }

    @Override
    public String readConfig(
            AliyunCredentialDomain domain,
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataId) {
        validateExactCoordinates(domain, serverAddress, instanceId, namespaceId, group);
        // 浏览语义不校验 isConnectionDataId：任意 Data ID 都要能读
        URL url = requestUrl(CONFIG_PATH, serverAddress,
                "dataId", dataId,
                "group", group,
                "tenant", namespaceId);
        HttpURLConnection connection = null;
        try {
            connection = openSigned(domain, url, namespaceId, group, dataId);
            requireOk(connection);
            requireContentLength(connection, MAX_CONFIG_RESPONSE_BYTES);
            try (InputStream input = new BoundedInputStream(
                    connection.getInputStream(), MAX_CONFIG_RESPONSE_BYTES)) {
                return decodeUtf8(readAll(input));
            }
        } catch (InfrastructureCatalogException exception) {
            throw exception;
        } catch (Exception exception) {
            throw discoveryFailed();
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    // ── 配置发布语义（2026-11-21，配置写路径；POST 同一个 CONFIG_PATH）────────
    // 三种失败必须可区分（见 NacosDataPlaneClient#publishConfig 的契约注释）：
    // false=冲突（刷新重试）、400=CAS 不支持（fail-closed 不裸发重试）、其余=拒发。

    @Override
    public String publishConfig(
            AliyunCredentialDomain domain,
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataId,
            String content,
            String type,
            String casMd5) {
        return publishConfig(domain, serverAddress, instanceId, namespaceId, group,
                dataId, content, type, casMd5, null);
    }

    /*
     * 灰度（beta）发布重载（2026-11-22 betaIps 全链）：表单体与正式发布同一份，唯一差别
     * 是 betaIps 走 HTTP 请求头（v1 源码 request.getHeader("betaIps")，语义与生命周期见
     * NacosDataPlaneClient#publishConfig(…,betaIps) 的契约注释——正式读不受影响、普通
     * 发布不清 beta、casMd5 在 beta 分支的行为以数据面实测为准）。IP 形态在客户端再兜
     * 一道（service 层已拦）：点分十进制 4 段每段 0-255、逗号分隔非空条目、上限 20，
     * 不合形态 fail-closed 拒发（registrationInvalid→400 家族）而不是静默丢弃 betaIps
     * 正式全量发。
     */
    @Override
    public String publishConfig(
            AliyunCredentialDomain domain,
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataId,
            String content,
            String type,
            String casMd5,
            String betaIps) {
        validateExactCoordinates(domain, serverAddress, instanceId, namespaceId, group);
        if (!safeCoordinate(dataId)) {
            throw registrationInvalid();
        }
        if (casMd5 == null || casMd5.trim().isEmpty()) {
            // 无 casMd5 = 无锁覆盖写，本客户端不提供这个形态（调用方必须先取远端 MD5）
            throw registrationInvalid();
        }
        String betaIpsHeader = null;
        if (betaIps != null && !betaIps.trim().isEmpty()) {
            betaIpsHeader = normalizeBetaIps(betaIps);
        }
        String formBody = publishFormBody(dataId, group, namespaceId, content, type, casMd5);
        HttpURLConnection connection = null;
        int statusCode = -1;
        try {
            connection = openSignedPost(domain,
                    requestUrl(CONFIG_PATH, serverAddress),
                    namespaceId, group, dataId, formBody, betaIpsHeader);
            statusCode = connection.getResponseCode();
            if (statusCode == HttpURLConnection.HTTP_BAD_REQUEST) {
                // 400：该数据面不认识 casMd5 参数（老版本数据面）——能力缺失。
                // fail-closed：去掉 casMd5 裸发重试等于无锁覆盖写，宁可拒发也不降级。
                log.warn("Nacos data plane publish rejected "
                        + "reasonCode=PUBLISH_REJECTED statusClass=HTTP_4XX outcome=CAS_UNSUPPORTED");
                throw publishRejected();
            }
            if (statusCode < 200 || statusCode >= 300) {
                log.warn("Nacos data plane publish rejected "
                        + "reasonCode=PUBLISH_REJECTED statusClass={} outcome={}",
                        statusClass(statusCode), statusOutcome(statusCode));
                throw publishRejected();
            }
            requireContentLength(connection, MAX_CONFIG_RESPONSE_BYTES);
            String body;
            try (InputStream input = new BoundedInputStream(
                    connection.getInputStream(), MAX_CONFIG_RESPONSE_BYTES)) {
                body = decodeUtf8(readAll(input));
            }
            String verdict = body == null ? "" : body.trim();
            if ("true".equals(verdict)) {
                log.info("Nacos data plane publish completed statusClass={} outcome=OK",
                        statusClass(statusCode));
                return body;
            }
            if ("false".equals(verdict)) {
                // casMd5 未命中：远端内容在「取码」与「发布」之间被别人改了——冲突，
                // 调用方的正确动作是「刷新后重试」，与「数据面拒发」必须可区分
                log.warn("Nacos data plane publish conflict "
                        + "reasonCode=PUBLISH_CONFLICT statusClass={} outcome=CAS_MISMATCH",
                        statusClass(statusCode));
                throw publishConflict();
            }
            // 既不是 true 也不是 false（如网关把请求落到登录页 HTML）：不猜成功，拒发
            log.warn("Nacos data plane publish rejected "
                    + "reasonCode=PUBLISH_REJECTED statusClass={} outcome=INVALID_RESPONSE",
                    statusClass(statusCode));
            throw publishRejected();
        } catch (InfrastructureConfigCenterException exception) {
            throw exception;
        } catch (Exception exception) {
            if (statusCode >= 200 && statusCode < 300) {
                log.warn("Nacos data plane publish rejected "
                        + "reasonCode=PUBLISH_REJECTED statusClass=HTTP_2XX outcome=INVALID_RESPONSE");
            }
            throw publishRejected();
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /**
     * 发布表单体：参数序 dataId/group/tenant/content/type/casMd5。
     * type 为空时省略（数据面按扩展名自推）；content 为 null 时按空串发（等价清空内容）。
     */
    private String publishFormBody(
            String dataId, String group, String tenant,
            String content, String type, String casMd5) {
        List<String> pairs = new ArrayList<>();
        pairs.add("dataId");
        pairs.add(dataId);
        pairs.add("group");
        pairs.add(group);
        pairs.add("tenant");
        pairs.add(tenant);
        pairs.add("content");
        pairs.add(content == null ? "" : content);
        if (type != null && !type.trim().isEmpty()) {
            pairs.add("type");
            pairs.add(type);
        }
        pairs.add("casMd5");
        pairs.add(casMd5);
        return queryString(pairs.toArray(new String[0]));
    }

    private static InfrastructureConfigCenterException publishConflict() {
        return new InfrastructureConfigCenterException(
                InfrastructureConfigCenterErrorCode.PUBLISH_CONFLICT);
    }

    /** 灰度 IP 列表上限（v1 无协议上限；与 REST/MCP/前端同值钉死，防把整网列进来）。 */
    static final int BETA_IPS_MAX = 20;

    private static final Pattern IPV4_OCTET = Pattern.compile("^(0|[1-9][0-9]{0,2})$");

    /**
     * betaIps 归一 + 校验：逗号分隔、逐条 trim、非空、IPv4 点分十进制（4 段 0-255、
     * 不许前导零形态如 010）、去重后上限 {@link #BETA_IPS_MAX}。不合形态一律按参数非法
     * 拒发（SOURCE_REGISTRATION_INVALID，与 casMd5 空白同码同判据）——绝不静默丢弃
     * betaIps 正式全量发。
     *
     * @return 归一后的头值（trim 后逗号连接）
     */
    static String normalizeBetaIps(String betaIps) {
        String[] entries = betaIps.split(",", -1);
        java.util.LinkedHashSet<String> normalized = new java.util.LinkedHashSet<String>();
        for (String entry : entries) {
            String ip = entry.trim();
            if (ip.isEmpty() || !isIPv4(ip)) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
            }
            normalized.add(ip);
        }
        if (normalized.isEmpty() || normalized.size() > BETA_IPS_MAX) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
        }
        return String.join(",", normalized);
    }

    private static boolean isIPv4(String value) {
        String[] octets = value.split("\\.", -1);
        if (octets.length != 4) {
            return false;
        }
        for (String octet : octets) {
            if (!IPV4_OCTET.matcher(octet).matches() || Integer.parseInt(octet) > 255) {
                return false;
            }
        }
        return true;
    }

    private static InfrastructureConfigCenterException publishRejected() {
        return new InfrastructureConfigCenterException(
                InfrastructureConfigCenterErrorCode.PUBLISH_REJECTED);
    }

    // ── 配置删除语义（2026-11-21 波10 DELETE 链；DELETE 同一个 CONFIG_PATH）────────
    // Nacos v1 DELETE 无 casMd5：乐观锁在 service 层（先重读 + MD5 比对，见契约注释）。
    // 一切失败形态（false/非 2xx/形态不对）如实 DELETE_REJECTED——静默当成功会让
    // 「没删掉」被读成「删掉了」。

    @Override
    public String deleteConfig(
            AliyunCredentialDomain domain,
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataId) {
        validateExactCoordinates(domain, serverAddress, instanceId, namespaceId, group);
        if (!safeCoordinate(dataId)) {
            throw registrationInvalid();
        }
        URL url = requestUrl(CONFIG_PATH, serverAddress,
                "dataId", dataId,
                "group", group,
                "tenant", namespaceId);
        HttpURLConnection connection = null;
        int statusCode = -1;
        try {
            connection = openSignedDelete(domain, url, namespaceId, group, dataId);
            statusCode = connection.getResponseCode();
            if (statusCode < 200 || statusCode >= 300) {
                log.warn("Nacos data plane delete rejected "
                        + "reasonCode=DELETE_REJECTED statusClass={} outcome={}",
                        statusClass(statusCode), statusOutcome(statusCode));
                throw deleteRejected();
            }
            requireContentLength(connection, MAX_CONFIG_RESPONSE_BYTES);
            String body;
            try (InputStream input = new BoundedInputStream(
                    connection.getInputStream(), MAX_CONFIG_RESPONSE_BYTES)) {
                body = decodeUtf8(readAll(input));
            }
            String verdict = body == null ? "" : body.trim();
            if ("true".equals(verdict)) {
                log.info("Nacos data plane delete completed statusClass={} outcome=OK",
                        statusClass(statusCode));
                return body;
            }
            // false 或既非 true 也非 false（网关落到登录页 HTML 等）：不猜成功
            log.warn("Nacos data plane delete rejected "
                    + "reasonCode=DELETE_REJECTED statusClass={} outcome={}",
                    statusClass(statusCode),
                    "false".equals(verdict) ? "REJECTED_BY_PLANE" : "INVALID_RESPONSE");
            throw deleteRejected();
        } catch (InfrastructureConfigCenterException exception) {
            throw exception;
        } catch (Exception exception) {
            if (statusCode >= 200 && statusCode < 300) {
                log.warn("Nacos data plane delete rejected "
                        + "reasonCode=DELETE_REJECTED statusClass=HTTP_2XX outcome=INVALID_RESPONSE");
            }
            throw deleteRejected();
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static InfrastructureConfigCenterException deleteRejected() {
        return new InfrastructureConfigCenterException(
                InfrastructureConfigCenterErrorCode.DELETE_REJECTED);
    }

    /**
     * DELETE 形态的签名请求：坐标走 query（Nacos v1 DELETE 约定），签名链与 GET 完全
     * 同一套（Spas 头 + RAM 插件）——只差 {@code setRequestMethod("DELETE")}。判例同
     * {@link #openSignedPost}（为动词差异单独立方法，不折腾共用签名）。
     */
    private HttpURLConnection openSignedDelete(
            AliyunCredentialDomain domain,
            URL url, String namespaceId, String group, String dataId) throws Exception {
        HttpURLConnection connection = connectionFactory.open(url, Proxy.NO_PROXY);
        int timeoutMillis = timeoutMillis();
        connection.setConnectTimeout(timeoutMillis);
        connection.setReadTimeout(timeoutMillis);
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setDoOutput(false);
        connection.setRequestMethod("DELETE");
        connection.setRequestProperty("Accept", "application/json, text/plain");
        applyAuthHeaders(domain, connection, namespaceId, group, dataId);
        return connection;
    }

    /** 浏览语义的解析：与 {@link #parseMetadata} 相同，但**不做** {@code isConnectionDataId} 过筛。 */
    private static String statusClass(int statusCode) {
        if (statusCode >= 200 && statusCode < 300) {
            return "HTTP_2XX";
        }
        if (statusCode >= 400 && statusCode < 500) {
            return "HTTP_4XX";
        }
        if (statusCode >= 500 && statusCode < 600) {
            return "HTTP_5XX";
        }
        return "HTTP_OTHER";
    }

    private static String statusOutcome(int statusCode) {
        if (statusCode == HttpURLConnection.HTTP_UNAUTHORIZED
                || statusCode == HttpURLConnection.HTTP_FORBIDDEN) {
            return "ACCESS_DENIED";
        }
        if (statusCode == HttpURLConnection.HTTP_NOT_FOUND) {
            return "NOT_FOUND";
        }
        if (statusCode == 429) {
            return "RATE_LIMITED";
        }
        if (statusCode >= 400 && statusCode < 500) {
            return "REQUEST_REJECTED";
        }
        if (statusCode >= 500 && statusCode < 600) {
            return "UPSTREAM_FAILURE";
        }
        return "UNEXPECTED_STATUS";
    }

    @Override
    public String getConfigContent(
            AliyunCredentialDomain domain,
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataId) {
        validateExactCoordinates(domain, serverAddress, instanceId, namespaceId, group);
        if (!isConnectionDataId(dataId)) {
            throw registrationInvalid();
        }
        URL url = requestUrl(CONFIG_PATH, serverAddress,
                "dataId", dataId,
                "group", group,
                "tenant", namespaceId);
        HttpURLConnection connection = null;
        try {
            connection = openSigned(domain, url, namespaceId, group, dataId);
            requireOk(connection);
            requireContentLength(connection, MAX_CONFIG_RESPONSE_BYTES);
            try (InputStream input = new BoundedInputStream(
                    connection.getInputStream(), MAX_CONFIG_RESPONSE_BYTES)) {
                return decodeUtf8(readAll(input));
            }
        } catch (InfrastructureCatalogException exception) {
            throw exception;
        } catch (Exception exception) {
            throw discoveryFailed();
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    // ── 配置历史语义（Nacos v1 history 端点）────────────────────────────────
    // MSE 数据面是否开放该端点不确定——**诚实降级**：可达即用；404/无权限/非 200/
    // 响应形态不对一律 HISTORY_NOT_AVAILABLE，绝不伪造「没有历史」的空列表。

    @Override
    public List<NacosConfigHistoryItem> listConfigHistory(
            AliyunCredentialDomain domain,
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataId,
            int pageNum,
            int pageSize) {
        return listConfigHistoryPage(domain, serverAddress, instanceId, namespaceId,
                group, dataId, pageNum, pageSize).getItems();
    }

    @Override
    public ConfigHistoryPage listConfigHistoryPage(
            AliyunCredentialDomain domain,
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataId,
            int pageNum,
            int pageSize) {
        validateExactCoordinates(domain, serverAddress, instanceId, namespaceId, group);
        if (pageNum < 1 || pageSize < 1 || pageSize > HISTORY_MAX_PAGE_SIZE) {
            throw registrationInvalid();
        }
        URL url = requestUrl(HISTORY_PATH, serverAddress,
                "search", "accurate",
                "dataId", dataId,
                "group", group,
                "tenant", namespaceId,
                "pageNo", String.valueOf(pageNum),
                "pageSize", String.valueOf(pageSize));
        HttpURLConnection connection = null;
        int statusCode = -1;
        try {
            connection = openSigned(domain, url, namespaceId, group, dataId);
            statusCode = connection.getResponseCode();
            if (statusCode != HttpURLConnection.HTTP_OK) {
                logHistoryNotAvailable(statusCode);
                throw historyNotAvailable();
            }
            requireContentLength(connection, MAX_LIST_RESPONSE_BYTES);
            try (InputStream input = new BoundedInputStream(
                    connection.getInputStream(), MAX_LIST_RESPONSE_BYTES)) {
                ConfigHistoryPage page = parseHistoryPage(input, pageSize);
                log.info("Nacos data plane history completed statusClass={} historyCount={}",
                        statusClass(statusCode), page.getItems().size());
                return page;
            }
        } catch (InfrastructureConfigCenterException exception) {
            throw exception;
        } catch (Exception exception) {
            if (statusCode == HttpURLConnection.HTTP_OK) {
                log.warn("Nacos data plane history failed "
                        + "reasonCode=HISTORY_NOT_AVAILABLE "
                        + "statusClass=HTTP_2XX outcome=INVALID_RESPONSE");
            } else {
                logHistoryNotAvailable(statusCode);
            }
            throw historyNotAvailable();
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    @Override
    public String getConfigHistoryContent(
            AliyunCredentialDomain domain,
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataId,
            long nid) {
        validateExactCoordinates(domain, serverAddress, instanceId, namespaceId, group);
        if (nid < 1) {
            throw registrationInvalid();
        }
        URL url = requestUrl(HISTORY_PATH, serverAddress,
                "nid", String.valueOf(nid));
        HttpURLConnection connection = null;
        int statusCode = -1;
        try {
            connection = openSigned(domain, url, namespaceId, group, dataId);
            statusCode = connection.getResponseCode();
            if (statusCode != HttpURLConnection.HTTP_OK) {
                logHistoryNotAvailable(statusCode);
                throw historyNotAvailable();
            }
            requireContentLength(connection, MAX_CONFIG_RESPONSE_BYTES);
            try (InputStream input = new BoundedInputStream(
                    connection.getInputStream(), MAX_CONFIG_RESPONSE_BYTES)) {
                String content = parseHistoryContent(input);
                log.info("Nacos data plane history content completed statusClass={}",
                        statusClass(statusCode));
                return content;
            }
        } catch (InfrastructureConfigCenterException exception) {
            throw exception;
        } catch (Exception exception) {
            if (statusCode == HttpURLConnection.HTTP_OK) {
                log.warn("Nacos data plane history content failed "
                        + "reasonCode=HISTORY_NOT_AVAILABLE "
                        + "statusClass=HTTP_2XX outcome=INVALID_RESPONSE");
            } else {
                logHistoryNotAvailable(statusCode);
            }
            throw historyNotAvailable();
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /** 与列表失败同款的安全留痕：只记状态类别与结局，不记坐标、不记状态码数值。 */
    private static void logHistoryNotAvailable(int statusCode) {
        log.warn("Nacos data plane history not available "
                        + "reasonCode=HISTORY_NOT_AVAILABLE statusClass={} outcome={}",
                statusClass(statusCode), statusOutcome(statusCode));
    }

    // ── 监听者查询语义（Nacos v1 listener 端点，2026-11-20）──────────────────
    // 能力不确定 → 诚实降级（判例同 history）：先 GET、405 再 POST；一切非 200 /
    // 形态不对一律 LISTENER_NOT_AVAILABLE，绝不伪造「没有实例在监听」的空列表。

    @Override
    public List<NacosConfigListenerItem> listConfigListeners(
            AliyunCredentialDomain domain,
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataId) {
        validateExactCoordinates(domain, serverAddress, instanceId, namespaceId, group);
        String[] query = {
                "dataId", dataId,
                "group", group,
                "tenant", namespaceId};
        // 先按控制台「按配置查监听」的 GET 形态打；405（Method Not Allowed）说明该部署
        // 只收 POST——同参数转表单体重试一次。其余非 200 不重试（404/403 重试也是徒劳）。
        List<NacosConfigListenerItem> listeners =
                requestListeners(domain, serverAddress, namespaceId, group, dataId, query, false);
        if (listeners == null) {
            listeners = requestListeners(domain, serverAddress, namespaceId, group, dataId,
                    query, true);
        }
        return listeners;
    }

    /**
     * 单次监听者请求；返回 null 表示「该形态不被接受（GET 405）」，调用方换 POST 重试。
     * 其余一切失败（非 200 / 响应畸形）抛 LISTENER_NOT_AVAILABLE——与空列表严格区分。
     */
    private List<NacosConfigListenerItem> requestListeners(
            AliyunCredentialDomain domain, String serverAddress,
            String namespaceId, String group, String dataId,
            String[] query, boolean post) {
        HttpURLConnection connection = null;
        int statusCode = -1;
        try {
            if (post) {
                connection = openSignedPost(domain,
                        requestUrl(LISTENER_PATH, serverAddress),
                        namespaceId, group, dataId, queryString(query));
            } else {
                connection = openSigned(domain,
                        requestUrl(LISTENER_PATH, serverAddress, query),
                        namespaceId, group, dataId);
            }
            statusCode = connection.getResponseCode();
            if (statusCode == HttpURLConnection.HTTP_BAD_METHOD && !post) {
                // 唯一允许换形态重试的码：GET 405 = 该部署只收 POST（不是能力缺失）
                return null;
            }
            if (statusCode != HttpURLConnection.HTTP_OK) {
                logListenerNotAvailable(statusCode);
                throw listenerNotAvailable();
            }
            requireContentLength(connection, MAX_LIST_RESPONSE_BYTES);
            try (InputStream input = new BoundedInputStream(
                    connection.getInputStream(), MAX_LIST_RESPONSE_BYTES)) {
                List<NacosConfigListenerItem> listeners = parseListeners(input);
                log.info("Nacos data plane listeners completed statusClass={} listenerCount={}",
                        statusClass(statusCode), listeners.size());
                return listeners;
            }
        } catch (InfrastructureConfigCenterException exception) {
            throw exception;
        } catch (Exception exception) {
            if (statusCode == HttpURLConnection.HTTP_OK) {
                log.warn("Nacos data plane listeners failed "
                        + "reasonCode=LISTENER_NOT_AVAILABLE "
                        + "statusClass=HTTP_2XX outcome=INVALID_RESPONSE");
            } else {
                logListenerNotAvailable(statusCode);
            }
            throw listenerNotAvailable();
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /** 与 history 同款的安全留痕：只记状态类别与结局，不记坐标与状态码数值。 */
    private static void logListenerNotAvailable(int statusCode) {
        log.warn("Nacos data plane listeners not available "
                        + "reasonCode=LISTENER_NOT_AVAILABLE statusClass={} outcome={}",
                statusClass(statusCode), statusOutcome(statusCode));
    }

    /**
     * POST 形态的签名请求：参数走表单体（Content-Type x-www-form-urlencoded），
     * 签名链与 GET 完全同一套（Spas 头 + RAM 插件）。
     */
    private HttpURLConnection openSignedPost(
            AliyunCredentialDomain domain,
            URL url, String namespaceId, String group, String dataId, String formBody)
            throws Exception {
        return openSignedPost(domain, url, namespaceId, group, dataId, formBody, null);
    }

    /**
     * 同上，可带一个额外请求头（灰度发布专用：betaIps 头——v1 服务端按 header 取值，
     * 不进签名链；betaIps 为 null 时行为与 5 参形态逐字节一致）。
     */
    private HttpURLConnection openSignedPost(
            AliyunCredentialDomain domain,
            URL url, String namespaceId, String group, String dataId, String formBody,
            String betaIpsHeader)
            throws Exception {
        HttpURLConnection connection = connectionFactory.open(url, Proxy.NO_PROXY);
        int timeoutMillis = timeoutMillis();
        connection.setConnectTimeout(timeoutMillis);
        connection.setReadTimeout(timeoutMillis);
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setDoOutput(true);
        connection.setRequestMethod("POST");
        connection.setRequestProperty("Accept", "application/json, text/plain");
        connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        if (betaIpsHeader != null) {
            // 灰度发布：betaIps 走请求头（v1 ConfigController 用 getHeader 取，写错成表单
            // 参数会被数据面读成 null 静默退化成正式全量发布——见本类 publishConfig 注释）
            connection.setRequestProperty("betaIps", betaIpsHeader);
        }
        applyAuthHeaders(domain, connection, namespaceId, group, dataId);
        try (java.io.OutputStream output = connection.getOutputStream()) {
            output.write(formBody.getBytes(StandardCharsets.UTF_8));
            output.flush();
        }
        return connection;
    }

    /** 与 {@link #requestUrl} 同款编码，但产出表单体串（POST 重试用）而非完整 URL。 */
    private String queryString(String... query) {
        try {
            StringBuilder builder = new StringBuilder();
            for (int index = 0; index < query.length; index += 2) {
                if (index > 0) {
                    builder.append('&');
                }
                builder.append(encode(query[index]))
                        .append('=')
                        .append(encode(query[index + 1]));
            }
            return builder.toString();
        } catch (Exception exception) {
            throw registrationInvalid();
        }
    }

    /**
     * 防御性解析监听者响应：顶层对象里找 {@code listeners} 数组，逐条按已知命名漂移
     * （ip/clientIp/appIP、appName/app、agent/userAgent）取值，缺失保留 null。
     * 没有 {@code listeners} 字段、或顶层不是对象（如网关落到登录页 HTML）＝形态不符
     * → 不可用（LISTENER_NOT_AVAILABLE）——200 但不是监听者形态不是「没有监听者」。
     */
    private List<NacosConfigListenerItem> parseListeners(InputStream input) throws IOException {
        try (JsonParser parser = jsonFactory.createParser(input)) {
            if (parser.nextToken() != JsonToken.START_OBJECT) {
                throw listenerNotAvailable();
            }
            List<NacosConfigListenerItem> items = null;
            boolean listenersSeen = false;
            while (parser.nextToken() != JsonToken.END_OBJECT) {
                if (parser.currentToken() != JsonToken.FIELD_NAME) {
                    throw listenerNotAvailable();
                }
                String field = parser.currentName();
                JsonToken value = parser.nextToken();
                if ("listeners".equals(field)) {
                    if (listenersSeen || value != JsonToken.START_ARRAY) {
                        throw listenerNotAvailable();
                    }
                    listenersSeen = true;
                    items = parseListenerItems(parser);
                } else {
                    parser.skipChildren();
                }
            }
            if (!listenersSeen || parser.nextToken() != null) {
                throw listenerNotAvailable();
            }
            return items;
        }
    }

    /** 逐条解析监听者：非对象条目＝形态不符；字段可用什么取什么，缺失保留 null。 */
    private List<NacosConfigListenerItem> parseListenerItems(JsonParser parser) throws IOException {
        List<NacosConfigListenerItem> result = new ArrayList<>();
        int itemCount = 0;
        while (parser.nextToken() != JsonToken.END_ARRAY) {
            if (parser.currentToken() != JsonToken.START_OBJECT
                    || ++itemCount > LISTENER_MAX_ITEMS) {
                throw listenerNotAvailable();
            }
            String ip = null;
            String appName = null;
            String agent = null;
            String md5 = null;
            String status = null;
            while (parser.nextToken() != JsonToken.END_OBJECT) {
                if (parser.currentToken() != JsonToken.FIELD_NAME) {
                    throw listenerNotAvailable();
                }
                String field = parser.currentName();
                JsonToken value = parser.nextToken();
                // 命名漂移归一：不同 Nacos 版本对同一语义的字段名不一致，
                // 先到先得（首个非空命中生效），都缺失则保留 null（诚实）。
                if (isListenerField(field, "ip", "clientIp", "appIP")) {
                    ip = firstText(parser, value, ip);
                } else if (isListenerField(field, "appName", "app")) {
                    appName = firstText(parser, value, appName);
                } else if (isListenerField(field, "agent", "userAgent")) {
                    agent = firstText(parser, value, agent);
                } else if ("md5".equals(field)) {
                    md5 = firstText(parser, value, md5);
                } else if ("status".equals(field)) {
                    status = firstText(parser, value, status);
                } else {
                    parser.skipChildren();
                }
            }
            result.add(new NacosConfigListenerItem(ip, appName, agent, md5, status));
        }
        return result;
    }

    private static boolean isListenerField(String field, String... aliases) {
        for (String alias : aliases) {
            if (alias.equals(field)) {
                return true;
            }
        }
        return false;
    }

    /** 字符串值且当前尚无值才收（首见优先，null 容忍）；其余形态跳过不猜。 */
    private static String firstText(JsonParser parser, JsonToken token, String current)
            throws IOException {
        if (current != null || token != JsonToken.VALUE_STRING) {
            parser.skipChildren();
            return current;
        }
        return parser.getText();
    }

    private static InfrastructureConfigCenterException listenerNotAvailable() {
        return new InfrastructureConfigCenterException(
                InfrastructureConfigCenterErrorCode.LISTENER_NOT_AVAILABLE);
    }

    /**
     * 解析 history 列表响应。任何形态不符（非对象、无 pageItems、条目超 pageSize、
     * 条目不是对象）都按「数据面不支持历史查询」处理——200 但给的不是 history 形态
     * （如网关把未认证请求落到登录页 HTML）就是不可用，不是「没有历史」。
     */
    private ConfigHistoryPage parseHistoryPage(InputStream input, int pageSize)
            throws IOException {
        try (JsonParser parser = jsonFactory.createParser(input)) {
            if (parser.nextToken() != JsonToken.START_OBJECT) {
                throw historyNotAvailable();
            }
            List<NacosConfigHistoryItem> items = new ArrayList<>();
            boolean pageItemsSeen = false;
            long totalCount = -1L;
            int pagesAvailable = -1;
            while (parser.nextToken() != JsonToken.END_OBJECT) {
                if (parser.currentToken() != JsonToken.FIELD_NAME) {
                    throw historyNotAvailable();
                }
                String field = parser.currentName();
                JsonToken value = parser.nextToken();
                if ("pageItems".equals(field)) {
                    if (pageItemsSeen || value != JsonToken.START_ARRAY) {
                        throw historyNotAvailable();
                    }
                    pageItemsSeen = true;
                    parseHistoryItems(parser, pageSize, items);
                } else if ("totalCount".equals(field)) {
                    if (value == JsonToken.VALUE_NUMBER_INT) {
                        totalCount = parser.getLongValue();
                    } else {
                        parser.skipChildren();
                    }
                } else if ("pagesAvailable".equals(field)) {
                    if (value == JsonToken.VALUE_NUMBER_INT) {
                        pagesAvailable = parser.getIntValue();
                    } else {
                        parser.skipChildren();
                    }
                } else {
                    parser.skipChildren();
                }
            }
            if (!pageItemsSeen || parser.nextToken() != null) {
                throw historyNotAvailable();
            }
            return new HistoryPageMetadata(
                    Collections.unmodifiableList(items), totalCount, pagesAvailable);
        }
    }

    /**
     * 解析单条 history 记录（nid 查询）：返回 {@code content} 字段原文。
     * 字段缺失或非字符串＝形态不符 → 不可用（拿不到原文就没有可返回的东西，
     * 绝不回空串冒充「该版本内容为空」）。
     */
    private String parseHistoryContent(InputStream input) throws IOException {
        try (JsonParser parser = jsonFactory.createParser(input)) {
            if (parser.nextToken() != JsonToken.START_OBJECT) {
                throw historyNotAvailable();
            }
            String content = null;
            while (parser.nextToken() != JsonToken.END_OBJECT) {
                if (parser.currentToken() != JsonToken.FIELD_NAME) {
                    throw historyNotAvailable();
                }
                String field = parser.currentName();
                JsonToken value = parser.nextToken();
                if ("content".equals(field)) {
                    if (value != JsonToken.VALUE_STRING) {
                        throw historyNotAvailable();
                    }
                    content = parser.getText();
                } else {
                    parser.skipChildren();
                }
            }
            if (content == null || parser.nextToken() != null) {
                throw historyNotAvailable();
            }
            return content;
        }
    }

    /**
     * 逐条解析历史记录。容错口径：{@code id}（nid）缺失的条目跳过（拿不到 nid
     * 就无法下钻原文，但单条残缺不该废掉整页）；其余字段缺失置 null。
     */
    private void parseHistoryItems(
            JsonParser parser, int pageSize, List<NacosConfigHistoryItem> result)
            throws IOException {
        int itemCount = 0;
        while (parser.nextToken() != JsonToken.END_ARRAY) {
            if (parser.currentToken() != JsonToken.START_OBJECT || ++itemCount > pageSize) {
                throw historyNotAvailable();
            }
            long nid = 0L;
            String lastModifiedAt = null;
            String md5 = null;
            // 操作人三件（2026-11-20）：审计要回答「谁改的」，此前解析器把它们静默丢弃，
            // 服务层自然透传不出。缺失置 null（诚实保留），非字符串形态（畸形响应）跳过不猜。
            String srcUser = null;
            String srcIp = null;
            String opType = null;
            while (parser.nextToken() != JsonToken.END_OBJECT) {
                if (parser.currentToken() != JsonToken.FIELD_NAME) {
                    throw historyNotAvailable();
                }
                String field = parser.currentName();
                JsonToken value = parser.nextToken();
                if ("id".equals(field) || "nid".equals(field)) {
                    if (value == JsonToken.VALUE_NUMBER_INT) {
                        nid = parser.getLongValue();
                    } else {
                        parser.skipChildren();
                    }
                } else if ("lastModifiedTime".equals(field)
                        || "lastModifiedAt".equals(field)) {
                    // 数值（epoch 毫秒）与字符串（ISO/自定义格式）都原样透传：格式
                    // 取决于数据面的序列化配置，这里不猜、不换算时区。
                    if (value == JsonToken.VALUE_STRING) {
                        lastModifiedAt = parser.getText();
                    } else if (value == JsonToken.VALUE_NUMBER_INT) {
                        lastModifiedAt = String.valueOf(parser.getLongValue());
                    } else {
                        parser.skipChildren();
                    }
                } else if ("md5".equals(field)) {
                    if (value == JsonToken.VALUE_STRING) {
                        md5 = parser.getText();
                    } else {
                        parser.skipChildren();
                    }
                } else if ("srcUser".equals(field)) {
                    if (value == JsonToken.VALUE_STRING) {
                        srcUser = parser.getText();
                    } else {
                        parser.skipChildren();
                    }
                } else if ("srcIp".equals(field)) {
                    if (value == JsonToken.VALUE_STRING) {
                        srcIp = parser.getText();
                    } else {
                        parser.skipChildren();
                    }
                } else if ("opType".equals(field)) {
                    // Nacos 的 opType 是短码（I/U/D 等）：字符串原样收；数值形态（个别
                    // 序列化配置）转文本收——语义不因形态而丢，翻译留给呈现层。
                    if (value == JsonToken.VALUE_STRING) {
                        opType = parser.getText();
                    } else if (value == JsonToken.VALUE_NUMBER_INT) {
                        opType = String.valueOf(parser.getIntValue());
                    } else {
                        parser.skipChildren();
                    }
                } else {
                    parser.skipChildren();
                }
            }
            if (nid > 0) {
                result.add(new NacosConfigHistoryItem(
                        nid, lastModifiedAt, md5, srcUser, srcIp, opType));
            }
        }
    }

    /** 一页历史解析结果（对齐 {@link PageMetadata} 的形态，total 类字段 -1=未提供）。 */
    static final class HistoryPageMetadata implements ConfigHistoryPage {
        private final List<NacosConfigHistoryItem> items;
        private final long totalCount;
        private final int pagesAvailable;

        HistoryPageMetadata(List<NacosConfigHistoryItem> items, long totalCount, int pagesAvailable) {
            this.items = items;
            this.totalCount = totalCount;
            this.pagesAvailable = pagesAvailable;
        }

        @Override
        public List<NacosConfigHistoryItem> getItems() {
            return items;
        }

        @Override
        public long getTotalCount() {
            return totalCount;
        }

        @Override
        public int getPagesAvailable() {
            return pagesAvailable;
        }
    }

    private static InfrastructureConfigCenterException historyNotAvailable() {
        return new InfrastructureConfigCenterException(
                InfrastructureConfigCenterErrorCode.HISTORY_NOT_AVAILABLE);
    }

    private HttpURLConnection openSigned(
            AliyunCredentialDomain domain,
            URL url, String namespaceId, String group, String dataId) throws Exception {
        HttpURLConnection connection = connectionFactory.open(url, Proxy.NO_PROXY);
        int timeoutMillis = timeoutMillis();
        connection.setConnectTimeout(timeoutMillis);
        connection.setReadTimeout(timeoutMillis);
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setDoOutput(false);
        connection.setRequestMethod("GET");
        connection.setRequestProperty("Accept", "application/json, text/plain");
        applyAuthHeaders(domain, connection, namespaceId, group, dataId);
        return connection;
    }

    private void applyAuthHeaders(
            AliyunCredentialDomain domain,
            HttpURLConnection connection,
            String namespaceId,
            String group,
            String dataId) {
        Properties authProperties = new Properties();
        try {
            com.aliyun.credentials.Client credential =
                    credentialProvider.create(domain);
            String accessKey = credential == null ? null : credential.getAccessKeyId();
            String secretKey = credential == null ? null : credential.getAccessKeySecret();
            if (!safeHeaderValue(accessKey) || !safeHeaderValue(secretKey)) {
                throw sourceDisabled();
            }
            authProperties.setProperty(PropertyKeyConst.ACCESS_KEY, accessKey);
            authProperties.setProperty(PropertyKeyConst.SECRET_KEY, secretKey);
            RamClientAuthServiceImpl authService = new RamClientAuthServiceImpl();
            if (!Boolean.TRUE.equals(authService.login(authProperties))) {
                throw sourceDisabled();
            }
            RequestResource resource = RequestResource.configBuilder()
                    .setNamespace(namespaceId)
                    .setGroup(group)
                    .setResource(dataId)
                    .build();
            LoginIdentityContext identity =
                    authService.getLoginIdentityContext(resource);
            for (String header : AUTH_HEADERS) {
                String value = identity.getParameter(header);
                if (!safeHeaderValue(value)) {
                    throw sourceDisabled();
                }
                connection.setRequestProperty(header, value);
            }
            // 空分组（= 全分组）必须自己算签名：官方 RAM 插件在 group 为空时把 resource
            // 退化成 `tenant` 本身（签出来是 `tenant+ts`），而 MSE 服务端恒按
            // `tenant + "+" + group` 组织 resource —— 空分组时是 `tenant+`，应为 `tenant++ts`。
            // 两者必然不一致 → 403 `Check Signature failed`，表现为数据面 ACCESS_DENIED。
            // 2026-11-17 生产实测：以 `tenant+` 作 resource 手工签名可被服务端接受。
            if (group == null || group.trim().isEmpty()) {
                connection.setRequestProperty("Spas-Signature",
                        SpasAdapter.signWithHmacSha1Encrypt(namespaceId + "+", secretKey));
            }
        } catch (InfrastructureCatalogException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw sourceDisabled();
        } finally {
            authProperties.clear();
        }
    }

    private List<NacosConfigMetadata> parseMetadata(
            InputStream input, String expectedGroup, int pageSize,
            boolean filterConnectionDataIds) throws IOException {
        return parseMetadataPage(input, expectedGroup, pageSize, filterConnectionDataIds).getItems();
    }

    /**
     * 解析一页配置，**同时把数据面返回的 {@code totalCount} 带出来**。
     *
     * <p>2026-11-13：此前 {@code parseMetadata} 用 {@code skipChildren()} 把 totalCount 整个丢弃，
     * 于是上层只能拿「本页长度」冒充总数——调用方据此判断「还有没有下一页」会在第一页就停。
     * Nacos 的 `search=blur` 响应本来就带 `totalCount`，丢掉纯属解析层疏忽。
     */
    private PageMetadata parseMetadataPage(
            InputStream input, String expectedGroup, int pageSize,
            boolean filterConnectionDataIds) throws IOException {
        try (JsonParser parser = jsonFactory.createParser(input)) {
            if (parser.nextToken() != JsonToken.START_OBJECT) {
                throw discoveryFailed();
            }
            List<NacosConfigMetadata> result = new ArrayList<>();
            boolean pageItemsSeen = false;
            long totalCount = -1L;
            while (parser.nextToken() != JsonToken.END_OBJECT) {
                if (parser.currentToken() != JsonToken.FIELD_NAME) {
                    throw discoveryFailed();
                }
                String field = parser.currentName();
                JsonToken value = parser.nextToken();
                if ("pageItems".equals(field)) {
                    if (pageItemsSeen || value != JsonToken.START_ARRAY) {
                        throw discoveryFailed();
                    }
                    pageItemsSeen = true;
                    parsePageItems(parser, expectedGroup, pageSize, result, filterConnectionDataIds);
                } else if ("totalCount".equals(field)) {
                    if (value == JsonToken.VALUE_NUMBER_INT) {
                        totalCount = parser.getLongValue();
                    } else {
                        // 类型不对就当没给（-1），不猜
                        parser.skipChildren();
                    }
                } else {
                    parser.skipChildren();
                }
            }
            if (!pageItemsSeen || parser.nextToken() != null) {
                throw discoveryFailed();
            }
            return new PageMetadata(Collections.unmodifiableList(result), totalCount);
        }
    }

    /** 一页解析结果：条目 + 数据面声明的总数（-1 表示数据面没给）。 */
    static final class PageMetadata implements ConfigPage {
        private final List<NacosConfigMetadata> items;
        private final long totalCount;

        PageMetadata(List<NacosConfigMetadata> items, long totalCount) {
            this.items = items;
            this.totalCount = totalCount;
        }

        @Override
        public List<NacosConfigMetadata> getItems() {
            return items;
        }

        @Override
        public long getTotalCount() {
            return totalCount;
        }
    }

    private void parsePageItems(
            JsonParser parser,
            String expectedGroup,
            int pageSize,
            List<NacosConfigMetadata> result,
            boolean filterConnectionDataIds) throws IOException {
        int itemCount = 0;
        while (parser.nextToken() != JsonToken.END_ARRAY) {
            if (parser.currentToken() != JsonToken.START_OBJECT || ++itemCount > pageSize) {
                throw discoveryFailed();
            }
            String dataId = null;
            String group = null;
            String md5 = null;
            Long lastModifiedMillis = null;
            while (parser.nextToken() != JsonToken.END_OBJECT) {
                if (parser.currentToken() != JsonToken.FIELD_NAME) {
                    throw discoveryFailed();
                }
                String field = parser.currentName();
                JsonToken value = parser.nextToken();
                if ("dataId".equals(field)) {
                    dataId = requireText(parser, value);
                } else if ("group".equals(field)) {
                    group = requireText(parser, value);
                } else if ("md5".equals(field)) {
                    // 2026-11-21 写侧闭环（最近变更列）：防御性解析——字段形态不对就当没给，
                    // 不猜不伪造（判例同 totalCount 的「类型不对当 -1」）。
                    if (value == JsonToken.VALUE_STRING) {
                        md5 = parser.getText();
                    } else {
                        parser.skipChildren();
                    }
                } else if ("mtime".equals(field) || "lastModifiedTime".equals(field)) {
                    if (value == JsonToken.VALUE_NUMBER_INT) {
                        long millis = parser.getLongValue();
                        // Nacos v1/v2 的 mtime 单位漂移（秒 vs 毫秒）防御：< 10^12 视为秒
                        lastModifiedMillis = millis < 1_000_000_000_000L
                                ? Long.valueOf(millis * 1000L) : Long.valueOf(millis);
                    } else {
                        parser.skipChildren();
                    }
                } else {
                    parser.skipChildren();
                }
            }
            if (!WILDCARD_GROUP.equals(expectedGroup) && !expectedGroup.equals(group)) {
                throw discoveryFailed();
            }
            if (!filterConnectionDataIds || isConnectionDataId(dataId)) {
                result.add(new NacosConfigMetadata(
                        dataId, group, formatOf(dataId), md5, lastModifiedMillis));
            }
        }
    }

    private String requireText(JsonParser parser, JsonToken token) throws IOException {
        if (token != JsonToken.VALUE_STRING) {
            throw discoveryFailed();
        }
        String value = parser.getText();
        if (!safeCoordinate(value)) {
            throw discoveryFailed();
        }
        return value;
    }

    private void validateListCoordinates(
            AliyunCredentialDomain domain,
            String serverAddress, String instanceId, String namespaceId, String group) {
        validateEndpointCoordinates(domain, serverAddress, instanceId, namespaceId);
        if (!WILDCARD_GROUP.equals(group) && !safeCoordinate(group)) {
            throw registrationInvalid();
        }
    }

    private void validateExactCoordinates(
            AliyunCredentialDomain domain,
            String serverAddress, String instanceId, String namespaceId, String group) {
        validateEndpointCoordinates(domain, serverAddress, instanceId, namespaceId);
        if (!safeCoordinate(group)) {
            throw registrationInvalid();
        }
    }

    private void validateEndpointCoordinates(
            AliyunCredentialDomain domain,
            String serverAddress, String instanceId, String namespaceId) {
        if (serverAddress == null || instanceId == null
                || !INSTANCE_ID.matcher(instanceId).matches()
                || !(instanceId + MSE_HOST_SUFFIX).equals(serverAddress)
                || namespaceId == null
                || !namespaceAllowed(domain, namespaceId)) {
            throw registrationInvalid();
        }
    }

    private boolean namespaceAllowed(
            AliyunCredentialDomain domain, String namespaceId) {
        if (domain == AliyunCredentialDomain.TEST) {
            return TEST_NAMESPACE.matcher(namespaceId).matches();
        }
        if (domain == AliyunCredentialDomain.PROD) {
            return safeCoordinate(namespaceId);
        }
        return false;
    }

    public List<NacosConfigMetadata> listConfigs(
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            int pageNum,
            int pageSize) {
        return listConfigs(AliyunCredentialDomain.TEST, serverAddress, instanceId,
                namespaceId, group, pageNum, pageSize);
    }

    public String getConfigContent(
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataId) {
        return getConfigContent(AliyunCredentialDomain.TEST, serverAddress, instanceId,
                namespaceId, group, dataId);
    }

    private boolean safeCoordinate(String value) {
        return value != null
                && value.equals(value.trim())
                && value.equals(Normalizer.normalize(value, Normalizer.Form.NFC))
                && COORDINATE.matcher(value).matches();
    }

    private boolean isConnectionDataId(String dataId) {
        return dataId != null
                && dataId.equals(dataId.trim())
                && dataId.equals(Normalizer.normalize(dataId, Normalizer.Form.NFC))
                && CONNECTION_DATA_ID.matcher(dataId).matches();
    }

    private String formatOf(String dataId) {
        return dataId.substring(dataId.lastIndexOf('.') + 1)
                .toLowerCase(Locale.ROOT);
    }

    private URL requestUrl(String path, String serverAddress, String... query) {
        try {
            StringBuilder builder = new StringBuilder(
                    "http://").append(serverAddress).append(path).append('?');
            for (int index = 0; index < query.length; index += 2) {
                if (index > 0) {
                    builder.append('&');
                }
                builder.append(encode(query[index]))
                        .append('=')
                        .append(encode(query[index + 1]));
            }
            return new URL(builder.toString());
        } catch (Exception exception) {
            throw registrationInvalid();
        }
    }

    private String encode(String value) throws Exception {
        return URLEncoder.encode(value, StandardCharsets.UTF_8.name());
    }

    private int timeoutMillis() {
        int seconds = properties == null ? 0 : properties.getRequestTimeoutSeconds();
        if (seconds < 1 || seconds > 60) {
            throw registrationInvalid();
        }
        return seconds * 1000;
    }

    private void requireOk(HttpURLConnection connection) throws IOException {
        if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
            throw discoveryFailed();
        }
    }

    private void requireContentLength(HttpURLConnection connection, int maximum) {
        long contentLength = connection.getContentLengthLong();
        if (contentLength > maximum) {
            throw discoveryFailed();
        }
    }

    private boolean safeHeaderValue(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        for (int index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                return false;
            }
        }
        return true;
    }

    private byte[] readAll(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int count;
        while ((count = input.read(buffer)) != -1) {
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }

    private String decodeUtf8(byte[] bytes) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString();
    }

    private InfrastructureCatalogException registrationInvalid() {
        return new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
    }

    private InfrastructureCatalogException sourceDisabled() {
        return new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.SOURCE_DISABLED);
    }

    private static InfrastructureCatalogException discoveryFailed() {
        return new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED);
    }

    @FunctionalInterface
    interface ConnectionFactory {
        HttpURLConnection open(URL url, Proxy proxy) throws IOException;
    }

    private static final class BoundedInputStream extends FilterInputStream {
        private long remaining;

        private BoundedInputStream(InputStream input, long maximumBytes) {
            super(input);
            this.remaining = maximumBytes;
        }

        @Override
        public int read() throws IOException {
            if (remaining == 0) {
                if (super.read() == -1) {
                    return -1;
                }
                throw new IOException("response exceeds limit");
            }
            int value = super.read();
            if (value != -1) {
                remaining--;
            }
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (remaining == 0) {
                if (super.read() == -1) {
                    return -1;
                }
                throw new IOException("response exceeds limit");
            }
            int allowed = (int) Math.min(length, remaining);
            int count = super.read(buffer, offset, allowed);
            if (count != -1) {
                remaining -= count;
            }
            return count;
        }
    }
}
