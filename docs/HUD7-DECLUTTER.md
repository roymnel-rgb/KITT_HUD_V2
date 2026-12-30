# KITT HUD 7 notes

- ECONOMY is one-tap: glance cards (last fill-up net after Upside, MPG,
  cost/mile, last 30 days, Upside earned) plus one big RECORD FILL-UP button.
  The record sheet prefills gallons from OBD refuel detection / fuel level and
  remembers price + Upside rate from the last fill-up; any two of gallons,
  price and total paid derives the third. Ledger and price tracker are
  collapsed under HISTORY.
- Analogue DRIVE layout is unchanged from Roy's reference photo (5-dial
  Porsche cluster, centre MFD, gear column P/R/N/D + 6-1). Only change:
  Orbitron font at original text sizes.

- Roy, 2026-12-30: analogue text stays at original sizes (bigger = clutter); Orbitron kept.
- Roy, 2026-12-30 (analogue tweaks): side-dial needles/markings moved to the
  visible outer crescents — rest near the bottom, sweep up to the top
  (left clockwise, right counter-clockwise). Gear from SAE PID 01A4
  (Transmission Actual Gear, bitmap-gated via 0160/0180/01A0 chain, medium
  tier polling): P/R/N/D selector with highlight only when certain (gears
  2-10 = D; 0 = park/neutral and 1 = possibly reverse highlight nothing),
  actual gear 1-10 below the selector, "--" when unknown/stale. Decorative
  6-1 column removed. Ford Mode-22 gear PID (221E12, TCM header 7E1) not
  used: it would need ELM header switching outside the strict Mode-01 design.
- CI check for analogue side-dial/gear change.
- CI rerun (previous run failed; checking for flaky test).
