# Breez visual press detector

## Empty-hand practice

Run `python press.py --camera 0 --empty-hand`. The mirrored preview starts immediately.
The blue dot tracks your index fingertip and the orange dot tracks your thumb.
Open your fingers and pinch anywhere in the box. The arrows follow your fingers.
Keep the midpoint between the dots inside the box, including its edges and corners.
The box turns green and the label changes from Detecting to Pressed correctly.
Separate the fingers until the box turns blue, then pinch again. No waiting or
restart is needed. Holding the fingers closed counts once. Q or Esc closes the window. This is a gesture
demo only. It does not evaluate inhaler technique or export audio association events.

Desktop Python prototype for a placebo pMDI trainer. This measures a visible compression and release. It cannot confirm drug delivery or technique. No Android changes or clinical scoring.

## Run the included demo

Use Python 3.13 with Tk. In a fresh environment install dependencies with python -m pip install -r requirements.txt. Run these commands from the extracted folder.

```powershell
python press.py --video demo.avi --markers --no-hands --out demo-result.json
python press.py --video demo.avi --boxes 130 45 60 42 120 126 80 100 --vit --no-hands --out flow-result.json
python test_press.py -v
```

Both demos should report two visual press candidates at 500 and 1300 ms. The video is generated geometry with no real hand or person. Times are the midpoint of the observed compression interval. Events are emitted after release. The tests exercise development scenarios only.

## Laptop camera

```powershell
python press.py --camera 0 --out vision.json
```

On Windows run `python windows_cameras.py` to list DirectShow cameras. Choose the
HP webcam instead of OBS Virtual Camera. Close any earlier preview with Q first.
The live feed automatically brightens dim frames and warns on black input.
If the picture stays dark or grainy, open the lens shutter if fitted and add
light in front of the trainer. Software gain cannot recover a blocked lens.

1. Use a practice prop. Position the camera so the canister side and body are visible. Keep the moving region above the fixed region along the trainer axis. Hold at rest, then press Space.
2. The webcam stays live after Space. Hold the prop steady while dragging a box around a textured patch on the moving canister. Exclude fingers and fixed housing. Press Enter. The first box turns gold. Draw the second box on the fixed body directly below it and press Enter. Use two regions at least 12 by 12 pixels each with centers at least 45 pixels apart. Press R to restart selection. If setup fails, read the message and press Space to retry. Saved video pauses for selection.
3. Keep still until READY. The status describes tracking, not whether technique is correct. A candidate is counted after visible compression and release. R returns to setup if the display says UNKNOWN. Q finishes and saves JSON. The tool does not save camera video.
4. If tracking is unreliable, try two similar-sized round markers on a practice prop. Place a red dot on the moving portion and a blue dot on the body without obstructing motion. Avoid other red or blue objects. Run the command below. No selection boxes are needed.

```powershell
python press.py --camera 0 --markers --out markers.json
```

MediaPipe supplies finger proximity as extra evidence. Use --require-hand to reject cycles without a nearby hand. Without that flag, motion alone can emit a candidate. With --no-hands the program skips MediaPipe. Optional --vit adds an independent tracker check on the selected body in box mode. It is slower and never identifies the inhaler automatically. No network connection is required for inference. MediaPipe can attempt telemetry.

For saved constant-frame-rate footage use --video clip.mp4 instead of --camera 0. Add --preview to inspect frames. The first frame must show the unpressed trainer. Preview speed depends on processing speed. Use a different output filename for each run.

## What the detector checks

The box tracker uses forward/backward pyramidal Lucas-Kanade optical flow and estimates separate similarity transforms. It removes body translation, rotation and scale before measuring axial compression. Marker mode measures the changing distance between dots normalized by dot size. Neither approach can disambiguate all out-of-plane motion. If a marker disappears, a texture match fails, or the frame gap exceeds 200 ms, the pending cycle is discarded. Lost optical-flow tracks require a reset.

The initial threshold is 5.5% of the selected resting separation. Change it with --threshold 0.04 for example. The detector requires stable rest, multiple compressed frames, and a return toward baseline. A long hold above 2.4 seconds times out. All thresholds are engineering starting points. Occlusion, low frame rate, blur, unsteady zoom and small movements can cause missed or false candidates. No real-device accuracy has been measured.

## Audio V6

The included fuse_v5.py is the same association adapter used by V6. By default synchronization is disabled. Never invent a clock offset. Only supply measured timing values from the same capture session. For example, for a verified clip starting 80 ms into a session with 20 ms alignment uncertainty and a WAV starting at session zero:

```powershell
python press.py --video clip.mp4 --markers --session-id run1 --video-start-ms 80 --sync-error-ms 20 --out vision.json
python fuse_v5.py audio.json vision.json --session-id run1 --wav-start-ms 0
```

Vision outputs use session milliseconds. Keep audio timestamps relative to the WAV. Missing hand information means unknown. The camera-only command has no shared microphone clock. It cannot validate coordination. This module is separate from the face tracker.

## Model sources

- [Google MediaPipe Hand Landmarker](https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/1/hand_landmarker.task), float16 version 1. SHA256 FBC2A30080C3C557093B5DDFC334698132EB341044CCEE322CCF8BCF3607CDE1
- [OpenCV Zoo VitTrack](https://github.com/opencv/opencv_zoo/tree/main/models/object_tracking_vittrack), September 2023 ONNX. SHA256 2990F0B7CD44D92AFA48CD97DB6DE7BE113FC1D9594FDDB74E2725C10478E91D
