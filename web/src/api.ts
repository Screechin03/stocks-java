/** source: the real index or share it follows. null = our own market, which anybody can push. */
export interface Instrument { symbol: string; name: string | null; source: string | null; lower: number; upper: number; tickSize: number }
export interface Position { symbol: string; available: number; held: number; cost: number }
export interface Trade { tradeId: string; orderId: number; symbol: string; side: 'BUY' | 'SELL'; quantity: number; pricePaise: number; at: string }
export interface Portfolio { trader: string; cashAvailable: number; cashHeld: number; realisedPnl: number; positions: Position[]; recentFills: Trade[] }
export interface Order {
  id: number; symbol: string; side: 'BUY' | 'SELL'; type: 'LIMIT' | 'MARKET'; price: number | null; quantity: number;
  filledQuantity: number; status: 'PENDING_NEW' | 'OPEN' | 'PARTIALLY_FILLED' | 'FILLED' | 'CANCELLED' | 'EXPIRED' | 'REJECTED';
  rejectReason: string | null; createdAt: string;
}
/** Prices in rupees. One of the two may be missing. */
export interface Trigger {
  id: number; symbol: string; side: 'BUY' | 'SELL'; quantity: number; lower: number | null; upper: number | null;
  status: 'WAITING' | 'FIRED' | 'DONE' | 'FAILED' | 'CANCELLED'; firedPrice: number | null; orderId: number | null;
  reason: string | null; updatedAt: string;
}
export interface NewTrigger { symbol: string; side: string; quantity: number; lower?: string; upper?: string }
/** A real market we follow. REPLAY = it is closed and its last session runs again. `at` is the moment the price is from. */
export interface Listing { symbol: string; name: string; state: 'LIVE' | 'REPLAY' | 'LATE'; price: number; previousClose: number; at: string }
export interface Session { accessToken: string; username: string; expiresAt: string }

export const isActive = (o: Order) => o.status === 'PENDING_NEW' || o.status === 'OPEN' || o.status === 'PARTIALLY_FILLED';

/** sessionStorage: gone when the tab closes. Any script on the page could read it, so this app loads no third-party ones. */
const KEY = 'tilt.session';
export const session = {
  load(): Session | null {
    const raw = sessionStorage.getItem(KEY);
    const s = raw ? (JSON.parse(raw) as Session) : null;
    return s && new Date(s.expiresAt) > new Date() ? s : null;
  },
  save: (s: Session) => sessionStorage.setItem(KEY, JSON.stringify(s)),
  clear: () => sessionStorage.removeItem(KEY),
};

export class ApiError extends Error {
  constructor(readonly status: number, message: string) {
    super(message);
  }
}

/** Set by App: what to do when the server says our token is no longer valid. */
export const onExpired = { run: () => {} };

async function call<T>(method: string, path: string, body?: unknown): Promise<T> {
  const token = session.load()?.accessToken;
  let response: Response;
  try {
    response = await fetch(path, {
      method,
      headers: {
        ...(body ? { 'Content-Type': 'application/json' } : {}),
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
      },
      body: body ? JSON.stringify(body) : undefined,
    });
  } catch {
    throw new ApiError(0, 'Can\u2019t reach the exchange. Is it running?');
  }
  if (response.ok) {
    const text = await response.text();
    return (text ? JSON.parse(text) : undefined) as T;
  }
  if (response.status === 401 && !path.startsWith('/auth/')) onExpired.run();
  // Every service answers errors as RFC 9457 problem details, so `detail` is written for people.
  const problem = await response.json().catch(() => null);
  throw new ApiError(response.status, problem?.detail ?? 'The exchange didn\u2019t answer. Try again in a moment.');
}

export const api = {
  register: (username: string, password: string) => call<Session>('POST', '/auth/register', { username, password }),
  login: (username: string, password: string) => call<Session>('POST', '/auth/login', { username, password }),
  instruments: () => call<Instrument[]>('GET', '/api/instruments'),
  welcome: () => call<Portfolio>('POST', '/api/me/welcome'),
  portfolio: () => call<Portfolio>('GET', '/api/me/portfolio'),
  orders: () => call<Order[]>('GET', '/api/orders'),
  place: (o: { symbol: string; side: string; type: string; quantity: number; price?: string }) => call<Order>('POST', '/api/orders', o),
  cancel: (id: number) => call<Order>('DELETE', `/api/orders/${id}`),
  triggers: () => call<Trigger[]>('GET', '/api/triggers'),
  addTrigger: (t: NewTrigger) => call<Trigger>('POST', '/api/triggers', t),
  changeTrigger: (id: number, t: { quantity: number; lower: number | null; upper: number | null }) => call<Trigger>('PUT', `/api/triggers/${id}`, t),
  cancelTrigger: (id: number) => call<void>('DELETE', `/api/triggers/${id}`),
  listings: () => call<Listing[]>('GET', '/api/listings'),
  follow: (link: string) => call<Listing>('POST', '/api/listings', { link }),
  /** One page, newest first. `before` is the `next` of the previous page. */
  history: (symbol?: string, before?: string | null) =>
    call<{ trades: Trade[]; next: string | null }>('GET', `/api/history/trades?${new URLSearchParams({ ...(symbol ? { symbol } : {}), ...(before ? { before } : {}) })}`),
  push: (symbol: string, price: number) => call<{ price: number }>('POST', `/api/sandbox/${symbol}`, { price }),
};
