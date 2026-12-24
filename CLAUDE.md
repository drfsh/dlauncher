# dLauncher

Read `TASKS.md` before anything else: what was agreed with the owner, how an install file has to be built and signed, what is left to do, and traps that cost hours. `README.md` explains every feature and what has been tested.

- Answer the owner in Persian. Guides are in Persian, code and comments in English.
- You have no phone, only the emulator. The owner installs the APK by hand; the phone is not connected to a computer any more.
- Every APK must carry the same signature as the last one (digest in `TASKS.md`) and a higher `versionCode`.
- Tests: `bash tools/emulator-tests/run.sh`, emulator only.
- This repository is public: never commit the signing key, an APK or anything personal.
