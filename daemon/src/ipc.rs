use crate::error::DaemonError;
use crate::ffi;
use crate::protocol::{
    crc32_compute, RelicControlHeader, RelicTelemetryPayload, MSG_ATTACH_MEMFD, MSG_TELEMETRY,
    RELIC_PROTO_MAGIC, RELIC_PROTO_VERSION,
};
use std::io::{Read, Write};
use std::os::fd::{AsRawFd, RawFd};
use std::os::unix::net::UnixStream;

pub fn send_control(
    stream: &mut UnixStream,
    msg_type: u16,
    payload: &[u8],
) -> Result<(), DaemonError> {
    let header = RelicControlHeader {
        magic: RELIC_PROTO_MAGIC,
        version: RELIC_PROTO_VERSION,
        msg_type,
        payload_len: payload.len() as u32,
        crc32: crc32_compute(payload),
    };
    stream.write_all(&header.encode())?;
    if !payload.is_empty() {
        stream.write_all(payload)?;
    }
    Ok(())
}

pub fn read_control(
    stream: &mut UnixStream,
    payload_buf: &mut [u8],
) -> Result<(RelicControlHeader, usize), DaemonError> {
    let mut hdr_bytes = [0u8; RelicControlHeader::SIZE];
    stream.read_exact(&mut hdr_bytes)?;
    let header = RelicControlHeader::decode(&hdr_bytes)?;
    let len = header.payload_len as usize;
    if len > payload_buf.len() {
        return Err(DaemonError::InvalidLength(header.payload_len));
    }
    if len > 0 {
        stream.read_exact(&mut payload_buf[..len])?;
    }
    header.verify_payload(&payload_buf[..len])?;
    Ok((header, len))
}

pub fn send_memfd_attachment(
    stream: &UnixStream,
    inbound_fd: RawFd,
    outbound_fd: RawFd,
) -> Result<(), DaemonError> {
    let attach_hdr = RelicControlHeader {
        magic: RELIC_PROTO_MAGIC,
        version: RELIC_PROTO_VERSION,
        msg_type: MSG_ATTACH_MEMFD,
        payload_len: 0,
        crc32: crc32_compute(&[]),
    };
    ffi::send_fds_over_unix(stream.as_raw_fd(), &attach_hdr.encode(), &[inbound_fd, outbound_fd])
}

pub fn send_telemetry(
    stream: &mut UnixStream,
    telemetry: &RelicTelemetryPayload,
) -> Result<(), DaemonError> {
    let payload = telemetry.encode();
    send_control(stream, MSG_TELEMETRY, &payload)
}

pub fn verify_auth_token(expected_token: u32, provided_token: u32) -> Result<(), DaemonError> {
    if expected_token != 0 && expected_token != provided_token {
        return Err(DaemonError::AuthFailed);
    }
    Ok(())
}
