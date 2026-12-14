import type { ReactNode } from 'react';

/** 跨命名空间分组索引区域边界。 */
export default function ConfigGroupsPanel({ children, hidden = false }: { children: ReactNode; hidden?: boolean }) {
  return (
    <section className="config-center-groups-panel" hidden={hidden} aria-label="跨命名空间分组">
      {children}
    </section>
  );
}
