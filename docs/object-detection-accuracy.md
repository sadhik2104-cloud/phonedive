# JARVIS camera object-detection pipeline

## Live detector

JARVIS supports an optional **YOLO11n ONNX** object detector, downloaded only when the user taps the YOLO11n button in Live Camera. The model is stored in the app-private files directory and SHA-256 verified before loading. The default camera preview remains available without downloading it.

The selected export uses a fixed `1×3×480×640` input and `1×84×6300` detection output for 80 COCO classes. It can identify common objects such as people, vehicles, bottles, chairs, laptops and phones. It is not a general visual recognizer and does not cover arbitrary machine parts or user-defined product classes.

**Model provenance and licence:** `unileon-robotics/YOLO11-ONNX`, file `yolo11n.onnx`, derived from Ultralytics YOLO11 weights. The export is listed as **AGPL-3.0**. Review the licence and attribution requirements before distributing a build that uses these weights.

## Confidence, duplicate filtering and temporal stability

- Default minimum model confidence: **0.55 (55%)**.
- The camera screen exposes a **20%–90% confidence slider**; the selected value is persisted locally and applied to both YOLO11n and the ML Kit fallback.
- Class-aware Non-Maximum Suppression (NMS) removes same-class duplicate boxes at **0.50 IoU**.
- Temporal matching uses **0.30 IoU** over the latest four analysed frames. A detection normally needs two observations; a score of **0.88 or higher** can appear immediately.
- The display ranking is **80% model score + 20% temporal agreement**. This is a stability heuristic, not a calibrated probability and does not modify the learned model weights.

## Bounding boxes and frame synchronization

YOLO output is decoded from `xywh` plus class scores. Letterbox padding is removed and the model coordinates are mapped back into the upright CameraX frame's pixel coordinates.

CameraX Preview and ImageAnalysis are grouped with a shared ViewPort. `ImageProxyTransformFactory` and `CoordinateTransform` map the detected boxes into PreviewView coordinates, accounting for crop, rotation and preview scale. Preview rendering stays independent from inference. `STRATEGY_KEEP_ONLY_LATEST`, bounded inference intervals and a camera timestamp gate discard old results rather than letting overlays trail behind the live image.

- YOLO11n inference request interval: **250 ms maximum rate (up to 4 analyses/s)**.
- ML Kit fallback request interval: **180 ms maximum rate**.
- Results more than **600 ms** behind the latest camera frame are discarded.
- The camera UI reports the measured inference update rate; this is not the camera sensor's capture FPS.

## Android acceleration and fallback

YOLO11n uses ONNX Runtime. The app registers Android **NNAPI** first and keeps ONNX Runtime CPU as a fallback. NNAPI can delegate supported operators to available Android CPU/GPU/neural accelerators; actual performance and operator coverage are device/model dependent. A successful NNAPI session setup does not guarantee that every operator runs on a hardware accelerator.

**TensorRT is not used on the Vivo Y29 5G Android build.** TensorRT is an NVIDIA inference runtime and is not a generic Android/MediaTek accelerator. The Android path is NNAPI with a CPU fallback.

## Accuracy and custom training

The YOLO11n file is a pretrained COCO checkpoint; it has **not** been retrained on Sadhik's camera images. A custom detector for a needle plate, machine component or specific product needs a separately labelled dataset with boxes and class names, a fine-tuned model export, and validation on unseen images. Until that is done, JARVIS must not claim those specialised classes are supported.

The older on-device ML Kit detector remains as a fallback if the optional YOLO model is not installed or fails to initialise. `ASK JARVIS` remains separate: a camera frame is shared with the configured AI provider only after the user explicitly taps the button.

