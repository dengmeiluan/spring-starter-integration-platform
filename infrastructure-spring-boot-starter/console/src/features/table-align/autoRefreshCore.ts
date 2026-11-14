/* 二百三十八批 I2：自动刷新控制器纯对象核心（es useAutoRefresh 的框架无关版）。
   tick 时再验 on/pageVisible/guard，任一不满足跳过本轮不补跑；
   start 幂等（先 stop 再排）。React 薄壳（src/hooks/useAutoRefreshX.ts）只做
   生命周期接线：mount/unmount + visibilitychange 转发到 setVisible。 */

export interface AutoRefreshController {
  readonly on: boolean;
  setVisible: (visible: boolean) => void;
  setOn: (v: boolean) => void;
  restart: () => void;
  stop: () => void;
  /** 测试探针：当前是否有活动定时器 */
  readonly running: boolean;
}

export function createAutoRefreshController(
  fn: () => void | Promise<void>,
  opts: { ms: () => number; guard?: () => boolean; isVisible?: () => boolean },
): AutoRefreshController {
  const visibleOf = opts.isVisible ?? (() => typeof document === 'undefined' || !document.hidden);
  let on = false;
  let visible = visibleOf();
  let timer: ReturnType<typeof setInterval> | null = null;
  const api: AutoRefreshController = {
    get on() { return on; },
    get running() { return timer !== null; },
    setVisible(v: boolean) {
      visible = v;
      if (v && on) start(); else stop();
    },
    setOn(v: boolean) {
      on = v;
      v ? start() : stop();
    },
    restart() { if (on) start(); },
    stop,
  };
  function stop() {
    if (timer) { clearInterval(timer); timer = null; }
  }
  function start() {
    stop();
    const ms = opts.ms();
    if (!on || !ms || ms <= 0) return;
    timer = setInterval(() => {
      if (!on || !visible) return;
      if (opts.guard && !opts.guard()) return;
      void fn();
    }, ms);
  }
  return api;
}
