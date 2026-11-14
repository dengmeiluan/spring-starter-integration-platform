import type { InfrastructureConnectionVO } from '../../api/infrastructure';

export type ConnectionCopyField =
  | 'environment'
  | 'providerType'
  | 'productType'
  | 'displayName'
  | 'nacosServerAddress'
  | 'namespaceName'
  | 'namespaceId'
  | 'group'
  | 'dataId'
  | 'endpointSummary'
  | 'principalSummary'
  | 'configFormat';

export const DEFAULT_CONNECTION_COPY_FIELDS: ConnectionCopyField[] = [
  'environment',
  'providerType',
  'productType',
  'displayName',
  'nacosServerAddress',
  'namespaceId',
  'namespaceName',
  'group',
  'dataId',
  'endpointSummary',
  'principalSummary',
  'configFormat',
];

const FIELD_LABELS: Record<ConnectionCopyField, string> = {
  environment: '环境',
  providerType: 'Provider',
  productType: '产品',
  displayName: '连接名称',
  nacosServerAddress: 'Nacos 地址',
  namespaceName: 'Namespace 名称',
  namespaceId: 'Namespace ID',
  group: 'Group',
  dataId: 'Data ID',
  endpointSummary: '安全端点',
  principalSummary: '账号摘要',
  configFormat: '配置格式',
};

const FIELD_VALUES: Record<ConnectionCopyField, (record: InfrastructureConnectionVO) => string | null | undefined> = {
  environment: (record) => record.environment,
  providerType: (record) => record.providerType,
  productType: (record) => record.productType,
  displayName: (record) => record.displayName,
  nacosServerAddress: (record) => record.nacosServerAddress,
  namespaceName: (record) => record.namespaceName || record.namespace,
  namespaceId: (record) => record.namespaceId,
  group: (record) => record.group,
  dataId: (record) => record.dataId,
  endpointSummary: (record) => record.endpointSummary,
  principalSummary: (record) => record.principalSummary,
  configFormat: (record) => record.configFormat,
};

const hasCredentialInAuthority = (value: string) => (
  /^[a-z][a-z\d+.-]*:\/\/[^/?#\s]*@/i.test(value)
);

const normalizeSafeValue = (value: string | null | undefined) => {
  const normalized = value?.trim() || '';
  if (!normalized || normalized === '-' || /^(?:\*+|•+)$/.test(normalized)) {
    return '';
  }
  if (hasCredentialInAuthority(normalized)) {
    return '';
  }
  return normalized.replace(/[\t\r\n]+/g, ' ');
};

export const connectionCopyFieldOptions = () => (
  DEFAULT_CONNECTION_COPY_FIELDS.map((value) => ({
    label: FIELD_LABELS[value],
    value,
  }))
);

export interface SafeConnectionFieldCopyResult {
  text: string;
  copiedCount: number;
  excludedCount: number;
}

export const buildSafeConnectionFieldCopy = (
  records: InfrastructureConnectionVO[],
  fields: ConnectionCopyField[],
): SafeConnectionFieldCopyResult => {
  const selectedFields = [...new Set(fields)].filter((field) => FIELD_VALUES[field]);
  if (!selectedFields.length) {
    return { text: '', copiedCount: 0, excludedCount: records.length };
  }

  let excludedCount = 0;
  const rows = records.flatMap((record) => {
    const values = selectedFields.map((field) => normalizeSafeValue(FIELD_VALUES[field](record)));
    if (values.every((value) => !value)) {
      excludedCount += 1;
      return [];
    }
    return [values];
  });

  const text = selectedFields.length === 1
    ? rows.map((row) => row[0]).join('\n')
    : [
      selectedFields.map((field) => FIELD_LABELS[field]).join('\t'),
      ...rows.map((row) => row.join('\t')),
    ].join('\n');

  return { text, copiedCount: rows.length, excludedCount };
};
