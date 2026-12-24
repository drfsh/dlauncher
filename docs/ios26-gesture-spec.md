# iOS 26.5: opening, closing, the bottom swipe and the app switcher

Read from SpringBoard itself (iOS 26.5 simulator, iPhone 17, 402 × 874 pt): the machine code of its
"switcher modifiers", its settings, and per-frame recordings of the live layers. `W = 402`, `H = 874`,
springs are `(damping ratio, response in seconds)`, `clamp01(x)` keeps x between 0 and 1 and
`rubber(x, r) = (1 - 1/(.55·x/r + 1))·r`.

`IosMotion.kt` holds the same formulas in Kotlin, without any Android class, and `tools/gesture-check`
runs the recorded fingers through that very file and compares the result with the recordings. Where our
launcher does something iOS does not do, this text says "ours".

## 1. The app card between full screen and icon

`b` is the layout progress: 0 = full screen, 1 = icon.

```
a = 64/402        k = 1 - (1-a)·b              container width / W
hb = H - (H-W)·b                               content height, 874 -> 402, top aligned and cropped
m = a/.4 = .398   A = (1-(1-m)·b) / k
q = iconLeft/W    d = (iconLeft - W/2)/W
```

The picture is bent by a mesh with three rows (`SBSwitcherGenieEffectView`). Each row has its own spring:
same damping as the layout, response × rowFactor.

```
g  = clamp((iconCentreY - H/2)/(H/2), -1, 1);  g < 0: g *= .75
g' = closing ? g : -g
e(v) = g < 0 ? 1 - sqrt(1-v) : sqrt(v)          v = 0 top, .5 middle, 1 bottom
rowFactor(v) = 1 + .5·g' - e(v)·g'
P.x(u,v) = u + .6·(q-u)·p(v)    P.y(v) = v + .6·(.5-v)·p(v)    centre x C = .5 + .6·d·p(.5)
to.x = C + (P.x-C)·A - .4·d·(A-1)               to.y = .5 + (P.y-.5)·A
screen x = container.x + container.w·to.x       screen y = container.y + container.h·to.y
```

Checked against 609 logged meshes: rms .01-.08 pt in x, .04-.12 pt in y. Between the rows the edge may be
taken as straight (the largest possible difference to a smooth curve is .56 pt). The odd trapezoid shapes
in a film of an opening are this mesh, not a mistake.

* **Opening:** container centre = lerp(screen centre, icon centre, b), layout and rows (1, .24).
  Corner (in card units, 402 wide): (1, .24) from 104.5 towards 201 (= W/2) for .015 s, then to 62; this
  moment varies in iOS itself.
* **Icon picture on the card** with `ease = cubic-bezier(.25, .1, .25, 1)`:
  opening and dragging `1 - ease((.85-b)/.45)`, closing `1 - ease((.75-b)/.35)`.
  It is a square of the card's width at the top; its background fills the rest.
* **The picture gives way to the app** (`SBCrossfadeView`; logged, and filmed with an app that started from nothing):
  the picture stays opaque until the app has drawn itself, 1.85 s after the tap in that film, however long the
  card has been there. Then it fades out within .35 s along `ease`. For an app that was still running view, curve
  and time are the same; it began .57 s after the card had started, when the card had been in its place for .16 s.
  Ours: the same .35 s for an app that starts from nothing. One that was running looks like its picture, so there
  is nothing to see; ours lets go as soon as the card has arrived, within .13 s.
* **Behind it:** home scale 1 → .88 (.88, .7), opacity → .95 (1, .23), blur 0 → 20 (.776, .574),
  dim 0 → .5 (1, .314), wallpaper 1. The blur is 7 ms ahead of the card.
* **Status bar:** the card carries the app's own one. The one of the home screen fades with ease-in-out in
  .35 s: out from 12 ms before the opening, in from 72 ms after the lift.

## 2. The finger

### Speed (`SBTouchHistory`)

Samples less than 1 ms apart are dropped. Going back from the newest sample until one is at least `D` old
gives `k` samples; the speed is the plain mean of the last `min(k, n-1)` speeds between neighbouring
samples. "Now" is the clock minus the delay the last touch had. Two values of `D` are used: 1/24 s for all
decisions and .25 s ("average") for the slow-down. The lift counts as one more sample.

Ours: Android is silent while a finger rests, an iPhone goes on reporting it. After .05 s without a sample
`Judge` adds resting samples, one per frame; a lift within .1 s of the last real sample forgets them again.

### Begin

The gesture begins with the first event at which the finger is at least 5 pt away from the touch. Of the way
so far this is lost and never counts anywhere: sideways all of it; upwards exactly 5 pt when this event's own
vertical step was 5 pt or more, otherwise all of it. `tx`, `ty` below are the way without the lost part (up
is negative). Only "10 mm up" looks at the place on the glass itself.

### The card under the finger

```
linear = 1 + ty/(.7·H)
s  = linear > 1 ? 1 + rubber(linear - 1, .05) : linear ≥ .4 ? linear : .4 - rubber(.4 - linear, .4)
cy = H/2 + ty·(1 - .5/.7)
cx = W/2 + off + (1-s)·(x0 - W/2)               x0 = the finger's x when the gesture BEGAN
```

`off` is `tx`, but as long as the neighbours have not come in once, a finger that flies up takes the cards
less far sideways (`_updateFrameOffsetForXRubberbandingForTranslation:`):
`off += Δtx·(1 - .7·clamp01(-vy/6000))`.

The card follows with (.577, .145), and every new place of the finger adds `.008 s · ω² · Δtarget` to its
speed. The very first step is taken at once. All of this happens once per frame, one frame late.
Corner 62.

Behind the card, first step at once, then on their own springs: blur `20·max(.5, s)` (.776, .574), dim
`.5·max(.4, s)` (1, .314), home opacity `1 - .05·linear` (1, .23), home scale .88, wallpaper 1.

### What is worked out for every touch event

1. Count the event (the begin is number 1). Speeds over 1/24 s.
2. If `-ty > far`: slow-down = no, last average = 0.
3. Average speed over .25 s. If this is at least the 5th event, its time is new, the finger is 10 mm up and
   there was no slow-down yet: `(average - last average)/(time since the last event) > 2000 pt/s²` means
   **slow-down**.
4. Destination (section 4), then the threshold for "home": with a slow-down -134 mm/s; else, when the
   destination is the switcher and both speeds are below 27 mm/s, 20 % of the way towards -134; else 1/7 of
   the way towards -51. Then the destination once more.

At the begin only the first average and the destination are worked out.

### And for every frame of the screen

* Destination "stay" or "home": the holding time goes to 0. Destination "switcher" with both speeds below
  3.33 mm/s: it grows by the frame.
* When the neighbours are not in and there is a slow-down or more than .1 s of holding time, everything is
  worked out once more with the same time stamp.

## 3. The neighbour cards

**They are in** when (they were in already, or slow-down, or holding time > .1 s, or the destination is a
neighbour, or `|tx| > 24/s` while the destination is not "home") **and not** `-ty > far`. After a slow-down
they come at once, even while the destination is still "home". Beyond `far` they fly out again and return
only after a new pause.

```
far = .6·H                                      before they were in for the first time
      clamp(100 - pausedTy, .4·H, .8·H)         after it; 50 less while they are out
pausedTy = ty at the moment they came in last
```

**Knock** (haptic): when they come in, unless the card is "flat" or `|vx| ≥ 208 mm/s`; otherwise as soon as
the destination is the switcher with both speeds below 51 mm/s. Once, until they go out.

**Flat** means `(1-s)·402 < 18`: then they simply stand beside the front card, without any way in.

**Their places.** Beside the card: centre `cx ∓ 426·s`, further ones 426·s each. Height and size are not
quite those of the front card but have a softer rubber band:

```
y0 = 100 - far     y1 = min(pausedTy, y0)       for ty < y1:
range = far + y1   n = clamp01((y1 - ty)/range)
soft = y1 - .25·range·(1 - (2n - 1)²)           used instead of ty, blended back to ty by |tx|/(W/4)
```

Out of sight: size `z = max(.8, s)`, centre `-225·z` and `402 + 225·z`, height H/2, without `tx`.
When they come in for the first time, x starts at the out place plus `tx`, height and size are right from the
start. Later they start from the out place with all their springs.

**Their springs.** Damping .845, response from .3 down to .145 by `1 - (1-p)·(1 - |tx|/402)`, where `p` runs
from 0 to 1 on (.845, .531) since they came in. Going out .3. When `p` has settled they follow like the front
card. In a sideways switch all cards stay in one line, 426·s apart.

| After the lift | Neighbours |
|---|---|
| back to the app | (.845, .478) to the out place at size 1 |
| home | (.845, .41) to the out place at size 1, opacity to 0 with (1, .284) |
| sideways | with the front card (.845, .531) |
| switcher | (.94, .531) into the deck; older ones start from the row at `-z·(W/2+24) - (k-1)·z·(W+24)` |

## 4. Where a gesture ends

Thresholds are millimetres and mm/s (6.04 pt per mm on the iPhone 17; ours uses the real density of the
glass). `thrHome` is the moving threshold of section 2; it starts at -51.

```
1 vy < min(thrHome, -204)                          HOME
2 vy < thrHome and vy < -.5·|vx|                   HOME
3 -ty > far                                        HOME
4 |vx| > 208 and |vy| < .5·|vx|                    beside when near the bottom (21 mm) or |ty| < 9, else SWITCHER
5 |tx| > 17 and |ty| < 9                           beside
6 |vx|, |vy| < |thrHome|                           SWITCHER
7 vy > |thrHome| and |tx| < 17 and |vx| ≤ |vy|     back to the app
8 vy > 51 or |ty| < 21: |tx| < 10 ? back : beside; otherwise SWITCHER
HOME and SWITCHER need the finger to be 10 mm up, otherwise back to the app
```

"Beside" goes to the older app when the finger moves right and to the newer one when it moves left; a finger
that has turned back by a quarter of the screen means staying.

### Into the icon

```
p = (iconCentreY - 102)/(H - 102)
layout, corner, rows:  1.1,              .8·lerp(.425, .375, p)·(1 - .3·clamp01((-vy-3000)/2000))
centre x, y:           lerp(.8, .86, p), .8·lerp(.45, .55, p)·(1 + .2·clamp01((|vx|-1000)/3000))
scale:                 .84,              .44
```

The card keeps its own speed. Only for very short flicks (|scale speed / (1.4·vy/H)| < .15) the speed is set:
scale 1.4·vy/H (± 10 at most), y .3·vy, x vx. Corner: towards 201 for .13 s, then to 104.5 (= .26·W).
Behind it everything goes back from the lift on: home scale (.88, .7), opacity (1, .23), blur (.776, .574, not
below 0), dim (1, .314).

### Elsewhere

* Back to the app: (.845, .478), keeping the speed.
* Into the switcher: (.94, .531), keeping the speed.
* Beside: the new card with (.845, .531).

### The order of the apps after "beside"

Read from `SBFluidSwitcherLayoutContext` and the settings `secondsToResetSwitcherListAfterTransition = 5` and
`resetSwitcherListAfterAppInteraction = 1`. A swipe along the edge changes nothing in the list, so several of them walk
through it and back. The app in front moves to the front of the list

* at the start of the next gesture, if the last transition was completed more than 5 s ago or the finger has
  touched that app since;
* at once, when it was opened by its icon;
* on the way home: the app that was left is the first one then.

Ours does the same (`EdgeService.kept`, `putRight`): 5 s after the card has given way to the app, at a touch outside the
strip, and at home. The touch arrives as `ACTION_OUTSIDE`, which says that there was one and nothing about it.

An app can be left while it is still starting. Its window then comes after that of the next one, below it: `EdgeService.late`
is not taken for the app in front for 4 s.

## 5. A gesture that begins on the home screen

There is no card under the finger, but the neighbours stand as if there were one (`Pull(home = true)`):

```
linear = 1 + ty/(.51·H)
s   = linear > .88 ? .88 + rubber(linear - .88, .06) : linear ≥ .7 ? linear : .7 - rubber(.7 - linear, .15)
      (above 1 first 1 + rubber(linear - 1, .05); at rest s = .9114)
cx  = W/2 + off        cy = H/2 + (.01/.51)·ty         other cards at cx - k·426·s, same height and size
```

* While they are out, a finger moving left of where it began takes the origin along: `tx` counts from the
  place furthest left.
* They come in under the usual conditions and only when the finger is 10 mm up or `tx ≥ 24`. They are never
  flat and `far` is infinite. The first one starts at -205.
* **The home screen itself shrinks with the finger:** `1 - rubber(-ty/(H/2), .145)`, at most 1.1 the other
  way. First step at once, then (.86, .15); after the lift, which takes effect one frame (16 ms) later than the
  moves, back to 1 with (.88, .7). The same holds for an open folder or an open Spotlight, which shrink as a
  whole; the wallpaper does not. Checked frame by frame: rms .0005.
* Only when the cards come in: home opacity .6 (1, .23), blur 12 (.776, .574), dim .25 (1, .314), wallpaper 1.1.
  The status bar stays until the lift.
* Lift, switcher: the newest card goes to the **middle** (`P = 0` below), not to the right as from an app.
* **No app to show:** nothing comes in while the finger pulls. At the lift the switcher opens all the same (home
  screen to .95, opacity .6, blur, dim .25, wallpaper) and closes by itself after .2 s
  (`SBFluidSwitcherAnimationSettings.emptySwitcherDismissDelay`); there is no message. The status bar goes in .2 s
  and comes back in .8 s. Compared frame by frame with ours: the same curves; the simulator stood still for about
  60 ms in the middle. SpringBoard also has a vibration for this case, which was not looked at.
* Lift, older (along the edge to the right): the last app opens, (.845, .531) from .911 to 1.
* Lift, home: back to rest; an open folder or Spotlight closes, another page goes to the first one.

On the iPhone simulator these flights begin about a tenth of a second after the lift, ours at once.
Not looked at on the iPhone: pulling while the App Library is open (ours treats it like the home screen).

## 6. The app switcher (`SBDeckSwitcherModifier`)

`n` cards, newest first (`i = 0`), scroll offset `o` in points, `P = (n-1) - o/W` the position of the newest
card, `p = P - i`:

```
depth = ln((W·(1-.7)/2 + 28)/W)/8.5 + .123·p
k     = 1 + .12·depth             scale = .7·k
D     = W·exp(8.5·depth) - 28     left edge = W/2 + k·(D - W/2)       centre y = H/2 - 8.67
card opacity       1 - clamp01(8·(-depth - .41))                       (i > 0)
black on the card      clamp01(-depth - .152)                          (i > 0)
wallpaper on the card  clamp01(1.3·(-depth - .152))                    (i > 0), over the black
icon and title     1 - clamp01(4.5·(-depth - .285))
title              (1 - clamp01(8.12·(-depth - .1415)))·clamp01(40·(-depth - .023))
```

Checked against ten measured positions: at most .6 pt off, mostly .1.

* That wallpaper is blurred by 30 pt, stays aligned with the screen, and has the colours
  `.908·c - .56·luma + .341`, the same in light and dark (rms .9 of 255 light, 2.8 dark).
* Header 60 pt high, scaled by 1/.7 inside the card: icon 26 at (24, 8), title 15 pt semibold at (58, 12).
* Shadow black .18, radius 30, no offset. Corner 62. No status bar in the picture.
* From an app the switcher starts with the current app at p = 1.277 (two apps: 1; one app: 0), from the home
  screen at p = 0.
* Home behind it: scale .95, opacity .6, blur 12, dim .25, wallpaper 1.1.
* Tapping a card: all cards go to a row at scale 1, 426 pt apart, (.954, .388).
* Tapping beside: the cards leave to the left by 421 pt, (1, .378), and the home screen comes back.
* Throwing a card away: the others take its place in about .6 s. The curve of this closing gap was only looked
  at in films, not read from the code.
* The Home key in the open switcher opens the last app, not the home screen.

### Dragging and throwing the row (read from SpringBoard, checked against its own numbers)

Code: `DeckRow` and `DeckShape` in `IosMotion.kt`. Positions `p` are cards; one card is 402 pt of scroll offset.

- The finger moves an ordinary scroll view (the 10 pt before the pan starts are lost; rubber band
  `1 - 1/(.55 q + 1)` beyond the ends). The held card's left edge moves by the scroll view's way, its depth
  follows from there; the perspective factor `k` is left out on the way back, so a card slips by about a point.
  A newer card that runs under the finger takes over.
- Speed: row movement between two touches at least 9 ms apart, ignored when it goes against the finger's own;
  at the lift `v = .75 · the one before the last + .25 · the last` (exact in all 12 recorded throws).
- The throw would run out at `free = p + .14186 s · v` (.993 per ms). It ends at the **nearest rest place that
  lies ahead in the direction of the movement** (`1.277 + i`), never at one behind; without speed at the nearest
  one. Nothing ahead going to the newest card: 0. Beyond the oldest: the end.
- If `free` itself lies beyond an end, the row runs over it at full speed and comes back on a critically damped
  spring of 12.9 rad/s. Let go outside: `x' = v - 10 x`, spring of 10 rad/s.
- Our formula against iOS's offsets: within 1 pt of 402 going to older cards, 3.4 pt going back, 39 pt in one
  very fast flick.
- Ours: a finger that has rested for 50 ms throws nothing (the simulator kept the old speed there).

## 7. Coming back from an app

* Opened from the App Library's list: the list is closed, the pods are there. Opened from a category: the
  category is still open. Home closes the category, Home again goes to the last page, Home again to the first.

## 8. What Android adds to the problem

* Every gesture lives in a second process (`:gesture`): an accessibility service with thin strips at the screen's
  edges and one full window, `Stage`, that draws the pictures of the apps. So a busy launcher or app cannot
  disturb the motion.
* Android itself animates a whole task for about half a second when an app starts, and no option turns that
  off for a task that is already running. `ActivityOptions.makeScaleUpAnimation` with the full screen as its
  start is honoured in every case and shows nothing: that is `Edge.still`, used for every start under the stage.
* **The empty window of a starting app.** Android covers an app that starts from nothing with a window in one colour and
  fades that out once the app has drawn itself. Without care one sees picture → pale → app. The stage therefore keeps its
  picture until that window is gone: .35 s after the app's own window has been reported (filmed on the emulator), .15 s on
  HyperOS (`Stage.SPLASH_ENDS`; an estimate from one film of the phone, not checked since). An event of the accessibility service tells the two apart, not the list of windows: the class
  of the empty one is `android.widget.FrameLayout`, that of an activity bears its own name. Either can come first.
* **Changes of windows cost 10-40 ms** in the system, on the phone 30-100 ms, and so does every other question to
  the system while an app starts. The strips at the sides, which come and go with the apps, therefore live on a
  thread of their own (`EdgeService.system`), which also asks for the list of windows; the thread that moves the
  cards waits for nothing. Changes of the stage itself wait until the card has landed.
* **The processor belongs to the app in front.** A service gets less of it, and just while an app starts with all
  it has, a card has to fly. The two threads that draw the cards run at `THREAD_PRIORITY_AUDIO`
  (`EdgeService.hurry`); they need 2-4 ms of every 8.
* **The graphics chip of a phone** is not that of a computer: what is behind the cards is blurred from copies of half
  the size, a blurred picture that would come out the same is kept (`Backdrop.moved`), of a card in the switcher
  only the part is drawn that no newer card hides (`Stage.hidden`), and cards that are not bent have a shorter
  program (`CardPaint.FLAT`; the same picture within 1-3 of 255).
* **Glass and blur over the home screen** (folder, search, menu, alert) were one effect on the whole screen: 10-15 ms of
  the phone's graphics chip for every picture, and 120 pictures a second leave 8.3 ms. `Soft` works the blurred picture out
  from half the width and height (from 2 px of blur) or a quarter (from 12 px), with the blur corrected for
  what the shrinking adds, and lets the shaders run only over the pieces where there is glass. Compared with the
  old way the largest difference was 4-8 of 255.
* **The first opening** used to stumble (16 missing programs of the graphics driver, 116 ms). The driver builds a
  program for each kind of drawing when it first meets it: for every width of the blur and both its directions,
  for smooth edges, holes, transparent layers, missing pictures. Programs for a layer are not those for the
  window itself, so drawing something nearly transparent beforehand does not help. Therefore both processes go
  through all of it right after they start: the stage in its real window whose alpha is 0 (`Stage.rehearse`), the
  launcher below its opaque wallpaper (`Rehearsal`). It takes about two seconds, is invisible, and rests while a
  finger is down. To see such programs in a trace, use the atrace category `view`. Android keeps finished programs
  in a file, so this matters most right after an installation. A layer lives in a texture whose sides are multiples
  of 64; one that fills it to the edge needs a program of its own, which is why `Soft.around` avoids such sizes.
* **The signs in the status bar** of a card are taken from a picture of the bar and turned dark or white to suit the app.
  Android draws dark ones weaker than white ones, and every maker chooses the strengths: they are read from the
  resources of `com.android.systemui` (`dark_mode_icon_color_single_tone`, `light_mode_icon_color_single_tone`; on the phone 75 %
  and 90 %). Otherwise the clock changes its colour when the card gives way to the app.
* **A busy phone answers late.** When an app was ended a moment before, the stage needed 200 ms to answer the
  launcher. It gets 400 ms, then the app starts without the zoom.
* **Back after a sideways switch** must lead home, not to the app before: starts from the stage carry
  `FLAG_ACTIVITY_TASK_ON_HOME`.
* **A cut line:** when the service is switched off and on in the middle of an app update, Android binds it twice
  and the second connection cuts the good one: the strips still work, but there are no window events and no
  screenshots any more (`getServiceInfo() == null`). `EdgeService` notices, and the launcher takes the service off
  the phone's list and puts it back (needs the one permission, takes 3-4 s in all).

## 9. Checked, and how to check again

`tools/gesture-check/run.sh` replays 10 recordings of the simulator with 361 touch events through `IosMotion.kt`:

| | result |
|---|---|
| way of the finger that counts | within .034 pt |
| slow-down | 1 of 361 different (`start1`) |
| destination | 1 of 361 different (`start2`) |
| the four newest recordings alone (221 events) | none different |
| size of the home screen while the finger pulls | rms .0005 |
| gap between the cards in a sideways switch, from films, per frame | 1-3 pt different |

The other numbers it prints ("card beside", "card over it", sizes after the lift) are hints, not results: they also
count the frames of a fast flight, where half a frame of delay is many points, and flights the simulator starts late.
At rest a neighbour is less than 1 pt off.

**A finger for a comparison must report all the time.** A pause in a scripted touch gives the simulator no samples at
all, a real iPhone's glass goes on reporting. With a silent rest at the start our neighbour card seemed to come 130-150 ms
later than the iPhone's; with a sample every 17 ms (going back and forth by 2 pixels) both come within one frame.
