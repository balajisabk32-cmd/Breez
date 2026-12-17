"""Train and compare one-box inhaler detectors on RoboCanes COCO v2."""
import argparse
import hashlib
import json
import time
import zipfile

import cv2
import numpy as np

import blue_inhaler as blue
import pmdi


def read_split(archive, split):
    data = json.loads(archive.read(f"{split}/_annotations.coco.json"))
    target, = [c["id"] for c in data["categories"] if c["name"] == "inhaler"]
    boxes = {}
    for ann in data["annotations"]:
        if ann["category_id"] == target:
            x, y, w, h = ann["bbox"]
            if ann["image_id"] in boxes or not (0 <= x < x+w <= 640 and 0 <= y < y+h <= 640):
                raise ValueError("Expected one valid inhaler box at most per image")
            boxes[ann["image_id"]] = [x, y, x+w, y+h]
    for item in data["images"]:
        path = f"{split}/{item['file_name']}"
        if archive.getinfo(path).file_size > 5_000_000:
            raise ValueError("Unexpected image size")
        frame = cv2.imdecode(np.frombuffer(archive.read(path), np.uint8), cv2.IMREAD_COLOR)
        if frame is None or frame.shape != (640, 640, 3):
            raise ValueError(f"Unexpected image: {path}")
        yield frame, boxes.pop(item["id"], None)
    if boxes:
        raise ValueError("Missing images for annotations")


def dhash(frame):
    gray = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY)
    thumb = cv2.resize(gray, (9, 8), interpolation=cv2.INTER_AREA)
    return thumb[:, 1:] > thumb[:, :-1]


def iou(a, b):
    if a is None or b is None:
        return 0.
    w, h = [max(0, min(a[i+2], b[i+2])-max(a[i], b[i])) for i in (0, 1)]
    area = sum((r[2]-r[0])*(r[3]-r[1]) for r in (a, b))
    return w*h / (area-w*h)


def train(rows):
    features, labels = [], []
    for frame, truth in rows:
        for box, vector in blue.regions(frame):
            overlap = iou(box, truth)
            if .15 < overlap < .4:
                continue
            grid = vector[:-2].reshape(6, 6, 3)
            for crop in (grid, grid[:, ::-1], grid[::-1], grid[::-1, ::-1]):
                features.append(np.r_[crop.ravel(), vector[-2:]])
                labels.append(1 if overlap >= .4 else -1)
    if len(set(labels)) != 2:
        raise ValueError("Need both positive and negative candidates")
    svm = cv2.ml.SVM_create()
    svm.setKernel(cv2.ml.SVM_LINEAR)
    svm.setType(cv2.ml.SVM_C_SVC)
    svm.setC(3.)
    x = np.array(features, np.float32)
    svm.train(x, cv2.ml.ROW_SAMPLE, np.array(labels, np.int32))
    rho, _, _ = svm.getDecisionFunction(0)
    weights = np.append(-svm.getSupportVectors()[0], rho).astype(np.float32)
    assert np.array_equal(np.sign(x @ weights[:-1] + weights[-1]), svm.predict(x)[1].ravel())
    return weights


def evaluate(name, rows, detector):
    tp = tn = fp = fn = hits = 0
    elapsed = []
    for frame, truth in rows:
        start = time.perf_counter()
        box = detector(frame)
        elapsed.append((time.perf_counter() - start)*1000)
        if truth is None:
            tn += box is None
            fp += box is not None
        else:
            tp += box is not None
            fn += box is None
            hits += iou(box, truth) >= .5
    print(name, "TP TN FP FN", tp, tn, fp, fn, "IoU>=0.5", hits, "median ms", round(np.median(elapsed), 2))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("zip")
    args = parser.parse_args()
    with zipfile.ZipFile(args.zip) as archive:
        test = list(read_split(archive, "test"))
        hashes = np.stack([dhash(f) for f, _ in test])
        seen = {hashlib.sha256(f).digest() for f, _ in test}
        training = []
        for frame, truth in read_split(archive, "train"):
            digest = hashlib.sha256(frame).digest()
            if digest in seen or np.count_nonzero(hashes != dhash(frame), axis=(1, 2)).min() <= 5:
                continue
            seen.add(digest)
            training.append((frame, truth))
    print("Training images", len(training), "positives", sum(b is not None for _, b in training))
    weights = train(training)
    np.save(blue.WEIGHTS, weights)
    old = pmdi.load_detector()
    evaluate("White", test, lambda f: pmdi.candidate(old, f))
    evaluate("Blue", test, lambda f: blue.detect(weights, f))
