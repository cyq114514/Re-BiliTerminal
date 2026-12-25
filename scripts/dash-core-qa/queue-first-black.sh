#!/usr/bin/env bash
# Source only from the disposable AU evidence exporter; no device mutation.
# Android 4.4/5.0 shell-v1 does not propagate the guest's ls/test exit status.
# Distinguish a genuinely absent optional frame from failed/ambiguous transport.
queue_first_black_presence() {
    local dp=$1 shape=$2 stage=$3 raw_log=$4 shot reply observed record pattern key owner seen=: expected=0
    [[ "$dp" == com.RobinNotBad.BiliClient.re.test ]] || return 2
    case "$shape" in square|round) ;; *) return 2 ;; esac
    case "$stage" in pause|resume|repeat|once) ;; *) return 2 ;; esac
    shot="au-queue-$shape-$stage-first-black"
    [[ -f "$raw_log" && -r "$raw_log" ]] || return 2
    # The capture code logs the actual first all-black, exact-owner observation
    # immediately before writing the PNG. Once observed it is no longer optional.
    if observed=$(grep -F "QUEUE_COMPOSITOR_BLACK" "$raw_log"); then
        # Validate the complete diagnostic stream before deciding any individual
        # stage. Even a truncated marker or malformed unrelated stage is an error.
        pattern='^stage=(pause|resume|repeat|once) count=1 screenOn=(true|false) exactWindow=(-1|[0-9]+) size=[1-9][0-9]*x[1-9][0-9]* peakRGB=0$'
        while IFS= read -r record; do
            [[ "$record" == *"QUEUE_COMPOSITOR_BLACK "* ]] || return 2
            record=${record#*QUEUE_COMPOSITOR_BLACK }
            record=${record%$'\r'}
            [[ "$record" =~ $pattern ]] || return 2
            key="${BASH_REMATCH[1]}"
            owner="${BASH_REMATCH[3]}"
            # The producer emits at most one first observation per touch stage.
            case "$seen" in *":$key:"*) return 2 ;; esac
            seen+="$key:"
            if [[ "$key" == "$stage" && "$owner" != -1 ]]; then expected=1; fi
        done <<< "$observed"
    elif [[ $? != 1 ]]; then
        return 2
    fi
    if ! reply=$(adb shell "run-as $dp sh -c 'if [ ! -d files ] || [ ! -r files ] || [ ! -x files ]; then echo AU_FRAME_INVALID; elif [ -f files/$shot.b64 ]; then echo AU_FRAME_PRESENT; elif [ ! -e files/$shot.b64 ]; then echo AU_FRAME_ABSENT; else echo AU_FRAME_INVALID; fi'" </dev/null | tr -d '\r'); then
        return 2
    fi
    case "$reply" in
        AU_FRAME_PRESENT) return 0 ;;
        AU_FRAME_ABSENT) if [[ "$expected" == 0 ]]; then return 1; else return 2; fi ;;
        *) return 2 ;;
    esac
}
