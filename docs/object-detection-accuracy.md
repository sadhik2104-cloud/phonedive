# JARVIS camera object-detection pipeline

## Current on-device detector

The camera uses Google's MediaPipe EfficientDet-Lite0 INT8 object detector, trained on COCO. It localizes common objects and names supported COCO classes (for example: person, bottle, cup, chair, laptop, cell phone, dog, and car). It is not an unrestricted visual-recognition model: objects outside the model's 80 active COCO classes may be missed or mapped to a nearby class.

The 4.6 MB model is downloaded once from Google's MediaPipe model storage, stored in the app-private files directory, and SHA-256 verified before the runtime loads it. Detection itself runs locally on the phone. The existing "ASK JARVIS" action remains separate and only sends a frame when the user explicitly taps it.

## Detection and duplicate filtering

- Model score threshold: **0.55**.
- Maximum model results: **10** before app-side filtering.
- MediaPipe's model uses its internal `DetectionPostProcess` stage. Its Java task API does not expose the model's internal NMS IoU knob. JARVIS adds a second class-aware NMS pass at **0.50 IoU**: a lower-scoring box is removed when it overlaps a higher-scoring box of the same class at or above this IoU.
- Temporal association IoU: **0.30** over the latest four analyzed frames.
- Low-confidence detections must appear in at least two observations. Very high model scores (0.88 or higher) may appear immediately.
- Ranking weightage: **80% model score + 20% temporal agreement**. This ranking score is a heuristic, not a calibrated probability and does not alter the neural network weights.

The IoU implementation is unit-tested against a known overlapping-box example. The tests also cover class-aware suppression and temporal stability.

## Retraining / custom classes

The bundled COCO weights have **not** been retrained on Sadhik's camera images. Retraining requires a labeled dataset containing example images and a bounding box plus class label for each target object, split into training, validation, and test sets. No such dataset was supplied with this change, so claiming that the model was retrained or that its learned weights were tuned would be inaccurate.

For JARVIS-specific classes (for example, a particular machine part, needle plate, or product model), prepare labeled images for those exact classes and fine-tune/export a compatible LiteRT object-detection model with metadata. Replace the model file and its pinned SHA-256 only after validating it on a held-out test set.
