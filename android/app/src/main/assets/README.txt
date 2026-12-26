The on-device hand landmark model is not stored in git.

Before the first build, from the android/ directory, run:

    bash scripts/fetch_models.sh

That downloads hand_landmarker.task into this folder. Recognition runs
entirely offline from that file. HandMotion AI does not download it at runtime.
