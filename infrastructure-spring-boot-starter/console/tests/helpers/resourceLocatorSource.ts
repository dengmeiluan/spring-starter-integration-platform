import { readFileSync } from 'node:fs';
import { stripComments } from './sourceText.ts';

const read = (path: string) => readFileSync(new URL(path, import.meta.url), 'utf8');

/** Source-contract tests follow the resource page across its state hook, shell, and extracted surfaces. */
export function resourceLocatorImplementationRawSource(): string {
  return [
    read('../../src/pages/ResourceLocatorPage.tsx'),
    read('../../src/features/resource-locator/useResourceLocatorPage.tsx'),
    read('../../src/features/resource-locator/resourcePageModel.tsx'),
    read('../../src/features/resource-locator/ResourceLocatorReadout.tsx'),
    read('../../src/features/resource-locator/ResourceLocatorToolbar.tsx'),
    read('../../src/features/resource-locator/ResourceLocatorActiveFilters.tsx'),
    read('../../src/features/resource-locator/ResourceLocatorNoticeStrip.tsx'),
    read('../../src/features/resource-locator/ResourceLocatorResults.tsx'),
    read('../../src/features/resource-locator/ResourceLocatorDrawerHost.tsx'),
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
