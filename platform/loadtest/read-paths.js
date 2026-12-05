import http from 'k6/http';
import { check, sleep } from 'k6';

const BASE_URL = __ENV.BASE_URL || 'http://host.docker.internal:8080';
const TENANT = __ENV.OPSPILOT_TENANT || 'acme';
const EMAIL = __ENV.OPSPILOT_EMAIL || 'agent@acme.test';
const PASSWORD = __ENV.OPSPILOT_PASSWORD || 'Passw0rd!';

export const options = {
  scenarios: {
    read_paths: {
      executor: 'ramping-vus',
      startVUs: 1,
      stages: [
        { duration: '30s', target: 20 },
        { duration: '2m', target: 20 },
        { duration: '30s', target: 0 },
      ],
      gracefulRampDown: '10s',
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    http_req_duration: ['p(95)<500'],
    checks: ['rate>0.99'],
  },
};

export function setup() {
  const login = http.post(
    `${BASE_URL}/api/v1/auth/login`,
    JSON.stringify({ tenantSlug: TENANT, email: EMAIL, password: PASSWORD }),
    { headers: { 'Content-Type': 'application/json' }, tags: { endpoint: 'login' } },
  );
  check(login, { 'login succeeded': (r) => r.status === 200 });
  if (login.status !== 200) {
    throw new Error(`login failed: ${login.status} ${login.body}`);
  }
  return { accessToken: login.json('accessToken') };
}

export default function (data) {
  const headers = {
    Authorization: `Bearer ${data.accessToken}`,
    Accept: 'application/json',
  };

  const dashboard = http.get(`${BASE_URL}/api/v1/reports/dashboard`, {
    headers,
    tags: { endpoint: 'dashboard' },
  });
  check(dashboard, { 'dashboard 200': (r) => r.status === 200 });

  const tickets = http.get(`${BASE_URL}/api/v1/tickets?limit=20`, {
    headers,
    tags: { endpoint: 'tickets' },
  });
  check(tickets, { 'tickets 200': (r) => r.status === 200 });

  const sla = http.get(`${BASE_URL}/api/v1/reports/sla`, {
    headers,
    tags: { endpoint: 'sla-report' },
  });
  check(sla, { 'sla report 200': (r) => r.status === 200 });

  sleep(1);
}
