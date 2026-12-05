import { expect, test } from '@playwright/test';

const DEMO_TENANT = 'acme';
const DEMO_EMAIL = 'lead@acme.test';
const DEMO_PASSWORD = 'Passw0rd!';

test.describe('OpsPilot smoke', () => {
  let consoleErrors: string[] = [];

  test.beforeEach(async ({ page }) => {
    consoleErrors = [];
    page.on('console', (message) => {
      if (message.type() === 'error') {
        consoleErrors.push(message.text());
      }
    });
    page.on('pageerror', (error) => consoleErrors.push(error.message));
  });

  test.afterEach(() => {
    expect(consoleErrors, `browser console errors: ${consoleErrors.join(' | ')}`).toEqual([]);
  });

  test('login, dashboard, tickets, and audit trail', async ({ page }) => {
    await page.goto('/');
    await expect(page.getByRole('heading', { name: 'Welcome back' })).toBeVisible();

    await page.getByLabel('Tenant').fill(DEMO_TENANT);
    await page.getByLabel('Email').fill(DEMO_EMAIL);
    await page.getByLabel('Password').fill(DEMO_PASSWORD);
    await page.getByRole('button', { name: 'Sign in' }).click();

    await expect(page.getByRole('heading', { name: /Good to see you/ })).toBeVisible();
    await expect(page.getByText('Latest ticket activity')).toBeVisible();
    await expect(page.getByText('SLA COMPLIANCE')).toBeVisible();

    await page.goto('/tickets');
    await expect(page.getByRole('heading', { name: 'Tickets', level: 1 })).toBeVisible();
    await expect(page.getByText('Incidents and service requests')).toBeVisible();
    const firstTicket = page.locator('.ticket-link').first();
    await expect(firstTicket).toBeVisible();
    await firstTicket.click();
    await expect(page.getByText('Move the ticket')).toBeVisible();
    await expect(page.getByText('SLA clock')).toBeVisible();

    await page.goto('/audit');
    await expect(page.getByRole('heading', { name: 'Audit trail', level: 1 })).toBeVisible();
    await expect(page.getByText('Append-only events chained with SHA-256')).toBeVisible();

    await page.goto('/sla');
    await expect(page.getByRole('heading', { name: 'SLA governance', level: 1 })).toBeVisible();

    await page.goto('/knowledge');
    await expect(page.getByRole('heading', { name: 'Knowledge base', level: 1 })).toBeVisible();
  });
});
