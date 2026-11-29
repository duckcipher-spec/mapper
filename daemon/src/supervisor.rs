use crate::display::DisplayController;
use crate::error::DaemonError;
use crate::evdev::HotplugWatcher;
use crate::ffi;
use crate::grab::GrabController;
use crate::ipc;
use crate::protocol::{
    RelicDisplayApplyPayload, RelicHandshakePayload, RelicModePayload, RelicRawInputEvent,
    RelicTelemetryPayload, RelicTestInjectPayload, RelicTouchCommand, MODE_FLAG_GRAB_DISABLE,
    MODE_FLAG_GRAB_ENABLE, MSG_CONFIG_UPDATE, MSG_DISPLAY_APPLY, MSG_DISPLAY_CONFIRM,
    MSG_DISPLAY_RESTORE, MSG_DISPLAY_STATUS, MSG_ERROR, MSG_HANDSHAKE_ACK, MSG_HANDSHAKE_REQ,
    MSG_HEARTBEAT, MSG_SET_MODE, MSG_STOP_DAEMON, MSG_TEST_INJECT, RELIC_PROTO_VERSION,
};
use crate::shm::SharedSpscRing;
use crate::uinput::UinputTouchDevice;
use crate::watchdog::SafetyWatchdog;
use crate::writer::WriterThread;
use std::os::fd::RawFd;
use std::os::unix::net::{UnixListener, UnixStream};
use std::sync::atomic::{AtomicBool, AtomicU32, Ordering};
use std::sync::{Arc, Mutex};
use std::thread::{self, JoinHandle};
use std::time::{Duration, Instant};

fn spawn_evdev_reader(
    grab_ctrl: Arc<Mutex<GrabController>>,
    inbound_ring: Arc<SharedSpscRing<RelicRawInputEvent>>,
    session_active: Arc<AtomicBool>,
    events_per_sec: Arc<AtomicU32>,
) -> JoinHandle<()> {
    thread::spawn(move || {
        let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(move || {
            let hotplug = HotplugWatcher::new().ok();
            let mut fds: Vec<RawFd> = Vec::with_capacity(32);
            let mut window_start = Instant::now();
            let mut window_events: u32 = 0;

            while session_active.load(Ordering::Acquire) {
                fds.clear();
                if let Some(ref hp) = hotplug {
                    fds.push(hp.raw_fd());
                }
                if let Ok(ctrl) = grab_ctrl.lock() {
                    let mut dev_fds = Vec::new();
                    ctrl.collect_fds(&mut dev_fds);
                    fds.extend_from_slice(&dev_fds);
                }
                if fds.is_empty() {
                    thread::sleep(Duration::from_millis(50));
                    continue;
                }
                let ready = ffi::poll_readable(&fds, 40).unwrap_or(false);
                if ready {
                    let mut need_rescan = false;
                    if let Some(ref hp) = hotplug {
                        if hp.poll_changed() {
                            need_rescan = true;
                        }
                    }
                    if let Ok(mut ctrl) = grab_ctrl.lock() {
                        if need_rescan {
                            thread::sleep(Duration::from_millis(150));
                            ctrl.rescan_and_grab(true);
                        } else {
                            for entry in ctrl.entries() {
                                loop {
                                    match entry.device.read_next_event() {
                                        Ok(Some(ev)) => {
                                            if inbound_ring.try_push(ev) {
                                                window_events = window_events.saturating_add(1);
                                            }
                                        }
                                        Ok(None) => break,
                                        Err(_) => {
                                            need_rescan = true;
                                            break;
                                        }
                                    }
                                }
                            }
                            if need_rescan {
                                ctrl.rescan_and_grab(true);
                            }
                        }
                    }
                }
                if window_start.elapsed() >= Duration::from_secs(1) {
                    events_per_sec.store(window_events, Ordering::Release);
                    window_events = 0;
                    window_start = Instant::now();
                }
            }
        }));
    })
}

fn recreate_uinput_device(
    uinput_dev: &Arc<Mutex<Option<UinputTouchDevice>>>,
    width: i32,
    height: i32,
) {
    if let Ok(mut guard) = uinput_dev.lock() {
        if let Some(mut old) = guard.take() {
            old.destroy();
        }
        if let Ok(fresh) = UinputTouchDevice::create(width.max(320), height.max(240)) {
            *guard = Some(fresh);
        }
    }
}

fn spawn_display_revert_monitor(
    display_ctrl: Arc<DisplayController>,
    uinput_dev: Arc<Mutex<Option<UinputTouchDevice>>>,
    session_active: Arc<AtomicBool>,
) -> JoinHandle<()> {
    thread::spawn(move || {
        let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(move || {
            while session_active.load(Ordering::Acquire) {
                if let Some((w, h)) = display_ctrl.poll_revert_if_expired() {
                    recreate_uinput_device(&uinput_dev, w, h);
                }
                thread::sleep(Duration::from_millis(250));
            }
        }));
    })
}

fn handle_client(
    mut stream: UnixStream,
    expected_token: u32,
    shutdown: Arc<AtomicBool>,
    display_ctrl: Arc<DisplayController>,
) -> Result<(), DaemonError> {
    stream.set_read_timeout(Some(Duration::from_millis(500)))?;
    let inbound_ring = Arc::new(SharedSpscRing::<RelicRawInputEvent>::create("relic_in")?);
    let outbound_ring = Arc::new(SharedSpscRing::<RelicTouchCommand>::create("relic_out")?);
    let grab_ctrl = Arc::new(Mutex::new(GrabController::new()));
    let uinput_dev: Arc<Mutex<Option<UinputTouchDevice>>> = Arc::new(Mutex::new(None));
    let session_active = Arc::new(AtomicBool::new(true));
    let events_per_sec = Arc::new(AtomicU32::new(0));
    let ring_latency_us = Arc::new(AtomicU32::new(0));

    let watchdog = SafetyWatchdog::new();
    let wd_grab = Arc::clone(&grab_ctrl);
    let wd_uinput = Arc::clone(&uinput_dev);
    let wd_active = Arc::clone(&session_active);
    let wd_display = Arc::clone(&display_ctrl);
    let wd_handle = watchdog.spawn(move || {
        wd_active.store(false, Ordering::Release);
        let _ = wd_display.restore_if_pending_confirm();
        if let Ok(mut ctrl) = wd_grab.lock() {
            ctrl.ungrab_all();
        }
        if let Ok(mut dev) = wd_uinput.lock() {
            if let Some(mut d) = dev.take() {
                d.destroy();
            }
        }
    });

    let revert_handle = spawn_display_revert_monitor(
        Arc::clone(&display_ctrl),
        Arc::clone(&uinput_dev),
        Arc::clone(&session_active),
    );

    let mut payload_buf = [0u8; 4096];
    let mut writer_thread: Option<WriterThread> = None;
    let mut reader_handle: Option<JoinHandle<()>> = None;
    let mut authenticated = false;

    while !shutdown.load(Ordering::Acquire)
        && session_active.load(Ordering::Acquire)
        && watchdog.state() != crate::watchdog::WatchdogState::Triggered
    {
        match ipc::read_control(&mut stream, &mut payload_buf) {
            Ok((hdr, len)) => match hdr.msg_type {
                MSG_HANDSHAKE_REQ => {
                    let hs = match RelicHandshakePayload::decode(&payload_buf[..len]) {
                        Ok(v) => v,
                        Err(err) => {
                            let _ = ipc::send_control(&mut stream, MSG_ERROR, err.to_string().as_bytes());
                            break;
                        }
                    };
                    if let Err(err) = ipc::verify_auth_token(expected_token, hs.auth_token) {
                        let _ = ipc::send_control(&mut stream, MSG_ERROR, err.to_string().as_bytes());
                        break;
                    }
                    authenticated = true;
                    let w = i32::from(hs.screen_width).max(320);
                    let h = i32::from(hs.screen_height).max(240);
                    if let Ok(dev) = UinputTouchDevice::create(w, h) {
                        if let Ok(mut slot) = uinput_dev.lock() {
                            *slot = Some(dev);
                        }
                    }
                    if let Ok(mut ctrl) = grab_ctrl.lock() {
                        ctrl.rescan_and_grab(true);
                    }
                    watchdog.arm();
                    ipc::send_control(&mut stream, MSG_HANDSHAKE_ACK, &RELIC_PROTO_VERSION.to_le_bytes())?;
                    let _ = ipc::send_memfd_attachment(
                        &stream,
                        inbound_ring.raw_fd(),
                        outbound_ring.raw_fd(),
                    );

                    if writer_thread.is_none() {
                        writer_thread = Some(WriterThread::spawn(
                            Arc::clone(&outbound_ring),
                            Arc::clone(&uinput_dev),
                            Arc::clone(&session_active),
                            Arc::clone(&ring_latency_us),
                        ));
                    }
                    if reader_handle.is_none() {
                        reader_handle = Some(spawn_evdev_reader(
                            Arc::clone(&grab_ctrl),
                            Arc::clone(&inbound_ring),
                            Arc::clone(&session_active),
                            Arc::clone(&events_per_sec),
                        ));
                    }
                }
                MSG_HEARTBEAT if authenticated => {
                    watchdog.pulse();
                    let (detected, grabbed, grab_on) = grab_ctrl
                        .lock()
                        .map(|c| (c.detected_devices(), c.grabbed_devices(), c.is_grab_active()))
                        .unwrap_or((0, 0, false));
                    let tel = RelicTelemetryPayload {
                        input_latency_us: u64::from(ring_latency_us.load(Ordering::Acquire)),
                        frame_time_us: 0,
                        events_per_sec: events_per_sec.load(Ordering::Acquire),
                        ring_latency_us: ring_latency_us.load(Ordering::Acquire),
                        detected_devices: detected,
                        grabbed_devices: grabbed,
                        grab_active: if grab_on { 1 } else { 0 },
                        reserved: [0; 3],
                    };
                    let _ = ipc::send_telemetry(&mut stream, &tel);
                }
                MSG_SET_MODE if authenticated => {
                    watchdog.pulse();
                    if len >= 8 {
                        let mode_payload = RelicModePayload {
                            mode: u32::from_le_bytes([
                                payload_buf[0],
                                payload_buf[1],
                                payload_buf[2],
                                payload_buf[3],
                            ]),
                            flags: u32::from_le_bytes([
                                payload_buf[4],
                                payload_buf[5],
                                payload_buf[6],
                                payload_buf[7],
                            ]),
                        };
                        let _ = mode_payload.mode;
                        if (mode_payload.flags & MODE_FLAG_GRAB_ENABLE) != 0 {
                            if let Ok(mut ctrl) = grab_ctrl.lock() {
                                ctrl.rescan_and_grab(true);
                            }
                        } else if (mode_payload.flags & MODE_FLAG_GRAB_DISABLE) != 0 {
                            if let Ok(mut ctrl) = grab_ctrl.lock() {
                                ctrl.ungrab_all();
                            }
                            if let Ok(mut dev) = uinput_dev.lock() {
                                if let Some(ref mut d) = *dev {
                                    let _ = d.release_all();
                                }
                            }
                        }
                    }
                }
                MSG_CONFIG_UPDATE if authenticated => {
                    watchdog.pulse();
                }
                MSG_TEST_INJECT if authenticated => {
                    watchdog.pulse();
                    if let Ok(req) = RelicTestInjectPayload::decode(&payload_buf[..len]) {
                        let ok = WriterThread::inject_test_tap(&outbound_ring, req.x_abs, req.y_abs);
                        let code: [u8; 1] = [if ok { 1 } else { 0 }];
                        let _ = ipc::send_control(&mut stream, MSG_TEST_INJECT, &code);
                    }
                }
                MSG_DISPLAY_APPLY if authenticated => {
                    watchdog.pulse();
                    if let Ok(req) = RelicDisplayApplyPayload::decode(&payload_buf[..len]) {
                        let (status, new_dims) = display_ctrl.apply_override(req);
                        if let Some((w, h)) = new_dims {
                            recreate_uinput_device(&uinput_dev, w, h);
                        }
                        let encoded = status.encode();
                        let _ = ipc::send_control(&mut stream, MSG_DISPLAY_STATUS, &encoded);
                    }
                }
                MSG_DISPLAY_CONFIRM if authenticated => {
                    watchdog.pulse();
                    let status = display_ctrl.confirm_override();
                    let encoded = status.encode();
                    let _ = ipc::send_control(&mut stream, MSG_DISPLAY_STATUS, &encoded);
                }
                MSG_DISPLAY_RESTORE if authenticated => {
                    watchdog.pulse();
                    let (status, phys_dims) = display_ctrl.restore_original();
                    if let Some((w, h)) = phys_dims {
                        recreate_uinput_device(&uinput_dev, w, h);
                    }
                    let encoded = status.encode();
                    let _ = ipc::send_control(&mut stream, MSG_DISPLAY_STATUS, &encoded);
                }
                MSG_DISPLAY_STATUS if authenticated => {
                    watchdog.pulse();
                    let status = display_ctrl.query_status();
                    let encoded = status.encode();
                    let _ = ipc::send_control(&mut stream, MSG_DISPLAY_STATUS, &encoded);
                }
                MSG_STOP_DAEMON => {
                    let _ = display_ctrl.restore_if_pending_confirm();
                    shutdown.store(true, Ordering::Release);
                    break;
                }
                _ => {}
            },
            Err(DaemonError::Io(ref e))
                if e.kind() == std::io::ErrorKind::WouldBlock
                    || e.kind() == std::io::ErrorKind::TimedOut =>
            {
                continue;
            }
            Err(_) => break,
        }
    }

    session_active.store(false, Ordering::Release);
    let _ = display_ctrl.restore_if_pending_confirm();
    watchdog.disarm();
    watchdog.stop();
    let _ = wd_handle.join();
    let _ = revert_handle.join();
    if let Some(r) = reader_handle {
        let _ = r.join();
    }
    if let Some(w) = writer_thread {
        w.join();
    }
    if let Ok(mut ctrl) = grab_ctrl.lock() {
        ctrl.ungrab_all();
    }
    if let Ok(mut dev) = uinput_dev.lock() {
        if let Some(mut d) = dev.take() {
            d.destroy();
        }
    }
    Ok(())
}

pub fn run_daemon(socket_path: &str, expected_token: u32) -> Result<(), DaemonError> {
    ffi::tune_oom_score_adj();
    let display_ctrl = Arc::new(DisplayController::new_system());
    let _ = display_ctrl.recover_dirty_on_startup();
    let _ = std::fs::remove_file(socket_path);
    let listener = UnixListener::bind(socket_path)?;
    let shutdown = Arc::new(AtomicBool::new(false));
    for incoming in listener.incoming() {
        if shutdown.load(Ordering::Acquire) {
            break;
        }
        if let Ok(stream) = incoming {
            let flag = Arc::clone(&shutdown);
            let disp = Arc::clone(&display_ctrl);
            let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(move || {
                let _ = handle_client(stream, expected_token, flag, disp);
            }));
        }
    }
    let _ = display_ctrl.restore_if_pending_confirm();
    let _ = std::fs::remove_file(socket_path);
    Ok(())
}
