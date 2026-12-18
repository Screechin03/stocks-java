import { useCallback, useEffect, useState } from 'react';
import { onExpired, session, type Session } from './api';
import { Desk } from './Desk';
import { Login } from './Login';

export function App() {
  const [user, setUser] = useState<Session | null>(() => session.load());
  const [notice, setNotice] = useState('');

  const leave = useCallback((message = '') => {
    session.clear();
    setNotice(message);
    setUser(null);
  }, []);

  useEffect(() => {
    onExpired.run = () => leave('You were logged out after two hours. Log in to carry on; your shares are safe.');
  }, [leave]);

  if (!user) {
    return (
      <Login
        notice={notice}
        onDone={(s) => {
          session.save(s);
          setUser(s);
        }}
      />
    );
  }
  return <Desk user={user.username} onLeave={() => leave()} />;
}
