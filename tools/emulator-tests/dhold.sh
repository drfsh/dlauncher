# hold: drag up, rest with a slight tremble, lift
hold() { input motionevent DOWN 540 2392; for y in 2340 2280 2200 2110 2010 1910 1820 1750 1700 1670 1655; do input motionevent MOVE 542 $y; done
for i in 1 2 3; do input motionevent MOVE 543 1651; input motionevent MOVE 542 1650; done; input motionevent UP 542 1650; }
hold
