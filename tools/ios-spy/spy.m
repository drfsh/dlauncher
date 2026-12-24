// Loaded into the simulator's SpringBoard (DYLD_INSERT_LIBRARIES) to read the real animation
// parameters: every CAAnimation added to any layer, the PrototypeTools settings tree, and the
// view/layer hierarchy (geometry, materials, filters). Commands arrive through a file.
#import <Foundation/Foundation.h>
#import <UIKit/UIKit.h>
#import <QuartzCore/QuartzCore.h>
#import <objc/runtime.h>
#import <objc/message.h>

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
            else if ([c isEqualToString:@"log off"]) gLogging = NO;
            else if ([c isEqualToString:@"log on"]) gLogging = YES;
        } @catch (id e) {
            L([NSString stringWithFormat:@"=== ERROR %@ %@", c, e]);
        }
        L([NSString stringWithFormat:@"=== done %@", c]);
    }
}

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
        gTimer = dispatch_source_create(DISPATCH_SOURCE_TYPE_TIMER, 0, 0, dispatch_get_main_queue());
        dispatch_source_set_timer(gTimer, dispatch_time(DISPATCH_TIME_NOW, 2 * NSEC_PER_SEC), 200 * NSEC_PER_MSEC, 20 * NSEC_PER_MSEC);
        dispatch_source_set_event_handler(gTimer, ^{ PollCmd(); });
        dispatch_resume(gTimer);
    }
}
