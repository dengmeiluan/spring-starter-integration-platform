import { readFileSync } from 'node:fs';
import { stripComments } from './sourceText.ts';

const read = (path: string) => readFileSync(new URL(path, import.meta.url), 'utf8');

const CONNECTION_IMPLEMENTATION_FILES = [
  '../../src/features/connections/connectionPageModel.ts',
  '../../src/features/connections/connectionColumns.tsx',
  '../../src/features/connections/connectionColumnRenderers.tsx',
  '../../src/features/connections/useConnectionsPage.tsx',
  '../../src/features/connections/ConnectionsToolbar.tsx',
  '../../src/features/connections/ConnectionsBatchActions.tsx',
  '../../src/features/connections/ConnectionsResults.tsx',
  '../../src/features/connections/ConnectionsDrawerHost.tsx',
];

/** Connection-page source contracts follow the shell and its extracted feature modules. */
export function connectionsImplementationRawSource(): string {
  return [
    read('../../src/pages/ConnectionsPage.tsx'),
    ...CONNECTION_IMPLEMENTATION_FILES.map((path) => read(path)),
  ].join('\n');
}

export function connectionsImplementationSource(): string {
  return stripComments(connectionsImplementationRawSource());
}

export function connectionsImplementationModuleFiles(): readonly string[] {
  return [
    'src/pages/ConnectionsPage.tsx',
    ...CONNECTION_IMPLEMENTATION_FILES.map((path) => path.replace('../../src/', 'src/')),
  ];
}
