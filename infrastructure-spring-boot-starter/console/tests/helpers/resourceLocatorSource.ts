import { readFileSync } from 'node:fs';
import { stripComments } from './sourceText.ts';

const read = (path: string) => readFileSync(new URL(path, import.meta.url), 'utf8');

/** Source-contract tests follow the page across its page shell and resource detail-tab module. */
export function resourceLocatorImplementationRawSource(): string {
  return [
    read('../../src/pages/ResourceLocatorPage.tsx'),
    read('../../src/features/resource-locator/ResourceDetailTabs.tsx'),
    read('../../src/features/resource-locator/resourceColumns.tsx'),
  ].join('\n');
}

export function resourceLocatorImplementationSource(): string {
  return stripComments(resourceLocatorImplementationRawSource());
}

export function resourceLocatorColumnsSource(): string {
  return stripComments(read('../../src/features/resource-locator/resourceColumns.tsx'));
}
