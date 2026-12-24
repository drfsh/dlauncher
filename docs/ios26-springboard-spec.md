# iOS 26.5 SpringBoard: the home screen in numbers

Source: iPhone 17 simulator, iOS 26.5 (23F77), 402 × 874 pt, light and dark.
Opening and closing apps, the bottom swipe and the app switcher have their own file:
[ios26-gesture-spec.md](ios26-gesture-spec.md).

**How the numbers were found**

- A small library (`tools/ios-spy/spy.m`, later `spy3.m`) was loaded into the simulator's SpringBoard. It
  recorded every `CAAnimation`, the settings tree of PrototypeTools (`PTDomain` → `rootSettings`), the view and
  layer tree with frames, corners and filters, and the live layers frame by frame.
- Recipes of materials come from SpringBoardHome's `.materialrecipe` files.
- What cannot be read (colours of the new glass, places of letters, some fades) was fitted to screenshots and to
  frames of a film. Then the text gives the remaining error: `rms` is in the unit of the value, or of 0..1 for
  colours, scales and opacities.

Raw data is in `docs/ios-extract/`. The constants are in `IosSpec.kt`, the glass in `LiquidGlass.kt`, the letters
in `Letters.kt` and `Label.kt`.

Springs are `(damping ratio, response in seconds)`. From mass m, stiffness k and damping c:
response = 2π / √(k/m), damping ratio = c / (2√(km)). `p` is a spring's way from 0 to 1. Lengths are points.
Where our launcher does something iOS does not do, or something that was not looked at on iOS, this text says "ours".

## 1. Springs

| What | Damping | Response | Where it came from |
|---|---|---|---|
| Folder: panel ↔ icon | 1.0 | 0.34 | `folderOpen/CloseSettings.centralAnimationSettings`, live springs |
| Folder: blur and shade behind it, 10.5 ms later | 0.782 | 0.2825 | fit, rms .01 pt of blur |
| Page snap (keeps the finger's speed) | 0.88 | 0.39 | fit to `contentOffset` of every frame, rms .4 pt |
| Icons making room while editing | 0.85 | 0.4845 | live springs; `iconEditingSettings` 0.85 / 0.67 s |
| Lifted icon while dragging, labels fading with it | 0.707 | 0.45 | live springs (UIKit's default, m1 k195 c19.75) |
| Minus badge, scale .01 → 1 | 0.9 | 0.2524 | live spring |
| Spotlight: pill ↔ field | 0.8 | 0.47 | `homeScreenPullToSearchSettings`; rms .003 open, .0006 closed |
| Spotlight: following the finger | 0.92 | 0.08 | same |
| App Library: field → list of all apps | 1.0 | 0.4698 | `libraryPullToSearchSettings` |
| App Library: page of a category | 1.0 | 0.50 | `libraryPodOpenSettings`; rms ≤ .0012 |
| App Library: icons of a category | 1.0 | 0.40 | fit, rms ≤ .003 |
| Long-press menu: size and place | 0.8 | 0.30 | fit, rms .0006 |
| Long-press menu: opacity, text, soft edge, 12.5 ms earlier | 0.804 | 0.284 | fit |
| Long-press menu: shade, coming / going | 0.8 / 0.85 | 0.32 / 0.35 | fit, rms .0003-.0022 |
| Alert | 1.0 | 0.275 | fit, rms .0004 coming, .0012 going |

## 2. Touching, wiggling, dragging

- **Icon press.** A `multiplyColor` filter of white 0.6 (40 % darker) is set the moment the finger touches; after
  the lift it goes back to 1 in .30 s, curve (.42, 0, .58, 1).
- **Where an icon takes a touch:** only on its 64 × 64 picture, not on the name (`-[SBIconView
  pointInside:withEvent:]`). The same in the dock and in folders. Ours: Spotlight's suggestions take the name too.
- **Wiggle.** Three independent loops with a random start between 0 and 1 s, there and back, curve (.36, 0, .63, 1):
  rotation ±.03 rad in .128 s, x ±.4 pt in .134 s, y ±.4 pt in .142 s.
- **Drag.** The lifted icon is scaled 1.1. While editing it lifts .1 s after the touch.
- **A folder forming under a hovering icon.** The icon below goes to opacity .5 and its name disappears; the
  folder's glass grows behind it from .8333 to 1 in .225 s, curve (.42, 0, .58, 1). Right before the folder opens it
  blinks twice: opacity .2, .1 s each way.

## 3. Places on the home screen

- **Icons** 64 × 64, corner 16.64 (.26 × size) in Apple's continuous curve; ours is a superellipse of exponent 2.9
  reaching 1.4 × the radius, which is never more than .25 pt away. Round ends (pill, buttons) are true circles.
  Along the edge lies a thin light: white 8 % at the edge, gone at 1.42 pt.
- **Grid**: columns 92.57 apart, 30.33 to the first icon; rows 100.33 apart, the first at y 90.
- **Search pill** 78 × 30, y 703.7 - 733.7. The magnifier's ring has its middle 16.2 from the left and 1.1 above
  the middle, 7.3 across; the word starts at 26.5 and is 39 wide.
- **Dock** inset 17 at the sides and the bottom, 103.33 high (y 753.7 - 857), corner 39.
- **Folder icon**: 3 × 3 small icons of 13 (corner 3.38), 16 apart, inset 9.67.

## 4. Text

San Francisco may not be shipped with an app for other devices. Ours uses Inter 4 (`res/font/inter.ttf`, variable), and
Vazirmatn for Arabic letters. Laid over pictures of the iPhone's own text:

- optical size 14 up to 13 pt, above that `round(1.18 · pt)` within 14..28;
- weight 460 for regular up to 13 pt, 415 above; medium 500, semibold 600, bold 690;
- size × .98 for regular and bold, × 1 for medium and semibold;
- letter spacing in em, straight lines in between: regular 12 pt .0202, 15 -.002, 17 -.0073, 20 -.0059; medium
  12 -.0023, 17 -.0115; semibold 14.5 -.001, 15 -.0024, 17 -.0082, 22 -.0111; bold 24 .0092, 34 .0082;
- letters at their exact places (`SUBPIXEL_TEXT_FLAG`, `LINEAR_TEXT_FLAG`), not on whole pixels.

What is left, in width of a whole word: icon names rms .26 pt (worst .56), 17 pt regular .35 (.62), 15 pt semibold
.54 (.96).

**Names under icons**: 12 pt, baseline 16.25 below the icon (16.4 below an App Library pod). Names that are too long
first move together, by up to .05 em, then they are cut. Their shadow is 5.3 pt soft, 1 pt lower, and has a dark,
strong shade of the wallpaper's own colour. With the wallpaper's brightness L, each colour channel c loses

```
a·(.76 + 1.45·(L - c))          a = clamp(2.05·(L - .41), 0, 1)
```

so there is none over a dark wallpaper, and none on Spotlight's plate.

## 5. Glass

iOS 26 draws its glass with a filter called `glassBackground` and a highlight layer. Ours is one shader (`SHAPE` and
`STUFF` in `LiquidGlass.kt`) that does the same three things.

**A lens at the edge.** What lies behind is pulled towards the outside, more the closer to the edge. With `t` = the
distance from the edge:

```
pull(t) = amount·(1 - sqrt(1 - (1 - t/height)²))          for t < height
```

| Glass | height | amount |
|---|---|---|
| Folder icon, open folder, dock, pods, menu, alert | 20 | 60 |
| Search pill, "Edit", "Done" | 3.81 | 12.6 |
| App Library's field | 17.28 | 48 |
| Spotlight's field | - | none |

**A colour.** `gain·c + luma·L(c) + add` of what lies behind, blurred by 2 pt (dock 5.2, App Library see there).
iOS's `inputBlurRadius` 1 is a blur of 2 pt here.

| Glass | light | dark |
|---|---|---|
| Folder icon, open folder, pods, App Library's field | 1.04, 0, .075 | the same |
| Dock | .919, -.193, .179 | .926, -.160, .065 |
| Search pill, "Edit", "Done" | .915, -.198, .183 | .935, -.141, .063 |
| Spotlight's field | .588, -.412, .144 | .595, -.380, .119 |
| Menu, alert | section 9 | section 9 |

**A bright rim**, 1 pt wide. Its colour is a 3 × 3 matrix times the glass's own colour plus a light (`CLEAR_LIGHT`,
`CLEAR_DARK`, `BAR_RIM_*`), its strength `(1 - .71·t)·w`. `w` depends on the direction n the edge looks to:

- search pill `|n.x|`; folders and dock from the top right and the bottom left;
- "Edit" and "Done" from the top left and the bottom right, `min(1, .85·|n.x + n.y|)`;
- Spotlight's field .83 all around.

Compared with screenshots the flat parts agree to 1 or 2 of 255, corners over a colourful picture to 1 - 4 %.

**Without shaders** (Android 12) ours is a plain surface: the wallpaper blurred by 6 pt, saturation 1.25, brightness
+.03. When nobody can read the wallpaper, only a tint is left.

## 6. Folder

- The panel is 305.67 × 353, corner 38, inset 28.33, 3 columns at the home screen's pitch, exactly in the middle of
  the screen. Its title: 24 pt bold, 7.7 above the panel.
- **Opening** is one spring, p on (1.0, .34). The panel's rectangle goes in a straight line from the icon's to its own.
  *Inside* the panel, in the panel's own measure, each small icon goes in a straight line from the mini grid to its
  place. On the screen an icon's way is the product of both.
- **From the closed look to the open one** (corner, glass, names of the icons): ease (.25, .1, .25, 1) in .125 s;
  back along the recorded table `FOLDER_CLOSE_FADE`, 0 to 1 in about .3 s.
- **Behind it** blur `.9 + 8.1·v` pt and grey .157 at 25 %·v, with v on (.782, .2825), starting 10.5 ms later.
  Below a radius of about 1 pt the iPhone shows no blur at all: when a folder closes, its home screen is quite sharp
  from .18 s on, although the recorded radius stays between .74 and .90 until .55 s. Ours fades the blurred picture out
  between 1.8 and .92 pt (`BLUR_SEEN`).
- **Without the blur** the panel lies right on the wallpaper, as the closed icon's glass does. Names and the other icons
  are over it, not behind it. In the dock it lies on that one's glass.
- The title fades in with ease-in in .3 s after .1 s, and out with ease-out in .2 s.
- The folder's name on the home screen stays; only the icon's picture is gone while the folder is open.
- Checked against films, frame by frame: progress rms .0010 opening, .0012 closing.

## 7. App Library

Everything has the same colour formulas in light and dark. Behind the page is the wallpaper alone, blurred by 9 pt,
saturation 1.1, brightness -.022.

**At rest**: field 350 × 48 at (26, 90), its text 20 pt regular in the middle together with the magnifier. Pods are
squares of 164.33 at x 26.33 and 211.33, the first at y 170, 200.67 apart, corner 27.94. In a pod: icons of 64, 12 from
the edges, the second 88 from the first edge; in the fourth place a grid of small ones, inset 3, size 26, 32 apart. Pods
scroll under the field, blurred by about 2.5 pt just above it.

**List of all apps** (tap on the field), p on (1.0, .4698): the field becomes 281 wide, glyph and text move 91.5 to the
left, "Cancel" (17 pt) comes to x 323 - 376. The pods behind it: blur 29.5, brightness × .75 - .025. Rows of 72 from
y 162, icon 48 at x 26, name 17 pt at x 90.3, a line of 1 pt from 90 to 371.3 at about 13 %. Letters of the index: 11 pt
semibold, middle at x 394.6, from y 183.7, 13.8 apart.

**A category** (tap on the small grid): title 34 pt bold at x 30, baseline y 225.3; four columns, first row y 271.33,
100.33 apart, in the order of the alphabet.

- The page grows out of the small grid, p on (1.0, .50), scale 26/64 → 1, moved by `T0·(1 - p)`. (rms .0002 - .002)
- Its icons have their own spring (1.0, .40), those furthest from the middle up to .05 s earlier. The four of the
  small grid fly from there and change over in .2 s ease-in; all others start in the middle at scale .1.
- Pods and field step back to scale `1 - .2·p`; opacity 1 → 0 ease-in in .2 s; closing 0 → 1 ease-in in .2 s after .1 s.
- Title: in ease-in .3 s after .1 s, out ease-out .2 s. Closing, all zooms start .025 s after the fades.

## 8. Spotlight

**Behind it** neither black nor a zoom, but: mix the colour with a grey `bezier(L)`, raise the saturation, blur by 29.5.

| | share of grey | curve | saturation |
|---|---|---|---|
| light | .47 | 0, .13, .13, 0 | 1.35 |
| dark | .57 | -.1, .03, .03, -.1 | 1.45 |

**Suggestions**: plate x 16 - 386, y 98 - 212, corner 30, colour `.956·c + .119` light, `.966·c + .111` dark, no rim.
Icons from x 32.3, y 114.3; a second row 94 lower. Heading 15 pt semibold at x 16.7, baseline y 88.7; "Show More" and
"Show Less" end at x 385.7.

**Results**: the same plate as "Top Hit"; "Suggestions" with its baseline 37.5 below the plate, a line at 48, the row
for the web with its middle at 77 (icon 26, text at x 57.3, arrow 12.3, 9.9 from the right end).

**Field** 386 × 48, 9 above the iPhone's keyboard (ours 8 above Android's): magnifier 21.6 from the left, text at 41.7,
microphone 18 with its middle 27.7 from the right, a disc of 17 to clear it, and what would open as a chip behind the
typed text ("maps — Open").

**Opening by a tap**: pill → field on (.8, .47); the background is fully there after .045 s; the content comes down
24 pt and fades in, ease-out .2 s after .12 s; the word in the pill is gone after .11 s.
**Closing**: the same spring back; content gone in .09 s after .02 s; the background on the spring, .016 s later.
(rms .003 opening, .0006 closing, background .0047)

**Opening by a pull**: it counts from 75 pt. The background is complete after 75 % of 150 pt, results fade in from 10 %.
The pill stretches up to 1.2 × 1.23 and rises up to 75 pt.

## 9. Long-press menu

**Until it is there** (seconds after the touch): the icon goes to 60 % brightness at once and grows by the table `HOLD`
(1 at .20 … 1.24 at .86). From .43 on it is a long press: the brightness comes back in .3 s, and the menu opens at .86,
or as soon as the finger lifts. Ours: a finger that lifts before .43 has tapped.

**Around it**: no blur. Everything becomes `.79·c + (.018, .0172, .0346)`, the same in light and dark (rms .0011),
the name of the pressed icon too, but not the status bar. The lifted icon stands above the menu at full brightness,
scale 1.151, with a shadow: black 30 %, 20 pt soft.

**The menu**: 250 wide, 8 away from the lifted icon, their left edges in one line, or the right ones when there is no
room. Height 42 per row + 20. Without room below it opens above, with its rows the other way round. No lines between
rows. Text 17 pt at x 64, baseline 6.05 below the row's middle; glyphs about 13 - 17 pt large around x 40. Ink
(7, 8, 10) light, (245, 247, 248) dark; red (233, 46, 53) light, (255, 87, 97) dark. A folder's rows: Rename, Edit
Home Screen, Remove Folder.

**Its glass** has corner 30.7, the lens and the rim of section 5, and this colour, where c is the shaded screen blurred
by 6 pt and D the same blurred by 160 pt:

```
a·c + l·L(c) + k + s·(D - L(D)) + t·L(D)
light  a .376  l -.134  k .727  s .397  t .019      rms .0026
dark   a .363  l -.200  k .058  s .378  t .220      rms .0029
```

Its shadow lies 8 lower with opacity `.25·Φ(-d/16)`, and pulls the colours towards `.63·(L + 1.9·(c - L))` in light and
`.47·c` in dark.

**Opening**: p on (.8, .30) from a 64 × 64 piece over the icon at scale .4 to the menu; opacity from .02 and the rows'
opacity from 0 with their blur from 4 pt on (.804, .284), 12.5 ms earlier; the shade on (.8, .32). **Closing**: the same
backwards, the shade on (.85, .35).

**A pressed row** gets a capsule of 230 × 42, black 11 %. Ours: white 14 % in dark mode, not looked at on the iPhone.
Not copied: the whole glass gets about 6 of 255 lighter meanwhile.

## 10. Alert ("Remove App?")

- 320 wide, corner 34, in the middle between the bars. Text on the left: title 17 pt semibold at (30, 22), message 15 pt
  regular from y 49.7, 20 per line. Below it buttons of 288 × 48, 8 apart, 16 from the edges, their text 17 pt medium
  in the middle. One title line, two of message and two buttons make 228.
- Title black, or white 95 %; message black 55 %, or white 60 %; buttons black 12 %, or white 11 %; red as in the menu.
- Over everything else lies black, 20 % in light and 48 % in dark mode. On the iPhone also over the status bar.
- The glass is the menu's (rms .0024 light, .0060 dark).
- It comes in from scale 1.2 while it fades in, on (1.0, .275), about .09 s after the lift, while the menu is still
  closing. It goes by fading alone.
- While a button is held its fill is about half as strong and the card 1.012 times as large.
- Not looked at on the iPhone: the red "Delete App" alert.

## 11. Edit mode, the pill and its dots

- **Minus badge**: circle of 26 at (-10, -10); its colour is the folder material (section 12) with 42 % white over it
  (rms 5.3 - 5.7 of 255 light, 2.9 dark); the sign 12.4 × 1.76. Folders have none. It starts .01 s after the rest.
- **"Edit" and "Done"**: 66 × 28 at y 19, 39 from the sides, 15.3 pt semibold; opacity 0 → 1 and scale .01 → 1 in
  .2 s, ease-in-out.
- **Page dots** in the pill's own 78 × 30: 6.35 wide, 14 apart, the others at 45 %. On a new page its dot is white at
  once, the old one fades in .25 s ease-out. Ours: more than three pages make the pill wider, 50 + 14·(n - 1).
- **Word ↔ dots**: out in .083 s; the dots come in .15 s ease-out, the word as `1 - e^(-8.2·t)`; both scale .98 → 1.
  The word comes back .75 s after "Done" and about .85 s after the finger has left a page swipe (ours: .35 s after the
  pages stopped).
- Ours: a new empty page appears only while an icon is dragged to the edge. The iPhone adds one for all of edit mode.

## 12. The old material recipes

From the `.materialrecipe` files (blur is a gaussian sigma in points). iOS 26 itself now draws these places with the
glass of section 5. Of these recipes ours uses only the folder icon's, for the minus badge.

| Material | Blur | Saturation | Brightness | Luminance curve (amount) |
|---|---|---|---|---|
| Dock, light | 30 | 1.8 | +0.08 | 0.3, 0.5, 1, 0.77 (0.5) |
| Dock, dark | 30 | 1.6 | 0 | 0.29, −0.2, 0.375, 0.65 (0.5) |
| Folder icon, light | 30 | 1.8 | +0.12 | 0.3, 0.5, 1, 0.77 (0.5) |
| Folder icon, dark | 30 | 1.6 | −0.02 | 0.29, −0.2, 0.375, 0.65 (0.5) |
| Open folder, light | 30 | 1.9 | +0.12 | 0.3, 0.5, 1, 0.65 (0.5) |
| Open folder, dark | 35 | 1.6 | −0.02 | as the folder icon |

## 13. Known differences

- The letters (section 4), and the thin dark line iOS draws along the upper edge of letters over a bright wallpaper.
- Alerts cannot shade the status bar.
- The launcher's own words are English and everything runs from left to right in every language. An iPhone in Persian
  turns the whole home screen around. Names of apps follow the phone's language.
- The menu of an app has a row "App Info", which iOS does not have.
- Not built: widgets, counters on icons, the Today View, dark and tinted icons.
- The keyboard is Android's own, with its own look.
