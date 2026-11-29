use crate::error::DaemonError;
use crate::ffi;
use crate::protocol::{
    RelicTouchCommand, KEY_PASSTHROUGH, TOUCH_DOWN, TOUCH_MOVE, TOUCH_RELEASE_ALL,
    TOUCH_SYNC_BATCH, TOUCH_UP,
};
use std::fs::{File, OpenOptions};
use std::os::fd::AsRawFd;

pub struct MtProtocolBatcher {
    active_slots: [bool; 32],
    pending_events: [ffi::RawLinuxInputEvent; 64],
    pending_len: usize,
}

impl Default for MtProtocolBatcher {
    fn default() -> Self {
        Self::new()
    }
}

impl MtProtocolBatcher {
    pub fn new() -> Self {
        Self {
            active_slots: [false; 32],
            pending_events: [ffi::RawLinuxInputEvent::default(); 64],
            pending_len: 0,
        }
    }

    fn make_ev(type_: u16, code: u16, value: i32) -> ffi::RawLinuxInputEvent {
        ffi::RawLinuxInputEvent {
            tv_sec: 0,
            tv_usec: 0,
            type_,
            code,
            value,
        }
    }

    #[cfg(test)]
    pub fn active_slot_count(&self) -> usize {
        self.active_slots.iter().filter(|&&v| v).count()
    }

    #[cfg(test)]
    pub fn is_slot_active(&self, slot: usize) -> bool {
        self.active_slots.get(slot).copied().unwrap_or(false)
    }

    fn push_event<F>(&mut self, ev: ffi::RawLinuxInputEvent, sink: &mut F) -> Result<(), DaemonError>
    where
        F: FnMut(&[ffi::RawLinuxInputEvent]) -> Result<(), DaemonError>,
    {
        if self.pending_len >= self.pending_events.len() - 1 {
            self.flush(sink)?;
        }
        self.pending_events[self.pending_len] = ev;
        self.pending_len += 1;
        Ok(())
    }

    pub fn enqueue<F>(&mut self, cmd: &RelicTouchCommand, sink: &mut F) -> Result<(), DaemonError>
    where
        F: FnMut(&[ffi::RawLinuxInputEvent]) -> Result<(), DaemonError>,
    {
        let slot = usize::from(cmd.slot).min(31);
        match cmd.action {
            TOUCH_DOWN => {
                let had_any = self.active_slots.iter().any(|&v| v);
                self.active_slots[slot] = true;
                self.push_event(Self::make_ev(ffi::EV_ABS, ffi::ABS_MT_SLOT, slot as i32), sink)?;
                self.push_event(
                    Self::make_ev(ffi::EV_ABS, ffi::ABS_MT_TRACKING_ID, cmd.tracking_id),
                    sink,
                )?;
                self.push_event(Self::make_ev(ffi::EV_ABS, ffi::ABS_MT_POSITION_X, cmd.x_abs), sink)?;
                self.push_event(Self::make_ev(ffi::EV_ABS, ffi::ABS_MT_POSITION_Y, cmd.y_abs), sink)?;
                if !had_any {
                    self.push_event(Self::make_ev(ffi::EV_KEY, ffi::BTN_TOUCH, 1), sink)?;
                }
            }
            TOUCH_MOVE => {
                if !self.active_slots[slot] {
                    return Ok(());
                }
                self.push_event(Self::make_ev(ffi::EV_ABS, ffi::ABS_MT_SLOT, slot as i32), sink)?;
                self.push_event(Self::make_ev(ffi::EV_ABS, ffi::ABS_MT_POSITION_X, cmd.x_abs), sink)?;
                self.push_event(Self::make_ev(ffi::EV_ABS, ffi::ABS_MT_POSITION_Y, cmd.y_abs), sink)?;
            }
            TOUCH_UP => {
                if !self.active_slots[slot] {
                    return Ok(());
                }
                self.active_slots[slot] = false;
                self.push_event(Self::make_ev(ffi::EV_ABS, ffi::ABS_MT_SLOT, slot as i32), sink)?;
                self.push_event(Self::make_ev(ffi::EV_ABS, ffi::ABS_MT_TRACKING_ID, -1), sink)?;
                if !self.active_slots.iter().any(|&v| v) {
                    self.push_event(Self::make_ev(ffi::EV_KEY, ffi::BTN_TOUCH, 0), sink)?;
                }
            }
            TOUCH_SYNC_BATCH => {
                self.flush(sink)?;
            }
            TOUCH_RELEASE_ALL => {
                self.release_all(sink)?;
            }
            KEY_PASSTHROUGH => {
                self.push_event(Self::make_ev(ffi::EV_KEY, cmd.x_abs as u16, cmd.y_abs), sink)?;
            }
            _ => {}
        }
        Ok(())
    }

    pub fn flush<F>(&mut self, sink: &mut F) -> Result<(), DaemonError>
    where
        F: FnMut(&[ffi::RawLinuxInputEvent]) -> Result<(), DaemonError>,
    {
        if self.pending_len == 0 {
            return Ok(());
        }
        self.pending_events[self.pending_len] = Self::make_ev(ffi::EV_SYN, ffi::SYN_REPORT, 0);
        self.pending_len += 1;
        let res = sink(&self.pending_events[..self.pending_len]);
        self.pending_len = 0;
        res
    }

    pub fn release_all<F>(&mut self, sink: &mut F) -> Result<(), DaemonError>
    where
        F: FnMut(&[ffi::RawLinuxInputEvent]) -> Result<(), DaemonError>,
    {
        self.pending_len = 0;
        let snapshot = self.active_slots;
        self.active_slots = [false; 32];
        let mut any = false;
        for (slot, &was_active) in snapshot.iter().enumerate() {
            if was_active {
                any = true;
                self.push_event(Self::make_ev(ffi::EV_ABS, ffi::ABS_MT_SLOT, slot as i32), sink)?;
                self.push_event(Self::make_ev(ffi::EV_ABS, ffi::ABS_MT_TRACKING_ID, -1), sink)?;
            }
        }
        if any {
            self.push_event(Self::make_ev(ffi::EV_KEY, ffi::BTN_TOUCH, 0), sink)?;
            self.flush(sink)?;
        }
        Ok(())
    }
}

pub struct UinputTouchDevice {
    file: File,
    batcher: MtProtocolBatcher,
    created: bool,
}

impl UinputTouchDevice {
    pub fn create(width: i32, height: i32) -> Result<Self, DaemonError> {
        let file = OpenOptions::new().read(true).write(true).open("/dev/uinput")?;
        let fd = file.as_raw_fd();

        ffi::ioctl_int(fd, ffi::UI_SET_EVBIT, i32::from(ffi::EV_KEY))?;
        ffi::ioctl_int(fd, ffi::UI_SET_EVBIT, i32::from(ffi::EV_ABS))?;
        ffi::ioctl_int(fd, ffi::UI_SET_EVBIT, i32::from(ffi::EV_SYN))?;
        ffi::ioctl_int(fd, ffi::UI_SET_KEYBIT, i32::from(ffi::BTN_TOUCH))?;
        ffi::ioctl_int(fd, ffi::UI_SET_PROPBIT, ffi::INPUT_PROP_DIRECT)?;

        for code in [
            ffi::ABS_MT_SLOT,
            ffi::ABS_MT_TRACKING_ID,
            ffi::ABS_MT_POSITION_X,
            ffi::ABS_MT_POSITION_Y,
        ] {
            ffi::ioctl_int(fd, ffi::UI_SET_ABSBIT, i32::from(code))?;
        }

        let setup_abs = |code: u16, min: i32, max: i32| -> Result<(), DaemonError> {
            let abs = ffi::UinputAbsSetup {
                code,
                absinfo: ffi::InputAbsInfo {
                    value: 0,
                    minimum: min,
                    maximum: max,
                    fuzz: 0,
                    flat: 0,
                    resolution: 0,
                },
            };
            ffi::ioctl_ptr(fd, ffi::UI_ABS_SETUP, &abs)
        };

        setup_abs(ffi::ABS_MT_SLOT, 0, 31)?;
        setup_abs(ffi::ABS_MT_TRACKING_ID, 0, 65535)?;
        setup_abs(ffi::ABS_MT_POSITION_X, 0, width.max(320))?;
        setup_abs(ffi::ABS_MT_POSITION_Y, 0, height.max(240))?;

        let mut name = [0 as libc::c_char; 80];
        let label = b"RelicMousePro Virtual Touch\0";
        for (dst, &src) in name.iter_mut().zip(label.iter()) {
            *dst = src as libc::c_char;
        }
        let setup = ffi::UinputSetup {
            id: ffi::InputId {
                bustype: 0x06,
                vendor: 0x18D1,
                product: 0x524D,
                version: 1,
            },
            name,
            ff_effects_max: 0,
        };
        ffi::ioctl_ptr(fd, ffi::UI_DEV_SETUP, &setup)?;
        ffi::ioctl_noarg(fd, ffi::UI_DEV_CREATE)?;

        Ok(Self {
            file,
            batcher: MtProtocolBatcher::new(),
            created: true,
        })
    }

    pub fn enqueue_command(&mut self, cmd: &RelicTouchCommand) -> Result<(), DaemonError> {
        let fd = self.file.as_raw_fd();
        let mut sink = |events: &[ffi::RawLinuxInputEvent]| ffi::write_raw_input_events(fd, events);
        self.batcher.enqueue(cmd, &mut sink)
    }

    pub fn flush_syn_batch(&mut self) -> Result<(), DaemonError> {
        let fd = self.file.as_raw_fd();
        let mut sink = |events: &[ffi::RawLinuxInputEvent]| ffi::write_raw_input_events(fd, events);
        self.batcher.flush(&mut sink)
    }

    pub fn release_all(&mut self) -> Result<(), DaemonError> {
        let fd = self.file.as_raw_fd();
        let mut sink = |events: &[ffi::RawLinuxInputEvent]| ffi::write_raw_input_events(fd, events);
        self.batcher.release_all(&mut sink)
    }

    pub fn destroy(&mut self) {
        if self.created {
            let _ = self.release_all();
            let _ = ffi::ioctl_noarg(self.file.as_raw_fd(), ffi::UI_DEV_DESTROY);
            self.created = false;
        }
    }
}

impl Drop for UinputTouchDevice {
    fn drop(&mut self) {
        self.destroy();
    }
}
