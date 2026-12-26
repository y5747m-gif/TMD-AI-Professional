#!/usr/bin/env python3
"""Validate the HandMotion AI personal gesture classifier.

This is the same math as app/src/main/java/com/handmotion/ai/ml/GestureEngine.kt
(FeatureExtractor + DtwClassifier). It does not train on a public gesture set
and it never reports accuracy from the samples used to build templates.

Constants must stay in lockstep with GestureMath in that file.
"""

from __future__ import annotations

import math
import random
import statistics
import sys
from dataclasses import dataclass, field

RESAMPLE_LENGTH = 24
BAND_FRACTION = 0.30
THRESHOLD_MULTIPLIER = 2.5
THRESHOLD_ADD = 0.08
MIN_THRESHOLD = 0.12
SINGLE_TEMPLATE_THRESHOLD = 1.5

WRIST = 0
MIDDLE_MCP = 9
INDEX_MCP = 5


def dist3(a, b):
    return math.sqrt((a[0] - b[0]) ** 2 + (a[1] - b[1]) ** 2 + (a[2] - b[2]) ** 2)


def hand_size(landmarks):
    size = dist3(landmarks[WRIST], landmarks[MIDDLE_MCP])
    if size < 1e-6:
        size = max(dist3(landmarks[WRIST], landmarks[INDEX_MCP]), 1e-6)
    return size


def trajectory(frames, mirror_left=False):
    origin = frames[0][WRIST]
    size = statistics.mean(hand_size(frame) for frame in frames)
    size = max(size, 1e-6)
    out = []
    for frame in frames:
        # Tests use right hands. mirror_left is part of the contract.
        sign = -1.0 if mirror_left else 1.0
        points = []
        for p in frame:
            points.append((
                sign * (p[0] - origin[0]) / size,
                (p[1] - origin[1]) / size,
            ))
        out.append(points)
    return out


def resample(frames, target=RESAMPLE_LENGTH):
    if not frames:
        return []
    if len(frames) == 1:
        return [frames[0] for _ in range(target)]
    if len(frames) == target:
        return frames
    out = []
    last = len(frames) - 1
    for i in range(target):
        t = i * last / (target - 1)
        i0 = int(t)
        i0 = max(0, min(last, i0))
        i1 = min(last, i0 + 1)
        frac = t - i0
        points = []
        for a, b in zip(frames[i0], frames[i1]):
            points.append((a[0] + (b[0] - a[0]) * frac, a[1] + (b[1] - a[1]) * frac))
        out.append(points)
    return out


def to_vector(frame):
    vec = []
    for x, y in frame:
        vec.append(x)
        vec.append(y)
    return vec


def frame_distance(a, b):
    n = min(len(a), len(b))
    return math.sqrt(sum((a[i] - b[i]) ** 2 for i in range(n)))


def dtw(a, b):
    n, m = len(a), len(b)
    if n == 0 or m == 0:
        return math.inf
    band = max(1, int(max(n, m) * BAND_FRACTION))
    inf = math.inf
    dp = [[inf] * (m + 1) for _ in range(n + 1)]
    dp[0][0] = 0.0
    for i in range(1, n + 1):
        j_start = max(1, i - band)
        j_end = min(m, i + band)
        for j in range(j_start, j_end + 1):
            cost = frame_distance(a[i - 1], b[j - 1])
            dp[i][j] = cost + min(dp[i - 1][j], dp[i - 1][j - 1], dp[i][j - 1])
    total = dp[n][m]
    if not math.isfinite(total):
        return inf
    return total / (n + m)


def vectors_of(frames, mirror_left=False):
    return [to_vector(frame) for frame in resample(trajectory(frames, mirror_left))]


def learn_threshold(templates):
    if len(templates) < 2:
        return SINGLE_TEMPLATE_THRESHOLD
    nearest = []
    for i, left in enumerate(templates):
        best = math.inf
        for j, right in enumerate(templates):
            if i == j:
                continue
            best = min(best, dtw(left, right))
        if math.isfinite(best):
            nearest.append(best)
    if not nearest:
        return SINGLE_TEMPLATE_THRESHOLD
    mean = statistics.mean(nearest)
    return max(max(mean * THRESHOLD_MULTIPLIER, mean + THRESHOLD_ADD), MIN_THRESHOLD)


@dataclass
class Gesture:
    id: str
    name: str
    templates: list
    threshold: float
    confidence_threshold: float = 0.20
    enabled: bool = True


@dataclass
class Sample:
    id: str
    gesture_id: str
    frames: list
    used_for_training: bool
    is_test_sample: bool


def train(samples, mirror_left=False):
    training = [s for s in samples if s.used_for_training and not s.is_test_sample and len(s.frames) >= 2]
    templates = [vectors_of(s.frames, mirror_left) for s in training]
    return templates, learn_threshold(templates)


def classify(frames, gestures):
    if len(frames) < 2:
        return None, None, 0.0, math.inf, 0.0
    best = None
    best_dist = math.inf
    for gesture in gestures:
        if not gesture.enabled or not gesture.templates:
            continue
        live = vectors_of(frames, False)
        for template in gesture.templates:
            distance = dtw(live, template)
            if distance < best_dist:
                best_dist = distance
                best = gesture
    if best is None:
        return None, None, 0.0, best_dist, 0.0
    threshold = best.threshold if best.threshold > 0 else SINGLE_TEMPLATE_THRESHOLD
    confidence = min(1.0, max(0.0, 1.0 - best_dist / threshold))
    accepted = math.isfinite(best_dist) and best_dist <= threshold and confidence >= best.confidence_threshold
    return (best.id if accepted else None), best.id, confidence, best_dist, threshold


def evaluate(expected_id, samples, gestures):
    """Official accuracy. Training samples are ignored even if passed in."""
    held_out = [s for s in samples if s.is_test_sample and len(s.frames) >= 2]
    if not held_out:
        return None, 0, 0, 0
    correct = 0
    false_det = 0
    for sample in held_out:
        detected, _, _, _, _ = classify(sample.frames, gestures)
        if detected == expected_id:
            correct += 1
        elif detected is not None:
            false_det += 1
    missed = len(held_out) - correct - false_det
    return correct / len(held_out), correct, false_det, missed


# ---- synthetic hand, right-handed, y grows downward ----

REST = [
    (0.00, 0.00),
    (0.22, -0.10), (0.32, -0.22), (0.40, -0.34), (0.46, -0.46),
    (0.16, -0.32), (0.16, -0.52), (0.16, -0.68), (0.16, -0.84),
    (0.04, -0.36), (0.04, -0.58), (0.04, -0.76), (0.04, -0.94),
    (-0.08, -0.34), (-0.08, -0.54), (-0.08, -0.68), (-0.08, -0.82),
    (-0.18, -0.28), (-0.18, -0.46), (-0.18, -0.58), (-0.18, -0.68),
]


def lerp(a, b, t):
    return (a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t)


def swipe(direction):
    def pose(t):
        dx, dy = direction
        return [(x + dx * t, y + dy * t) for x, y in REST]
    return pose


def pinch(t):
    pose = [list(p) for p in REST]
    meeting = ((pose[4][0] + pose[8][0]) / 2, (pose[4][1] + pose[8][1]) / 2)
    pose[4] = list(lerp(tuple(pose[4]), meeting, t * 0.9))
    pose[3] = list(lerp(tuple(pose[3]), meeting, t * 0.45))
    pose[8] = list(lerp(tuple(pose[8]), meeting, t * 0.9))
    pose[7] = list(lerp(tuple(pose[7]), meeting, t * 0.4))
    return [tuple(p) for p in pose]


def fist(t):
    pose = [list(p) for p in REST]
    for tip, pip in ((4, 2), (8, 6), (12, 10), (16, 14), (20, 18)):
        target = (pose[pip][0] * 0.35, pose[pip][1] * 0.25)
        pose[tip] = list(lerp(tuple(pose[tip]), target, t))
        pose[pip] = list(lerp(REST[pip], (REST[pip][0] * 0.55, REST[pip][1] * 0.4), t * 0.75))
    return [tuple(p) for p in pose]


def circle(t):
    ang = t * math.tau
    dx, dy = 0.22 * math.cos(ang), 0.22 * math.sin(ang)
    return [(x + dx, y + dy) for x, y in REST]


def render(pose, origin, scale, noise, rng):
    frames = []
    for x, y in pose:
        frames.append((
            origin[0] + scale * x + rng.gauss(0, noise),
            origin[1] + scale * y + rng.gauss(0, noise),
            rng.gauss(0, noise * 0.25),
        ))
    return frames


def make_sequence(pose_fn, rng, frames=None, noise=0.003, scale=None, origin=None):
    n = frames if frames is not None else rng.randint(18, 36)
    scale = scale if scale is not None else rng.uniform(0.28, 0.42)
    origin = origin if origin is not None else (rng.uniform(0.22, 0.72), rng.uniform(0.30, 0.78))
    seq = []
    for i in range(n):
        t = 0 if n == 1 else i / (n - 1)
        seq.append(render(pose_fn(t), origin, scale, noise, rng))
    return seq


@dataclass
class Report:
    lines: list = field(default_factory=list)
    failed: int = 0

    def check(self, name, ok, detail=""):
        status = "PASS" if ok else "FAIL"
        if not ok:
            self.failed += 1
        self.lines.append(f"[{status}] {name}" + (f" — {detail}" if detail else ""))

    def note(self, text):
        self.lines.append(text)


def main():
    rng = random.Random(7)
    report = Report()

    identical = vectors_of(make_sequence(swipe((0.35, 0.0)), rng, frames=24, noise=0.0, scale=0.35, origin=(0.4, 0.5)))
    self_dist = dtw(identical, identical)
    report.check("DTW of a sequence against itself is ~0", self_dist < 1e-6, f"distance={self_dist:.6f}")
    report.check("banded DTW reaches the endpoint", math.isfinite(self_dist))

    # Translation and scale must not define the gesture.
    base = make_sequence(swipe((0.36, 0.0)), rng, frames=28, noise=0.0, scale=0.30, origin=(0.25, 0.35))
    moved = make_sequence(swipe((0.36, 0.0)), rng, frames=22, noise=0.0, scale=0.48, origin=(0.70, 0.72))
    inv = dtw(vectors_of(base), vectors_of(moved))
    report.check(
        "same path is invariant to start position, scale, and frame count",
        inv < 0.05,
        f"distance={inv:.4f}",
    )

    classes = {
        "swipe_right": swipe((0.36, 0.0)),
        "swipe_left": swipe((-0.36, 0.0)),
        "swipe_up": swipe((0.0, -0.36)),
        "pinch": pinch,
        "fist": fist,
    }
    gestures = []
    library_samples = []
    for name, pose_fn in classes.items():
        training = [
            Sample(f"{name}-tr-{i}", name, make_sequence(pose_fn, rng, noise=0.004), True, False)
            for i in range(4)
        ]
        tests = [
            Sample(f"{name}-te-{i}", name, make_sequence(pose_fn, rng, noise=0.006), False, True)
            for i in range(4)
        ]
        templates, threshold = train(training)
        gestures.append(Gesture(name, name, templates, threshold))
        library_samples.extend(training + tests)
        report.note(f"  trained {name}: threshold={threshold:.3f} from {len(templates)} templates")

    # Training repetitions must not produce an official accuracy, even if they would score perfectly.
    only_training = [s for s in library_samples if s.gesture_id == "swipe_right" and not s.is_test_sample]
    acc, trials_correct, _, _ = evaluate("swipe_right", only_training, gestures)
    report.check(
        "accuracy is withheld when only training samples are available",
        acc is None,
        f"accuracy={acc}",
    )

    # And evaluate must ignore training samples mixed into the list.
    mixed = only_training + [s for s in library_samples if s.gesture_id == "swipe_right" and s.is_test_sample][:1]
    # Force that one test to be counted alone: 1 test + 4 training => trials effectively 1.
    acc_mixed, correct, false_det, missed = evaluate("swipe_right", mixed, gestures)
    report.check(
        "training samples mixed into evaluation are not counted as trials",
        acc_mixed is not None and (correct + false_det + missed) == 1,
        f"correct={correct} false={false_det} missed={missed}",
    )

    total_correct = 0
    total_trials = 0
    total_false = 0
    for name in classes:
        tests = [s for s in library_samples if s.gesture_id == name and s.is_test_sample]
        acc, correct, false_det, missed = evaluate(name, tests, gestures)
        total_correct += correct
        total_trials += len(tests)
        total_false += false_det
        report.check(
            f"held-out {name} is recognized as itself",
            acc is not None and acc >= 0.75 and false_det == 0,
            f"{correct}/{len(tests)} recognized, {false_det} false, {missed} missed, accuracy={acc}",
        )

    overall = total_correct / total_trials if total_trials else 0
    report.check(
        "overall held-out recognition stays class-separable",
        overall >= 0.9 and total_false == 0,
        f"{total_correct}/{total_trials} recognized, {total_false} false detections",
    )

    unknown = make_sequence(circle, rng, noise=0.004)
    detected, nearest, confidence, distance, threshold = classify(unknown, gestures)
    report.check(
        "an untrained movement is rejected rather than forced into a class",
        detected is None,
        f"nearest={nearest} distance={distance:.3f} threshold={threshold:.3f} confidence={confidence:.2f}",
    )

    report.note("")
    report.note("Official accuracy is the held-out figure above. It is not computed from training templates.")
    report.note("A perfect held-out score on a small set is still not described as '100% accurate'.")
    report.note(f"Failures: {report.failed}")

    text = "\n".join(report.lines) + "\n"
    out = __file__.replace("handmotion_classifier_test.py", "classifier_validation_report.txt")
    with open(out, "w", encoding="utf-8") as handle:
        handle.write(text)
    print(text, end="")
    return 1 if report.failed else 0


if __name__ == "__main__":
    sys.exit(main())
