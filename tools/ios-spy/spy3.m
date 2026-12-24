// Loaded into the simulator's SpringBoard (DYLD_INSERT_LIBRARIES) to read the real animation
// parameters: every CAAnimation added to any layer, the PrototypeTools settings tree, and the
// view/layer hierarchy (geometry, materials, filters). Commands arrive through a file.
#import <Foundation/Foundation.h>
#import <UIKit/UIKit.h>
#import <QuartzCore/QuartzCore.h>
#import <objc/runtime.h>
#import <objc/message.h>

// where the log goes and commands come from; inject.sh sets it
#ifndef DIR
#define DIR @"/tmp/ios-spy"
#endif

static NSFileHandle *gLog;
static CFTimeInterval gT0;
static dispatch_queue_t gQ;
static dispatch_source_t gTimer;
static IMP gOrigAdd;
static BOOL gLogging = YES;

static void L(NSString *s) {
    NSData *d = [[s stringByAppendingString:@"\n"] dataUsingEncoding:NSUTF8StringEncoding];
    dispatch_async(gQ, ^{ [gLog writeData:d]; });
}

static NSString *ColorStr(CGColorRef c) {
    if (!c) return @"nil";
    size_t n = CGColorGetNumberOfComponents(c);
    const CGFloat *k = CGColorGetComponents(c);
    NSMutableString *s = [NSMutableString stringWithString:@"rgba("];
    for (size_t i = 0; i < n; i++) [s appendFormat:@"%s%.3f", i ? "," : "", k[i]];
    [s appendString:@")"];
    return s;
}

static NSString *D(id v) {
    if (!v) return @"nil";
    @try {
        if (CFGetTypeID((__bridge CFTypeRef)v) == CGColorGetTypeID()) return ColorStr((__bridge CGColorRef)v);
        if ([v isKindOfClass:[UIColor class]]) return ColorStr([v CGColor]);
        if ([v isKindOfClass:[NSNumber class]]) return [NSString stringWithFormat:@"%.6g", [v doubleValue]];
        if ([v isKindOfClass:[NSValue class]]) {
            const char *t = [v objCType];
            if (!strcmp(t, @encode(CATransform3D))) {
                CATransform3D m = [v CATransform3DValue];
                return [NSString stringWithFormat:@"T3D(sx=%.4f sy=%.4f tx=%.2f ty=%.2f tz=%.2f m12=%.4f m34=%.5f)", m.m11, m.m22, m.m41, m.m42, m.m43, m.m12, m.m34];
            }
            if (!strcmp(t, @encode(CGAffineTransform))) {
                CGAffineTransform a = [v CGAffineTransformValue];
                return [NSString stringWithFormat:@"AT(a=%.4f b=%.4f c=%.4f d=%.4f tx=%.2f ty=%.2f)", a.a, a.b, a.c, a.d, a.tx, a.ty];
            }
            if (!strcmp(t, @encode(CGPoint))) { CGPoint p = [v CGPointValue]; return [NSString stringWithFormat:@"(%.2f,%.2f)", p.x, p.y]; }
            if (!strcmp(t, @encode(CGSize))) { CGSize s = [v CGSizeValue]; return [NSString stringWithFormat:@"%.2fx%.2f", s.width, s.height]; }
            if (!strcmp(t, @encode(CGRect))) {
                CGRect r = [v CGRectValue];
                return [NSString stringWithFormat:@"[%.2f,%.2f %.2fx%.2f]", r.origin.x, r.origin.y, r.size.width, r.size.height];
            }
        }
        if ([v isKindOfClass:[NSArray class]]) {
            NSMutableArray *a = [NSMutableArray array];
            NSUInteger i = 0;
            for (id x in v) {
                if (i++ >= 40) { [a addObject:@"..."]; break; }
                [a addObject:D(x)];
            }
            return [NSString stringWithFormat:@"[%@]", [a componentsJoinedByString:@", "]];
        }
        NSString *s = [[v description] stringByReplacingOccurrencesOfString:@"\n" withString:@" "];
        return s.length > 200 ? [[s substringToIndex:200] stringByAppendingString:@"..."] : s;
    } @catch (id e) {
        return @"?";
    }
}

static NSString *Ctx(CALayer *layer) {
    NSMutableString *s = [NSMutableString string];
    CALayer *l = layer;
    int n = 0;
    while (l && n < 6) {
        id d = l.delegate;
        NSString *name = d ? NSStringFromClass([d class]) : [@"L:" stringByAppendingString:NSStringFromClass([l class])];
        [s appendFormat:@"%@%@", n ? @" < " : @"", name];
        l = l.superlayer;
        n++;
    }
    if (layer.name.length) [s appendFormat:@" name=%@", layer.name];
    [s appendFormat:@" size=%.1fx%.1f", layer.bounds.size.width, layer.bounds.size.height];
    return s;
}

static NSString *TF(CAMediaTimingFunction *f) {
    float a[2], b[2];
    [f getControlPointAtIndex:1 values:a];
    [f getControlPointAtIndex:2 values:b];
    return [NSString stringWithFormat:@"(%.3f,%.3f,%.3f,%.3f)", a[0], a[1], b[0], b[1]];
}

static void DescAnim(NSMutableString *s, CAAnimation *a) {
    [s appendString:NSStringFromClass([a class])];
    if ([a isKindOfClass:[CAPropertyAnimation class]]) {
        CAPropertyAnimation *p = (id)a;
        [s appendFormat:@" path=%@", p.keyPath];
        if (p.additive) [s appendString:@" additive"];
    }
    [s appendFormat:@" dur=%.4f", a.duration];
    if (a.beginTime != 0) [s appendFormat:@" begin=%.4f", a.beginTime];
    if (a.speed != 1) [s appendFormat:@" speed=%.3f", a.speed];
    if (a.timeOffset != 0) [s appendFormat:@" offset=%.4f", a.timeOffset];
    if (a.repeatCount != 0) [s appendFormat:@" repeat=%.1f", a.repeatCount];
    if (a.autoreverses) [s appendString:@" autoreverses"];
    if (a.timingFunction) [s appendFormat:@" tf=%@", TF(a.timingFunction)];
    @try {
        id fr = [a valueForKey:@"preferredFrameRateRange"];
        (void)fr;
    } @catch (id e) {}
    if ([a isKindOfClass:[CASpringAnimation class]]) {
        CASpringAnimation *sp = (id)a;
        double m = sp.mass, k = sp.stiffness, c = sp.damping;
        double w0 = sqrt(k / m);
        [s appendFormat:@" SPRING m=%.4g k=%.6g c=%.6g v0=%.5g -> response=%.4f dampingRatio=%.4f settle=%.3f",
            m, k, c, sp.initialVelocity, 2 * M_PI / w0, c / (2 * sqrt(k * m)), sp.settlingDuration];
    }
    if ([a isKindOfClass:[CABasicAnimation class]]) {
        CABasicAnimation *b = (id)a;
        if (b.fromValue) [s appendFormat:@" from=%@", D(b.fromValue)];
        if (b.toValue) [s appendFormat:@" to=%@", D(b.toValue)];
        if (b.byValue) [s appendFormat:@" by=%@", D(b.byValue)];
    }
    if ([a isKindOfClass:[CAKeyframeAnimation class]]) {
        CAKeyframeAnimation *k = (id)a;
        [s appendFormat:@" values=%@", D(k.values)];
        if (k.keyTimes) [s appendFormat:@" keyTimes=%@", D(k.keyTimes)];
        if (k.calculationMode && ![k.calculationMode isEqualToString:kCAAnimationLinear]) [s appendFormat:@" mode=%@", k.calculationMode];
        if (k.timingFunctions.count) {
            NSMutableArray *t = [NSMutableArray array];
            for (CAMediaTimingFunction *f in k.timingFunctions) [t addObject:TF(f)];
            [s appendFormat:@" tfs=[%@]", [t componentsJoinedByString:@","]];
        }
    }
    if ([a isKindOfClass:[CAAnimationGroup class]]) {
        [s appendString:@" {"];
        for (CAAnimation *x in ((CAAnimationGroup *)a).animations) {
            [s appendString:@" | "];
            DescAnim(s, x);
        }
        [s appendString:@" }"];
    }
}

static void Hook_add(CALayer *self, SEL _cmd, CAAnimation *anim, NSString *key) {
    if (gLogging && anim) {
        @try {
            NSMutableString *s = [NSMutableString stringWithFormat:@"%.4f key=%@ ", CACurrentMediaTime() - gT0, key];
            DescAnim(s, anim);
            [s appendFormat:@" @ %@", Ctx(self)];
            L(s);
        } @catch (id e) {}
    }
    ((void (*)(id, SEL, id, id))gOrigAdd)(self, _cmd, anim, key);
}

// ---- PrototypeTools settings ---------------------------------------------------------------

static void DumpObj(id obj, NSString *path, NSMutableString *out, int depth, NSMutableSet *seen) {
    if (!obj || depth > 12) return;
    NSValue *key = [NSValue valueWithNonretainedObject:obj];
    if ([seen containsObject:key]) return;
    [seen addObject:key];
    Class PTS = NSClassFromString(@"PTSettings");
    NSArray *skip = @[@"hash", @"superclass", @"description", @"debugDescription"];
    for (Class c = [obj class]; c && c != PTS && c != [NSObject class]; c = class_getSuperclass(c)) {
        unsigned n = 0;
        objc_property_t *ps = class_copyPropertyList(c, &n);
        for (unsigned i = 0; i < n; i++) {
            NSString *k = @(property_getName(ps[i]));
            if ([skip containsObject:k]) continue;
            id v = nil;
            @try { v = [obj valueForKey:k]; } @catch (id e) { continue; }
            if (PTS && [v isKindOfClass:PTS]) DumpObj(v, [path stringByAppendingFormat:@".%@", k], out, depth + 1, seen);
            else [out appendFormat:@"%@.%@ = %@\n", path, k, D(v)];
        }
        free(ps);
    }
}

static void DumpSettings(void) {
    NSMutableString *out = [NSMutableString string];
    NSMutableSet *seen = [NSMutableSet set];
    Class PTDomain = NSClassFromString(@"PTDomain");
    unsigned n = 0;
    Class *all = objc_copyClassList(&n);
    for (unsigned i = 0; i < n; i++) {
        Class c = all[i];
        BOOL isDomain = NO;
        for (Class s = class_getSuperclass(c); s; s = class_getSuperclass(s)) if (s == PTDomain) { isDomain = YES; break; }
        if (!isDomain) continue;
        @try {
            id root = ((id (*)(id, SEL))objc_msgSend)(c, @selector(rootSettings));
            [out appendFormat:@"\n##### %@ -> %@\n", NSStringFromClass(c), NSStringFromClass([root class])];
            DumpObj(root, NSStringFromClass([root class]), out, 0, seen);
        } @catch (id e) {
            [out appendFormat:@"!! %@ %@\n", NSStringFromClass(c), e];
        }
    }
    free(all);
    [out writeToFile:[DIR stringByAppendingPathComponent:@"settings.txt"] atomically:YES encoding:NSUTF8StringEncoding error:nil];
}

// ---- view / layer hierarchy -----------------------------------------------------------------

static NSString *Filters(NSArray *filters) {
    NSMutableArray *a = [NSMutableArray array];
    NSArray *keys = @[@"inputRadius", @"inputAmount", @"inputScale", @"inputColor", @"inputColorMatrix", @"inputValues",
                      @"inputBias", @"inputNormalizeEdges", @"inputHardEdges", @"inputQuality", @"inputIntermediateBitDepth",
                      @"inputDither", @"inputReversed", @"inputAddWhite", @"inputColor0", @"inputColor1"];
    for (id f in filters) {
        NSMutableString *s = [NSMutableString string];
        @try { [s appendFormat:@"%@/%@", D([f valueForKey:@"name"]), D([f valueForKey:@"type"])]; } @catch (id e) { [s appendString:D(f)]; }
        for (NSString *k in keys) {
            @try {
                id v = [f valueForKey:k];
                if (v) [s appendFormat:@" %@=%@", k, [k isEqualToString:@"inputColorMatrix"] ? [v description] : D(v)];
            } @catch (id e) {}
        }
        [a addObject:s];
    }
    return [NSString stringWithFormat:@"{%@}", [a componentsJoinedByString:@" ; "]];
}

static void LayerProps(CALayer *l, NSMutableString *line) {
    if (l.cornerRadius > 0) [line appendFormat:@" corner=%.2f(%@)", l.cornerRadius, l.cornerCurve];
    if (l.backgroundColor) [line appendFormat:@" bg=%@", ColorStr(l.backgroundColor)];
    if (l.opacity < 1) [line appendFormat:@" opacity=%.3f", l.opacity];
    if (l.filters.count) [line appendFormat:@" filters=%@", Filters(l.filters)];
    if (l.backgroundFilters.count) [line appendFormat:@" bgFilters=%@", Filters(l.backgroundFilters)];
    if (l.compositingFilter) [line appendFormat:@" comp=%@", D(l.compositingFilter)];
    if (l.shadowOpacity > 0) [line appendFormat:@" shadow(op=%.2f r=%.1f off=%@ c=%@)", l.shadowOpacity, l.shadowRadius, D([NSValue valueWithCGSize:l.shadowOffset]), ColorStr(l.shadowColor)];
    if (l.borderWidth > 0) [line appendFormat:@" border=%.2f %@", l.borderWidth, ColorStr(l.borderColor)];
    if (!CATransform3DIsIdentity(l.transform)) [line appendFormat:@" t3d=%@", D([NSValue valueWithCATransform3D:l.transform])];
    if (l.contents) [line appendString:@" contents"];
    if ([NSStringFromClass([l class]) containsString:@"Backdrop"]) {
        for (NSString *k in @[@"scale", @"groupName", @"marginWidth", @"zoom", @"enabled", @"captureOnly"]) {
            @try { id v = [l valueForKey:k]; if (v) [line appendFormat:@" %@=%@", k, D(v)]; } @catch (id e) {}
        }
    }
    NSArray *keys = l.animationKeys;
    if (keys.count) [line appendFormat:@" anims=%@", [keys componentsJoinedByString:@","]];
}

static void DumpLayer(CALayer *l, int depth, NSMutableString *out) {
    if (depth > 60) return;
    NSMutableString *line = [NSMutableString string];
    for (int i = 0; i < depth; i++) [line appendString:@" "];
    CGRect f = l.frame;
    [line appendFormat:@"~%@ frame=[%.1f,%.1f %.1fx%.1f]", NSStringFromClass([l class]), f.origin.x, f.origin.y, f.size.width, f.size.height];
    if (l.name.length) [line appendFormat:@" name=%@", l.name];
    if (l.hidden) [line appendString:@" HIDDEN"];
    LayerProps(l, line);
    [out appendFormat:@"%@\n", line];
    for (CALayer *s in l.sublayers) if (![s.delegate isKindOfClass:[UIView class]]) DumpLayer(s, depth + 1, out);
}

static void DumpView(UIView *v, int depth, NSMutableString *out) {
    if (depth > 60) return;
    NSMutableString *line = [NSMutableString string];
    for (int i = 0; i < depth; i++) [line appendString:@" "];
    CGRect f = v.frame;
    CGRect w = [v convertRect:v.bounds toView:nil];
    [line appendFormat:@"%@ frame=[%.1f,%.1f %.1fx%.1f] win=[%.1f,%.1f %.1fx%.1f]", NSStringFromClass([v class]),
        f.origin.x, f.origin.y, f.size.width, f.size.height, w.origin.x, w.origin.y, w.size.width, w.size.height];
    if (v.hidden) [line appendString:@" HIDDEN"];
    if (v.alpha < 1) [line appendFormat:@" alpha=%.3f", v.alpha];
    if (!CGAffineTransformIsIdentity(v.transform)) [line appendFormat:@" xf=%@", D([NSValue valueWithCGAffineTransform:v.transform])];
    if (![v.layer isMemberOfClass:[CALayer class]]) [line appendFormat:@" layer=%@", NSStringFromClass([v.layer class])];
    LayerProps(v.layer, line);
    @try {
        if ([v respondsToSelector:@selector(font)]) {
            id ft = [(id)v font];
            if ([ft isKindOfClass:[UIFont class]]) [line appendFormat:@" font=%@/%.2f", [ft fontName], [ft pointSize]];
        }
        if ([v respondsToSelector:@selector(text)]) {
            id t = [(id)v text];
            if ([t isKindOfClass:[NSString class]]) [line appendFormat:@" text=\"%@\"", t];
        }
        if ([v isKindOfClass:[UILabel class]]) [line appendFormat:@" color=%@", D([(UILabel *)v textColor])];
    } @catch (id e) {}
    [out appendFormat:@"%@\n", line];
    if (v.hidden) return;
    for (CALayer *s in v.layer.sublayers) if (![s.delegate isKindOfClass:[UIView class]]) DumpLayer(s, depth + 1, out);
    for (UIView *s in v.subviews) DumpView(s, depth + 1, out);
}

static void DumpViews(NSString *label) {
    NSMutableString *out = [NSMutableString string];
    NSArray *wins = nil;
    @try {
        wins = ((id (*)(id, SEL, BOOL, BOOL))objc_msgSend)([UIWindow class], NSSelectorFromString(@"allWindowsIncludingInternalWindows:onlyVisibleWindows:"), YES, YES);
    } @catch (id e) {}
    if (!wins) wins = [[UIApplication sharedApplication] valueForKey:@"windows"];
    for (UIWindow *w in wins) {
        if (w.hidden || w.alpha <= 0) continue;
        [out appendFormat:@"\n######## WINDOW %@ level=%.1f\n", NSStringFromClass([w class]), w.windowLevel];
        DumpView(w, 0, out);
    }
    NSString *name = [NSString stringWithFormat:@"views-%@.txt", label.length ? label : @"x"];
    [out writeToFile:[DIR stringByAppendingPathComponent:name] atomically:YES encoding:NSUTF8StringEncoding error:nil];
}

static void ListClass(NSString *name) {
    Class c = NSClassFromString(name);
    NSMutableString *out = [NSMutableString stringWithFormat:@"%@ : %@\n", name, NSStringFromClass(class_getSuperclass(c))];
    for (int meta = 0; meta < 2; meta++) {
        Class k = meta ? object_getClass(c) : c;
        unsigned n = 0;
        Method *ms = class_copyMethodList(k, &n);
        for (unsigned i = 0; i < n; i++) [out appendFormat:@"%s%@\n", meta ? "+" : "-", NSStringFromSelector(method_getName(ms[i]))];
        free(ms);
    }
    [out writeToFile:[DIR stringByAppendingPathComponent:[NSString stringWithFormat:@"class-%@.txt", name]] atomically:YES encoding:NSUTF8StringEncoding error:nil];
}

// ---- per-frame tracking of view properties --------------------------------------------------

static NSMutableArray *gTrackViews;
static NSMutableArray *gTrackPaths;
static CFTimeInterval gTrackEnd;
static CADisplayLink *gLink;

static void CollectViews(UIView *v, Class c, NSMutableArray *out) {
    if (out.count >= 3) return;
    if ([v isKindOfClass:c] && !v.hidden) [out addObject:v];
    for (UIView *s in v.subviews) CollectViews(s, c, out);
}

static NSArray *AllWindows(void) {
    NSArray *wins = nil;
    @try {
        wins = ((id (*)(id, SEL, BOOL, BOOL))objc_msgSend)([UIWindow class], NSSelectorFromString(@"allWindowsIncludingInternalWindows:onlyVisibleWindows:"), YES, YES);
    } @catch (id e) {}
    return wins ?: @[];
}

@interface SpyTicker : NSObject
@end
@implementation SpyTicker
- (void)tick:(CADisplayLink *)l {
    CFTimeInterval now = CACurrentMediaTime();
    NSMutableString *s = [NSMutableString stringWithFormat:@"T %.4f", now - gT0];
    for (NSUInteger i = 0; i < gTrackViews.count; i++) {
        UIView *v = gTrackViews[i];
        NSString *kp = gTrackPaths[i];
        id m = nil, p = nil;
        @try { m = [v valueForKeyPath:kp]; } @catch (id e) {}
        @try {
            if ([kp hasPrefix:@"layer."]) p = [v.layer.presentationLayer valueForKeyPath:[kp substringFromIndex:6]];
        } @catch (id e) {}
        [s appendFormat:@" | %@#%lu.%@=%@", NSStringFromClass([v class]), (unsigned long)i, kp, D(m)];
        if (p) [s appendFormat:@" pres=%@", D(p)];
    }
    L(s);
    if (now > gTrackEnd) { [l invalidate]; gLink = nil; L(@"=== track end"); }
}
@end

static SpyTicker *gTicker;

// track <seconds> Class:keyPath,Class:keyPath
static void StartTrack(NSString *args) {
    NSArray *parts = [args componentsSeparatedByString:@" "];
    if (parts.count < 2) return;
    double secs = [parts[0] doubleValue];
    gTrackViews = [NSMutableArray array];
    gTrackPaths = [NSMutableArray array];
    for (NSString *spec in [parts[1] componentsSeparatedByString:@","]) {
        NSArray *cp = [spec componentsSeparatedByString:@":"];
        if (cp.count != 2) continue;
        Class c = NSClassFromString(cp[0]);
        if (!c) continue;
        NSMutableArray *found = [NSMutableArray array];
        for (UIWindow *w in AllWindows()) CollectViews(w, c, found);
        for (UIView *v in found) { [gTrackViews addObject:v]; [gTrackPaths addObject:cp[1]]; }
    }
    L([NSString stringWithFormat:@"=== track start %@ views=%lu", args, (unsigned long)gTrackViews.count]);
    gTrackEnd = CACurrentMediaTime() + secs;
    if (!gTicker) gTicker = [SpyTicker new];
    [gLink invalidate];
    gLink = [CADisplayLink displayLinkWithTarget:gTicker selector:@selector(tick:)];
    if (@available(iOS 15.0, *)) gLink.preferredFrameRateRange = CAFrameRateRangeMake(60, 120, 120);
    [gLink addToRunLoop:[NSRunLoop mainRunLoop] forMode:NSRunLoopCommonModes];
}


// ---- what is really on screen: presentation values, touches, per-frame recording ---------------

static NSMutableArray *gArmed;   // blocks run when the finger leaves
static IMP gOrigSend;
static void RunArmed(void) { NSArray *a = gArmed; gArmed = nil; for (void (^b)(void) in a) b(); }

static void Hook_send(id self, SEL _cmd, UIEvent *e) {
    if (e.type == UIEventTypeTouches) {
        BOOL ended = NO;
        for (UITouch *t in e.allTouches) {
            CGPoint q = [t locationInView:nil];
            L([NSString stringWithFormat:@"TOUCH %.4f now=%.4f ph=%ld %.2f %.2f %@", t.timestamp - gT0, CACurrentMediaTime() - gT0, (long)t.phase, q.x, q.y, NSStringFromClass([t.window class])]);
            if (t.phase == UITouchPhaseEnded || t.phase == UITouchPhaseCancelled) ended = YES;
        }
        if (ended && gArmed.count) dispatch_async(dispatch_get_main_queue(), ^{ RunArmed(); });
    }
    ((void (*)(id, SEL, UIEvent *))gOrigSend)(self, _cmd, e);
}

static NSString *FilterVals(NSArray *fs) {
    NSMutableString *s = [NSMutableString string];
    for (id f in fs) {
        @try { [s appendFormat:@"%@", D([f valueForKey:@"name"])]; } @catch (id e) {}
        for (NSString *k in @[@"inputRadius", @"inputAmount", @"inputScale", @"inputColor"]) {
            @try { id v = [f valueForKey:k]; if (v) [s appendFormat:@",%@=%@", [k substringFromIndex:5], D(v)]; } @catch (id e) {}
        }
        @try { NSValue *v = [f valueForKey:@"inputColorMatrix"]; float m[20]; NSUInteger sz = 0; if (v) { NSGetSizeAndAlignment(v.objCType, &sz, NULL); if (sz == sizeof(m)) { [v getValue:m size:sz]; [s appendString:@",M="]; for (int i = 0; i < 20; i++) [s appendFormat:@"%s%.3f", i ? " " : "", m[i]]; } } } @catch (id e) {}
        [s appendString:@";"];
    }
    return s;
}

static void PWalk(CALayer *l, int depth, NSString *chain, NSMutableString *out) {
    if (l.hidden || depth > 45) return;
    CALayer *p = l.presentationLayer ?: l;
    NSString *cls = [l.delegate isKindOfClass:[UIView class]] ? NSStringFromClass([l.delegate class]) : [@"~" stringByAppendingString:NSStringFromClass([l class])];
    BOOL geo = !CATransform3DEqualToTransform(p.transform, l.transform) || fabs(p.position.x - l.position.x) > 0.01 || fabs(p.position.y - l.position.y) > 0.01 || fabs(p.bounds.size.width - l.bounds.size.width) > 0.01 || fabs(p.bounds.size.height - l.bounds.size.height) > 0.01;
    BOOL op = fabsf(p.opacity - l.opacity) > 0.001f, cr = fabs(p.cornerRadius - l.cornerRadius) > 0.01;
    BOOL odd = !CATransform3DIsIdentity(l.transform) || l.opacity < 1;
    NSArray *keys = l.animationKeys;
    if (geo || op || cr || odd || keys.count || l.filters.count) {
        CGRect r = [p convertRect:p.bounds toLayer:nil];
        [out appendFormat:@"%*s%@ d=%d scr=[%.1f,%.1f %.1fx%.1f] b=%.1fx%.1f sx=%.4f op=%.3f cr=%.2f%s%@%@%@\n", depth, "", cls, depth, r.origin.x, r.origin.y, r.size.width, r.size.height,
            p.bounds.size.width, p.bounds.size.height, p.transform.m11, p.opacity, p.cornerRadius, l.masksToBounds ? " clip" : "",
            geo || op || cr ? [NSString stringWithFormat:@" MODEL pos=(%.1f,%.1f) b=%.1fx%.1f sx=%.4f op=%.3f cr=%.2f", l.position.x, l.position.y, l.bounds.size.width, l.bounds.size.height, l.transform.m11, l.opacity, l.cornerRadius] : @"",
            l.filters.count ? [@" F:" stringByAppendingString:FilterVals(p.filters)] : @"",
            keys.count ? [@" A:" stringByAppendingString:[keys componentsJoinedByString:@","]] : @""];
    }
    for (CALayer *s in l.sublayers) PWalk(s, depth + 1, chain, out);
}


// ---- the genie mesh -------------------------------------------------------------------------------
typedef struct { CGPoint from; struct { CGFloat x, y, z; } to; } MVert;
typedef struct { unsigned int idx[4]; float w[4]; } MFace;
static IMP gOrigGenie; static int gGenieN; static BOOL gGenieOn = YES;
static NSString *Ivars(id o) {
    NSMutableString *s = [NSMutableString string]; if (!o) return @"nil";
    for (Class c = [o class]; c && c != [NSObject class]; c = class_getSuperclass(c)) {
        unsigned n = 0; Ivar *iv = class_copyIvarList(c, &n);
        for (unsigned i = 0; i < n; i++) { NSString *k = [NSString stringWithUTF8String:ivar_getName(iv[i])]; id v = nil; @try { v = [o valueForKey:k]; } @catch (id e) { v = @"?"; } [s appendFormat:@"%@=%@ ", k, D(v)]; }
        free(iv);
    }
    return s;
}
static NSString *MeshText(id mesh, BOOL full) {
    if (!mesh) return @"nil";
    NSUInteger vc = ((NSUInteger (*)(id, SEL))objc_msgSend)(mesh, NSSelectorFromString(@"vertexCount")), fc = ((NSUInteger (*)(id, SEL))objc_msgSend)(mesh, NSSelectorFromString(@"faceCount"));
    NSMutableString *s = [NSMutableString stringWithFormat:@"%@ v=%lu f=%lu", NSStringFromClass([mesh class]), (unsigned long)vc, (unsigned long)fc];
    if (full) for (NSUInteger i = 0; i < vc && i < 400; i++) { MVert v = ((MVert (*)(id, SEL, NSUInteger))objc_msgSend)(mesh, NSSelectorFromString(@"vertexAtIndex:"), i); [s appendFormat:@" (%.4f,%.4f>%.4f,%.4f,%.3f)", v.from.x, v.from.y, v.to.x, v.to.y, v.to.z]; }
    return s;
}
static void MeshFind(CALayer *l, int depth, NSMutableString *out) {
    id m = nil; @try { m = [l valueForKey:@"meshTransform"]; } @catch (id e) {}
    if (m) [out appendFormat:@" [%@ b=%@ %@]", l.delegate ? NSStringFromClass([l.delegate class]) : NSStringFromClass([l class]), NSStringFromCGRect(l.bounds), MeshText(m, YES)];
    if (depth > 0) for (CALayer *s in l.sublayers) MeshFind(s, depth - 1, out);
}
static NSString *PV(id o, NSString *k) { @try { return [NSString stringWithFormat:@"%.4f", [[o valueForKey:k] doubleValue]]; } @catch (id e) { return @"?"; } }
static void Hook_genie(id self, SEL _cmd, BOOL a, id b, id c, id d) {
    ((void (*)(id, SEL, BOOL, id, id, id))gOrigGenie)(self, _cmd, a, b, c, d);
    static CFTimeInterval last; CFTimeInterval now = CACurrentMediaTime();
    if (a && now - last < 0.004) return;
    if (a) last = now;
    if (gGenieOn && gGenieN < 3000) {
        NSMutableString *m = [NSMutableString string]; int i = 0;
        for (id el in (NSArray *)b) [m appendFormat:@" %@%@", i++ % 2 ? @"" : @"| ", PV(el, a ? @"presentationValue" : @"value")];
        gGenieN++;
        L([NSString stringWithFormat:@"GENIE %.4f pl=%d bp=%@ attr=%@ P%@", now - gT0, a, PV(c, a ? @"presentationValue" : @"value"), !a ? Ivars(d) : @"", m]);
    }
}

// every mesh that is built, with its source and target points
static IMP gOrigMesh;
static id Hook_mesh(id self, SEL _cmd, NSUInteger vc, const MVert *v, NSUInteger fc, const MFace *f, NSString *dn) {
    if (gGenieOn && vc == 9) {
        static CFTimeInterval last; CFTimeInterval now = CACurrentMediaTime();
        if (now - last > 0.003) { NSMutableString *s = [NSMutableString string]; for (NSUInteger i = 0; i < vc; i++) [s appendFormat:@" (%.4f,%.4f>%.4f,%.4f)", v[i].from.x, v[i].from.y, v[i].to.x, v[i].to.y];
            L([NSString stringWithFormat:@"MESH %.4f%@ faces=%lu %u,%u,%u,%u %@", now - gT0, s, (unsigned long)fc, f[0].idx[0], f[0].idx[1], f[0].idx[2], f[0].idx[3], dn]); }
        last = now;
    }
    return ((id (*)(id, SEL, NSUInteger, const MVert *, NSUInteger, const MFace *, NSString *))gOrigMesh)(self, _cmd, vc, v, fc, f, dn);
}

static IMP gOrigSetMesh, gOrigPMSet;
static NSString *MeshShort(id mesh) {
    NSMutableString *s = [NSMutableString string]; if (!mesh) return @"nil";
    NSUInteger vc = ((NSUInteger (*)(id, SEL))objc_msgSend)(mesh, NSSelectorFromString(@"vertexCount"));
    for (NSUInteger i = 0; i < vc && i < 9; i++) { MVert v = ((MVert (*)(id, SEL, NSUInteger))objc_msgSend)(mesh, NSSelectorFromString(@"vertexAtIndex:"), i); [s appendFormat:@" (%.4f,%.4f>%.4f,%.4f)", v.from.x, v.from.y, v.to.x, v.to.y]; }
    return [NSString stringWithFormat:@"v=%lu%@", (unsigned long)vc, s];
}
static void Hook_setMesh(id self, SEL _cmd, id m) {
    ((void (*)(id, SEL, id))gOrigSetMesh)(self, _cmd, m);
    CALayer *l = self; if (m && [NSStringFromClass([l.delegate class]) containsString:@"Genie"]) L([NSString stringWithFormat:@"SETMESH %.4f %s %@", CACurrentMediaTime() - gT0, l.modelLayer == l ? "model" : "pres", MeshShort(m)]);
}
static void Hook_pmSet(id self, SEL _cmd, id v) {
    ((void (*)(id, SEL, id))gOrigPMSet)(self, _cmd, v);
    if ([v respondsToSelector:NSSelectorFromString(@"vertexCount")]) L([NSString stringWithFormat:@"PMMESH %.4f %@", CACurrentMediaTime() - gT0, MeshShort(v)]);
}

// rec <seconds> <name>: one line per display frame with everything that moves in an app transition
static NSFileHandle *gRec;
static CADisplayLink *gRecLink;
static CFTimeInterval gRecEnd;
static UIView *gContent, *gHomeV, *gBlurV, *gDimV, *gStatV, *gOverWin;
static NSMutableArray *gWall;

static UIView *Find(UIView *v, NSString *cls, int depth) {
    if ([NSStringFromClass([v class]) isEqualToString:cls]) return v;
    if (depth <= 0) return nil;
    for (UIView *s in v.subviews) { UIView *r = Find(s, cls, depth - 1); if (r) return r; }
    return nil;
}
static void FindHome(UIView *v, int depth, UIView *__strong *best) {
    if (v.hidden || v.alpha <= 0.01) return;
    if ([NSStringFromClass([v class]) isEqualToString:@"SBIconContentView"] && v.bounds.size.width > 390) {
        if (!*best || fabs(v.layer.transform.m11 - 1) > fabs((*best).layer.transform.m11 - 1)) *best = v;
    }
    if (depth <= 0) return;
    for (UIView *s in v.subviews) FindHome(s, depth - 1, best);
}
static CALayer *gHomeL;
static void FindHomeL(CALayer *l, int depth, CALayer *__strong *best) {
    if (l.hidden) return;
    if ([l.delegate isKindOfClass:[UIView class]] && [NSStringFromClass([l.delegate class]) isEqualToString:@"SBIconContentView"] && l.bounds.size.width > 390) {
        if (!*best || fabs(l.transform.m11 - 1) > fabs((*best).transform.m11 - 1)) *best = l;
    }
    if (depth <= 0) return;
    for (CALayer *s in l.sublayers) FindHomeL(s, depth - 1, best);
}
static void FindBlur(UIView *v, int depth) {
    if (gBlurV || depth <= 0) return;
    if ([NSStringFromClass([v class]) isEqualToString:@"MTMaterialView"] && v.layer.filters.count && v.bounds.size.width > 390 && v.bounds.size.height > 800) { gBlurV = v; return; }
    for (UIView *s in v.subviews) FindBlur(s, depth - 1);
}
static CGFloat Corner(CALayer *l, int depth) {   // the clip that rounds the card
    CALayer *p = l.presentationLayer ?: l;
    if (l.masksToBounds && p.cornerRadius > 0 && p.opacity > 0.5) return p.cornerRadius;
    if (depth <= 0) return 0;
    for (CALayer *s in l.sublayers) { if (s.hidden) continue; CGFloat c = Corner(s, depth - 1); if (c > 0) return c; }
    return 0;
}
static NSArray *EveryWindow(void) {
    @try { return ((id (*)(id, SEL, BOOL, BOOL))objc_msgSend)([UIWindow class], NSSelectorFromString(@"allWindowsIncludingInternalWindows:onlyVisibleWindows:"), YES, NO); } @catch (id e) {}
    return @[];
}
static void Lookup(void) {
    if (gContent && gDimV) return;
    for (UIWindow *w in EveryWindow()) {
        NSString *cls = NSStringFromClass([w class]);
        if (!gContent) gContent = Find(w, @"SBFluidSwitcherContentView", 14);
        if (!gDimV && [cls isEqualToString:@"SBWindow"] && w.windowLevel == -1) gDimV = w.subviews.firstObject;
    }
}
@interface RecTicker : NSObject
@end
@implementation RecTicker
- (void)tick:(CADisplayLink *)link {
    Lookup();
    CFTimeInterval now = CACurrentMediaTime();
    NSMutableString *s = [NSMutableString stringWithFormat:@"R %.4f", now - gT0];
    for (UIView *c in gContent.subviews) {
        NSString *cls = NSStringFromClass([c class]);
        BOOL item = [cls containsString:@"ItemContainer"], over = [cls containsString:@"OverlayAccessory"];
        if ((!item && !over) || c.hidden) continue;
        CALayer *p = c.layer.presentationLayer; if (!p) continue;
        CGRect r = [p convertRect:p.bounds toLayer:nil];
        if (item) {
            UIView *hd = Find(c, @"SBFluidSwitcherItemContainerHeaderView", 9), *lb = hd ? Find(hd, @"UILabel", 5) : nil;
            CALayer *hp = hd.layer.presentationLayer, *lp = lb.layer.presentationLayer;
            [s appendFormat:@" | C%03lx %.2f %.2f %.2f %.2f bh=%.2f op=%.3f cr=%.2f", ((unsigned long)(__bridge void *)c >> 4) & 0xfff, r.origin.x, r.origin.y, r.size.width, r.size.height, p.bounds.size.height, p.opacity, Corner(c.layer, 11)];
            if (hp) [s appendFormat:@" hd=%.2f lb=%.2f", hd.hidden ? 0 : hp.opacity, lp ? lp.opacity : -1];
        }
        else {
            UIView *iv = Find(c, @"SBIconView", 8);
            if (iv) { CALayer *ip = iv.layer.presentationLayer; [s appendFormat:@" | I %.2f %.2f %.2f %.2f op=%.3f", r.origin.x, r.origin.y, r.size.width, r.size.height, ip ? ip.opacity : -1]; }
        }
    }
    { UIView *best = nil; for (UIWindow *w in EveryWindow()) if ([NSStringFromClass([w class]) isEqualToString:@"SBHomeScreenWindow"]) { gBlurV = nil; FindBlur(w, 6); CALayer *bl = nil; FindHomeL(w.layer, 4, &bl); if (bl) gHomeL = bl; } (void)best; }
    { UIView *sv = gContent; int up = 0; static __weak UIScrollView *cached; if (!cached) { while (sv && up++ < 4) { NSMutableArray *q = [NSMutableArray arrayWithObject:sv]; int guard = 0; while (q.count && guard++ < 400) { UIView *v = q[0]; [q removeObjectAtIndex:0]; if ([v isKindOfClass:[UIScrollView class]]) { cached = (UIScrollView *)v; break; } if (![NSStringFromClass([v class]) containsString:@"ItemContainer"]) [q addObjectsFromArray:v.subviews]; } if (cached) break; sv = sv.superview; } if (cached) L([NSString stringWithFormat:@"SCROLL %@ frame=%@ content=%@ inset=%@ decel=%.4f paging=%d", NSStringFromClass([cached class]), NSStringFromCGRect(cached.frame), NSStringFromCGSize(cached.contentSize), NSStringFromUIEdgeInsets(cached.contentInset), cached.decelerationRate, cached.pagingEnabled]); }
      UIScrollView *c = cached; if (c) { CALayer *cp = c.layer.presentationLayer; [s appendFormat:@" | O %.2f %.2f %.1f", c.contentOffset.x, cp ? cp.bounds.origin.x : -1, c.contentSize.width]; } }
    CALayer *h = gHomeL.presentationLayer, *b = gBlurV.layer.presentationLayer, *d = gDimV.layer.presentationLayer, *st = gStatV.layer.presentationLayer;
    if (h) [s appendFormat:@" | H %.4f %.3f", h.transform.m11, h.opacity];
    if (b) { double rad = -1; for (id f in b.filters) { @try { id v = [f valueForKey:@"inputRadius"]; if (v) rad = [v doubleValue]; } @catch (id e) {} } [s appendFormat:@" | B %.3f %.3f%s", rad, b.opacity, gBlurV.hidden ? " hid" : ""]; }
    if (d) [s appendFormat:@" | D %.3f", d.opacity];
    if (st) [s appendFormat:@" | S %.3f", st.opacity];
    for (UIView *w in gWall) { CALayer *wp = w.layer.presentationLayer; if (wp) { CGRect r = [wp convertRect:wp.bounds toLayer:nil]; [s appendFormat:@" | W %.4f", r.size.width / 402.0]; } }
    for (UIView *c in gContent.subviews) if ([NSStringFromClass([c class]) containsString:@"ItemContainer"] && !c.hidden) {
        for (NSString *k in @[@"_SBSwitcherGenieEffectContainerView", @"_SBSwitcherGenieEffectContentView", @"SBHitTestExtendedView"]) {
            UIView *g = Find(c, k, 9); CALayer *gp = g.layer.presentationLayer; if (!gp) continue;
            [s appendFormat:@" | G%@ p=%.1f,%.1f b=%.1f,%.1f,%.1f,%.1f a=%.2f,%.2f m=%.3f,%.3f cr=%.1f%s", [k containsString:@"Container"] ? @"k" : [k containsString:@"Content"] ? @"n" : @"h", gp.position.x, gp.position.y, gp.bounds.origin.x, gp.bounds.origin.y, gp.bounds.size.width, gp.bounds.size.height, gp.anchorPoint.x, gp.anchorPoint.y, gp.transform.m11, gp.transform.m22, gp.cornerRadius, g.layer.masksToBounds ? " clip" : ""];
        }
    }
    [s appendString:@"\n"];
    NSData *data = [s dataUsingEncoding:NSUTF8StringEncoding];
    dispatch_async(gQ, ^{ [gRec writeData:data]; });
    if (now > gRecEnd) { [link invalidate]; gRecLink = nil; L(@"=== rec end"); }
}
@end
static RecTicker *gRecT;

static void StartRec(NSString *args) {
    NSArray *a = [args componentsSeparatedByString:@" "];
    NSString *f = [DIR stringByAppendingPathComponent:[NSString stringWithFormat:@"rec-%@.txt", a.count > 1 ? a[1] : @"x"]];
    [[NSFileManager defaultManager] createFileAtPath:f contents:nil attributes:nil];
    gRec = [NSFileHandle fileHandleForWritingAtPath:f];
    gContent = gHomeV = gBlurV = gDimV = gStatV = nil; gWall = [NSMutableArray array];
    for (UIWindow *w in AllWindows()) {
        NSString *cls = NSStringFromClass([w class]);
        if (!gContent) gContent = Find(w, @"SBFluidSwitcherContentView", 14);
        if (!gHomeV && [cls isEqualToString:@"SBHomeScreenWindow"]) gHomeV = Find(w, @"SBIconContentView", 3);
        if ([cls isEqualToString:@"SBHomeScreenWindow"]) FindBlur(w, 6);
        if ([cls isEqualToString:@"SBWindow"] && w.windowLevel == -1) gDimV = w.subviews.firstObject;
        if (!gStatV) gStatV = Find(w, @"STUIStatusBar_Wrapper", 3);
        if ([cls isEqualToString:@"_SBWallpaperSecureWindow"]) { UIView *v = Find(w, @"_PBUIDimmingView", 12); if (v) [gWall addObject:v]; }
    }
    L([NSString stringWithFormat:@"=== rec start %@ content=%d home=%d blur=%d dim=%d stat=%d wall=%lu", args, gContent != nil, gHomeV != nil, gBlurV != nil, gDimV != nil, gStatV != nil, (unsigned long)gWall.count]);
    gRecEnd = CACurrentMediaTime() + [a[0] doubleValue];
    if (!gRecT) gRecT = [RecTicker new];
    [gRecLink invalidate];
    gRecLink = [CADisplayLink displayLinkWithTarget:gRecT selector:@selector(tick:)];
    if (@available(iOS 15.0, *)) gRecLink.preferredFrameRateRange = CAFrameRateRangeMake(60, 120, 120);
    [gRecLink addToRunLoop:[NSRunLoop mainRunLoop] forMode:NSRunLoopCommonModes];
}

static void PDump(NSString *name) {
    NSMutableString *out = [NSMutableString stringWithFormat:@"t=%.4f\n", CACurrentMediaTime() - gT0];
    for (UIWindow *w in AllWindows()) {
        if (w.hidden || w.alpha <= 0) continue;
        [out appendFormat:@"######## %@ level=%.1f\n", NSStringFromClass([w class]), w.windowLevel];
        PWalk(w.layer, 0, @"", out);
    }
    [out writeToFile:[DIR stringByAppendingPathComponent:[NSString stringWithFormat:@"p-%@.txt", name]] atomically:YES encoding:NSUTF8StringEncoding error:nil];
}

// pfilm <seconds> <name> <window class>: everything that moves in one window, every frame, from the lift of the finger on
static NSMutableString *gFilm; static NSString *gFilmName, *gFilmWin; static CADisplayLink *gFilmLink; static CFTimeInterval gFilmEnd; static int gFilmN;
@interface FilmTicker : NSObject
@end
@implementation FilmTicker
- (void)tick:(CADisplayLink *)l {
    CFTimeInterval now = CACurrentMediaTime();
    [gFilm appendFormat:@"@ %.4f %.4f\n", now - gT0, l.targetTimestamp - gT0]; gFilmN++;
    for (UIWindow *w in EveryWindow()) if ([gFilmWin containsString:NSStringFromClass([w class])] && !w.hidden) PWalk(w.layer, 0, @"", gFilm);
    if (now > gFilmEnd) {
        [l invalidate]; gFilmLink = nil;
        [gFilm writeToFile:[DIR stringByAppendingPathComponent:[NSString stringWithFormat:@"film-%@.txt", gFilmName]] atomically:YES encoding:NSUTF8StringEncoding error:nil];
        L([NSString stringWithFormat:@"=== film end %@ frames=%d", gFilmName, gFilmN]);
    }
}
@end
static FilmTicker *gFilmT;
// cells <name>: where every icon list would put its icons, and the fonts of all labels in view
static void CellsIn(UIView *v, NSMutableString *out) {
    if ([v respondsToSelector:NSSelectorFromString(@"originForIconAtIndex:")]) {
        CGRect r = [v convertRect:v.bounds toView:nil];
        [out appendFormat:@"%@ win=[%.1f,%.1f %.1fx%.1f]", NSStringFromClass([v class]), r.origin.x, r.origin.y, r.size.width, r.size.height];
        for (NSUInteger i = 0; i < 10; i++) { @try { CGPoint p = ((CGPoint (*)(id, SEL, NSUInteger))objc_msgSend)(v, NSSelectorFromString(@"originForIconAtIndex:"), i); [out appendFormat:@" %lu:(%.2f,%.2f)", (unsigned long)i, p.x, p.y]; } @catch (id e) { [out appendString:@" !"]; } }
        for (NSString *k in @[@"alignmentIconSize", @"iconImageSize", @"iconSpacing"]) { @try { [out appendFormat:@" %@=%@", k, [v valueForKey:k]]; } @catch (id e) {} }
        [out appendString:@"\n"];
    }
    if ([v isKindOfClass:[UILabel class]] && ((UILabel *)v).text.length) { UILabel *l = (UILabel *)v; CGRect r = [v convertRect:v.bounds toView:nil]; [out appendFormat:@"  label '%@' %@ %.1f [%.1f,%.1f %.1fx%.1f] %@\n", l.text, l.font.fontName, l.font.pointSize, r.origin.x, r.origin.y, r.size.width, r.size.height, l.textColor]; }
    for (UIView *c in v.subviews) CellsIn(c, out);
}
static void Cells(NSString *name) {
    NSMutableString *out = [NSMutableString string];
    for (UIWindow *w in EveryWindow()) { [out appendFormat:@"## %@\n", NSStringFromClass([w class])]; CellsIn(w, out); }
    [out writeToFile:[DIR stringByAppendingPathComponent:[NSString stringWithFormat:@"cells-%@.txt", name]] atomically:YES encoding:NSUTF8StringEncoding error:nil];
}
static void StartFilm(NSString *args) {
    NSArray *a = [args componentsSeparatedByString:@" "];
    gFilm = [NSMutableString string]; gFilmN = 0; gFilmName = a[1]; gFilmWin = a.count > 2 ? a[2] : @"SBHomeScreenWindow";
    gFilmEnd = CACurrentMediaTime() + [a[0] doubleValue];
    if (!gFilmT) gFilmT = [FilmTicker new];
    [gFilmLink invalidate];
    gFilmLink = [CADisplayLink displayLinkWithTarget:gFilmT selector:@selector(tick:)];
    if (@available(iOS 15.0, *)) gFilmLink.preferredFrameRateRange = CAFrameRateRangeMake(60, 120, 120);
    [gFilmLink addToRunLoop:[NSRunLoop mainRunLoop] forMode:NSRunLoopCommonModes];
}

// glass <name>: every input of the glass filters and the effects of the SDF layers, in all windows
static NSString *GlassInputs(id f) {
    NSMutableString *s = [NSMutableString string];
    NSMutableOrderedSet *keys = [NSMutableOrderedSet orderedSet];
    @try {
        NSKeyedArchiver *ar = [[NSKeyedArchiver alloc] initRequiringSecureCoding:NO]; ar.outputFormat = NSPropertyListXMLFormat_v1_0;
        [ar encodeObject:f forKey:@"root"]; [ar finishEncoding];
        NSDictionary *pl = [NSPropertyListSerialization propertyListWithData:ar.encodedData options:0 format:NULL error:NULL];
        for (id o in pl[@"$objects"]) if ([o isKindOfClass:[NSString class]] && [o hasPrefix:@"input"]) [keys addObject:o];
    } @catch (id e) { [s appendFormat:@" (archive %@)", [e name]]; }
    for (NSString *k in @[@"inputInnerRefractionAmount", @"inputInnerRefractionHeight", @"inputOuterRefractionAmount", @"inputOuterRefractionHeight", @"inputSDRShadowOpacity", @"inputClamp", @"inputShadowAmount", @"inputShadowHeight", @"inputBlurRadius", @"inputFaceOpacity", @"inputMaxHeadroom", @"inputSDRHoldingToneWhite", @"inputFaceColorMatrixSaturation", @"inputFaceColorMatrixWhite", @"inputFaceColorMatrixBlack", @"inputBleedColorMatrixSaturation", @"inputBleedColorMatrixBlack", @"inputBleedColorMatrixWhite", @"inputShadowColorMatrixSaturation", @"inputShadowColorMatrixFillColor", @"inputAberration", @"inputCurvature", @"inputBleedAmount", @"inputBleedOpacity", @"inputBleedBlurRadius", @"inputBleedHeight", @"inputSourceSublayerName", @"inputFrame", @"inputColor"]) [keys addObject:k];
    for (int i = 0; i < 6; i++) for (NSString *k in @[@"inputBlurOpacity", @"inputBlurDistance", @"inputRefractionDistance", @"inputBleedDistance", @"inputSDRGradientDistance", @"inputRefractionOpacity", @"inputBleedOpacity"]) [keys addObject:[NSString stringWithFormat:@"%@%d", k, i]];
    for (NSString *k in keys) {
        @try {
            id v = [f valueForKey:k]; if (!v) continue;
            NSString *t = D(v);
            if ([v isKindOfClass:[NSValue class]] && ![v isKindOfClass:[NSNumber class]]) { NSUInteger sz = 0; NSGetSizeAndAlignment([v objCType], &sz, NULL); if (sz == 80) { float m[20]; [v getValue:m size:80]; NSMutableString *q = [NSMutableString string]; for (int i = 0; i < 20; i++) [q appendFormat:@"%s%.4f", i ? " " : "", m[i]]; t = q; } }
            [s appendFormat:@"\n      %@ = %@", k, t];
        } @catch (id e) {}
    }
    return s;
}
static NSString *AllProps(id o, int depth) {
    NSMutableString *s = [NSMutableString string]; if (!o || depth > 3) return s;
    for (Class c = [o class]; c && c != [NSObject class] && c != [CALayer class]; c = class_getSuperclass(c)) {
        unsigned n = 0; objc_property_t *ps = class_copyPropertyList(c, &n);
        for (unsigned i = 0; i < n; i++) {
            NSString *k = @(property_getName(ps[i])); id v = nil;
            if ([@[@"hash", @"superclass", @"description", @"debugDescription"] containsObject:k]) continue;
            @try { v = [o valueForKey:k]; } @catch (id e) { continue; }
            if (!v) continue;
            [s appendFormat:@" %@=%@", k, D(v)];
            if ([NSStringFromClass([v class]) containsString:@"Effect"]) [s appendFormat:@"{%@}", AllProps(v, depth + 1)];
        }
        free(ps);
    }
    return s;
}
static void GlassWalk(CALayer *l, int depth, NSMutableString *out) {
    if (l.hidden || depth > 60) return;
    CGRect r = [l convertRect:l.bounds toLayer:nil];
    NSString *cls = NSStringFromClass([l class]), *own = [l.delegate isKindOfClass:[UIView class]] ? NSStringFromClass([l.delegate class]) : @"";
    for (id f in l.filters) { NSString *n = D([f valueForKey:@"name"]); if ([n containsString:@"glass"] || [n containsString:@"sdf"] || [n containsString:@"SDF"]) [out appendFormat:@"\nFILTER %@ d=%d layer=%@ view=%@ scr=[%.1f,%.1f %.1fx%.1f] opacity=%.3f%@\n", n, depth, cls, own, r.origin.x, r.origin.y, r.size.width, r.size.height, l.opacity, GlassInputs(f)]; }
    if ([cls containsString:@"SDF"]) [out appendFormat:@"\nSDF d=%d layer=%@ view=%@ scr=[%.1f,%.1f %.1fx%.1f] opacity=%.3f cr=%.2f comp=%@ filters=%@\n     %@\n", depth, cls, own, r.origin.x, r.origin.y, r.size.width, r.size.height, l.opacity, l.cornerRadius, D(l.compositingFilter), l.filters.count ? FilterVals(l.filters) : @"", AllProps(l, 0)];
    for (CALayer *s in l.sublayers) GlassWalk(s, depth + 1, out);
}
static void DumpGlass(NSString *name) {
    NSMutableString *out = [NSMutableString string];
    for (UIWindow *w in EveryWindow()) { if (w.hidden) continue; [out appendFormat:@"\n######## %@\n", NSStringFromClass([w class])]; GlassWalk(w.layer, 0, out); }
    [out writeToFile:[DIR stringByAppendingPathComponent:[NSString stringWithFormat:@"glass-%@.txt", name]] atomically:YES encoding:NSUTF8StringEncoding error:nil];
}

static void PollCmd(void) {
    NSString *cp = [DIR stringByAppendingPathComponent:@"cmd"];
    NSString *cmd = [NSString stringWithContentsOfFile:cp encoding:NSUTF8StringEncoding error:nil];
    if (!cmd) return;
    [[NSFileManager defaultManager] removeItemAtPath:cp error:nil];
    for (NSString *raw in [cmd componentsSeparatedByString:@"\n"]) {
        NSString *c = [raw stringByTrimmingCharactersInSet:NSCharacterSet.whitespaceCharacterSet];
        if (!c.length) continue;
        @try {
            if ([c hasPrefix:@"mark"]) L([NSString stringWithFormat:@"=== MARK %.4f %@", CACurrentMediaTime() - gT0, c]);
            else if ([c isEqualToString:@"settings"]) DumpSettings();
            else if ([c hasPrefix:@"views"]) DumpViews([[c substringFromIndex:5] stringByTrimmingCharactersInSet:NSCharacterSet.whitespaceCharacterSet]);
            else if ([c hasPrefix:@"class "]) ListClass([c substringFromIndex:6]);
            else if ([c hasPrefix:@"track "]) StartTrack([c substringFromIndex:6]);
            else if ([c hasPrefix:@"rec "]) StartRec([c substringFromIndex:4]);
            else if ([c hasPrefix:@"pdump "]) PDump([c substringFromIndex:6]);
            else if ([c hasPrefix:@"pafter "]) {   // pafter 0.05,0.15 name : dumps counted from the moment the finger leaves
                NSArray *a = [[c substringFromIndex:7] componentsSeparatedByString:@" "];
                if (!gArmed) gArmed = [NSMutableArray array];
                [gArmed addObject:^{
                    for (NSString *d in [a[0] componentsSeparatedByString:@","])
                        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(d.doubleValue * NSEC_PER_SEC)), dispatch_get_main_queue(), ^{ PDump([NSString stringWithFormat:@"%@-%@", a[1], d]); });
                }];
            }
            else if ([c hasPrefix:@"pfilm "]) { NSString *q = [c substringFromIndex:6]; if (!gArmed) gArmed = [NSMutableArray array]; [gArmed addObject:^{ StartFilm(q); }]; }
            else if ([c hasPrefix:@"cells "]) Cells([c substringFromIndex:6]);
            else if ([c hasPrefix:@"glass "]) DumpGlass([c substringFromIndex:6]);
            else if ([c hasPrefix:@"alpha "]) { NSArray *a = [c componentsSeparatedByString:@" "]; for (UIWindow *w in EveryWindow()) if ([NSStringFromClass([w class]) isEqualToString:a[1]]) w.alpha = [a[2] doubleValue]; }
            else if ([c isEqualToString:@"log off"]) gLogging = NO;
            else if ([c isEqualToString:@"log on"]) gLogging = YES;
        } @catch (id e) {
            L([NSString stringWithFormat:@"=== ERROR %@ %@", c, e]);
        }
        L([NSString stringWithFormat:@"=== done %@", c]);
    }
}

// the row of cards: what a drag does to the scroll offset and its speed, and where a throw is sent
static IMP gOrigAdjust, gOrigEnd;
static CGPoint Hook_adjust(id self, SEL _cmd, CGPoint o, CGPoint tr, CGPoint st, CGPoint loc, double *hv, double *vv) {
    double before = hv ? *hv : 0;
    CGPoint r = ((CGPoint (*)(id, SEL, CGPoint, CGPoint, CGPoint, CGPoint, double *, double *))gOrigAdjust)(self, _cmd, o, tr, st, loc, hv, vv);
    L([NSString stringWithFormat:@"ADJUST %.4f in=%.3f tr=%.2f start=%.2f loc=%.2f hv=%.5f -> %.5f out=%.3f", CACurrentMediaTime() - gT0, o.x, tr.x, st.x, loc.x, before, hv ? *hv : 0, r.x]);
    return r;
}
static void Hook_end(id self, SEL _cmd, UIScrollView *sv, CGPoint v, CGPoint *target) {
    CGPoint b = target ? *target : CGPointZero, o = sv.contentOffset;
    ((void (*)(id, SEL, UIScrollView *, CGPoint, CGPoint *))gOrigEnd)(self, _cmd, sv, v, target);
    L([NSString stringWithFormat:@"THROW %.4f offset=%.3f v=%.5f target=%.3f -> %.3f size=%.1f decel=%.5f", CACurrentMediaTime() - gT0, o.x, v.x, b.x, target ? target->x : 0, sv.contentSize.width, sv.decelerationRate]);
}

// the home gesture: what SpringBoard knows after every move of the finger
static IMP gOrigHB, gOrigHC, gOrigHE;
static void *IvP(id o, const char *n) { Ivar v = class_getInstanceVariable([o class], n); return v ? (char *)(__bridge void *)o + ivar_getOffset(v) : NULL; }
static double IvD(id o, const char *n) { double *p = IvP(o, n); return p ? *p : NAN; }
static void HLog(const char *w, id o) {
    CGPoint *tr = IvP(o, "_lastTouchTranslation") ?: IvP(o, "_translation"), *ve = IvP(o, "_velocityAverage") ?: IvP(o, "_velocity"); unsigned long long *n = IvP(o, "_numberOfTouchSamples") ?: IvP(o, "_numTouches"); unsigned char *dip = IvP(o, "_hasSeenAccelerationDipForAppSwitcher");
    L([NSString stringWithFormat:@"HOMEG %s now=%.4f stamp=%.4f n=%lld tr=%.1f,%.1f v=%.1f,%.1f avg=%.1f dip=%d dest=%ld", w, CACurrentMediaTime() - gT0, IvD(o, "_lastTouchTimestamp") - gT0, n ? *n : -1, tr ? tr->x : NAN, tr ? tr->y : NAN, ve ? ve->x : NAN, ve ? ve->y : NAN, IvD(o, "_lastAverageVelocityYForAcceleration"), dip ? *dip : -1, (long)((long (*)(id, SEL))objc_msgSend)(o, NSSelectorFromString(@"currentFinalDestination"))]);
}
static IMP gOrigTH, gOrigAV;
static void Hook_th(id self, SEL _cmd, CGPoint q, double t, double lat) { ((void (*)(id, SEL, CGPoint, double, double))gOrigTH)(self, _cmd, q, t, lat); L([NSString stringWithFormat:@"HIST %.5f %.3f %.3f lat=%.5f now=%.4f self=%p", t - gT0, q.x, q.y, lat, CACurrentMediaTime() - gT0, self]); }
static CGPoint Hook_av(id self, SEL _cmd, double d) { CGPoint r = ((CGPoint (*)(id, SEL, double))gOrigAV)(self, _cmd, d); L([NSString stringWithFormat:@"AVG %.5f -> %.3f %.3f now=%.4f self=%p", d, r.x, r.y, CACurrentMediaTime() - gT0, self]); return r; }
static void Hook_hb(id self, SEL _cmd, id e) { ((void (*)(id, SEL, id))gOrigHB)(self, _cmd, e); HLog("begin", self); }
static void Hook_hc(id self, SEL _cmd, id e) { ((void (*)(id, SEL, id))gOrigHC)(self, _cmd, e); HLog("move", self); }
static void Hook_he(id self, SEL _cmd, id e) { ((void (*)(id, SEL, id))gOrigHE)(self, _cmd, e); HLog("end", self); }

__attribute__((constructor)) static void SpyInit(void) {
    @autoreleasepool {
        if (![[[NSProcessInfo processInfo] processName] isEqualToString:@"SpringBoard"]) return;
        [[NSFileManager defaultManager] createDirectoryAtPath:DIR withIntermediateDirectories:YES attributes:nil error:nil];
        NSString *lp = [DIR stringByAppendingPathComponent:@"anim.log"];
        if (![[NSFileManager defaultManager] fileExistsAtPath:lp]) [[NSFileManager defaultManager] createFileAtPath:lp contents:nil attributes:nil];
        gLog = [NSFileHandle fileHandleForWritingAtPath:lp];
        [gLog seekToEndOfFile];
        gQ = dispatch_queue_create("spy.log", DISPATCH_QUEUE_SERIAL);
        gT0 = CACurrentMediaTime();
        L([NSString stringWithFormat:@"=== spy loaded pid=%d", getpid()]);
        Method m = class_getInstanceMethod([CALayer class], @selector(addAnimation:forKey:));
        gOrigAdd = method_setImplementation(m, (IMP)Hook_add);
        Class gc = NSClassFromString(@"SBSwitcherGenieEffectView");
        Method gm = gc ? class_getInstanceMethod(gc, NSSelectorFromString(@"_updateGenieMeshTransformForPresentationLayer:properties:boundsProperty:attributes:")) : NULL;
        if (gm) gOrigGenie = method_setImplementation(gm, (IMP)Hook_genie);
        L([NSString stringWithFormat:@"=== genie hook %d types %s", gm != NULL, gm ? method_getTypeEncoding(gm) : "-"]);
        Method mm = class_getClassMethod(NSClassFromString(@"CAMeshTransform"), NSSelectorFromString(@"meshTransformWithVertexCount:vertices:faceCount:faces:depthNormalization:"));
        if (mm) gOrigMesh = method_setImplementation(mm, (IMP)Hook_mesh);
        Method sm = class_getInstanceMethod([CALayer class], NSSelectorFromString(@"setMeshTransform:"));
        if (sm) gOrigSetMesh = method_setImplementation(sm, (IMP)Hook_setMesh);
        Class pc = NSClassFromString(@"CAPresentationModifier"); Method ps = pc ? class_getInstanceMethod(pc, NSSelectorFromString(@"setValue:")) : NULL;
        if (ps) gOrigPMSet = method_setImplementation(ps, (IMP)Hook_pmSet);
        L([NSString stringWithFormat:@"=== mesh hook %d set=%d pm=%d", mm != NULL, sm != NULL, ps != NULL]);
        Method ma = class_getInstanceMethod(NSClassFromString(@"SBDeckSwitcherModifier"), NSSelectorFromString(@"adjustedOffsetForOffset:translation:startPoint:locationInView:horizontalVelocity:verticalVelocity:"));
        if (ma) gOrigAdjust = method_setImplementation(ma, (IMP)Hook_adjust);
        Method me = class_getInstanceMethod(NSClassFromString(@"SBFluidSwitcherViewController"), @selector(scrollViewWillEndDragging:withVelocity:targetContentOffset:));
        if (me) gOrigEnd = method_setImplementation(me, (IMP)Hook_end);
        L([NSString stringWithFormat:@"=== deck hook %d %d", ma != NULL, me != NULL]);
        Class th = NSClassFromString(@"SBTouchHistory"); Method t1 = class_getInstanceMethod(th, NSSelectorFromString(@"updateWithLocation:timestamp:touchLatency:")), t2 = class_getInstanceMethod(th, NSSelectorFromString(@"averageTouchVelocityOverTimeDuration:"));
        if (t1) gOrigTH = method_setImplementation(t1, (IMP)Hook_th); if (t2) gOrigAV = method_setImplementation(t2, (IMP)Hook_av); L([NSString stringWithFormat:@"=== history hook %d %d", t1 != NULL, t2 != NULL]);
        Class hg = NSClassFromString(@"SBHomeGestureFinalDestinationSwitcherModifier");
        Method h1 = class_getInstanceMethod(hg, NSSelectorFromString(@"_updateForGestureDidBeginWithEvent:")), h2 = class_getInstanceMethod(hg, NSSelectorFromString(@"_updateForGestureDidChangeWithEvent:")), h3 = class_getInstanceMethod(hg, NSSelectorFromString(@"_updateForGestureDidEndWithEvent:"));
        if (h1) gOrigHB = method_setImplementation(h1, (IMP)Hook_hb); if (h2) gOrigHC = method_setImplementation(h2, (IMP)Hook_hc); if (h3) gOrigHE = method_setImplementation(h3, (IMP)Hook_he);
        unsigned int ic = 0; Ivar *iv = class_copyIvarList(hg, &ic); NSMutableString *is = [NSMutableString string]; for (unsigned int i = 0; i < ic; i++) [is appendFormat:@" %s:%s", ivar_getName(iv[i]), ivar_getTypeEncoding(iv[i])]; free(iv);
        L([NSString stringWithFormat:@"=== home hook %d %d %d%@", h1 != NULL, h2 != NULL, h3 != NULL, is]);
        Method ms = class_getInstanceMethod([UIApplication class], @selector(sendEvent:));
        gOrigSend = method_setImplementation(ms, (IMP)Hook_send);
        gTimer = dispatch_source_create(DISPATCH_SOURCE_TYPE_TIMER, 0, 0, dispatch_get_main_queue());
        dispatch_source_set_timer(gTimer, dispatch_time(DISPATCH_TIME_NOW, 2 * NSEC_PER_SEC), 200 * NSEC_PER_MSEC, 20 * NSEC_PER_MSEC);
        dispatch_source_set_event_handler(gTimer, ^{ PollCmd(); });
        dispatch_resume(gTimer);
    }
}
