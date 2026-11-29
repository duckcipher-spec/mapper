use crate::protocol::RELIC_HEARTBEAT_TIMEOUT_MS;
use std::sync::atomic::{AtomicBool, AtomicU64, AtomicU8, Ordering};
use std::sync::Arc;
use std::thread::{self, JoinHandle};
use std::time::{Duration, Instant};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum WatchdogState {
    Idle = 0,
    Armed = 1,
    Triggered = 2,
    Stopped = 3,
}

impl WatchdogState {
    fn from_u8(v: u8) -> Self {
        match v {
            1 => Self::Armed,
            2 => Self::Triggered,
            3 => Self::Stopped,
            _ => Self::Idle,
        }
    }
}

pub struct SafetyWatchdog {
    last_beat_ms: Arc<AtomicU64>,
    state_code: Arc<AtomicU8>,
    stop_flag: Arc<AtomicBool>,
    timeout_ms: u64,
    origin: Instant,
}

impl Default for SafetyWatchdog {
    fn default() -> Self {
        Self::new()
    }
}

impl SafetyWatchdog {
    pub fn new() -> Self {
        Self::with_timeout(RELIC_HEARTBEAT_TIMEOUT_MS)
    }

    pub fn with_timeout(timeout_ms: u64) -> Self {
        Self {
            last_beat_ms: Arc::new(AtomicU64::new(0)),
            state_code: Arc::new(AtomicU8::new(WatchdogState::Idle as u8)),
            stop_flag: Arc::new(AtomicBool::new(false)),
            timeout_ms: timeout_ms.max(50),
            origin: Instant::now(),
        }
    }

    pub fn state(&self) -> WatchdogState {
        WatchdogState::from_u8(self.state_code.load(Ordering::Acquire))
    }

    pub fn arm(&self) {
        self.pulse();
        self.state_code.store(WatchdogState::Armed as u8, Ordering::Release);
    }

    pub fn disarm(&self) {
        self.state_code.store(WatchdogState::Idle as u8, Ordering::Release);
    }

    pub fn pulse(&self) {
        let elapsed = self.origin.elapsed().as_millis() as u64;
        self.last_beat_ms.store(elapsed, Ordering::Release);
    }

    pub fn stop(&self) {
        self.stop_flag.store(true, Ordering::Release);
        self.state_code.store(WatchdogState::Stopped as u8, Ordering::Release);
    }

    pub fn spawn<F>(&self, on_timeout: F) -> JoinHandle<()>
    where
        F: Fn() + Send + 'static,
    {
        let last_beat = Arc::clone(&self.last_beat_ms);
        let state_code = Arc::clone(&self.state_code);
        let stop = Arc::clone(&self.stop_flag);
        let timeout_ms = self.timeout_ms;
        let origin = self.origin;
        let poll_ms = (timeout_ms / 10).clamp(15, 150);
        thread::spawn(move || {
            while !stop.load(Ordering::Acquire) {
                thread::sleep(Duration::from_millis(poll_ms));
                if state_code.load(Ordering::Acquire) != WatchdogState::Armed as u8 {
                    continue;
                }
                let now = origin.elapsed().as_millis() as u64;
                let last = last_beat.load(Ordering::Acquire);
                if now.saturating_sub(last) > timeout_ms {
                    state_code.store(WatchdogState::Triggered as u8, Ordering::Release);
                    let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(&on_timeout));
                }
            }
        })
    }
}
