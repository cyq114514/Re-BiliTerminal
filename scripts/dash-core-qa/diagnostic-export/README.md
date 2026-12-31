# Old-version diagnostic device pilot (TEST ONLY)

Base e091900b106fcc51924d7b47ed773ca1ae121c22 + reviewed diagnostic implementation (R2 tree bce1353088694320ba2f957afff72006df0bcaa5). Re-check actual target tree and both debug APK hashes. This patch changes AndroidTest and standalone QA scripts/receiver; it is not a workflow or release instruction.

On one fresh hosted stock dash_core28 / emulator-5556 x86 guest:

    bash scripts/dash-core-qa/diagnostic-export/run.sh DEBUG TESTS DEBUG_SHA256 TESTS_SHA256 NEW_OUTPUT

The script validates APK identity, fences before installation, generates two valid fully decodable five-second tracks, and serves them with pinned synthetic TLS. Fresh local privacy opts out of unrelated uploads. The receiver is an independently signed disposable APK with separate UID, no network permission and exact read-only FileProvider URI checks.

The real PlayerActivity is fed a declared 12s presentation. IJK must render, progress and stop before its declared tail; do not force native completion or seed real terminal rows. The fixture waits at most 1200ms for the actual production trace before delivering index responses (the existing 1800ms prep timeout is unchanged). If linkage fails, mark unverified; if native errors or does not naturally finish early, record EARLY_COMPLETION_NOT_REPRODUCED.

Require source/real index anchors and actual both-track events, completion state/generation/disposition/closed, dropped>0 and bounded complete rows under explicitly synthetic qa_pressure. Deliberately block the disk worker for bounded time; when a selected snapshot is available in the real Settings chooser, advance a synthetic generation, release disk and prove different live journal SHA yet unchanged selected SHA. Independent receiver must return the selected SHA, read-only, distinct UID. Never emit PASS without both receipts.

NOT_RUN in this pilot: separate natural true-tail/replay control (existing naturalEndAndReplay lane), resume gesture, forced hard disk rejection, multi-export retention, API19/21, signed Release and physical device. No Android compile or actual device result follows from host syntax/parser/media tests. User's real video/root cause remains unknown. Keep failed output; no blind rerun or assertion relaxation.

Chooser touch transport: API28 system-owned chooser uses UiAutomation.injectInputEvent via the already-authorized instrumentation automation connection (real synchronous touchscreen DOWN/UP). Exact system title, recipient, window and hit rectangle are checked before each input. Failed/down-only input, ownership drift, and absent receiver remain red. No permission grant, direct recipient Intent, or accessibility ACTION_CLICK substitution. The host receipt additionally requires ordered CHOOSER_READY and CHOOSER_TOUCH. Run the dependency-free input sequencing control with javac --release 8 on VerifiedChooserTap.java plus VerifiedChooserTapHostTest.java; the host control does not prove Android injection.
