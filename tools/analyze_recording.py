#!/usr/bin/env python3
"""
analyze_recording.py — inspect a recording produced by the Android Rep Counter.

Given a `rep-rec-*.zip` (or its extracted .wav + .json), this script:
  1. Loads the audio and the live detector's event log + profile.
  2. Plots the waveform, spectrogram, and event markers.
  3. Re-runs the same band-limited spectral-flux detector offline on the audio
     using the SAVED profile parameters — so the live and offline results
     should agree closely. Discrepancies highlight streaming-specific artifacts
     (slow-decay normalization, peak-detection latency).
  4. Lets you experiment with different profile parameters via CLI flags.

Usage:
    uv run analyze_recording.py rep-rec-20260604-152345.zip
    uv run analyze_recording.py rec.zip --sq-band 1500 6000 --k 3.0

PEP 723 inline deps — works with `uv run`:
"""
# /// script
# requires-python = ">=3.10"
# dependencies = ["numpy>=1.24", "scipy>=1.10", "matplotlib>=3.7"]
# ///
import argparse
import json
import os
import tempfile
import zipfile
from pathlib import Path

import matplotlib.pyplot as plt
import numpy as np
from scipy.io import wavfile
from scipy.signal import stft


def load_bundle(path):
    """Accepts a zip path or a directory with the extracted files."""
    p = Path(path)
    if p.is_file() and p.suffix == ".zip":
        tmpdir = Path(tempfile.mkdtemp(prefix="rep-rec-"))
        with zipfile.ZipFile(p) as z:
            z.extractall(tmpdir)
        base = tmpdir
    else:
        base = p
    wavs = list(base.glob("*.wav"))
    jsons = list(base.glob("*.json"))
    if not wavs or not jsons:
        raise SystemExit(f"Could not find .wav + .json under {base}")
    fs, audio = wavfile.read(wavs[0])
    if audio.ndim > 1:
        audio = audio.mean(axis=1)
    audio = audio.astype(np.float32) / (np.iinfo(audio.dtype).max if np.issubdtype(audio.dtype, np.integer) else 1.0)
    meta = json.loads(jsons[0].read_text())
    return audio, fs, meta


def detect(x, fs, band, k_mad, floor, refractory_sec, n_fft=1024, hop=256):
    """Offline spectral-flux onset detection. Returns event times (s)."""
    f, ts, Z = stft(x, fs=fs, nperseg=n_fft, noverlap=n_fft - hop, padded=False)
    mag = np.abs(Z)
    sel = (f >= band[0]) & (f <= band[1])
    flux = np.sum(np.maximum(np.diff(mag[sel, :], axis=1), 0), axis=0)
    flux = flux / (flux.max() + 1e-9)
    flux_t = ts[1:]
    win = int(0.4 * fs / hop)
    half = win // 2
    thr = np.empty_like(flux)
    for i in range(len(flux)):
        seg = flux[max(0, i - half):min(len(flux), i + half)]
        med = np.median(seg); mad = np.median(np.abs(seg - med))
        thr[i] = max(floor, med + k_mad * mad)
    rf = int(refractory_sec * fs / hop)
    peaks = []; i = 0
    while i < len(flux):
        if flux[i] > thr[i]:
            lo, hi = max(0, i - rf), min(len(flux), i + rf + 1)
            if flux[i] == np.max(flux[lo:hi]):
                peaks.append(i); i += rf; continue
        i += 1
    return flux_t[peaks], flux_t, flux, thr


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("path", help="rep-rec-*.zip (or extracted folder)")
    ap.add_argument("--sq-band", nargs=2, type=float, default=None,
                    help="override squeeze band, e.g. --sq-band 3000 8000")
    ap.add_argument("--k", type=float, default=None, help="override k_mad")
    ap.add_argument("--refractory", type=float, default=None, help="override refractory sec")
    ap.add_argument("--floor", type=float, default=None, help="override floor")
    args = ap.parse_args()

    audio, fs, meta = load_bundle(args.path)
    p = meta["profile"]
    print(f"Device: {meta.get('device', '?')}   App: {meta.get('app_version', '?')}")
    print(f"Duration: {len(audio)/fs:.2f}s   sr: {fs}")
    print(f"Live profile: band=({p['squeeze_band_lo']:.0f},{p['squeeze_band_hi']:.0f}) "
          f"k={p['sq_k_mad']:.2f} refr={p['sq_refractory_sec']:.2f}s floor={p['sq_floor']:.2f}")
    summary = meta.get("summary", {})
    print(f"Live result: count={summary.get('count')} state={summary.get('state')} "
          f"cadence={summary.get('cadence_rpm'):.0f}rpm" if summary.get('cadence_rpm') else f"Live: {summary}")

    live_squeezes = [e["t"] for e in meta["events"] if e["kind"] == "squeeze"]
    live_releases = [e["t"] for e in meta["events"] if e["kind"] == "release"]
    print(f"Live events: {len(live_squeezes)} squeezes, {len(live_releases)} releases")

    # Offline re-run with saved (or overridden) params
    band = tuple(args.sq_band) if args.sq_band else (p["squeeze_band_lo"], p["squeeze_band_hi"])
    k = args.k if args.k is not None else p["sq_k_mad"]
    refr = args.refractory if args.refractory is not None else p["sq_refractory_sec"]
    floor = args.floor if args.floor is not None else p["sq_floor"]
    sq_t, ft, flux, thr = detect(audio, fs, band, k, floor, refr)
    print(f"Offline rerun: {len(sq_t)} squeezes with band={band} k={k} refr={refr}s")

    # Plot
    fig, axes = plt.subplots(3, 1, figsize=(14, 8), sharex=True,
                             gridspec_kw={'height_ratios': [1, 2, 1.5]})
    t = np.arange(len(audio)) / fs
    axes[0].plot(t, audio, lw=0.4, color="steelblue")
    for x in live_squeezes: axes[0].axvline(x, color="#e24b4a", alpha=0.8, lw=1.2)
    for x in live_releases: axes[0].axvline(x, color="#3498db", alpha=0.5, lw=0.8, ls="--")
    axes[0].set_ylabel("amp"); axes[0].set_title("waveform — live events overlaid")

    f, ts, Z = stft(audio, fs=fs, nperseg=1024, noverlap=768)
    Sdb = 20 * np.log10(np.abs(Z) + 1e-10)
    axes[1].pcolormesh(ts, f, Sdb, shading='gouraud', cmap='magma', vmin=-80, vmax=-10)
    axes[1].axhline(band[0], color="#e24b4a", lw=0.8, ls="--")
    axes[1].axhline(band[1], color="#e24b4a", lw=0.8, ls="--")
    axes[1].set_ylim(0, 12000); axes[1].set_ylabel("Hz"); axes[1].set_title("spectrogram")

    axes[2].plot(ft, flux, color="#e24b4a", lw=0.8, label="flux (offline)")
    axes[2].plot(ft, thr, color="gray", ls="--", lw=0.6, label="threshold")
    for x in live_squeezes: axes[2].axvline(x, color="#e24b4a", alpha=0.3, lw=0.8)
    for x in sq_t:
        axes[2].plot(x, flux[np.argmin(np.abs(ft - x))], "v", color="#1d9e75", ms=8)
    axes[2].set_ylim(-0.05, 1.1); axes[2].set_xlabel("time (s)"); axes[2].set_ylabel("flux")
    axes[2].legend(); axes[2].set_title(f"flux + offline detections (green ▼ {len(sq_t)} reps)")

    plt.tight_layout()
    out = Path(args.path).with_suffix(".png")
    plt.savefig(out, dpi=110)
    print(f"\nPlot saved to {out}")


if __name__ == "__main__":
    main()
