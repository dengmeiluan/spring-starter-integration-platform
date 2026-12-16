/**
 * 门禁判据（纯函数，可单测自证）。
 *
 * <p>抽出来的原因：假空态判据写在探针里就只能靠「跑一遍探针看红不红」来验证，而
 * 那个缺陷是**竞态**——负控时未必复现（实测把首窗改回 0 仍偶发渲染出 15 行）。
 * 判据本身必须能被证明「喂 15 条 0 行时判假」，否则守卫是无齿的。
 */

/**
 * 行数与分页器总数是否一致（假空态检测）。
 *
 * @param {number|null} total 分页器声明的总数；null=该页不声明（不判断）
 * @param {number} rows 实际渲染的行数
 * @returns {boolean} true=一致（或无法判断）；false=**有数据却一行不渲染**
 */
export const rowsConsistent = (total, rows) => (total === null ? true : !(total > 0 && rows === 0));
