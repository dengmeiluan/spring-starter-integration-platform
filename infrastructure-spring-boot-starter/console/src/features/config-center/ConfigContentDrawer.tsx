import { classifyConfigLine, configValueKind, jsonLineTokens } from './configLineTokenize';
import React, { useState } from 'react';
import { Alert, Button, Drawer, Skeleton, Space, Typography } from 'antd';
import { ReloadOutlined } from '@ant-design/icons';
import type { ConfigContent } from '../../api/configCenter';
// 2026-11-19 R23b：复制反馈迁 notify 单源——antd message 在无 App 上下文时静默不显示（既知坑）；
// 抽屉内的 failed/masked/truncated Alert 是常驻失败/告知态，由 Alert 承载、不走 toast，保持不动。
import { notify } from '../../components/NoticeHost';
import { copiedToastText, copyWithManualFallback } from '../../utils/manualCopy';
import { configHitPath } from './hitPath';
import SemanticTag from '../../components/SemanticTag';
import { InlineSearch } from '../../components/InlineSearch';
import { useResizableDrawer } from '../../hooks/useResizableDrawer';

/**
 * 配置原文抽屉。
 *
 * 三个决定，都是有意为之：
 * 1. **不做语法高亮**——排障看的是字符级内容（缩进、换行、空白），高亮会让人误读；
 *    只做等宽字体与软换行开关。
 *    **2026-11-18 修正**：这条被用户诉求推翻了一半——原文整块同色，# datasync 这类
 *    注释与 key=value 完全分不开，满屏等宽文字没有任何层次。现在只做**键/等号/值三段
 *    分色 + 注释行当分组标签**，仍然不做「值内部」的语法高亮：排障要看的字符本身
 *    （缩进/空白/转义）一个未改，只是把「这是键、这是值」在视觉上分开。
 *    **2026-11-19 补边界**：format=json 的内容按 JSON 语法做键名/字符串/数字/keyword
 *    四态分色（复用 .infra-ddl-token-*）。这是**格式级**着色——整个文件声明为 JSON，
 *    按 JSON 自己的语法给 token 上色。
 *    **2026-11-19 口径变更**：用户明示「全部做完，全部升级」，上一条「properties/yaml
 *    的值内部不分色」被推翻——值按**类型**分三态色：布尔 → var(--infra-code-type)、
 *    数字 → var(--infra-code-string)、字符串 → 维持 .cc-val 现状色。仍只做类型级三态，
 *    不做引号内转义、字符串内部再拆词等深层语法。布尔/数字色经内联 var() 上色：
 *    cc-* 类的作用域锁在 .config-center-content 且 CSS 里没有值类型类可挂（W3 交接）。
 * 2. **截断必须明示**：`truncated` 为真时顶部红字说明，否则读者会以为看到的是全文。
 * 3. **public 徽标常驻**：让人一眼看清自己在看什么范围的内容。
 * 4. **脱敏必须明示**：生产命名空间下账号/密钥类键的值由服务端打码（`masked`）。
 *    这是与连接中心一致的凭据纪律——配置原文不能成为「凭据不外泄」的旁路。
 */
export default function ConfigContentDrawer({
  open,
  onClose,
  content,
  loading,
  failed,
  wrapLines,
  onToggleWrap,
  onRetry,
  onCompare,
  onNavigateAdjacent,
  adjacentHint,
}: {
  open: boolean;
  onClose: () => void;
  content: ConfigContent | null;
  loading: boolean;
  failed: boolean;
  wrapLines: boolean;
  onToggleWrap: () => void;
  onRetry: () => void;
  /** 跨环境对比（可选）：不传则不渲染入口。 */
  onCompare?: () => void;
  /**
   * 抽屉内上一条/下一条（2026-11-19）：连续翻看同一批配置时，
   * 此前必须关抽屉→在列表里找下一条→再打开，动线长得离谱。
   */
  onNavigateAdjacent?: (step: number) => void;
  /** 位置提示（`第 n/m 条`）与两端可用性；为空则不渲染导航。 */
  adjacentHint?: { hasPrev: boolean; hasNext: boolean; position: string } | null;
}) {
  const [copying, setCopying] = useState(false);
  // 2026-11-18：配置原文内检索（key / 值都能搜），只显示命中行并高亮。
  const [needle, setNeedle] = useState('');
  /*
   * 命中导航（2026-11-18 补完整）：上一版只有「过滤 + 标记」，用户不知道命中几处、
   * 也没法在命中之间跳。这里维护命中总数与当前序号，用 ‹ › 逐个滚动定位——
   * 对几千行的生产配置，「第 3/8 处」比"高亮一片"有用得多。
   */
  const contentRef = React.useRef<HTMLPreElement | null>(null);
  const [hitTotal, setHitTotal] = useState(0);
  const [hitIndex, setHitIndex] = useState(0);
  /*
   * 2026-11-19：超长值的展开/收起。
   * 实测生产里有单行 1861 字符的配置（onshore-bond-quote-parse-service-refresh.properties）：
   * 软换行后**一个键**就要占 20+ 行，一条配置把整个抽屉撑满，其它键全被挤到看不见。
   * 折叠阈值 200 字符（覆盖实测 1069/1861 这类长值，又不打扰普通键）。
   * 用行数钳制（maxHeight + overflow hidden）而非字符串截断——复制全文仍是原串，内容一个字不改。
   */
  const [expandedValues, setExpandedValues] = useState<Set<string>>(new Set());
  const toggleValue = React.useCallback((lineKey: string) => {
    setExpandedValues((current) => {
      const next = new Set(current);
      if (next.has(lineKey)) {
        next.delete(lineKey);
      } else {
        next.add(lineKey);
      }
      return next;
    });
  }, []);
  React.useEffect(() => {
    const marks = contentRef.current ? contentRef.current.querySelectorAll('mark') : [];
    setHitTotal(marks.length);
    setHitIndex(0);
    marks.forEach((mark) => {
      (mark as HTMLElement).style.outline = '';
    });
  }, [needle, content]);
  const goHit = (step: number) => {
    const marks = contentRef.current ? contentRef.current.querySelectorAll('mark') : [];
    if (!marks.length) {
      return;
    }
    const next = ((hitIndex + step) % marks.length + marks.length) % marks.length;
    marks.forEach((mark, index) => {
      // 2026-11-19：裸色值 #f59e0b 违反 §10.28 令牌纪律，改用语义令牌 --qh-warning（同为警示琥珀系）
      (mark as HTMLElement).style.outline = index === next ? '2px solid var(--qh-warning)' : '';
    });
    (marks[next] as HTMLElement).scrollIntoView({ block: 'center' });
    setHitIndex(next);
  };
  /*
   * 2026-11-18：搜到之后要能**带走**。此前能跳第 n/m 处，但没法把"改哪个 key"说清楚，
   * 用户只能手抄 命名空间/分组/Data ID/键 四段。这里把四段拼成一条路径复制出去。
   * 键名从当前命中所在的 `.cc-line` 里取 `.cc-key`；没有键上下文（如命中在注释或值里）则只给资源定位。
   */
  const copyHitPath = async () => {
    if (!content) {
      return;
    }
    const marks = contentRef.current ? contentRef.current.querySelectorAll('mark') : [];
    const current = marks.length ? marks[Math.min(hitIndex, marks.length - 1)] : null;
    const keyText = current?.closest('.cc-line')?.querySelector('.cc-key')?.textContent ?? '';
    const path = configHitPath({
      namespaceId: content.namespaceId,
      group: content.group,
      dataId: content.dataId,
      key: keyText,
    });
    try {
      const outcome = await copyWithManualFallback(path, '定位路径');
      notify(copiedToastText('定位路径', path, outcome), { tone: 'success' });
    } catch {
      notify('复制失败，请重试', { tone: 'warning' });
    }
  };
  // 2026-11-18：抽屉宽度可拖拽并记忆（此前固定 860px，长值必须横向滚动才能看全）。
  // 复用连接中心同一 hook 与手柄类，存储键独立：配置中心与连接中心的宽度偏好互不干扰。
  const { drawerWidth, startDrawerResize, resetDrawerWidth } = useResizableDrawer('infra.config.drawerWidth.v1');
  return (
    <Drawer
      open={open}
      onClose={onClose}
      width={drawerWidth ?? 860}
      title={content ? content.dataId : '配置原文'}
      destroyOnHidden
      // 左缘拖拽手柄：与连接中心/资源中心同款（.infra-drawer-resize-handle 由 detail-drawer.css 提供）
      extra={(
        <Space size={8}>
          <InlineSearch
            value={needle}
            onChange={setNeedle}
            ariaLabel="在配置原文里检索"
            placeholder="在配置里搜 key / 值"
            width={200}
            marginBottom={0}
            extra={(
              <Space size={2}>
                {/* 命中计数 + 上/下一个：高亮一片不如「第 n/m 处」可跳（仅检索态） */}
                {needle.trim() ? (
                  <>
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                      {hitTotal ? `${hitIndex + 1}/${hitTotal}` : '无命中'}
                    </Typography.Text>
                    <Button size="small" type="text" disabled={!hitTotal} onClick={() => goHit(-1)} aria-label="上一个命中">
                      ‹
                    </Button>
                    <Button size="small" type="text" disabled={!hitTotal} onClick={() => goHit(1)} aria-label="下一个命中">
                      ›
                    </Button>
                  </>
                ) : null}
                {/*
                  2026-11-20 W16：复制路径**常驻**（此前包在 needle.trim() 条件里——没检索
                  就复制不了坐标，而「把这条配置的坐标发给同事」恰恰多数发生在没检索时）。
                  无命中/没检索时 key 段留空：copyHitPath 里 marks 为空 → keyText='' →
                  configHitPath 对空 key 自然降级为三段坐标（ns/group/dataId），不报错不编造。
                */}
                <Button
                  size="small"
                  type="text"
                  disabled={!content}
                  onClick={() => void copyHitPath()}
                  aria-label={needle.trim() ? '复制当前命中的定位路径' : '复制该配置的定位路径'}
                >
                  复制路径
                </Button>
              </Space>
            )}
          />
          <Button size="small" onClick={onToggleWrap}>
            {wrapLines ? '关闭软换行' : '开启软换行'}
          </Button>
          {/*
            2026-11-18：对比能力一直在（`openDiff` + ConfigDiffDrawer + /config/diff 自动配对同名），
            但**没有任何界面入口**——`setDiffOpen(true)` 只被内部重跑调用，用户根本触达不到。
            这里补一个入口：拿当前这条，与另一个命名空间的同名配置对比（后端做去环境前后缀配对）。
          */}
          {onCompare ? (
            <Button size="small" onClick={onCompare} disabled={!content}>
              跨环境对比
            </Button>
          ) : null}
          {onNavigateAdjacent && adjacentHint ? (
            <Space size={2}>
              <Button
                size="small"
                type="text"
                disabled={!adjacentHint.hasPrev}
                onClick={() => onNavigateAdjacent(-1)}
                title="上一条配置（同当前列表顺序）"
                aria-label="上一条配置"
              >
                ‹
              </Button>
              <Typography.Text type="secondary" style={{ fontSize: 12, fontVariantNumeric: 'tabular-nums' }}>
                {adjacentHint.position}
              </Typography.Text>
              <Button
                size="small"
                type="text"
                disabled={!adjacentHint.hasNext}
                onClick={() => onNavigateAdjacent(1)}
                title="下一条配置（同当前列表顺序）"
                aria-label="下一条配置"
              >
                ›
              </Button>
            </Space>
          ) : null}
          <Button
            size="small"
            loading={copying}
            onClick={async () => {
              if (!content) {
                return;
              }
              // 产线是 HTTP 嵌 iframe，navigator.clipboard 可能不存在——走仓内既有兜底通道，
              // 而不是裸 `?.`（那样是静默无操作，用户以为复制成功了）
              setCopying(true);
              try {
                const outcome = await copyWithManualFallback(content.content, content.dataId);
                notify(copiedToastText(content.dataId, content.content, outcome), { tone: 'success' });
              } catch {
                notify('复制失败，请重试', { tone: 'warning' });
              } finally {
                setCopying(false);
              }
            }}
            disabled={!content}
          >
            复制全文
          </Button>
        </Space>
      )}
    >
      {/*
        左缘拖拽手柄：与连接中心/资源中心同款。样式由 detail-drawer.css 的
        `.infra-drawer-resize-handle`（absolute; left:0; height:100%; cursor:ew-resize）提供，
        由 ConsoleApp 全局引入，无需在本组件重复声明。双击恢复默认宽度。
      */}
      <div
        className="infra-drawer-resize-handle"
        role="separator"
        aria-orientation="vertical"
        aria-label="拖拽调整抽屉宽度，双击恢复默认"
        title="拖拽调整抽屉宽度；双击恢复默认宽度"
        onMouseDown={startDrawerResize}
        onDoubleClick={resetDrawerWidth}
      />
      {loading ? <Skeleton active title={false} paragraph={{ rows: 12 }} /> : null}
      {!loading && failed ? (
        <Alert
          type="error"
          showIcon
          message="配置原文未加载"
          description="请求失败或数据面超时——这不代表该配置不存在，请重试。"
          action={<Button size="small" icon={<ReloadOutlined />} onClick={onRetry}>重试</Button>}
        />
      ) : null}
      {!loading && !failed && content ? (
        <>
          <div className="config-center-drawer-meta">
            {/*
              2026-11-18 可阅读性：此前是五个裸值并列（`qa` / `分组名` / `PROPERTIES` /
              `# public` / `1308 字符`），不熟悉这套界面的人看不出哪段是什么——尤其中间的分组名
              形似 Data ID。现在给每个值加**行内标签**（`命名空间 · X`、`格式 · Y`），
              不增高、不加边框，仍是同一行 chips；大小用等宽数字便于与列表里的量级对齐。
            */}
            <Space size={8} wrap>
              <SemanticTag tone="neutral">命名空间 · {content.namespaceId}</SemanticTag>
              <SemanticTag tone="neutral" title={content.group}>分组 · {content.group}</SemanticTag>
              <SemanticTag tone="neutral">格式 · {content.format}</SemanticTag>
              {content.publicGroup ? <SemanticTag tone="neutral">public</SemanticTag> : <SemanticTag tone="info">非 public</SemanticTag>}
              <Typography.Text type="secondary" style={{ fontVariantNumeric: 'tabular-nums' }}>{content.sizeBytes} 字符</Typography.Text>
            </Space>
          </div>
          {content.masked ? (
            <Alert
              type="info"
              showIcon
              className="config-center-drawer-masked"
              message="生产凭据已脱敏"
              description="该命名空间属生产环境：账号/密钥类配置项的值已打码为 ******，键名与结构保持原样。这是与连接中心一致的凭据纪律，不是配置缺失或读取失败。"
            />
          ) : null}
          {content.truncated ? (
            <Alert
              type="warning"
              showIcon
              className="config-center-drawer-truncated"
              message="已截断"
              description={`配置超过展示阈值，下面是开头的一段：原文共 ${content.sizeBytes} 字符。`
              + '阈值由宿主配置（默认 512K），所以这里不写死具体数字；完整内容请通过 MCP get-config 或数据面直接获取。'}
            />
          ) : null}
          {/*
            2026-11-18：配置原文此前整块丢进 <pre>，注释行（`# datasync`）与
            `key=value` 视觉完全同质——「扁平」被做成了「没有区分」。这里按行结构化：
              · `#` 开头 → 分组标签（次级色 + 上留白，起分节作用）
              · `key=value` → 键/等号/值 三段分色（键正常色、值强调色）
              · 其它 → 原样一行
            超过 STRUCTURED_LINE_LIMIT 行的超大配置回退纯文本：逐行建节点会把
            512K 的配置渲染成上万个 DOM，滚动直接卡死；回退时给一行说明，不假装结构化。
          */}
          <pre className={`config-center-content${wrapLines ? ' is-wrapped' : ''}`} ref={contentRef}>
            {structured(content.content, content.format, wrapLines, needle, expandedValues, toggleValue)}
          </pre>
        </>
      ) : null}
    </Drawer>
  );
}

/** 结构化渲染的行数上限：超过则回退纯文本（避免超大配置产生上万个 DOM 节点）。 */
const STRUCTURED_LINE_LIMIT = 4000;
/** 超长值的折叠阈值（字符）。实测生产有单行 1861 字符的值，软换行下占 20+ 行。 */
const VALUE_COLLAPSE_CHARS = 200;

/**
 * 把配置原文按行结构化：注释行作分组标签、`key=value` 分三段着色；
 * format=json 时整行改走 JSON 四态（键名/字符串/数字/keyword），见 renderJsonLine。
 * 文本内容一个字都不改（复制全文仍用原始字符串），只是换了呈现。
 */
function structured(
  raw: string,
  format: string,
  wrapLines: boolean,
  needle: string,
  expandedValues: ReadonlySet<string>,
  onToggleValue: (lineKey: string) => void,
) {
  if (!raw) {
    return raw;
  }
  const lines = raw.split('\n');
  if (lines.length > STRUCTURED_LINE_LIMIT) {
    /*
     * 2026-11-19：此前注释自称"回退时给一行说明"，实际 return raw 什么都没有——
     * 读者看到满屏同色大配置，既不知道键值分色为何消失，也不知道行内检索为何失灵。
     * 现在真的给一行说明（复用注释行的既有样式，零新 CSS）。
     */
    return (
      <>
        <span className="cc-line is-comment">
          {`配置超过 ${STRUCTURED_LINE_LIMIT} 行，已切换为纯文本渲染（键/值分色与行内检索不再生效）`}
        </span>
        {raw}
      </>
    );
  }
  // 2026-11-18：按 key/值检索。大配置（数千行）里找一个 key 此前只能肉眼翻，
  // 现在只渲染命中行并把命中的词标出来。不新增任何 CSS：用原生 <mark>。
  const lowerNeedle = needle.trim().toLowerCase();
  const visible = lowerNeedle
    ? lines.filter((line) => line.toLowerCase().includes(lowerNeedle))
    : lines;
  // 2026-11-19：按 format 分流。json 是"格式级"声明，整文件按 JSON 语法分色；
  // yaml/properties 走 classifyConfigLine 行级三段（§10.27 已立法）；
  // text 无结构，不硬凑，维持纯行渲染。
  const isJson = (format ?? '').trim().toLowerCase() === 'json';
  /*
   * 2026-11-19 刀2（对标 ES mft-hit）：命中行整行柔底。检索态下 visible 已经只含
   * 命中行（上面的 filter），所以这里**不重算命中**——直接由 lowerNeedle 是否非空
   * 决定本批可见行全部挂 is-hit；关键字打在键上时值处没有 mark 可看，整行柔底
   * 保证「这一行命中了」仍可扫读（样式在 config-center.css 的 .cc-line.is-hit）。
   */
  const hitClass = lowerNeedle ? ' is-hit' : '';
  if (isJson) {
    return visible.map((line, index) => (
      <span key={`cc-${index}`} className={`cc-line${hitClass}`}>{renderJsonLine(line, lowerNeedle, `cc-${index}`)}</span>
    ));
  }
  return visible.map((line, index) => {
    const key = `cc-${index}`;
    /*
     * 2026-11-19：分类下沉到纯函数 `classifyConfigLine`（有 8 条单测）。
     * 原来的内联判断只认 `key=value`，**YAML 的 `key: value` 直接落进"普通行"**，
     * 于是 yaml 配置（如 dws-csi-market-time-rule.yaml）在抽屉里没有键/值区分——
     * 正是"键值配置没有高亮区分"这处抱怨。
     */
    const token = classifyConfigLine(line);
    if (token.kind === 'comment') {
      return (
        <span key={key} className={`cc-line is-comment${hitClass}`}>{highlightText(line, lowerNeedle, key)}</span>
      );
    }
    if (token.kind === 'kv') {
      const valueText = token.value ?? '';
      const isLongValue = valueText.length > VALUE_COLLAPSE_CHARS;
      const isExpanded = expandedValues.has(key);
      const collapsedStyle = isLongValue && !isExpanded
        ? { display: 'inline-block', maxHeight: '4.6em', overflow: 'hidden', verticalAlign: 'top' }
        : undefined;
      /*
       * 2026-11-19 口径变更（用户明示「全部做完，全部升级」，推翻「不做值内部语法高亮」）：
       * 值按类型三态分色——布尔 var(--infra-code-type) / 数字 var(--infra-code-string) /
       * 字符串维持 .cc-val 现状色（undefined 即不加内联）。仍只做类型级，不做深层语法。
       * 颜色与折叠样式合并在同一 style 上：超长值折叠/展开行为（阈值 200）原样不动。
       */
      const valueKind = configValueKind(valueText);
      const valueColor = valueKind === 'boolean'
        ? 'var(--infra-code-type)'
        : valueKind === 'number' ? 'var(--infra-code-string)' : undefined;
      const valueStyle = valueColor ? { ...collapsedStyle, color: valueColor } : collapsedStyle;
      /*
       * 2026-11-19 弱化档（对标 ES SettingsGrid .sg-def #7）：脱敏值（服务端打码的
       * 全星串）不是真实值——键是真的、值是占位，视觉降权让人扫读时跳过它们。
       * 克制：不加新徽标（顶部已有「生产凭据已脱敏」Alert 常驻），只降透明度。
       * 按形态（/^\*+$/）而非 content.masked 判：masked 只说明「本份有脱敏」，
       * 逐行谁是占位仍要看值本身；合法配置值恰为全星的情况不存在。
       */
      const isMaskedValue = /^\*+$/.test(valueText);
      return (
        <span key={key} className={`cc-line${wrapLines ? ' is-wrapped' : ''}${hitClass}`}>
          <span className="cc-key">{highlightText(token.key ?? '', lowerNeedle, `${key}-k`)}</span>
          <span className="cc-eq">{token.separator}</span>
          <span className={`cc-val${isMaskedValue ? ' is-masked' : ''}`} style={valueStyle}>
            {highlightText(valueText, lowerNeedle, `${key}-v`)}
          </span>
          {isLongValue ? (
            <button
              type="button"
              className="cc-val-toggle"
              aria-expanded={isExpanded}
              title={`该值 ${valueText.length} 字符，${isExpanded ? '收起' : '展开'}全文`}
              onClick={() => onToggleValue(key)}
            >
              {isExpanded ? '收起' : `展开 ${valueText.length} 字符`}
            </button>
          ) : null}
        </span>
      );
    }
    return <span key={key} className={`cc-line${hitClass}`}>{highlightText(line, lowerNeedle, key)}</span>;
  });
}

/*
 * 2026-11-19：JSON 行渲染（format=json 分流的落点）。
 * 分词用 `jsonLineTokens`（configLineTokenize.ts，复制自资源中心的
 * jsonHighlightTokens——复制原因见该文件头注释）。着色复用资源中心 DDL 卡片的
 * `.infra-ddl-token-*` 四个既有类（platform-links.css，无作用域限制），零新样式；
 * 非 JSON 文本无害降级为 plain 不上色。检索 <mark> 照常包在 token 文本上，
 * 「在配置里搜 key / 值」对 json 同样可用。
 * 逐行调用是安全的：合法 JSON 的字符串里换行必须转义为 \n，不会跨行断串。
 */
function renderJsonLine(line: string, needle: string, keyPrefix: string): React.ReactNode {
  if (!line) {
    return line;
  }
  const tokens = jsonLineTokens(line);
  if (tokens.length === 1 && tokens[0].kind === 'plain') {
    return highlightText(line, needle, keyPrefix);
  }
  return tokens.map((token, index) => {
    const content = highlightText(token.text, needle, `${keyPrefix}-t${index}`);
    return token.kind === 'plain'
      ? <React.Fragment key={`${keyPrefix}-t${index}`}>{content}</React.Fragment>
      : <span key={`${keyPrefix}-t${index}`} className={`infra-ddl-token-${token.kind}`}>{content}</span>;
  });
}

/** 把命中片段包进 <mark>；needle 为空时原样返回（不产生额外节点）。 */
function highlightText(text: string, needle: string, keyPrefix: string) {
  if (!needle) {
    return text;
  }
  const lower = text.toLowerCase();
  const parts: React.ReactNode[] = [];
  let from = 0;
  let hit = lower.indexOf(needle);
  let seq = 0;
  while (hit >= 0) {
    if (hit > from) {
      parts.push(text.slice(from, hit));
    }
    parts.push(
      <mark key={`${keyPrefix}-hit-${seq}`}>{text.slice(hit, hit + needle.length)}</mark>,
    );
    from = hit + needle.length;
    seq += 1;
    hit = lower.indexOf(needle, from);
  }
  if (!parts.length) {
    return text;
  }
  if (from < text.length) {
    parts.push(text.slice(from));
  }
  return parts;
}
