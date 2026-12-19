import { useEffect, useState } from 'react';
import api, { errorText } from '../api.js';

const EXAMPLES = ['Admission process for new students', 'Fee collection and reminders for Term 2', 'Exam and report card process', 'Follow up on students who are often absent'];

export default function AiWorkflow() {
  const [prompt, setPrompt] = useState('');
  const [result, setResult] = useState(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [aiOn, setAiOn] = useState(null);

  useEffect(() => { api.get('/ai/status').then((r) => setAiOn(r.data.aiEnabled)).catch(() => setAiOn(null)); }, []);

  const run = async (text) => {
    const p = (text ?? prompt).trim();
    if (!p) { setError('Describe the process you want, in a few words.'); return; }
    setBusy(true); setError('');
    try { const r = await api.post('/ai/workflow', { prompt: p }); setResult(r.data); }
    catch (e) { setError(errorText(e)); } finally { setBusy(false); }
  };

  return (
    <div className="page">
      <h1>AI workflow</h1>
      <p className="muted">Describe a school process and get a first draft of the steps, who does each one, and when. Staff review it before using it.</p>
      <div className="card">
        <textarea rows="3" value={prompt} onChange={(e) => setPrompt(e.target.value)} placeholder="Example: How we handle new admissions from enquiry to first day" />
        <div className="row">{EXAMPLES.map((x) => <button key={x} className="chip" onClick={() => { setPrompt(x); run(x); }}>{x}</button>)}</div>
        <div className="row"><button className="btn" onClick={() => run()} disabled={busy}>{busy ? 'Drafting…' : 'Generate workflow'}</button>{error && <span className="error">{error}</span>}</div>
        {aiOn === false && <p className="muted">AI is off, so drafts come from built-in templates. Set the OPENAI_API_KEY environment variable and restart the backend to use AI.</p>}
      </div>
      {result && (
        <section className="card">
          <h2>{result.title}</h2>
          {result.note && <p className="muted">{result.note}</p>}
          <ol className="flow">
            {result.steps.map((s, i) => (
              <li key={i}><span className="flow-num">{i + 1}</span><div><strong>{s.step}</strong><small>{s.owner} · {s.when}</small></div></li>
            ))}
          </ol>
          <p className="muted">Drafted by {result.source === 'ai' ? 'AI' : 'a built-in template'}. Check it against your school's rules.</p>
        </section>
      )}
    </div>
  );
}
