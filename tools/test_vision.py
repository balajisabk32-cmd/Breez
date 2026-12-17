import unittest
from unittest.mock import Mock

from vision import Trainer, cv2, face_fallback, landmarks, np
from pmdi import candidate, load_detector
import blue_inhaler as blue
from train_blue import iou


class InhalerTest(unittest.TestCase):
    def test_blue_model_and_bounds(self):
        weights = np.load(blue.WEIGHTS, allow_pickle=False)
        frame = np.zeros((320, 240, 3), np.uint8)
        self.assertIsNone(blue.detect(weights, frame))
        frame[0:30, 180:240] = [180, 90, 50]
        (box, vector), = blue.regions(frame)
        self.assertEqual(len(vector)+1, len(weights))
        self.assertEqual((box[1], box[2]), (0, 240))
        self.assertIsNone(blue.detect(np.zeros_like(weights), frame))

    def test_inhaler_overlap(self):
        box = [10, 10, 50, 50]
        self.assertEqual(iou(box, None), 0)
        self.assertEqual(iou(box, [50, 50, 60, 60]), 0)
        self.assertEqual(iou(box, [10, 10, 30, 50]), .5)

    def test_blank_and_narrow_frames(self):
        hog = load_detector()
        for shape in [(240, 320, 3), (600, 20, 3)]:
            self.assertIsNone(candidate(hog, np.zeros(shape, np.uint8)))

    def test_candidate_rescaled_to_input_pixels(self):
        hog = Mock()
        hog.detectMultiScale.return_value = np.array([[40, 20, 32, 32]]), np.array([.7])
        frame = np.full((480, 640, 3), [80, 110, 180], np.uint8)
        frame[64:80, 104:120] = 255
        self.assertEqual(candidate(hog, frame), [80, 40, 144, 104])

    def test_prompt_box(self):
        from inhaler import best_box
        logits = np.full((2, 7), -10.)
        logits[0, 0] = 10  # Ignore the special token.
        boxes = np.array([[.5, .5, 1., 1.], [.25, .5, .6, .5]])
        self.assertIsNone(best_box(logits, boxes, (100, 200))["box"])
        logits[1, 2] = 3
        self.assertEqual(best_box(logits, boxes, (100, 200))["box"], [0, 25, 110, 75])


class FaceTest(unittest.TestCase):
    def test_visibility_without_pose(self):
        frame = np.zeros((240, 320, 3), np.uint8)
        face, hand = Mock(), Mock()
        face.detect.return_value.face_landmarks = []
        face.detect.return_value.facial_transformation_matrixes = []
        hand.detect.return_value.hand_landmarks = []
        blank = landmarks(frame, face, hand, face_fallback())
        self.assertEqual(blank["faces"], 0)
        self.assertIsNone(blank["face_source"])
        detector = Mock()
        detector.detect.return_value = None, np.ones((1, 15))
        row = landmarks(frame, face, hand, detector)
        detector.setInputSize.assert_called_once_with((320, 240))
        self.assertEqual((row["faces"], row["face_source"]), (1, "yunet"))
        self.assertIsNone(row["pitch_deg"])

        face.detect.return_value.face_landmarks = [[], []]
        row = landmarks(frame, face, hand, detector)
        self.assertEqual(row["faces"], 2)
        detector.detect.assert_called_once()


class TrackingTest(unittest.TestCase):
    def setUp(self):
        rng = np.random.default_rng(7)
        self.scene = rng.integers(0, 100, (320, 400, 3), dtype=np.uint8)
        self.body = rng.integers(100, 255, (100, 50, 3), dtype=np.uint8)
        self.tracker = Trainer(self.frame(), [200, 125, 200, 205])

    def frame(self, offset=0, angle=0):
        frame = self.scene.copy()
        mat = cv2.getRotationMatrix2D((25, 50), angle, 1)
        mat[:, 2] += (175, 115 + offset)
        cv2.warpAffine(self.body, mat, (400, 320), dst=frame, borderMode=cv2.BORDER_TRANSPARENT)
        return frame

    def test_shakes(self):
        for i in range(49):
            frame = self.frame(round(16 * (np.cos(i * np.pi / 6) - 1)))
            self.assertAlmostEqual(self.tracker.update(frame, i / 24), 0, delta=1)
        self.assertEqual(self.tracker.summary(), dict(candidate_cycles=4, duration_s=2))

    def test_tilt(self):
        for deg in range(31):
            self.assertAlmostEqual(self.tracker.update(self.frame(angle=deg), deg / 24), deg, delta=2)

    def test_still(self):
        for i in range(25):
            self.tracker.update(self.frame(), i / 24)
        self.assertEqual(self.tracker.summary()["candidate_cycles"], 0)

    def test_lost(self):
        self.assertIsNone(self.tracker.update(self.scene, .1))
        self.assertIsNone(self.tracker.update(self.frame(), .2))
        self.assertIsNone(self.tracker.summary())

    def test_camera_motion(self):
        self.assertIsNone(self.tracker.update(np.roll(self.frame(), 6, axis=0), .1))

    def test_invalid_axis(self):
        with self.assertRaises(ValueError):
            Trainer(self.frame(), [1, 1, 2, 2])


if __name__ == "__main__":
    unittest.main()
