{ // as long as a page holds this line, the server stays
  const hold = () => { new WebSocket(`ws://${location.host}/here`).onclose = () => setTimeout(hold, 1000) }
  hold()
}
const $ = id => document.getElementById(id)
const canvas = $('pitch'), pen = canvas.getContext('2d')
const DEFENDERS = 11, RATE = 25, RUNS = 6
const PLACES = { TW: 'goalkeeper', LV: 'left back', RV: 'right back', IVL: 'left centre-back', IVR: 'right centre-back', DML: 'defensive midfielder', DMR: 'defensive midfielder', DLM: 'defensive midfielder', IVZ: 'centre-back', DMZ: 'defensive midfielder', DRM: 'defensive midfielder', HL: 'left midfielder', HR: 'right midfielder', LM: 'left midfielder', RM: 'right midfielder', LA: 'left winger', RA: 'right winger', ZO: 'midfielder', OLM: 'left winger', ORM: 'right winger', STZ: 'striker', STL: 'striker', STR: 'striker' }
let match = null, frame = 0, playing = false, film = null, filmAt = 0, moves = new Map(), who = -1, chances = null, places = null, fixed = null, drag = null, over = -1, sample = 0, message = '', goal = 0, gone = false

// ---- questions to the server: one at a time, and only the newest of each kind
let socket, id = 0, busy = null, waits = 0
const wanted = new Map()
function connect() {
  socket = new WebSocket(`ws://${location.host}/lab`)
  socket.onopen = () => { waits = 0; busy = null; gone = false; if (match) { next(); panel() } else want('MATCH') }
  socket.onmessage = e => {
    const a = JSON.parse(e.data), q = busy
    busy = null
    if (a.doing) { message = a.doing; setTimeout(() => want(q.what), 400); return }
    if (q && a.id === q.id && q.goal === goal && (q.what === 'MATCH' || q.stamp === stamp)) answers[a.what](a.is)
    next()
  }
  socket.onclose = () => {
    if (busy && !wanted.has(busy.what)) wanted.set(busy.what, busy) // asked again as soon as it is back
    busy = null; gone = true; searching = false; wanted.delete('FIX'); wanted.delete('FILM'); panel()
    message = 'The demo is not running. Start it again in the terminal.'; setTimeout(connect, Math.min(5000, 500 * 2 ** waits++))
  }
}
let stamp = 0 // changes when an answer would be out of date
const list = () => [...moves].map(([player, p]) => ({ player, x: p.x, y: p.y }))
function want(what, more = {}) { wanted.set(what, { what, goal, frame: Math.round(frame), moves: list(), who: Math.max(0, who), sample, stamp, ...more }); next() }
function next() {
  if (busy || socket?.readyState !== WebSocket.OPEN || !wanted.size) return
  const [what, q] = wanted.entries().next().value
  wanted.delete(what); busy = { ...q, id: ++id }
  const { stamp: _, ...send } = busy
  socket.send(JSON.stringify(send))
}
const answers = {
  MATCH(m) {
    match = m; message = ''
    if (!$('goals').options.length) $('goals').replaceChildren(...m.all.map((g, i) => new Option(g[0], i)))
    $('goals').value = goal; $('match').textContent = m.data.when
    frame = m.won; playing = true; pauseAt = Math.max(m.won + 5, m.passes.length > 1 ? m.passes.at(-2).at - 10 : m.passes.at(-1).at - 30)
    curve(); panel()
  },
  CHANCES(c) { chances = c; panel() },
  PLACES(p) { places = p },
  FIX(f) {
    fixed = f; who = f.player; glide(f.player, f)
  },
  FILM(f) { film = f; filmAt = 0; panel() }
}

// ---- what is where
const X = (p, f) => between(match.data.x[p], f), Y = (p, f) => between(match.data.y[p], f), B = (k, f) => between(match.data.ball[k], f)
function between(a, f) { const i = Math.min(a.length - 2, Math.floor(f)), t = Math.min(1, f - i); return (a[i] + (a[i + 1] - a[i]) * t) / 100 }
const place = p => moves.get(p) ?? { x: X(p, frame), y: Y(p, frame) }
const name = p => `number ${match.data.players[p].number}, the ${PLACES[match.data.players[p].place] ?? 'player'},`
const last = () => match.passes.at(-1).at - 1

let scale = 10, left = 0, top_ = 0, wide = 0, high = 0
const FROM = -14, TO = 56.5, SIDE = 36.5
const sx = x => left + (x - FROM) * scale, sy = y => top_ + (y + SIDE) * scale // the attackers' left is above
function fit() {
  const r = devicePixelRatio || 1, w = canvas.clientWidth, h = canvas.clientHeight
  if (canvas.width !== Math.round(w * r) || canvas.height !== Math.round(h * r)) { canvas.width = Math.round(w * r); canvas.height = Math.round(h * r); if (match) curve() }
  pen.setTransform(r, 0, 0, r, 0, 0)
  wide = w; high = h
  scale = Math.min(w / (TO - FROM), h / (2 * SIDE)); left = (w - (TO - FROM) * scale) / 2; top_ = (h - 2 * SIDE * scale) / 2
}
const css = n => getComputedStyle(document.documentElement).getPropertyValue(n).trim()
const INK = css('--ink'), SOFT = css('--soft'), ATTACK = css('--attack'), SAFE = css('--safe')

function field() {
  pen.fillStyle = '#101417'; pen.fillRect(0, 0, wide, high)
  pen.fillStyle = '#171d20'; pen.fillRect(0, sy(-34), sx(52.5), 68 * scale)
  pen.strokeStyle = 'rgba(236, 238, 240, .26)'; pen.lineWidth = 1.25
  const box = (d, w) => pen.strokeRect(sx(52.5 - d), sy(-w), d * scale, 2 * w * scale)
  pen.beginPath(); pen.moveTo(0, sy(-34)); pen.lineTo(sx(52.5), sy(-34)); pen.lineTo(sx(52.5), sy(34)); pen.lineTo(0, sy(34)); pen.moveTo(sx(0), sy(-34)); pen.lineTo(sx(0), sy(34)); pen.stroke()
  box(16.5, 20.16); box(5.5, 9.16)
  pen.beginPath(); pen.arc(sx(0), sy(0), 9.15 * scale, 0, 7); pen.stroke()
  const a = Math.acos(5.5 / 9.15); pen.beginPath(); pen.arc(sx(41.5), sy(0), 9.15 * scale, Math.PI - a, Math.PI + a); pen.stroke()
  pen.fillStyle = 'rgba(236, 238, 240, .5)'; pen.beginPath(); pen.arc(sx(41.5), sy(0), 2, 0, 7); pen.fill()
  pen.strokeStyle = INK; pen.lineWidth = 2; pen.strokeRect(sx(52.5), sy(-3.66), 2 * scale, 7.32 * scale)
}

function map() { // where he should stand: the brighter, the more often the defenders win the ball
  if (!places || places.who !== who || playing || film) return
  const g = places.places.map(p => p.won), low = Math.min(...g), most = Math.max(...g)
  const s = scale * 1.02
  for (const p of places.places) {
    pen.fillStyle = SAFE; pen.globalAlpha = 0.03 + 0.62 * ((p.won - low) / Math.max(1e-6, most - low)) ** 1.6
    pen.fillRect(sx(p.x) - s / 2, sy(p.y) - s / 2, s, s)
  }
  pen.globalAlpha = 1
  const best = places.places[g.indexOf(most)]
  pen.strokeStyle = SAFE; pen.lineWidth = 1.5; pen.beginPath(); pen.arc(sx(best.x), sy(best.y), 1.5 * scale, 0, 7); pen.stroke()
  return () => text("Brighter: they win the ball more often", sx(X(who, frame)), sy(Y(who, frame)) + 9.4 * scale, SAFE, 13)
}
function text(t, x, y, colour = INK, size = 13, align = 'center', weight = 500) {
  pen.font = `${weight} ${size}px "Helvetica Neue", Helvetica, Arial, sans-serif`; pen.textAlign = align; pen.textBaseline = 'middle'
  pen.lineWidth = 4; pen.strokeStyle = 'rgba(16, 20, 23, .85)'; pen.lineJoin = 'round'; pen.strokeText(t, x, y); pen.fillStyle = colour; pen.fillText(t, x, y)
}
function disc(p, x, y, o = {}) {
  if (!there(p)) return
  const r = Math.max(9, 1.05 * scale), mine = p < DEFENDERS
  pen.globalAlpha = o.ghost ? 0.35 : 1
  pen.beginPath(); pen.arc(x, y, r, 0, 7)
  if (o.ghost) { pen.setLineDash([3, 3]); pen.strokeStyle = INK; pen.lineWidth = 1.25; pen.stroke(); pen.setLineDash([]) }
  else {
    pen.fillStyle = mine ? INK : '#101417'; pen.fill(); pen.lineWidth = 2; pen.strokeStyle = mine ? '#101417' : ATTACK; pen.stroke()
    if (p === who || p === over) { pen.beginPath(); pen.arc(x, y, r + 4, 0, 7); pen.strokeStyle = moves.has(p) || p === who ? SAFE : INK; pen.lineWidth = 2; pen.stroke() }
    pen.fillStyle = mine ? '#101417' : ATTACK; pen.font = `600 ${Math.round(r * 1.02)}px "Helvetica Neue", Helvetica, Arial, sans-serif`; pen.textAlign = 'center'; pen.textBaseline = 'middle'
    pen.fillText(match.data.players[p].number, x, y + 0.5)
  }
  pen.globalAlpha = 1
}
function tail(a, colour, width) { // a path that fades
  for (let i = 1; i < a.length; i++) { pen.globalAlpha = 0.75 * i / a.length; pen.strokeStyle = colour; pen.lineWidth = width; pen.beginPath(); pen.moveTo(sx(a[i - 1][0]), sy(a[i - 1][1])); pen.lineTo(sx(a[i][0]), sy(a[i][1])); pen.stroke() }
  pen.globalAlpha = 1
}
function ball(x, y, z = 0) {
  pen.fillStyle = 'rgba(0, 0, 0, .5)'; pen.beginPath(); pen.arc(sx(x) + z * 2, sy(y) + z * 3, 4.5, 0, 7); pen.fill()
  pen.fillStyle = '#fff'; pen.strokeStyle = '#101417'; pen.lineWidth = 1.5; pen.beginPath(); pen.arc(sx(x), sy(y) - z * 2, 5 + z, 0, 7); pen.fill(); pen.stroke()
}

const there = p => match.data.players[p].number > 0 // not sent off
let before = 0, pauseAt = -1, glides = null, searching = false
function draw(now) {
  requestAnimationFrame(draw)
  fit()
  const passed = Math.min(0.1, (now - before) / 1000); before = now
  field()
  if (!match) { text(message || 'Starting', wide / 2, high / 2, SOFT, 16); return }
  if (glides) { // the best change moves to its place
    const t = Math.min(1, (now - glides.since) / 700), e = 1 - (1 - t) ** 3
    moves.set(glides.p, { x: glides.x + (glides.to.x - glides.x) * e, y: glides.y + (glides.to.y - glides.y) * e })
    if (t === 1) { glides = null; changed() }
  }
  if (film) { filmed(passed); return }
  if (playing) {
    frame += passed * RATE
    if (pauseAt >= 0 && frame >= pauseAt) { frame = pauseAt; pauseAt = -1; stop() }
    else if (frame >= match.goal + 20) { frame = match.goal + 20; playing = false; panel() }
    here()
  }
  const label = map()
  for (let p = 0; p < 22; p++) if (there(p) && (!moves.has(p) || playing)) { const a = []; for (let k = 12; k >= 0; k--) { const f = Math.max(0, frame - k); a.push([X(p, f), Y(p, f)]) } tail(a, p < DEFENDERS ? INK : ATTACK, 1.5) }
  { const a = []; for (let k = 22; k >= 0; k--) { const f = Math.max(0, frame - k); a.push([B(0, f), B(1, f)]) } tail(a, '#fff', 2) }
  if (!playing) { // what really came next, thin
    pen.setLineDash([2, 5]); pen.strokeStyle = 'rgba(255, 255, 255, .45)'; pen.lineWidth = 1.5; pen.beginPath()
    for (let f = Math.round(frame); f <= match.goal; f += 2) pen.lineTo(sx(B(0, f)), sy(B(1, f)))
    pen.stroke(); pen.setLineDash([])
  }
  for (let p = 21; p >= 0; p--) {
    const real = { x: X(p, frame), y: Y(p, frame) }, m = playing ? null : moves.get(p)
    if (m) {
      disc(p, sx(real.x), sy(real.y), { ghost: true })
      pen.strokeStyle = SAFE; pen.lineWidth = 1.5; pen.beginPath(); pen.moveTo(sx(real.x), sy(real.y)); pen.lineTo(sx(m.x), sy(m.y)); pen.stroke()
    }
    disc(p, sx((m ?? real).x), sy((m ?? real).y))
    if (m) text(`${Math.hypot(m.x - real.x, m.y - real.y).toFixed(1)} m`, sx(m.x), sy(m.y) + Math.max(9, 1.05 * scale) + 14, SAFE, 12)
  }
  if (!playing && moves.size && chances) for (const r of chances.changed) if (r.after >= 0) {
    pen.strokeStyle = SAFE; pen.lineWidth = 2; const x = sx(r.x), y = sy(r.y), d = 6
    pen.beginPath(); pen.moveTo(x - d, y - d); pen.lineTo(x + d, y + d); pen.moveTo(x + d, y - d); pen.lineTo(x - d, y + d); pen.stroke()
  }
  { // beside the player who has it, not on him
    let bx = B(0, frame), by = B(1, frame)
    const r = Math.max(9, 1.05 * scale) / scale + 0.25
    for (let p = 0; p < 22; p++) { const a = playing ? { x: X(p, frame), y: Y(p, frame) } : place(p), d = Math.hypot(bx - a.x, by - a.y); if (d < r) { const k = d < 0.05 ? [1, 0] : [(bx - a.x) / d, (by - a.y) / d]; bx = a.x + k[0] * r; by = a.y + k[1] * r } }
    ball(bx, by, B(2, frame))
  }
  label?.()
  if (frame >= match.goal) text('Goal', sx(49), sy(B(1, match.goal)) - 26, INK, 22)
}
const ENDS = { GOAL: 'In this future it is a goal', SHOT: 'In this future the shot does not go in', LOST: 'In this future the defenders win the ball', NOTHING: 'In this future nothing happens for 9 seconds' }
function filmed(passed) { // one of the futures
  const each = 46, steps = film.places.length / each
  let n = 0 // the steps until it is over: then nobody moves any more
  for (let i = 1; i < steps; i++) if (film.places[i * each] !== film.places[(i - 1) * each] || film.places[i * each + 44] !== film.places[(i - 1) * each + 44]) n = i
  filmAt = Math.min(n, filmAt + passed * 5)
  const i = Math.min(n - 1, Math.floor(filmAt)), t = filmAt - i
  const at = (k, j = i) => film.places[j * each + k]
  const now = k => at(k) + (at(k, Math.min(n, i + 1)) - at(k)) * t
  for (let p = 0; p < 22; p++) if (there(p)) { const a = []; for (let j = Math.max(0, i - 6); j <= i; j++) a.push([at(2 * p, j), at(2 * p + 1, j)]); a.push([now(2 * p), now(2 * p + 1)]); tail(a, p < DEFENDERS ? INK : ATTACK, 1.5) }
  { const a = []; for (let j = 0; j <= i; j++) a.push([at(44, j), at(45, j)]); a.push([now(44), now(45)]); tail(a, '#fff', 2) }
  for (let p = 21; p >= 0; p--) disc(p, sx(now(2 * p)), sy(now(2 * p + 1)))
  if (filmAt >= n && film.end === 'GOAL') { const y = 1.5 * Math.sign(now(45) || 1); pen.strokeStyle = '#fff'; pen.lineWidth = 2; pen.beginPath(); pen.moveTo(sx(now(44)), sy(now(45))); pen.lineTo(sx(53), sy(y)); pen.stroke(); ball(53, y) } else { let h = -1; for (let p = 11; p < 22; p++) if (Math.hypot(now(2 * p) - now(44), now(2 * p + 1) - now(45)) < 1.1) h = p; ball(now(44) + (h < 0 ? 0 : 1.3), now(45)) }
  if (filmAt >= n && !film.over) { film.over = true; panel() }
}

// ---- the panel
const percent = v => v * 100 >= 9.95 ? `${Math.round(v * 100)}%` : `${(v * 100).toFixed(1)}%`
const node = (tag, t, c) => { const e = document.createElement(tag); e.textContent = t; if (c) e.className = c; return e }
const cap = t => t[0].toUpperCase() + t.slice(1)
function panel() {
  if (!match) return
  const own = moves.size > 0 && !playing, i = Math.min(match.grew.length - 1, Math.max(0, Math.round((frame - match.won) / match.every)))
  const was = !playing && chances ? chances.was : match.grew[i], now = own && chances ? chances.now : was
  $('numbers').classList.toggle('changed', own)
  $('was').textContent = own ? percent(was.won) : ''; $('arrow').hidden = !own; $('now').textContent = percent(now.won)
  $('shots').textContent = `Chance of a goal, as it was: ${percent(was.goal)}`
  $('play').textContent = playing ? 'Freeze' : 'Play'
  $('undo').disabled = !moves.size; $('fix').disabled = $('film').disabled = gone || playing || searching || frame > last(); $('fix').textContent = searching ? 'Searching…' : 'Find the best change'
  $('film').textContent = film ? 'Play another future' : 'Play one possible future'
  const lines = []
  if (gone) lines.push(node('p', 'The demo is not running any more. Start it again in the terminal, and this page goes on by itself.'))
  else if (film) lines.push(node('p', film.over ? ENDS[film.end] + '.' : 'One of many possible futures.'))
  else if (playing) lines.push(node('p', 'This is what happened.', 'hint'))
  else if (frame > last()) lines.push(node('p', 'The shot is on its way. Go back in time to change something.', 'hint'))
  else if (!own) lines.push(node('p', 'Time is frozen. Drag a white player to another place.'), node('p', 'The dotted line is where the ball went. White defends, orange attacks.', 'hint'))
  else if (chances) for (const [k, r] of chances.changed.entries()) {
    const real = chances.real[k], m = moves.get(r.player); if (!m) continue
    const far = Math.hypot(m.x - X(r.player, frame), m.y - Y(r.player, frame))
    const what = { PASS: `when the pass to number ${r.who} is on its way`, SHOT: `in the way of number ${r.who}'s shot`, DUEL: `while number ${r.who} has it` }[r.doing]
    const same = r.after >= 0 && real.after >= 0 && real.after - r.after < 0.1
    if (r.player < DEFENDERS) lines.push(node('p', r.after < 0 ? `${cap(name(r.player))} still does not get to the ball of the real attack.` : `${cap(name(r.player))} ${r.after < 0.15 ? 'is at the ball at once' : `is at the ball after ${r.after.toFixed(1)} s`}, ${what}.${same ? ' From his real place he could have been there as soon.' : real.after >= 0 ? ` From his real place he needs ${real.after.toFixed(1)} s.` : ' From his real place he does not get there.'}`))
    lines.push(node('p', `${far.toFixed(1)} m away: he would have had to leave about ${(far / RUNS).toFixed(1)} s earlier.`, 'hint'))
  }
  $('told').replaceChildren(...lines)
  $('tech').textContent = chances && !playing ? `${(match.futures / 2).toLocaleString('en')} futures in ${Math.round(chances.ms)} ms, Java on the GPU` : `${match.gpu}`
}

// ---- time
function curve() {
  const svg = $('curve'), w = svg.clientWidth, h = 96, base = 72, g = match.grew, most = Math.max(...g.map(c => c.goal)) * 1.1
  svg.setAttribute('viewBox', `0 0 ${w} ${h}`)
  const x = f => (f - match.won) / (match.goal - match.won) * w, y = v => base - v / most * 56
  const e = (n, a, t) => { const o = document.createElementNS('http://www.w3.org/2000/svg', n); for (const k in a) o.setAttribute(k, a[k]); if (t) o.textContent = t; return o }
  const points = g.map((c, i) => `${x(match.won + i * match.every).toFixed(1)},${y(c.goal).toFixed(1)}`)
  const end = x(match.won + (g.length - 1) * match.every)
  svg.replaceChildren(e('path', { class: 'area', d: `M0,${base}L${points.join('L')}L${end},${base}Z` }), e('path', { class: 'line', d: `M${points.join('L')}` }), e('line', { class: 'base', x1: 0, x2: w, y1: base, y2: base }),
    ...match.passes.flatMap(p => [e('line', { class: 'pass', x1: x(p.at), x2: x(p.at), y1: 16, y2: base }), e('text', { x: x(p.at), y: 90, 'text-anchor': p.to < 0 ? 'end' : 'middle' }, p.to < 0 ? 'shot' : `pass to ${match.data.players[p.to].number}`)]),
    e('text', { x: w, y: 90, 'text-anchor': 'end' }, 'goal'), e('text', { x: 0, y: 9 }, 'How likely a goal was at each moment'),
    e('line', { class: 'here', id: 'here', y1: 14, y2: base }))
  let free = Infinity // from the right: a label that would lie on the next one is left out
  for (const t of [...svg.querySelectorAll('text')].filter(t => t.getAttribute('y') === '90').sort((a, b) => b.getAttribute('x') - a.getAttribute('x'))) { const b = t.getBBox(); if (b.x + b.width > free - 8 || b.x < 0) t.remove(); else free = b.x }
  svg.setAttribute('aria-valuemin', 0); svg.setAttribute('aria-valuemax', ((match.goal - match.won) / RATE).toFixed(1))
  here()
}
function here() {
  const svg = $('curve'), x = Math.min(1, Math.max(0, (frame - match.won) / (match.goal - match.won))) * svg.clientWidth
  $('here').setAttribute('x1', x); $('here').setAttribute('x2', x); svg.setAttribute('aria-valuenow', ((frame - match.won) / RATE).toFixed(1))
  if (playing) panel()
}
function stop() { playing = false; searching = false; film = null; frame = Math.round(frame); stamp++; chances = places = null; if (frame <= last()) { want('CHANCES'); if (who >= 0) want('PLACES') } panel() }
function go(f) { if (!match) return; pauseAt = -1; moves.clear(); who = -1; fixed = null; frame = Math.min(match.goal, Math.max(match.won, f)); stop(); here() }
function play() {
  if (!match) return
  if (film) { film = null; panel(); return }
  if (playing) { stop(); return }
  if (frame >= match.goal) { frame = match.won; moves.clear(); who = -1 }
  pauseAt = -1; playing = true; panel()
}
$('play').onclick = play
const seek = e => { const b = $('curve').getBoundingClientRect(); go(match.won + (e.clientX - b.left) / b.width * (match.goal - match.won)) }
$('curve').onpointerdown = e => { $('curve').setPointerCapture(e.pointerId); seek(e) }
$('curve').onpointermove = e => { if (e.buttons) seek(e) }

// ---- moving the players
function changed(also = true) { film = null; searching = false; stamp++; want('CHANCES'); if (also) { places = null; want('PLACES') } panel() }
function glide(p, to) { const a = place(p); glides = { p, x: a.x, y: a.y, to, since: performance.now() } }
const under = e => { const b = canvas.getBoundingClientRect(), x = e.clientX - b.left, y = e.clientY - b.top; let best = -1, near = Math.max(20, 1.8 * scale); for (let p = 0; p < 22; p++) { const a = place(p), d = Math.hypot(sx(a.x) - x, sy(a.y) - y); if (d < near && there(p)) { near = d; best = p } } return { p: best, x: (x - left) / scale + FROM, y: (y - top_) / scale - SIDE } }
canvas.onpointerdown = e => {
  if (!match || glides) return
  if (film) { film = null; panel() }
  if (playing) { stop(); return }
  if (frame > last()) return
  const u = under(e)
  if (u.p < 0) { who = -1; places = null; return }
  const a = place(u.p)
  drag = { p: u.p, dx: a.x - u.x, dy: a.y - u.y, moved: false }; canvas.setPointerCapture(e.pointerId)
  if (who !== u.p) { who = u.p; places = null; if (who < DEFENDERS) want('PLACES') }
}
canvas.onpointermove = e => {
  if (!match) return
  const u = under(e)
  over = playing || film ? -1 : u.p; canvas.style.cursor = drag ? 'grabbing' : over >= 0 ? 'grab' : 'default'
  if (!drag) return
  const to = { x: Math.min(52.4, Math.max(-52, u.x + drag.dx)), y: Math.min(34, Math.max(-34, u.y + drag.dy)) }
  if (!drag.moved && Math.hypot(to.x - place(drag.p).x, to.y - place(drag.p).y) < 0.3) return
  drag.moved = true; moves.set(drag.p, to); want('CHANCES'); panel()
}
canvas.onpointerup = canvas.onpointercancel = () => {
  if (drag?.moved) { const p = drag.p, m = moves.get(p); if (Math.hypot(m.x - X(p, frame), m.y - Y(p, frame)) < 0.4) moves.delete(p); want('CHANCES'); if (p < DEFENDERS) want('PLACES') }
  drag = null
}
$('fix').onclick = () => { moves.clear(); changed(false); searching = true; want('FIX'); panel() }
$('film').onclick = () => { film = null; sample = Math.floor(Math.random() * 1e6); want('FILM') }
$('goals').onchange = e => { goal = +e.target.value; wanted.clear(); stamp++; moves.clear(); who = -1; film = places = chances = fixed = glides = null; searching = playing = false; want('MATCH'); e.target.blur() }
$('undo').onclick = () => { moves.clear(); who = -1; changed(false); places = null }
$('real').onclick = () => $('about').showModal()
onkeydown = e => {
  if ($('about').open || e.metaKey || e.ctrlKey || e.altKey) return
  if (e.key === ' ' && document.activeElement?.tagName !== 'BUTTON') { e.preventDefault(); play() }
  if (e.key === 'ArrowLeft' || e.key === 'ArrowRight') { e.preventDefault(); go(Math.round(frame) + (e.key === 'ArrowLeft' ? -2 : 2)) }
}
requestAnimationFrame(draw); connect()
