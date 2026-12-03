/*
 * 可点行「三件套」单源（2026-12-02 收编）：tabIndex=0 + onClick 激活 +
 * onKeyDown（Enter/Space 激活、↑↓/Home/End 在行间移动焦点）。
 *
 * 此前各表 onRow 各写一份（配置中心主列表/xns/内容检索/历史/监听者等），
 * 且都只支持 Enter/Space——数据多的表里键盘只能 Tab 逐格过。键盘动作分派与
 * 焦点移动都走 features/table-align/rowNav（纯函数 + DOM 助手，单源）。
 *
 * 只适用于**行都在 DOM 里**的表；窗口化表（连接/资源）用 rowKeyAction +
 * targetRowIndex + pendingFocus 自行补偿。
 */
import type React from 'react';
import { moveRowFocusWithinTbody, rowKeyAction } from './rowNav';

export function rowInteractionProps(onActivate: () => void): {
  tabIndex: 0;
  onClick: () => void;
  onKeyDown: (event: React.KeyboardEvent<HTMLTableRowElement>) => void;
} {
  return {
    tabIndex: 0,
    onClick: onActivate,
    onKeyDown: (event: React.KeyboardEvent<HTMLTableRowElement>) => {
      // 按键来自行内可聚焦子元素时不触发行动作，否则吞掉原生激活
      if (event.target !== event.currentTarget) return;
      const action = rowKeyAction(event);
      if (action === 'activate') {
        event.preventDefault();
        onActivate();
        return;
      }
      if (action !== null && moveRowFocusWithinTbody(event.currentTarget, action)) {
        event.preventDefault();
      }
    },
  };
}
