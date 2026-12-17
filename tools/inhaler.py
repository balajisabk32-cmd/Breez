"""Single-device, offline Grounding DINO Tiny experiment."""
import argparse
import json

import cv2
import numpy as np


class Inhaler:
    def __init__(self, path):
        import onnxruntime as ort
        options = ort.SessionOptions()
        options.intra_op_num_threads = 4
        self.model = ort.InferenceSession(path, options, providers=["CPUExecutionProvider"])
        # Frozen tokenizer output for "[CLS] asthma in ##hale ##r . [SEP]".
        ids = np.array([[101, 26180, 1999, 15238, 2099, 1012, 102]], dtype=np.int64)
        self.text = dict(input_ids=ids, attention_mask=np.ones_like(ids),
                         token_type_ids=np.zeros_like(ids), pixel_mask=np.ones((1, 800, 800), np.int64))

    def detect(self, frame):
        rgb = cv2.resize(frame, (800, 800))[:, :, ::-1].astype(np.float32) / 255
        rgb -= [.485, .456, .406]
        rgb /= [.229, .224, .225]
        logits, boxes = self.model.run(["logits", "pred_boxes"],
                                       dict(self.text, pixel_values=rgb.transpose(2, 0, 1)[None]))
        return best_box(logits[0], boxes[0], frame.shape)


def best_box(logits, boxes, shape):
    scores = logits[:, 1:5].max(axis=1)
    i = scores.argmax()
    confidence = float(1 / (1 + np.exp(-np.clip(scores[i], -80, 80))))
    cx, cy, w, h = boxes[i]
    height, width = shape[:2]
    corners = np.clip([cx-w/2, cy-h/2, cx+w/2, cy+h/2], 0, 1)
    if not np.isfinite(corners).all() or not np.isfinite(confidence):
        raise ValueError("Invalid detector output")
    box = np.rint(corners * [width, height, width, height]).astype(int).tolist()
    if confidence < .25 or box[0] >= box[2] or box[1] >= box[3]:
        box = None
    return dict(score=round(confidence, 5), box=box)


if __name__ == "__main__":
    from evaluate import samples

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("model")
    parser.add_argument("video")
    args = parser.parse_args()
    detector = Inhaler(args.model)
    for second, index, frame in samples(args.video):
        print(json.dumps(dict(second=second, frame=index, **detector.detect(frame))), flush=True)
