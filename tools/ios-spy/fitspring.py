import math, sys
# t, displacement-from-target pairs on stdin: "t x"; target given as argv[1]
target = float(sys.argv[1]); t0 = float(sys.argv[2])
pts = []
for line in sys.stdin:
    a = line.split()
    if len(a) < 2: continue
    t, x = float(a[0]), float(a[1])
    if t < t0 - 1e-6: continue
    pts.append((t - t0, x - target))
def sim(z, resp, d0, v0, t):
    w0 = 2 * math.pi / resp
    if abs(z - 1) < 1e-6:
        return math.exp(-w0 * t) * (d0 + (v0 + w0 * d0) * t)
    if z < 1:
        wd = w0 * math.sqrt(1 - z * z)
        b = (v0 + z * w0 * d0) / wd
        return math.exp(-z * w0 * t) * (d0 * math.cos(wd * t) + b * math.sin(wd * t))
    s = math.sqrt(z * z - 1); r1 = -w0 * (z - s); r2 = -w0 * (z + s)
    c2 = (v0 - r1 * d0) / (r2 - r1); c1 = d0 - c2
    return c1 * math.exp(r1 * t) + c2 * math.exp(r2 * t)
d0 = pts[0][1]
best = None
for zi in range(60, 161, 2):
    z = zi / 100
    for ri in range(15, 80):
        resp = ri / 100
        for vi in range(-120, 41):
            v0 = vi * 50.0
            err = sum((sim(z, resp, d0, v0, t) - x) ** 2 for t, x in pts)
            if best is None or err < best[0]:
                best = (err, z, resp, v0)
err, z, resp, v0 = best
print("n=%d d0=%.1f  best: dampingRatio=%.2f response=%.2f v0=%.0f rms=%.2f" % (len(pts), d0, z, resp, v0, math.sqrt(err / len(pts))))
for t, x in pts[::3]:
    print("  t=%.3f measured=%.1f model=%.1f" % (t, x, sim(z, resp, d0, v0, t)))
