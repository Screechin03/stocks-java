export interface Instrument { symbol: string; lower: number; upper: number; tickSize: number }
export interface Position { symbol: string; available: number; held: number; cost: number }
export interface Fill { tradeId: string; orderId: number; symbol: string; side: 'BUY' | 'SELL'; quantity: number; pricePaise: number; at: string }
export interface Portfolio { trader: string; cashAvailable: number; cashHeld: number; realisedPnl: number; positions: Position[]; recentFills: Fill[] }
export interface Order {
  id: number; symbol: string; side: 'BUY' | 'SELL'; type: 'LIMIT' | 'MARKET'; price: number | null; quantity: number;
  filledQuantity: number; status: 'PENDING_NEW' | 'OPEN' | 'PARTIALLY_FILLED' | 'FILLED' | 'CANCELLED' | 'EXPIRED' | 'REJECTED';
  rejectReason: string | null; createdAt: string;
}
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
  push: (symbol: string, price: number) => call<{ price: number }>('POST', `/api/sandbox/${symbol}`, { price }),
};
