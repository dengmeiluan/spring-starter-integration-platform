import { useEffect, useRef } from 'react';
import { createAutoRefreshController, type AutoRefreshController } from '../features/table-align/autoRefreshCore';

/* 二百四十四批（G 批）：autoRefreshCore 的 React 薄壳（核心注释承诺的落点，
   es useAutoRefresh 232 批对位——档位 0=关不默认开/tick 再验 guard/可见性）。
   职责只有生命周期接线：mount 创建控制器、unmount stop、visibilitychange
   转发 setVisible、on/intervalSec 变化 restart。tick/guard/档位走 ref 读最新值，
   不进依赖数组（回调身份变化不重建定时器）。 */

export function useAutoRefreshX(opts: {
  /** 档位秒数；0=关 */
  intervalSec: number;
  /** tick 动作（调用方给「保页码静默重拉」的加载函数） */
  tick: () => void | Promise<void>;
  /** tick 再验（如请求在途/loading 时跳过本轮），缺省恒 true */
  guard?: () => boolean;
  /** KeepAlive 页面可见态；false 时自动暂停轮询，缺省 true */
  active?: boolean;
}) {
  const active = opts.active ?? true;
  const activeRef = useRef(active);
  activeRef.current = active;
  const tickRef = useRef(opts.tick);
  tickRef.current = opts.tick;
  const guardRef = useRef(opts.guard);
  guardRef.current = opts.guard;
  const intervalSecRef = useRef(opts.intervalSec);
  intervalSecRef.current = opts.intervalSec;
  const ctrlRef = useRef<AutoRefreshController | null>(null);
  if (ctrlRef.current === null) {
    ctrlRef.current = createAutoRefreshController(
      () => tickRef.current(),
      {
        ms: () => intervalSecRef.current * 1000,
        guard: () => (guardRef.current ? guardRef.current() : true),
      },
    );
  }

  useEffect(() => {
    const ctrl = ctrlRef.current!;
    const syncVisibility = () => ctrl.setVisible(!document.hidden && activeRef.current);
    syncVisibility();
    document.addEventListener('visibilitychange', syncVisibility);
    return () => {
      document.removeEventListener('visibilitychange', syncVisibility);
      ctrl.stop();
    };
  }, []);

  useEffect(() => {
    ctrlRef.current!.setVisible(!document.hidden && active);
  }, [active]);

  useEffect(() => {
    const ctrl = ctrlRef.current!;
    ctrl.setOn(opts.intervalSec > 0);
    ctrl.restart();
  }, [opts.intervalSec]);

  return ctrlRef.current;
}
