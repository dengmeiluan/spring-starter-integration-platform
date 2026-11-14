import type {
  InfrastructureConnectionVO,
  InfrastructureTemplateCompatibility,
  InfrastructureTemplateKey,
} from '../../api/infrastructure';

export interface ConnectionTemplateTarget {
  id: string;
  group: string;
  label: string;
  description: string;
  compatibility: InfrastructureTemplateCompatibility;
  key: InfrastructureTemplateKey;
}

const template = (
  id: string,
  group: string,
  label: string,
  description: string,
  compatibility: InfrastructureTemplateCompatibility,
  productType: string,
  stack: string,
  stackVersion: string,
  outputFormat: string,
  credentialMode = 'ENV_REFERENCE',
): ConnectionTemplateTarget => ({
  id,
  group,
  label,
  description,
  compatibility,
  key: { productType, stack, stackVersion, outputFormat, credentialMode },
});

export const CONNECTION_TEMPLATE_TARGETS: readonly ConnectionTemplateTarget[] = [
  template('spring-boot-2.3-properties', '框架配置', 'Spring Boot 2.3.12 / Properties', '生成 bootstrap.properties、应用配置和安全清单', 'NATIVE_TEMPLATE', 'NACOS', 'SPRING_BOOT', '2.3.12.RELEASE', 'PROPERTIES'),
  template('spring-boot-2.4-properties', '框架配置', 'Spring Boot 2.4+ / Properties', '生成 Config Import Properties 配置', 'NATIVE_TEMPLATE', 'NACOS', 'SPRING_BOOT', '2.4+', 'PROPERTIES'),
  template('jdbc-properties', '框架配置', 'JDBC / Properties', '生成 Spring datasource Properties', 'NATIVE_TEMPLATE', 'DATABASE', 'SPRING_BOOT', '2.3.12.RELEASE', 'PROPERTIES'),
  template('jdbc-yaml', '框架配置', 'JDBC / YAML', '生成 Spring datasource YAML', 'NATIVE_TEMPLATE', 'DATABASE', 'SPRING_BOOT', 'ANY', 'YAML'),
  template('python-sqlalchemy', '语言客户端', 'Python / SQLAlchemy', '生成数据库环境变量模板', 'NATIVE_TEMPLATE', 'DATABASE', 'PYTHON', '3', 'ENV'),
  template('python-redis', '语言客户端', 'Python / Redis', '生成 Redis 环境变量模板', 'NATIVE_TEMPLATE', 'REDIS', 'PYTHON', '3', 'ENV'),
  template('python-elasticsearch', '语言客户端', 'Python / Elasticsearch', '生成 Elasticsearch 环境变量模板', 'NATIVE_TEMPLATE', 'ELASTICSEARCH', 'PYTHON', '3', 'ENV'),
  template('python-kafka', '语言客户端', 'Python / Kafka', '生成 Kafka 环境变量模板', 'NATIVE_TEMPLATE', 'KAFKA', 'PYTHON', '3', 'ENV'),
  template('node-env', '语言客户端', 'Node.js / Environment', '生成通用 .env.example', 'NATIVE_TEMPLATE', 'GENERIC', 'NODE_JS', 'LTS', 'ENV'),
  template('node-json', '语言客户端', 'Node.js / JSON', '生成通用连接 JSON 模板', 'NATIVE_TEMPLATE', 'GENERIC', 'NODE_JS', 'LTS', 'JSON'),
  template('datagrip-assisted', '数据库工具', 'DataGrip', '提供经过权限控制的字段映射和辅助复制', 'ASSISTED_COPY', 'DATABASE', 'DATAGRIP', 'VERSION_PENDING', 'FIELD_MAP'),
  template('dbeaver-assisted', '数据库工具', 'DBeaver', '提供经过权限控制的字段映射和辅助复制', 'ASSISTED_COPY', 'DATABASE', 'DBEAVER', 'VERSION_PENDING', 'FIELD_MAP'),
  template('navicat-assisted', '数据库工具', 'Navicat', '不伪造本地加密密码文件，仅提供辅助复制', 'ASSISTED_COPY', 'DATABASE', 'NAVICAT', 'VERSION_PENDING', 'FIELD_MAP'),
  template('redis-uri', '缓存与搜索工具', 'Redis URI', '生成标准 Redis URI 模板', 'NATIVE_TEMPLATE', 'REDIS', 'REDIS_CLIENT', 'ANY', 'URI'),
  template('redis-desktop-assisted', '缓存与搜索工具', 'Redis Desktop', '提供主机、端口、账号和密码字段映射', 'ASSISTED_COPY', 'REDIS', 'REDIS_DESKTOP', 'VERSION_PENDING', 'FIELD_MAP'),
  template('elasticsearch-desktop-assisted', '缓存与搜索工具', 'Elasticsearch Desktop', '提供端点和认证字段映射', 'ASSISTED_COPY', 'ELASTICSEARCH', 'ELASTICSEARCH_DESKTOP', 'VERSION_PENDING', 'FIELD_MAP'),
  template('kafka-client-properties', '消息客户端', 'Kafka Client / Properties', '生成 Java Kafka Client Properties', 'NATIVE_TEMPLATE', 'KAFKA', 'JAVA_CLIENT', 'ANY', 'PROPERTIES'),
  template('rocketmq-client-properties', '消息客户端', 'RocketMQ Client / Properties', '生成 RocketMQ Client Properties', 'NATIVE_TEMPLATE', 'ROCKETMQ', 'JAVA_CLIENT', 'ANY', 'PROPERTIES'),
  template('nacos-coordinates', '安全清单', 'Nacos 安全坐标', '生成不含秘密的 Nacos 坐标 JSON', 'NATIVE_TEMPLATE', 'NACOS', 'NATIVE', 'ANY', 'JSON', 'SAFE_METADATA'),
] as const;

/**
 * 2.0.35 导出三大类（用户决策：只保留 JSON / Properties / Nacos 三大类）：
 * 19 个目标工具勾选是过度设计——按产物格式收敛为三个家族，选择即家族，
 * 家族内的具体模板自动全选。ASSISTED_COPY 工具组（DataGrip/DBeaver/Navicat/
 * RedisDesktop/ESDesktop，均 VERSION_PENDING 未完成）整组下线不再可选。
 */
export type ConnectionTemplateFamily = 'PROPERTIES' | 'MACHINE_JSON' | 'NACOS_COORDINATES';

export const CONNECTION_TEMPLATE_FAMILY_LABELS: Record<ConnectionTemplateFamily, string> = {
  PROPERTIES: 'Properties 配置',
  MACHINE_JSON: 'JSON / 机器可读',
  NACOS_COORDINATES: 'Nacos 安全坐标',
};

export const templateFamilyOf = (key: InfrastructureTemplateKey): ConnectionTemplateFamily | null => {
  const target = CONNECTION_TEMPLATE_TARGETS.find((t) =>
    t.key.productType === key.productType
    && t.key.stack === key.stack
    && t.key.stackVersion === key.stackVersion
    && t.key.outputFormat === key.outputFormat);
  if (!target || target.compatibility === 'ASSISTED_COPY') {
    return null;
  }
  if (target.id === 'nacos-coordinates') {
    return 'NACOS_COORDINATES';
  }
  // 2.0.37 用户决策：Properties 家族只保留 Spring Boot 2.3.12 一个模板；
  // 其余 PROPERTIES 产物模板(2.4+/JDBC/Kafka/RocketMQ)不再出现在导出选择面
  if (target.id === 'spring-boot-2.3-properties') {
    return 'PROPERTIES';
  }
  return target.key.outputFormat === 'PROPERTIES' ? null : 'MACHINE_JSON';
};

export const templateKeysOfFamily = (family: ConnectionTemplateFamily): InfrastructureTemplateKey[] =>
  CONNECTION_TEMPLATE_TARGETS
    .filter((t) => t.compatibility !== 'ASSISTED_COPY' && templateFamilyOf(t.key) === family)
    .map((t) => t.key);

export const DEFAULT_CONNECTION_TEMPLATE: InfrastructureTemplateKey = {
  productType: 'NACOS',
  stack: 'SPRING_BOOT',
  stackVersion: '2.3.12.RELEASE',
  outputFormat: 'PROPERTIES',
  credentialMode: 'ENV_REFERENCE',
};

export const DEFAULT_CONNECTION_TEMPLATE_ID = 'spring-boot-2.3-properties';

export function connectionTemplateTargetById(id: string) {
  return CONNECTION_TEMPLATE_TARGETS.find((target) => target.id === id);
}

export function connectionTemplateSelectOptions(
  targets: readonly ConnectionTemplateTarget[] = CONNECTION_TEMPLATE_TARGETS,
) {
  const groups = new Map<string, Array<{ label: string; value: string; title: string }>>();
  targets.forEach((target) => {
    const options = groups.get(target.group) || [];
    options.push({
      label: `${target.label} · ${templateCompatibilityLabel(target.compatibility)}`,
      value: target.id,
      title: target.description,
    });
    groups.set(target.group, options);
  });
  return Array.from(groups, ([label, options]) => ({ label, options }));
}

export function connectionTemplateTargetsForConnection(
  connection: InfrastructureConnectionVO,
) {
  return CONNECTION_TEMPLATE_TARGETS.filter((target) => {
    const product = target.key.productType;
    if (product === 'GENERIC') return true;
    if (product === 'NACOS') {
      return Boolean(connection.nacosServerAddress && connection.namespaceId);
    }
    if (product === 'DATABASE') return connection.architectureType === 'DATABASE';
    return product === connection.productType;
  });
}

export function connectionTemplateLabel(key: InfrastructureTemplateKey) {
  if (key.productType === 'DATABASE' && key.stack === 'SPRING_BOOT') {
    return `JDBC / ${formatLabel(key.outputFormat)}`;
  }
  if (
    key.stack === 'SPRING_BOOT'
    && key.stackVersion === '2.3.12.RELEASE'
    && key.outputFormat === 'PROPERTIES'
  ) {
    return 'Spring Boot 2.3.12 / Properties';
  }
  if (key.stack === 'SPRING_BOOT' && key.stackVersion === '2.4+') {
    return `Spring Boot 2.4+ / ${formatLabel(key.outputFormat)}`;
  }
  return `${stackLabel(key.stack)} / ${formatLabel(key.outputFormat)}`;
}

export function templateCompatibilityLabel(
  compatibility: InfrastructureTemplateCompatibility,
) {
  const labels: Record<InfrastructureTemplateCompatibility, string> = {
    NATIVE_TEMPLATE: '原生模板',
    VALIDATED_IMPORT: '已验证导入',
    ASSISTED_COPY: '辅助复制',
    UNSUPPORTED: '暂不支持',
  };
  return labels[compatibility];
}

export function templateCompatibilityDescription(
  compatibility: InfrastructureTemplateCompatibility,
) {
  const descriptions: Record<InfrastructureTemplateCompatibility, string> = {
    NATIVE_TEMPLATE: '平台生成标准文本配置，可直接用于对应框架或客户端。',
    VALIDATED_IMPORT: '已针对标注的工具版本完成真实导入验证。',
    ASSISTED_COPY: '提供字段映射与受控复制，请在目标工具中人工确认。',
    UNSUPPORTED: '当前不能可靠生成该格式，请改用安全坐标或其他模板。',
  };
  return descriptions[compatibility];
}

export function canClaimNativeImport(
  compatibility: InfrastructureTemplateCompatibility,
) {
  return compatibility === 'NATIVE_TEMPLATE'
    || compatibility === 'VALIDATED_IMPORT';
}

function stackLabel(stack: string) {
  const labels: Record<string, string> = {
    SPRING_BOOT: 'Spring Boot',
    JAVA_CLIENT: 'Java Client',
    PYTHON: 'Python',
    NODE_JS: 'Node.js',
    DATAGRIP: 'DataGrip',
    DBEAVER: 'DBeaver',
    NAVICAT: 'Navicat',
    REDIS_CLIENT: 'Redis Client',
    REDIS_DESKTOP: 'Redis Desktop',
    ELASTICSEARCH_DESKTOP: 'Elasticsearch Desktop',
    NATIVE: 'Nacos',
  };
  return labels[stack] || stack;
}

function formatLabel(format: string) {
  const labels: Record<string, string> = {
    PROPERTIES: 'Properties',
    YAML: 'YAML',
    JSON: 'JSON',
    ENV: 'Environment',
    URI: 'URI',
    FIELD_MAP: 'Field Map',
  };
  return labels[format] || format;
}
