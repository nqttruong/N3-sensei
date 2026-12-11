"""Audio for APPROVED lessons: synthesize, assemble, time, check, encode, and write pack lessons.

Per lesson, following its audioScript (the order the test plays):
1. every line is synthesized WHOLE, in its speaker's voice (chunks are never synthesized separately,
   which would break Japanese prosody); the lesson's kana `reading` is sent when present, so the
   pronunciation is the one the reviewer approved;
2. instructions and questions in the narrator's voice; spoken options as "いち、<option>" (number by the
   narrator, option by whoever says it on the test: the replying speaker for QUICK_RESPONSE, the
   arrowed speaker for EXPRESSION, the narrator for SUMMARY);
3. each segment: leading/trailing silence trimmed, level set to the same RMS; segments joined with
   the configured pauses (turns, question, options, answer time); final peak limited below -1 dBFS;
4. timestamps of every line, option and question prompt from the assembly itself (exact); chunk
   timestamps from the engine's timing units when they align with the text sent, otherwise estimated
   from morae, then snapped to the quietest point within ±80 ms and checked: a cut that still falls
   in sound is flagged for a person to listen to;
5. encoded for Android (Ogg Opus by default), probed, decoded end to end, loudness measured;
6. checks: readings of numbers, dates, heteronyms, names (readings.py), speech rate, abnormal silence,
   clipping, levels, duration; optional ASR cross-check.

Severities as in review: ERROR (the lesson's audio is not used), REVIEW (a person must listen), INFO.
"""
from __future__ import annotations

import json
import re
import unicodedata
from dataclasses import dataclass, field
from pathlib import Path

import numpy as np

from listening_review.states import content_hash

from . import dsp, metadata, readings
from .asr import cer
from .cache import AudioCache
from .tts import SynthesisRequest, Unit, Voice
from .voices import NARRATOR, VoiceConfig, assign

ERROR, REVIEW, INFO = "ERROR", "REVIEW", "INFO"
_KANA = re.compile(r"[ぁ-ヿ]")
_KANJI = re.compile(r"[一-鿿々]")
_DROP = re.compile(r"[\s、。，．！？!?「」『』（）()…・〜～]")


@dataclass
class Finding:
    code: str
    severity: str
    where: str
    message: str


@dataclass
class Segment:
    kind: str                       # instruction | question | dialogue | option | option-number | pause
    start_ms: int
    end_ms: int
    utterance: int | None = None
    option: str | None = None
    voice: str | None = None
    text: str | None = None
    sent: str | None = None         # the text sent to the engine
    units: list[Unit] | None = None # timing units, already shifted to the lesson timeline
    cache_key: str | None = None


@dataclass
class LessonAudio:
    lessonId: str
    findings: list[Finding] = field(default_factory=list)
    segments: list[Segment] = field(default_factory=list)
    pack_lesson: dict | None = None
    files: dict = field(default_factory=dict)
    metrics: dict = field(default_factory=dict)
    voices: dict = field(default_factory=dict)

    def add(self, code, severity, where, message):
        self.findings.append(Finding(code, severity, where, message))

    @property
    def ok(self) -> bool:
        return self.pack_lesson is not None and not any(f.severity == ERROR for f in self.findings)


def morae(text: str) -> float:
    return len(_KANA.findall(text)) + 1.8 * len(_KANJI.findall(text))


def _norm_map(s: str) -> tuple[str, list[int]]:
    """Normalized string (katakana -> hiragana, punctuation dropped) and its index map to `s`."""
    out, idx = [], []
    for i, raw in enumerate(s):  # per character, so indexes stay those of `s`
        for ch in unicodedata.normalize("NFKC", raw):
            if _DROP.match(ch) or ch == ".":
                continue
            out.append(chr(ord(ch) - 0x60) if 0x30A1 <= ord(ch) <= 0x30F6 else ch)
            idx.append(i)
    return "".join(out), idx


def char_times(sent: str, units: list[Unit] | None) -> list[tuple[int, int]] | None:
    """(start, end) ms of each character of `sent`, when the engine's units spell exactly `sent`."""
    if not units:
        return None
    ns, idx = _norm_map(sent)
    flat: list[tuple[int, int]] = []
    for u in units:
        nu, _ = _norm_map(u.text)
        flat += [(u.start_ms, u.end_ms)] * len(nu)
    if len(flat) != len(ns) or "".join(_norm_map(u.text)[0] for u in units) != ns:
        return None
    times: list[tuple[int, int] | None] = [None] * len(sent)
    for k, i in enumerate(idx):
        if i < len(times):
            times[i] = flat[k]
    # Punctuation takes the time of its neighbour.
    last = (units[0].start_ms, units[0].start_ms)
    for i in range(len(times)):
        times[i] = times[i] or (last[1], last[1])
        last = times[i]
    return times


class LessonBuilder:
    def __init__(self, cache: AudioCache, cfg: VoiceConfig, asr=None, fmt: str = "opus"):
        self.cache, self.cfg, self.asr, self.fmt = cache, cfg, asr, fmt

    # ---- synthesis of one segment ----

    def _speak(self, out: LessonAudio, text: str, voice: Voice, speed: float, style: dict, where: str):
        req = SynthesisRequest(text, voice, speed=speed, pitch=style.get("pitch", 0.0), intonation=style.get("intonation", 1.0))
        syn = self.cache.get(req)
        raw = syn.audio
        if dsp.clipped_ratio(raw) > 0.001:
            out.add("ENGINE_CLIPPING", INFO, where, f"engine output clipped ({dsp.clipped_ratio(raw):.3%}); level is reset anyway")
        audio, cut = dsp.trim(raw)
        if len(audio) == 0:
            out.add("EMPTY_AUDIO", ERROR, where, "the engine returned silence")
            return audio, None, syn
        level = self.cfg.levels["segmentRmsDbfs"]
        audio = dsp.normalize_rms(audio, level)
        gap = dsp.longest_silence_ms(audio)
        if gap > 1200:
            out.add("ABNORMAL_SILENCE", REVIEW, where, f"{gap} ms of silence inside one line")
        dur = len(audio) / dsp.SAMPLE_RATE
        n_morae = morae(text)
        rate = n_morae / dur if dur else 0
        if dur and n_morae >= 4 and not 3.5 <= rate <= 11:  # a 1–3 mora word (option number に) has no meaningful rate
            out.add("SPEECH_RATE", REVIEW, where, f"{rate:.1f} morae/s")
        units = None
        if syn.units:
            shift = dsp.samples_to_ms(cut)
            units = [Unit(u.text, u.start_ms - shift, u.end_ms - shift) for u in syn.units]
        return audio, units, syn

    # ---- one lesson ----

    def build(self, item: dict, out_dir: Path) -> LessonAudio:
        content, approval = item["content"], item.get("approval", {})
        lesson = content["lesson"]
        res = LessonAudio(lesson["id"])
        hits0, misses0 = self.cache.hits, self.cache.misses
        if approval.get("contentSha256") != content_hash(content):
            res.add("NOT_APPROVED_CONTENT", ERROR, "lesson", "content differs from the approved content")
            return res
        cfg, t = self.cfg, self.cfg.timing
        voices = assign(lesson, cfg)
        res.voices = {sid: v.id for sid, v in voices.items()}
        spec = item.get("spec") or {}
        style_name = spec.get("speechStyle", "polite")
        diff_speed = cfg.difficulty_speed.get(lesson["difficulty"], 1.0)
        speaker_style = cfg.styles.get(style_name, cfg.styles["polite"])
        narr_style = cfg.styles["narrator"]
        qt = lesson["questionType"]
        utts = lesson["utterances"]
        talkers = [s["id"] for s in lesson["speakers"] if s["id"] != NARRATOR]
        with_lines = {u["speakerId"] for u in utts}
        option_speaker = NARRATOR
        if qt == "QUICK_RESPONSE":
            option_speaker = next((s for s in talkers if s not in with_lines), talkers[-1])
        elif qt == "EXPRESSION":
            option_speaker = talkers[0] if talkers else NARRATOR

        pieces: list[np.ndarray] = []
        pos = 0  # samples

        def put(audio: np.ndarray):
            nonlocal pos
            pieces.append(audio)
            pos += len(audio)

        def gap(ms: int):
            if ms > 0:
                put(dsp.silence(ms))

        put(dsp.silence(t["leadInMs"]))
        prev_kind, prev_speaker = None, None
        script = content["audioScript"]
        seen_dialogue = False
        for j, entry in enumerate(script):
            kind = entry["kind"]
            if kind == "pause":
                before_dialogue = not seen_dialogue
                ms = t["readingPauseMs"] if before_dialogue else t["answerPauseMs"]
                gap(ms)
                res.segments.append(Segment("pause", dsp.samples_to_ms(pos - dsp.ms_to_samples(ms)), dsp.samples_to_ms(pos)))
                prev_kind = "pause"
                continue
            if kind == "options":
                gap(t["afterQuestionMs"] if prev_kind == "question" else t["turnGapMs"])
                q = lesson["questions"][0]
                for n, o in enumerate(q["options"]):
                    if n:
                        gap(t["betweenOptionsMs"])
                    start = pos
                    number = cfg.option_numbers[n] if n < len(cfg.option_numbers) else str(n + 1)
                    a, _, syn = self._speak(res, number, voices[NARRATOR], narr_style["speed"], narr_style, f"option {o['id']} number")
                    put(a)
                    gap(t["optionNumberGapMs"])
                    v = voices[option_speaker]
                    st = narr_style if option_speaker == NARRATOR else speaker_style
                    a2, units, syn2 = self._speak(res, o["text"], v, st["speed"] * (1 if option_speaker == NARRATOR else diff_speed), st, f"option {o['id']}")
                    seg_start = pos
                    put(a2)
                    res.segments.append(Segment("option", dsp.samples_to_ms(start), dsp.samples_to_ms(pos), option=o["id"], voice=v.id, text=o["text"],
                                                sent=o["text"], units=self._shift(units, seg_start), cache_key=syn2.key))
                    self._check_readings(res, o["text"], None, syn2.reading, f"option {o['id']}")
                prev_kind = "options"
                continue
            i = entry.get("utteranceIndex")
            if i is not None:
                u = utts[i]
                speaker = u["speakerId"]
                text, sent = u["text"], (u.get("reading") or u["text"])
                lesson_reading = u.get("reading")
            else:
                speaker, text, sent, lesson_reading = NARRATOR, entry["text"], entry["text"], None
            if kind == "dialogue":
                seen_dialogue = seen_dialogue or speaker != NARRATOR
            # Gap before this segment.
            if prev_kind is not None:
                if kind == "question" and prev_kind in ("dialogue", "options"):
                    gap(t["beforeQuestionMs"])
                elif prev_kind == "instruction":
                    gap(t["afterInstructionMs"])
                elif prev_kind == "question":
                    gap(t["afterQuestionMs"])
                elif prev_kind == "pause":
                    pass
                else:
                    gap(t["sameSpeakerGapMs"] if speaker == prev_speaker else t["turnGapMs"])
            v = voices[speaker]
            st = narr_style if speaker == NARRATOR else speaker_style
            speed = st["speed"] * (1 if speaker == NARRATOR else diff_speed)
            where = f"utterance {i}" if i is not None else f"script[{j}]"
            a, units, syn = self._speak(res, sent, v, speed, st, where)
            seg_start = pos
            put(a)
            res.segments.append(Segment(kind, dsp.samples_to_ms(seg_start), dsp.samples_to_ms(pos), utterance=i, voice=v.id, text=text,
                                        sent=sent, units=self._shift(units, seg_start), cache_key=syn.key))
            self._check_readings(res, text, lesson_reading, syn.reading, where)
            prev_kind, prev_speaker = kind, speaker
        put(dsp.silence(t["tailMs"]))

        audio = dsp.limit_peak(np.concatenate(pieces), cfg.levels["peakCeilingDbfs"])
        self._final_checks(res, audio, lesson)
        if self.asr is not None:
            asr_check(res, self.asr, audio, lesson)
        res.metrics["chunkBoundaries"] = []
        ranges = self._ranges(res, audio, lesson)
        if ranges is None:
            return res
        # Files
        audio_dir = out_dir / "audio"
        audio_dir.mkdir(parents=True, exist_ok=True)
        wav = out_dir / "wav" / f"{lesson['id']}.wav"
        wav.parent.mkdir(parents=True, exist_ok=True)
        dsp.write_wav(wav, audio)
        encoded = metadata.encode(wav, audio_dir / lesson["id"], self.fmt)
        info = metadata.probe(encoded)
        res.files = {"audio": f"audio/{encoded.name}", "wav": str(wav), **info}
        errs = metadata.decode_errors(encoded)
        if errs:
            res.add("DECODE_ERROR", ERROR, "file", errs[:300])
        wav_ms = dsp.samples_to_ms(len(audio))
        if abs(info["durationMs"] - wav_ms) > 80:
            res.add("DURATION_DRIFT", REVIEW, "file", f"encoded {info['durationMs']} ms vs assembled {wav_ms} ms")
        res.metrics.update({"durationMs": info["durationMs"], "loudnessLufs": metadata.loudness(encoded),
                            "peakDbfs": round(dsp.db(dsp.peak(audio)), 2), "cacheHits": self.cache.hits - hits0, "cacheMisses": self.cache.misses - misses0})
        target = content["lesson"].get("targetDurationSec")
        if target and not 0.5 * target * 1000 <= info["durationMs"] <= 1.6 * target * 1000:
            res.add("DURATION_TARGET", INFO, "file", f"{info['durationMs'] / 1000:.1f} s vs target {target} s")
        res.pack_lesson = self._pack_lesson(content, approval, ranges, res.files, info)
        return res

    @staticmethod
    def _shift(units, start_samples):
        if not units:
            return None
        s = dsp.samples_to_ms(start_samples)
        return [Unit(u.text, u.start_ms + s, u.end_ms + s) for u in units]

    def _check_readings(self, res, text, lesson_reading, engine_reading, where):
        for c in readings.check_line(text, lesson_reading, engine_reading):
            if c.status == "mismatch":
                res.add("READING_MISMATCH", REVIEW, where, f"{c.token} ({c.kind}): expected {c.expected}; {c.detail}")
            elif c.status == "chosen":
                res.add("READING_CHOSEN", REVIEW, where, f"{c.token}: {c.detail} of {c.expected}: confirm it fits the context")
            elif c.status == "unconfirmed":
                exp = f" expected {c.expected}" if c.expected else ""
                res.add("READING_UNCONFIRMED", REVIEW, where, f"{c.token} ({c.kind}){exp}: {c.detail}")

    def _final_checks(self, res, audio, lesson):
        t = self.cfg.timing
        if dsp.clipped_ratio(audio) > 0:
            res.add("CLIPPING", ERROR, "file", f"{dsp.clipped_ratio(audio):.4%} samples clipped")
        # Inside the file (edges excluded): no silence longer than the longest configured pause plus
        # the largest gap that can sit next to it.
        longest_pause = max(t["answerPauseMs"], t["readingPauseMs"])
        biggest_gap = max(v for k, v in t.items() if k.endswith("Ms") and "Pause" not in k and k not in ("leadInMs", "tailMs"))
        head, tail = dsp.edge_silence_ms(audio)
        inner = audio[dsp.ms_to_samples(head):len(audio) - dsp.ms_to_samples(tail)]
        gap = dsp.longest_silence_ms(inner)
        if gap > longest_pause + biggest_gap + 200:
            res.add("ABNORMAL_SILENCE", ERROR, "file", f"{gap} ms silence inside the audio (longest configured pause {longest_pause} ms)")
        if head > t["leadInMs"] + 500 or tail > longest_pause + t["tailMs"] + 500:
            res.add("EDGE_SILENCE", REVIEW, "file", f"{head} ms silence at the start, {tail} ms at the end")
        if dsp.db(dsp.rms(audio)) < -40:
            res.add("TOO_QUIET", ERROR, "file", "overall level below -40 dBFS")

    def _ranges(self, res, audio, lesson):
        """Pack ranges: utterances, question prompt, options, chunks (with boundary checks)."""
        utt_range: dict[int, tuple[int, int, Segment]] = {}
        prompt = None
        options = {}
        for s in res.segments:
            if s.utterance is not None and s.utterance not in utt_range:
                utt_range[s.utterance] = (s.start_ms, s.end_ms, s)
            if s.kind == "question":
                prompt = (s.start_ms, s.end_ms)
            if s.kind == "option":
                options[s.option] = (s.start_ms, s.end_ms)
        missing = [i for i in range(len(lesson["utterances"])) if i not in utt_range]
        if missing:
            res.add("UNTIMED_LINE", ERROR, "timeline", f"utterances {missing} were not synthesized")
            return None
        chunks = {}
        for i, u in enumerate(lesson["utterances"]):
            start, end, seg = utt_range[i]
            utt_db = dsp.db(dsp.rms(audio[dsp.ms_to_samples(start):dsp.ms_to_samples(end)]))
            for c, ch in enumerate(u.get("chunks", [])):
                span = self._chunk_span(u, ch, seg)
                method = span[2]
                cs, ce = span[0], span[1]
                lo, hi = dsp.ms_to_samples(start), dsp.ms_to_samples(end)
                bounds = []
                for name, ms in (("start", cs), ("end", ce)):
                    at = min(max(dsp.ms_to_samples(ms), lo), hi)
                    if at in (lo, hi):
                        bounds.append((name, at, -120.0))  # the line's own edge: already a pause
                        continue
                    snapped, level = dsp.snap_to_quiet(audio, at)
                    snapped = min(max(snapped, lo), hi)
                    bounds.append((name, snapped, level))
                    # Japanese chunks often join without a pause (文節 boundary); a cut is fine in a pause or
                    # a clear dip between morae, suspect when the level there is near the line's own.
                    if level > utt_db - 10:
                        res.add("CHUNK_BOUNDARY_IN_SOUND", REVIEW, f"utterance {i} chunk {c}",
                                f"{name} cut at {dsp.samples_to_ms(snapped)} ms is {level:.0f} dBFS (line {utt_db:.0f} dBFS): listen to the cut")
                s_ms, e_ms = dsp.samples_to_ms(bounds[0][1]), dsp.samples_to_ms(bounds[1][1])
                if e_ms - s_ms < 150:
                    res.add("CHUNK_TOO_SHORT", REVIEW, f"utterance {i} chunk {c}", f"{e_ms - s_ms} ms")
                chunks[(i, c)] = (s_ms, max(e_ms, s_ms + 1))
                res.metrics["chunkBoundaries"].append({"utterance": i, "chunk": c, "method": method, "startMs": s_ms, "endMs": e_ms,
                                                       "startDb": round(bounds[0][2], 1), "endDb": round(bounds[1][2], 1)})
                if method == "estimated":
                    res.add("CHUNK_TIME_ESTIMATED", INFO, f"utterance {i} chunk {c}", "engine timing not usable: estimated from morae, then snapped")
        return {"utterances": utt_range, "prompt": prompt, "options": options, "chunks": chunks}

    def _mora_spans(self, u, seg: Segment) -> list[tuple[int, int]] | None:
        """Chunk spans from the engine's morae when the line was sent as kanji text: the line is cut into
        pieces (gap, chunk, gap, chunk…), each piece's mora count is asked from the engine, and the counts
        must add up to exactly the morae pronounced; then chunk k covers its own run of timed morae."""
        if not seg.units or seg.sent != u["text"] or not seg.voice:
            return None
        voice = self.cfg.voices.get(seg.voice)
        morae_units = [x for x in seg.units if x.text != "、"]
        if voice is None or not morae_units:
            return None
        text, pieces, pos = u["text"], [], 0
        for ch in u.get("chunks", []):
            a = text.find(ch["text"], pos)
            if a < 0:
                return None
            pieces += [(text[pos:a], None), (ch["text"], len(pieces) // 2)]
            pos = a + len(ch["text"])
        pieces.append((text[pos:], None))
        counts = []
        for piece, _ in pieces:
            if not _DROP.sub("", piece):
                counts.append(0)
                continue
            m = self.cache.morae(piece, voice)
            if m is None:
                return None
            counts.append(len(m))
        if sum(counts) != len(morae_units):
            return None
        spans, k = [], 0
        for (piece, idx), n in zip(pieces, counts):
            if idx is not None:
                if n == 0:
                    return None
                spans.append((morae_units[k].start_ms, morae_units[k + n - 1].end_ms))
            k += n
        return spans

    def _chunk_span(self, u, ch, seg: Segment) -> tuple[int, int, str]:
        """Chunk start/end on the lesson timeline: exact from engine units, else from the engine's morae,
        else estimated."""
        sent = seg.sent or ""
        times = char_times(sent, seg.units)
        target = ch["text"] if sent == u["text"] else ch.get("reading")
        if times and target and target in sent:
            a = sent.index(target)
            b = a + len(target) - 1
            return times[a][0], times[b][1], "engine-units"
        if getattr(self, "_spans_seg", None) is not seg:  # once per line (the object, not its id: ids are reused)
            self._spans_seg, self._spans = seg, self._mora_spans(u, seg)
        if self._spans is not None:
            c = u["chunks"].index(ch)
            return self._spans[c][0], self._spans[c][1], "engine-morae"
        # Estimate from morae over the line's text.
        text = u["text"]
        a = text.find(ch["text"])
        weights = [0.0 if _DROP.match(c) else (1.8 if _KANJI.match(c) else 1.0) for c in text]
        total = sum(weights) or 1.0
        dur = seg.end_ms - seg.start_ms
        before = sum(weights[:a]) if a >= 0 else 0.0
        inside = sum(weights[a:a + len(ch["text"])]) if a >= 0 else total
        return int(seg.start_ms + dur * before / total), int(seg.start_ms + dur * (before + inside) / total), "estimated"

    def _pack_lesson(self, content, approval, ranges, files, info) -> dict:
        les = json.loads(json.dumps(content["lesson"]))
        les.pop("targetDurationSec", None)
        rng = lambda s, e: {"audioId": "main", "startMs": int(s), "endMs": int(max(e, s + 1))}  # noqa: E731
        les["durationMs"] = info["durationMs"]
        les["audio"] = [{"id": "main", "role": "MAIN", "path": files["audio"], "durationMs": info["durationMs"], "bytes": info["bytes"], "sha256": info["sha256"]}]
        for i, u in enumerate(les["utterances"]):
            s, e, _ = ranges["utterances"][i]
            u["audio"] = rng(s, e)
            for c, ch in enumerate(u.get("chunks", [])):
                ch["audio"] = rng(*ranges["chunks"][(i, c)])
        q = les["questions"][0]
        if ranges["prompt"]:
            q["promptAudio"] = rng(*ranges["prompt"])
        for o in q["options"]:
            if o["id"] in ranges["options"]:
                o["audio"] = rng(*ranges["options"][o["id"]])
        les["review"] = {"status": "APPROVED", "reviewedBy": approval.get("reviewer", ""), "approvedAt": (approval.get("approvedAt") or "")[:10]}
        return les


def asr_check(res: LessonAudio, asr, audio: np.ndarray, lesson: dict, threshold: float = 0.25) -> None:
    """Optional: transcribe each line's segment and compare with its text (not a proof of quality)."""
    for s in res.segments:
        if s.utterance is None:
            continue
        clip = audio[dsp.ms_to_samples(s.start_ms):dsp.ms_to_samples(s.end_ms)]
        heard = asr.transcribe(clip, dsp.SAMPLE_RATE)
        rate = cer(lesson["utterances"][s.utterance]["text"], heard)
        if rate > threshold:
            res.add("ASR_MISMATCH", REVIEW, f"utterance {s.utterance}", f"CER {rate:.2f}: heard {heard!r}")
