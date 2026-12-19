# Memory Usage and Benchmarks

How much memory Panelglass uses with each translation engine, measured on a real phone: while reading, while
translating, in the background with the camera open, and after the app is cleared from Recents. Later sections cover
the on-device models on LiteRT-LM 0.20.1, the models we tried and dropped, and a few smaller checks.

For how the app trims memory and when it releases models, see
[ARCHITECTURE.md](ARCHITECTURE.md#concurrency-watchdogs--memory-budgets).

---

## Contents

- [Summary (LiteRT-LM 0.11, whole reader running)](#summary-litert-lm-011-whole-reader-running)
- [Test phone](#test-phone)
- [How we measured](#how-we-measured)
- [Per-engine runs](#per-engine-runs)
  - [Gemma 4 E2B (GPU)](#gemma-4-e2b-gpu)
  - [Qwen 2.5 1.5B (GPU)](#qwen-25-15b-gpu)
  - [Google ML Kit (on-device)](#google-ml-kit-on-device)
  - [Qwen 2.5 1.5B (CPU)](#qwen-25-15b-cpu)
- [Every On-Device Model, GPU and CPU (LiteRT-LM 0.20.1, 2026-12-16)](#every-on-device-model-gpu-and-cpu-litert-lm-0201-2026-12-16)
  - [Rejected: Qwen3 0.6B and 1.7B](#rejected-qwen3-06b-and-17b-added-then-removed-on-2026-12-17)
  - [Rejected: LFM3 1.7B](#rejected-lfm3-17b-added-then-removed-on-2026-12-17)
  - [Rejected: Qwen3.5 0.8B and 2B](#rejected-qwen35-08b-and-2b-tried-on-2026-12-17-never-added)
- [Benchmark matrix: CPU, GPU, float16 and MTP (LiteRT-LM 0.20.1, 2026-12-17)](#benchmark-matrix-cpu-gpu-float16-and-mtp-litert-lm-0201-2026-12-17)
- [Going to the background mid-translation](#going-to-the-background-mid-translation)
- [Second pass and manga-ocr (2026-10-17)](#second-pass-and-manga-ocr-2026-10-17)
- [Leak check (2026-10-30)](#leak-check-2026-10-30)
- [Whole-page scan: the 96 MB patch budget](#whole-page-scan-the-96-mb-patch-budget)
- [Engines side by side (LiteRT-LM 0.11)](#engines-side-by-side-litert-lm-011)
- [Other observations](#other-observations)
- [Reproducing](#reproducing)

---

## Summary (LiteRT-LM 0.11, whole reader running)

These numbers were taken on LiteRT-LM 0.11 with the whole reader running. On 0.20.1 the CPU path got much faster, and
it now runs about as fast as the GPU; for that comparison see
[Every On-Device Model](#every-on-device-model-gpu-and-cpu-litert-lm-0201-2026-12-16).

| Metric | Google ML Kit | Gemma 4 E2B (GPU) | Qwen 2.5 1.5B (GPU) | Qwen 2.5 1.5B (CPU) |
|---|---|---|---|---|
| Reader open, idle (app PSS) | 416 MB | 2,766 MB | 3,086 MB | 2,258 MB |
| Of which pinned (private dirty) | 325 MB | 2,422 MB | 2,786 MB | 597 MB |
| Translating, avg / peak (app PSS) | 580 / 723 MB | 2,859 / 3,081 MB | 3,327 / 3,425 MB | 2,504 / 2,598 MB |
| Of which GPU (peak graphics) | 119 MB | 1,998 MB | 2,563 MB | 130 MB |
| WebView renderer process | ~210 MB | ~180 MB | ~180 MB | ~200 MB |
| Lowest device `MemAvailable` | 2,665 MB | 1,303 MB | 732 MB | 2,578 MB |
| Background, camera open (app PSS) | 514 MB | 497 MB | 570 MB | 492–2,337 MB¹ |
| Model load time | Instant | 5.7 s (11.8 s cold) | 14.1 s | 0.9 s (5.7 s cold) |
| Generation time (4-bubble batch) | 0.5–0.8 s | 7–10 s | 3.7 s | 12.6 s |
| Cleared from Recents | Process killed, 100% of memory reclaimed | Process killed, 100% of memory reclaimed | Process killed, 100% of memory reclaimed | Process killed, 100% of memory reclaimed |

¹ If Home is pressed mid-generation, the model is released 5 s after the generation's last call. An idle model is
released at once.

What we took from this run:

- Loading Gemma 4 or Qwen takes the app from ~230 MB to ~2.8–3.1 GB of PSS, mostly GPU buffers.
- Qwen's file is smaller than Gemma 4's (1.6 GB vs. 2.6 GB), but its Q8 weights take ~2.5 GB on the GPU against
  ~1.9 GB for Gemma 4.
- Qwen on the CPU pins only 597 MB of private dirty memory, because the weights are memory-mapped clean pages. That
  leaves over 2.5 GB free on the device. On 0.11 it generated about 3× slower than on the GPU.
- Releasing the model when the UI is hidden (at once if idle, 5 s after its last call if busy) brings every engine
  down to ~500 MB. With that, the camera ran without Panelglass being killed.

---

## Test phone

| Property | Details |
|---|---|
| Device | Motorola Edge 60 Pro (`XT2507-2`) |
| SoC | MediaTek MT6897 (8 cores, arm64-v8a) |
| GPU | ARM Mali-G615 MC6, OpenGL ES 3.2 (driver r44p1) |
| Memory | 7.26 GiB physical RAM (`MemTotal`: 7,616,204 kB) + 5.4 GiB zRAM swap |
| Display | 1220 × 2712 px (450 dpi) |
| Android | Android 16 (API 36); the re-run was on Android 17 (API 37) |
| WebView | Android System WebView 153.0.8010.39 |
| Build | Panelglass debug build (`com.smnexstudio.panelglass.debug`) |

---

## How we measured

### Steps

1. Force-stop the app and note the device's `MemAvailable` as the baseline.
2. Cold-launch the app to its home screen (Sites).
3. Open the reader and let it pre-warm the engine, OCR and detector.
4. Translate 3 consecutive pages, 35 s apart.
5. Press Home, open the camera app and keep it open for 45 s.
6. Bring Panelglass back to the front and translate a page.
7. Swipe the app away in Recents and check that all memory comes back.

### What each column means

- **App PSS** (proportional set size): the main app process's memory footprint.
- **GPU (graphics)**: `GL mtrack` + `EGL mtrack`, which is where LiteRT-LM's OpenCL buffers live.
- **Private dirty**: memory only Panelglass uses and the kernel can't reclaim without swapping it to zRAM. We call
  this "pinned".
- **Native heap**: memory allocated by native code (ONNX Runtime, the CPU side of LiteRT-LM, bitmaps).
- **Device available** (`MemAvailable`): memory still free on the whole device.

---

## Per-engine runs

### Gemma 4 E2B (GPU)

Model `gemma-4-e2b-it.litertlm` (2.59 GB). Load time 5.7 s warm, 11.8 s cold.

| Step | App PSS | GPU (graphics) | Native heap | Swap (zRAM) | Device available |
|---|---|---|---|---|---|---|
| 0. Not running | — | — | — | — | 3,389 MB |
| 1a. Home screen | 230 MB | 36 MB | 25 MB | 0 MB | 3,417 MB |
| 1b. Reader, pre-warmed, idle | 2,766 MB | 1,912 MB | 429 MB | 55 MB | 1,644 MB |
| 2. Translating (avg / peak) | 2,859 / 3,081 MB | 1,998 MB | 591 MB | 192 MB | 1,303 MB |
| 3a. Background (5 s) | 538 MB | 56 MB | 259 MB | 104 MB | 3,226 MB |
| 3b. Camera open (15 s) | 497 MB | 46 MB | 231 MB | 103 MB | 2,259 MB |
| 3c. Camera open (45 s) | 497 MB | 46 MB | 231 MB | 103 MB | 2,240 MB |
| 3d. Back to the front (page turn) | 559 MB | 129 MB | 210 MB | 97 MB | 3,297 MB |
| 4. Cleared from Recents | process killed | — | — | — | 3,703 MB |

### Qwen 2.5 1.5B (GPU)

Model `qwen2.5-1.5b-instruct-q8.litertlm` (1.60 GB). Load time 14.1 s.

| Step | App PSS | GPU (graphics) | Native heap | Swap (zRAM) | Device available |
|---|---|---|---|---|---|---|
| 0. Not running | — | — | — | — | 3,656 MB |
| 1a. Home screen | 230 MB | 36 MB | 25 MB | 0 MB | 3,419 MB |
| 1b. Reader, pre-warmed, idle | 3,086 MB | 2,495 MB | 261 MB | 249 MB | 1,200 MB |
| 2. Translating (avg / peak) | 3,327 / 3,425 MB | 2,563 MB | 453 MB | 439 MB | 732 MB |
| 3a. Background (5 s) | 588 MB | 54 MB | 101 MB | 334 MB | 3,304 MB |
| 3b. Camera open (15 s) | 575 MB | 43 MB | 101 MB | 333 MB | 2,148 MB |
| 3c. Camera open (45 s) | 570 MB | 43 MB | 86 MB | 347 MB | 1,853 MB |
| 3d. Back to the front (page turn) | 3,316 MB | 2,504 MB | 255 MB | 406 MB | 1,348 MB |
| 4. Cleared from Recents | process killed | — | — | — | 3,853 MB |

### Google ML Kit (on-device)

On-device translation pack (~30 MB). Loads in under a second, with nothing to pre-load.

| Step | App PSS | GPU (graphics) | Native heap | Swap (zRAM) | Device available |
|---|---|---|---|---|---|
| 0. Not running | — | — | — | — | 3,413 MB |
| 1a. Home screen | 233 MB | 36 MB | 25 MB | 0 MB | 3,383 MB |
| 1b. Reader, idle | 416 MB | 104 MB | 88 MB | 0 MB | 3,006 MB |
| 2. Translating (avg / peak) | 580 / 723 MB | 119 MB | 321 MB | 0 MB | 2,665 MB |
| 3a. Background (5 s) | 571 MB | 43 MB | 304 MB | 1 MB | 2,577 MB |
| 3b. Camera open (45 s) | 514 MB | 29 MB | 299 MB | 61 MB | 1,874 MB |
| 3d. Back to the front (page turn) | 591 MB | 110 MB | 249 MB | 124 MB | 2,954 MB |
| 4. Cleared from Recents | process killed | — | — | — | 3,540 MB |

### Qwen 2.5 1.5B (CPU)

Model `qwen2.5-1.5b-instruct-q8.litertlm`, run on the CPU. Load time 0.9 s (the weights are memory-mapped).

| Step | App PSS | Private dirty | GPU (graphics) | Native heap | Device available |
|---|---|---|---|---|---|---|
| 1b. Reader, pre-warmed, idle | 2,258 MB | 597 MB | 120 MB | 418 MB | 2,940 MB |
| 2. Translating (avg / peak) | 2,504 / 2,598 MB | ~600 MB | 130 MB | 738 MB | 2,578 MB |
| 3b. Camera open (15 s) | 1,500 MB | — | 29 MB | 233 MB | 1,907 MB |
| 3d. Back to the front (page turn) | 512 MB | — | 106 MB | 42 MB | 3,251 MB |

App PSS reads 2.5 GB here, but 1.54 GB of it is `Other mmap`: private clean pages of the model file. When another
app (the camera, in this test) needs RAM, the kernel drops those pages straight away instead of swapping them. That is
why the CPU path leaves so much more memory to the rest of the phone.

---

## Every On-Device Model, GPU and CPU (LiteRT-LM 0.20.1, 2026-12-16)

Measured on the same Motorola with `LlmCompare` (CLAUDE.md › Diagnostics). Each model was loaded alone and warmed
up, then translated 17 invented lines (8 JA→EN, 4 KO→EN, 3 ZH→EN, 2 JA→ES). Models ran one at a time and outside the
pipeline, so no detector, OCR or WebView was in memory. Memory is the app process's own (`Debug.MemoryInfo`), with the
peak sampled every 300 ms. These numbers replace the GPU/CPU comparison above for the runtime upgrade: on 0.20.1 the
CPU path is far faster than it was on 0.11.

| Model (file) | Backend | App PSS | GPU | Pinned (private dirty) | Device available, lowest | Load | JA→EN, 8 lines | Usable lines (of 17) |
|---|---|---|---|---|---|---|---|---|
| Qwen 2.5 1.5B (1.6 GB) | GPU | 3,445 MB | 2,145 MB | 2,448 MB | 928 MB | 85 s cold | 14.8 s | 14 |
| Qwen 2.5 1.5B | CPU | 2,093 MB | — | 471 MB | 3,089 MB | 9 s | 16.1 s | 14 |
| Gemma 4 E2B (2.6 GB) | GPU | 2,479 MB | 1,602 MB | 2,027 MB | 1,647 MB | 9 s | 19.1 s | 16 |
| Gemma 4 E2B | CPU | 1,674 MB | — | 453 MB | 3,158 MB | 3 s | 15.7 s | 16 |

"Usable" is our reading of each reply against the meaning of the line. A wrong subject, object or negation is not
usable; a stiff but correct line is. On the CPU most of the PSS is the memory-mapped model file (clean pages the kernel
drops under pressure), so the pinned column is what other apps actually lose.

What the run showed:

- On the CPU, every model we offer pins under 0.5 GB and runs about as fast as on the GPU; Gemma 4 ran faster. The
  GPU pins 1.6–2.4 GB for as long as a model is loaded.
- Qwen 2.5's 2025 file doesn't run on LiteRT-LM 0.18 or later: every call failed. The file re-published for 0.18
  (same weights) runs on both backends.

The models below were tested the same way and not offered. Each section says why.

### Rejected: Qwen3 0.6B and 1.7B (added, then removed on 2026-12-17)

litert-community `Qwen3-0.6B` and `Qwen3-1.7B` (Apache-2.0, int4 block-32 `dynamic_wi4b32_afp32` files), run in the
same session as the table above, with thinking off:

| Model (file) | Backend | App PSS | GPU | Pinned (private dirty) | Device available, lowest | Load | JA→EN, 8 lines | Usable lines (of 17) |
|---|---|---|---|---|---|---|---|---|
| Qwen3 0.6B (328 MB) | GPU | 2,291 MB | 1,960 MB | 2,160 MB | 1,468 MB | 7 s | 8.0 s | 4 |
| Qwen3 0.6B | CPU | 1,829 MB | — | 1,331 MB | 2,228 MB | 6 s | 30.2 s | 4 |
| Qwen3 1.7B (932 MB) | GPU | 3,188 MB | 2,703 MB | 2,968 MB | 742 MB | 23 s | 13.5 s | 10 |
| Qwen3 1.7B | CPU | 2,380 MB | — | 1,231 MB | 2,345 MB | 13 s | 34.4 s | 10 |

Why we dropped them:

- They translate worse than Qwen 2.5: 4 and 10 usable lines against 14. Qwen3 0.6B misses the meaning of most lines
  (cake for bread, "Mina" for Minato, an invented "I don't know that"). It also copied the prompt's example answers
  onto real lines and wrote "Translation:" labels.
- They are no lighter. Qwen3 0.6B was billed as "ultra-low RAM", but not here: its file is small, yet it pins 2.0 GB
  on the GPU and 1.3 GB on the CPU (its XNNPACK weight cache). That is more than Qwen 2.5 or Gemma 4 on the CPU.
  Qwen3 1.7B pins 1.2 GB on the CPU. On the GPU it left 742 MB free on this 8 GB phone, the least of any model.
- They are slower on the CPU: 30–34 s for 8 lines against 16 s for Qwen 2.5.

If one of their files is still on a phone, the app deletes it at start (`LocalModel.RETIRED_FILES`).

### Rejected: LFM3 1.7B (added, then removed on 2026-12-17)

litert-community `LFM3-1.7B-LiteRT` (Liquid AI, LFM Open License v1.0, `mixed_int4_ekv2048`, 1.4 GB), run in the
same session as the table above, with thinking off:

| Model (file) | Backend | App PSS | GPU | Pinned (private dirty) | Device available, lowest | Load | JA→EN, 8 lines | Usable lines (of 17) |
|---|---|---|---|---|---|---|---|---|
| LFM3 1.7B (1.4 GB) | GPU | 2,275 MB | 1,736 MB | 2,091 MB | 1,022 MB | 12 s | 27.9 s | 14 |
| LFM3 1.7B | CPU | 1,902 MB | — | 374 MB | 2,898 MB | 6 s | 15.6 s | 14 |

It then ran a whole chapter in the reader (Pepper&Carrot episode 3, JA→EN, 10 screens), beside Qwen 2.5 and Gemma 4.
Its peak was 2.7 GB of app PSS on the CPU, with at least 2.3 GB of the phone free; on the GPU it was 3.1 GB, 1.9 GB of
it graphics memory, and the phone fell to 0.6 GB free.

Why we dropped it:

- It needed its own call shape. With thinking off it still reasoned over a numbered batch without streaming any of it
  (one batch ran 159 s, one line 116 s before the output cap) and never answered a batch in the numbered format, so
  every line was asked alone, framed as `Japanese: …` / `English:`. Asked a bare line, it replied to it as if spoken to.
- It translated worse than Qwen 2.5 on the chapter: about 10–12 wrong lines out of 37 against Qwen's 8–10, and slower
  on every screen (3.3–3.4 s a bubble on the CPU, 4.4 s on the GPU, against Gemma 4's 1.8–2.3 s).
- About a third of its lines came wrapped: in quotes, with a bracketed note ("or …", "past tense, polite"), a
  romanization, alternatives, or an explanation of the word instead of a translation. A cleanup brought that down to a
  few lines, but it also wrote replies about the line ("This is a heading/label note… Could you provide…") and made one
  up for a name.
- It is only about 0.2 GB lighter than Qwen 2.5 on the CPU, not enough to make it the choice for smaller phones.

If its file is still on a phone, the app deletes it at start (`LocalModel.RETIRED_FILES`).

### Rejected: Qwen3.5 0.8B and 2B (tried on 2026-12-17, never added)

litert-community `Qwen3.5-0.8B` and `Qwen3.5-2B` (Apache-2.0) at the revisions below. We side-loaded them and ran them
with `@file … QWEN15 thinks` (Qwen 2.5's numbered prompt, thinking off) on the same 17 lines. We didn't try the 4B
file (`mixed_int4`, 2.75 GB): it is too heavy for an 8 GB phone with the reader also running.

| File (revision) | Backend | App PSS | GPU | Pinned (private dirty) | Device available, lowest | Load | JA→EN, 8 lines | Usable lines (of 17) |
|---|---|---|---|---|---|---|---|---|
| 0.8B `mixed48_h1024` (487 MB, `3c9bcc8a`) | GPU | 1,424 MB | 939 MB | 1,254 MB | 2,307 MB | 12 s cold, 3.5 s; hung once in 4 | 12.0–13.6 s | 7 |
| 0.8B `mixed48_h1024` | CPU | 1,082 MB | — | 486 MB | 2,419 MB | 5 s | 10.7 s | 7 |
| 2B `int8_gpu_composite_v0200` (2.0 GB, `35ec1477`) | GPU | 4,028 MB | 3,186 MB | 3,820 MB | 446 MB | 14 s | 13.4 s | 11 |
| 2B `int8_gpu_composite_v0200` | CPU | 3,053 MB | — | 982 MB | 2,885 MB | 4 s | 18.5 s | 12 |
| 2B `int8` (2.1 GB, `35ec1477`) | CPU | 3,317 MB | — | 1,126 MB | 2,862 MB | 26 s | 15.6 s | 12 |

Why we dropped them:

- 0.8B translates poorly, and loading it on the GPU isn't reliable. It loses the meaning of most lines on both
  backends: 7 usable, with "Mina" for Minato, "I promised… why didn't I come?" and most Korean lines wrong. On the GPU,
  the first of four loads never finished creating its engine on this Mali GPU: 0% CPU inside the OpenCL setup, no
  error, for over 10 minutes. The next three loads took 12 s, then 3.5 s. Even then it ran no faster than on the CPU
  (12–14 s against 10.7 s for 8 lines) and pinned 1.25 GB against 486 MB.
- 2B is below Qwen 2.5 and uses twice its memory. It got 11–12 usable lines against 14 (a sword read as "black one",
  and "cheaper yesterday" for "cheaper than yesterday"). On the CPU it pins 1.0–1.1 GB against Qwen 2.5's 471 MB. On
  the GPU it pins 3.8 GB, which left 446 MB free on this 8 GB phone.
- Neither one beats a model we already offer.

---

## Benchmark matrix: CPU, GPU, float16 and MTP (LiteRT-LM 0.20.1, 2026-12-17)

Measured on the same Motorola with `LlmBench` (`@bench 3 fp16 mtp compare` in the `LlmCompare` trigger file, CLAUDE.md
› Diagnostics). The bench drives LiteRT-LM directly, outside the app's engines and pipeline, with the app's own
settings (thinking off, greedy sampling) and every reply capped at 128 tokens so decode lengths match. Each test ran 3
times; the tables give the medians. The short prompt is the 8 JA→EN lines of the compare set, numbered, in one call;
the long prompt is the same set repeated to 48 lines (about 700–770 tokens). The screen was on and the app in front for
the whole run (a locked phone throttled the first attempt to about a third of this speed).

The phone warmed up as the run went on, which matters for reading the tables: the battery was at 32 °C when Qwen 2.5
started, 39–41 °C during LFM3 and 41–42 °C during Gemma 4, with the thermal status touching 2 (moderate) between
tests. Gemma 4 ran last, on the hottest phone.

The tests:

- **A / B**: CPU / GPU cold, a new engine for every run (load, init and one short call).
- **C / D**: CPU / GPU warm, one engine and one untimed call first, then short calls.
- **F / E**: CPU / GPU warm, long prompt.
- **D16 / E16**: D and E with float16 activations (the runtime's default). A, B, D and E run float32 on the GPU.
- **G / H**: D and E with speculative decoding (MTP), float32.

"Pinned" is the peak private dirty memory; "Free" is the lowest the device's available memory fell during the runs.

"Usable (of 8)" scores the 8 JA→EN lines of each test's reply, read with the same rule as the 17-line tables (a wrong
subject, object or negation is not usable; stiff but right is). The bench never translates the other 9 lines, so a
17-line count exists only for the app's engines ([below](#through-the-apps-engines-17-lines)), and none for MTP. Each
test gave the same reply in all three runs. A long-prompt reply stops at the 128-token cap after about 9 of its 48
lines; its first 8 are scored. The lines that cost points were almost always the same three: 後ろは任せた ("I'm
counting on you to cover the rear"), reversed as "leave the rest/back to me" or flattened to "don't worry about the
rest"; 約束したじゃない ("we promised, didn't we"), turned into "I told you to come" or "why didn't I come"; and
母さんに怒られる (the speaker's mother), turned into "your mother" or, for Qwen 2.5, "I'll be late for the exam".

### Qwen 2.5 1.5B

| Test | Init | First token | Prefill | Decode | Total | App PSS | GPU | Pinned | Free | Usable (of 8) |
|---|---|---|---|---|---|---|---|---|---|---|
| A CPU cold | 0.82 s | 2.56 s | 153 tok @ 62 tok/s | 98 tok @ 11.7 tok/s | 10.8 s | 2,151 MB | 33 MB | 495 MB | 2,696 MB | 5 |
| C CPU warm | — | 2.49 s | 64 tok/s | 11.7 tok/s | 10.8 s | 2,148 MB | 33 MB | 483 MB | 2,896 MB | 5 |
| F CPU long | — | 12.86 s | 769 tok @ 60 tok/s | 128 tok @ 11.4 tok/s | 24.1 s | 2,220 MB | 33 MB | 580 MB | 2,778 MB | 7 |
| B GPU cold | 6.6 s | 1.48 s | 118 tok/s | 101 tok @ 5.4 tok/s | 20.7 s | 3,207 MB | 2,706 MB | 3,046 MB | 640 MB | 5 |
| D GPU warm | — | 1.51 s | 115 tok/s | 5.6 tok/s | 20.2 s | 3,201 MB | 2,704 MB | 3,034 MB | 652 MB | 5 |
| E GPU long | — | 5.77 s | 138 tok/s | 5.3 tok/s | 30.3 s | 3,150 MB | 2,729 MB | 2,856 MB | 747 MB | 0 |
| D16 GPU warm, float16 | — | 1.54 s | 108 tok/s | 8.3 tok/s | 14.2 s | 2,574 MB | 2,148 MB | 2,207 MB | 876 MB | 6 |
| E16 GPU long, float16 | — | 5.02 s | 157 tok/s | 8.4 tok/s | 20.3 s | 2,599 MB | 2,173 MB | 2,255 MB | 1,005 MB | 5 |

MTP: the engine fails to create (`LiteRtLmJniException`, "Failed to create engine"): the file has no MTP heads.

E (the GPU in float32, long prompt) answered all three runs in Chinese, numbered correctly, so it scores 0. The same
prompt in float16 (E16) and on the CPU (F) came back in English.

An earlier run the same night, with the battery at 37–38 °C, measured C at 12.6 s (decode 9.8 tok/s), D16 at 12.2 s
(decode 9.8 tok/s) and E16 at 16.4 s. The CPU slowed with the heat and the GPU in float16 did not, so on a warm phone
the two tie on short prompts and float16 wins on long ones.

### LFM3 1.7B (since removed)

Offered when this ran; dropped the same day ([why](#rejected-lfm3-17b-added-then-removed-on-2026-12-17)).

| Test | Init | First token | Prefill | Decode | Total | App PSS | GPU | Pinned | Free | Usable (of 8) |
|---|---|---|---|---|---|---|---|---|---|---|
| A CPU cold | 4.15 s | 3.62 s | 147 tok @ 41 tok/s | 100 tok @ 13.2 tok/s | 11.1 s | 1,874 MB | 37 MB | 392 MB | 3,004 MB | 7 |
| C CPU warm | — | 1.97 s | 78 tok/s | 13.3 tok/s | 9.4 s | 1,875 MB | 37 MB | 347 MB | 3,033 MB | 7 |
| F CPU long | — | 10.17 s | 703 tok @ 70 tok/s | 128 tok @ 11.8 tok/s | 21.1 s | 1,885 MB | 37 MB | 386 MB | 2,626 MB | 6 |
| B GPU cold | 8.3 s | 3.75 s | 41 tok/s | 5.5 tok/s | 22.0 s | 2,614 MB | 2,096 MB | 2,400 MB | 1,142 MB | 8 |
| D GPU warm | — | 3.75 s | 41 tok/s | 5.8 tok/s | 21.3 s | 2,598 MB | 2,091 MB | 2,343 MB | 1,048 MB | 8 |
| E GPU long | — | 13.19 s | 54 tok/s | 5.9 tok/s | 35.1 s | 2,603 MB | 2,102 MB | 2,353 MB | 1,055 MB | 7 |
| D16 GPU warm, float16 | — | 2.37 s | 67 tok/s | 6.0 tok/s | 19.0 s | 2,264 MB | 1,735 MB | 2,069 MB | 1,382 MB | 8 |
| E16 GPU long, float16 | — | 7.94 s | 90 tok/s | 5.8 tok/s | 30.0 s | 2,223 MB | 1,746 MB | 2,081 MB | 1,338 MB | 7 |

MTP: fails to create the engine, as for Qwen 2.5.

In this bench LFM3 answered the 8 numbered lines in one call, in the numbered format, in every run (thinking off,
128-token cap, the short system prompt above). That is not what the app's own prompt got from it (see the section
above, where it never answered a batch); whether the app could batch LFM3 again has not been tested.

### Gemma 4 E2B

| Test | Init | First token | Prefill | Decode | Total | App PSS | GPU | Pinned | Free | Usable (of 8) |
|---|---|---|---|---|---|---|---|---|---|---|
| A CPU cold | 0.92 s | 2.36 s | 141 tok @ 62 tok/s | 114 tok @ 11.2 tok/s | 12.5 s | 1,555 MB | 37 MB | 434 MB | 3,142 MB | 6 |
| C CPU warm | — | 2.23 s | 66 tok/s | 11.3 tok/s | 12.2 s | 1,550 MB | 37 MB | 433 MB | 3,177 MB | 6 |
| F CPU long | — | 6.58 s | 721 tok @ 111 tok/s | 128 tok @ 11.3 tok/s | 17.8 s | 1,590 MB | 37 MB | 423 MB | 3,176 MB | 6 |
| B GPU cold | 5.8 s | 1.34 s | 118 tok/s | 111 tok @ 6.8 tok/s | 17.5 s | 3,111 MB | 2,315 MB | 2,715 MB | 882 MB | 7 |
| D GPU warm | — | 0.91 s | 183 tok/s | 7.1 tok/s | 16.6 s | 3,104 MB | 2,311 MB | 2,707 MB | 814 MB | 7 |
| E GPU long | — | 2.47 s | 311 tok/s | 6.7 tok/s | 21.3 s | 2,978 MB | 2,359 MB | 2,644 MB | 862 MB | 6 |
| D16 GPU warm, float16 | — | 0.84 s | 197 tok/s | 7.9 tok/s | 15.0 s | 2,399 MB | 1,602 MB | 1,997 MB | 1,586 MB | 7 |
| E16 GPU long, float16 | — | 1.92 s | 402 tok/s | 7.8 tok/s | 18.3 s | 2,499 MB | 1,650 MB | 2,046 MB | 1,329 MB | 6 |
| G GPU warm, MTP | — | 0.88 s | 179 tok/s | 10.6 tok/s | 11.3 s | 3,418 MB | 2,636 MB | 3,054 MB | 781 MB | 7 |
| H GPU long, MTP | — | 2.42 s | 312 tok/s | 9.6 tok/s | 15.8 s | 3,498 MB | 2,684 MB | 2,970 MB | 781 MB | 6 |

The very first GPU engine took 67.2 s to initialise (the runs after it 5.8 s and 4.9 s): the GPU programs are built on
first use and cached in `cache/litertlm`. A user's first GPU start would wait about a minute.

With MTP the replies said the same as without it, a word or two apart ("will get angry" for "will be angry"), and
scored the same.

#### MTP in float16 (second run, 2026-12-17)

A second run measured Gemma 4 alone (`@bench 3 fp16 mtp quick`: no cold or float32-without-MTP tests), so float16,
MTP and both together were timed at one temperature. The battery stayed at 38 °C throughout, cooler than Gemma 4's
place at the end of the first run. Test C (CPU, 8 lines) ran while the phone was still locked (24.0 s, decode
6.5 tok/s) and is left out; the first run's 12.2 s is the CPU reference.

| Test | First token | Prefill | Decode | Total | App PSS | GPU | Pinned | Free | Usable (of 8) |
|---|---|---|---|---|---|---|---|---|---|
| F CPU long | 5.58 s | 721 tok @ 131 tok/s | 128 tok @ 13.2 tok/s | 15.2 s | 1,507 MB | 33 MB | 397 MB | 2,920 MB | 6 |
| D16 GPU warm, float16 | 0.70 s | 141 tok @ 241 tok/s | 112 tok @ 8.8 tok/s | 13.4 s | 2,375 MB | 1,599 MB | 1,989 MB | 1,436 MB | 7 |
| E16 GPU long, float16 | 1.71 s | 454 tok/s | 8.4 tok/s | 16.7 s | 2,449 MB | 1,646 MB | 1,984 MB | 1,438 MB | 6 |
| G GPU warm, MTP (float32) | 0.75 s | 210 tok/s | 12.6 tok/s | 9.5 s | 3,379 MB | 2,632 MB | 3,031 MB | 696 MB | 7 |
| H GPU long, MTP (float32) | 2.14 s | 352 tok/s | 11.6 tok/s | 13.2 s | 3,407 MB | 2,680 MB | 2,978 MB | 628 MB | 6 |
| **G16 GPU warm, MTP, float16** | 0.64 s | 246 tok/s | 14.6 tok/s | **8.3 s** | 2,579 MB | 1,791 MB | 2,191 MB | 1,380 MB | 7 |
| **H16 GPU long, MTP, float16** | 1.65 s | 456 tok/s | 13.0 tok/s | **11.5 s** | 2,431 MB | 1,839 MB | 2,011 MB | 1,155 MB | 6 |

- Float16 with MTP is the fastest setup measured on this phone: 8 lines in 8.3 s (8.2–8.4 s over the three runs) and
  the long prompt in 11.5 s, against 12.2 s and 15.2 s on the CPU. MTP raised decode by 66% over float16 alone (8.8 →
  14.6 tok/s), more than in float32.
- It pins about 2.2 GB, some 800 MB less than MTP in float32 and about 200 MB more than float16 without MTP, and left
  1.2–1.4 GB free on this 8 GB phone, against 0.6–0.7 GB with MTP in float32. The CPU still pins about 0.4 GB.
- The replies were the same in all three runs of each test and scored as the float32 ones did (7 of 8 short, 6 of 8
  long). The mother line read "my mother will scold me" on the short prompt and "If you fail …, your mother" (the
  wrong person) in the long one.
- The first GPU start of a new setup is still slow; the warm numbers above assume the engine is loaded.

### Through the app's engines (17 lines)

After each model's timings the same run did the usual 17-line compare through the app's own engines (the app's
prompt, notes and chunking; LFM3, since removed, one line per call; the GPU on float16, the app's setting on this Mali GPU since
`GpuPrecision`).

| Model | Backend | Load + warm-up | JA→EN, 8 lines | Usable (of 17) | App PSS | GPU | Pinned | Free |
|---|---|---|---|---|---|---|---|---|
| Qwen 2.5 1.5B | GPU, float16 | 9.9 s | 14.8 s | 11 | 2,653 MB | 2,148 MB | 2,498 MB | 1,187 MB |
| Qwen 2.5 1.5B | CPU | 3.5 s | 15.2 s | 13 | 2,116 MB | — | 466 MB | 2,973 MB |
| LFM3 1.7B | GPU, float16 | 11.5 s | 27.6 s | 14 | 2,263 MB | 1,737 MB | 2,082 MB | 1,282 MB |
| LFM3 1.7B | CPU | 6.4 s | 18.2 s | 14 | 1,865 MB | — | 357 MB | 2,945 MB |
| Gemma 4 E2B | GPU, float16 | 5.5 s | 15.1 s | 15 | 2,444 MB | 1,610 MB | 2,043 MB | 1,472 MB |
| Gemma 4 E2B | CPU | 2.3 s | 10.4 s | 13 | 1,562 MB | — | 447 MB | 3,079 MB |

"Usable" is read as in the section above; these counts come from this run's replies and are not directly comparable
with the 2026-12-16 ones (different day, and each judgement of a borderline line can go either way). The misses were
much the same everywhere: 後ろは任せた ("I'm counting on you to cover the rear") came out reversed or as "the rest" in
most replies, the Korean 검 (sword) became "black one" for Qwen 2.5 and Gemma 4 (LFM3 got it), the speaker's mother
became "your mom" for LFM3 and for Gemma 4 on the CPU, and the second JA→ES line failed for Qwen 2.5 and LFM3.

What the run showed:

- On the CPU the three models write at about the same speed (11–13 tok/s); they differ in how fast they read the
  prompt. Gemma 4 reads a long prompt nearly twice as fast as the others (111 against 60–70 tok/s) and is the lightest
  in memory (1.55 GB PSS, about 430 MB pinned), despite the largest file.
- The GPU in float32 writes at half the CPU's speed or less for every model (5.3–7.1 tok/s). Float16 recovers most of
  that for Qwen 2.5 (8.3 against 5.6 tok/s here; 9.8 on the cooler night run) and a little for Gemma 4 (7.9 against
  7.1), and nothing for LFM3 (6.0 against 5.8). Float16 also pins 0.3–0.8 GB less. This is why the app now runs the GPU
  in float16 on every GPU but Adreno (`GpuPrecision`, CLAUDE.md › Engines); float32 stays on Adreno for the digit bug.
- Float16 never translated worse than float32: the same usable count for LFM3 and Gemma 4, and better for Qwen 2.5 (6
  against 5 on the short prompt; 5 against 0 on the long one, where float32 answered in Chinese). Qwen 2.5's float16
  reply was the same on both nights.
- MTP loads only for Gemma 4. It lifts its GPU decode by about half (7.1 → 10.6 tok/s), making the 8 lines 11.3 s
  against 16.6 s, with the same usable count. It costs memory: about 3 GB pinned and 781 MB left free on this phone, too
  little to sit beside the reader. In float16 (second run above) MTP is faster still (8.3 s) and pins about 2.2 GB.
- On a normal screen the CPU is still the right default: as fast or faster than the GPU, with 1.5–2.6 GB less pinned.

---

## Going to the background mid-translation

What happens when the user presses Home while an on-device model is translating:

| Scenario | Before the fix | Now (`LocalEngines.onHidden`) |
|---|---|---|
| Home pressed after translation finished | Dropped to ~440 MB in under 5 s | The idle model is released at once: ~440 MB in under 5 s |
| Home pressed during generation | Kept 3.2 GB of GPU memory for 60+ s | The translation in progress finishes in the background, then after a 5 s grace period the model is unloaded |

The 5 s grace period (`releaseGraceMs`) lets the remaining bubbles of the current screen finish without a costly
reload, and still releases the memory soon if the user stays away from the app.

---

## Second pass and manga-ocr (2026-10-17)

Tested on Android 17 with the full pipeline: Japanese → English, `manga-ocr` on, and the `PP-OCRv6 tiny` second pass
on.

- manga-ocr adds ~250–380 MB of native memory for its ONNX Runtime sessions.
- The PP-OCRv6 second pass adds ~300 ms per frame and ~1.8 MB.
- With Qwen on the GPU, device available memory dropped to 426 MB, the lowest we saw. Android's low memory killer
  (LMK) still never killed the app.

---

## Leak check (2026-10-30)

We repeated screens to check that long reading sessions don't leak memory:

| Action | Activities | WebViews | Java heap | Native heap | Graphics | Total PSS |
|---|---|---|---|---|---|---|
| Cold start | 1 | 1 | 30.7 MB | 25.8 MB | 34.7 MB | 189 MB |
| Reader opened and closed 10× | 1 | 1 | 30.4 MB | 668 MB | 1,938 MB | 2,975 MB |
| Reader opened and closed 15× | 1 | 2 | 33.4 MB | 402 MB | 1,944 MB | 2,971 MB |
| Activity recreated 6× (font scale) | 2* | 2 | 28.6 MB | 27.7 MB | 1,929 MB | 2,834 MB |
| Studio chapter review 6× | 1 | 1 | 30.5 MB | 81.3 MB | 117 MB | 452 MB |

The Java heap stays flat across repeated cycles. Two cases are known and still open:

- The on-device model stays loaded after the reader closes. That is the Native heap and Graphics columns.
- The off-screen reader WebView keeps one activity and one WebView alive (the 2s, marked *).

Neither grows with more cycles.

---

## Whole-page scan: the 96 MB patch budget

During an automated whole-page scan:

- The usual pruning to 3 viewports is suspended, so patches stay visible when you scroll back.
- Patches are capped at 96 MB of decoded bitmaps (`ReaderViewModel.PAGE_PATCH_BUDGET_BYTES`).
- Above 96 MB, the patches farthest from the current viewport are dropped first.
- Bitmap pixels live in native memory, not the Java heap, so the budget doesn't show up in the Java heap column. The
  patches are dropped when the page changes or the reader closes.

---

## Engines side by side (LiteRT-LM 0.11)

From the 0.11 runs above. On 0.20.1 the CPU is about as fast as the GPU (see
[Every On-Device Model](#every-on-device-model-gpu-and-cpu-litert-lm-0201-2026-12-16)), so the speed column is out of
date for Qwen on the CPU.

| Engine | Memory (PSS) | Pinned memory | Generation speed | Suited to |
|---|---|---|---|---|
| Google ML Kit | Low (~600 MB) | Low (~300 MB) | under 1.0 s | Everyday reading, saving battery |
| Gemma 4 E2B (GPU) | High (~3.0 GB) | High (~2.4 GB) | ~7–10 s | Phones with 8 GB+ RAM |
| Qwen 2.5 1.5B (GPU) | Very high (~3.4 GB) | Very high (~2.8 GB) | ~3.7 s | Fast offline AI translation of dialogue |
| Qwen 2.5 1.5B (CPU) | Moderate (~2.5 GB) | Low (~600 MB) | ~12–18 s | Mid-range phones (6 GB RAM) |

---

## Other observations

1. File size doesn't predict memory. Qwen's 1.6 GB file takes ~2.5 GB of GPU memory, while Gemma 4's 2.6 GB file
   takes ~1.9 GB.
2. GPU memory stays pinned. Android can't swap GPU allocations (`GL mtrack`); only native clean pages and CPU-mapped
   files can be reclaimed while the app runs.
3. Swiping Panelglass away in Recents ends both the main app process and the WebView's sandboxed process, and all of
   their memory comes back.

---

## Reproducing

To repeat the memory runs on a connected phone:

```bash
# Set package name
P=com.smnexstudio.panelglass.debug

# Force stop and launch reader with Gemma 4
adb shell am force-stop $P
adb shell am start -n $P/com.smnexstudio.panelglass.MainActivity \
    --es url "https://example.com/manga/chapter-1" \
    --es engine GEMMA4_LOCAL

# Monitor model loading
adb logcat -s LocalLlmEngine:I | grep "LiteRT-LM loaded"

# Sample memory snapshot
adb shell dumpsys meminfo $P
adb shell grep MemAvailable /proc/meminfo

# Trigger camera stress test
adb shell am start -a android.media.action.STILL_IMAGE_CAMERA

# Clear cached patches first (a cached page never calls the engine):
#   adb shell run-as $P rm -rf cache/patches

# Run garbage collection and check object counts
adb shell run-as $P kill -10 $(adb shell pidof $P)
adb shell dumpsys meminfo $P | grep -E "Activities|Views|WebViews|Java Heap|Native Heap|Graphics|TOTAL PSS"
```
