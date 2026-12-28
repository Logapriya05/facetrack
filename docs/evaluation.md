# Recognition evaluation

Measured on the owner's laptop on 2026-12-22 with `recognition-service/evaluate.py`. These are small academic tests,
not a biometric accuracy claim. The model is the existing Haar + LBPH pipeline, unchanged.

## How to reproduce
```bash
cd recognition-service
# public faces: LFW ("Labeled Faces in the Wild", funneled version, the copy scikit-learn downloads)
python prepare_public_faces.py --source <lfw_funneled folder> --out ../eval/public --known 20 --unknown 600
python evaluate.py --no-quality-gate --train ../eval/public/train --test ../eval/public/test
```
`prepare_public_faces.py` detects and quality-checks faces like the live service, keeps 200x200 grey crops, names folders
`PUB<number>_x` and splits known people's photos into train and test halves. Unknown people appear only in the test set.

## Results

**A. Public faces only:** 20 known people (705 training and 695 test crops) and 600 unknown people (1 crop each).

| Limit | Known person accepted correctly | Known person rejected | Known person taken for someone else | Unknown person accepted |
|---|---|---|---|---|
| 40 | 11% | 89% | 0% | 0% |
| 45 | 28% | 71% | 1% | 1% |
| 50 | 48% | 48% | 4% | 12% |
| 55 | 63% | 28% | 8% | 34% |
| 60 | 75% | 10% | 15% | 63% |

**B. The owner plus the public faces.** Trained on the owner's two older capture sessions (201 crops) and the 20 known public
people. Tested on 25 live webcam crops of the owner from a later session, and on the same 600 unknown people.

| Limit | Owner's later photos accepted | Unknown people accepted *as the owner* |
|---|---|---|
| 45 | 0% | 0 of 600 |
| 50 | 12% | 0 of 600 |
| 55 | 80% | 0 of 600 |
| 60 | 96% | 0 of 600 |

The owner's later photos were always matched to the owner (never to anyone else), but at distances of 50–56. Median
prediction time was about 100 ms per face on the laptop with 900 training crops.

**C. Lighting, pose and camera, with computer-generated faces** (`evaluate_conditions.py`, 2026-12-23, cloud build machine).
Faces from DigiFace-1M, which belong to no real person. 20 enrolled people (187 training photos, 340 other photos) and 100
people who are not enrolled. All 440 test photos pass the service's checks unchanged; each is then checked again after one
simulated change.

| Kind | Condition | Refused before matching | Closest match is the right person | Median distance | Accepted at 45 |
|---|---|---|---|---|---|
| none | unchanged | 0% | 60% | 65 | 2% |
| lighting | half as bright | 92% | 47% | 73 | 0% |
| lighting | quarter as bright | 100% | n/a | n/a | 0% |
| lighting | 1.5x as bright | 8% | 57% | 68 | 1% |
| lighting | light from one side | 71% | 51% | 69 | 0% |
| pose | head tilted 10 degrees | 40% | 56% | 70 | 0% |
| pose | head tilted 20 degrees | 79% | 26% | 80 | 0% |
| pose | turned away slightly (simulated) | 9% | 61% | 66 | 1% |
| pose | turned away more (simulated) | 12% | 62% | 67 | 1% |
| camera | half the resolution | 78% | 53% | 71 | 0% |
| camera | sensor noise | 8% | 3% | 88 | 0% |
| camera | strong JPEG compression | 7% | 59% | 72 | 0% |

"Closest match" counts only enrolled people's photos that reached matching. Where most photos are refused, that column rests on
few photos. **At the limit of 45 nobody was taken for someone else, and no unknown person was accepted, in any row.** Almost
every photo that reached matching would go to manual review.

The first run of this test found that the service compared faces at their original size, while all samples are stored at 200x200.
It now resizes first. On the unchanged photos that lowered the median distance from 73 to 65, and correct acceptance went from
0% to 2%. Parts A and B were measured on 200x200 crops, so the limit of 45 stays.

**Failure rate:** of 1,440 unfiltered photos, 63% were refused before matching: no face found 753, too blurry 132, too dark 23,
face too small 4, more than one face 1. This dataset varies pose, hair and lighting on purpose, so expect a lower rate from
someone facing a webcam. **Latency:** median 19 ms, 95th percentile 21 ms per check on the build machine with 187 training
photos. LBPH compares with every training photo, so time grows with enrollment (about 100 ms with 900 on the laptop).

Reproduce with `python evaluate_conditions.py` (about two minutes; reads the start of the dataset online and stores no image).
Dataset licence: non-commercial research.

**D. Accuracy at different limits, with computer-generated faces in many poses** (2026-12-23, build machine). The first 220 people of DigiFace-1M, which belong to
no real person, prepared by `load_demo_faces.py` the way the demo does. They are turned, tilted and lit very differently, so this is
a stress test, not an estimate for a classroom.

Photos refused before matching, out of 2,640:

| Outcome | Share |
|---|---|
| Usable | 37% |
| No face found (Haar only finds faces that look at the camera) | 51% |
| Too blurry (partly because these small images are enlarged) | 10% |
| Too dark | 2% |
| Face too small, or more than one face | under 1% |

With the usable ones, 17 known people (261 training, 249 test crops) and 170 unknown people:

| Limit | Known person accepted correctly | Known person taken for someone else | Unknown person accepted |
|---|---|---|---|
| 45 | 3% | 0% | 0% |
| 50 | 8% | 0% | 0% |
| 55 | 13% | 0% | 0% |
| 60 | 29% | 2% | 3% |

So strong changes in pose and light lead to a retake or a manual review, not to a wrong match. `prepare_public_faces.py` now prints the
refused shares for any set of photos.

## What this means
- The inherited limit of 60 accepts most unknown people as *someone* (63% here). It is not safe.
- **The limit is now 45** (`threshold_version` `interim-45-20261222`). On public faces, 1% of unknown people got through.
  The cost: a known person's photo from another day is usually sent to manual review.
- No single limit is both safe and convenient with LBPH. Enrolling more samples across days and lighting is the main way
  to improve the owner's acceptance rate.

- Dim or one-sided light and tilted heads mostly lead to a refused photo, so the student is asked to try again. The blur
  measure falls with brightness, so dim photos are often reported as "too blurry" (265 of 440 at half brightness).
- Noise is the dangerous case for matching: the photo passes the checks, but the closest person is almost always wrong. The
  distance also rises, so the limit still sends it to review.
- For a check-in: face the camera, keep the head level, and have light in front.

## Limitations
- Part C uses small generated faces, enlarged 1.5 times, and simulated changes. It shows which conditions hurt, not the rates
  to expect in a classroom.
- LFW photos are web press photos, not webcam frames from one classroom. Lighting, pose and camera differ.
- One enrolled real person (the owner) and 25 live test crops from one session; no other consenting classroom participants yet.
- No liveness check: a printed photo of an enrolled student is not detected.

## Part D: many check-ins at once (2026-12-23)
`scripts/load_test.py` through the backend, drawn faces, a model with 900 samples, 4 cores, about 108 ms per photo. "No answer" means
the backend stopped waiting after 5 seconds and the attempt went to manual review.

| Check-ins in the same moment | One photo at a time (before): slowest, no answer | 4 at a time (now): slowest, no answer |
|---|---|---|
| 25 | 3.0 s, 0 | 1.2 s, 0 |
| 50 | 5.8 s, 8 | 2.2 s, 0 |
| 100 | 5.5 s, 60 | 4.3 s, 0 |
| 200 | 5.9 s, 200 | 5.1 s, 81 |
