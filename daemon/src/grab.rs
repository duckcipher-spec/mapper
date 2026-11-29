use crate::error::DaemonError;
use crate::evdev::{discover_input_devices, EvdevDevice};
use crate::ffi;
use std::os::fd::RawFd;
use std::sync::atomic::{AtomicBool, AtomicU16, Ordering};

pub struct GrabbedEntry {
    pub device: EvdevDevice,
    pub grabbed: bool,
}

impl GrabbedEntry {
    pub fn set_grab(&mut self, enable: bool) -> Result<(), DaemonError> {
        if self.grabbed == enable {
            return Ok(());
        }
        ffi::ioctl_int(self.device.raw_fd(), ffi::EVIOCGRAB, if enable { 1 } else { 0 })?;
        self.grabbed = enable;
        Ok(())
    }
}

impl Drop for GrabbedEntry {
    fn drop(&mut self) {
        if self.grabbed {
            let _ = ffi::ioctl_int(self.device.raw_fd(), ffi::EVIOCGRAB, 0);
            self.grabbed = false;
        }
    }
}

pub struct GrabController {
    entries: Vec<GrabbedEntry>,
    detected_count: AtomicU16,
    grabbed_count: AtomicU16,
    grab_active: AtomicBool,
}

impl Default for GrabController {
    fn default() -> Self {
        Self::new()
    }
}

impl GrabController {
    pub fn new() -> Self {
        Self {
            entries: Vec::new(),
            detected_count: AtomicU16::new(0),
            grabbed_count: AtomicU16::new(0),
            grab_active: AtomicBool::new(false),
        }
    }

    pub fn rescan_and_grab(&mut self, enable_grab: bool) {
        self.ungrab_all();
        self.entries.clear();
        let discovered = discover_input_devices();
        self.detected_count.store(discovered.len() as u16, Ordering::Release);
        let mut grabbed_ok: u16 = 0;
        for (idx, info) in discovered.iter().enumerate() {
            if let Ok(dev) = EvdevDevice::open(&info.path, idx as u16) {
                let mut entry = GrabbedEntry {
                    device: dev,
                    grabbed: false,
                };
                if enable_grab && entry.set_grab(true).is_ok() {
                    grabbed_ok = grabbed_ok.saturating_add(1);
                }
                self.entries.push(entry);
            }
        }
        self.grabbed_count.store(grabbed_ok, Ordering::Release);
        self.grab_active.store(grabbed_ok > 0, Ordering::Release);
    }

    pub fn ungrab_all(&mut self) {
        for entry in &mut self.entries {
            let _ = entry.set_grab(false);
        }
        self.grabbed_count.store(0, Ordering::Release);
        self.grab_active.store(false, Ordering::Release);
    }

    pub fn collect_fds(&self, out: &mut Vec<RawFd>) {
        out.clear();
        for entry in &self.entries {
            out.push(entry.device.raw_fd());
        }
    }

    pub fn entries(&self) -> &[GrabbedEntry] {
        &self.entries
    }

    pub fn detected_devices(&self) -> u16 {
        self.detected_count.load(Ordering::Acquire)
    }

    pub fn grabbed_devices(&self) -> u16 {
        self.grabbed_count.load(Ordering::Acquire)
    }

    pub fn is_grab_active(&self) -> bool {
        self.grab_active.load(Ordering::Acquire)
    }
}

impl Drop for GrabController {
    fn drop(&mut self) {
        self.ungrab_all();
    }
}
