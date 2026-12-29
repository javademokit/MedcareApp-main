import { useState } from 'react';
import { Link } from 'react-router-dom';
import { classLabel, semesterName, useTerm } from '../terms.jsx';
import Subjects from './results/Subjects.jsx';
import MarksGrid from './results/MarksGrid.jsx';
import ClassResult from './results/ClassResult.jsx';

const TABS = [['subjects', 'Subjects'], ['marks', 'Enter marks'], ['result', 'Result']];

export default function Results() {
  const term = useTerm();
  const { year, semester, current } = term;
  const [tab, setTab] = useState('result');
  const [dirty, setDirty] = useState(false);

  // Moving away from half-typed marks needs a yes.
  const leave = (go) => {
    if (dirty && !window.confirm('You have changes that are not saved. Leave without saving?')) return;
    setDirty(false); go();
  };
  const shown = semester === 0 ? 'result' : tab;
  const section = current && { year, semester, className: current.className, section: current.section };
  const key = section && Object.values(section).join('|');

  return (
    <div className="page wide">
      <h1>Results and marksheets</h1>
      <div className="card">
        <div className="row">
          <label className="inline">Academic year<select value={year} onChange={(e) => { const v = e.target.value; leave(() => term.set({ year: v })); }}>{term.years.map((y) => <option key={y}>{y}</option>)}</select></label>
          <div className="seg" role="group" aria-label="Semester">
            {[1, 2, 0].map((s) => <button key={s} type="button" aria-pressed={semester === s} onClick={() => leave(() => term.set({ semester: s }))}>{semesterName(s)}</button>)}
          </div>
          <label className="inline">Class<select value={current ? classLabel(current) : ''} onChange={(e) => { const v = e.target.value; leave(() => term.set({ class: v })); }}>
            {!current && <option value="">Choose</option>}{term.classes.map((c) => <option key={classLabel(c)}>{classLabel(c)}</option>)}</select></label>
        </div>
        {semester !== 0 && (
          <div className="tabs" role="tablist">
            {TABS.map(([id, label]) => <button key={id} role="tab" aria-selected={shown === id} onClick={() => { if (id !== shown) leave(() => setTab(id)); }}>{label}</button>)}
          </div>
        )}
        {term.error && <p className="error">{term.error}</p>}
        {term.loaded && !term.classes.length && <p className="muted">No classes yet. <Link to="/students">Add students</Link>, then register them.</p>}
      </div>
      {section && shown === 'subjects' && <Subjects key={key} section={section} onDirty={setDirty} onSaved={() => setTab('marks')} />}
      {section && shown === 'marks' && <MarksGrid key={key} section={section} onDirty={setDirty} onSubjects={() => setTab('subjects')} />}
      {section && shown === 'result' && <ClassResult key={key} section={section} />}
    </div>
  );
}
