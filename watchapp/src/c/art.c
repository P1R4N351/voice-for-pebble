#include "art.h"
#include "protocol.h"
#include "util.h"

typedef struct {
  GBitmap *bitmap;
  uint32_t id;
  uint32_t total;
  uint32_t received;
  uint16_t row_bytes;
  bool ready;
} Art;

static Art s_art;

GSize art_wanted_size(void) {
  return PBL_IF_COLOR_ELSE(GSize(88, 88), GSize(56, 56));
}

uint8_t art_wanted_format(void) {
  return PBL_IF_COLOR_ELSE(ART_FMT_8BIT, ART_FMT_1BIT);
}

static bool clear(void) {
  const bool had = s_art.ready;
  if (s_art.bitmap != NULL) {
    gbitmap_destroy(s_art.bitmap);
  }
  memset(&s_art, 0, sizeof(s_art));
  return had;
}

static uint16_t row_bytes_for(uint8_t fmt, uint16_t w) {
  return fmt == ART_FMT_1BIT ? (uint16_t)((w + 7) / 8) : w;
}

// Header: ART_ID + ART_FMT (+ ART_W, ART_H, ART_TOTAL unless fmt is NONE).
static bool apply_header(const DictionaryIterator *iter, uint32_t id, uint32_t fmt) {
  uint32_t w = 0;
  uint32_t h = 0;
  uint32_t total = 0;
  const bool had = clear();
  if (fmt == ART_FMT_NONE) {
    return had;
  }
  if (fmt != art_wanted_format() || !util_read_uint(iter, MESSAGE_KEY_ART_W, &w) ||
      !util_read_uint(iter, MESSAGE_KEY_ART_H, &h) ||
      !util_read_uint(iter, MESSAGE_KEY_ART_TOTAL, &total) || w == 0 || h == 0 ||
      w > ART_MAX_SIDE || h > ART_MAX_SIDE) {
    APP_LOG(APP_LOG_LEVEL_WARNING, "art header rejected fmt=%lu w=%lu h=%lu",
            (unsigned long)fmt, (unsigned long)w, (unsigned long)h);
    return had;
  }
  const uint16_t row_bytes = row_bytes_for((uint8_t)fmt, (uint16_t)w);
  if (total != (uint32_t)row_bytes * h) {
    APP_LOG(APP_LOG_LEVEL_WARNING, "art total %lu != %u x %lu", (unsigned long)total,
            row_bytes, (unsigned long)h);
    return had;
  }
  const GBitmapFormat gfmt = fmt == ART_FMT_1BIT ? GBitmapFormat1Bit : GBitmapFormat8Bit;
  s_art.bitmap = gbitmap_create_blank(GSize((int16_t)w, (int16_t)h), gfmt);
  if (s_art.bitmap == NULL) {
    APP_LOG(APP_LOG_LEVEL_ERROR, "art alloc failed %lux%lu", (unsigned long)w, (unsigned long)h);
    return had;
  }
  s_art.id = id;
  s_art.total = total;
  s_art.row_bytes = row_bytes;
  return had;
}

// Copy a span of the packed stream into the bitmap, one row segment at a time: the
// bitmap's stride can exceed the packed row width. At most ART_MAX_SIDE + 1 segments.
static void copy_rows(const uint8_t *src, uint32_t offset, uint16_t length) {
  uint8_t *dst = gbitmap_get_data(s_art.bitmap);
  const uint16_t stride = gbitmap_get_bytes_per_row(s_art.bitmap);
  uint16_t copied = 0;
  for (uint16_t guard = 0; copied < length && guard <= ART_MAX_SIDE; guard++) {
    const uint32_t pos = offset + copied;
    const uint16_t col = (uint16_t)(pos % s_art.row_bytes);
    const uint16_t room = (uint16_t)(s_art.row_bytes - col);
    const uint16_t n = (uint16_t)(length - copied < room ? length - copied : room);
    memcpy(dst + (pos / s_art.row_bytes) * stride + col, src + copied, n);
    copied = (uint16_t)(copied + n);
  }
}

// Chunk: ART_ID + ART_OFFSET + ART_DATA, in order. Anything else is dropped.
static bool apply_chunk(const DictionaryIterator *iter, uint32_t id, const Tuple *data) {
  uint32_t offset = 0;
  if (s_art.bitmap == NULL || s_art.ready || id != s_art.id ||
      !util_read_uint(iter, MESSAGE_KEY_ART_OFFSET, &offset) || offset != s_art.received ||
      data->type != TUPLE_BYTE_ARRAY || data->length == 0 ||
      data->length > ART_CHUNK_MAX || offset + data->length > s_art.total) {
    return false;
  }
  copy_rows(data->value->data, offset, data->length);
  s_art.received += data->length;
  if (s_art.received == s_art.total) {
    s_art.ready = true;
    return true;
  }
  return false;
}

bool art_apply(const DictionaryIterator *iter) {
  uint32_t id = 0;
  uint32_t fmt = 0;
  if (!util_read_uint(iter, MESSAGE_KEY_ART_ID, &id)) {
    return false;
  }
  const Tuple *data = dict_find(iter, MESSAGE_KEY_ART_DATA);
  if (data != NULL) {
    return apply_chunk(iter, id, data);
  }
  if (util_read_uint(iter, MESSAGE_KEY_ART_FMT, &fmt)) {
    return apply_header(iter, id, fmt);
  }
  return false;
}

GBitmap *art_bitmap(void) { return s_art.ready ? s_art.bitmap : NULL; }

void art_init(void) { memset(&s_art, 0, sizeof(s_art)); }

void art_deinit(void) { clear(); }
