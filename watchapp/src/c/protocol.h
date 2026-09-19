#pragma once
// Wire contract with the phone companions. Key numbers live in each variant's
// package.json; the companion's ContractMatchesWatchappTest fails if its Kotlin
// constants drift from either package.json or this header.

#include <pebble.h>

enum {
  CMD_HELLO = 1,
  CMD_PLAY_PAUSE = 2,
  CMD_NEXT = 3,
  CMD_PREV = 4,
  CMD_LOVE = 5,
  CMD_SHUFFLE = 6,
  CMD_REPEAT = 7,
  CMD_VOL_UP = 8,
  CMD_VOL_DOWN = 9,
  CMD_BROWSE_ROOT = 10,
  CMD_OPEN = 11,
  CMD_PLAY_ITEM = 12,
  CMD_SKIP_BACK = 13,
  CMD_SKIP_FWD = 14,
  CMD_CHAPTER_PREV = 15,
  CMD_CHAPTER_NEXT = 16,
  CMD_SOURCE = 17,
  CMD_THUMBS = 18,
};

enum {
  NP_STATE_NONE = 0,
  NP_STATE_PAUSED = 1,
  NP_STATE_PLAYING = 2,
  NP_STATE_BUFFERING = 3,
  NP_STATE_ENDED = 4,
};

enum {
  ART_FMT_NONE = 0,
  ART_FMT_1BIT = 1,
  ART_FMT_8BIT = 2,
};

#define NP_FLAG_LOVED 0x01
#define NP_FLAG_SHUFFLE 0x02
#define NP_FLAG_REPEAT_SHIFT 2
#define NP_FLAG_REPEAT_MASK 0x0C

#define ITEM_FLAG_BROWSABLE 0x01
#define ITEM_FLAG_PLAYABLE 0x02

// Buffer sizes include the terminating NUL. The companion truncates to
// (size - 1) UTF-8 bytes on a code-point boundary, so these are the contract.
#define NP_TITLE_SIZE 64
#define NP_LINE_SIZE 48
#define STATUS_SIZE 64
#define SOURCE_SIZE 16
#define ITEM_LABEL_SIZE 40
#define ITEM_SUB_SIZE 32
#define LIST_TITLE_SIZE 32

#define MAX_ITEMS 40
#define MAX_DEPTH 6

// Cover art: packed rows, no padding. 1-bit rows are ceil(w/8) bytes, LSB = leftmost
// pixel, 1 = white. 8-bit pixels are GColor8 bytes (0bAARRGGBB). Chunks are at most
// ART_CHUNK_MAX bytes; the inbox is sized to hold one chunk plus its keys.
#define ART_CHUNK_MAX 1000
#define ART_MAX_SIDE 100
#define INBOX_SIZE 1280

// Browse-row thumbnails: same pixel formats as cover art, one message each (a thumbnail is
// at most THUMB_MAX_BYTES), requested THUMB_BATCH rows at a time into THUMB_SLOTS bitmaps
// allocated once at startup.
#define THUMB_BATCH 4
#define THUMB_SLOTS 24
#define THUMB_MAX_BYTES 900
