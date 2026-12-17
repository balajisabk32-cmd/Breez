import unittest

from vision import Trainer, cv2, np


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
