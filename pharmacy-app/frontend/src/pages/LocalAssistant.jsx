import { useState } from 'react';
import api, { errMsg } from '../api';

export default function LocalAssistant() {
  const [prompt, setPrompt] = useState('');
  const [messages, setMessages] = useState([
    {
      role: 'assistant',
      text: 'I can help with non-clinical PharmaOne 360 workflows like billing, inventory, and stock records.',
    },
  ]);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  const submit = async (event) => {
    event.preventDefault();
    const text = prompt.trim();
    if (!text || busy) return;

    setMessages((current) => [...current, { role: 'user', text }]);
    setPrompt('');
    setError('');
    setBusy(true);
    try {
      const { data } = await api.post('/assistant/chat', { prompt: text });
      setMessages((current) => [...current, { role: 'assistant', text: data.reply }]);
    } catch (requestError) {
      setError(errMsg(requestError));
    } finally {
      setBusy(false);
    }
  };

  return (
    <>
      <div className="head">
        <div>
          <h1>PharmaOne 360 Local Assistant</h1>
          <span>Powered by Ollama · llama3.2:latest</span>
        </div>
        <span className="badge ACTIVE">Local only</span>
      </div>
      <section className="panel local-assistant">
        <div className="assistant-messages" role="log" aria-live="polite">
          {messages.map((message, index) => (
            <p className={`assistant-message ${message.role}`} key={`${message.role}-${index}`}>
              <strong>{message.role === 'user' ? 'You' : 'Assistant'}</strong>
              <span>{message.text}</span>
            </p>
          ))}
          {busy && <p className="assistant-status" role="status">Waiting for local Ollama…</p>}
        </div>
        {error && <p className="alert err" role="alert">{error}</p>}
        <form className="assistant-form" onSubmit={submit}>
          <label className="f" htmlFor="assistant-prompt">
            Ask about PharmaOne 360 workflows
            <textarea
              id="assistant-prompt"
              maxLength={2000}
              rows={3}
              value={prompt}
              onChange={(event) => setPrompt(event.target.value)}
              placeholder="For example: How do I review stock that is close to expiry?"
            />
          </label>
          <button className="btn" disabled={busy || !prompt.trim()}>
            {busy ? 'Thinking…' : 'Ask local assistant'}
          </button>
        </form>
        <p className="assistant-disclaimer">
          Prompts go only to Ollama on this computer. The assistant cannot access pharmacy records.
          Do not enter patient details. For medical advice, consult a licensed pharmacist or clinician.
        </p>
      </section>
    </>
  );
}
