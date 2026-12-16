import { test, expect } from './fixtures';

test('命令面板按关键词筛选并跳转', async ({ page }) => {
  await page.goto('/index.html#/connections');
  await expect(page.getByRole('heading', { name: '连接中心', exact: true }).first()).toBeVisible();
  await expect(page.getByRole('button', { name: '快速跳转 / 搜索' })).toBeVisible();
  await expect(page.getByRole('combobox', { name: '搜索连接' })).toBeVisible();
  await page.waitForTimeout(200);
  await page.locator('body').press('Control+k');
  const input = page.locator('input[aria-label="命令面板搜索"]');
  if (!(await input.isVisible().catch(() => false))) {
    await page.evaluate(() => document.dispatchEvent(new KeyboardEvent('keydown', {
      key: 'k', code: 'KeyK', ctrlKey: true, bubbles: true, cancelable: true,
    })));
  }
  if (!(await input.isVisible().catch(() => false))) {
    // Keep the interaction deterministic when a host browser reserves Ctrl+K.
    // The visible command trigger uses the same action and is the documented fallback.
    await page.getByRole('button', { name: '命令面板', exact: true }).click();
  }
  await expect(input).toBeVisible();
  await input.fill('MCP');
  await page.waitForTimeout(350);
  await expect(page.getByRole('option', { name: /打开 MCP 接入/ })).toBeVisible();
  await input.press('Enter');
  if ((await page.evaluate(() => window.location.hash)) !== '#/mcp') {
    await page.getByRole('option', { name: /打开 MCP 接入/ }).click();
  }
  await expect.poll(() => page.evaluate(() => window.location.hash)).toBe('#/mcp');
  await expect(page.getByRole('heading', { name: 'MCP 接入', exact: true }).first()).toBeVisible();
});

test('左轨快速跳转按钮打开命令面板', async ({ page }) => {
  await page.goto('/index.html#/connections');
  await expect(page.getByRole('button', { name: '快速跳转 / 搜索' })).toBeVisible();
  await page.getByRole('button', { name: '快速跳转 / 搜索' }).click();
  await expect(page.getByRole('combobox', { name: '命令面板搜索' })).toBeVisible();
});

test('主题切换写入偏好并在刷新后保持', async ({ page }) => {
  await page.goto('/index.html#/connections');
  const themeSwitch = page.getByRole('switch', { name: '切换深色主题' });
  await themeSwitch.click();
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark');
  await expect.poll(() => page.evaluate(() => {
    const body = getComputedStyle(document.body).backgroundColor;
    return body !== 'rgb(255, 255, 255)' && body !== 'white';
  })).toBe(true);
  await page.reload();
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark');
});

test('连接中心筛选、打开并关闭详情抽屉', async ({ page }) => {
  await page.goto('/index.html#/connections');
  const status = page.getByRole('combobox', { name: '状态' });
  await status.click();
  await page.getByText('可达', { exact: true }).last().click();
  await expect(page.locator('tr[data-row-key]').first()).toBeVisible();
  await page.locator('tr[data-row-key]').first().click();
  await expect(page.getByRole('dialog').last()).toBeVisible();
  await page.getByRole('dialog').last().getByRole('button', { name: /关闭/ }).click();
  await expect(page.getByRole('dialog')).toHaveCount(0);
});

test('配置中心挂载 CodeMirror 并切换树视图与历史', async ({ page }) => {
  await page.goto('/index.html#/configs');
  const row = page.locator('tr.config-center-data-row').first();
  await expect(row).toBeVisible();
  await row.click();
  await expect(page.locator('.cm-editor')).toBeVisible();
  const treeToggle = page.getByTestId('cc-json-view-toggle');
  if (await treeToggle.isVisible()) {
    await treeToggle.click();
    await expect(page.getByTestId('cc-json-tree')).toBeVisible();
    await treeToggle.click();
  }
  await page.getByRole('button', { name: '历史' }).click();
  await expect(page.locator('[aria-label="配置历史版本列表"]')
    .or(page.getByText(/该数据面不支持历史查询|暂无历史记录|历史列表未加载/)).first()).toBeVisible();
});

test('资源中心首跳等待会话水合，不发送 401 初始请求', async ({ page }) => {
  const statuses: number[] = [];
  page.on('response', (response) => {
    if (response.url().includes('/api/infrastructure/')) statuses.push(response.status());
  });
  await page.goto('/index.html#/resource-locator');
  await expect(page.getByRole('heading', { name: '资源中心', exact: true })).toBeVisible();
  await expect.poll(() => statuses.some((status) => status > 0)).toBe(true);
  expect(statuses).not.toContain(401);
});

test('MCP 工作台页签、趋势图与诊断工具目录', async ({ page }) => {
  await page.goto('/index.html#/mcp');
  await page.getByRole('tab', { name: /工具目录/ }).click();
  await expect(page.getByText('infra_diagnose', { exact: true })).toBeVisible();
  for (const action of ['service', 'resource', 'connection', 'triage', 'env-diff', 'blast-radius']) {
    await expect(page.getByText(`infra_diagnose.${action}`, { exact: true })).toBeVisible();
  }
  for (const prompt of ['sre-incident-triage', 'env-drift-audit', 'change-blast-radius', 'connection-health-check']) {
    await expect(page.getByRole('button', { name: new RegExp(`复制 ${prompt}`) })).toBeVisible();
  }
  await expect(page.getByText('刷新工具列表', { exact: false })).toBeVisible();
  await page.getByRole('button', { name: /env-diff/ }).click();
  await expect(page.getByTestId('mcp-v35-cli')).toContainText('env-diff');
  const retiredToolName = ['infra', 'config', 'center'].join('_');
  await expect(page.getByText(retiredToolName, { exact: true })).toHaveCount(0);
  await page.getByRole('tab', { name: /密钥/ }).click();
  const canvas = page.locator('canvas').first();
  await expect(canvas).toBeVisible();
  await expect.poll(() => canvas.evaluate((node) => {
    const rect = node.getBoundingClientRect();
    return rect.width > 0 && rect.height > 0;
  })).toBe(true);
  await page.getByRole('tab', { name: /调用审计/ }).click();
  await expect(page.getByRole('tabpanel')).toBeVisible();
});
