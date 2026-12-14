import type { ReactNode } from 'react';

/** 主配置列表的页面区域边界，统一承载空态、加载态和列表内容。 */
export default function ConfigEntriesPanel({ children, hidden = false }: { children: ReactNode; hidden?: boolean }) {
  return (
    <section className="config-center-main" hidden={hidden} aria-label="配置文件列表">
      {children}
    </section>
  );
}
