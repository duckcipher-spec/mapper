use crate::error::DaemonError;
use std::ffi::CString;
use std::os::fd::RawFd;

pub const EVIOCGRAB: libc::c_ulong = 0x4004_4590;
pub const UI_SET_EVBIT: libc::c_ulong = 0x4004_5564;
pub const UI_SET_KEYBIT: libc::c_ulong = 0x4004_5565;
pub const UI_SET_ABSBIT: libc::c_ulong = 0x4004_5567;
pub const UI_SET_PROPBIT: libc::c_ulong = 0x4004_556E;
pub const UI_DEV_CREATE: libc::c_ulong = 0x5501;
pub const UI_DEV_DESTROY: libc::c_ulong = 0x5502;
pub const UI_DEV_SETUP: libc::c_ulong = 0x405C_5503;
pub const UI_ABS_SETUP: libc::c_ulong = 0x401C_5504;

pub const INPUT_PROP_DIRECT: libc::c_int = 0x01;
pub const EV_SYN: u16 = 0x00;
pub const EV_KEY: u16 = 0x01;
pub const EV_REL: u16 = 0x02;
pub const EV_ABS: u16 = 0x03;
pub const SYN_REPORT: u16 = 0x00;
pub const BTN_LEFT: u16 = 0x110;
pub const BTN_TOUCH: u16 = 0x14A;
pub const KEY_A: u16 = 30;
pub const KEY_SPACE: u16 = 57;
pub const REL_X: u16 = 0x00;
pub const REL_Y: u16 = 0x01;
pub const ABS_MT_SLOT: u16 = 0x2F;
pub const ABS_MT_POSITION_X: u16 = 0x35;
pub const ABS_MT_POSITION_Y: u16 = 0x36;
pub const ABS_MT_TRACKING_ID: u16 = 0x39;

const IOC_READ: libc::c_ulong = 2;
const IOC_NRSHIFT: u32 = 0;
const IOC_TYPESHIFT: u32 = 8;
const IOC_SIZESHIFT: u32 = 16;
const IOC_DIRSHIFT: u32 = 30;

const fn ioc_read(ty: u8, nr: u8, size: usize) -> libc::c_ulong {
    (IOC_READ << IOC_DIRSHIFT)
        | ((size as libc::c_ulong) << IOC_SIZESHIFT)
        | ((ty as libc::c_ulong) << IOC_TYPESHIFT)
        | ((nr as libc::c_ulong) << IOC_NRSHIFT)
}

pub const fn eviocgbit(ev_type: u8, len: usize) -> libc::c_ulong {
    ioc_read(b'E', 0x20 + ev_type, len)
}

pub const fn eviocgname(len: usize) -> libc::c_ulong {
    ioc_read(b'E', 0x06, len)
}

pub const fn eviocgprop(len: usize) -> libc::c_ulong {
    ioc_read(b'E', 0x09, len)
}

#[repr(C)]
#[derive(Clone, Copy)]
pub struct InputId {
    pub bustype: u16,
    pub vendor: u16,
    pub product: u16,
    pub version: u16,
}

#[repr(C)]
#[derive(Clone, Copy)]
pub struct UinputSetup {
    pub id: InputId,
    pub name: [libc::c_char; 80],
    pub ff_effects_max: u32,
}

#[repr(C)]
#[derive(Clone, Copy)]
pub struct InputAbsInfo {
    pub value: i32,
    pub minimum: i32,
    pub maximum: i32,
    pub fuzz: i32,
    pub flat: i32,
    pub resolution: i32,
}

#[repr(C)]
#[derive(Clone, Copy)]
pub struct UinputAbsSetup {
    pub code: u16,
    pub absinfo: InputAbsInfo,
}

#[repr(C)]
#[derive(Clone, Copy, Default)]
pub struct RawLinuxInputEvent {
    pub tv_sec: libc::time_t,
    pub tv_usec: libc::suseconds_t,
    pub type_: u16,
    pub code: u16,
    pub value: i32,
}

fn last_errno() -> i32 {
    std::io::Error::last_os_error().raw_os_error().unwrap_or(-1)
}

pub fn ioctl_int(fd: RawFd, request: libc::c_ulong, arg: libc::c_int) -> Result<(), DaemonError> {
    let rc = unsafe { libc::ioctl(fd, request as _, arg) };
    if rc < 0 {
        return Err(DaemonError::Syscall {
            op: "ioctl_int",
            errno: last_errno(),
        });
    }
    Ok(())
}

pub fn ioctl_noarg(fd: RawFd, request: libc::c_ulong) -> Result<(), DaemonError> {
    let rc = unsafe { libc::ioctl(fd, request as _) };
    if rc < 0 {
        return Err(DaemonError::Syscall {
            op: "ioctl_noarg",
            errno: last_errno(),
        });
    }
    Ok(())
}

pub fn ioctl_ptr<T>(fd: RawFd, request: libc::c_ulong, data: &T) -> Result<(), DaemonError> {
    let rc = unsafe { libc::ioctl(fd, request as _, data as *const T) };
    if rc < 0 {
        return Err(DaemonError::Syscall {
            op: "ioctl_ptr",
            errno: last_errno(),
        });
    }
    Ok(())
}

pub fn ioctl_read_buf(
    fd: RawFd,
    request: libc::c_ulong,
    buf: &mut [u8],
) -> Result<usize, DaemonError> {
    let rc = unsafe { libc::ioctl(fd, request as _, buf.as_mut_ptr()) };
    if rc < 0 {
        return Err(DaemonError::Syscall {
            op: "ioctl_read_buf",
            errno: last_errno(),
        });
    }
    Ok(rc as usize)
}

pub fn set_nonblocking(fd: RawFd) -> Result<(), DaemonError> {
    let flags = unsafe { libc::fcntl(fd, libc::F_GETFL) };
    if flags < 0 {
        return Err(DaemonError::Syscall {
            op: "fcntl_getfl",
            errno: last_errno(),
        });
    }
    let rc = unsafe { libc::fcntl(fd, libc::F_SETFL, flags | libc::O_NONBLOCK) };
    if rc < 0 {
        return Err(DaemonError::Syscall {
            op: "fcntl_setfl",
            errno: last_errno(),
        });
    }
    Ok(())
}

pub fn read_raw_input_event(fd: RawFd) -> Result<Option<RawLinuxInputEvent>, DaemonError> {
    let mut raw = RawLinuxInputEvent::default();
    let expected = std::mem::size_of::<RawLinuxInputEvent>();
    let n = unsafe { libc::read(fd, &mut raw as *mut RawLinuxInputEvent as *mut libc::c_void, expected) };
    if n < 0 {
        let err = last_errno();
        if err == libc::EAGAIN || err == libc::EWOULDBLOCK || err == libc::EINTR {
            return Ok(None);
        }
        return Err(DaemonError::Syscall {
            op: "read_evdev",
            errno: err,
        });
    }
    if (n as usize) < expected {
        return Ok(None);
    }
    Ok(Some(raw))
}

pub fn write_raw_input_events(fd: RawFd, events: &[RawLinuxInputEvent]) -> Result<(), DaemonError> {
    if events.is_empty() {
        return Ok(());
    }
    let total = std::mem::size_of_val(events);
    let written = unsafe {
        libc::write(fd, events.as_ptr() as *const libc::c_void, total)
    };
    if written < 0 || (written as usize) != total {
        return Err(DaemonError::Syscall {
            op: "write_uinput",
            errno: last_errno(),
        });
    }
    Ok(())
}

pub fn init_inotify_dir(path: &str) -> Result<RawFd, DaemonError> {
    let fd = unsafe { libc::inotify_init1(libc::IN_NONBLOCK | libc::IN_CLOEXEC) };
    if fd < 0 {
        return Err(DaemonError::Syscall {
            op: "inotify_init1",
            errno: last_errno(),
        });
    }
    let cpath = CString::new(path).map_err(|_| DaemonError::SharedMemoryLayout)?;
    let wd = unsafe {
        libc::inotify_add_watch(fd, cpath.as_ptr(), libc::IN_CREATE | libc::IN_DELETE)
    };
    if wd < 0 {
        let err = last_errno();
        unsafe {
            libc::close(fd);
        }
        return Err(DaemonError::Syscall {
            op: "inotify_add_watch",
            errno: err,
        });
    }
    Ok(fd)
}

pub fn drain_inotify_events(fd: RawFd) -> bool {
    let mut buf = [0u8; 512];
    let mut saw_any = false;
    loop {
        let n = unsafe { libc::read(fd, buf.as_mut_ptr() as *mut libc::c_void, buf.len()) };
        if n > 0 {
            saw_any = true;
        } else {
            break;
        }
    }
    saw_any
}

pub fn poll_readable(fds: &[RawFd], timeout_ms: i32) -> Result<bool, DaemonError> {
    if fds.is_empty() {
        return Ok(false);
    }
    let mut pfds = [libc::pollfd {
        fd: -1,
        events: 0,
        revents: 0,
    }; 32];
    let count = fds.len().min(pfds.len());
    for (pfd, &fd) in pfds.iter_mut().zip(fds.iter()).take(count) {
        pfd.fd = fd;
        pfd.events = libc::POLLIN;
    }
    let rc = unsafe { libc::poll(pfds.as_mut_ptr(), count as libc::nfds_t, timeout_ms) };
    if rc < 0 {
        let err = last_errno();
        if err == libc::EINTR {
            return Ok(false);
        }
        return Err(DaemonError::Syscall {
            op: "poll",
            errno: err,
        });
    }
    Ok(rc > 0)
}

pub fn close_fd(fd: RawFd) {
    if fd >= 0 {
        unsafe {
            libc::close(fd);
        }
    }
}

pub fn create_memfd(name: &str, size: usize) -> Result<RawFd, DaemonError> {
    let cname = CString::new(name).map_err(|_| DaemonError::SharedMemoryLayout)?;
    let fd = unsafe { libc::syscall(libc::SYS_memfd_create, cname.as_ptr(), 0u32) } as RawFd;
    if fd < 0 {
        return Err(DaemonError::Syscall {
            op: "memfd_create",
            errno: last_errno(),
        });
    }
    let trunc = unsafe { libc::ftruncate(fd, size as libc::off_t) };
    if trunc < 0 {
        let err = last_errno();
        unsafe {
            libc::close(fd);
        }
        return Err(DaemonError::Syscall {
            op: "ftruncate",
            errno: err,
        });
    }
    Ok(fd)
}

pub fn mmap_rw(fd: RawFd, size: usize) -> Result<*mut u8, DaemonError> {
    let ptr = unsafe {
        libc::mmap(
            std::ptr::null_mut(),
            size,
            libc::PROT_READ | libc::PROT_WRITE,
            libc::MAP_SHARED,
            fd,
            0,
        )
    };
    if ptr == libc::MAP_FAILED {
        return Err(DaemonError::Syscall {
            op: "mmap",
            errno: last_errno(),
        });
    }
    Ok(ptr as *mut u8)
}

pub fn munmap_rw(ptr: *mut u8, size: usize) {
    if !ptr.is_null() {
        unsafe {
            libc::munmap(ptr as *mut libc::c_void, size);
        }
    }
}

pub fn send_fds_over_unix(sock_fd: RawFd, payload: &[u8], fds: &[RawFd]) -> Result<(), DaemonError> {
    let mut iov = libc::iovec {
        iov_base: payload.as_ptr() as *mut libc::c_void,
        iov_len: payload.len(),
    };
    let fd_bytes = std::mem::size_of_val(fds);
    let cmsg_space = unsafe { libc::CMSG_SPACE(fd_bytes as u32) as usize };
    let mut cmsg_buf = vec![0u8; cmsg_space];

    let mut msg: libc::msghdr = unsafe { std::mem::zeroed() };
    msg.msg_iov = &mut iov;
    msg.msg_iovlen = 1;
    msg.msg_control = cmsg_buf.as_mut_ptr() as *mut libc::c_void;
    msg.msg_controllen = cmsg_space as _;

    unsafe {
        let cmsg = libc::CMSG_FIRSTHDR(&msg);
        if cmsg.is_null() {
            return Err(DaemonError::SharedMemoryLayout);
        }
        (*cmsg).cmsg_level = libc::SOL_SOCKET;
        (*cmsg).cmsg_type = libc::SCM_RIGHTS;
        (*cmsg).cmsg_len = libc::CMSG_LEN(fd_bytes as u32) as _;
        std::ptr::copy_nonoverlapping(fds.as_ptr() as *const u8, libc::CMSG_DATA(cmsg), fd_bytes);
    }

    let sent = unsafe { libc::sendmsg(sock_fd, &msg, 0) };
    if sent < 0 {
        return Err(DaemonError::Syscall {
            op: "sendmsg",
            errno: last_errno(),
        });
    }
    Ok(())
}

pub fn boost_realtime_priority() {
    let param = libc::sched_param { sched_priority: 50 };
    let rc = unsafe { libc::sched_setscheduler(0, libc::SCHED_FIFO, &param) };
    if rc != 0 {
        unsafe {
            libc::setpriority(libc::PRIO_PROCESS, 0, -19);
        }
    }
}

pub fn monotonic_now_ns() -> u64 {
    let mut ts = libc::timespec {
        tv_sec: 0,
        tv_nsec: 0,
    };
    unsafe {
        libc::clock_gettime(libc::CLOCK_MONOTONIC, &mut ts);
    }
    (ts.tv_sec as u64)
        .saturating_mul(1_000_000_000)
        .saturating_add(ts.tv_nsec as u64)
}

pub fn tune_oom_score_adj() {
    let _ = std::fs::write("/proc/self/oom_score_adj", b"-500");
}
