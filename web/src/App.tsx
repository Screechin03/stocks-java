import { useCallback, useEffect, useState } from 'react';
import { onExpired, session, type Session } from './api';
import { Agents } from './Agents';
import { Analytics } from './Analytics';
import { Desk } from './Desk';
import { Header, usePage } from './Header';
import { Login } from './Login';
import { Options } from './Options';
import { Rewind } from './Rewind';
import { Notices } from './notify';
import { Strategies } from './Strategies';

export function App() {
  const [user, setUser] = useState<Session | null>(() => session.load());
  const [notice, setNotice] = useState('');
  const page = usePage();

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
  const header = <Header user={user.username} onLeave={() => leave()} />;
  return <>
    {page === 'trade' ? <Desk header={header} /> : (
    <div className="pages-shell">
      {header}
      {page === 'options' && <Options />}
      {page === 'strategies' && <Strategies />}
      {page === 'rewind' && <Rewind />}
      {page === 'analytics' && <Analytics />}
      {page === 'agents' && <Agents />}
    </div>
    )}
    <Notices />
  </>;
}
