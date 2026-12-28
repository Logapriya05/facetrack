-- Held-out evaluation on 2026-12-22 (docs/evaluation.md): the inherited limit of 60 accepted 63% of unknown
-- people; 45 let about 1% through. Only the untouched seed row is changed, so a threshold an admin already
-- set by hand is never overwritten.
UPDATE recognition_models
SET distance_threshold = 45.000,
    threshold_version  = 'interim-45-20261222'
WHERE model_version = 'lbph-baseline'
  AND threshold_version = 'legacy-recognizer-py';
