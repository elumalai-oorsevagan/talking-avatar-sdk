#!/usr/bin/env python3
"""
Generates the sample app's bundled speech clip (project-owned, no third-party content):

  demo.wav            22.05 kHz mono PCM16: vowel-like tones separated by silent lip closures
  demo.visemes.json   SDK generic viseme format: [{"timeMs": 150, "viseme": "PP"}, ...]
  demo.json           manifest: audio + visemes + timed emotion cues

It is NOT speech. It exists so the sample can demonstrate the bundled-clip path
(asset → VisemeParsers.parseJson → speak) and measure P/B/M closure timing against the audio
clock with exactly known viseme times. Real speech needs a TTS provider with viseme output.

Usage:  python3 tools/samples/generate_sample_clip.py <output_dir>
"""
import json
import math
import struct
import sys
import wave
from pathlib import Path

RATE = 22050

# (closure viseme or None, vowel viseme, F1 Hz, F2 Hz, vowel ms)
# "ba ma pa · fo oo ee · ba pa ah · mi bo pa"
SYLLABLES = [
    ("PP", "AA", 730, 1090, 240), ("PP", "AA", 730, 1090, 200), ("PP", "AA", 730, 1090, 220),
    ("FF", "OH", 570, 840, 260), (None, "OU", 300, 870, 280), (None, "E", 530, 1840, 240),
    ("PP", "AA", 730, 1090, 220), ("PP", "AA", 730, 1090, 200), (None, "IH", 390, 1990, 300),
    ("PP", "IH", 390, 1990, 220), ("PP", "OH", 570, 840, 240), ("PP", "AA", 730, 1090, 360),
]
CLOSURE_MS = 110
GAP_MS = 70


def build():
    samples, visemes, t = [], [{"timeMs": 0, "viseme": "SIL"}], 0

    def silence(ms):
        nonlocal t
        samples.extend([0] * (RATE * ms // 1000))
        t += ms

    silence(200)
    for closure, vowel, f1, f2, ms in SYLLABLES:
        if closure:
            visemes.append({"timeMs": t, "viseme": closure})
            silence(CLOSURE_MS)
        visemes.append({"timeMs": t, "viseme": vowel})
        n = RATE * ms // 1000
        for i in range(n):
            time = i / RATE
            env = min(1.0, i / (RATE * 0.02), (n - i) / (RATE * 0.03))
            pulse = 0.55 + 0.45 * math.sin(2 * math.pi * 125 * time)
            v = env * pulse * (0.32 * math.sin(2 * math.pi * f1 * time) + 0.18 * math.sin(2 * math.pi * f2 * time))
            samples.append(int(v * 32767))
        t += ms
        visemes.append({"timeMs": t, "viseme": "SIL"})
        silence(GAP_MS)
    return samples, visemes, t


def main():
    out = Path(sys.argv[1] if len(sys.argv) > 1 else ".")
    out.mkdir(parents=True, exist_ok=True)
    samples, visemes, total = build()
    with wave.open(str(out / "demo.wav"), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(RATE)
        w.writeframes(struct.pack("<%dh" % len(samples), *samples))
    (out / "demo.visemes.json").write_text(json.dumps(visemes, indent=1) + "\n")
    manifest = {
        "title": "Viseme demo (synthetic tones, not speech)",
        "audio": "demo.wav",
        "visemes": "demo.visemes.json",
        "durationMs": total,
        "emotions": [
            {"timeMs": 0, "emotion": "Surprised", "intensity": 0.7},
            {"timeMs": total // 2, "emotion": "Happy", "intensity": 1.0},
        ],
    }
    (out / "demo.json").write_text(json.dumps(manifest, indent=2) + "\n")
    closures = sum(1 for v in visemes if v["viseme"] == "PP")
    print(f"wrote {out}/demo.wav ({total} ms, {closures} P/B/M closures)")


if __name__ == "__main__":
    main()
