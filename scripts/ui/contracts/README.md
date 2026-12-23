# Standard UI lane method contracts

Each JSON applies to one existing `ci.yml` emulator profile. `run-on-device.sh` selects it before installing the app and saves it as `method-contract.json` in the UI report. It checks the configured profile against the measured SDK and Wear characteristic, then passes the policy to the existing JUnit reporter. This does not start another emulator. The independent watch acceptance workflow and local diagnostic runs keep their own test selection; they do not inherit these four policies.

A required method is a concrete behavior (for example opening a search result or returning to the same scroll position), not proof of a whole module. A missing required method or unexpected skip invalidates the evidence; a failed assertion stays a failure. Only the named per-device skips are allowed, with their reasons. A skipped method is never counted as executed. Keep existing class checks and all other executed assertions. To change a method, profile, or allowed skip, document the reason, compare an actual device XML, and obtain independent review; do not add a class-wide exemption.

Historical JUnit evidence used for the first policies (not fresh device tests on this commit):

| Profile | Actual run | Executed / total | Conditional skips |
|---|---|---:|---|
| API 30 round Wear | [PR run](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/51069904964) | 65 / 66 | phone rotation |
| API 26 small phone | [PR run](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/51069904964) | 58 / 60 | circular list bounds, round live clock |
| API 30 square Wear | [main run](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/51026114871) | 40 / 42 | phone rotation, circular list bounds |
| API 29 standard phone | [main run](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/51026114871) | 37 / 38 | circular list bounds |

These profiles do not establish API 19/21 behavior, physical crown feel, real-account login or external CDNs. Local XML replay verifies the reporter, not a new emulator run.

## Functional contracts verified on the same product tree

The standard PR [run 51255767300](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/51255767300) tested merge candidate `bad3cb3e`; the [main run 51257939283](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/51257939283) tested `1fd909df`. The raw Git trees match (`a668666854636138a2c610d89c247eb523eb3e44`). Their actual JUnit reports contain:

| Profile | Artifact | Required methods | Passed / skipped | Focused crown software-gain test (#228) |
|---|---:|---:|---:|---:|
| Round watch, API 30 | 17630824193 | 17 | 73 / 1 | 2.915 s |
| Small phone, API 26 | 17629893486 | 13 | 65 / 2 | 1.673 s |
| Square watch, API 30 | 17631252403 | 11 | 46 / 2 | 1.316 s |
| Standard phone, API 29 | 17631672675 | 11 | 43 / 1 | 4.044 s |

All four run the reply-button touch (#220), honest count during normal pagination (#226), cross-episode writer target (#227), both account-owned badge tests (#212) and focus-sensitive software-gain steps (#228). Before #228's product fix the same [test-only run](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/51253958212) failed on its focused step on round API 30 and small API 26, with 41.5 instead of 42.5. We have not observed that old failure on the other two profiles. These are hosted event/Activity tests, **not** physical crown testing. Only ordinary round-watch and small-phone run the live heartbeat/reconnect fixture (#225); only round-watch runs the long-nickname marquee. The ordinary square/standard lanes do **not** claim those unexecuted behaviors. Named conditional skips remain skips, not passes; XML does not prove the skip reason beyond the reported method and reviewed lane rationale. Replaying an existing report does not run the emulator again.

The opt-in `[watch-regression]` square Wear run selects a larger set of test classes than ordinary square Wear. Its historical [actual XML, run 50710656120](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/50710656120) contains 71 pass and 3 skips, including `roundLiveClockStaysAboveBottomControlsAfterTheyHide`. The third exact allowance is emitted **only** when that same square visual-audit flag selects the player class. The ordinary square profile retains two allowances. The historical visual run predates the new social/menu tests: it confirms this skip, not current product behavior.

## When a PR runs all four profiles

The normal PR matrix stays at two devices. A change to the method contracts, their runner, JUnit writer/parser/reporter, isolation step, matrix/subject router or the standard CI workflow uses the existing four profiles once each in the same unsigned PR run. The base-to-merge comparison includes both halves of a rename. An empty or unverifiable change scope schedules all four, but does not establish a verified subject. The separate advisory check still checks identity. This does not enable a signing job, publish an APK, or opt a square watch into extra visual classes.
