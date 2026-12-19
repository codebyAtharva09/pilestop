# Who installs this, and how many people it takes

A warning only helps a driver who runs the app, so the honest question is how many drivers are needed. This page is a
calculation (`scripts/adoption_model.py`), not a measurement. We have no users and have run no pilot.

## The numbers

Two things must happen: a stopped vehicle in the pile-up runs the app (so the stop is detected), and the driver
approaching runs it too (so the warning is heard). With app share `p` and a pile of `n` stopped vehicles, a stop is
detected with probability `1 - (1-p)^n`, and about `p` of the approaching drivers can be warned.

| App share | Pile of 1 stopped | 3 | 6 | 18 | Warned of the next 100 drivers |
|---|---|---|---|---|---|
| 1% | 1% | 3% | 6% | 17% | 1 |
| 5% | 5% | 14% | 26% | 60% | 5 |
| 10% | 10% | 27% | 47% | 85% | 10 |
| 20% | 20% | 49% | 74% | 98% | 20 |
| 50% | 50% | 88% | 98% | 100% | 50 |

What this says, without softening it:

- At low share the app mostly does nothing. At 1% it warns about one driver in a hundred.
- A big pile helps detection: with 18 stopped vehicles, 5% share already catches 60% of piles. The first warning is the
  weak spot; the later cars in the chain are the ones it can still save.
- The model is optimistic. It treats every vehicle as an independent coin flip. Real app owners cluster (the same
  trucking companies, the same cities).

## Where the first users would come from

Public ideas, none of them done by us:

1. **Fleets that already track their vehicles.** One intercity bus or truck operator on one expressway gives dense
   coverage on one road with no app-store marketing. 50 buses on a 100 km stretch is a very different share from 50
   phones in all of India.
2. **Operators of the road.** Expressway operators already run control rooms and sign boards. Kohra Alert could feed a
   sign board as well as phones; that needs their agreement and is not built.
3. **One stretch first.** The corridor files already limit the app to two stretches. A pilot is one stretch, one season,
   one fleet.

## What would have to be true to scale

- Phones spoofing a position or a stop must not be able to warn others (today's limit is in "Known limits" in the README).
- The cost per active phone must stay small: see "Cost" in the README for the measured free-tier use.
- A real fog trial on a moving vehicle (not done).
