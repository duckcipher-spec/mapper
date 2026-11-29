#ifndef RELIC_PROTOCOL_H
#define RELIC_PROTOCOL_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define RELIC_PROTO_MAGIC 0x524D5031U
#define RELIC_PROTO_VERSION 1U
#define RELIC_RING_CAPACITY 1024U
#define RELIC_RING_MASK 1023U
#define RELIC_MAX_SLOTS 16U
#define RELIC_HEARTBEAT_TIMEOUT_MS 1500U
#define RELIC_MODE_FLAG_GRAB_ENABLE 1U
#define RELIC_MODE_FLAG_GRAB_DISABLE 2U

typedef enum RelicMsgType {
    RELIC_MSG_HANDSHAKE_REQ = 1,
    RELIC_MSG_HANDSHAKE_ACK = 2,
    RELIC_MSG_SET_MODE = 3,
    RELIC_MSG_HEARTBEAT = 4,
    RELIC_MSG_ATTACH_MEMFD = 5,
    RELIC_MSG_CONFIG_UPDATE = 6,
    RELIC_MSG_STOP_DAEMON = 7,
    RELIC_MSG_TELEMETRY = 8,
    RELIC_MSG_ERROR = 9,
    RELIC_MSG_TEST_INJECT = 10,
    RELIC_MSG_DISPLAY_APPLY = 11,
    RELIC_MSG_DISPLAY_CONFIRM = 12,
    RELIC_MSG_DISPLAY_RESTORE = 13,
    RELIC_MSG_DISPLAY_STATUS = 14
} RelicMsgType;

typedef enum RelicDaemonMode {
    RELIC_MODE_UI = 0,
    RELIC_MODE_GAME = 1,
    RELIC_MODE_TYPING = 2
} RelicDaemonMode;

typedef enum RelicTouchAction {
    RELIC_TOUCH_DOWN = 1,
    RELIC_TOUCH_MOVE = 2,
    RELIC_TOUCH_UP = 3,
    RELIC_TOUCH_SYNC_BATCH = 4,
    RELIC_TOUCH_RELEASE_ALL = 5,
    RELIC_KEY_PASSTHROUGH = 6
} RelicTouchAction;

typedef struct RelicControlHeader {
    uint32_t magic;
    uint16_t version;
    uint16_t msg_type;
    uint32_t payload_len;
    uint32_t crc32;
} RelicControlHeader;

typedef struct RelicHandshakePayload {
    uint32_t client_pid;
    uint16_t screen_width;
    uint16_t screen_height;
    uint16_t display_dpi;
    uint16_t reserved;
    uint32_t auth_token;
} RelicHandshakePayload;

typedef struct RelicModePayload {
    uint32_t mode;
    uint32_t flags;
} RelicModePayload;

typedef struct RelicTelemetryPayload {
    uint64_t input_latency_us;
    uint64_t frame_time_us;
    uint32_t events_per_sec;
    uint32_t ring_latency_us;
    uint16_t detected_devices;
    uint16_t grabbed_devices;
    uint8_t grab_active;
    uint8_t reserved[3];
} RelicTelemetryPayload;

typedef struct RelicTestInjectPayload {
    int32_t x_abs;
    int32_t y_abs;
} RelicTestInjectPayload;

typedef struct RelicDisplayApplyPayload {
    uint32_t width;
    uint32_t height;
    uint32_t density;
    uint32_t confirm_timeout_sec;
} RelicDisplayApplyPayload;

typedef struct RelicDisplayStatusPayload {
    uint32_t phys_width;
    uint32_t phys_height;
    uint32_t phys_density;
    uint32_t active_width;
    uint32_t active_height;
    uint32_t active_density;
    uint8_t dirty;
    uint8_t pending_confirm;
    uint8_t remaining_sec;
    uint8_t status_code;
} RelicDisplayStatusPayload;

typedef struct RelicRawInputEvent {
    uint64_t timestamp_ns;
    uint16_t ev_type;
    uint16_t code;
    int32_t value;
    uint16_t device_id;
    uint16_t device_cpi;
    uint32_t flags;
} RelicRawInputEvent;

typedef struct RelicTouchCommand {
    uint64_t timestamp_ns;
    uint8_t slot;
    uint8_t action;
    uint16_t flags;
    int32_t tracking_id;
    int32_t x_abs;
    int32_t y_abs;
} RelicTouchCommand;

typedef struct RelicSharedRingHeader {
    uint32_t magic;
    uint32_t version;
    uint32_t capacity;
    uint32_t entry_size;
    uint8_t pad_meta[48];
    uint32_t write_index;
    uint8_t pad_write[60];
    uint32_t read_index;
    uint8_t pad_read[60];
} RelicSharedRingHeader;

static inline uint32_t relic_crc32_compute(const uint8_t* data, uint32_t len) {
    uint32_t crc = 0xFFFFFFFFU;
    for (uint32_t i = 0; i < len; ++i) {
        crc ^= (uint32_t)data[i];
        for (uint32_t bit = 0; bit < 8; ++bit) {
            uint32_t mask = (uint32_t)(-(int32_t)(crc & 1U));
            crc = (crc >> 1U) ^ (0xEDB88320U & mask);
        }
    }
    return ~crc;
}

#ifdef __cplusplus
}
#endif

#endif
