#!/usr/bin/env python3
"""Builds the app's cheat database out of five older Amstrad CPC ones.

    android/tools/build-pokes.py FOLDER

FOLDER holds the databases, see SOURCES below. Writes app/src/main/assets/pokes.txt, which
is not in the repository: none of the databases says whether it may be passed on. Without
the file the app still builds, and only lacks the cheats that came with it.

The result has one line per thing, with tabs between the fields:

    G name address bytes    a game; it is loaded when these bytes are at this address
    G name                  a game that can only be found by its name
    A alias                 another name of the game
    O                       the cheats from here on are from other lists than the bytes, so they may
                            be for another version of the game
    T name kind hint        a cheat; a kind means that it asks for a number
    P address value old     a byte it writes, and the one that should be there before

Numbers are hexadecimal and ?? stands for unknown, or for a value the user gives. Addresses
from 10000 on are in the second 64 KB. The bytes of a number go from its highest to its lowest.
Kinds: n binary, b two decimal digits per byte, d a digit per byte, a the same in ASCII,
x given in hexadecimal, s the same byte everywhere.
"""
import os
import re
import sys

# In order of trust: where two have the same cheat, the first one's is kept
SOURCES = [
    ("winape.pok", None),                    # WinAPE
    ("ULTPATCH.DBF", "cp437"),               # The Ultimate Patchers, 3.4E, 1997
    ("MIX09.DBF", "cp437"),                  # "mig", 0.9, 1999
    ("CPCEMU-hermol-1996.DBF", "cp437"),     # Hermol, 1.1o
    ("CPCEMU-marchalo-1997.DBF", "latin-1"), # MarchalO
]
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../app/src/main/assets/pokes.txt")
ASK = None


class Cheat:
    def __init__(self, name, pokes, kind="", hint=""):
        self.name, self.pokes, self.kind, self.hint = name, pokes, kind, hint  # pokes: [address, value, old]
        self.other = False

    def places(self):
        return frozenset(p[0] for p in self.pokes)

    def effect(self):
        return frozenset((p[0], p[1]) for p in self.pokes)


class Game:
    def __init__(self, name, address=None, mark=b""):
        self.name, self.address, self.mark = name, address, mark
        self.aliases, self.cheats = [], []


# WinAPE's file

class Reader:
    def __init__(self, data):
        self.data, self.at = data, 0

    def raw(self, size):
        self.at += size
        if self.at > len(self.data):
            raise ValueError("winape.pok ends too early")
        return self.data[self.at - size:self.at]

    def byte(self):
        return self.raw(1)[0]

    def word(self):
        return int.from_bytes(self.raw(2), "little")

    def number(self):
        b = self.byte()
        value, shift = b & 0x3f, 6
        while b & 0x80:
            b = self.byte()
            value |= (b & 0x7f) << shift
            shift += 7
        return value

    def text(self):
        return self.raw(self.number()).decode("latin-1").strip()


def read_winape(path):
    r = Reader(open(path, "rb").read())
    if r.raw(4) != b"WPOK":
        sys.exit(f"{path} is not WinAPE's")
    games = []
    for _ in range(r.number()):
        name, size, address = r.text(), r.word(), r.word()
        game = Game(name, address, r.raw(size))
        for _ in range(r.number()):
            title, comment, form, backwards, bank = r.text(), r.text(), r.byte(), r.byte(), r.byte()
            blocks = []
            for _ in range(r.number()):
                length, start = r.word(), r.word()
                values = [r.word() for _ in range(length)]
                blocks.append([[physical(start + i, bank), ASK if v == 0xffff else v & 0xff, None]
                               for i, v in enumerate(values)])
            asked = sum(p[1] is ASK for b in blocks for p in b)
            kind = "nxbdan"[form] if asked and form < 6 else "n" if asked else ""
            # Decimal numbers are kept low byte first, unlike digits
            if asked and (backwards or form in (0, 5)):
                blocks = [b[::-1] for b in blocks]
            if kind == "n" and len(blocks) > 1 and all(len(b) == 1 for b in blocks):
                kind = "s"
            hint = re.sub(r"\s*-\s*", " – ", comment) if asked else ""
            if comment and not asked:
                title += f" ({comment.strip('()')})"
            game.cheats.append(Cheat(title, sum(blocks, []), kind, hint or default_hint(kind, asked)))
        games.append(game)
    if r.at != len(r.data):
        sys.exit(f"{path}: {len(r.data) - r.at} bytes left over")
    return games


def physical(address, bank):
    """Where the CPC's memory configuration puts an address."""
    address &= 0xffff
    config = bank & 7
    if config == 2 or config in (1, 3) and address >= 0xc000:
        return 0x10000 + address
    if config >= 4 and 0x4000 <= address < 0x8000:
        return 0x10000 + (config - 4) * 0x4000 + address - 0x4000
    return address


def default_hint(kind, count):
    top = {"n": 256 ** count - 1, "s": 255, "b": 100 ** count - 1, "d": 10 ** count - 1, "a": 10 ** count - 1}
    return f"0 – {top[kind]}" if kind in top else ""


# CPCEMU's files

LINE = re.compile(r'\s*"([0-9a-fA-F])","([^"]*)","([^"]*)","([^"]*)","([^"]*)","([^"]*)","([^"]*)"')


def read_cpcemu(path, encoding):
    games, cheat, bad = {}, None, 0
    for line in open(path, encoding=encoding):
        found = LINE.match(line)
        if not found:
            bad += line.startswith('"')
            continue
        part, name, title, _, address, value, old = (f.strip() for f in found.groups())
        if not address:  # a remark on the cheat before it
            if cheat and title.startswith("("):
                cheat.hint = title
            continue
        if not re.fullmatch("[0-9a-fA-F]{4}", address) or not re.fullmatch(r"[0-9a-fA-F]{2}|\?\?", value):
            bad += "=" not in address and "-" not in address
            continue
        poke = [int(address, 16), ASK if value == "??" else int(value, 16),
                int(old, 16) if re.fullmatch("[0-9a-fA-F]{2}", old) else None]
        game = games.setdefault(name, Game(tidy_name(name)))
        if part == "0" or cheat is None or cheat not in game.cheats:
            cheat = Cheat(title or "inf lives", [poke])
            game.cheats.append(cheat)
        elif poke[:2] not in [p[:2] for p in cheat.pokes]:
            cheat.pokes.append(poke)
    for game in games.values():
        for cheat in game.cheats:
            asked = sum(p[1] is ASK for p in cheat.pokes)
            cheat.kind, cheat.hint = meaning(cheat.hint, cheat.name, asked) if asked else ("", "")
            cheat.name = tidy_title(cheat.name)
    if bad:
        print(f"  {os.path.basename(path)}: {bad} damaged lines left out")
    return list(games.values())


def meaning(note, title, asked):
    """What kind of number is wanted, from remarks such as (00-99 BCD * 3), (30-39 * 6) or (0000-03E7)."""
    m = re.search(r"([0-9A-F]{2,})\s*-\s*([0-9A-F]{2,})( BCD)?", note.upper())
    if not m:
        inside = re.search(r"\b([0-9A-F]{2})\s*-\s*([0-9A-F]{2})\b", title.upper())
        if asked == 1 and inside:
            return "n", f"{int(inside[1], 16)} – {int(inside[2], 16)}"
        return ("n", default_hint("n", 1)) if asked == 1 else ("s", default_hint("s", 1))
    low, high, bcd = m.groups()
    whole = len(high) == 2 * asked  # the range is of the number, not of each of its bytes
    if bcd:
        return "b", f"0 – {int(high)}" if whole else default_hint("b", asked)
    if low.startswith("3") and high.startswith("3"):
        return "a", f"{low[1:]} – {high[1:]}" if whole else default_hint("a", asked)
    if whole:
        return "n", f"{int(low, 16)} – {int(high, 16)}"
    if high == "09":
        return "d", default_hint("d", asked)
    return "x", note.strip("()")


# Names

WORDS = [  # these were typed by French, Spanish and English players, each in their own way
    (r"\b(vies?|lives?|lifes|life|vidas?)\s+(inf\w*|illimit\w*)\.?", "unlimited lives"),
    (r"\b(tout|all)\s+inf\w*\.?", "everything unlimited"),
    (r"\b(energ\w*|nrj)\s+(inf\w*|illimit\w*)\.?", "unlimited energy"),
    (r"\b(temps?|tps|time|tiempo)\s+(inf\w*|illimit\w*)\.?", "unlimited time"),
    (r"\b(bombes?|bombas?)\s+inf\w*\.?", "unlimited bombs"),
    (r"\b(munitions?|muns?|municion)\s+inf\w*\.?", "unlimited ammo"),
    (r"\b(credits?)\s+inf\w*\.?", "unlimited credits"),
    (r"\b(argent)\s+inf\w*\.?", "unlimited money"),
    (r"\b(infin\w*|inf|unl|illimit\w*)\b\.?", "unlimited"),
    (r"\bvies\b", "lives"), (r"\bvidas\b", "lives"), (r"\blifes\b", "lives"), (r"\benergies?\b", "energy"),
    (r"\bchoix niveau\b", "level"), (r"\bniveau\b", "level"),
    (r"\binvulnerabilty\b", "invulnerability"), (r"\b[àa] tester\b", "untested"), (r"\btesting\b", "untested"),
]


def tidy_title(title):
    title = title.strip(" #").lower() if title.isupper() or title.islower() else title.strip(" #")
    for pattern, word in WORDS:
        title = re.sub(pattern, word, title, flags=re.I)
    title = re.sub(r"\b([1-4bco])p\b", lambda m: m[0].upper(), title)
    title = re.sub(r"\s+", " ", title).strip()
    return title[:1].upper() + title[1:]


def tidy_name(name):
    if name.isupper() or name.islower():
        name = re.sub(r"[^\W\d_]+('[a-z]+)?", lambda m: m[0][:1].upper() + m[0][1:].lower(), name)
        name = re.sub(r"\b(i{1,3}|iv|vi{0,3})$", lambda m: m[0].upper(), name, flags=re.I)
    return name.strip()


ROMAN = {"ii": "2", "iii": "3", "iv": "4", "v": "5", "vi": "6"}


def key(name):
    words = re.sub(r"[^a-z0-9 ]", " ", name.lower().replace("'", "")).split()
    words = [ROMAN.get(w, w) if i else w for i, w in enumerate(words)]
    if len(words) > 1 and words[-1] in ("1", "i"):
        words.pop()
    return "".join(w for w in words if w not in ("the", "a", "an", "of", "and") or len(words) == 1)


# Putting them together

def alike(one, two):
    """Whether two games with names that begin alike are the same one, going by a cheat they share."""
    a, b = key(one.name), key(two.name)
    numbers = [set(re.findall(r"\d+", n)) for n in (a, b)]
    return a[:4] == b[:4] and not (numbers[0] and numbers[1] and numbers[0] != numbers[1]) and \
        any(c.effect() == d.effect() for c in one.cheats for d in two.cheats if ASK not in [p[1] for p in c.pokes])


def called(cheat):
    return re.sub("infinite", "unlimited", cheat.name.lower())


def merge(games, more):
    known = {key(n): g for g in games for n in [g.name] + g.aliases}
    for new in more:
        name = key(new.name)
        game = known.get(name)
        if not game and len(new.name) >= 18:  # CPCEMU cuts names off at 20 characters
            longer = {id(g): g for k, g in known.items() if k.startswith(name)}
            if len(longer) == 1:
                game = next(iter(longer.values()))
        game = game or next((g for g in games if alike(g, new)), None)
        if not game:
            games.append(new)
            known[name] = new
            continue
        if new.name.lower() not in [n.lower() for n in [game.name] + game.aliases]:
            game.aliases.append(new.name)
        known.setdefault(name, game)
        for cheat in new.cheats:
            same = next((c for c in game.cheats if c.effect() == cheat.effect()), None)
            if same:
                olds = {p[0]: p[2] for p in cheat.pokes}
                for p in same.pokes:
                    p[2] = olds.get(p[0]) if p[2] is None else p[2]
            elif not any(c.places() == cheat.places() and called(c) == called(cheat) for c in game.cheats):
                cheat.other = bool(game.mark)
                game.cheats.append(cheat)


def two(value):
    return "??" if value is None else f"{value:02x}"


def main():
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    games = []
    for file, encoding in SOURCES:
        path = os.path.join(sys.argv[1], file)
        merged = []
        if encoding:
            merge(merged, read_cpcemu(path, encoding))
        else:
            merged = read_winape(path)  # every game has its own bytes to be known by
        before = len(games), sum(len(g.cheats) for g in games)
        if games:
            merge(games, merged)
        else:
            games = merged
        print(f"{file}: {len(merged)} games, {sum(len(g.cheats) for g in merged)} cheats; new: "
              f"{len(games) - before[0]} games, {sum(len(g.cheats) for g in games) - before[1]} cheats")
    games.sort(key=lambda g: g.name.lower())
    clean = lambda text: re.sub(r"\s+", " ", text)
    with open(OUT, "w", encoding="utf-8", newline="\n") as out:
        for game in games:
            print("G", clean(game.name), *([f"{game.address:x}", game.mark.hex()] if game.mark else []), sep="\t", file=out)
            for alias in game.aliases:
                print("A", clean(alias), sep="\t", file=out)
            for i, cheat in enumerate(game.cheats):
                if cheat.other and not game.cheats[i - 1].other:
                    print("O", file=out)
                print("T", clean(cheat.name), *([cheat.kind, clean(cheat.hint)] if cheat.kind else []), sep="\t", file=out)
                for address, value, old in cheat.pokes:
                    print("P", f"{address:x}", two(value), two(old), sep="\t", file=out)
    cheats = [c for g in games for c in g.cheats]
    print(f"{os.path.normpath(OUT)}: {len(games)} games, {len(cheats)} cheats, "
          f"{sum(all(p[2] is not None or p[1] is None for p in c.pokes) and not c.kind for c in cheats)} of them with a check, "
          f"{os.path.getsize(OUT) // 1024} KB")


if __name__ == "__main__":
    main()
