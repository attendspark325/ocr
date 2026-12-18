import crypto from 'crypto';
import type { NextFunction, Request, Response } from 'express';
import { store } from './store.ts';
import type { PublicUser, UserRole } from '../src/types/platform.ts';

const TOKEN_TTL_MS = 30 * 24 * 60 * 60 * 1000;
/** Guest sessions (and the guest's data) live for 7 days unless the guest creates an account. */
export const GUEST_TTL_MS = 7 * 24 * 60 * 60 * 1000;
const SCRYPT_KEYLEN = 64;

export interface AuthedRequest extends Request {
  user?: PublicUser;
}

export function hashPassword(password: string): string {
  const salt = crypto.randomBytes(16);
  const hash = crypto.scryptSync(password, salt, SCRYPT_KEYLEN);
  return `scrypt$${salt.toString('hex')}$${hash.toString('hex')}`;
}

export function verifyPassword(password: string, stored: string): boolean {
  const [scheme, saltHex, hashHex] = stored.split('$');
  if (scheme !== 'scrypt' || !saltHex || !hashHex) return false;
  const expected = Buffer.from(hashHex, 'hex');
  const actual = crypto.scryptSync(password, Buffer.from(saltHex, 'hex'), expected.length);
  return expected.length === actual.length && crypto.timingSafeEqual(expected, actual);
}

function hashToken(token: string): string {
  return crypto.createHash('sha256').update(token).digest('hex');
}

export function issueToken(userId: string, ttlMs: number = TOKEN_TTL_MS): { token: string; expiresAt: string } {
  const token = crypto.randomBytes(32).toString('base64url');
  const expiresAt = new Date(Date.now() + ttlMs).toISOString();
  const state = store.getState();
  const now = Date.now();
  state.sessions = state.sessions.filter((s) => Date.parse(s.expiresAt) > now);
  state.sessions.push({ tokenHash: hashToken(token), userId, expiresAt, createdAt: new Date().toISOString() });
  store.persist();
  return { token, expiresAt };
}

export function revokeToken(token: string) {
  const state = store.getState();
  const h = hashToken(token);
  state.sessions = state.sessions.filter((s) => s.tokenHash !== h);
  store.persist();
}

export function toPublicUser(u: { id: string; email: string; name: string; role: UserRole; createdAt: string }): PublicUser {
  // Guests have an internal placeholder address that is never shown to clients.
  return { id: u.id, email: u.role === 'guest' ? '' : u.email, name: u.name, role: u.role, createdAt: u.createdAt };
}

export function extractToken(req: Request): string | undefined {
  const header = req.headers.authorization;
  if (header?.startsWith('Bearer ')) return header.slice(7).trim();
  return undefined;
}

/** Attaches req.user when a valid bearer token is present. */
export function attachUser(req: AuthedRequest, _res: Response, next: NextFunction) {
  const token = extractToken(req);
  if (token) {
    const h = hashToken(token);
    const session = store.getState().sessions.find((s) => s.tokenHash === h);
    if (session && Date.parse(session.expiresAt) > Date.now()) {
      const user = store.getState().users.find((u) => u.id === session.userId);
      if (user) req.user = toPublicUser(user);
    }
  }
  next();
}

const PUBLIC_PATHS = new Set(['/api/v1/health', '/api/v1/auth/login', '/api/v1/auth/register', '/api/v1/auth/guest']);

/**
 * Enforces authentication on every /api route unless REQUIRE_AUTH=false.
 * REQUIRE_AUTH=false keeps the legacy browser UI (which has no sign-in yet) usable in local dev.
 */
export function requireAuthUnlessPublic(req: AuthedRequest, res: Response, next: NextFunction) {
  if (!req.path.startsWith('/api/')) return next();
  if (PUBLIC_PATHS.has(req.path)) return next();
  if (process.env.REQUIRE_AUTH === 'false') return next();
  if (!req.user) {
    res.status(401).json({ error: 'Authentication required. Sign in to continue.' });
    return;
  }
  next();
}

/** Role gate that is ALWAYS enforced, even when REQUIRE_AUTH=false. */
export function requireRole(...roles: UserRole[]) {
  return (req: AuthedRequest, res: Response, next: NextFunction) => {
    if (!req.user) {
      res.status(401).json({ error: 'Sign in with an authorized account to perform this action.' });
      return;
    }
    if (!roles.includes(req.user.role)) {
      res.status(403).json({ error: `This action requires one of these roles: ${roles.join(', ')}.` });
      return;
    }
    next();
  };
}

// Fixed-window limiter for credential endpoints (brute-force protection).
const attempts = new Map<string, { count: number; windowStart: number }>();
export function rateLimit(limit: number, windowMs: number) {
  return (req: Request, res: Response, next: NextFunction) => {
    const key = `${req.ip}|${req.path}|${String(req.body?.email || '').toLowerCase()}`;
    const now = Date.now();
    const entry = attempts.get(key);
    if (!entry || now - entry.windowStart > windowMs) {
      attempts.set(key, { count: 1, windowStart: now });
      return next();
    }
    entry.count += 1;
    if (entry.count > limit) {
      res.setHeader('Retry-After', String(Math.ceil((entry.windowStart + windowMs - now) / 1000)));
      res.status(429).json({ error: 'Too many attempts. Please wait and try again.' });
      return;
    }
    next();
  };
}

export function isGuest(req: AuthedRequest): boolean {
  return req.user?.role === 'guest';
}

/** Blocks guest sessions from features that need a full account (library, exams, workspace admin). */
export function blockGuests(req: AuthedRequest, res: Response, next: NextFunction) {
  if (isGuest(req)) {
    res.status(403).json({
      error: 'Guest mode does not include this feature. Create a free account to use it.',
      code: 'GUEST_RESTRICTED',
    });
    return;
  }
  next();
}

export function revokeAllTokensForUser(userId: string) {
  const state = store.getState();
  state.sessions = state.sessions.filter((s) => s.userId !== userId);
}
