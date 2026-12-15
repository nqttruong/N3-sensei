"""Audio of the source bank: every TTS request, then the lesson files.

1. Each of the bank's requests (tts_requests.jsonl) is synthesized with a fixed cast: one male voice, one female
   voice, one narrator (voice_role of the request), cut of its edge silence and set to the segment level. Each is
   written as its own file (segments/<audio_id>.wav + .opus) and checked: decodes, not empty, not silent, speech
   rate, the kana the engine read.
2. Each lesson's main file is assembled from full_audio_assembly (sequence + gap_ms): lead-in, segments, gaps,
   tail. Every segment's place in it is measured (not estimated). A chunk lesson's transfer sentence is its
   second file (it is heard on its own, after the drill).
3. Chunks are spans of the natural line (the bank prefers them to the separate chunk recordings): the engine's
   morae of each piece of the line give the boundaries, which are then moved to the quietest point nearby.
   The separate chunk and chunk-group recordings stay checked in segments/ as the fallback.

No mock: the provider must be a real voice engine.
"""
from __future__ import annotations

import json
import shutil
from dataclasses import dataclass, field
from pathlib import Path

import numpy as np

from listening_audio import dsp, metadata, readings
from listening_audio.build import LessonBuilder, Segment, morae
from listening_audio.cache import AudioCache
from listening_audio.tts import SynthesisRequest, Unit
from listening_audio.voices import VoiceConfig

from . import adapter

CAST = {"male": "m-adult-1", "female": "f-adult-1", "narrator": "narrator-1"}
LEAD_MS, TAIL_MS = 400, 600


@dataclass
class SegmentAudio:
    audio_id: str
    kind: str
    voice: str
    text: str
    audio: np.ndarray
    units: list[Unit] | None
    reading: str | None
    checks: dict = field(default_factory=dict)


@dataclass
class Report:
    segments: dict = field(default_factory=dict)
    lessons: dict = field(default_factory=dict)
    findings: list = field(default_factory=list)

    def add(self, severity: str, where: str, code: str, message: str):
        self.findings.append({"severity": severity, "where": where, "code": code, "message": message})

    @property
    def errors(self) -> list:
        return [f for f in self.findings if f["severity"] == "ERROR"]


class SeedSynth:
    def __init__(self, cache: AudioCache, cfg: VoiceConfig, out: Path, fmt: str = "opus"):
        if cache.provider.name == "mock":
            raise adapter.SeedError("mock audio is not allowed for the bank: use a real voice engine")
        self.cache, self.cfg, self.out, self.fmt = cache, cfg, Path(out), fmt
        self.builder = LessonBuilder(cache, cfg)
        self.report = Report()

    # ---- 1. one request ----

    def segment(self, req: dict, difficulty: int) -> SegmentAudio:
        voice = self.cfg.voices[CAST[req["voice_role"]]]
        style = self.cfg.styles["narrator" if req["voice_role"] == "narrator" else "polite"]
        speed = style["speed"] * self.cfg.difficulty_speed.get(difficulty, 1.0)
        syn = self.cache.get(SynthesisRequest(req["text_ja"], voice, speed=speed, pitch=style.get("pitch", 0.0),
                                              intonation=style.get("intonation", 1.0)))
        raw = syn.audio
        where = req["audio_id"]
        checks = {"rawRmsDbfs": round(dsp.db(dsp.rms(raw)), 1) if len(raw) else None}
        audio, cut = dsp.trim(raw)
        if len(audio) == 0 or dsp.db(dsp.rms(audio)) < -50:
            self.report.add("ERROR", where, "SILENT_SEGMENT", "the engine returned silence")
            audio = np.zeros(0, dtype=np.float32)
        else:
            audio = dsp.normalize_rms(audio, self.cfg.levels["segmentRmsDbfs"])
        dur = len(audio) / dsp.SAMPLE_RATE
        n = morae(req["text_ja"])
        checks.update({"durationMs": int(round(dur * 1000)), "morae": n, "moraPerSec": round(n / dur, 1) if dur else None,
                       "innerSilenceMs": dsp.longest_silence_ms(audio) if len(audio) else None, "engineReading": syn.reading})
        if dur and n >= 4 and not 3.5 <= n / dur <= 11:
            self.report.add("REVIEW", where, "SPEECH_RATE", f"{n / dur:.1f} morae/s")
        if checks["innerSilenceMs"] and checks["innerSilenceMs"] > 1200:
            self.report.add("REVIEW", where, "ABNORMAL_SILENCE", f"{checks['innerSilenceMs']} ms silence inside")
        for c in readings.check_line(req["text_ja"], None, syn.reading):
            if c.status == "mismatch":
                self.report.add("REVIEW", where, "READING_MISMATCH", f"{c.token}: expected {c.expected}; {c.detail}")
            elif c.status == "chosen":
                self.report.add("REVIEW", where, "READING_CHOSEN", f"{c.token}: {c.detail} of {c.expected}")
            elif c.status == "unconfirmed":
                self.report.add("REVIEW", where, "READING_UNCONFIRMED", f"{c.token}: {c.detail}")
        units = None
        if syn.units:
            shift = dsp.samples_to_ms(cut)
            units = [Unit(u.text, u.start_ms - shift, u.end_ms - shift) for u in syn.units]
        return SegmentAudio(req["audio_id"], req["kind"], voice.id, req["text_ja"], audio, units, syn.reading, checks)

    def write_segment(self, seg: SegmentAudio) -> dict:
        """segments/<id>.wav (master) and its encoded file, checked like a lesson file."""
        d = self.out / "segments"
        d.mkdir(parents=True, exist_ok=True)
        wav = d / f"{seg.audio_id}.wav"
        dsp.write_wav(wav, dsp.limit_peak(seg.audio, self.cfg.levels["peakCeilingDbfs"]) if len(seg.audio) else seg.audio)
        info = {"voice": seg.voice, "kind": seg.kind, "text": seg.text, **seg.checks}
        if len(seg.audio):
            enc = metadata.encode(wav, d / seg.audio_id, self.fmt)
            p = metadata.probe(enc)
            err = metadata.decode_errors(enc)
            info.update({"file": f"segments/{enc.name}", "encodedMs": p["durationMs"], "bytes": p["bytes"], "sha256": p["sha256"],
                         "codec": p["codec"], "decodes": not err})
            if err:
                self.report.add("ERROR", seg.audio_id, "DECODE_ERROR", err[:200])
            if abs(p["durationMs"] - seg.checks["durationMs"]) > 120:
                self.report.add("ERROR", seg.audio_id, "DURATION_MISMATCH", f"encoded {p['durationMs']} ms, master {seg.checks['durationMs']} ms")
        self.report.segments[seg.audio_id] = info
        return info

    # ---- 2. one lesson file ----

    def assemble(self, name: str, sequence: list[str], gap_ms: int, segs: dict[str, SegmentAudio]) -> tuple[np.ndarray, dict]:
        """(audio, places): places[audio_id] = (startMs, endMs) of its first occurrence, plus its units on the file."""
        parts, places, t = [dsp.silence(LEAD_MS)], {}, LEAD_MS
        for k, aid in enumerate(sequence):
            if k:
                parts.append(dsp.silence(gap_ms))
                t += gap_ms
            seg = segs[aid]
            start_samples = sum(len(p) for p in parts)
            parts.append(seg.audio)
            end = dsp.samples_to_ms(start_samples + len(seg.audio))
            if aid not in places:
                shifted = None if seg.units is None else [Unit(u.text, u.start_ms + dsp.samples_to_ms(start_samples), u.end_ms + dsp.samples_to_ms(start_samples)) for u in seg.units]
                places[aid] = (dsp.samples_to_ms(start_samples), end, shifted)
            t = end
        parts.append(dsp.silence(TAIL_MS))
        audio = dsp.limit_peak(np.concatenate(parts), self.cfg.levels["peakCeilingDbfs"])
        return audio, places

    def write_file(self, file_id: str, base: str, audio: np.ndarray, where: str) -> dict:
        (self.out / "wav").mkdir(parents=True, exist_ok=True)
        (self.out / "audio").mkdir(parents=True, exist_ok=True)
        wav = self.out / "wav" / f"{base}.wav"
        dsp.write_wav(wav, audio)
        enc = metadata.encode(wav, self.out / "audio" / base, self.fmt)
        p = metadata.probe(enc)
        err = metadata.decode_errors(enc)
        if err:
            self.report.add("ERROR", where, "DECODE_ERROR", err[:200])
        if dsp.clipped_ratio(audio) > 0:
            self.report.add("ERROR", where, "CLIPPING", f"{dsp.clipped_ratio(audio):.4%}")
        if dsp.db(dsp.rms(audio)) < -40:
            self.report.add("ERROR", where, "TOO_QUIET", "file below -40 dBFS")
        master_ms = dsp.samples_to_ms(len(audio))
        if abs(p["durationMs"] - master_ms) > 120:
            self.report.add("ERROR", where, "DURATION_MISMATCH", f"encoded {p['durationMs']} ms, master {master_ms} ms")
        return {"id": file_id, "role": "MAIN" if file_id == "main" else "EXTRA", "path": f"audio/{enc.name}",
                "durationMs": p["durationMs"], "bytes": p["bytes"], "sha256": p["sha256"],
                "_codec": p["codec"], "_lufs": metadata.loudness(enc), "_masterMs": master_ms}

    # ---- 3. chunks of a line ----

    def chunk_spans(self, rec: dict, line_place: tuple, voice: str, audio: np.ndarray) -> dict:
        start, end, units = line_place
        u = {"text": rec["utterances"][0]["text_ja"], "chunks": [{"text": c["text_ja"]} for c in sorted(rec["chunks"], key=lambda c: c["order"])]}
        seg = Segment("dialogue", start, end, utterance=0, voice=voice, text=u["text"], sent=u["text"], units=units)
        spans = self.builder._mora_spans(u, seg)
        method = "engine-morae"
        if spans is None:
            spans = [self.builder._chunk_span(u, ch, seg)[:2] for ch in u["chunks"]]
            method = "estimated"
            self.report.add("REVIEW", rec["id"], "CHUNK_TIME_ESTIMATED", "engine morae did not add up: chunk times estimated")
        out = {}
        lo, hi = dsp.ms_to_samples(start), dsp.ms_to_samples(end)
        line_db = dsp.db(dsp.rms(audio[lo:hi]))
        cuts = []
        for c, (cs, ce) in enumerate(spans):
            b = []
            for name, ms in (("start", cs), ("end", ce)):
                at = min(max(dsp.ms_to_samples(ms), lo), hi)
                if at in (lo, hi):
                    b.append((at, -120.0))
                    continue
                snapped, level = dsp.snap_to_quiet(audio, at)
                snapped = min(max(snapped, lo), hi)
                b.append((snapped, level))
                if level > line_db - 10:
                    self.report.add("REVIEW", f"{rec['id']} chunk {c}", "CHUNK_BOUNDARY_IN_SOUND",
                                    f"{name} cut at {dsp.samples_to_ms(snapped)} ms is {level:.0f} dBFS (line {line_db:.0f})")
            s_ms, e_ms = dsp.samples_to_ms(b[0][0]), dsp.samples_to_ms(b[1][0])
            cuts.append({"chunk": c, "method": method, "startMs": s_ms, "endMs": e_ms, "startDb": round(b[0][1], 1), "endDb": round(b[1][1], 1)})
            if e_ms - s_ms < 150:
                self.report.add("ERROR", f"{rec['id']} chunk {c}", "CHUNK_TOO_SHORT", f"{e_ms - s_ms} ms")
            chunk = sorted(rec["chunks"], key=lambda c: c["order"])[c]
            out[f"chunk:{chunk['id']}"] = {"file": "main", "startMs": s_ms, "endMs": max(e_ms, s_ms + 1)}
        # Spans follow one another without overlapping.
        for a, b2 in zip(cuts, cuts[1:]):
            if b2["startMs"] < a["endMs"]:
                self.report.add("ERROR", rec["id"], "CHUNK_OVERLAP", f"chunk {a['chunk']} ends after chunk {b2['chunk']} starts")
        return out, cuts

    # ---- everything ----

    def run(self, seed: dict, seed_dir: Path, only: set[str] | None = None) -> list[dict]:
        requests = {r["audio_id"]: r for r in seed["tts_requests"]}
        if len(requests) != len(seed["tts_requests"]):
            raise adapter.SeedError("tts request ids repeat")
        owner = {}
        for rec in seed["lessons"]:
            for aid in requests:
                if aid.startswith(rec["id"] + "-"):
                    owner[aid] = rec
        missing_owner = sorted(set(requests) - set(owner))
        if missing_owner:
            raise adapter.SeedError(f"requests of no lesson: {missing_owner[:5]}")
        segs: dict[str, SegmentAudio] = {}
        for aid, req in requests.items():
            rec = owner[aid]
            if only and rec["id"] not in only:
                continue
            segs[aid] = self.segment(req, rec["difficulty"])
            self.write_segment(segs[aid])
        lessons = []
        for rec in seed["lessons"]:
            if only and rec["id"] not in only:
                continue
            lessons.append(self.lesson(rec, segs, seed_dir))
        return lessons

    def lesson(self, rec: dict, segs: dict[str, SegmentAudio], seed_dir: Path) -> dict:
        lid = adapter.native_id(rec["id"])
        asm = rec["full_audio_assembly"]
        missing = [a for a in asm["sequence"] if a not in segs or not len(segs[a].audio)]
        if missing:
            self.report.add("ERROR", rec["id"], "MISSING_SEGMENT", f"{missing}")
            return {}
        audio, places = self.assemble(lid, asm["sequence"], asm["gap_ms"], segs)
        files = [self.write_file("main", lid, audio, rec["id"])]
        timeline = {aid: {"file": "main", "startMs": p[0], "endMs": p[1]} for aid, p in places.items()}
        info = {"sequence": asm["sequence"], "gapMs": asm["gap_ms"], "files": {}}
        if rec["type"] == "CHUNK_LISTENING":
            line = rec["utterances"][0]["audio_id"]
            spans, cuts = self.chunk_spans(rec, places[line], segs[line].voice, audio)
            timeline.update(spans)
            info["chunks"] = cuts
            t_id = rec["transfer"]["audio_id"]
            if t_id not in segs or not len(segs[t_id].audio):
                self.report.add("ERROR", rec["id"], "MISSING_SEGMENT", t_id)
                return {}
            t_audio, t_places = self.assemble(f"{lid}-transfer", [t_id], asm["gap_ms"], segs)
            files.append(self.write_file("transfer", f"{lid}-transfer", t_audio, rec["id"] + " transfer"))
            timeline[t_id] = {"file": "transfer", "startMs": t_places[t_id][0], "endMs": t_places[t_id][1]}
        for f in files:
            info["files"][f["id"]] = {k.lstrip("_"): v for k, v in f.items() if k != "id"}
        audio_entries = [{k: v for k, v in f.items() if not k.startswith("_")} for f in files]
        images = None
        if rec.get("visual"):
            src = seed_dir / rec["visual"]["image_path"]
            if not src.is_file():
                self.report.add("ERROR", rec["id"], "MISSING_IMAGE", str(src))
                return {}
            name = f"{lid}.png"
            (self.out / "images").mkdir(parents=True, exist_ok=True)
            shutil.copyfile(src, self.out / "images" / name)
            import hashlib
            images = [{"id": "scene", "path": f"images/{name}", "sha256": hashlib.sha256(src.read_bytes()).hexdigest(),
                       "altVi": rec["visual"]["description_vi"]}]
        try:
            lesson = adapter.to_lesson(rec, timeline, audio_entries, images)
        except adapter.SeedError as e:
            self.report.add("ERROR", rec["id"], "ADAPTER", str(e))
            return {}
        info["timeline"] = timeline
        self.report.lessons[lid] = info
        return lesson


def write_outputs(out: Path, lessons: list[dict], report: Report, provider, credits: list[str]) -> None:
    (out / "lessons").mkdir(parents=True, exist_ok=True)
    for old in (out / "lessons").glob("*.json"):
        old.unlink()
    for les in lessons:
        if les:
            (out / "lessons" / f"{les['id']}.json").write_text(json.dumps(les, ensure_ascii=False, indent=2), encoding="utf-8")
    rep = {"batch": "seed-001", "provider": provider.name, "engine": provider.fingerprint(), "mock": False,
           "note": "Source bank N3_Sensei_Listening_35_Bai (listening_seed.json); audio by seed.py", "credits": credits,
           "counts": {"lessons": sum(1 for les in lessons if les), "segments": len(report.segments),
                      "errors": len(report.errors), "review": sum(1 for f in report.findings if f["severity"] == "REVIEW")},
           "findings": report.findings, "segments": report.segments, "lessons": report.lessons}
    (out / "audio-report.json").write_text(json.dumps(rep, ensure_ascii=False, indent=2), encoding="utf-8")
