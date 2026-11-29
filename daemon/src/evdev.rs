use crate::error::DaemonError;
use crate::ffi;
use crate::protocol::RelicRawInputEvent;
use std::fs::{File, OpenOptions};
use std::os::fd::{AsRawFd, RawFd};
use std::path::{Path, PathBuf};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DeviceClass {
    Mouse,
    Keyboard,
    MouseAndKeyboard,
    Ignored,
}

#[derive(Debug, Clone)]
pub struct DiscoveredDevice {
    pub path: PathBuf,
}

pub struct EvdevDevice {
    pub device_id: u16,
    pub cpi: u16,
    file: File,
}

impl EvdevDevice {
    pub fn open(path: &Path, device_id: u16) -> Result<Self, DaemonError> {
        let file = OpenOptions::new().read(true).open(path)?;
        ffi::set_nonblocking(file.as_raw_fd())?;
        Ok(Self {
            device_id,
            cpi: 800,
            file,
        })
    }

    pub fn raw_fd(&self) -> RawFd {
        self.file.as_raw_fd()
    }

    pub fn read_next_event(&self) -> Result<Option<RelicRawInputEvent>, DaemonError> {
        let Some(raw) = ffi::read_raw_input_event(self.file.as_raw_fd())? else {
            return Ok(None);
        };
        Ok(parse_raw_linux_event(&raw, self.device_id, self.cpi, ffi::monotonic_now_ns()))
    }
}

pub fn parse_raw_linux_event(
    raw: &ffi::RawLinuxInputEvent,
    device_id: u16,
    cpi: u16,
    now_ns: u64,
) -> Option<RelicRawInputEvent> {
    if raw.type_ != ffi::EV_REL && raw.type_ != ffi::EV_KEY {
        return None;
    }
    Some(RelicRawInputEvent {
        timestamp_ns: now_ns,
        ev_type: raw.type_,
        code: raw.code,
        value: raw.value,
        device_id,
        device_cpi: cpi,
        flags: 0,
    })
}

pub fn test_bit(bits: &[u8], bit: u16) -> bool {
    let idx = usize::from(bit) / 8;
    let shift = usize::from(bit) % 8;
    bits.get(idx).is_some_and(|&b| (b & (1u8 << shift)) != 0)
}

pub fn classify_capabilities(
    name: &str,
    ev_bits: &[u8],
    rel_bits: &[u8],
    key_bits: &[u8],
    prop_bits: &[u8],
) -> DeviceClass {
    if name.contains("RelicMousePro") {
        return DeviceClass::Ignored;
    }
    if test_bit(prop_bits, ffi::INPUT_PROP_DIRECT as u16) {
        return DeviceClass::Ignored;
    }
    let has_rel = test_bit(ev_bits, ffi::EV_REL)
        && test_bit(rel_bits, ffi::REL_X)
        && test_bit(rel_bits, ffi::REL_Y);
    let has_mouse_btn = test_bit(ev_bits, ffi::EV_KEY) && test_bit(key_bits, ffi::BTN_LEFT);
    let is_mouse = has_rel || has_mouse_btn;

    let is_keyboard = test_bit(ev_bits, ffi::EV_KEY)
        && test_bit(key_bits, ffi::KEY_A)
        && test_bit(key_bits, ffi::KEY_SPACE);

    match (is_mouse, is_keyboard) {
        (true, true) => DeviceClass::MouseAndKeyboard,
        (true, false) => DeviceClass::Mouse,
        (false, true) => DeviceClass::Keyboard,
        (false, false) => DeviceClass::Ignored,
    }
}

pub fn inspect_device(path: &Path) -> Option<DiscoveredDevice> {
    let file = OpenOptions::new().read(true).open(path).ok()?;
    let fd = file.as_raw_fd();

    let mut name_buf = [0u8; 128];
    let name_len = ffi::ioctl_read_buf(fd, ffi::eviocgname(name_buf.len()), &mut name_buf).unwrap_or(0);
    let nul_pos = name_buf[..name_len.min(name_buf.len())]
        .iter()
        .position(|&b| b == 0)
        .unwrap_or(name_len.min(name_buf.len()));
    let name = String::from_utf8_lossy(&name_buf[..nul_pos]).to_string();

    let mut ev_bits = [0u8; 4];
    let mut rel_bits = [0u8; 4];
    let mut key_bits = [0u8; 96];
    let mut prop_bits = [0u8; 4];

    let _ = ffi::ioctl_read_buf(fd, ffi::eviocgbit(0, ev_bits.len()), &mut ev_bits);
    let _ = ffi::ioctl_read_buf(fd, ffi::eviocgbit(ffi::EV_REL as u8, rel_bits.len()), &mut rel_bits);
    let _ = ffi::ioctl_read_buf(fd, ffi::eviocgbit(ffi::EV_KEY as u8, key_bits.len()), &mut key_bits);
    let _ = ffi::ioctl_read_buf(fd, ffi::eviocgprop(prop_bits.len()), &mut prop_bits);

    let class = classify_capabilities(&name, &ev_bits, &rel_bits, &key_bits, &prop_bits);
    if class == DeviceClass::Ignored {
        return None;
    }
    Some(DiscoveredDevice {
        path: path.to_path_buf(),
    })
}

pub fn discover_input_devices() -> Vec<DiscoveredDevice> {
    let mut paths = Vec::new();
    if let Ok(entries) = std::fs::read_dir("/dev/input") {
        for entry in entries.flatten() {
            let name = entry.file_name();
            if let Some(s) = name.to_str() {
                if s.starts_with("event") {
                    paths.push(entry.path());
                }
            }
        }
    }
    paths.sort();
    paths.iter().filter_map(|p| inspect_device(p)).collect()
}

pub struct HotplugWatcher {
    fd: RawFd,
}

impl HotplugWatcher {
    pub fn new() -> Result<Self, DaemonError> {
        let fd = ffi::init_inotify_dir("/dev/input")?;
        Ok(Self { fd })
    }

    pub fn raw_fd(&self) -> RawFd {
        self.fd
    }

    pub fn poll_changed(&self) -> bool {
        ffi::drain_inotify_events(self.fd)
    }
}

impl Drop for HotplugWatcher {
    fn drop(&mut self) {
        ffi::close_fd(self.fd);
    }
}
