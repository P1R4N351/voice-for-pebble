#!/usr/bin/env bash
# Hardware matrix for the Voice companion (Voice + Audible). Injects commands through the
# debug-only InjectCommandReceiver and reads Audible's position from its own media session
# (dumpsys), never from our logs alone.
#
#   bash tools/device_matrix_voice.sh <adb-serial>
#
# Only reversible time skips are exercised: skip forward then back, 30 s each on Audible.
# Chapter skips (previous may land on the chapter start) and play/pause (audible sound)
# are not run. Without SEEK_TO in buttons-only mode the round trip is restored to within
# Audible's own rounding, reported as a residual, never hidden.
# Exit: 0 all pass | 1 a check failed | 2 environment.
# P10 RELAXATIONS: rule 10 — no `set -e`: a failing probe must never skip the reverse skip.

set -uo pipefail

readonly SERIAL="${1:?usage: device_matrix_voice.sh <adb-serial>}"
readonly PKG=io.github.p1r4n351.voice.pebble
readonly RECEIVER="${PKG}/io.github.p1r4n351.voice.pebble.InjectCommandReceiver"
readonly TAG_VOICE=VoicePebble
readonly SKIP_MS=30000
readonly SKIP_TOLERANCE_MS=500
PASS=0
FAIL=0

adbs() { adb -s "${SERIAL}" "$@"; }

check() {
    if [[ "$2" == "1" ]]; then
        PASS=$((PASS + 1)); printf 'PASS %s\n' "$1"
    else
        FAIL=$((FAIL + 1)); printf 'FAIL %s -- %s\n' "$1" "${3:-}"
    fi
}

inject() { adbs shell am broadcast -n "${RECEIVER}" --ei cmd "$1" >/dev/null; }

audible() {
    adbs shell dumpsys media_session | sed -n '/package=com.audible.application/,/queueTitle/p'
}

audible_position() { audible | sed -nE 's/.*state=[A-Z_]+\([0-9]+\), position=([0-9]+).*/\1/p' | head -1; }
audible_state() { audible | sed -nE 's/.*state=([A-Z_]+)\([0-9]+\).*/\1/p' | head -1; }

mark() {
    local m
    m="$(adbs shell "date '+%m-%d %H:%M:%S.000'" | tr -d '\r')"
    [[ "${m}" =~ ^[0-9]{2}-[0-9]{2}\ [0-9]{2}:[0-9]{2}:[0-9]{2}\.000$ ]] || { echo "SETUP-ERROR: bad marker" >&2; exit 2; }
    printf '%s' "${m}"
}

# Position after a skip, polled until it differs from $1 (bounded: 20 x 0.25 s).
await_position_change() {
    local i p
    for ((i = 0; i < 20; i++)); do
        p="$(audible_position)"
        if [[ -n "${p}" && "${p}" != "$1" ]]; then printf '%s' "${p}"; return; fi
        sleep 0.25
    done
    printf '%s' "$1"
}

main() {
    local since mode p0 p1 p2 s0 s2
    adbs get-state >/dev/null 2>&1 || { echo "SETUP-ERROR: ${SERIAL} not reachable"; return 2; }
    adbs shell pm path "${PKG}" >/dev/null 2>&1 || { echo "SETUP-ERROR: ${PKG} not installed"; return 2; }
    adbs shell pm path com.audible.application >/dev/null 2>&1 || { echo "SETUP-ERROR: Audible not installed"; return 2; }
    [[ "$(audible_state)" == "PAUSED" ]] || { echo "SETUP-ERROR: Audible not paused ($(audible_state)); refusing to move a live listen"; return 2; }

    since="$(mark)"
    adbs shell am broadcast -n "${RECEIVER}" --ei cmd 1 --ei art_w 88 --ei art_h 88 --ei art_fmt 2 \
        --ei thumb_w 30 --ei thumb_h 30 >/dev/null
    sleep 4
    mode="$(adbs logcat -d -T "${since}" -s "${TAG_VOICE}:I" | sed -nE 's/.*Audible connect -> ([A-Z]+).*/\1/p' | tail -1)"
    check "Audible reachable (mode ${mode:-none})" "$([[ "${mode}" =~ ^(SESSION|BLIND)$ ]] && echo 1 || echo 0)" "no connect line"

    p0="$(audible_position)"; s0="$(audible_state)"
    inject 14
    p1="$(await_position_change "${p0}")"
    check "skip forward moves Audible +30 s (${p0} -> ${p1})" \
        "$(( (p1 - p0 - SKIP_MS) < SKIP_TOLERANCE_MS && (SKIP_MS - (p1 - p0)) < SKIP_TOLERANCE_MS ? 1 : 0 ))" ""
    inject 13
    p2="$(await_position_change "${p1}")"
    s2="$(audible_state)"
    check "skip back returns it (${p1} -> ${p2}, residual $((p2 - p0)) ms)" \
        "$(( (p2 - p0) < SKIP_TOLERANCE_MS && (p0 - p2) < SKIP_TOLERANCE_MS ? 1 : 0 ))" ""
    check "Audible still ${s0}" "$([[ "${s2}" == "${s0}" ]] && echo 1 || echo 0)" "now ${s2}"
    printf 'SUMMARY %d/%d passed\n' "${PASS}" "$((PASS + FAIL))"
    [[ "${FAIL}" -eq 0 ]]
}

main
