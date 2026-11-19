import { useCallback, useState } from 'react';

/**
 * 作用域草稿 hook（2026-11-19，React 版草稿三件套之一）。
 *
 * <h3>为什么需要草稿</h3>
 * 对标 ES 控制台法则 12/13：排障时用户在审计工作台反复摆同一组筛选（时间窗/状态/
 * 耗时阈值/关键字/key 作用域），F5 或宿主 iframe 重载后五项全灭、从头再摆一遍——
 * 这是每次刷新都付一遍的真实损耗。草稿把「工作现场」存过刷新这一关。
 *
 * <h3>键空间约定（与偏好键空间分离）</h3>
 * 键 = `infra.draft.v1:{scope}`，存 **sessionStorage**（草稿语义：刷新存活、关标签页即弃，
 * 与偏好「显式登记的持久配置」不同）。因此：
 * - 不进 src/features/prefsKeys.ts 白名单——那张表是 localStorage 偏好的单一事实源，
 *   草稿键是「前缀 + 动态 scope」拼出来的，prefsAllowlist 的字面量扫描有意不覆盖它；
 * - 载荷破坏性变更时升 `v2` 前缀，不原地改语义（与偏好键同名纪律）。
 *
 * <h3>生命周期</h3>
 * 挂载读一次，此后只写不读——避免异步回填覆盖用户刚改的内容；
 * 写回值与默认值**深比较相等**时不落盘并等价清除（不留陈稿）。
 *
 * <h3>凭据掩埋（对标 ES 法则 13）</h3>
 * 写入前把 JSON 里 password/secret/token/api[-_]key 样键的值替换为 ***：
 * 草稿天然存「用户粘贴的原始内容」，一旦误带连接串/密钥，等于把明文凭据
 * 落进可被同源脚本读走的存储——掩埋发生在写盘之前，明文永不落盘。
 */
const DRAFT_KEY_PREFIX = 'infra.draft.v1';

/**
 * 凭据样键（大小写不敏感）：键名**含** password / secret / token / api_key / api-key
 * 子串即掩埋其值（dbPassword / user_api_key 这类前后缀键正是最该咬的）。子串命中
 * 是宁枉勿纵——tokenize 这类含 token 子串的常规键也会被掩，错掩的代价是草稿里
 * 多一个 ***（重填一次），漏掩的代价是明文凭据落盘（要轮换）；本仓草稿形状里
 * 没有合法的 token* 键。只认**引号字符串值**且尽力而为：值里带转义引号、或值是
 * 数字/布尔时不保证命中（掩埋是兜底不是加密）。
 */
const CREDENTIAL_KEY_RE = /("(?:[^"]*(?:password|secret|token|api[-_]key)[^"]*)"\s*:\s*")([^"]*)(")/gi;

/** 掩埋 JSON 文本里的凭据样值；空串原样返回（纯函数，契约测试直接测它）。 */
export function redactDraftJson(raw: string): string {
  if (!raw) {
    return raw;
  }
  return raw.replace(CREDENTIAL_KEY_RE, (_match, head: string, _value: string, tail: string) => `${head}***${tail}`);
}

/** 草稿写入的落盘判定：与默认深比较相等 → null（等价清除）；否则掩埋后落盘（纯函数）。 */
export function draftToStored(json: string, defaultJson: string): string | null {
  return json === defaultJson ? null : redactDraftJson(json);
}

/** 恢复结果：value=初值（坏值回落默认），restored=确实从盘上恢复过且≠默认。 */
export interface ScopedDraftRead<T> {
  value: T;
  restored: boolean;
  /** 恢复内容的序列化形态；盘上没有时等于默认序列化（回声守卫用）。 */
  json: string;
  /** 默认值序列化快照（「等价清除」判据；挂载时钉死，防调用方事后深改默认对象）。 */
  defaultJson: string;
}

/**
 * 读一次草稿（纯函数，契约测试直接测它）：盘上没有 / JSON 坏 / 形状对不上默认
 * （默认是对象而盘上是标量）都回落默认；深比较（序列化比较，与落盘口径一致）
 * 等于默认时 restored=false——「恢复了一个默认值」不叫恢复。
 */
export function readScopedDraft<T>(raw: string | null, defaultValue: T): ScopedDraftRead<T> {
  const defaultJson = JSON.stringify(defaultValue);
  if (raw == null) {
    return { value: defaultValue, restored: false, json: defaultJson, defaultJson };
  }
  try {
    const parsed = JSON.parse(raw) as unknown;
    if (
      defaultValue !== null && typeof defaultValue === 'object'
      && (parsed === null || typeof parsed !== 'object')
    ) {
      // 形状对不上（对象草稿读出标量）：当坏值处理，回落默认
      return { value: defaultValue, restored: false, json: defaultJson, defaultJson };
    }
    const json = JSON.stringify(parsed);
    return { value: parsed as T, restored: json !== defaultJson, json, defaultJson };
  } catch {
    // 坏 JSON（手改过/写了一半）：回落默认，不让草稿炸页面
    return { value: defaultValue, restored: false, json: defaultJson, defaultJson };
  }
}

export interface ScopedDraft<T> {
  /** 挂载初值（来自盘或默认）；此后由调用方受控更新，本 hook 不再回读。 */
  value: T;
  setValue: (next: T) => void;
  /** 挂载时确实恢复了非默认草稿为 true；用户 set 真实变更后归 false。 */
  restored: boolean;
  /** 丢弃恢复的草稿：值回默认、盘上清除、恢复态消失（徽标 ✕ 的动作）。 */
  clearRestored: () => void;
}

/**
 * @param scope 草稿作用域（如 'mcp.calls.filters'）；不同视图各自传，互不串稿。
 * @param defaultValue 默认值，仅挂载时取快照；T 必须可 JSON 序列化（深比较=序列化比较）。
 */
export function useScopedDraft<T>(scope: string, defaultValue: T): ScopedDraft<T> {
  const storageKey = `${DRAFT_KEY_PREFIX}:${scope}`;
  const [initial] = useState(() => {
    try {
      return readScopedDraft(sessionStorage.getItem(storageKey), defaultValue);
    } catch {
      // sessionStorage 不可用（SSR/测试环境）：按「没有草稿」走，不因此崩
      return readScopedDraft(null, defaultValue);
    }
  });
  const [value, setValueInternal] = useState<T>(initial.value);
  const [restored, setRestored] = useState(initial.restored);

  const setValue = useCallback((next: T) => {
    const json = JSON.stringify(next);
    // 内容没变就不换引用：调用方每渲染重拼对象时避免无谓的重渲染循环
    setValueInternal((prev) => (JSON.stringify(prev) === json ? prev : next));
    // 回声守卫：写回的正是挂载时恢复出来的内容 → 是初始化回填不是用户编辑，
    // 徽标不撤（StrictMode 双跑 effect / 播种同步都会触发这种回声）
    setRestored((prev) => (json === initial.json ? prev : false));
    try {
      const stored = draftToStored(json, initial.defaultJson);
      if (stored == null) {
        sessionStorage.removeItem(storageKey);
      } else {
        sessionStorage.setItem(storageKey, stored);
      }
    } catch {
      // 私密模式/配额满：降级为组件态（刷新丢草稿），不阻塞编辑本身
    }
  }, [storageKey, initial]);

  const clearRestored = useCallback(() => {
    setValueInternal(JSON.parse(initial.defaultJson) as T);
    setRestored(false);
    try {
      sessionStorage.removeItem(storageKey);
    } catch {
      // 同上：清不掉只影响下次刷新，不影响本次回到默认
    }
  }, [storageKey, initial]);

  return { value, setValue, restored, clearRestored };
}
