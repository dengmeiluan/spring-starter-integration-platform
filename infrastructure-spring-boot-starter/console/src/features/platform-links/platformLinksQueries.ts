import { queryOptions } from '@tanstack/react-query';
import { listPlatformLinks } from '../../api/infrastructure';
import { getSourcesSessionScope } from '../sources/sourcesQueries';

export const platformLinksKeys = {
  list: (scope: number) => ['infrastructure', 'platform-links', scope] as const,
};

export function platformLinksQueryOptions(scope = getSourcesSessionScope()) {
  return queryOptions({
    queryKey: platformLinksKeys.list(scope),
    queryFn: ({ signal }) => listPlatformLinks(signal),
  });
}
