#!/usr/bin/env python3
"""Drive the ultrasonic-pebble watchapp in the SDK emulator as if this were the companion.

Runs inside the Pebble SDK venv on the build host (libpebble2 + pebble-tool). Speaks AppMessage
to the watch over the emulator's pypkjs websocket, presses buttons with `pebble emu-button`,
and saves screenshots with `pebble screenshot`. Every watch->phone command the scenario
provokes is asserted by value; screenshots are for eyes.

Exit: 0 all steps passed | 1 a step failed | 2 usage/environment.
"""

import argparse
import json
import pathlib
import subprocess
import sys
import threading
import time
import uuid

import png
from libpebble2.communication import PebbleConnection
from libpebble2.communication.transports.websocket import WebsocketTransport
from libpebble2.protocol.apps import AppRunState, AppRunStateStart, AppRunStateStop
from libpebble2.services.appmessage import (AppMessageService, ByteArray, CString, Uint8, Uint16,
                                            Uint32)

EMULATOR_STATE = pathlib.Path("/tmp/pb-emulator.json")
SDK_VERSION = "4.33.1"
WAIT_S = 6.0
ACK_WAIT_S = 5.0
CLI_TIMEOUT_S = 60

CMD = {"HELLO": 1, "PLAY_PAUSE": 2, "NEXT": 3, "PREV": 4, "LOVE": 5, "SHUFFLE": 6,
       "REPEAT": 7, "VOL_UP": 8, "VOL_DOWN": 9, "BROWSE_ROOT": 10, "OPEN": 11, "PLAY_ITEM": 12,
       "SKIP_BACK": 13, "SKIP_FWD": 14, "CHAPTER_PREV": 15, "CHAPTER_NEXT": 16, "SOURCE": 17,
       "THUMBS": 18}

# What each platform's watch must request in HELLO, and where it draws the cover
# (top-left of the art rect in screen pixels): now_playing.c geometry_for() with
# STATUS_BAR_LAYER_HEIGHT from SDK 4.33.1 pebble.h (emery 20, flint 16), plus 1.
ART = {"emery": {"w": 88, "h": 88, "fmt": 2, "x": 46, "y": 21},
       "flint": {"w": 56, "h": 56, "fmt": 1, "x": 34, "y": 17}}
# Browse-row thumbnails (thumbs.c): size per platform; drawn at x=4 in the row.
THUMB = {"emery": {"w": 30, "h": 30, "x": 4}, "flint": {"w": 28, "h": 28, "x": 4}}


class SetupError(Exception):
    """The harness, not the watchapp, failed: report as SETUP-ERROR, never as a FAIL."""


class Link:
    """One AppMessage conversation with the watchapp; inbound commands are queued."""

    def __init__(self, platform, keys, app_uuid):
        state = json.loads(EMULATOR_STATE.read_text())
        port = state[platform][SDK_VERSION]["pypkjs"]["port"]
        self.keys = keys
        self.names = {v: k for k, v in keys.items()}
        self.app_uuid = app_uuid
        self.cond = threading.Condition()
        self.inbox = []
        self.acks = {}
        self.pebble = PebbleConnection(WebsocketTransport("ws://localhost:{}/".format(port)))
        self.pebble.connect()
        self.pebble.run_async()
        self.svc = AppMessageService(self.pebble)
        self.svc.register_handler("appmessage", self._on_message)
        self.svc.register_handler("ack", lambda tid, u: self._on_ack(tid, True))
        self.svc.register_handler("nack", lambda tid, u: self._on_ack(tid, False))
        self.runstate = []
        self.pebble.register_endpoint(AppRunState, self._on_runstate)

    def _on_runstate(self, packet):
        with self.cond:
            self.runstate.append(packet)
            self.cond.notify_all()

    def _wait_stopped(self, timeout):
        deadline = time.monotonic() + timeout
        with self.cond:
            while True:
                for p in self.runstate:
                    if isinstance(p.data, AppRunStateStop) and p.data.uuid == self.app_uuid:
                        return True
                left = deadline - time.monotonic()
                if left <= 0:
                    return False
                self.cond.wait(left)

    def _on_message(self, tid, app_uuid, data):
        if app_uuid != self.app_uuid:
            return
        named = {self.names.get(k, k): v for k, v in data.items()}
        with self.cond:
            self.inbox.append(named)
            self.cond.notify_all()

    def _on_ack(self, tid, ok):
        with self.cond:
            self.acks[tid] = ok
            self.cond.notify_all()

    def relaunch(self, attempts=2):
        """Stop, wait for the firmware's stop echo, then start. Returns True once stopped."""
        for _ in range(attempts):
            with self.cond:
                self.runstate.clear()
            self.pebble.send_packet(AppRunState(data=AppRunStateStop(uuid=self.app_uuid)))
            if self._wait_stopped(3.0):
                time.sleep(0.5)
                with self.cond:
                    self.inbox.clear()
                self.pebble.send_packet(AppRunState(data=AppRunStateStart(uuid=self.app_uuid)))
                return True
            time.sleep(1.0)
        return False

    def expect(self, cmd_name, timeout=WAIT_S, **match):
        """Pop the first queued message with this CMD whose [match] fields all equal, or None."""
        deadline = time.monotonic() + timeout
        with self.cond:
            while True:
                for i, msg in enumerate(self.inbox):
                    if msg.get("CMD") == CMD[cmd_name] and all(msg.get(k) == v for k, v in match.items()):
                        return self.inbox.pop(i)
                left = deadline - time.monotonic()
                if left <= 0:
                    return None
                self.cond.wait(left)

    def send(self, fields):
        """Send one dictionary and wait for the watch's ACK. Returns True on ACK."""
        payload = {self.keys[name]: value for name, value in fields.items()}
        tid = self.svc.send_message(self.app_uuid, payload)
        deadline = time.monotonic() + ACK_WAIT_S
        with self.cond:
            while tid not in self.acks:
                left = deadline - time.monotonic()
                if left <= 0:
                    return False
                self.cond.wait(left)
            return self.acks.pop(tid)


class Scenario:
    def __init__(self, link, platform, outdir, audiobook):
        self.link = link
        self.platform = platform
        self.audiobook = audiobook
        self.outdir = outdir
        self.results = []

    def check(self, name, ok, detail=""):
        self.results.append((name, bool(ok), detail))
        shown = " -- " + detail if (detail and not ok) else ""
        print("{} {}{}".format("PASS" if ok else "FAIL", name, shown), flush=True)
        return ok

    def cli(self, args):
        cmd = ["pebble"] + args + ["--emulator", self.platform]
        done = subprocess.run(cmd, capture_output=True, text=True, timeout=CLI_TIMEOUT_S)
        if done.returncode != 0:
            self.check("cli " + " ".join(args), False, done.stderr.strip()[-200:])
        return done.returncode == 0

    def button(self, name, hold_ms=0):
        if hold_ms > 0:
            ok = self.cli(["emu-button", "push", name, "--duration", str(hold_ms)])
        else:
            ok = self.cli(["emu-button", "click", name])
        time.sleep(0.6)
        return ok

    def shot(self, label):
        time.sleep(0.8)
        path = self.outdir / "{}-{}.png".format(self.platform, label)
        self.cli(["screenshot", str(path), "--no-open"])
        return path

    def pixels(self, label):
        """Screenshot and return the decoded pixel rows, or None if capture failed."""
        path = self.shot(label)
        if not path.exists():
            return None
        width, _, rows, info = png.Reader(filename=str(path)).read_flat()
        return width * info["planes"], bytes(rows)

    def alive(self):
        if not self.link.pebble.connected:
            raise SetupError("emulator link lost before step")

    def expect_cmd(self, step, cmd_name, **want):
        self.alive()
        msg = self.link.expect(cmd_name)
        if msg is None:
            self.alive()
            return self.check(step, False, "no {} within {}s".format(cmd_name, WAIT_S)), None
        bad = {k: (msg.get(k), v) for k, v in want.items() if msg.get(k) != v}
        return self.check(step, not bad, "got {}".format(msg) if bad else ""), msg

    def expect_none(self, step, cmd_name, wait, **match):
        msg = self.link.expect(cmd_name, timeout=wait, **match)
        return self.check(step, msg is None, "got %s" % (msg,))

    def send_ok(self, step, fields):
        self.alive()
        return self.check(step, self.link.send(fields), "watch did not ACK")


def now_playing(title, artist, album, state, pos, dur, flags, status=""):
    return {"NP_TITLE": CString(title), "NP_ARTIST": CString(artist), "NP_ALBUM": CString(album),
            "NP_STATE": Uint8(state), "NP_POS": Uint32(pos), "NP_DUR": Uint32(dur),
            "NP_FLAGS": Uint8(flags), "STATUS": CString(status)}


def send_list(sc, step, list_id, req, title, items):
    ok = sc.send_ok(step + " header", {"LIST_ID": Uint16(list_id), "REQ": Uint8(req),
                                        "LIST_TITLE": CString(title),
                                        "LIST_COUNT": Uint16(len(items))})
    for i, (label, sub, flags) in enumerate(items):
        ok = sc.send_ok("{} item {}".format(step, i),
                        {"LIST_ID": Uint16(list_id), "ITEM_INDEX": Uint16(i),
                         "ITEM_LABEL": CString(label), "ITEM_SUB": CString(sub),
                         "ITEM_FLAGS": Uint8(flags)}) and ok
    return ok


def run_now_playing(sc):
    if not sc.check("relaunch (stop echo seen)", sc.link.relaunch()):
        return
    a = ART[sc.platform]
    t = THUMB[sc.platform]
    sc.expect_cmd("hello on launch carries the art spec", "HELLO", ARG=0, LIST_ID=0, REQ=0,
                  ART_W=a["w"], ART_H=a["h"], ART_FMT=a["fmt"], THUMB_W=t["w"], THUMB_H=t["h"])
    # Audiobook fields as the companion maps them: title = book, artist = author,
    # album line = chapter. Public-domain works only.
    sc.send_ok("now playing", now_playing(
        "Moby-Dick", "Herman Melville", "Chapter 1: Loomings", 2, 431, 742, 0))
    sc.shot("np-playing")
    sc.button("select")
    sc.expect_cmd("select -> play/pause", "PLAY_PAUSE")
    # Variant mapping: music skips tracks and holds for volume; audiobook skips time
    # and holds for chapters.
    up, down, up_hold, down_hold = (("SKIP_BACK", "SKIP_FWD", "CHAPTER_PREV", "CHAPTER_NEXT")
                                    if sc.audiobook else ("PREV", "NEXT", "VOL_UP", "VOL_DOWN"))
    sc.button("up")
    sc.expect_cmd("up -> " + up, up)
    sc.button("down")
    sc.expect_cmd("down -> " + down, down)
    sc.button("up", hold_ms=900)
    sc.expect_cmd("long up -> " + up_hold, up_hold)
    sc.button("down", hold_ms=900)
    sc.expect_cmd("long down -> " + down_hold, down_hold)
    sc.send_ok("unicode + paused", now_playing(
        "Les Misérables, Tome I — Fantine", "Victor Hugo", "Livre premier: Un juste",
        1, 3725, 7384, 0))
    sc.shot("np-unicode-paused")


def run_actions(sc):
    sc.button("select", hold_ms=900)
    sc.shot("actions")
    sc.button("down")
    sc.button("select")
    sc.expect_cmd("actions row 2", "SOURCE" if sc.audiobook else "LOVE")
    if sc.audiobook:
        # SOURCE keeps the menu open; LOVE closes it.
        sc.button("back")
    sc.button("select", hold_ms=900)
    sc.button("down")
    sc.button("down")
    sc.button("down")
    sc.button("select")
    sc.expect_cmd("actions row 4", "VOL_DOWN" if sc.audiobook else "REPEAT")
    sc.button("back")


def run_browse(sc):
    sc.button("select", hold_ms=900)
    sc.button("up")
    sc.button("up")
    sc.button("up")
    sc.button("select")
    ok, msg = sc.expect_cmd("actions -> browse root", "BROWSE_ROOT")
    if not ok or not sc.check("browse root carries a request id", msg.get("REQ", 0) != 0,
                              "got {}".format(msg)):
        return
    sc.shot("browse-loading")
    root = [("Moby-Dick", "Herman Melville", 1), ("Les Misérables", "Victor Hugo", 1),
            ("Pride and Prejudice", "Jane Austen", 1), ("The Time Machine", "H. G. Wells", 1)]
    send_list(sc, "root list", 7, msg["REQ"], "Voice", root)
    sc.shot("browse-root")
    sc.button("down")
    sc.button("select")
    ok, msg = sc.expect_cmd("open artists", "OPEN", ARG=1, LIST_ID=7)
    if not ok:
        return
    # A header whose REQ does not match the pending request must not land.
    # Checked while a request IS pending, by comparing pixels before/after.
    before = sc.pixels("stale-before")
    wrong_req = msg["REQ"] % 255 + 1
    sc.send_ok("stale header delivered", {"LIST_ID": Uint16(99), "REQ": Uint8(wrong_req),
                                          "LIST_TITLE": CString("STALE"),
                                          "LIST_COUNT": Uint16(1)})
    after = sc.pixels("stale-after")
    sc.check("stale header ignored (screen unchanged)", before is not None and before == after)
    albums = [("Tome I — Fantine", "Victor Hugo", 3), ("Tome II — Cosette", "Victor Hugo", 3),
              ("Préface", "Victor Hugo", 2)]
    send_list(sc, "album list", 8, msg["REQ"], "Les Misérables", albums)
    run_thumbs(sc, 8)
    sc.shot("browse-albums")
    sc.button("select", hold_ms=900)
    sc.expect_cmd("long select album -> play item", "PLAY_ITEM", ARG=0, LIST_ID=8)
    sc.shot("after-play")


# ---- cover art -------------------------------------------------------------------------
# Expected encodings (protocol.h): 8-bit pixel = 0bAARRGGBB with alpha 3; 1-bit rows are
# ceil(w/8) bytes, LSB = leftmost pixel, 1 = white.
#
# The emery emulator renders screenshots through a display colour profile (GColorOrange
# comes back as (230,110,107), not (255,85,0)), so nominal RGB is not a reference. The
# colour check uses only colours the SDK itself draws in the same screenshot: orange
# (button strip), black, white. GColorOrangeARGB8 is 0b11110100 per SDK 4.33.1 pebble.h
# (r3 g1 b0): its channels differ, so a channel-order or alpha error cannot reproduce it.
ORANGE, BLACK8, WHITE8 = 0xF4, 0xC0, 0xFF


def quadrant(x, y, w, h):
    return (0 if y < h // 2 else 2) + (0 if x < w // 2 else 1)


def pattern_8bit(w, h):
    by_quadrant = [ORANGE, BLACK8, WHITE8, ORANGE]
    return bytes(by_quadrant[quadrant(x, y, w, h)] for y in range(h) for x in range(w))


def pattern_1bit(w, h):
    row = (w + 7) // 8
    # Top half: only the leftmost pixel of every byte is black. Bottom half: all black.
    return bytes([0xFE] * row * (h // 2) + [0x00] * row * (h - h // 2))


def pixel(capture, width, x, y):
    stride, flat = capture
    planes = stride // width
    i = y * stride + x * planes
    return tuple(flat[i:i + 3])


def send_art(sc, art_id, fmt, w, h, data, chunk, stale_at=None):
    ok = sc.send_ok("art header", {"ART_ID": Uint32(art_id), "ART_FMT": Uint8(fmt),
                                   "ART_W": Uint8(w), "ART_H": Uint8(h),
                                   "ART_TOTAL": Uint16(len(data))})
    for n, off in enumerate(range(0, len(data), chunk)):
        if stale_at == n:
            sc.send_ok("stale-id chunk delivered", {"ART_ID": Uint32(art_id ^ 0x5A5A),
                                                    "ART_OFFSET": Uint16(off),
                                                    "ART_DATA": ByteArray(bytes([BLACK8]) * chunk)})
        ok = sc.send_ok("art chunk %d" % n, {"ART_ID": Uint32(art_id), "ART_OFFSET": Uint16(off),
                                            "ART_DATA": ByteArray(data[off:off + chunk])}) and ok
    return ok


def compare_rect(sc, name, cap, width, a, expected_at):
    """Every pixel of the art rect against expected_at(x, y). Reports the mismatch count."""
    bad, first = 0, None
    for y in range(a["h"]):
        for x in range(a["w"]):
            got, want = pixel(cap, width, a["x"] + x, a["y"] + y), expected_at(x, y)
            if got != want:
                bad += 1
                first = first or (x, y, got, want)
    total = a["w"] * a["h"]
    sc.check("%s: %d/%d pixels exact" % (name, total - bad, total), bad == 0,
             "first mismatch at +%s" % (first,))


def check_color_art(sc, cap, a):
    orange = pixel(cap, 200, 190, 5)  # the button strip, filled with GColorOrange
    refs = [orange, (0, 0, 0), (255, 255, 255), orange]
    sc.check("reference orange is not black/white", orange not in refs[1:3], str(orange))
    compare_rect(sc, "8-bit art", cap, 200, a, lambda x, y: refs[quadrant(x, y, a["w"], a["h"])])


def check_bw_art(sc, cap, a):
    half = a["h"] // 2
    compare_rect(sc, "1-bit art", cap, 144, a,
                 lambda x, y: (0, 0, 0) if (y >= half or x % 8 == 0) else (255, 255, 255))


def run_art(sc):
    a = ART[sc.platform]
    before = sc.pixels("art-before")
    if a["fmt"] == 2:
        send_art(sc, 0x1001, 2, a["w"], a["h"], pattern_8bit(a["w"], a["h"]), 1000, stale_at=2)
    else:
        send_art(sc, 0x1001, 1, a["w"], a["h"], pattern_1bit(a["w"], a["h"]), 200)
    cap = sc.pixels("art-shown")
    if cap is None or before is None:
        sc.check("art screenshots captured", False, "capture failed")
        return
    (check_color_art if a["fmt"] == 2 else check_bw_art)(sc, cap, a)
    sc.send_ok("art cleared", {"ART_ID": Uint32(0x1002), "ART_FMT": Uint8(0)})
    after = sc.pixels("art-cleared")
    skip = before[0] * 16  # the status-bar clock may tick between captures
    sc.check("clearing art restores the text layout exactly",
             after is not None and after[1][skip:] == before[1][skip:])


def thumb_pattern(sc):
    t = ART[sc.platform]["fmt"]
    w, h = THUMB[sc.platform]["w"], THUMB[sc.platform]["h"]
    return (pattern_8bit(w, h) if t == 2 else pattern_1bit(w, h)), w, h, t


def thumb_matches(sc, cap, width):
    """Rows (y) where the exact thumbnail pattern sits at the thumbnail column."""
    _, w, h, fmt = thumb_pattern(sc)
    x0 = THUMB[sc.platform]["x"]
    found = []
    height = len(cap[1]) // cap[0]
    for y0 in range(0, height - h + 1):
        ok = True
        for y in range(h):
            for x in range(w):
                if fmt == 2:
                    want = thumb_refs(sc)[quadrant(x, y, w, h)]
                else:
                    want = (0, 0, 0) if (y >= h // 2 or x % 8 == 0) else (255, 255, 255)
                if pixel(cap, width, x0 + x, y0 + y) != want:
                    ok = False
                    break
            if not ok:
                break
        if ok:
            found.append(y0)
    return found


def thumb_refs(sc):
    return sc.orange_refs


def run_thumbs(sc, list_id):
    """The watch asks for rows 0..3 of a new list; answer cover / none / cover."""
    sc.alive()
    msg = sc.link.expect("THUMBS", LIST_ID=list_id)
    if not sc.check("list rows ask for thumbnails", msg is not None and msg.get("ARG") == 0,
                    "got %s" % (msg,)):
        return
    data, w, h, fmt = thumb_pattern(sc)
    for i, has in enumerate((True, False, True)):
        fields = {"THUMB_LIST": Uint16(list_id), "THUMB_INDEX": Uint16(i), "ART_FMT": Uint8(fmt if has else 0)}
        if has:
            fields.update({"ART_W": Uint8(w), "ART_H": Uint8(h), "ART_DATA": ByteArray(data)})
        sc.send_ok("thumbnail row %d (%s)" % (i, "cover" if has else "none"), fields)
    width = 200 if fmt == 2 else 144
    cap = sc.pixels("browse-thumbs")
    if cap is None:
        sc.check("thumbnail screenshot", False, "capture failed")
        return
    if fmt == 2:
        # The orange reference is the SDK's own highlight fill: row 0 is selected.
        sc.orange_refs = [pixel(cap, width, width - 3, 30), (0, 0, 0), (255, 255, 255),
                          pixel(cap, width, width - 3, 30)]
    found = thumb_matches(sc, cap, width)
    sc.check("thumbnails drawn pixel-exact at x=4 on rows 0 and 2 (found at y=%s)" % found,
             len(found) == 2, "want 2 matches")
    sc.expect_none("no repeat thumbnail request for answered rows", "THUMBS", 2.0, LIST_ID=list_id)


def bottom_rows(capture, rows):
    stride, flat = capture
    return flat[-(stride * rows):]


def run_watchdog(sc):
    """An unanswered HELLO must raise the bottom banner within the watchdog window."""
    if not sc.check("relaunch for watchdog", sc.link.relaunch()):
        return
    sc.expect_cmd("hello (left unanswered)", "HELLO")
    early = sc.pixels("watchdog-early")
    time.sleep(7.0)
    late = sc.pixels("watchdog-late")
    if early is None or late is None:
        sc.check("watchdog banner appears", False, "screenshot capture failed")
        return
    sc.check("watchdog banner appears", bottom_rows(early, 50) != bottom_rows(late, 50))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("platform")
    ap.add_argument("package_json")
    ap.add_argument("outdir")
    args = ap.parse_args()
    pkg = json.loads(pathlib.Path(args.package_json).read_text())["pebble"]
    if not EMULATOR_STATE.exists():
        print("SETUP-ERROR: no running emulator state at {}".format(EMULATOR_STATE), file=sys.stderr)
        return 2
    outdir = pathlib.Path(args.outdir)
    outdir.mkdir(parents=True, exist_ok=True)
    link = Link(args.platform, pkg["messageKeys"], uuid.UUID(pkg["uuid"]))
    sc = Scenario(link, args.platform, outdir, audiobook=pkg["displayName"] == "Voice")
    try:
        run_now_playing(sc)
        run_art(sc)
        run_actions(sc)
        run_browse(sc)
        run_watchdog(sc)
    except (SetupError, OSError) as e:
        print("SETUP-ERROR {} {}: {} (after {} checks) -- a harness fault, not a finding".format(
            pkg["displayName"], args.platform, e, len(sc.results)), flush=True)
        return 2
    failed =[r for r in sc.results if not r[1]]
    print("SUMMARY {} {}: {}/{} passed".format(pkg["displayName"], args.platform,
                                               len(sc.results) - len(failed),
                                            len(sc.results)), flush=True)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
