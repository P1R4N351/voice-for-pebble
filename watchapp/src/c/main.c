// Pebble media remote — shared watch core (Ultrasonic and Voice variants).
// Copyright (c) 2026 PiSCES.
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
//
// P10 RELAXATIONS: rule 9 — SDK callbacks are function pointers by API design;
// rule 3 — Pebble windows allocate their layers on load, bounded by MAX_DEPTH + 2, and
// one cover bitmap (at most ART_MAX_SIDE squared) is allocated per image, freed on replace.

#include <pebble.h>
#include "actions.h"
#include "art.h"
#include "browse.h"
#include "comm.h"
#include "now_playing.h"
#include "protocol.h"
#include "thumbs.h"

static void init(void) {
  art_init();
  now_playing_init();
  actions_init();
  browse_init();
  now_playing_push();
  if (!thumbs_init()) {
    now_playing_set_status("Not enough memory for thumbnails");
  }
  if (!comm_init()) {
    now_playing_set_status("Watch messaging failed to open");
    return;
  }
  if (!comm_send(CMD_HELLO, 0, 0, 0)) {
    now_playing_set_status("Could not reach phone");
    return;
  }
  now_playing_arm_watchdog();
}

static void deinit(void) {
  comm_deinit();
  browse_deinit();
  actions_deinit();
  now_playing_deinit();
  art_deinit();
  thumbs_deinit();
}

int main(void) {
  init();
  app_event_loop();
  deinit();
}
