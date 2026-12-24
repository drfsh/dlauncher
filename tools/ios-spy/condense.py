import sys, re, math, collections
# Collapse PrototypeTools animation settings (BSAnimationSettings / SBFFluidBehaviorSettings) to one line each.
vals = collections.OrderedDict()
for line in open(sys.argv[1], encoding='utf-8', errors='replace'):
    if ' = ' not in line or line.startswith('#'):
        continue
    k, v = line.rstrip('\n').split(' = ', 1)
    vals[k] = v
groups = collections.OrderedDict()
for k, v in vals.items():
    if '.preferredFrameRateRange.' in k or '.controlPoint' in k:
        base = re.split(r'\.(preferredFrameRateRange|controlPoint[12]Settings)\.', k)[0]
        groups.setdefault(base, {})
        if k.endswith('controlPoint1Settings.pointValue'): groups[base]['cp1'] = v
        if k.endswith('controlPoint2Settings.pointValue'): groups[base]['cp2'] = v
        continue
    base, _, leaf = k.rpartition('.')
    groups.setdefault(base, {})[leaf] = v
prefix = sys.argv[2] if len(sys.argv) > 2 else ''
def f(x):
    try: return float(x)
    except: return None
for base, d in groups.items():
    if prefix and not base.startswith(prefix):
        continue
    out = []
    if 'dampingRatio' in d and 'response' in d:
        out.append('FLUID dr=%s resp=%s' % (d['dampingRatio'], d['response']))
        for x in ('trackingDampingRatio', 'trackingResponse', 'retargetImpulse', 'trackingRetargetImpulse', 'behaviorType', 'deceleration', 'inertialTargetSmoothing', 'inertialProjectionDeceleration'):
            if x in d and d[x] not in ('0', 'nil'): out.append('%s=%s' % (x, d[x]))
    elif 'stiffness' in d and 'mass' in d:
        m, k, c = f(d['mass']), f(d['stiffness']), f(d['damping'])
        t = d.get('animationType', '?')
        if t == '1' and m and k:
            w0 = math.sqrt(k / m)
            out.append('SPRING m=%s k=%s c=%s -> resp=%.4f dr=%.4f' % (d['mass'], d['stiffness'], d['damping'], 2 * math.pi / w0, c / (2 * math.sqrt(k * m))))
            if d.get('initialVelocity', '0') != '0': out.append('v0=' + d['initialVelocity'])
        else:
            out.append('CURVE dur=%s curve=%s' % (d.get('duration'), d.get('curve')))
            if 'cp1' in d and d.get('curve') == '65536' or ('cp1' in d and d['cp1'] != '(0.00,0.00)'): out.append('cp=%s %s' % (d.get('cp1'), d.get('cp2')))
        if d.get('delay', '0') != '0': out.append('delay=' + d['delay'])
        if d.get('speed', '1') != '1': out.append('speed=' + d['speed'])
    else:
        for leaf, v in d.items():
            print('%s.%s = %s' % (base, leaf, v))
        continue
    print('%s: %s' % (base, ' '.join(out)))
