#!/usr/bin/env python3
"""Generate 100,000 unique local NPC display names for the ReqBots plugin."""
import random
from pathlib import Path

rng = random.Random(20261228)
starts = ["Ash", "Aero", "Aqua", "Arctic", "Astra", "Aven", "Blaze", "Briar",
"Cinder", "Cloud", "Cobalt", "Comet", "Crimson", "Dawn", "Dusk", "Echo", "Ember",
"Fable", "Frost", "Gale", "Glitch", "Hollow", "Indigo", "Ivory", "Jade", "Kairo",
"Karma", "Koda", "Lunar", "Maple", "Mellow", "Misty", "Morrow", "Neon", "Noble",
"Nova", "Onyx", "Orbit", "Pixel", "Raven", "River", "Rune", "Sable", "Solar",
"Sora", "Storm", "Sunny", "Vapor", "Velvet", "Violet", "Willow", "Winter", "Zeno"]
ends = ["byte", "claw", "drift", "fall", "fern", "flare", "fox", "frost", "glow",
"haze", "howl", "kin", "leaf", "light", "lynx", "moth", "muse", "night", "nova",
"owl", "path", "peak", "rain", "shade", "shard", "spark", "stone", "stride",
"swift", "tide", "vale", "vex", "wave", "whisp", "wing", "wolf", "wren"]
syllables = ["ka", "lu", "mi", "ra", "zo", "ne", "ta", "vi", "xo", "cy", "dra",
"fen", "qua", "ryn", "sha", "tor", "vek", "wyn", "zen", "ari", "bel", "cor",
"dru", "eli", "fyn", "gio", "hyr", "iri", "jor", "kel", "lor", "myr", "nyx",
"ori", "pra", "qui", "ryl", "syv", "tyn", "uri", "vyr", "wes", "xan", "yori", "zai"]

def make_name():
    style = rng.randrange(6)
    if style == 0: name = rng.choice(starts) + rng.choice(ends)
    elif style == 1: name = rng.choice(syllables) + rng.choice(syllables) + rng.choice(syllables)
    elif style == 2: name = rng.choice(starts) + rng.choice(syllables)
    elif style == 3: name = rng.choice(syllables) + rng.choice(ends)
    elif style == 4: name = rng.choice(starts).lower() + rng.choice(ends).capitalize()
    else: name = rng.choice(syllables).capitalize() + rng.choice(syllables) + rng.choice(ends)
    if rng.random() < 0.28: name += str(rng.randint(1, 9999))
    return "".join(c for c in name if c.isalnum() or c == "_")[:16]

names = set()
while len(names) < 100_000:
    n = make_name()
    if 3 <= len(n) <= 16: names.add(n)
out = Path("src/main/resources/names.txt")
out.parent.mkdir(parents=True, exist_ok=True)
out.write_text("\n".join(sorted(names)) + "\n", encoding="utf-8")
print(f"Wrote {len(names):,} unique names to {out}")
