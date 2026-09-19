#include "thumbs.h"
#include "art.h"
#include "protocol.h"
#include "util.h"

typedef struct {
  GBitmap *bitmap;
  uint32_t used;
  uint16_t list_id;
  uint16_t index;
  bool valid;
} Slot;

static Slot s_slots[THUMB_SLOTS];
static uint32_t s_clock;
static bool s_ready;  // false if any slot failed to allocate: thumbnails are then disabled

GSize thumbs_size(void) {
  return PBL_IF_COLOR_ELSE(GSize(30, 30), GSize(28, 28));
}

static GBitmapFormat bitmap_format(void) {
  return art_wanted_format() == ART_FMT_1BIT ? GBitmapFormat1Bit : GBitmapFormat8Bit;
}

static uint16_t packed_row_bytes(void) {
  const GSize t = thumbs_size();
  return art_wanted_format() == ART_FMT_1BIT ? (uint16_t)((t.w + 7) / 8) : (uint16_t)t.w;
}

bool thumbs_init(void) {
  s_clock = 0;
  s_ready = false;
  for (uint8_t i = 0; i < THUMB_SLOTS; i++) {
    s_slots[i] = (Slot){0};
    s_slots[i].bitmap = gbitmap_create_blank(thumbs_size(), bitmap_format());
    if (s_slots[i].bitmap == NULL) {
      APP_LOG(APP_LOG_LEVEL_ERROR, "thumb slot %u alloc failed", i);
      return false;
    }
  }
  s_ready = true;
  return true;
}

void thumbs_deinit(void) {
  s_ready = false;
  for (uint8_t i = 0; i < THUMB_SLOTS; i++) {
    if (s_slots[i].bitmap != NULL) {
      gbitmap_destroy(s_slots[i].bitmap);
      s_slots[i].bitmap = NULL;
    }
  }
}

GBitmap *thumbs_find(uint16_t list_id, uint16_t index) {
  for (uint8_t i = 0; i < THUMB_SLOTS; i++) {
    if (s_slots[i].valid && s_slots[i].list_id == list_id && s_slots[i].index == index) {
      s_slots[i].used = ++s_clock;
      return s_slots[i].bitmap;
    }
  }
  return NULL;
}

static Slot *victim(uint16_t list_id, uint16_t index) {
  Slot *oldest = &s_slots[0];
  for (uint8_t i = 0; i < THUMB_SLOTS; i++) {
    Slot *s = &s_slots[i];
    if (s->valid && s->list_id == list_id && s->index == index) {
      return s;
    }
    if (!s->valid) {
      return s;
    }
    if (s->used < oldest->used) {
      oldest = s;
    }
  }
  return oldest;
}

// Packed rows into the slot bitmap, whose stride may exceed the packed width.
static bool store(uint16_t list_id, uint16_t index, const Tuple *data) {
  const GSize t = thumbs_size();
  const uint16_t row = packed_row_bytes();
  if (data->type != TUPLE_BYTE_ARRAY || data->length != (uint16_t)(row * t.h)) {
    APP_LOG(APP_LOG_LEVEL_WARNING, "thumb %u/%u: %u bytes, want %u", list_id, index,
            data->length, (unsigned)(row * t.h));
    return false;
  }
  Slot *s = victim(list_id, index);
  uint8_t *dst = gbitmap_get_data(s->bitmap);
  const uint16_t stride = gbitmap_get_bytes_per_row(s->bitmap);
  const uint8_t *src = data->value->data;
  for (int16_t y = 0; y < t.h; y++) {
    memcpy(dst + y * stride, src + y * row, row);
  }
  *s = (Slot){.bitmap = s->bitmap, .used = ++s_clock, .list_id = list_id, .index = index, .valid = true};
  return true;
}

bool thumbs_apply(const DictionaryIterator *iter, uint16_t *list_id, uint16_t *index, bool *has) {
  uint32_t list = 0;
  uint32_t idx = 0;
  uint32_t fmt = 0;
  if (!util_read_uint(iter, MESSAGE_KEY_THUMB_LIST, &list) ||
      !util_read_uint(iter, MESSAGE_KEY_THUMB_INDEX, &idx) ||
      !util_read_uint(iter, MESSAGE_KEY_ART_FMT, &fmt)) {
    return false;
  }
  *list_id = (uint16_t)list;
  *index = (uint16_t)idx;
  const Tuple *data = dict_find(iter, MESSAGE_KEY_ART_DATA);
  *has = s_ready && fmt == art_wanted_format() && data != NULL && store(*list_id, *index, data);
  return true;
}
