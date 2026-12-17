"""Train on CDC mouth and spacer clips. Evaluate on a separate presenter."""
import argparse
import time

from pmdi import WEIGHTS, candidate, cv2, descriptor, load_detector, np

# Manually marked device centres, in 176x132 (mouth/distance) or 144x108
# (spacer) review thumbnails. None means no visible device.
MOUTH = {
    7:(62,50), 8:(52,65), 9:(59,71), 10:(52,74), 11:(47,78),
    12:(69,61), 13:(60,63), 14:(59,64), 15:(60,63), 16:(56,72),
    17:(45,55), 18:(47,54), 19:(49,51), 20:(51,47), 21:(31,80),
    23:(64,63), 24:(67,56), 25:(63,57), 26:(68,67), 27:(83,53),
    28:(85,54), 29:(83,54), 30:(85,54), 31:(90,55), 32:(86,54),
    **{s:(87,54) for s in range(33,44)}, 44:(87,38),
    **{s:(81,47) for s in range(45,52)},
}
SPACER = {
    15:(40,44), 16:(37,46), 17:(40,46), 18:(36,46), 19:(35,39),
    20:(24,89), 21:(24,89), 22:(14,83), 23:(24,88), 24:(20,85),
    **{s:(22,45) for s in range(26,37)},
    **{s:(39,45) for s in range(38,42)},
    **{s:(36,43) for s in range(43,60)},
}
DISTANCE = {
    15:(69,91), 16:(70,85), 17:(69,77), 18:(69,79), 19:(59,94),
    20:(54,129), 21:(61,72), 22:(90,53), 23:(80,47), 24:(61,80),
    **{s:(67,99) for s in range(25,31)}, 31:(82,69), 32:(87,54),
    **{s:(91,46) for s in range(33,42)}, 42:(89,55),
}


def frames(path, first, last):
    cap = cv2.VideoCapture(path)
    try:
        fps = cap.get(cv2.CAP_PROP_FPS)
        if not cap.isOpened() or not 1 <= fps <= 240:
            raise ValueError(path)
        index = 0
        for s in range(first, last+1):
            while index < round(s*fps):
                if not cap.grab():
                    raise ValueError(f"Missing sample {s} in {path}")
                index += 1
            ok, frame = cap.read()
            index += 1
            if not ok:
                raise ValueError(f"Missing sample {s} in {path}")
            yield s, frame
    finally:
        cap.release()


def train(mouth, spacer):
    rng = np.random.default_rng(17)
    hog = descriptor()
    positives, negatives = [], []
    for path, labels, width, side in [(mouth, MOUTH, 176, 26), (spacer, SPACER, 144, 21)]:
        for s, frame in frames(path, min(labels), max(labels)):
            if s not in labels:
                continue
            gray = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY)
            factor = gray.shape[1] / width
            centre = np.array(labels[s]) * factor
            for _ in range(12):
                size = round(side * factor * rng.uniform(.85, 1.2))
                shift = rng.uniform(-.09, .09, 2) * size
                crop = cv2.getRectSubPix(gray, (size, size), tuple(centre+shift))
                patch = cv2.resize(crop, (32, 32), interpolation=cv2.INTER_AREA)
                positives.extend([hog.compute(patch), hog.compute(cv2.flip(patch, 1))])
            for _ in range(55):
                size = int(rng.integers(64, 180))
                x, y = rng.integers([0, 0], gray.shape[::-1]-np.array([size, size]))
                if np.max(np.abs(centre - [x+size/2, y+size/2])) < size*.8:
                    continue
                patch = cv2.resize(gray[y:y+size, x:x+size], (32, 32), interpolation=cv2.INTER_AREA)
                negatives.append(hog.compute(patch))
    svm = cv2.ml.SVM_create()
    svm.setKernel(cv2.ml.SVM_LINEAR)
    svm.setType(cv2.ml.SVM_C_SVC)
    svm.setC(.1)
    y = np.array([1]*len(positives) + [-1]*len(negatives), np.int32)
    svm.train(np.vstack(positives+negatives), cv2.ml.ROW_SAMPLE, y)
    rho, _, _ = svm.getDecisionFunction(0)
    weights = np.append(-svm.getSupportVectors()[0], rho).astype(np.float32)
    assert np.mean(np.vstack(positives) @ weights[:-1] + weights[-1]) > 0
    np.save(WEIGHTS, weights)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("mouth", "spacer", "distance"):
        parser.add_argument(name)
    args = parser.parse_args()
    train(args.mouth, args.spacer)
    detector = load_detector()
    times = []
    present = false_alarms = localized = 0
    for s, frame in frames(args.distance, 11, 55):
        start = time.perf_counter()
        box = candidate(detector, frame)
        times.append(1000*(time.perf_counter()-start))
        if box is None:
            continue
        if s not in DISTANCE:
            false_alarms += 1
            continue
        present += 1
        x, y = np.array(DISTANCE[s]) * frame.shape[1] / 176
        localized += int(box[0] <= x < box[2] and box[1] <= y < box[3])
    print(f"Presence TP {present}, FP {false_alarms}, TN {17-false_alarms}, FN {28-present}")
    print(f"Device centre covered {localized}/28, median {np.median(times):.1f} ms")
