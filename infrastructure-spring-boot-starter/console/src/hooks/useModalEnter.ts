import { useCallback } from 'react';
import type { KeyboardEvent as ReactKeyboardEvent } from 'react';

/**
 * 表单弹窗的 Enter=提交（2026-11-19，CMP R10，对标 ES 控制台法则 20）。
 *
 * <h3>为什么要这个 hook</h3>
 * 中文输入法下回车的第一身份是「选词/上屏」，不是「提交」——把 Enter 直接接成提交，
 * 用户在名称框里敲完最后一个词按回车，表单会在词还没上屏时就把半截输入提交出去
 * （签发出来一个名字缺一截的 key，就是一次真实事故）。ES 控制台法则 20 把这件事
 * 定成纪律：表单弹窗 Enter=提交，但必须过三道闸，全过才 preventDefault + onSubmit：
 * <ol>
 *   <li><b>IME 组合守卫</b>：event.isComposing 或 keyCode===229（老 Safari 组合期回车
 *       只给 229、不给 isComposing，两种形态都要挡）直接放行，不吞事件；</li>
 *   <li><b>can() 闸</b>：校验不过/提交在途/会话失效时禁提，不吞事件；</li>
 *   <li><b>确认层让路</b>：页面上有 antd 确认弹层（.ant-modal-confirm /
 *       .ant-popover-confirm）在场时，Enter 属于确认层，表单不越权接管。</li>
 * </ol>
 *
 * <h3>为什么内核抽成纯函数</h3>
 * hook 本体只是把 React 事件折算成布尔输入；闸门次序（active → IME → can → blocked）
 * 是契约本身，抽成 {@link shouldModalEnter} 纯函数后契约测试不用渲染组件就能逐条钉死。
 */

/** {@link shouldModalEnter} 的输入：四道闸的求值结果（不传函数，纯布尔，便于直测）。 */
export interface ShouldModalEnterInput {
  /** IME 组合中（event.isComposing）：组合期的回车是「选词」，不是「提交」。 */
  isComposing: boolean;
  /** IME 组合回车的老形态：Safari 等只给 keyCode 229，不给 isComposing。 */
  keyCode: number;
  /** 表单当前可否提交（can() 闸求值结果）：校验不过/在途时为 false。 */
  can: boolean;
  /** 确认层在场（blocked() 探测结果）：true = Enter 让路给确认层。 */
  blocked: boolean;
  /** 弹窗/表单当前打开：关着时 Enter 与本表单无关。 */
  active: boolean;
}

/**
 * Enter 是否命中「提交」。闸门次序即契约：弹窗没开 → IME 组合 → can 闸 → 确认层让路，
 * 任一不过都返回 false（调用方据此**不吞事件**，把 Enter 原样还给浏览器/内层控件）。
 */
export function shouldModalEnter(input: ShouldModalEnterInput): boolean {
  if (!input.active) {
    return false;
  }
  if (input.isComposing || input.keyCode === 229) {
    return false;
  }
  if (!input.can) {
    return false;
  }
  if (input.blocked) {
    return false;
  }
  return true;
}

/**
 * 确认层让路的默认探测：antd Modal.confirm / Popconfirm 的确认层挂这两个类名。
 * 为什么做成可选参数：宿主将来换确认层实现时传自己的探测，不必改本 hook。
 */
const defaultBlocked = (): boolean =>
  Boolean(document.querySelector('.ant-modal-confirm, .ant-popover-confirm'));

/** {@link useModalEnter} 的入参：全部复用接线处既有的校验态与提交函数，不新造。 */
export interface UseModalEnterOptions {
  /** 提交闸：返回 false 时 Enter 不触发提交（也不吞事件）。 */
  can: () => boolean;
  /** 命中后要执行的提交（接线处既有的保存/签发函数）。 */
  onSubmit: () => void;
  /** 弹窗/表单是否打开：关着时 Enter 一律不理。 */
  active: boolean;
  /** 确认层在场探测（默认探测 antd 确认弹层）；true 时 Enter 让路。 */
  blocked?: () => boolean;
}

/**
 * 把「表单弹窗 Enter=提交（三道闸）」接到表单根容器的 onKeyDown 上。
 * 返回的处理器 identity 随四个入参变化——接线处传内联闭包即可，无需 useCallback 包一层。
 */
export function useModalEnter(
  options: UseModalEnterOptions,
): (event: ReactKeyboardEvent<HTMLElement>) => void {
  const { can, onSubmit, active, blocked = defaultBlocked } = options;
  return useCallback((event: ReactKeyboardEvent<HTMLElement>) => {
    // 只管 Enter；事件已被内层控件消费（Select/AutoComplete 里按 Enter 选候选项时
    // rc-select 会 preventDefault）则同样让路——那是更近的 Enter 归属者。
    if (event.key !== 'Enter' || event.defaultPrevented) {
      return;
    }
    const hit = shouldModalEnter({
      isComposing: event.nativeEvent.isComposing,
      keyCode: event.keyCode,
      can: can(),
      blocked: blocked(),
      active,
    });
    if (!hit) {
      // 未命中不吞事件：IME 选词、原生隐式提交等默认行为原样留给浏览器
      return;
    }
    event.preventDefault();
    onSubmit();
  }, [can, onSubmit, active, blocked]);
}
