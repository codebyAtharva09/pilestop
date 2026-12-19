"""How many people must carry the app before it helps? A plain calculation, not a measurement.

Two things have to happen for a warning to reach a driver:
  1. DETECTION: at least one stopped vehicle in the pile-up runs the app (or the driver presses SOS).
  2. RECEIVING: the driver approaching runs the app too.
With app share p among vehicles, a pile of n stopped vehicles is detected with probability 1 - (1-p)^n,
and p of the approaching vehicles can be warned. Assumes vehicles carry the app independently, which is optimistic:
it ignores that equipped phones may be in the same few fleets.
Run: python scripts/adoption_model.py
"""


def detect_probability(p: float, stopped: int) -> float:
    return 1 - (1 - p) ** stopped


def warned_of_next(p: float, approaching: int) -> float:
    return p * approaching


def table(shares=(0.01, 0.02, 0.05, 0.10, 0.20, 0.50), piles=(1, 3, 6, 18), approaching=100):
    rows = []
    for p in shares:
        rows.append((p, [detect_probability(p, n) for n in piles], warned_of_next(p, approaching)))
    return piles, rows


if __name__ == "__main__":
    piles, rows = table()
    print("app share | P(detected) for a pile of " + " / ".join(str(n) for n in piles) + " stopped | drivers warned of next 100")
    for p, d, w in rows:
        print(f"{p:>8.0%} | " + " / ".join(f"{x:>4.0%}" for x in d) + f" | {w:.0f}")
