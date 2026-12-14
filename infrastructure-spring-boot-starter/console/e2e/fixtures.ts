import AxeBuilder from '@axe-core/playwright';
import { test as base, expect, type Page } from '@playwright/test';

export const routes = [
  { hash: '#/connections', title: '连接中心' },
  { hash: '#/resources', title: '资源中心' },
  { hash: '#/configs', title: '服务配置' },
  { hash: '#/mcp', title: 'MCP 接入' },
  { hash: '#/sources', title: '接入与规则' },
  { hash: '#/links', title: '平台链接' },
  { hash: '#/pipeline', title: '接入链路' },
];

export const test = base.extend<{ runtimeErrors: string[] }>({
  runtimeErrors: [async ({ page }, use, testInfo) => {
    const errors: string[] = [];
    page.on('console', (message) => {
      if (message.type() === 'error') errors.push(`console.error ${message.text()}`);
    });
    page.on('pageerror', (error) => errors.push(`pageerror ${error.message}`));
    page.on('response', (response) => {
      if (response.status() >= 400) errors.push(`HTTP ${response.status()} ${response.url()}`);
    });
    await page.addInitScript((theme) => {
      localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token: 'preview-token' }, version: 0 }));
      // Initialize only once, so reload really tests the application's persistence.
      if (!localStorage.getItem('infra.console.prefs.v1')) {
        localStorage.setItem('infra.console.prefs.v1', JSON.stringify({ state: { theme }, version: 1 }));
      }
    }, testInfo.project.use.colorScheme === 'dark' ? 'dark' : 'light');
    await use(errors);
    expect(errors, 'Browser errors and unexpected HTTP failures').toEqual([]);
  }, { auto: true }],
});

export { expect };

export async function openRoute(page: Page, hash: string, title: string) {
  await page.goto(`/index.html${hash}`);
  await expect(page.getByRole('heading', { name: title, exact: true }).first()).toBeVisible();
  await expect(page.locator('.ant-skeleton:visible')).toHaveCount(0);
  await expect(page.getByText('会话或权限状态不可用', { exact: true })).toHaveCount(0);
  await page.evaluate(() => document.fonts.ready);
}

export async function expectAccessible(page: Page) {
  const results = await new AxeBuilder({ page })
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa'])
    .analyze();
  const violations = results.violations
    .filter((violation) => violation.impact === 'critical' || violation.impact === 'serious')
    .map((violation) => ({
      id: violation.id,
      impact: violation.impact,
      nodes: violation.nodes.map((node) => ({ target: node.target, summary: node.failureSummary })),
    }));
  expect(violations, JSON.stringify(violations, null, 2)).toEqual([]);
}
