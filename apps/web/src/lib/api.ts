import type {
  LinkedIdentity, LoginResponse, MfaEnrollment, MfaStatus, OidcConfig, User,
} from './types';

const API_BASE = '/api/v1';
const TOKEN_KEY = 'opspilot.accessToken';
const SESSION_HINT = 'opspilot.hasSession';

let accessToken: string | null = sessionStorage.getItem(TOKEN_KEY);

export function getAccessToken(): string | null {
  return accessToken;
}

export function hasSessionHint(): boolean {
  return localStorage.getItem(SESSION_HINT) === '1';
}

export function setAccessToken(token: string | null): void {
  accessToken = token;
  if (token) {
    sessionStorage.setItem(TOKEN_KEY, token);
  } else {
    sessionStorage.removeItem(TOKEN_KEY);
  }
}

export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly correlationId?: string;

  constructor(status: number, code: string, message: string, correlationId?: string) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.code = code;
    this.correlationId = correlationId;
  }
}

export interface ApiResult<T> {
  data: T;
  etag: string | null;
}

type RequestOptions = Omit<RequestInit, 'body'> & { body?: unknown };

async function toError(response: Response): Promise<ApiError> {
  let code = 'request_failed';
  let message = `Request failed with status ${response.status}`;
  let correlationId: string | undefined;
  try {
    const problem = await response.json();
    code = problem.code ?? code;
    message = problem.detail ?? message;
    correlationId = problem.correlationId;
  } catch {
    // Non-JSON error body.
  }
  return new ApiError(response.status, code, message, correlationId);
}

const CSRF_COOKIE = 'opspilot_csrf';
const CSRF_HEADER = 'X-CSRF-Token';

function readCookie(name: string): string | null {
  const prefix = `${name}=`;
  for (const part of document.cookie.split(';')) {
    const value = part.trim();
    if (value.startsWith(prefix)) {
      return decodeURIComponent(value.slice(prefix.length));
    }
  }
  return null;
}

async function ensureCsrfToken(): Promise<string | null> {
  const existing = readCookie(CSRF_COOKIE);
  if (existing) {
    return existing;
  }
  try {
    const response = await fetch(`${API_BASE}/auth/csrf`, {
      method: 'GET',
      credentials: 'include',
    });
    if (!response.ok) {
      return null;
    }
    const body = (await response.json()) as { token?: string };
    return body.token ?? readCookie(CSRF_COOKIE);
  } catch {
    return null;
  }
}

async function send<T>(path: string, options: RequestOptions = {}, retry = true): Promise<ApiResult<T>> {
  const headers = new Headers(options.headers);
  if (options.body !== undefined && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json');
  }
  if (accessToken) {
    headers.set('Authorization', `Bearer ${accessToken}`);
  }
  if (path === '/auth/refresh' || path === '/auth/logout') {
    const csrf = await ensureCsrfToken();
    if (csrf) {
      headers.set(CSRF_HEADER, csrf);
    }
  }
  const response = await fetch(`${API_BASE}${path}`, {
    ...options,
    headers,
    credentials: 'include',
    body: options.body === undefined ? undefined : JSON.stringify(options.body),
  });

  if (response.status === 401 && retry && !path.startsWith('/auth/')) {
    const refreshed = await refreshSession();
    if (refreshed) {
      return send<T>(path, options, false);
    }
  }
  if (!response.ok) {
    throw await toError(response);
  }
  if (response.status === 204) {
    return { data: undefined as T, etag: response.headers.get('ETag') };
  }
  return {
    data: (await response.json()) as T,
    etag: response.headers.get('ETag'),
  };
}

export function apiGet<T>(path: string): Promise<ApiResult<T>> {
  return send<T>(path, { method: 'GET' });
}

export function apiPost<T>(path: string, body?: unknown, ifMatch?: string | null): Promise<ApiResult<T>> {
  const headers: Record<string, string> = {};
  if (ifMatch) {
    headers['If-Match'] = ifMatch;
  }
  return send<T>(path, { method: 'POST', body, headers });
}

export function apiPatch<T>(path: string, body?: unknown): Promise<ApiResult<T>> {
  return send<T>(path, { method: 'PATCH', body });
}

export function apiPut<T>(path: string, body?: unknown, stepUpToken?: string): Promise<ApiResult<T>> {
  const headers: Record<string, string> = {};
  if (stepUpToken) {
    headers['X-Step-Up-Token'] = stepUpToken;
  }
  return send<T>(path, { method: 'PUT', body, headers });
}

export function apiPostWithStepUp<T>(
  path: string,
  body: unknown,
  stepUpToken: string,
): Promise<ApiResult<T>> {
  return send<T>(path, {
    method: 'POST',
    body,
    headers: { 'X-Step-Up-Token': stepUpToken },
  });
}

/** Re-confirms the signed-in user and returns a short-lived step-up token. */
export function stepUp(secret: string): Promise<ApiResult<{ stepUpToken: string; expiresInSeconds: number }>> {
  return send('/auth/step-up', { method: 'POST', body: { secret } }, false);
}

export function apiDelete<T>(path: string): Promise<ApiResult<T>> {
  return send<T>(path, { method: 'DELETE' });
}

export type LoginOutcome =
  | { user: User }
  | { mfaRequired: true; mfaToken: string }
  | { mfaEnrollmentRequired: true; mfaToken: string };

export async function loginRequest(tenantSlug: string, email: string, password: string): Promise<LoginOutcome> {
  const result = await send<LoginResponse>('/auth/login', {
    method: 'POST',
    body: { tenantSlug, email, password },
  }, false);
  if (result.data.mfaEnrollmentRequired && result.data.mfaToken) {
    return { mfaEnrollmentRequired: true, mfaToken: result.data.mfaToken };
  }
  if (result.data.mfaRequired && result.data.mfaToken) {
    return { mfaRequired: true, mfaToken: result.data.mfaToken };
  }
  if (!result.data.accessToken || !result.data.user) {
    throw new ApiError(500, 'invalid_login_response', 'The server did not return a session');
  }
  setAccessToken(result.data.accessToken);
  localStorage.setItem(SESSION_HINT, '1');
  return { user: result.data.user };
}

export function startRequiredEnrollment(mfaToken: string): Promise<ApiResult<MfaEnrollment>> {
  return send<MfaEnrollment>('/auth/mfa/enroll/start', {
    method: 'POST',
    body: { mfaToken },
  }, false);
}

export async function completeRequiredEnrollment(
  mfaToken: string,
  code: string,
): Promise<{ user: User; recoveryCodes: string[] }> {
  const result = await send<LoginResponse>('/auth/mfa/enroll/complete', {
    method: 'POST',
    body: { mfaToken, code },
  }, false);
  if (!result.data.accessToken || !result.data.user) {
    throw new ApiError(500, 'invalid_login_response', 'The server did not return a session');
  }
  setAccessToken(result.data.accessToken);
  localStorage.setItem(SESSION_HINT, '1');
  return { user: result.data.user, recoveryCodes: result.data.recoveryCodes ?? [] };
}

export async function verifyMfa(mfaToken: string, code: string): Promise<User> {
  const result = await send<LoginResponse>('/auth/mfa/verify', {
    method: 'POST',
    body: { mfaToken, code },
  }, false);
  if (!result.data.accessToken || !result.data.user) {
    throw new ApiError(500, 'invalid_login_response', 'The server did not return a session');
  }
  setAccessToken(result.data.accessToken);
  localStorage.setItem(SESSION_HINT, '1');
  return result.data.user;
}

export function getMfaStatus(): Promise<ApiResult<MfaStatus>> {
  return apiGet<MfaStatus>('/auth/mfa/status');
}

export function getOidcConfig(): Promise<ApiResult<OidcConfig>> {
  return send<OidcConfig>('/auth/oidc/config', { method: 'GET' }, false);
}

/** Full-page redirect to the identity provider; the callback returns to /login. */
export function startOidcLogin(tenantSlug: string): void {
  window.location.assign(
    `${API_BASE}/auth/oidc/start?tenant=${encodeURIComponent(tenantSlug)}`,
  );
}

/**
 * Links the signed-in account to the identity provider. The API returns the
 * provider URL so the bearer token can be sent; the browser then navigates.
 */
export async function startOidcLink(): Promise<void> {
  const result = await apiPost<{ authorizationUrl: string }>('/auth/oidc/link/start');
  window.location.assign(result.data.authorizationUrl);
}

export function getOidcLinks(): Promise<ApiResult<LinkedIdentity[]>> {
  return send<LinkedIdentity[]>('/auth/oidc/link', { method: 'GET' });
}

export function unlinkOidc(): Promise<ApiResult<void>> {
  return apiDelete<void>('/auth/oidc/link');
}

export async function exchangeOidcCode(code: string): Promise<User> {
  const result = await send<LoginResponse>('/auth/oidc/exchange', {
    method: 'POST',
    body: { code },
  }, false);
  if (!result.data.accessToken || !result.data.user) {
    throw new ApiError(500, 'invalid_sso_response', 'The server did not return a session');
  }
  setAccessToken(result.data.accessToken);
  localStorage.setItem(SESSION_HINT, '1');
  return result.data.user;
}

export function enrollMfa(): Promise<ApiResult<MfaEnrollment>> {
  return apiPost<MfaEnrollment>('/auth/mfa/enroll');
}

export function activateMfa(code: string): Promise<ApiResult<{ recoveryCodes: string[] }>> {
  return apiPost<{ recoveryCodes: string[] }>('/auth/mfa/activate', { code });
}

export function disableMfa(password: string, code: string): Promise<ApiResult<void>> {
  return apiPost<void>('/auth/mfa/disable', { password, code });
}

export async function refreshSession(): Promise<User | null> {
  try {
    const result = await send<LoginResponse>('/auth/refresh', { method: 'POST' }, false);
    if (!result.data.accessToken || !result.data.user) {
      throw new Error('The refresh response did not contain a session');
    }
    setAccessToken(result.data.accessToken);
    localStorage.setItem(SESSION_HINT, '1');
    return result.data.user;
  } catch {
    setAccessToken(null);
    localStorage.removeItem(SESSION_HINT);
    return null;
  }
}

export async function logoutRequest(): Promise<void> {
  try {
    await send<void>('/auth/logout', { method: 'POST' }, false);
  } finally {
    setAccessToken(null);
    localStorage.removeItem(SESSION_HINT);
  }
}

export function can(user: User | null, permission: string): boolean {
  if (!user) {
    return false;
  }
  return user.roles.includes('ADMIN') || user.permissions.includes('*')
    || user.permissions.includes(permission);
}

export function isInternal(user: User | null): boolean {
  return !!user && (user.roles.includes('ADMIN') || user.roles.includes('AGENT')
    || user.roles.includes('LEAD') || user.roles.includes('APPROVER'));
}
