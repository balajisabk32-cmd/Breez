"""Experimental RoboCanes blue inhaler detector. One candidate per frame."""
from pathlib import Path

import cv2
import numpy as np

WEIGHTS = Path(__file__).with_name("blue_inhaler.npy")


def regions(frame):
    height, width = frame.shape[:2]
    scale = 480 / max(height, width)
    small = cv2.resize(frame, (max(1, round(width*scale)), max(1, round(height*scale))),
                       interpolation=cv2.INTER_AREA)
    hsv = cv2.cvtColor(small, cv2.COLOR_BGR2HSV)
    mask = cv2.inRange(hsv, (97, 66, 45), (129, 255, 255))
    mask = cv2.morphologyEx(mask, cv2.MORPH_CLOSE, np.ones((5, 5), np.uint8))
    contours, _ = cv2.findContours(mask, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
    for contour in contours:
        x, y, w, h = cv2.boundingRect(contour)
        if min(w, h) < 9 or max(w, h) < 17 or max(w, h) > 265:
            continue
        # Include the pale cap and exposed canister outside the blue component.
        a, b = max(0, x-round(.26*w)), max(0, y-round(.16*h))
        c, d = min(small.shape[1], x+round(1.26*w)), min(small.shape[0], y+round(1.16*h))
        sample = cv2.resize(small[b:d, a:c], (6, 6), interpolation=cv2.INTER_AREA) / 255.
        shape = [cv2.contourArea(contour)/(w*h), min(w, h)/max(w, h)]
        factors = [width/small.shape[1], height/small.shape[0]] * 2
        box = np.rint(np.array([a, b, c, d]) * factors)
        yield box.astype(int).tolist(), np.r_[sample.ravel(), shape]


def detect(weights, frame):
    best, margin = None, 0.
    for box, features in regions(frame):
        score = features @ weights[:-1] + weights[-1]
        if score > margin:
            best, margin = box, score
    return best
