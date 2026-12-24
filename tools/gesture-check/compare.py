#!/usr/bin/env python3
"""Compares the frames dLauncher drew on Android with the frames SpringBoard drew on the iPhone.

compare.py ios.frames.txt android.log from to [base]
from, to: the part of the recording, in its own time; base: what Replay printed (without it the
start is searched, for an opening). Only the clock is fitted (one shift for all), nothing else."""
import re, sys

NAMES = 'x y w h content corner icon home homeA blur dim bar'.split()
UNIT = {k: 'pt' for k in 'x y w h content corner blur'.split()}

def ios(path):
    out = []
    for l in open(path):
        p = l.strip().split(' | ')
        f = {'t': float(p[0].split()[1])}
        cards = []
        for q in p[1:]:
            w = q.split()
            if w[0][0] == 'C' and len(w[0]) > 1:
                m = dict(z.split('=') for z in w if '=' in z)
                cards.append([float(z) for z in w[1:5]] + [float(m['bh']), float(m['cr'])])
            elif w[0] == 'I': f['icon'] = float(w[-1].split('=')[1])
            elif w[0] == 'H': f['home'], f['homeA'] = float(w[1]), float(w[2])
            elif w[0] == 'B': f['blur'] = float(w[1])
            elif w[0] == 'D': f['dim'] = float(w[1])
            elif w[0] == 'S': f['bar'] = float(w[1])
        if cards:
            f.update(zip('x y w h content corner'.split(), cards[-1]))
            f['cards'] = [c[:3] for c in reversed(cards)]
        out.append(f)
    return out

def android(path):
    out = []
    for l in open(path):
        i = l.find('F ')
        if i < 0 or ' C ' not in l: continue
        w = l[i:].split()
        g = lambda k: float(w[w.index(k) + 1])
        f = {'t': float(w[1]), 'mode': w[2]}
        c = w.index('C')
        f.update(zip('x y w h'.split(), map(float, w[c + 1:c + 5])))
        f['content'] = float(w[c + 5][3:]); f['corner'] = float(w[c + 6][3:])
        f['icon'] = g('I'); f['home'] = g('H'); f['homeA'] = float(w[w.index('H') + 2])
        f['blur'] = g('B'); f['dim'] = g('D'); f['bar'] = g('S')
        if ' P ' in l:
            f['cards'] = [[float(z) for z in q.split()][:3] for q in l.split(' | ')[1:]]
        out.append(f)
    return out

def at(fs, t, k):
    """iOS value k at time t, linear between two frames."""
    lo, hi = 0, len(fs) - 1
    if t < fs[0]['t'] or t > fs[-1]['t']: return None
    while hi - lo > 1:
        m = (lo + hi) // 2
        if fs[m]['t'] <= t: lo = m
        else: hi = m
    a, b = fs[lo], fs[hi]
    if k not in a or k not in b or b['t'] - a['t'] > .05: return None
    q = (t - a['t']) / (b['t'] - a['t'])
    return a[k] + (b[k] - a[k]) * q

def cards(fs, t):
    """The iPhone's switcher cards at time t, linear between two frames; None where iOS stalled."""
    for a, b in zip(fs, fs[1:]):
        if a['t'] <= t <= b['t']:
            p, q = a.get('cards', []), b.get('cards', [])
            if b['t'] - a['t'] > .05 or len(p) != len(q): return None
            u = (t - a['t']) / max(1e-9, b['t'] - a['t'])
            return [[x + (y - x) * u for x, y in zip(m, n)] for m, n in zip(p, q)]
    return None

def errs(I, A, shift, keys):
    d = {k: [] for k in keys}
    for f in A:
        for k in keys:
            v = at(I, f['t'] - shift, k)
            if v is not None and k in f: d[k].append((f['t'] - shift, f[k], v))
    return d

def rms(v): return (sum((a - b) ** 2 for _, a, b in v) / len(v)) ** .5 if v else float('nan')

def main():
    I = ios(sys.argv[1]); A = android(sys.argv[2]); a, b = float(sys.argv[3]), float(sys.argv[4])
    I = [f for f in I if a - .05 <= f['t'] <= b + .05]
    late = [int(q[7:]) for q in sys.argv if q.startswith('--late=')]    # iOS sometimes stalls before it acts
    if len(sys.argv) > 5 and sys.argv[5][0] != '-':
        base = float(sys.argv[5]); tries = [base + i / 1000 for i in range(-50 - (late or [0])[0], 31)]
    else:
        base = A[0]['t'] - a; tries = [base + i / 1000 for i in range(-60, 61)]
    A = [f for f in A if a - .03 - (late or [0])[0] / 1000 <= f['t'] - base <= b + .03]
    if late:    # the switcher: the front card counts
        for f in A + I:
            if 'cards' in f: f['w'] = f['cards'][0][2]; f['x'] = f['cards'][0][0]
        best = min(tries, key=lambda s: rms(errs(I, A, s, ['x'])['x']))
    else: best = min(tries, key=lambda s: rms(errs(I, A, s, ['w'])['w']))
    d = errs(I, A, best, NAMES)
    print('%d Android frames, clock shifted by %.0f ms' % (len(A), (best - base) * 1000))
    print('%-9s %9s %9s   %s' % ('', 'rms', 'worst', 'range on the iPhone'))
    for k in NAMES:
        v = d[k]
        if not v: continue
        w = max(v, key=lambda q: abs(q[1] - q[2]))
        print('%-9s %9.3f %9.3f   %.3g .. %.3g %s' % (k, rms(v), abs(w[1] - w[2]), min(q[2] for q in v), max(q[2] for q in v), UNIT.get(k, '')))
    # the app switcher: every card, the newest first
    rows = {}
    for f in A:
        t = f['t'] - best
        g = cards(I, t)
        if len(f.get('cards', [])) < 2 or not g or len(g) < 2: continue
        for i, (p, q) in enumerate(zip(f['cards'], g)):
            for k, u, v in zip(('left', 'top', 'width'), p, q): rows.setdefault((i, k), []).append((t, u, v))
    for (i, k), v in sorted(rows.items()):
        w = max(v, key=lambda q: abs(q[1] - q[2]))
        print('card %d %-6s rms %7.2f  worst %7.2f at %.3f  | ends at %.1f, iPhone %.1f' % (i, k, rms(v), abs(w[1] - w[2]), w[0], v[-1][1], v[-1][2]))
    if '--show' in sys.argv:
        for f in A:
            t = f['t'] - best
            print('%.4f %-6s ' % (t, f['mode']) + '  '.join('%s %.4g/%.4g' % (k, f[k], at(I, t, k)) for k in NAMES if at(I, t, k) is not None and k in f))

main()
