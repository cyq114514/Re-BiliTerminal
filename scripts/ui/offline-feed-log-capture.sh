# Shared live privacy receipt for the disposable offline-feed emulator fixtures.
# Never export the raw temporary file or print matched log lines.
OFFLINE_LOG_PID=
OFFLINE_LOG_RAW=
OFFLINE_CAPTURE_ID=
OFFLINE_CAPTURE_STATUS=ok

offline_log_fail() {
    if [[ "$OFFLINE_CAPTURE_STATUS" == ok ]]; then OFFLINE_CAPTURE_STATUS="$1"; fi
}
offline_log_alive() {
    [[ -n "$OFFLINE_LOG_PID" ]] && kill -0 "$OFFLINE_LOG_PID" 2>/dev/null
}
offline_log_wait_marker() {
    local marker="$1" deadline=$((SECONDS + 5))
    while offline_log_alive && (( SECONDS < deadline )); do
        if grep -Fq "$marker" "$OFFLINE_LOG_RAW" && offline_log_alive; then return 0; fi
        sleep 0.1
    done
    return 1
}
offline_log_signal() {
    # KitKat toolbox and newer Android support log -p i -t TAG MESSAGE.
    # These host-harness sentinels are distinct from the app's own BEGIN/END.
    timeout 5 adb shell log -p i -t RBOfflineHarness "$1" >/dev/null 2>&1 &&
        offline_log_wait_marker "$1"
}
offline_log_cleanup() {
    if [[ -n "$OFFLINE_LOG_PID" ]]; then
        kill "$OFFLINE_LOG_PID" 2>/dev/null || true
        wait "$OFFLINE_LOG_PID" 2>/dev/null || true
        OFFLINE_LOG_PID=
    fi
    if [[ -n "$OFFLINE_LOG_RAW" ]]; then
        rm -f -- "$OFFLINE_LOG_RAW"
        OFFLINE_LOG_RAW=
    fi
}
offline_log_start() {
    offline_log_cleanup
    OFFLINE_CAPTURE_STATUS=ok
    OFFLINE_LOG_RAW=$(mktemp "${RUNNER_TEMP:-/tmp}/rebili-offline-feed-log.XXXXXX")
    OFFLINE_CAPTURE_ID=${OFFLINE_LOG_RAW##*.}
    # Only during preflight, before the reader/READY marker and app instrumentation.
    # A busy emulator can temporarily reject logcat -c. Never clear during capture.
    local attempt rc
    for attempt in 1 2; do
        if timeout 5 adb logcat -c >/dev/null 2>&1; then break; else rc=$?; fi
        printf 'offline capture preflight: clear attempt %d exited %d\n' "$attempt" "$rc" >&2
        if (( attempt == 2 )); then offline_log_fail clear; return 0; fi
    done
    adb logcat -v brief > "$OFFLINE_LOG_RAW" 2>/dev/null &
    OFFLINE_LOG_PID=$!
    if ! offline_log_signal "RB_OFFLINE_CAPTURE_READY:$OFFLINE_CAPTURE_ID"; then offline_log_fail ready; fi
}
offline_log_finish() {
    local receipt="$1" audit=0
    if ! offline_log_alive; then
        offline_log_fail reader
    else
        # Do not synthesize END, read a second log source, or use a fixed flush sleep.
        if ! offline_log_wait_marker RB_OFFLINE_PROOF_END; then offline_log_fail end; fi
        if ! offline_log_signal "RB_OFFLINE_CAPTURE_DRAIN:$OFFLINE_CAPTURE_ID"; then offline_log_fail drain; fi
        if ! offline_log_alive || ! kill "$OFFLINE_LOG_PID" 2>/dev/null; then offline_log_fail reader; fi
        wait "$OFFLINE_LOG_PID" 2>/dev/null || true
        OFFLINE_LOG_PID=
    fi
    python3 -B scripts/ui/check_offline_feed_log.py "$OFFLINE_LOG_RAW" "$OFFLINE_CAPTURE_STATUS" "$OFFLINE_CAPTURE_ID" \
        > "$receipt" || audit=$?
    offline_log_cleanup
    return "$audit"
}
