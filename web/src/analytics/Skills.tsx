import { useCallback, useEffect, useState } from 'react';
import { api, type Skill, type SkillProfile } from '../api';
import { OVER, STAGES, useRun } from '../agents/run';
import { notify } from '../notify';
import { PAGES, type Page } from '../Header';

const day = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short' });
const on = (iso: string | null) => (iso ? day.format(new Date(iso)) : '');

/**
 * Your skills: the basics everyone has, and the ones the coach wrote for you. The server checks them against what you
 * really did and keeps them: a skill once done stays done. Open one to read why it matters and the steps to follow.
 */
export function Skills() {
  const [profile, setProfile] = useState<SkillProfile | null>(null);
  const [problem, setProblem] = useState('');
  const [show, setShow] = useState<'todo' | 'done'>('todo');
  const [open, setOpen] = useState<string | null>(null);
  const [fresh, setFresh] = useState<string[]>([]);
  const coach = useRun<{ added: Skill[] }>('tilt.coach');
  const [asking, setAsking] = useState(false);
  const [refused, setRefused] = useState('');

  const load = useCallback(() => api.skills().then((p) => { setProfile(p); setProblem(''); }, (e: Error) => setProblem(e.message)), []);

  useEffect(() => {
    void load();
    const again = setInterval(() => { if (!document.hidden) void load(); }, 60_000);
    const back = () => { if (!document.hidden) void load(); };
    document.addEventListener('visibilitychange', back);
    return () => { clearInterval(again); document.removeEventListener('visibilitychange', back); };
  }, [load]);

  // When the coach finishes, its skills are in the profile: load it, and open the first new one.
  const finished = coach.run?.stage === 'DONE' ? coach.run.result?.added : undefined;
  useEffect(() => {
    if (!finished?.length) return;
    setFresh(finished.map((s) => s.id));
    setShow('todo');
    setOpen(finished[0].id);
    void load();
  }, [finished, load]);

  const suggest = async () => {
    setAsking(true);
    setRefused('');
    try {
      coach.follow(await api.suggestSkills());
    } catch (e) {
      setRefused((e as Error).message);
    } finally {
      setAsking(false);
    }
  };

  const drop = async (s: Skill) => {
    try {
      await api.dropSkill(s.id);
      notify(`Dropped “${s.name}”. The coach can suggest another one.`);
      setOpen(null);
      await load();
    } catch (e) {
      setRefused((e as Error).message);
    }
  };

  if (!profile) {
    return (
      <section className="panel progress" aria-busy={!problem}>
        <h2>Your skills</h2>
        {problem ? <p className="error">{problem}</p> : <p className="empty">Checking your skills against your trades.</p>}
      </section>
    );
  }

  const working = !!coach.run && !OVER.includes(coach.run.stage);
  const full = profile.openSuggested >= profile.maxOpen;
  const suggested = profile.skills.filter((s) => s.suggested);
  const basics = profile.skills.filter((s) => !s.suggested);
  const todo = profile.skills.filter((s) => !s.doneAt);
  const done = profile.skills.filter((s) => s.doneAt).sort((a, b) => Date.parse(b.doneAt!) - Date.parse(a.doneAt!));
  const counted = (list: Skill[]) => `${list.filter((s) => s.doneAt).length} of ${list.length}`;

  return (
    <section className="panel progress">
      <div className="head">
        <h2>Your skills <span>{profile.done} of {profile.total} done</span></h2>
        <button className="primary" onClick={suggest} disabled={!profile.coachReady || full || working || asking}>
          {working || asking ? 'The coach is reading your trades' : 'Suggest new skills'}
        </button>
      </div>

      <div className="tracker">
        <ol aria-label="Every skill, in order">
          {profile.skills.map((s) => (
            <li key={s.id} style={{ ['--done' as string]: s.doneAt ? 1 : s.have / s.need }} title={`${s.name}: ${s.progress}`} />
          ))}
        </ol>
        <p>
          <span>Basics {counted(basics)}</span>
          {suggested.length > 0 && <span>Suggested for you {counted(suggested)}</span>}
          <span>{todo.filter((s) => s.have > 0).length} under way</span>
        </p>
      </div>

      <Coaching profile={profile} full={full} refused={refused} stage={coach.run?.stage} error={coach.run?.error ?? coach.lost} working={working} />

      <div className="switch" role="group" aria-label="Which skills">
        <button aria-pressed={show === 'todo'} onClick={() => setShow('todo')}>To do {todo.length}</button>
        <button aria-pressed={show === 'done'} onClick={() => setShow('done')}>Done {done.length}</button>
      </div>

      {show === 'todo' ? (
        todo.length === 0 ? <p className="empty">Every skill is done. Ask the coach for the next ones.</p> : (
          <>
            {todo.some((s) => s.suggested) && <Group title="Suggested for you" skills={todo.filter((s) => s.suggested)} open={open} setOpen={setOpen} fresh={fresh} drop={drop} />}
            {todo.some((s) => !s.suggested) && <Group title="Basics" skills={todo.filter((s) => !s.suggested)} open={open} setOpen={setOpen} fresh={fresh} drop={drop} />}
          </>
        )
      ) : (
        done.length === 0 ? <p className="empty">Nothing done yet. Open a skill under To do and follow its steps.</p>
          : <Group title="Done, newest first" skills={done} open={open} setOpen={setOpen} fresh={fresh} drop={drop} />
      )}
    </section>
  );
}

function Coaching({ profile, full, refused, stage, error, working }: {
  profile: SkillProfile; full: boolean; refused: string; stage?: string; error?: string | null; working: boolean;
}) {
  if (refused) return <p className="error">{refused}</p>;
  if (working) return <p className="coach-note" aria-live="polite">{STAGES[stage as keyof typeof STAGES] ?? 'Thinking'}: the coach is reading your profile and your trades, then writes three skills that stretch you one step further. Code checks each one before it is kept.</p>;
  if (stage === 'FAILED' && error) return <p className="error">{error}</p>;
  if (!profile.coachReady) return <p className="coach-note">New skills are written by an AI coach that reads how you trade. It needs a Gemini key on the server: set GEMINI_API_KEY, then restart agent-service.</p>;
  if (full) return <p className="coach-note">You have {profile.maxOpen} suggested skills to finish. Finish or drop one, then ask for more.</p>;
  return <p className="coach-note">The coach reads your profile and your trades, then writes the next three skills for you. They count only what you do after they are suggested.</p>;
}

function Group({ title, skills, open, setOpen, fresh, drop }: {
  title: string; skills: Skill[]; open: string | null; setOpen: (id: string | null) => void; fresh: string[]; drop: (s: Skill) => void;
}) {
  return (
    <div className="skill-group">
      <h3>{title}</h3>
      <ul className="skills">
        {skills.map((s) => <Row key={s.id} skill={s} open={open === s.id} toggle={() => setOpen(open === s.id ? null : s.id)} fresh={fresh.includes(s.id)} drop={drop} />)}
      </ul>
    </div>
  );
}

function Row({ skill: s, open, toggle, fresh, drop }: { skill: Skill; open: boolean; toggle: () => void; fresh: boolean; drop: (s: Skill) => void }) {
  const body = `skill-${s.id}`;
  const part = s.doneAt ? 1 : s.have / s.need;
  return (
    <li data-done={s.doneAt ? '' : undefined} data-going={!s.doneAt && (s.have > 0 || fresh) ? '' : undefined} data-open={open || undefined}>
      <button className="row" aria-expanded={open} aria-controls={body} onClick={toggle}>
        <b>{s.name}</b>
        <span className="chip">{s.doneAt ? `Done ${on(s.doneAt)}` : fresh ? 'New' : s.have > 0 ? 'Under way' : 'Not yet'}</span>
        <i className="bar" style={{ ['--part' as string]: part }} aria-hidden="true" />
        <small>{s.doneAt ? s.teaches : s.progress}</small>
      </button>
      {open && (
        <div className="body" id={body}>
          <p>{s.teaches}</p>
          {s.reason && <p className="reason"><b>Why you:</b> {s.reason}</p>}
          <ol className="todo">
            {s.steps.map((step, i) => (
              <li key={i}>
                <span>{step.text}</span>
                {/* one link where the page changes, not on every step */}
                {step.page && step.page in PAGES && step.page !== s.steps[i - 1]?.page && <a className="link" href={`#${step.page}`}>Open {PAGES[step.page as Page]}</a>}
              </li>
            ))}
          </ol>
          <p className="checked">
            {s.doneAt ? `Done on ${on(s.doneAt)}. It stays in your profile.`
              : s.suggested ? `Counts what you do from ${on(s.createdAt)} on. Checked against your trades each time you open this page.`
                : 'Checked against your trades each time you open this page.'}
          </p>
          {s.suggested && !s.doneAt && <button className="link" onClick={() => drop(s)}>Drop this skill</button>}
        </div>
      )}
    </li>
  );
}
