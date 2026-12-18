/* Kohra Alert dashboard. Live mode polls the API; with no apiUrl it plays the simulated replays. */
(function () {
  'use strict';
  const L2 = window.L, K = window.KohraLib, cfg = window.KOHRA_CONFIG || {};
  const live = !!cfg.apiUrl;
  const $ = (id) => document.getElementById(id);
  const esc = (s) => String(s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

  const map = L2.map('map', { zoomControl: true }).setView([27.65, 77.72], 12);
  L2.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', { maxZoom: 18, attribution: '&copy; OpenStreetMap contributors' }).addTo(map);
  const layer = L2.layerGroup().addTo(map);
  let corridor = null;

  function drawCorridor() {
    corridor.roads.forEach((r) => L2.polyline(r.points, { color: '#6cb4ee', weight: 4, opacity: 0.6 }).bindTooltip(r.road_id + ' → ' + r.towards).addTo(map));
    corridor.exclusion_zones.forEach((z) => L2.circle([z.lat, z.lon], { radius: z.radius_m, color: '#9fb3be', weight: 1, dashArray: '4', fillOpacity: 0.05 }).bindTooltip(z.name + ' (stops here are ignored)').addTo(map));
    const pts = corridor.roads.flatMap((r) => r.points);
    map.fitBounds(L2.latLngBounds(pts), { padding: [30, 30] });
  }

  function road(id) { return corridor.roads.find((r) => r.road_id === id); }
  function marker(latlng, cls, label) {
    const colours = { stopped: '#ff6b5e', warned: '#5ec2a0', moving: '#6cb4ee', other: 'transparent' };
    return L2.circleMarker(latlng, { radius: 8, color: cls === 'other' ? '#9fb3be' : '#fff', weight: 2, fillColor: colours[cls], fillOpacity: 1 }).bindTooltip(label);
  }

  function rows(el, items, empty, fn) {
    el.innerHTML = items.length ? items.map(fn).join('') : `<p class="empty">${empty}</p>`;
  }

  function renderLatency(summary) {
    const t = K.latencyTile(summary);
    $('p50').textContent = t.p50; $('p95').textContent = t.p95; $('latency-note').textContent = t.note;
  }

  function renderRefusals(items) {
    rows($('refusals'), K.groupRefusals(items), 'None.', (g) =>
      `<div class="row"><span><strong>${esc(g.reason)}</strong><span class="meaning">${esc(g.meaning)}</span></span><strong>${g.count}</strong></div>`);
  }

  // ---------- live mode
  async function get(path) { const r = await fetch(cfg.apiUrl.replace(/\/$/, '') + path); if (!r.ok) throw new Error(path + ' ' + r.status); return r.json(); }

  async function refreshLive() {
    try {
      const [inc, alerts, ref, lat, fog] = await Promise.all(['/incidents', '/alerts', '/refusals', '/latency', '/fog'].map(get));
      layer.clearLayers();
      rows($('incidents'), inc.incidents, 'None yet.', (i) =>
        `<div class="row"><span>${esc(i.incident_id)} <span class="meaning">${esc(i.road_id)}, tail at ${Math.round(i.tail_chainage_m || 0)} m</span></span><span class="badge ${K.levelClass(i.level)}">${esc(i.level)}</span></div>`);
      inc.incidents.filter((i) => i.level !== 'CLOSED').forEach((i) => {
        const r = road(i.road_id); if (!r) return;
        if (i.zone) L2.polygon(i.zone.map(([lon, lat]) => [lat, lon]), { color: '#f2b84b', weight: 1, fillOpacity: 0.25 }).addTo(layer);
        marker(K.pointAtChainage(r.points, i.tail_chainage_m), 'stopped', i.incident_id + ' ' + i.level).addTo(layer);
      });
      rows($('alerts'), alerts.alerts.slice(0, 30), 'None yet.', (a) =>
        `<div class="row"><span>${esc(String(a.device_id).slice(-8))} <span class="meaning">${a.distance_m} m behind, ${esc(a.clip)}${a.end_to_end_ms ? ', ' + K.fmtMs(a.end_to_end_ms) + ' stop to audio' : ''}</span></span><span class="badge ${K.levelClass(a.level)}">${esc(a.level)}</span></div>`);
      renderRefusals(ref.refusals);
      renderLatency(lat.end_to_end);
      rows($('fog'), fog.fog, 'No forecast yet.', (f) =>
        `<div class="row"><span>${esc(f.segment_id)} <span class="meaning">forecast visibility ${f.visibility_m === undefined ? 'unknown' : Math.round(f.visibility_m) + ' m'}</span></span><strong>${f.armed ? 'ARMED' : 'closed'}</strong></div>`);
      $('mode').textContent = 'Live · updated ' + new Date().toLocaleTimeString();
    } catch (e) {
      $('mode').textContent = 'Live · API error: ' + e.message;
    }
  }

  // ---------- replay mode (simulated; labelled)
  let demos = {}, current = null, timer = null;

  function drawReplay(t) {
    const d = current, st = K.stateAt(d.events, t);
    $('clock').textContent = t + ' s'; $('scrub').value = t;
    layer.clearLayers();
    const alerted = new Set(st.alerts.map((a) => a.device));
    const skipped = new Set(st.skips.map((s) => s.device));
    if (st.level && st.level !== 'CLOSED') {
      const ring = d.zone;
      if (ring) L2.polygon(ring.map(([lon, lat]) => [lat, lon]), { color: '#f2b84b', weight: 1, fillOpacity: st.level === 'CONFIRMED' ? 0.3 : 0.2 }).addTo(layer);
    }
    K.vehiclesAt(d, t).forEach((v) => {
      const r = road(v.road_id); if (!r) return;
      const cls = v.stopper && v.speed_kmh < 5 ? 'stopped' : v.road_id !== d.road_id ? 'other' : alerted.has(v.id) ? 'warned' : 'moving';
      const extra = alerted.has(v.id) ? ' · ALERTED' : skipped.has(v.id) ? ' · not alerted (other carriageway)' : '';
      marker(K.pointAtChainage(r.points, v.chainage), cls, `${v.id} · ${Math.round(v.speed_kmh)} km/h${extra}`).addTo(layer);
    });
    rows($('incidents'), st.level ? [st] : [], 'None yet.', (s) =>
      `<div class="row"><span>${esc(d.incident_label)} <span class="meaning">stop detected at ${s.stopDetectedAt} s${s.patrol ? '; patrol message sent (SIMULATED recipient)' : ''}</span></span><span class="badge ${K.levelClass(s.level)}">${esc(s.level)}</span></div>`);
    rows($('alerts'), st.alerts.slice(-30).reverse(), 'None yet.', (a) =>
      `<div class="row"><span>${esc(a.device)} <span class="meaning">${a.distance_m} m behind at ${a.t} s · ${esc(a.clip)}</span></span><span class="badge ${K.levelClass(a.level)}">${esc(a.level)}</span></div>`);
    renderRefusals(st.refusals.map((r) => ({ reason: r.reason || (r.reasons || ['POLICY_DENIED'])[0] })));
    $('fog').innerHTML = `<div class="row"><span>fog gate <span class="meaning">scenario visibility ${d.visibility_m} m</span></span><strong>${st.fogArmed ? 'ARMED' : 'closed'}</strong></div>`;
  }

  function stop() { if (timer) { clearInterval(timer); timer = null; $('play').textContent = 'Play'; } }

  function setScenario(name) {
    stop(); current = demos[name];
    $('scrub').max = current.duration_s; drawReplay(0);
    $('latency-note').textContent = 'Replay: decision logic only. Network latency is not simulated; it is measured on real phones in live mode.';
    $('p50').textContent = $('p95').textContent = 'live only';
  }

  async function startReplay() {
    $('banner').hidden = false;
    $('banner').textContent = 'SIMULATED REPLAY. The vehicles, their movement and arrival times are simulated; the decisions are made by the real backend code. Assumptions are in each scenario file.';
    $('mode').textContent = 'Replay mode (no API configured)';
    $('replay-controls').hidden = false;
    const index = await (await fetch('demo/index.json')).json();
    for (const name of index.scenarios) demos[name] = await (await fetch(`demo/${name}.json`)).json();
    $('scenario').innerHTML = index.scenarios.map((n) => `<option value="${n}">${esc(demos[n].title)}</option>`).join('');
    $('scenario').addEventListener('change', (e) => setScenario(e.target.value));
    $('scrub').addEventListener('input', (e) => { stop(); drawReplay(+e.target.value); });
    $('play').addEventListener('click', () => {
      if (timer) return stop();
      $('play').textContent = 'Pause';
      timer = setInterval(() => { const t = +$('scrub').value + (current.duration_s > 300 ? 5 : 1); if (t > current.duration_s) return stop(); drawReplay(t); }, 250);
    });
    // deep link for screenshots and the video: ?scenario=nuh_pileup_sos&t=120
    const q = new URLSearchParams(location.search);
    const first = demos[q.get('scenario')] ? q.get('scenario') : index.scenarios[0];
    $('scenario').value = first;
    setScenario(first);
    if (q.get('t')) drawReplay(Math.max(0, Math.min(current.duration_s, +q.get('t'))));
  }

  fetch('corridor.json').then((r) => r.json()).then((c) => {
    corridor = c; drawCorridor();
    if (live) { refreshLive(); setInterval(refreshLive, 3000); } else { startReplay(); }
  });
})();
