#!/usr/bin/env python3
"""Patch a POCO Launcher (MIUI Home) smali tree so its motion calls ios.anim.IosAnim.

Usage: python3 patch_smali.py <apktool-decoded-dir>

Every patch matches exact text and fails loudly if the launcher version differs, so a newer
launcher never gets a half-applied patch.
"""
import os
import re
import sys

H = "Lios/anim/IosAnim;"


class PatchError(Exception):
    pass


def find_smali(root, cls):
    rel = cls.replace(".", "/") + ".smali"
    hits = []
    for d in sorted(os.listdir(root)):
        if d == "smali" or d.startswith("smali_classes"):
            p = os.path.join(root, d, rel)
            if os.path.isfile(p):
                hits.append(p)
    if len(hits) != 1:
        raise PatchError(f"{cls}: expected 1 smali file, found {hits}")
    return hits[0]


def method_span(text, signature, path):
    start_pat = re.compile(r"^\.method [^\n]*" + re.escape(signature) + r"\n", re.M)
    starts = list(start_pat.finditer(text))
    if len(starts) != 1:
        raise PatchError(f"{path}: method {signature} found {len(starts)} times")
    s = starts[0].start()
    e = text.find(".end method", s)
    if e < 0:
        raise PatchError(f"{path}: no .end method for {signature}")
    return s, e + len(".end method")


def patch_method(cls, signature, fn, root):
    path = find_smali(root, cls)
    with open(path, encoding="utf-8") as f:
        text = f.read()
    s, e = method_span(text, signature, path)
    body = text[s:e]
    if H in body:
        print(f"  = {cls}->{signature} already patched")
        return
    new_body = fn(body)
    if new_body == body:
        raise PatchError(f"{cls}->{signature}: patch made no change")
    with open(path, "w", encoding="utf-8") as f:
        f.write(text[:s] + new_body + text[e:])
    print(f"  + {cls}->{signature}")


def replace_once(body, old, new, what):
    n = body.count(old)
    if n != 1:
        raise PatchError(f"{what}: anchor found {n} times:\n{old}")
    return body.replace(old, new)


def replace_n(body, old, new, count, what):
    n = body.count(old)
    if n != count:
        raise PatchError(f"{what}: anchor found {n} times, expected {count}:\n{old}")
    return body.replace(old, new)


def apply_all(root):
    # 1. Global slow motion: every gesture/transition spring response is multiplied by this ratio.
    patch_method(
        "com.miui.home.recents.TransitionAnimDurationHelper",
        "getAnimDurationRatio()F",
        lambda b: replace_once(
            b,
            "    iget p0, p0, Lcom/miui/home/recents/TransitionAnimDurationHelper;->mAnimDurationRatio:F\n\n    return p0\n",
            "    iget p0, p0, Lcom/miui/home/recents/TransitionAnimDurationHelper;->mAnimDurationRatio:F\n\n"
            f"    invoke-static {{p0}}, {H}->durationRatio(F)F\n\n    move-result p0\n\n    return p0\n",
            "durationRatio",
        ),
        root,
    )

    # 2. App window springs (open from icon, close into icon, recents, quick switch, tracking).
    patch_method(
        "com.miui.home.recents.util.RectFSpringAnim",
        "setAnimParam(Ljava/lang/String;FFF)V",
        lambda b: replace_once(
            b,
            "    .locals 1\n",
            "    .locals 1\n\n"
            "    iget-object v0, p0, Lcom/miui/home/recents/util/RectFSpringAnim;->mLastAminType:"
            "Lcom/miui/home/recents/util/RectFSpringAnim$AnimType;\n\n"
            f"    invoke-static {{v0, p1, p2}}, {H}->windowDamping(Ljava/lang/Object;Ljava/lang/String;F)F\n\n"
            "    move-result p2\n\n"
            f"    invoke-static {{v0, p1, p3}}, {H}->windowResponse(Ljava/lang/Object;Ljava/lang/String;F)F\n\n"
            "    move-result p3\n",
            "setAnimParam",
        ),
        root,
    )

    # 3. Home screen layer: zoom metaphor (app open = home zoomed in, going home = settle back).
    comp = "com.miui.home.recents.anim.ShortcutMenuLayerParams$Companion"

    def app_state(b):
        b = replace_once(
            b,
            "    const v3, 0x3f59999a    # 0.85f\n\n    const v4, 0x3f59999a    # 0.85f\n",
            "    const v3, 0x3f59999a    # 0.85f\n\n"
            f"    invoke-static {{v3}}, {H}->homeAppScale(F)F\n\n    move-result v3\n\n    move v4, v3\n",
            "getAppStateParams/no-blur",
        )
        b = replace_once(
            b,
            "    const v12, 0x3f59999a    # 0.85f\n\n    const v13, 0x3f59999a    # 0.85f\n",
            "    const v12, 0x3f59999a    # 0.85f\n\n"
            f"    invoke-static {{v12}}, {H}->homeAppScale(F)F\n\n    move-result v12\n\n    move v13, v12\n",
            "getAppStateParams/blur",
        )
        return b

    patch_method(comp, "getAppStateParams(Z)Lcom/miui/home/recents/anim/ShortcutMenuLayerParams;", app_state, root)

    patch_method(
        comp,
        "getRecentStateParams()Lcom/miui/home/recents/anim/ShortcutMenuLayerParams;",
        lambda b: replace_once(
            b,
            "    const v1, 0x3f733333    # 0.95f\n",
            "    const v1, 0x3f733333    # 0.95f\n\n"
            f"    invoke-static {{v1}}, {H}->homeRecentScale(F)F\n\n    move-result v1\n",
            "getRecentStateParams",
        ),
        root,
    )

    def damping_response(b):
        b = replace_once(
            b,
            "    mul-float/2addr p0, v2\n",
            "    mul-float/2addr p0, v2\n\n"
            f"    invoke-static {{p0}}, {H}->homeResponse(F)F\n\n    move-result p0\n",
            "getDefaultDampingResponse/blur",
        )
        b = replace_once(
            b,
            "    const/high16 v0, 0x3e800000    # 0.25f\n",
            "    const/high16 v0, 0x3e800000    # 0.25f\n\n"
            f"    invoke-static {{v0}}, {H}->homeResponse(F)F\n\n    move-result v0\n",
            "getDefaultDampingResponse/no-blur",
        )
        return b

    patch_method(comp, "getDefaultDampingResponse()[Ljava/lang/Float;", damping_response, root)

    # 4. Icon touch: no shrink, darken like iOS.
    icon = "com.miui.home.launcher.ItemIcon"
    patch_method(
        icon,
        "lambda$initFolMe$0()V",
        lambda b: replace_once(
            b,
            "    const-wide v2, 0x3fecccccc0000000L    # 0.8999999761581421\n",
            "    const-wide v2, 0x3fecccccc0000000L    # 0.8999999761581421\n\n"
            f"    invoke-static {{v2, v3}}, {H}->iconDownScale(D)D\n\n    move-result-wide v2\n",
            "initFolMe",
        ),
        root,
    )
    patch_method(
        icon,
        "setTouchScaleFactor(F)V",
        lambda b: replace_once(
            b,
            "    const v2, 0x3f4ccccd    # 0.8f\n",
            "    const v2, 0x3f4ccccd    # 0.8f\n\n"
            f"    invoke-static {{v2}}, {H}->iconDownScaleF(F)F\n\n    move-result v2\n",
            "setTouchScaleFactor",
        ),
        root,
    )
    patch_method(
        icon,
        "folmeDown()V",
        lambda b: replace_once(
            b,
            "    .locals 3\n",
            "    .locals 3\n\n    const/4 v0, 0x1\n\n"
            f"    invoke-static {{p0, v0}}, {H}->iconPress(Landroid/view/View;Z)V\n",
            "folmeDown",
        ),
        root,
    )
    patch_method(
        icon,
        "folmeUp()V",
        lambda b: replace_once(
            b,
            "    .locals 4\n",
            "    .locals 4\n\n    const/4 v0, 0x0\n\n"
            f"    invoke-static {{p0, v0}}, {H}->iconPress(Landroid/view/View;Z)V\n",
            "folmeUp",
        ),
        root,
    )

    # 5. Folders: open as one piece (no per-row delay) with an iOS spring.
    for cls in ("com.miui.home.launcher.folder.FolderAnimController",
                "com.miui.home.launcher.folder.FolderAnimControllerPre"):
        patch_method(
            cls,
            "initAnimRate()V",
            lambda b: b.replace(
                "    return-void\n",
                f"    invoke-static {{p0}}, {H}->folder(Ljava/lang/Object;)V\n\n    return-void\n",
            ),
            root,
        )

    # 6. Page edges: UIScrollView rubber band.
    sv = "Lcom/miui/home/launcher/ScreenView;"

    def rubber(b):
        if not b.startswith(".method protected recalculateOverScroll(F)F"):
            raise PatchError("recalculateOverScroll: unexpected signature")
        for needle in ("isSpringOverScroll()Z", "mChildScreenMeasureWidth:I", "mOverScrollRatio:F",
                       "getScrollLeftBound()I", "getScrollRightBound()I"):
            if needle not in b:
                raise PatchError(f"recalculateOverScroll: {needle} missing, launcher changed")
        return (
            ".method protected recalculateOverScroll(F)F\n"
            "    .locals 4\n\n"
            f"    invoke-virtual {{p0}}, {sv}->isSpringOverScroll()Z\n\n"
            "    move-result v0\n\n"
            "    if-eqz v0, :cond_ios_ret\n\n"
            f"    iget v0, p0, {sv}->mChildScreenMeasureWidth:I\n\n"
            "    int-to-float v0, v0\n\n"
            f"    iget v1, p0, {sv}->mOverScrollRatio:F\n\n"
            "    mul-float/2addr v1, v0\n\n"
            "    float-to-int v1, v1\n\n"
            "    int-to-float v1, v1\n\n"
            f"    invoke-virtual {{p0}}, {sv}->getScrollLeftBound()I\n\n"
            "    move-result v2\n\n"
            "    int-to-float v2, v2\n\n"
            "    add-float/2addr v2, v1\n\n"
            f"    invoke-virtual {{p0}}, {sv}->getScrollRightBound()I\n\n"
            "    move-result v3\n\n"
            "    int-to-float v3, v3\n\n"
            "    sub-float/2addr v3, v1\n\n"
            f"    invoke-static {{p1, v2, v3, v0, v1}}, {H}->rubberBand(FFFFF)F\n\n"
            "    move-result p1\n\n"
            "    :cond_ios_ret\n"
            "    return p1\n"
            ".end method"
        )

    patch_method("com.miui.home.launcher.ScreenView", "recalculateOverScroll(F)F", rubber, root)

    # 7. Re-signing side effect: keep "same signature as Home" true for Xiaomi-signed packages.
    def same_sig(b):
        if "checkSignatures" not in b:
            raise PatchError("isSameSignatureWhitHome: checkSignatures missing, launcher changed")
        return (
            ".method public static isSameSignatureWhitHome(Landroid/content/Context;Ljava/lang/String;)Z\n"
            "    .locals 0\n\n"
            f"    invoke-static {{p0, p1}}, {H}->sameSignatureAsStockHome(Landroid/content/Context;Ljava/lang/String;)Z\n\n"
            "    move-result p0\n\n"
            "    return p0\n"
            ".end method"
        )

    patch_method("com.miui.home.launcher.common.Utilities",
                 "isSameSignatureWhitHome(Landroid/content/Context;Ljava/lang/String;)Z", same_sig, root)


def main():
    if len(sys.argv) != 2:
        print(__doc__)
        sys.exit(2)
    root = sys.argv[1]
    try:
        apply_all(root)
    except PatchError as e:
        print("PATCH FAILED:", e, file=sys.stderr)
        sys.exit(1)
    print("all patches applied")


if __name__ == "__main__":
    main()
