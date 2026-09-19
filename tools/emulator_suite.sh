#!/usr/bin/env bash
# Build the watchapp and run the fake-companion scenario on each emulator.
# Requires the Pebble SDK 4.33.1 on PATH plus a Python venv with pypkjs and libpebble2.
#
#   bash tools/emulator_suite.sh                 # flint and emery
#   PLATFORMS="emery" bash tools/emulator_suite.sh
#
# Exit: 0 all green | 1 build/warnings/scenario failure | 2 environment.
# P10 RELAXATIONS: none — loops iterate a fixed platform list.

set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
readonly ROOT
# Screenshots are regenerable run output written under /tmp; the run wipes the directory
# on each pass so a stale image never gets compared to a fresh one.
readonly SHOTS=/tmp/voice-pebble-shots
readonly APP="${ROOT}/watchapp"
# Point at your own Pebble SDK Python venv; the default matches an on-host install.
readonly VENV_PY="${PEBBLE_VENV_PY:-/opt/pebble/venv/bin/python}"
read -r -a PLATFORM_LIST <<<"${PLATFORMS:-flint emery}"
readonly PLATFORM_LIST
export PATH="/opt/pebble/venv/bin:/opt/pebble/bin:${PATH}"
export SDL_VIDEODRIVER=dummy PYTHONWARNINGS=ignore

log() { printf '%s %s\n' "$(date -u +%H:%M:%SZ)" "$*"; }

build() {
    local blog warnings
    blog="/tmp/voice-pebble-build.log"
    (cd "${APP}" && pebble clean >/dev/null 2>&1 || true)
    if ! (cd "${APP}" && pebble build >"${blog}" 2>&1); then
        log "BUILD FAILED"; tail -30 "${blog}"; return 1
    fi
    # The SDK demotes unused-variable / format-truncation to warnings and still exits 0,
    # so the exit code alone cannot fail on them. Count them here.
    warnings="$(grep -cE '\.c:[0-9]+:[0-9]+: (warning|error)' "${blog}" || true)"
    if [[ "${warnings}" != "0" ]]; then
        log "BUILD has ${warnings} C warning(s):"
        grep -E '\.c:[0-9]+:[0-9]+: (warning|error)' "${blog}"
        return 1
    fi
    log "build ok, 0 warnings"
}

# `pebble kill` only stops the emulator its state file names; one left by an interrupted
# run keeps its ports, and buttons/AppMessages then reach different emulators. That
# showed up as FAIL lines about the watchapp, so it is refused here as a SETUP-ERROR.
emulator_procs() {
    { pgrep -a -x qemu-pebble; pgrep -a -f '^[^ ]*python[0-9.]* -m pypkjs'; } || true
}

no_stray_emulators() {
    local stray i
    pebble kill >/dev/null 2>&1 || true
    for ((i = 0; i < 10; i++)); do
        stray="$(emulator_procs)"
        [[ -z "${stray}" ]] && return 0
        sleep 0.5
    done
    if [[ -n "${stray}" ]]; then
        log "SETUP-ERROR: emulator processes survive 'pebble kill':"
        printf '%s\n' "${stray}" | cut -c1-120
        return 2
    fi
}

run_platform() {
    local platform="$1"
    no_stray_emulators || return 2
    if ! timeout 240 pebble install --emulator "${platform}" \
        "${APP}/build/$(basename "${APP}").pbw" \
        >/tmp/voice-pebble-install.log 2>&1; then
        log "SETUP-ERROR: install on ${platform} failed"; tail -5 /tmp/voice-pebble-install.log
        return 2
    fi
    timeout 900 "${VENV_PY}" "${ROOT}/tools/fake_companion.py" "${platform}" \
        "${APP}/package.json" "${SHOTS}" 2>&1 | grep -v SyntaxWarning
    return "${PIPESTATUS[0]}"
}

main() {
    local rc=0 p status
    [[ -x "${VENV_PY}" ]] || { log "SETUP-ERROR: ${VENV_PY} missing (set PEBBLE_VENV_PY)"; return 2; }
    [[ -f "${APP}/package.json" ]] || { log "SETUP-ERROR: no watchapp at ${APP}"; return 2; }
    rm -rf "${SHOTS}"
    mkdir -p "${SHOTS}"
    build || return 1
    for p in "${PLATFORM_LIST[@]}"; do
        log "=== voice on ${p}"
        status=0
        run_platform "${p}" || status=$?
        if [[ ${status} -eq 2 ]]; then
            rc=2
        elif [[ ${status} -ne 0 && ${rc} -eq 0 ]]; then
            rc=1
        fi
    done
    pebble kill >/dev/null 2>&1 || true
    log "suite exit ${rc}"
    return "${rc}"
}

main "$@"
