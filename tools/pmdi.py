"""Experimental held-pMDI region detector for the CDC training setup."""
from pathlib import Path

import cv2
import numpy as np

WEIGHTS = Path(__file__).with_name("pmdi.npy")


def descriptor():
    return cv2.HOGDescriptor((32, 32), (16, 16), (8, 8), (8, 8), 9)


def load_detector():
    hog = descriptor()
    hog.setSVMDetector(np.load(WEIGHTS, allow_pickle=False))
    return hog


def candidate(hog, frame):
    height, width = frame.shape[:2]
    scale = 320 / max(height, width)
    small = cv2.resize(frame, None, fx=scale, fy=scale, interpolation=cv2.INTER_AREA)
    gray = cv2.cvtColor(small, cv2.COLOR_BGR2GRAY)
    if min(gray.shape) < 32:
        return None
    rects, scores = hog.detectMultiScale(gray, .2, (4, 4), (0, 0), 1.15, 0)
    if not len(rects):
        return None
    # shortcut: white trainer partially surrounded by a hand in the CDC setup.
    # Replace with diverse labelled devices before enabling any scoring.
    hsv = cv2.cvtColor(small, cv2.COLOR_BGR2HSV)
    white = cv2.inRange(hsv, (0, 0, 140), (179, 65, 255))
    warm = cv2.inRange(hsv, (0, 45, 65), (26, 215, 255))
    x, y, w, h = rects.T

    def fraction(mask, inset):
        ii = cv2.integral(mask)
        a, b, c, d = x+inset, y+inset, x+w-inset, y+h-inset
        return (ii[d,c]-ii[b,c]-ii[d,a]+ii[b,a]) / ((c-a)*(d-b)*255)

    light = fraction(white, w//4)
    skin = fraction(warm, 0)
    valid = (light > .07) & (light < .55) & (skin > .2) & (w <= 72)
    if not valid.any():
        return None
    i = np.argmax(np.where(valid, scores + 3*light + skin, -np.inf))
    x, y, w, h = rects[i]
    return np.rint(np.array([x, y, x+w, y+h]) / scale).astype(int).tolist()
