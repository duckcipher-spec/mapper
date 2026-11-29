use crate::error::DaemonError;

pub const RELIC_PROTO_MAGIC: u32 = 0x524D_5031;
pub const RELIC_PROTO_VERSION: u16 = 1;
pub const RELIC_RING_CAPACITY: usize = 1024;
pub const RELIC_RING_MASK: usize = RELIC_RING_CAPACITY - 1;
pub const RELIC_HEARTBEAT_TIMEOUT_MS: u64 = 1500;
pub const MODE_FLAG_GRAB_ENABLE: u32 = 1;
pub const MODE_FLAG_GRAB_DISABLE: u32 = 2;

pub const MSG_HANDSHAKE_REQ: u16 = 1;
pub const MSG_HANDSHAKE_ACK: u16 = 2;
pub const MSG_SET_MODE: u16 = 3;
pub const MSG_HEARTBEAT: u16 = 4;
pub const MSG_ATTACH_MEMFD: u16 = 5;
pub const MSG_CONFIG_UPDATE: u16 = 6;
pub const MSG_STOP_DAEMON: u16 = 7;
pub const MSG_TELEMETRY: u16 = 8;
pub const MSG_ERROR: u16 = 9;
pub const MSG_TEST_INJECT: u16 = 10;
pub const MSG_DISPLAY_APPLY: u16 = 11;
pub const MSG_DISPLAY_CONFIRM: u16 = 12;
pub const MSG_DISPLAY_RESTORE: u16 = 13;
pub const MSG_DISPLAY_STATUS: u16 = 14;

pub const TOUCH_DOWN: u8 = 1;
pub const TOUCH_MOVE: u8 = 2;
pub const TOUCH_UP: u8 = 3;
pub const TOUCH_SYNC_BATCH: u8 = 4;
pub const TOUCH_RELEASE_ALL: u8 = 5;
pub const KEY_PASSTHROUGH: u8 = 6;

#[allow(dead_code)]
#[repr(C)]
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct RelicControlHeader {
    pub magic: u32,
    pub version: u16,
    pub msg_type: u16,
    pub payload_len: u32,
    pub crc32: u32,
}

#[allow(dead_code)]
#[repr(C)]
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct RelicHandshakePayload {
    pub client_pid: u32,
    pub screen_width: u16,
    pub screen_height: u16,
    pub display_dpi: u16,
    pub reserved: u16,
    pub auth_token: u32,
}

#[allow(dead_code)]
#[repr(C)]
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct RelicModePayload {
    pub mode: u32,
    pub flags: u32,
}

#[allow(dead_code)]
#[repr(C)]
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct RelicTelemetryPayload {
    pub input_latency_us: u64,
    pub frame_time_us: u64,
    pub events_per_sec: u32,
    pub ring_latency_us: u32,
    pub detected_devices: u16,
    pub grabbed_devices: u16,
    pub grab_active: u8,
    pub reserved: [u8; 3],
}

#[allow(dead_code)]
#[repr(C)]
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct RelicTestInjectPayload {
    pub x_abs: i32,
    pub y_abs: i32,
}

#[allow(dead_code)]
#[repr(C)]
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct RelicDisplayApplyPayload {
    pub width: u32,
    pub height: u32,
    pub density: u32,
    pub confirm_timeout_sec: u32,
}

#[allow(dead_code)]
#[repr(C)]
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct RelicDisplayStatusPayload {
    pub phys_width: u32,
    pub phys_height: u32,
    pub phys_density: u32,
    pub active_width: u32,
    pub active_height: u32,
    pub active_density: u32,
    pub dirty: u8,
    pub pending_confirm: u8,
    pub remaining_sec: u8,
    pub status_code: u8,
}

#[allow(dead_code)]
#[repr(C)]
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct RelicRawInputEvent {
    pub timestamp_ns: u64,
    pub ev_type: u16,
    pub code: u16,
    pub value: i32,
    pub device_id: u16,
    pub device_cpi: u16,
    pub flags: u32,
}

#[allow(dead_code)]
#[repr(C)]
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct RelicTouchCommand {
    pub timestamp_ns: u64,
    pub slot: u8,
    pub action: u8,
    pub flags: u16,
    pub tracking_id: i32,
    pub x_abs: i32,
    pub y_abs: i32,
}

#[allow(dead_code)]
#[repr(C)]
pub struct RelicSharedRingHeader {
    pub magic: u32,
    pub version: u32,
    pub capacity: u32,
    pub entry_size: u32,
    pub pad_meta: [u8; 48],
    pub write_index: u32,
    pub pad_write: [u8; 60],
    pub read_index: u32,
    pub pad_read: [u8; 60],
}

pub fn crc32_compute(data: &[u8]) -> u32 {
    let mut crc: u32 = 0xFFFF_FFFF;
    for &byte in data {
        crc ^= u32::from(byte);
        for _ in 0..8 {
            let mask = (crc & 1).wrapping_neg();
            crc = (crc >> 1) ^ (0xEDB8_8320 & mask);
        }
    }
    !crc
}

impl RelicControlHeader {
    pub const SIZE: usize = 16;

    pub fn encode(&self) -> [u8; Self::SIZE] {
        let mut buf = [0u8; Self::SIZE];
        buf[0..4].copy_from_slice(&self.magic.to_le_bytes());
        buf[4..6].copy_from_slice(&self.version.to_le_bytes());
        buf[6..8].copy_from_slice(&self.msg_type.to_le_bytes());
        buf[8..12].copy_from_slice(&self.payload_len.to_le_bytes());
        buf[12..16].copy_from_slice(&self.crc32.to_le_bytes());
        buf
    }

    pub fn decode(bytes: &[u8; Self::SIZE]) -> Result<Self, DaemonError> {
        let magic = u32::from_le_bytes([bytes[0], bytes[1], bytes[2], bytes[3]]);
        if magic != RELIC_PROTO_MAGIC {
            return Err(DaemonError::BadMagic(magic));
        }
        let version = u16::from_le_bytes([bytes[4], bytes[5]]);
        if version != RELIC_PROTO_VERSION {
            return Err(DaemonError::VersionMismatch(version));
        }
        let msg_type = u16::from_le_bytes([bytes[6], bytes[7]]);
        let payload_len = u32::from_le_bytes([bytes[8], bytes[9], bytes[10], bytes[11]]);
        if payload_len > 4096 {
            return Err(DaemonError::InvalidLength(payload_len));
        }
        let crc32 = u32::from_le_bytes([bytes[12], bytes[13], bytes[14], bytes[15]]);
        Ok(Self {
            magic,
            version,
            msg_type,
            payload_len,
            crc32,
        })
    }

    pub fn verify_payload(&self, payload: &[u8]) -> Result<(), DaemonError> {
        if payload.len() != self.payload_len as usize {
            return Err(DaemonError::InvalidLength(payload.len() as u32));
        }
        let actual = crc32_compute(payload);
        if actual != self.crc32 {
            return Err(DaemonError::BadChecksum {
                expected: self.crc32,
                actual,
            });
        }
        Ok(())
    }
}

impl RelicHandshakePayload {
    pub const SIZE: usize = 16;

    pub fn decode(bytes: &[u8]) -> Result<Self, DaemonError> {
        if bytes.len() < 12 {
            return Err(DaemonError::InvalidLength(bytes.len() as u32));
        }
        let auth_token = if bytes.len() >= Self::SIZE {
            u32::from_le_bytes([bytes[12], bytes[13], bytes[14], bytes[15]])
        } else {
            0
        };
        Ok(Self {
            client_pid: u32::from_le_bytes([bytes[0], bytes[1], bytes[2], bytes[3]]),
            screen_width: u16::from_le_bytes([bytes[4], bytes[5]]),
            screen_height: u16::from_le_bytes([bytes[6], bytes[7]]),
            display_dpi: u16::from_le_bytes([bytes[8], bytes[9]]),
            reserved: u16::from_le_bytes([bytes[10], bytes[11]]),
            auth_token,
        })
    }
}

impl RelicTelemetryPayload {
    pub const SIZE: usize = 32;

    pub fn encode(&self) -> [u8; Self::SIZE] {
        let mut buf = [0u8; Self::SIZE];
        buf[0..8].copy_from_slice(&self.input_latency_us.to_le_bytes());
        buf[8..16].copy_from_slice(&self.frame_time_us.to_le_bytes());
        buf[16..20].copy_from_slice(&self.events_per_sec.to_le_bytes());
        buf[20..24].copy_from_slice(&self.ring_latency_us.to_le_bytes());
        buf[24..26].copy_from_slice(&self.detected_devices.to_le_bytes());
        buf[26..28].copy_from_slice(&self.grabbed_devices.to_le_bytes());
        buf[28] = self.grab_active;
        buf[29..32].copy_from_slice(&self.reserved);
        buf
    }
}

impl RelicTestInjectPayload {
    pub const SIZE: usize = 8;

    pub fn decode(bytes: &[u8]) -> Result<Self, DaemonError> {
        if bytes.len() < Self::SIZE {
            return Err(DaemonError::InvalidLength(bytes.len() as u32));
        }
        Ok(Self {
            x_abs: i32::from_le_bytes([bytes[0], bytes[1], bytes[2], bytes[3]]),
            y_abs: i32::from_le_bytes([bytes[4], bytes[5], bytes[6], bytes[7]]),
        })
    }
}

impl RelicDisplayApplyPayload {
    pub const SIZE: usize = 16;

    pub fn decode(bytes: &[u8]) -> Result<Self, DaemonError> {
        if bytes.len() < Self::SIZE {
            return Err(DaemonError::InvalidLength(bytes.len() as u32));
        }
        Ok(Self {
            width: u32::from_le_bytes([bytes[0], bytes[1], bytes[2], bytes[3]]),
            height: u32::from_le_bytes([bytes[4], bytes[5], bytes[6], bytes[7]]),
            density: u32::from_le_bytes([bytes[8], bytes[9], bytes[10], bytes[11]]),
            confirm_timeout_sec: u32::from_le_bytes([bytes[12], bytes[13], bytes[14], bytes[15]]),
        })
    }
}

impl RelicDisplayStatusPayload {
    pub const SIZE: usize = 28;

    pub fn encode(&self) -> [u8; Self::SIZE] {
        let mut buf = [0u8; Self::SIZE];
        buf[0..4].copy_from_slice(&self.phys_width.to_le_bytes());
        buf[4..8].copy_from_slice(&self.phys_height.to_le_bytes());
        buf[8..12].copy_from_slice(&self.phys_density.to_le_bytes());
        buf[12..16].copy_from_slice(&self.active_width.to_le_bytes());
        buf[16..20].copy_from_slice(&self.active_height.to_le_bytes());
        buf[20..24].copy_from_slice(&self.active_density.to_le_bytes());
        buf[24] = self.dirty;
        buf[25] = self.pending_confirm;
        buf[26] = self.remaining_sec;
        buf[27] = self.status_code;
        buf
    }
}
