#![forbid(unsafe_op_in_unsafe_fn)]

mod display;
mod error;
mod evdev;
mod ffi;
mod grab;
mod ipc;
mod protocol;
mod shm;
mod supervisor;
mod uinput;
mod watchdog;
mod writer;

const DEFAULT_SOCKET_PATH: &str = "/data/local/tmp/relic_mouse_pro.sock";
const DAEMON_CRASH_LOG_PATH: &str = "/data/local/tmp/relic_daemon_crash.log";

fn parse_cli_args() -> (String, u32) {
    let args: Vec<String> = std::env::args().collect();
    let mut socket_path = DEFAULT_SOCKET_PATH.to_string();
    let mut token: u32 = 0;
    let mut i = 1usize;
    while i < args.len() {
        if args[i] == "--token" {
            if let Some(val) = args.get(i + 1) {
                token = u32::from_str_radix(val.trim_start_matches("0x"), 16)
                    .or_else(|_| val.parse::<u32>())
                    .unwrap_or(0);
                i += 2;
                continue;
            }
        } else if !args[i].starts_with("--") {
            socket_path = args[i].clone();
        }
        i += 1;
    }
    (socket_path, token)
}

fn install_panic_hook() {
    std::panic::set_hook(Box::new(|info| {
        let msg = format!("relic_daemon_panic:{info}\n");
        let _ = std::fs::write(DAEMON_CRASH_LOG_PATH, msg.as_bytes());
    }));
}

fn main() {
    install_panic_hook();
    let (socket_path, token) = parse_cli_args();
    if let Err(err) = supervisor::run_daemon(&socket_path, token) {
        eprintln!("relic_daemon_error:{err}");
        std::process::exit(1);
    }
}

#[cfg(test)]
mod tests {
    use super::evdev::{classify_capabilities, parse_raw_linux_event, DeviceClass};
    use super::ffi;
    use super::ipc;
    use super::protocol::*;
    use super::watchdog::{SafetyWatchdog, WatchdogState};
    use std::sync::atomic::{AtomicBool, Ordering};
    use std::sync::Arc;
    use std::thread;
    use std::time::Duration;

    fn set_bit(bits: &mut [u8], bit: u16) {
        let idx = usize::from(bit) / 8;
        let shift = usize::from(bit) % 8;
        if let Some(slot) = bits.get_mut(idx) {
            *slot |= 1u8 << shift;
        }
    }

    #[test]
    fn header_roundtrip_and_crc_validation() {
        let payload = [1u8, 2, 3, 4, 5, 6, 7, 8];
        let hdr = RelicControlHeader {
            magic: RELIC_PROTO_MAGIC,
            version: RELIC_PROTO_VERSION,
            msg_type: MSG_HANDSHAKE_REQ,
            payload_len: payload.len() as u32,
            crc32: crc32_compute(&payload),
        };
        let encoded = hdr.encode();
        let decoded = RelicControlHeader::decode(&encoded).expect("valid header");
        assert_eq!(decoded, hdr);
        assert!(decoded.verify_payload(&payload).is_ok());
    }

    #[test]
    fn rejects_version_mismatch_and_bad_token() {
        let mut encoded = RelicControlHeader {
            magic: RELIC_PROTO_MAGIC,
            version: 99,
            msg_type: MSG_HEARTBEAT,
            payload_len: 0,
            crc32: crc32_compute(&[]),
        }
        .encode();
        assert!(RelicControlHeader::decode(&encoded).is_err());
        encoded[0] = 0;
        assert!(RelicControlHeader::decode(&encoded).is_err());
        assert!(ipc::verify_auth_token(0xAABB_CCDD, 0x1122_3344).is_err());
        assert!(ipc::verify_auth_token(0xAABB_CCDD, 0xAABB_CCDD).is_ok());
    }

    #[test]
    fn abi_struct_sizes_match_c_header() {
        assert_eq!(std::mem::size_of::<RelicControlHeader>(), 16);
        assert_eq!(std::mem::size_of::<RelicHandshakePayload>(), 16);
        assert_eq!(std::mem::size_of::<RelicTelemetryPayload>(), 32);
        assert_eq!(std::mem::size_of::<RelicTestInjectPayload>(), 8);
        assert_eq!(std::mem::size_of::<RelicDisplayApplyPayload>(), 16);
        assert_eq!(std::mem::size_of::<RelicDisplayStatusPayload>(), 28);
        assert_eq!(std::mem::size_of::<RelicRawInputEvent>(), 24);
        assert_eq!(std::mem::size_of::<RelicTouchCommand>(), 24);
        assert_eq!(std::mem::size_of::<RelicSharedRingHeader>(), 192);
    }

    #[test]
    fn evdev_classifies_mouse_keyboard_and_ignores_touchscreen() {
        let mut ev_bits = [0u8; 4];
        let mut rel_bits = [0u8; 4];
        let mut key_bits = [0u8; 96];
        let mut prop_bits = [0u8; 4];

        set_bit(&mut ev_bits, ffi::EV_REL);
        set_bit(&mut ev_bits, ffi::EV_KEY);
        set_bit(&mut rel_bits, ffi::REL_X);
        set_bit(&mut rel_bits, ffi::REL_Y);
        set_bit(&mut key_bits, ffi::BTN_LEFT);
        assert_eq!(
            classify_capabilities("USB Gaming Mouse", &ev_bits, &rel_bits, &key_bits, &prop_bits),
            DeviceClass::Mouse
        );

        assert_eq!(
            classify_capabilities(
                "RelicMousePro Virtual Touch",
                &ev_bits,
                &rel_bits,
                &key_bits,
                &prop_bits
            ),
            DeviceClass::Ignored
        );

        set_bit(&mut prop_bits, ffi::INPUT_PROP_DIRECT as u16);
        assert_eq!(
            classify_capabilities("Built-in Touchscreen", &ev_bits, &rel_bits, &key_bits, &prop_bits),
            DeviceClass::Ignored
        );

        let mut kb_ev = [0u8; 4];
        let kb_rel = [0u8; 4];
        let mut kb_key = [0u8; 96];
        let kb_prop = [0u8; 4];
        set_bit(&mut kb_ev, ffi::EV_KEY);
        set_bit(&mut kb_key, ffi::KEY_A);
        set_bit(&mut kb_key, ffi::KEY_SPACE);
        assert_eq!(
            classify_capabilities("USB Keyboard", &kb_ev, &kb_rel, &kb_key, &kb_prop),
            DeviceClass::Keyboard
        );

        let raw = ffi::RawLinuxInputEvent {
            tv_sec: 1,
            tv_usec: 2,
            type_: ffi::EV_REL,
            code: ffi::REL_X,
            value: 14,
        };
        let parsed = parse_raw_linux_event(&raw, 3, 1600, 999).expect("rel event");
        assert_eq!(parsed.value, 14);
        assert_eq!(parsed.device_id, 3);
        assert_eq!(parsed.device_cpi, 1600);
    }

    #[test]
    fn watchdog_triggers_ungrab_callback_after_heartbeat_timeout() {
        let wd = SafetyWatchdog::with_timeout(80);
        assert_eq!(wd.state(), WatchdogState::Idle);
        let triggered = Arc::new(AtomicBool::new(false));
        let flag = Arc::clone(&triggered);
        let handle = wd.spawn(move || {
            flag.store(true, Ordering::Release);
        });
        wd.arm();
        assert_eq!(wd.state(), WatchdogState::Armed);
        thread::sleep(Duration::from_millis(180));
        assert!(triggered.load(Ordering::Acquire));
        assert_eq!(wd.state(), WatchdogState::Triggered);
        wd.stop();
        let _ = handle.join();
    }

    #[test]
    fn writer_single_owner_multitouch_batch_and_zero_stuck_slots() {
        use super::uinput::MtProtocolBatcher;

        let mut batcher = MtProtocolBatcher::new();
        let emitted: std::cell::RefCell<Vec<Vec<ffi::RawLinuxInputEvent>>> =
            std::cell::RefCell::new(Vec::new());
        let mut sink = |evs: &[ffi::RawLinuxInputEvent]| -> Result<(), super::error::DaemonError> {
            emitted.borrow_mut().push(evs.to_vec());
            Ok(())
        };

        let commands = [
            RelicTouchCommand {
                timestamp_ns: 1000,
                slot: 3,
                action: TOUCH_DOWN,
                flags: 0,
                tracking_id: 101,
                x_abs: 400,
                y_abs: 700,
            },
            RelicTouchCommand {
                timestamp_ns: 1001,
                slot: 1,
                action: TOUCH_DOWN,
                flags: 0,
                tracking_id: 102,
                x_abs: 1500,
                y_abs: 540,
            },
            RelicTouchCommand {
                timestamp_ns: 1002,
                slot: 4,
                action: TOUCH_DOWN,
                flags: 0,
                tracking_id: 103,
                x_abs: 2050,
                y_abs: 820,
            },
            RelicTouchCommand {
                timestamp_ns: 1003,
                slot: 11,
                action: TOUCH_DOWN,
                flags: 0,
                tracking_id: 104,
                x_abs: 1880,
                y_abs: 400,
            },
            RelicTouchCommand {
                timestamp_ns: 1004,
                slot: 0,
                action: TOUCH_SYNC_BATCH,
                flags: 0,
                tracking_id: 0,
                x_abs: 0,
                y_abs: 0,
            },
        ];

        for cmd in &commands {
            assert!(batcher.enqueue(cmd, &mut sink).is_ok());
        }
        assert_eq!(batcher.active_slot_count(), 4);
        assert!(batcher.is_slot_active(1));
        assert!(batcher.is_slot_active(3));
        assert!(batcher.is_slot_active(4));
        assert!(batcher.is_slot_active(11));
        assert_eq!(emitted.borrow().len(), 1);
        assert_eq!(
            emitted.borrow()[0].last().map(|e| (e.type_, e.code)),
            Some((ffi::EV_SYN, ffi::SYN_REPORT))
        );

        let release_macro = RelicTouchCommand {
            timestamp_ns: 2000,
            slot: 11,
            action: TOUCH_UP,
            flags: 0,
            tracking_id: -1,
            x_abs: 1880,
            y_abs: 400,
        };
        assert!(batcher.enqueue(&release_macro, &mut sink).is_ok());
        assert!(batcher.flush(&mut sink).is_ok());
        assert_eq!(batcher.active_slot_count(), 3);
        assert!(!batcher.is_slot_active(11));
        assert!(batcher.is_slot_active(3));
        assert!(batcher.is_slot_active(1));

        assert!(batcher.release_all(&mut sink).is_ok());
        assert_eq!(batcher.active_slot_count(), 0);
        let emitted = emitted.borrow();
        let last_batch = emitted.last().expect("release batch emitted");
        assert!(last_batch
            .iter()
            .any(|e| e.type_ == ffi::EV_KEY && e.code == ffi::BTN_TOUCH && e.value == 0));
    }
}
