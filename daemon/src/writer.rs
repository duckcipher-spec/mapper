use crate::ffi;
use crate::protocol::{RelicTouchCommand, TOUCH_DOWN, TOUCH_SYNC_BATCH, TOUCH_UP};
use crate::shm::SharedSpscRing;
use crate::uinput::UinputTouchDevice;
use std::sync::atomic::{AtomicBool, AtomicU32, Ordering};
use std::sync::{Arc, Mutex};
use std::thread::{self, JoinHandle};
use std::time::Duration;

pub struct WriterThread {
    handle: Option<JoinHandle<()>>,
}

impl WriterThread {
    pub fn spawn(
        outbound_ring: Arc<SharedSpscRing<RelicTouchCommand>>,
        uinput_dev: Arc<Mutex<Option<UinputTouchDevice>>>,
        active: Arc<AtomicBool>,
        last_ring_latency_us: Arc<AtomicU32>,
    ) -> Self {
        let handle = thread::spawn(move || {
            let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(move || {
                ffi::boost_realtime_priority();
                while active.load(Ordering::Acquire) {
                    let mut drained_any = false;
                    let mut last_ts = 0u64;
                    if let Ok(mut guard) = uinput_dev.lock() {
                        if let Some(ref mut dev) = *guard {
                            while let Some(cmd) = outbound_ring.try_pop() {
                                drained_any = true;
                                if cmd.timestamp_ns > 0 {
                                    last_ts = cmd.timestamp_ns;
                                }
                                let _ = dev.enqueue_command(&cmd);
                            }
                            if drained_any {
                                let _ = dev.flush_syn_batch();
                            }
                        }
                    }
                    if drained_any && last_ts > 0 {
                        let now = ffi::monotonic_now_ns();
                        let lat_us = now.saturating_sub(last_ts) / 1000;
                        last_ring_latency_us.store(lat_us.min(u32::MAX as u64) as u32, Ordering::Release);
                    }
                    if !drained_any {
                        thread::sleep(Duration::from_micros(250));
                    }
                }
            }));
        });
        Self {
            handle: Some(handle),
        }
    }

    pub fn inject_test_tap(
        outbound_ring: &SharedSpscRing<RelicTouchCommand>,
        x_abs: i32,
        y_abs: i32,
    ) -> bool {
        let now = ffi::monotonic_now_ns();
        let down = RelicTouchCommand {
            timestamp_ns: now,
            slot: 15,
            action: TOUCH_DOWN,
            flags: 0,
            tracking_id: 65000,
            x_abs,
            y_abs,
        };
        let sync1 = RelicTouchCommand {
            timestamp_ns: now,
            slot: 15,
            action: TOUCH_SYNC_BATCH,
            flags: 0,
            tracking_id: 0,
            x_abs: 0,
            y_abs: 0,
        };
        if !outbound_ring.try_push(down) || !outbound_ring.try_push(sync1) {
            return false;
        }
        thread::sleep(Duration::from_millis(35));
        let end_ts = ffi::monotonic_now_ns();
        let up = RelicTouchCommand {
            timestamp_ns: end_ts,
            slot: 15,
            action: TOUCH_UP,
            flags: 0,
            tracking_id: -1,
            x_abs,
            y_abs,
        };
        let sync2 = RelicTouchCommand {
            timestamp_ns: end_ts,
            slot: 15,
            action: TOUCH_SYNC_BATCH,
            flags: 0,
            tracking_id: 0,
            x_abs: 0,
            y_abs: 0,
        };
        outbound_ring.try_push(up) && outbound_ring.try_push(sync2)
    }

    pub fn join(mut self) {
        if let Some(h) = self.handle.take() {
            let _ = h.join();
        }
    }
}
