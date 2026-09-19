#pragma once
#include <pebble.h>

// Browse-row thumbnails in a fixed pool of THUMB_SLOTS bitmaps, reused least-recently-used.
bool thumbs_init(void);
void thumbs_deinit(void);
GSize thumbs_size(void);
// The thumbnail for (list, index), or NULL if none is held (never received, or evicted).
GBitmap *thumbs_find(uint16_t list_id, uint16_t index);
// Consumes a THUMB_* message. Returns true if it was one; *has is false for "no cover".
bool thumbs_apply(const DictionaryIterator *iter, uint16_t *list_id, uint16_t *index, bool *has);
