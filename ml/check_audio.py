"""Smoke-test the saved RDA model or classify a WAV in half-second blocks."""
import argparse
import csv
import io
import zipfile
from sklearn.metrics import confusion_matrix
from math import gcd
from pathlib import Path

import joblib
import numpy as np
from scipy.io import wavfile
from scipy.signal import resample_poly
from train import ROOT, CLASSES, features


def read_audio(path):
    rate, x = wavfile.read(path)
    dtype = x.dtype
    x = x.astype(float)
    if dtype == np.uint8:
        x = (x - 128) / 128
    elif np.issubdtype(dtype, np.signedinteger):
        x /= float(-int(np.iinfo(dtype).min))
    if x.ndim == 2:
        x = x.mean(axis=1)
    if not np.isfinite(x).all():
        raise ValueError("Invalid audio samples")
    if rate != 8000:
        divisor = gcd(rate, 8000)
        x = resample_poly(x, 8000 // divisor, rate // divisor)
    if len(x) < 4000:
        raise ValueError("Use a WAV with at least 0.5 seconds of audio")
    return np.clip(np.rint(x * 32768), -32768, 32767).astype(np.int16)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("wav", type=Path, nargs="?", help="Optional PCM WAV recording")
    parser.add_argument("--all-clips", action="store_true", help="Check all 2000 RDA short clips")
    args = parser.parse_args()
    classifier = joblib.load(ROOT / "models/event_gate.joblib")
    if args.all_clips:
        if args.wav:
            parser.error("Choose --all-clips or a WAV file")
        with zipfile.ZipFile(ROOT / "data/rda-benchmark.zip") as z:
            prefix = next(p for p in z.namelist() if p.endswith('/_a0/annotation.csv')).rsplit('/',1)[0]
            rows = list(csv.reader(z.read(prefix+'/annotation.csv').decode().splitlines()))
            blocks = [read_audio(io.BytesIO(z.read(prefix+'/'+r[0]))) for r in rows]
        actual = [r[1] for r in rows]
        pred = classifier.predict(np.stack([features(b) for b in blocks]))
        cm = confusion_matrix(actual,pred,labels=CLASSES)
        print("RDA short clips. Includes duplicates and possible source overlap.")
        print("Rows actual, columns predicted:", CLASSES)
        print(cm)
        for name, correct, total in zip(CLASSES, cm.diagonal(), cm.sum(axis=1)):
            print(f"{name}: {correct}/{total} ({correct/total:.2%})")
        print(f"Overall: {cm.trace()}/{cm.sum()} ({cm.trace()/cm.sum():.2%})")
        with (ROOT/'reports/short_clips.csv').open('w',newline='') as f:
            writer=csv.writer(f)
            writer.writerow(['file','actual','predicted'])
            writer.writerows((r[0],r[1],p) for r,p in zip(rows,pred))
        return
    if args.wav:
        x = read_audio(args.wav)
        n, remainder = divmod(len(x), 4000)
        blocks = x[:4000*n].reshape(n, 4000)
        labels = [f"{i/2:.2f}-{(i+1)/2:.2f} s" for i in range(n)]
        print(f"Complete half-second blocks: {n}. Unused tail: {remainder/8000:.3f} s")
    else:
        print("Example clips (possible training overlap). Drug = actuation sound.")
        labels = [c + "1.wav" for c in CLASSES]
        blocks = [read_audio(ROOT / "data/rda/_a0" / name) for name in labels]
    scores = classifier.predict_proba(np.stack([features(b) for b in blocks]))
    print("Input           Prediction   Model score (uncalibrated)")
    for label, row in zip(labels, scores):
        print(f"{label:16}{classifier.classes_[row.argmax()]:13}{row.max():.1%}")
    if not args.wav:
        with (ROOT / "reports/predictions.csv").open() as f:
            rows = list(csv.DictReader(f))
        print("\nPrior held-out predictions, separate from the example clips")
        for key in ("pred_date", "pred_folder"):
            correct = sum(r["actual"] == r[key] for r in rows)
            print(f"{key}: {correct}/{len(rows)} ({correct/len(rows):.2%})")


if __name__ == "__main__":
    main()
