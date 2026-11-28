"""Seed the Sprig simulator install with realistic study data for App Store
screenshots. Writes exactly the shapes the app writes: a CSV per deck,
cards_cache rows, srs rows, and the kv blobs for stats and the grove.
Deck maturities are chosen to show the full range of Grove stages."""
import json, os, random, sqlite3, sys
from datetime import datetime, timedelta
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from cards import SPANISH, GERMAN, ANATOMY, PHARM, NEURO

CONTAINER = sys.argv[1]
DOCS = os.path.join(CONTAINER, 'Documents')
DB = os.path.join(DOCS, 'SQLite', 'sprig.db')
DECKS_DIR = os.path.join(DOCS, 'decks')
os.makedirs(DECKS_DIR, exist_ok=True)

random.seed(11)
NOW = datetime.now()
local_key = lambda d: d.strftime('%Y-%m-%d')
esc = lambda v: '"' + v.replace('"', '""') + '"' if any(c in v for c in ',"\n') else v

# (name, icon, target maturity -> Grove stage, exam in days, cards, due today)
#   >=1.0 blossoming | >=0.9 flourishing | >=0.6 youngTree | >=0.25 sapling | else sprout
DECKS = [
    ("German B2 Vocabulary", "Languages",   1.00, None, GERMAN,  4),
    ("Spanish Essentials",   "Languages",   0.92, None, SPANISH, 7),
    ("Human Anatomy",        "GraduationCap", 0.68, None, ANATOMY, 5),
    ("Pharmacology",         "Book",        0.34,  18, PHARM,   6),
    ("Neuroanatomy",         "GraduationCap", 0.10, None, NEURO,   2),
]

con = sqlite3.connect(DB)
cur = con.cursor()
cur.execute("PRAGMA journal_mode=WAL")
for t in ('decks', 'srs', 'cards_cache', 'confusions', 'folders', 'pdf_progress'):
    cur.execute(f"DELETE FROM {t}")

base_id = int(NOW.timestamp() * 1000)
srs_rows = 0

for n, (name, icon, maturity, exam_in, cards, due_today) in enumerate(DECKS):
    deck_id = f"{base_id - n * 86_400_000}{random.randint(100000, 999999)}"
    uri = f"file://{DECKS_DIR}/{deck_id}.csv"
    with open(os.path.join(DECKS_DIR, f"{deck_id}.csv"), 'w', encoding='utf-8') as fh:
        fh.write('\n'.join(f"{esc(q)},{esc(a)}" for q, a in cards))

    total = len(cards)
    mature_n = round(total * maturity)          # interval >= 21 -> counts as mature
    # Everything mature, plus a few more in progress, has SRS history.
    reviewed_n = min(total, mature_n + max(due_today, round(total * 0.15)))
    learned = list(range(mature_n))
    unsure = list(range(mature_n, min(total, mature_n + max(1, round(total * 0.1)))))
    exam = (NOW + timedelta(days=exam_in)).strftime('%Y-%m-%d') if exam_in else None

    cur.execute(
        "INSERT INTO decks (id, name, uri, icon, type, total_cards, folder_id, study_direction,"
        " learned_indices, unsure_indices, created_at, exam_date) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",
        (deck_id, name, uri, icon, 'csv', total, None, None,
         json.dumps(learned), json.dumps(unsure),
         base_id - (n + 3) * 9 * 86_400_000, exam))

    for i, (q, a) in enumerate(cards):
        cur.execute("INSERT INTO cards_cache (deck_id, card_index, question, answer) VALUES (?,?,?,?)",
                    (deck_id, i, q, a))

    # The first `due_today` reviewed cards are due now; the rest sit in the future.
    for i in range(reviewed_n):
        interval = random.choice([21, 30, 45, 60, 90]) if i < mature_n else random.choice([1, 3, 6, 10, 15])
        offset = -random.randint(0, 2) if i < due_today else random.randint(1, 21)
        cur.execute("INSERT INTO srs (deck_id, card_index, interval, repetition, ease_factor, next_review)"
                    " VALUES (?,?,?,?,?,?)",
                    (deck_id, i, interval, random.randint(2, 9),
                     round(random.uniform(1.9, 2.6), 2),
                     (NOW + timedelta(days=offset)).isoformat()))
        srs_rows += 1

# A couple of confusion pairs so "tricky cards" has something to show.
first_deck = cur.execute("SELECT id FROM decks ORDER BY created_at DESC LIMIT 1").fetchone()[0]
for a, b, c in [(2, 5, 3), (7, 11, 2)]:
    cur.execute("INSERT OR REPLACE INTO confusions (deck_id, card_a, card_b, count) VALUES (?,?,?,?)",
                (first_deck, a, b, c))

# ---- lifetime stats -------------------------------------------------------
daily = {}
for d in range(160):
    day = NOW - timedelta(days=d)
    if d < 12:
        daily[local_key(day)] = random.randint(18, 44)      # the current streak
    elif random.random() < 0.6:
        daily[local_key(day)] = random.randint(6, 38)
daily[local_key(NOW)] = 14                                   # part-way through today
cards_total = sum(daily.values()) + 620

stats = {
    "totalCardsReviewed": cards_total,
    "totalStudyTime": cards_total * 12,
    "lastStudyDate": local_key(NOW),
    "currentStreak": 12,
    "longestStreak": 24,
    "achievements": ["first_steps", "warming_up", "century", "scholar", "consistent",
                     "week_warrior", "fortnight", "focused", "dedicated", "first_sprout",
                     "green_thumb", "quiz_rookie", "quiz_whiz", "level_5"],
    "dailyReviews": daily,
    "totalXp": 5240,
    "streakFreezes": 1,
    "focusSessions": 23,
    "quizzesCompleted": 17,
}
cur.execute("INSERT OR REPLACE INTO kv (key, value) VALUES ('stats', ?)", (json.dumps(stats),))

grove = {
    "dew": 340, "lastCollectedAt": int((NOW - timedelta(hours=6)).timestamp() * 1000),
    "burstDate": local_key(NOW), "burstDewToday": 14, "boostUntil": 0, "seeds": 2,
    "harvests": {}, "speciesOverrides": {}, "lastStages": {}, "planters": {},
    "ownedDecorations": ["stone_lantern", "bird_bath"], "equippedDecorations": ["stone_lantern"],
}
cur.execute("INSERT OR REPLACE INTO kv (key, value) VALUES ('grove', ?)", (json.dumps(grove),))

con.commit()
cur.execute("PRAGMA wal_checkpoint(TRUNCATE)")
con.commit()
con.close()
print(f"seeded {len(DECKS)} decks, {sum(len(d[4]) for d in DECKS)} cards, "
      f"{srs_rows} srs rows, {len(daily)} active days, {cards_total} lifetime reviews")