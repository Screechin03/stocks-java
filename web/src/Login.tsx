import { useState, type FormEvent } from 'react';
import { api, ApiError, type Session } from './api';

export function Login({ notice, onDone }: { notice: string; onDone: (s: Session) => void }) {
  const [isNew, setIsNew] = useState(!notice);
  const [name, setName] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError('');
    try {
      onDone(await (isNew ? api.register : api.login)(name, password));
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Something went wrong. Try again.');
      setBusy(false);
    }
  }

  return (
    <main className="login">
      <div className="blocks" aria-hidden="true">
        {[34, 52, 44, 66, 58, 80, 71, 96].map((h, i) => (
          <i key={i} className={i % 3 === 2 ? 'down' : i === 7 ? 'mine' : 'up'} style={{ height: `${h}%` }} />
        ))}
      </div>
      <section>
        <h1>Tilt</h1>
        <p className="lead">A practice stock market you can move with your hands. Real order matching, pretend money.</p>
        {notice && <p className="notice">{notice}</p>}
        <form onSubmit={submit}>
          <label>
            Name
            <input value={name} onChange={(e) => setName(e.target.value.toLowerCase())} required minLength={3} maxLength={20}
              pattern="[a-z0-9_\-]+" title="Letters, numbers, - and _" autoComplete="username" autoCapitalize="none" spellCheck={false} />
          </label>
          <label>
            Password
            <input type="password" value={password} onChange={(e) => setPassword(e.target.value)} required minLength={8} maxLength={72}
              autoComplete={isNew ? 'new-password' : 'current-password'} />
            {isNew && <small>At least 8 characters</small>}
          </label>
          {error && <p className="error" role="alert">{error}</p>}
          <button className="primary" disabled={busy}>{isNew ? 'Start with ₹10,00,000' : 'Log in'}</button>
        </form>
        <button className="link" onClick={() => { setIsNew(!isNew); setError(''); }}>
          {isNew ? 'I already have an account' : 'Create a new account'}
        </button>
      </section>
    </main>
  );
}
