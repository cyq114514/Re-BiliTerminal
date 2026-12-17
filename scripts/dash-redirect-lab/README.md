# Re DASH redirect lab

This branch is an experiment, not a stable release. Build with `-PdashRedirectLab` for an independent app identity. No diagnostics are uploaded. Normal release builds do not expose the experiment switch.

On the same device and network, use the same video, actual quality, codec and resume point. Enable DASH and keep **实验室 → 复用已验证的 DASH 跳转** off for the baseline. Enable it for the next run. Keep the first request cost in the full playback latency; a learned destination only affects later requests within that player instance. For true cold trials restart the app between trials. For a warm redirect comparison, use repeated seeks in the same player session within the 30-second lease. Do not confuse the latter with a new player instance or a different quality representation.

**导出 DASH 诊断** exports the last eight local sessions. Export as needed before starting more runs. Data fields are numeric, with no account, URL, host name, IP address, or request header strings. Session time is relative to the local HTTP proxy starting, not the initial click. Video renderer notifications are not proof that a particular frame reached the display.

CI installs the exact signed experimental Release and runs native IJK software-playback smoke on a separate Debug test harness on APIs 19, 21 and 28. The harness verifies a local DASH fixture's two tracks and an advancing media clock; it does not validate visible frames, real Bilibili CDN or Premium access, nor complete the six-way controlled comparison. No GitHub Release or stable signing material is used.
