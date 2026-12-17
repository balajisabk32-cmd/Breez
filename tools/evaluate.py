"""Score face and hand presence against visually reviewed CDC samples."""
import argparse
import csv
import sys

from vision import FACE, cv2, face_fallback, landmarks, mp, vision

# Inclusive sample seconds, labelled from the decoded images.
# name, sample count, face interval, hand intervals
LABELS = [
    ("distance", 71, (5, 55), [(5, 10), (15, 42)]),
    ("mouth", 53, (4, 52), [(4, 5), (7, 52)]),
    ("spacer", 70, (5, 63), [(5, 12), (14, 61)]),
]


def scores(pairs):
    tp, tn, fp, fn = [pairs.count(pair) for pair in
                      [(True, True), (False, False), (False, True), (True, False)]]
    return (tp, tn, fp, fn, (tp + tn) / len(pairs),
            tp / (tp + fp) if tp + fp else None,
            tp / (tp + fn) if tp + fn else None,
            2 * tp / (2 * tp + fp + fn) if tp + fp + fn else None)


def samples(path):
    cap = cv2.VideoCapture(path)
    try:
        fps = cap.get(cv2.CAP_PROP_FPS)
        if not cap.isOpened() or not 1 <= fps <= 240:
            raise ValueError(f"Cannot read video or frame rate: {path}")
        i = second = 0
        while True:
            ok, frame = cap.read()
            if not ok:
                break
            if i == round(second * fps):
                yield second, i, frame
                second += 1
            i += 1
    finally:
        cap.release()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for arg in ["hand_model", "distance", "mouth", "spacer"]:
        parser.add_argument(arg)
    args = parser.parse_args()
    opts = vision.FaceLandmarkerOptions(base_options=mp.tasks.BaseOptions(model_asset_path=str(FACE)),
                                        num_faces=2, output_facial_transformation_matrixes=True)
    rows = []
    fallback = face_fallback()
    with vision.FaceLandmarker.create_from_options(opts) as face, \
            vision.HandLandmarker.create_from_model_path(args.hand_model) as hand:
        for name, count, (start, end), hands in LABELS:
            before = len(rows)
            for s, i, frame in samples(getattr(args, name)):
                result = landmarks(frame, face, hand, fallback)
                rows.append((name, s, i, int(start <= s <= end), int(result["faces"] == 1),
                             int(any(a <= s <= b for a, b in hands)), int(result["hands"] > 0),
                             result["face_source"]))
            if len(rows) - before != count:
                raise ValueError(f"{name}: expected {count} samples, check input and decoder")
    writer = csv.writer(sys.stdout, lineterminator="\n")
    writer.writerow("clip second frame face_label face_pred hand_label hand_pred face_source".split())
    writer.writerows(rows)
    print("clip model TP TN FP FN accuracy precision recall F1", file=sys.stderr)
    for group in ["distance", "mouth", "original", "spacer", "all"]:
        subset = [r for r in rows if group in ("all", r[0]) or
                  (group == "original" and r[0] != "spacer")]
        for model, k in [("face", 3), ("hand", 5)]:
            stats = scores([r[k:k+2] for r in subset])
            print(group, model, *stats[:4],
                  *("n/a" if x is None else f"{x:.2%}" for x in stats[4:]), file=sys.stderr)


if __name__ == "__main__":
    assert scores([(1, 1), (0, 0), (0, 1), (1, 0), (1, 0)]) == (1, 1, 1, 2, .4, .5, 1/3, .4)
    assert scores([(0, 0)])[4:] == (1, None, None, None)
    main()
