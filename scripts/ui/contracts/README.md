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
