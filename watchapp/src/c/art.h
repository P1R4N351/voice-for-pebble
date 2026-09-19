#pragma once
#include <pebble.h>

// Cover art received from the companion. art_apply() consumes ART_* keys and returns
// true when the visible art changed (became ready or was cleared).
void art_init(void);
void art_deinit(void);
bool art_apply(const DictionaryIterator *iter);
// The finished bitmap, or NULL while absent or incomplete.
GBitmap *art_bitmap(void);
// What this watch asks the companion for (sent in HELLO).
GSize art_wanted_size(void);
uint8_t art_wanted_format(void);
