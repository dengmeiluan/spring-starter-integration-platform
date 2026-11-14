// node --test 的 TS 解析扩展：源码是 vite 风格（相对导入不带扩展名），
// node ESM 逐字解析会 ERR_MODULE_NOT_FOUND。hook 在 next 失败时补 .ts 重试。
export async function resolve(specifier, context, next) {
  try {
    return await next(specifier, context);
  } catch (error) {
    if (specifier.startsWith('./') || specifier.startsWith('../')) {
      return next(`${specifier}.ts`, context);
    }
    throw error;
  }
}
