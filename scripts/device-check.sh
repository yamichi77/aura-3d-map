#!/usr/bin/env bash
set -euo pipefail

# Ported from aura-walk-info/scripts/device-check.sh: Git Bash paths and adb_retry.
export MSYS2_ARG_CONV_EXCL='*'
case "$(uname -s)" in
    MINGW*|MSYS*|CYGWIN*)
        export JAVA_HOME="${AURA_JAVA_HOME:-/c/Program Files/Android/Android Studio/jbr}"
        adb="${ADB:-$(cygpath -u "${LOCALAPPDATA:-}")/Android/Sdk/platform-tools/adb.exe}"
        ;;
    *) adb="${ADB:-${ANDROID_HOME:+$ANDROID_HOME/platform-tools/}adb}" ;;
esac
pkg=io.github.yamichi77.aura3dmaps
apk=app/build/outputs/apk/debug/app-debug.apk
checks=build,install,meshprobe,holotest,platetest,artest
only=build,install,holotest

usage() {
    printf '使い方: bash scripts/device-check.sh [--only %s]\n' "$checks"
    printf '既定: %s\n' "$only"
}

if (( $# )); then
    case "$1" in
        -h|--help) usage; exit 0 ;;
        --only)
            if (( $# != 2 )) || [[ $2 == "" || $2 == ,* || $2 == *, || $2 == *,,* ]]; then
                usage >&2
                exit 2
            fi
            only=$2
            IFS=, read -r -a names <<< "$only"
            for name in "${names[@]}"; do
                [[ ,$checks, == *",$name,"* ]] || { usage >&2; exit 2; }
            done
            ;;
        *) usage >&2; exit 2 ;;
    esac
fi

cd "$(dirname "${BASH_SOURCE[0]}")/.."
log_dir="build/device-check/$(date '+%Y%m%d-%H%M%S')-$$"
mkdir -p "$log_dir"
log="$log_dir/log.txt"

selected() {
    [[ ,$only, == *",$1,"* ]]
}

adb_retry() {
    local buffer status=1 attempt
    buffer=$(mktemp) || return 1
    for attempt in 1 2 3 4 5; do
        if "$adb" "$@" > "$buffer"; then
            status=0
            break
        else
            status=$?
        fi
        if (( attempt < 5 )); then timeout 5s "$adb" wait-for-device >&2 || true; fi
    done
    if (( status == 0 )); then cat "$buffer" || status=$?; fi
    rm -f "$buffer"
    return "$status"
}

check_device() {
    local devices model
    local -a serials
    # `adb devices` separates the serial and state with a tab. Wireless serials can contain spaces,
    # e.g. "adb-<serial>-xxxx (2)._adb-tls-connect._tcp", so do not split on spaces.
    devices=$("$adb" devices | tr -d '\r') || return 1
    local -a candidates=()
    mapfile -t candidates < <(awk -F '\t' -v serial="${ANDROID_SERIAL:-}" '
        $2 == "device" && (serial == "" || $1 == serial) { print $1 }
    ' <<< "$devices")
    local candidate
    for candidate in "${candidates[@]}"; do
        [[ $("$adb" -s "$candidate" shell getprop ro.product.model 2>/dev/null | tr -d '\r') == 'Android XR Puck' ]] &&
            serials+=("$candidate")
    done
    if (( ${#serials[@]} != 1 )); then
        printf '%s\n' "$devices"
        "$adb" mdns services || true
        printf 'FAIL AURA を一意に選べません。ワイヤレスデバッグまたは ANDROID_SERIAL を確認してください。\n'
        return 1
    fi
    export ANDROID_SERIAL="${serials[0]}"
    model=$(adb_retry shell getprop ro.product.model | tr -d '\r') || return 1
    if [[ $model != 'Android XR Puck' ]]; then
        printf 'FAIL 選択した端末は Android XR Puck ではありません。\n'
        return 1
    fi
    printf 'AURA 接続済み（Android XR Puck）\n'
}

install_apk() {
    local result remote="/data/local/tmp/aura3dmaps-debug-$$.apk"
    if [[ ! -f $apk ]]; then
        printf 'FAIL APK がありません。先に build を実行してください。\n'
        return 1
    fi
    # The walk-info T20 device record confirms push + on-device pm install on AURA.
    if ! adb_retry push "$apk" "$remote"; then
        adb_retry shell rm -f "$remote" || true
        return 1
    fi
    local status=0
    result=$(adb_retry shell pm install -r "$remote") || status=$?
    adb_retry shell rm -f "$remote" || return 1
    printf '%s\n' "$result"
    (( status == 0 )) && grep -qx 'Success' <<< "${result//$'\r'/}"
}

grant_permissions() {
    local permission
    for permission in ACCESS_COARSE_LOCATION ACCESS_FINE_LOCATION HEAD_TRACKING SCENE_UNDERSTANDING_COARSE; do
        adb_retry shell pm grant "$pkg" "android.permission.$permission" || return 1
    done
    printf 'PASS pm grant\n'
}

check_foreground() {
    local activities top launcher
    activities=$(adb_retry shell dumpsys activity activities) || return 1
    top=$(sed -nE 's/.*topResumedActivity[=:].*[[:space:]]([^[:space:]\/]+)\/[^[:space:]]+.*/\1/p' <<< "$activities")
    if [[ -z $top ]]; then
        top=$(sed -nE 's/.*ResumedActivity[=:].*[[:space:]]([^[:space:]\/]+)\/[^[:space:]]+.*/\1/p' <<< "$activities")
    fi
    if [[ $top == "$pkg" || $top == com.android.systemui ]]; then return 0; fi
    launcher=$(adb_retry shell cmd package resolve-activity --brief \
        -a android.intent.action.MAIN -c android.intent.category.HOME | tr -d '\r' | tail -n 1) || return 1
    if [[ $launcher == "$top/"* ]]; then return 0; fi
    printf 'SKIP 起動を中止しました。前面で使用中のアプリ: %s\n' "${top:-確認できませんでした}"
    return 1
}

device_prompt() {
    local message=$1
    printf '%s\n' "$message"
    adb_retry shell log -t Aura3dDeviceCheck "'$message'"
}

diagnostic_log() {
    local started=$1
    shift
    adb_retry logcat -b main -b crash -d -v threadtime -t "$started" "$@" | awk -v pkg="$pkg" '
        $6 ~ /^Aura3d/ { print }
        $6 ~ /^AndroidRuntime:?$/ {
            lines[++n] = $0
            pids[n] = $3
            if ($7 == ":" && $8 == "Process:" && $9 == pkg ",") crashes[$3] = 1
            if ($6 == "AndroidRuntime:" && $7 == "Process:" && $8 == pkg ",") crashes[$3] = 1
        }
        END { for (i = 1; i <= n; i++) if (crashes[pids[i]]) print lines[i] }
    '
}

run_diagnostic() {
    local mode=$1 seconds action='' started deadline launch logs='' prompts printed=0 finished=false
    case "$mode" in
        meshprobe) seconds=45; action='正面の色のグラデーションを見て、中央の立方体をつまんでください' ;;
        holotest) seconds=90 ;;
        platetest) seconds=45; action='水平と傾いた面で、それぞれタップ・ドラッグ・長押しをしてください' ;;
        artest) seconds=80; action='最初は正面を向き、このあと出る案内に沿って、札に頭を向けてから右へ約90°向けてください' ;;
    esac
    check_foreground || return 1
    started=$(adb_retry shell "date '+%m-%d %H:%M:%S.000'" | tr -d '\r') || return 1
    printf '\n[%s]\n' "$mode"
    if [[ -n $action ]]; then
        device_prompt "$mode 今から最長${seconds}秒。$action" || return 1
    fi
    if ! launch=$(adb_retry shell am start -S -n "$pkg/.MainActivity" --es mode "$mode" --es demo tokyo); then
        printf 'FAIL %s 起動\n' "$mode"
        return 1
    fi
    printf '%s\n' "$launch"
    if grep -Eq '(^Error|Exception)' <<< "$launch"; then
        printf 'FAIL %s 起動\n' "$mode"
        return 1
    fi

    deadline=$((SECONDS + seconds))
    while (( SECONDS < deadline )); do
        logs=$(diagnostic_log "$started" -s Aura3d Aura3dProbe Aura3dInput Aura3dHolo Aura3dAr AndroidRuntime) || break
        if [[ -n $action ]]; then
            prompts=$(awk -v mode="$mode" 'index($0, mode " ") && / BEGIN /' <<< "$logs")
            if [[ -n $prompts ]]; then
                tail -n "+$((printed + 1))" <<< "$prompts"
                printed=$(wc -l <<< "$prompts")
            fi
        fi
        if grep -Fq "$mode done " <<< "$logs"; then
            finished=true
            break
        fi
        if grep -Eq "AndroidRuntime|$mode aborted=|spatial scene FAIL" <<< "$logs"; then break; fi
        sleep 1
    done
    if [[ -n $action ]]; then device_prompt "$mode 終わり" || finished=false; fi
    local final_log
    if final_log=$(diagnostic_log "$started"); then logs=$final_log; else finished=false; fi
    printf '%s\n' "$logs"
    local pass fail
    read -r pass fail < <(awk '
        $6 ~ /^Aura3d/ && /[[:space:]]PASS([[:space:]]|$)/ { pass++ }
        $6 ~ /^Aura3d/ && /[[:space:]]FAIL([[:space:]]|$)/ { fail++ }
        END { print pass + 0, fail + 0 }
    ' <<< "$logs")
    printf '%s PASS=%d FAIL=%d 完了ログ=%s\n' "$mode" "$pass" "$fail" "$finished"
    if awk '$6 ~ /^AndroidRuntime:?$/ { found=1 } END { exit !found }' <<< "$logs"; then
        printf 'FAIL %s AndroidRuntime の例外\n' "$mode"
        return 1
    fi
    if ! $finished || (( pass == 0 || fail > 0 )); then
        printf 'FAIL %s 自己診断。ログを確認してください。\n' "$mode"
        return 1
    fi
}

main() {
    local failed=0 mode
    printf 'ログ %s\n' "$log"
    if selected build; then
        if ! bash ./gradlew assembleDebug; then
            printf 'FAIL assembleDebug\n'
            return 1
        fi
        printf 'PASS assembleDebug\n'
    fi
    if [[ $only == build ]]; then return 0; fi
    check_device || return 1
    adb_retry shell dumpsys power | awk '/mWakefulness=|mLastSleepReason=|mInteractive=/' || true
    if selected install; then
        if ! install_apk; then
            printf 'FAIL pm install\n'
            return 1
        fi
        printf 'PASS pm install\n'
    fi
    grant_permissions || { printf 'FAIL pm grant\n'; return 1; }
    for mode in meshprobe holotest platetest artest; do
        if selected "$mode"; then run_diagnostic "$mode" || failed=1; fi
    done
    printf 'ログ %s\n' "$log"
    return "$failed"
}

main 2>&1 | tee "$log"
