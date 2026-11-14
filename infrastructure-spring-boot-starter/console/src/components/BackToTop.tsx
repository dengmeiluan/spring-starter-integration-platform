import { useCallback, useEffect, useRef, useState } from 'react';
import { UpOutlined } from '@ant-design/icons';
import { Tooltip } from 'antd';

/**
 * 深滚动"回到顶部"悬浮钮（2.0.19 交互打磨）：
 * 表体滚动超过一屏才出现，回到顶部后自动隐藏。滚动容器由调用方给出
 * （连接中心 = .ant-table-content，资源中心 = .ant-table-body——两页的
 * 内滚架构不同）。挂接采用短轮询而非固定延时：表格数据是异步渲染的，
 * 容器在首帧还不存在。
 */
export function BackToTop({ resolveScrollContainer }: {
  resolveScrollContainer: () => HTMLElement | null;
}) {
  const [visible, setVisible] = useState(false);
  const resolveRef = useRef(resolveScrollContainer);
  resolveRef.current = resolveScrollContainer;

  useEffect(() => {
    let container: HTMLElement | null = null;
    let raf = 0;
    let poll = 0;
    let pollCount = 0;
    const onScroll = () => {
      cancelAnimationFrame(raf);
      raf = requestAnimationFrame(() => {
        setVisible(!!container && container.scrollTop > container.clientHeight);
      });
    };
    const attach = () => {
      const candidate = resolveRef.current();
      if (candidate && candidate === container) {
        return;
      }
      container?.removeEventListener('scroll', onScroll);
      container = candidate;
      if (container) {
        container.addEventListener('scroll', onScroll, { passive: true });
        onScroll();
        return;
      }
      // 容器晚于挂载出现（数据加载后渲染），1s 间隔最多等 10 次
      if (pollCount++ < 10) {
        poll = window.setTimeout(attach, 1000);
      }
    };
    attach();
    // 虚拟模式下 antd 会替换滚动容器节点：解析结果变化即重挂监听——
    // 否则监听滞留离场节点，visible 冻结（按钮不再随深滚出现/隐藏）
    const revalidate = window.setInterval(attach, 2000);
    return () => {
      window.clearTimeout(poll);
      window.clearInterval(revalidate);
      cancelAnimationFrame(raf);
      container?.removeEventListener('scroll', onScroll);
    };
  }, []);

  const backToTop = useCallback(() => {
    const el = resolveRef.current();
    el?.scrollTo({ top: 0, behavior: 'smooth' });
  }, []);

  if (!visible) {
    return null;
  }
  return (
    <Tooltip title="回到顶部" placement="left">
      <button
        type="button"
        className="infra-back-to-top"
        aria-label="回到顶部"
        onClick={backToTop}
      >
        <UpOutlined />
      </button>
    </Tooltip>
  );
}
