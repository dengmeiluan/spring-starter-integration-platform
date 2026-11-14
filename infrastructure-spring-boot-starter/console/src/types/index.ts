/** 与 quotehub 后端统一返回结构对齐（console 只消费 code/message/data）。 */
export interface ApiResult<T = unknown> {
  code: number;
  message: string;
  data: T;
}
