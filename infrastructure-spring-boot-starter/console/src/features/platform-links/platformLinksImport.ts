import { z } from 'zod';

const linkSchema = z.object({
  platformGroup: z.string(),
  linkName: z.string().trim().min(1, '名称不能为空'),
  environment: z.string(),
  url: z.string().trim().refine((value) => {
    try { return ['http:', 'https:'].includes(new URL(value).protocol); }
    catch { return false; }
  }, '地址须为有效的 HTTP 或 HTTPS URL'),
  account: z.string().nullable().optional(),
  password: z.string().nullable().optional(),
  remark: z.string().nullable().optional(),
  sortNo: z.number().int().optional(),
});

const importSchema = z.object({ items: z.array(linkSchema).min(1, '至少需要一条链接') });

export function parsePlatformLinksImport(value: unknown): z.infer<typeof importSchema> {
  const result = importSchema.safeParse(Array.isArray(value) ? { items: value } : value);
  if (!result.success) {
    throw new Error(result.error.issues.map((issue) => `${issue.path.join('.') || 'items'}：${issue.message}`).join('\n'));
  }
  return result.data;
}
