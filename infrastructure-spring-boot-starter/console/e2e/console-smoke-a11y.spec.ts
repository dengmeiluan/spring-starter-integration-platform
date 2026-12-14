import { test, expect, routes, openRoute, expectAccessible } from './fixtures';

for (const route of routes) {
  test(`${route.hash} renders with WCAG 2.1 AA and no horizontal overflow`, async ({ page }) => {
    await openRoute(page, route.hash, route.title);
    await expect(page.locator('main')).toBeVisible();
    await expect.poll(() => page.evaluate(() => (
      document.documentElement.scrollWidth <= window.innerWidth + 2
    )), { message: 'The document must fit the viewport' }).toBe(true);
    await expectAccessible(page);
  });
}
