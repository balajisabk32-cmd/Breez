"""Offline camera experiment. Supply the trainer's top and base in frame zero."""
import argparse
import json
from pathlib import Path

import cv2
import mediapipe as mp
import numpy as np

FACE = Path(__file__).resolve().parents[1] / "app/src/main/assets/face_landmarker.task"
vision = mp.tasks.vision


def face_fallback():
    path = Path(__file__).with_name("yunet.onnx")
    return cv2.FaceDetectorYN.create(str(path), "", (640, 480), score_threshold=.8)


def landmarks(frame, face, hand, fallback):
    image = mp.Image(image_format=mp.ImageFormat.SRGB,
                     data=cv2.cvtColor(frame, cv2.COLOR_BGR2RGB))
    faces = face.detect(image)
    hands = hand.detect(image).hand_landmarks
    pitch = None
    if len(faces.facial_transformation_matrixes) == 1:
        m = faces.facial_transformation_matrixes[0]
        pitch = round(float(np.degrees(np.arctan2(m[2, 1], m[2, 2]))), 2)
    count = len(faces.face_landmarks)
    source = "mediapipe" if count else None
    if not count:
        # YuNet boxes establish visibility only. Never infer pitch from a box.
        fallback.setInputSize(frame.shape[1::-1])
        _, boxes = fallback.detect(frame)
        if boxes is not None and len(boxes):
            count, source = len(boxes), "yunet"
    return dict(faces=count, face_source=source, pitch_deg=pitch,
                hands=len(hands), index_tips=[[p[8].x, p[8].y] for p in hands])


class Trainer:
    def __init__(self, frame, axis):
        self.axis = np.array(axis, np.float32).reshape(2, 2)
        self.length = np.linalg.norm(self.axis[1] - self.axis[0])
        h, w = frame.shape[:2]
        if self.length < 30 or not ((self.axis >= 0) & (self.axis < [w, h])).all():
            raise ValueError("Select two visible points at least 30 pixels apart")
        self.gray = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY)
        mask = np.zeros_like(self.gray)
        inner = self.axis * .8 + self.axis.mean(axis=0) * .2
        cv2.line(mask, *inner.astype(int).tolist(), 255, int(self.length * .35))
        self.points = cv2.goodFeaturesToTrack(self.gray, 80, .01, 4, mask=mask)
        self.turns = []
        self.direction = 0
        self.extreme = (0., float(self.axis[:, 1].mean()))

    def update(self, frame, time):
        if self.points is None or len(self.points) < 6:
            return None
        gray = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY)
        pts, status, err = cv2.calcOpticalFlowPyrLK(self.gray, gray, self.points, None, winSize=(11, 11))
        valid = ((status == 1) & (err < 20)).ravel()
        old = self.points
        self.points = None  # Lost tracks require a fresh manual selection.
        if valid.sum() < max(6, len(old) * .6):
            return None
        mat, keep = cv2.estimateAffinePartial2D(old[valid], pts[valid])
        if mat is None or keep.sum() < max(6, valid.sum() * .7):
            return None
        axis = cv2.transform(self.axis[None], mat)[0]
        dx, dy = axis[1] - axis[0]
        if not .7 < np.hypot(dx, dy) / self.length < 1.3:
            return None
        if not ((axis >= 0) & (axis < gray.shape[::-1])).all():
            return None
        # Reject camera movement when the surrounding scene also moves.
        mask = np.full_like(gray, 255)
        cv2.line(mask, *self.axis.astype(int).tolist(), 0, int(self.length * 1.5))
        bg = cv2.goodFeaturesToTrack(self.gray, 40, .01, 8, mask=mask)
        if bg is None:
            return None
        moved, found, error = cv2.calcOpticalFlowPyrLK(self.gray, gray, bg, None)
        shifts = (moved - bg)[(found == 1) & (error < 20)]
        if len(shifts) < 6 or np.linalg.norm(np.median(shifts, axis=0)) > 2:
            return None
        self.gray, self.axis = gray, axis
        self.points = pts[valid][keep.ravel() == 1]
        self.observe(time, float(axis[:, 1].mean()))
        return round(float(np.degrees(np.arctan2(dx, dy))), 2)

    def observe(self, time, y):
        # shortcut: vertical motion on a fixed camera, validate thresholds on trainer clips.
        delta = y - self.extreme[1]
        if delta * self.direction > 0:
            self.extreme = time, y
        elif abs(delta) >= .15 * self.length:
            self.turns.append(self.extreme[0])
            self.direction = 1 if delta > 0 else -1
            self.extreme = time, y

    def summary(self):
        if self.points is None or len(self.points) < 6:
            return None
        times = self.turns + [self.extreme[0]]
        cycles = duration = run = 0
        for i in range(1, len(times)):
            run = run + 1 if .08 <= times[i] - times[i-1] <= .6 else 0
            if run and run % 2 == 0:
                cycles += 1
                duration += times[i] - times[i-2]
        return dict(candidate_cycles=cycles, duration_s=round(duration, 3))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("video")
    parser.add_argument("hand_model")
    device = parser.add_mutually_exclusive_group()
    device.add_argument("--pmdi", action="store_true", help="Experimental white trainer region")
    device.add_argument("--blue-pmdi", action="store_true", help="Experimental blue inhaler region")
    parser.add_argument("--axis", nargs=4, type=int, metavar=("X1", "Y1", "X2", "Y2"))
    args = parser.parse_args()
    cap = cv2.VideoCapture(args.video)
    fps = cap.get(cv2.CAP_PROP_FPS)
    ok, frame = cap.read()
    if not ok or not np.isfinite(fps) or fps <= 0:
        parser.error("Expected a readable constant-frame-rate video")
    tracker = Trainer(frame, args.axis) if args.axis else None
    fallback = face_fallback()
    if args.pmdi:
        from pmdi import candidate, load_detector
        detector = load_detector()
    elif args.blue_pmdi:
        from blue_inhaler import WEIGHTS, detect as candidate
        detector = np.load(WEIGHTS, allow_pickle=False)
    opts = vision.FaceLandmarkerOptions(base_options=mp.tasks.BaseOptions(model_asset_path=str(FACE)),
                                        num_faces=2, output_facial_transformation_matrixes=True)
    hand_opts = vision.HandLandmarkerOptions(base_options=mp.tasks.BaseOptions(model_asset_path=args.hand_model),
                                             num_hands=2)
    with vision.FaceLandmarker.create_from_options(opts) as face, \
            vision.HandLandmarker.create_from_options(hand_opts) as hand:
        i = 0
        while ok:
            row = landmarks(frame, face, hand, fallback)
            if args.pmdi or args.blue_pmdi:
                row["pmdi_candidate_xyxy"] = candidate(detector, frame)
            if tracker:
                row["tilt_deg"] = tracker.update(frame, i / fps)
            print(json.dumps(dict(t_ms=round(i * 1000 / fps), **row)))
            i += 1
            ok, frame = cap.read()
    cap.release()
    if tracker:
        print(json.dumps({"motion": tracker.summary()}))


if __name__ == "__main__":
    main()
