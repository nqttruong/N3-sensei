"""Pronunciation risks: numbers with counters, dates and times, words with several readings, names,
Latin letters. TTS engines often misread these (四日 as よんにち, 一日 as いちにち for the 1st, 九時 as
きゅうじ…).

For each line the risks are listed with their expected reading(s) when they can be computed, then:
- the lesson gives a kana `reading` for the line: it is what the engine is asked to say, and it must
  contain an expected reading (else REVIEW: the reading may be wrong, or our table incomplete);
- no reading, but the engine reports what it pronounced (VOICEVOX): that must contain one (else REVIEW);
- no reading and no engine reading: REVIEW, a person must listen or add a reading to the line.
"""
from __future__ import annotations

import re
from dataclasses import dataclass

_KANJI_DIGITS = {"〇": 0, "一": 1, "二": 2, "三": 3, "四": 4, "五": 5, "六": 6, "七": 7, "八": 8, "九": 9}
_NUM = r"[0-9０-９]+|[〇一二三四五六七八九十百千]+"
_COUNTERS = ["時間", "週間", "日", "月", "時", "分", "人", "歳", "円", "回", "階", "本"]
_RISK_RE = re.compile(rf"({_NUM})({'|'.join(_COUNTERS)})")
_DIGIT = ["", "いち", "に", "さん", "よん", "ご", "ろく", "なな", "はち", "きゅう"]

HETERONYMS = {
    "今日": ["きょう", "こんにち"], "明日": ["あした", "あす", "みょうにち"], "昨日": ["きのう", "さくじつ"],
    "一日": ["ついたち", "いちにち"], "上手": ["じょうず", "うわて"], "下手": ["へた", "しもて"],
    "人気": ["にんき", "ひとけ"], "大事": ["だいじ", "おおごと"], "日本": ["にほん", "にっぽん"],
    "市場": ["いちば", "しじょう"], "今朝": ["けさ"], "大人": ["おとな"], "一人": ["ひとり"], "二人": ["ふたり"],
    "何人": ["なんにん"], "何時": ["なんじ"], "何日": ["なんにち"], "開く": ["あく", "ひらく"],
    "辛い": ["からい", "つらい"], "生物": ["せいぶつ", "なまもの"], "最中": ["さいちゅう", "もなか"],
    "目下": ["もっか", "めした"], "一時": ["いちじ", "いっとき"], "十分": ["じゅうぶん", "じゅっぷん"],
    "行った": ["いった", "おこなった"], "後で": ["あとで"], "方々": ["かたがた", "ほうぼう"],
}
_NAME_RE = re.compile(r"([一-鿿]{1,4})(さん|くん|ちゃん|さま|様|先生|部長|課長|社長)")
_NOT_NAMES = {"皆", "お客", "客", "奥", "娘", "息子", "兄", "姉", "弟", "妹", "父", "母", "皆様", "店員", "運転手", "駅員", "先輩", "後輩"}
_LATIN_RE = re.compile(r"[A-Za-zＡ-Ｚａ-ｚ]{2,}")


def to_int(s: str) -> int | None:
    s = s.translate(str.maketrans("０１２３４５６７８９", "0123456789"))
    if s.isdigit():
        return int(s)
    total, cur = 0, 0
    for ch in s:
        if ch in _KANJI_DIGITS:
            cur = _KANJI_DIGITS[ch]
        elif ch in "十百千":
            unit = {"十": 10, "百": 100, "千": 1000}[ch]
            total += (cur or 1) * unit
            cur = 0
        else:
            return None
    return total + cur


def number_reading(n: int) -> str:
    if n == 0:
        return "ぜろ"
    out = ""
    th, n = divmod(n, 1000)
    if th:
        out += {1: "せん", 3: "さんぜん", 8: "はっせん"}.get(th, _DIGIT[th] + "せん")
    h, n = divmod(n, 100)
    if h:
        out += {1: "ひゃく", 3: "さんびゃく", 6: "ろっぴゃく", 8: "はっぴゃく"}.get(h, _DIGIT[h] + "ひゃく")
    t, u = divmod(n, 10)
    if t:
        out += ("" if t == 1 else _DIGIT[t]) + "じゅう"
    if u:
        out += _DIGIT[u]
    return out


def counter_readings(n: int, counter: str) -> list[str]:
    """Expected reading(s) of a number with its counter (several when both are common)."""
    base = number_reading(n)
    t, u = divmod(n, 10)
    head = number_reading(n - u) if t else ""
    if counter == "日":
        special = {1: ["ついたち", "いちにち"], 2: ["ふつか"], 3: ["みっか"], 4: ["よっか"], 5: ["いつか"], 6: ["むいか"], 7: ["なのか", "なぬか"],
                   8: ["ようか"], 9: ["ここのか"], 10: ["とおか"], 14: ["じゅうよっか"], 20: ["はつか"], 24: ["にじゅうよっか"]}
        if n in special:
            return special[n]
        return [(head + {7: "しち", 9: "く"}.get(u, _DIGIT[u]) if u else base) + "にち"]
    if counter == "月":
        return [{4: "し", 7: "しち", 9: "く"}.get(n, base) + "がつ"] if n <= 12 else [base + "がつ"]
    if counter in ("時", "時間"):
        tail = "じ" if counter == "時" else "じかん"
        u_read = {4: "よ", 7: "しち", 9: "く"}.get(u, _DIGIT[u])
        return [head + u_read + tail] + ([head + "なな" + tail] if u == 7 else [])
    if counter == "分":
        if u == 0:
            if base.endswith("じゅう"):
                return [base[:-3] + "じゅっぷん", base[:-3] + "じっぷん"]
            if base.endswith("ひゃく"):
                return [base[:-3] + "ひゃっぷん"]
            return [base + "ふん"]
        form = {1: "いっぷん", 2: "にふん", 3: "さんぷん", 4: "よんぷん", 5: "ごふん", 6: "ろっぷん", 7: "ななふん", 8: "はっぷん", 9: "きゅうふん"}[u]
        return [head + form] + ([head + "はちふん"] if u == 8 else [])
    if counter == "人":
        if n in (1, 2):
            return ["ひとり"] if n == 1 else ["ふたり"]
        first = head + {4: "よ", 7: "しち", 9: "く"}.get(u, _DIGIT[u]) + "にん"
        alt = head + {7: "なな", 9: "きゅう"}.get(u, "") + "にん" if u in (7, 9) else None
        return [first] + ([alt] if alt else [])
    if counter == "歳":
        return {20: ["はたち", "にじゅっさい"], 1: ["いっさい"], 8: ["はっさい"], 10: ["じゅっさい"]}.get(n, [base + "さい"])
    if counter == "円":
        return [head + {4: "よ", 9: "きゅう"}.get(u, _DIGIT[u]) + "えん"] if u else [base + "えん"]
    if counter == "週間":
        return {1: ["いっしゅうかん"], 8: ["はっしゅうかん"], 10: ["じゅっしゅうかん"]}.get(n, [base + "しゅうかん"])
    if counter == "回":
        return {1: ["いっかい"], 6: ["ろっかい"], 8: ["はっかい"], 10: ["じゅっかい"]}.get(n, [base + "かい"])
    if counter == "階":
        return {1: ["いっかい"], 3: ["さんがい", "さんかい"], 6: ["ろっかい"], 8: ["はっかい"], 10: ["じゅっかい"]}.get(n, [base + "かい"])
    if counter == "本":
        return {1: ["いっぽん"], 3: ["さんぼん"], 6: ["ろっぽん"], 8: ["はっぽん"], 10: ["じゅっぽん"]}.get(n, [base + "ほん"])
    return []


@dataclass
class Risk:
    token: str
    kind: str                  # counter | heteronym | name | latin
    expected: list[str]        # empty: no computable expectation, a person must confirm


def find_risks(text: str) -> list[Risk]:
    risks = []
    for m in _RISK_RE.finditer(text):
        n = to_int(m.group(1))
        if n is not None and n < 10000:
            token, expected = m.group(0), counter_readings(n, m.group(2))
            if token in HETERONYMS:  # 十分 (ten minutes / enough), 一日, 一時: the meaning decides the reading
                risks.append(Risk(token, "heteronym", list(dict.fromkeys(expected + HETERONYMS[token]))))
            else:
                risks.append(Risk(token, "counter", expected))
    for word, readings_ in HETERONYMS.items():
        if word in text and not any(r.token.endswith(word) or word in r.token for r in risks):
            risks.append(Risk(word, "heteronym", readings_))
    for m in _NAME_RE.finditer(text):
        name = m.group(1)
        if name not in _NOT_NAMES and not any(r.token == name for r in risks):
            risks.append(Risk(name, "name", []))
    for m in _LATIN_RE.finditer(text):
        risks.append(Risk(m.group(0), "latin", []))
    return risks


_O_ROW = set("おこごそぞとどのほぼぽもよょろをう")  # long ō: おう / おお / おー sound the same
_E_ROW = set("えけげせぜてでねへべぺめれ")          # long ē: えい / ええ / えー (先生 せんせい = センセエ)
_VOWEL_OF = {**{c: "あ" for c in "あかがさざただなはばぱまやゃらわ"}, **{c: "い" for c in "いきぎしじちぢにひびぴみり"},
             **{c: "う" for c in "うくぐすずつづぬふぶぷむゆゅる"}, **{c: "え" for c in "えけげせぜてでねへべぺめれ"},
             **{c: "お" for c in "おこごそぞとどのほぼぽもよょろを"}}


def _plain(s: str | None) -> str:
    s = s or ""
    return re.sub(r"[\s、。，．！？!?「」…・]", "", "".join(chr(ord(c) - 0x60) if 0x30A1 <= ord(c) <= 0x30F6 else c for c in s))


def _contains(reading: str, expected: str) -> bool:
    """expected is in reading, as written or with long vowels written one way (VOICEVOX says ジョオズ for
    じょうず). Both are tried: the long-vowel form alone would also join で + いっしゅうかん into でえっしゅう."""
    return bool(expected) and (_plain(expected) in _plain(reading) or _hira(expected) in _hira(reading))


def _hira(s: str | None) -> str:
    """Hiragana without punctuation, long vowels written one way: じょうず = ジョオズ, せんせい = センセエ."""
    s = _plain(s)
    out: list[str] = []
    for c in s:
        prev = out[-1] if out else ""
        if c == "ー" and prev in _VOWEL_OF:
            c = _VOWEL_OF[prev]
        if c == "う" and prev in _O_ROW and prev != "う":
            c = "お"
        elif c == "い" and prev in _E_ROW:
            c = "え"
        out.append(c)
    return "".join(out)


@dataclass
class ReadingCheck:
    token: str
    kind: str
    expected: list[str]
    status: str                # ok | mismatch | unconfirmed
    source: str                # lesson-reading | engine-reading | none
    detail: str = ""


def check_line(text: str, lesson_reading: str | None, engine_reading: str | None) -> list[ReadingCheck]:
    out = []
    lr, er = _plain(lesson_reading), _plain(engine_reading)
    for r in find_risks(text):
        exp = list(r.expected)
        if lr:
            if not exp:
                out.append(ReadingCheck(r.token, r.kind, r.expected, "ok", "lesson-reading", "pronounced from the lesson's kana reading"))
            elif any(_contains(lr, e) for e in exp):
                out.append(ReadingCheck(r.token, r.kind, r.expected, "ok", "lesson-reading"))
            else:
                out.append(ReadingCheck(r.token, r.kind, r.expected, "mismatch", "lesson-reading", f"reading has none of {r.expected}"))
        elif er and exp:
            said = [e for e in exp if _contains(er, e)]
            if not said:
                out.append(ReadingCheck(r.token, r.kind, r.expected, "mismatch", "engine-reading", f"engine said {engine_reading!r}"))
            elif r.kind == "heteronym" and len(exp) > 1:
                # the engine picked one valid reading; only the context says which is meant (十分: じゅうぶん
                # "enough" or じゅっぷん "ten minutes"): a person confirms, or the line gets a kana reading
                out.append(ReadingCheck(r.token, r.kind, r.expected, "chosen", "engine-reading", f"engine chose {said[0]}"))
            else:
                out.append(ReadingCheck(r.token, r.kind, r.expected, "ok", "engine-reading"))
        else:
            out.append(ReadingCheck(r.token, r.kind, r.expected, "unconfirmed", "none", "add a kana reading to the line or listen"))
    return out
