use thiserror::Error;

#[derive(Debug, Error)]
pub enum DaemonError {
    #[error("io error: {0}")]
    Io(#[from] std::io::Error),
    #[error("protocol magic mismatch: 0x{0:08x}")]
    BadMagic(u32),
    #[error("unsupported protocol version: {0}")]
    VersionMismatch(u16),
    #[error("checksum mismatch: expected 0x{expected:08x}, actual 0x{actual:08x}")]
    BadChecksum { expected: u32, actual: u32 },
    #[error("invalid payload length: {0}")]
    InvalidLength(u32),
    #[error("ipc authentication token rejected")]
    AuthFailed,
    #[error("syscall failed in {op}: errno {errno}")]
    Syscall { op: &'static str, errno: i32 },
    #[error("shared memory layout error")]
    SharedMemoryLayout,
}
