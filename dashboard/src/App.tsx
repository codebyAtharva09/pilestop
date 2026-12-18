import { useEffect, useMemo, useState } from 'react';
import dmeExclusions from '../../data/corridors/dme-nuh.exclusions.geojson?raw';
import dmeRoad from '../../data/corridors/dme-nuh.geojson?raw';
import yewExclusions from '../../data/corridors/yew-mathura.exclusions.geojson?raw';
import yewRoad from '../../data/corridors/yew-mathura.geojson?raw';
import { connectLive, loadConfig } from './live';
import { MapView, type Corridors } from './MapView';
import { sampleState } from './sample';
import { addDecision, addIncident, emptyState, explain, parseDecision, parseIncident, type State } from './state';

const corridors: Corridors = {
  'dme-nuh': { road: JSON.parse(dmeRoad), exclusions: JSON.parse(dmeExclusions) },
  'yew-mathura': { road: JSON.parse(yewRoad), exclusions: JSON.parse(yewExclusions) },
};

const time = (ts: number) => (ts > 1e12 ? new Date(ts).toLocaleTimeString() : '');

export function App() {
  const [state, setState] = useState<State>(emptyState);
  const [status, setStatus] = useState('Starting');
  const [sample, setSample] = useState(false);

  useEffect(() => {
    let stop: (() => void) | undefined;
    let gone = false;
    void (async () => {
      const cfg = await loadConfig();
      if (gone) return;
      if (!cfg) {
        setSample(true);
        setState(sampleState(corridors['dme-nuh'].road));
        setStatus('Not connected: no config.json');
        return;
      }
      try {
        const close = await connectLive(
          cfg,
          (topic, payload) => {
            if (topic.endsWith('/incidents')) {
              const i = parseIncident(payload);
              if (i) setState((s) => addIncident(s, i));
            } else {
              const d = parseDecision(payload);
              if (d) setState((s) => addDecision(s, d));
            }
          },
          setStatus,
        );
        if (gone) close();
        else stop = close;
      } catch (e) {
        setStatus(`Live: ${(e as Error).message}`);
      }
    })();
    return () => {
      gone = true;
      stop?.();
    };
  }, []);

  const incidents = useMemo(() => Object.values(state.incidents).sort((a, b) => b.ts - a.ts), [state.incidents]);
  const replay = incidents.some((i) => i.replay) || state.rows.some((r) => r.replay);

  return (
    <div className="app">
      <header>
        <h1>Kohra Alert</h1>
        <span>{status}</span>
        {sample && <strong className="badge sample">SAMPLE DATA, not live</strong>}
        {replay && <strong className="badge replay">REPLAY (simulated vehicles)</strong>}
      </header>
      <main>
        <MapView corridors={corridors} incidents={incidents} />
        <aside>
          <h2>Incidents</h2>
          {incidents.length === 0 && <p className="muted">None yet. They appear here when a vehicle stops suddenly.</p>}
          {incidents.map((i) => (
            <div key={i.incidentId} className="card">
              <span className={`badge ${i.status === 'CLOSED' ? 'closed' : i.level.toLowerCase()}`}>{i.status === 'CLOSED' ? 'CLOSED' : i.level}</span>
              <span>
                {i.corridorDir.replace('#', ' ')} at {(i.chainageM / 1000).toFixed(1)} km, {i.stoppedCount} stopped{i.sos ? ', SOS' : ''}
              </span>
              <span className="muted">{time(i.ts)}</span>
            </div>
          ))}
          <h2>Decision log: who was warned, who was not, and why</h2>
          {state.rows.length === 0 && <p className="muted">No decisions yet.</p>}
          <table>
            <tbody>
              {state.rows.map((r, n) => (
                <tr key={`${n}-${r.incidentId}-${r.device}-${r.ts}`}>
                  <td>
                    <span className={`badge ${r.decision.toLowerCase()}`}>{r.decision}</span>
                  </td>
                  <td>{r.device}</td>
                  <td>
                    {explain(r)}
                    <div className="muted">{r.policies.join(', ')}</div>
                  </td>
                  <td>{r.distanceM !== null && r.decision === 'ALLOW' ? `${(r.distanceM / 1000).toFixed(1)} km` : ''}</td>
                  <td>{r.count > 1 ? `x${r.count}` : ''}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </aside>
      </main>
      <footer>Advisory only. Anonymous device ids. Road shapes are synthetic demo corridors.</footer>
    </div>
  );
}
