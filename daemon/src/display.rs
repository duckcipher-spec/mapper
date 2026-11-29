use crate::error::DaemonError;
use crate::protocol::{RelicDisplayApplyPayload, RelicDisplayStatusPayload};
use std::fs;
use std::path::{Path, PathBuf};
use std::process::Command;
use std::sync::Mutex;
use std::time::{Duration, Instant};

pub const DEFAULT_BACKUP_PATH: &str = "/data/local/tmp/relic_display_backup.json";

pub const STATUS_OK: u8 = 0;
pub const STATUS_REVERTED_TIMEOUT: u8 = 1;
pub const STATUS_VALIDATION_REJECTED: u8 = 2;
pub const STATUS_EXEC_FAILED: u8 = 3;

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct WmSizeReport {
    pub physical_width: u32,
    pub physical_height: u32,
    pub override_width: Option<u32>,
    pub override_height: Option<u32>,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct WmDensityReport {
    pub physical_density: u32,
    pub override_density: Option<u32>,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct DisplayBackupRecord {
    pub dirty: bool,
    pub phys_width: u32,
    pub phys_height: u32,
    pub phys_density: u32,
    pub active_width: u32,
    pub active_height: u32,
    pub active_density: u32,
}

pub trait WmExecutor: Send + Sync {
    fn run_wm(&self, args: &[&str]) -> Result<String, DaemonError>;
}

pub struct SystemWmExecutor;

impl WmExecutor for SystemWmExecutor {
    fn run_wm(&self, args: &[&str]) -> Result<String, DaemonError> {
        let primary = Path::new("/system/bin/wm");
        let bin = if primary.exists() {
            "/system/bin/wm"
        } else {
            "wm"
        };
        let output = Command::new(bin).args(args).output()?;
        if !output.status.success() {
            return Err(DaemonError::Syscall {
                op: "wm_exec",
                errno: output.status.code().unwrap_or(1),
            });
        }
        Ok(String::from_utf8_lossy(&output.stdout).into_owned())
    }
}

fn parse_dimensions_token(token: &str) -> Option<(u32, u32)> {
    let cleaned = token
        .trim()
        .trim_matches(|c: char| !c.is_ascii_digit() && c != 'x' && c != 'X');
    let mut parts = cleaned.split(['x', 'X']);
    let w = parts.next()?.trim().parse::<u32>().ok()?;
    let h = parts.next()?.trim().parse::<u32>().ok()?;
    if w >= 160 && h >= 160 {
        Some((w, h))
    } else {
        None
    }
}

fn parse_first_u32(text: &str) -> Option<u32> {
    for tok in text.split_whitespace() {
        let digits: String = tok.chars().take_while(|c| c.is_ascii_digit()).collect();
        if let Ok(v) = digits.parse::<u32>() {
            if v > 0 {
                return Some(v);
            }
        }
    }
    None
}

pub fn parse_wm_size(output: &str) -> WmSizeReport {
    let mut report = WmSizeReport::default();
    for line in output.lines() {
        let trimmed = line.trim();
        let lower = trimmed.to_ascii_lowercase();
        if let Some(idx) = trimmed.find(':') {
            let value_part = &trimmed[idx + 1..];
            let dims = value_part
                .split_whitespace()
                .find_map(parse_dimensions_token);
            if let Some((w, h)) = dims {
                if lower.starts_with("physical") && report.physical_width == 0 {
                    report.physical_width = w;
                    report.physical_height = h;
                } else if lower.starts_with("override") {
                    report.override_width = Some(w);
                    report.override_height = Some(h);
                }
            }
        }
    }
    report
}

pub fn parse_wm_density(output: &str) -> WmDensityReport {
    let mut report = WmDensityReport::default();
    for line in output.lines() {
        let trimmed = line.trim();
        let lower = trimmed.to_ascii_lowercase();
        if let Some(idx) = trimmed.find(':') {
            let value_part = &trimmed[idx + 1..];
            if let Some(dpi) = parse_first_u32(value_part) {
                if lower.starts_with("physical") && report.physical_density == 0 {
                    report.physical_density = dpi;
                } else if lower.starts_with("override") {
                    report.override_density = Some(dpi);
                }
            }
        }
    }
    report
}

pub fn compute_smallest_width_dp(width: u32, height: u32, density: u32) -> f64 {
    if density == 0 {
        return 0.0;
    }
    let short_side = f64::from(width.min(height));
    short_side * 160.0 / f64::from(density)
}

pub fn validate_display_override(
    phys_w: u32,
    phys_h: u32,
    phys_dpi: u32,
    req_w: u32,
    req_h: u32,
    req_dpi: u32,
) -> Result<(u32, u32, u32), &'static str> {
    if phys_w < 320 || phys_h < 320 || phys_dpi < 120 {
        return Err("invalid_physical_metrics");
    }
    let eff_w = if req_w == 0 && req_h == 0 {
        phys_w
    } else {
        if req_w < 320 || req_h < 320 {
            return Err("dimension_too_small");
        }
        let max_dim = phys_w.max(phys_h).saturating_mul(2);
        if req_w > max_dim || req_h > max_dim {
            return Err("dimension_too_large");
        }
        let phys_long = f64::from(phys_w.max(phys_h));
        let phys_short = f64::from(phys_w.min(phys_h));
        let req_long = f64::from(req_w.max(req_h));
        let req_short = f64::from(req_w.min(req_h));
        let phys_ratio = phys_long / phys_short;
        let req_ratio = req_long / req_short;
        let drift = (req_ratio - phys_ratio).abs() / phys_ratio;
        if drift > 0.15 {
            return Err("aspect_ratio_drift");
        }
        req_w
    };
    let eff_h = if req_w == 0 && req_h == 0 {
        phys_h
    } else {
        req_h
    };
    let eff_dpi = if req_dpi == 0 {
        phys_dpi
    } else {
        if !(120..=800).contains(&req_dpi) {
            return Err("density_out_of_range");
        }
        req_dpi
    };
    let sw_dp = compute_smallest_width_dp(eff_w, eff_h, eff_dpi);
    if sw_dp < 320.0 {
        return Err("smallest_width_below_320dp");
    }
    Ok((eff_w, eff_h, eff_dpi))
}

impl DisplayBackupRecord {
    pub fn encode_json(&self) -> String {
        format!(
            "{{\"dirty\":{},\"phys_width\":{},\"phys_height\":{},\"phys_density\":{},\"active_width\":{},\"active_height\":{},\"active_density\":{}}}",
            if self.dirty { "true" } else { "false" },
            self.phys_width,
            self.phys_height,
            self.phys_density,
            self.active_width,
            self.active_height,
            self.active_density
        )
    }

    pub fn from_json(raw: &str) -> Option<Self> {
        let extract_bool = |key: &str| -> Option<bool> {
            let needle = format!("\"{key}\":");
            let idx = raw.find(&needle)? + needle.len();
            let rest = raw[idx..].trim_start();
            if rest.starts_with("true") {
                Some(true)
            } else if rest.starts_with("false") {
                Some(false)
            } else {
                None
            }
        };
        let extract_u32 = |key: &str| -> Option<u32> {
            let needle = format!("\"{key}\":");
            let idx = raw.find(&needle)? + needle.len();
            let rest = raw[idx..].trim_start();
            let digits: String = rest.chars().take_while(|c| c.is_ascii_digit()).collect();
            digits.parse::<u32>().ok()
        };
        Some(Self {
            dirty: extract_bool("dirty")?,
            phys_width: extract_u32("phys_width")?,
            phys_height: extract_u32("phys_height")?,
            phys_density: extract_u32("phys_density")?,
            active_width: extract_u32("active_width")?,
            active_height: extract_u32("active_height")?,
            active_density: extract_u32("active_density")?,
        })
    }
}

struct DisplayInnerState {
    record: DisplayBackupRecord,
    pending_deadline: Option<Instant>,
    last_status_code: u8,
}

pub struct DisplayController<E: WmExecutor = SystemWmExecutor> {
    executor: E,
    backup_path: PathBuf,
    inner: Mutex<DisplayInnerState>,
}

impl DisplayController<SystemWmExecutor> {
    pub fn new_system() -> Self {
        Self::with_executor(SystemWmExecutor, PathBuf::from(DEFAULT_BACKUP_PATH))
    }
}

impl<E: WmExecutor> DisplayController<E> {
    pub fn with_executor(executor: E, backup_path: PathBuf) -> Self {
        Self {
            executor,
            backup_path,
            inner: Mutex::new(DisplayInnerState {
                record: DisplayBackupRecord::default(),
                pending_deadline: None,
                last_status_code: STATUS_OK,
            }),
        }
    }

    fn write_backup(&self, record: &DisplayBackupRecord) {
        let tmp = self.backup_path.with_extension("json.tmp");
        if fs::write(&tmp, record.encode_json()).is_ok() {
            let _ = fs::rename(&tmp, &self.backup_path);
        }
    }

    fn read_backup(&self) -> Option<DisplayBackupRecord> {
        let text = fs::read_to_string(&self.backup_path).ok()?;
        DisplayBackupRecord::from_json(&text)
    }

    fn refresh_metrics_locked(&self, st: &mut DisplayInnerState) -> Result<(), DaemonError> {
        let size_out = self.executor.run_wm(&["size"])?;
        let density_out = self.executor.run_wm(&["density"])?;
        let size = parse_wm_size(&size_out);
        let density = parse_wm_density(&density_out);
        if size.physical_width > 0 && size.physical_height > 0 {
            st.record.phys_width = size.physical_width;
            st.record.phys_height = size.physical_height;
            st.record.active_width = size.override_width.unwrap_or(size.physical_width);
            st.record.active_height = size.override_height.unwrap_or(size.physical_height);
        }
        if density.physical_density > 0 {
            st.record.phys_density = density.physical_density;
            st.record.active_density = density.override_density.unwrap_or(density.physical_density);
        }
        let overridden = size.override_width.is_some() || density.override_density.is_some();
        st.record.dirty = overridden;
        Ok(())
    }

    fn build_status(st: &DisplayInnerState) -> RelicDisplayStatusPayload {
        let (pending, remaining) = match st.pending_deadline {
            Some(deadline) => {
                let now = Instant::now();
                if deadline > now {
                    let secs = (deadline - now).as_secs().saturating_add(1).min(255) as u8;
                    (1u8, secs)
                } else {
                    (0u8, 0u8)
                }
            }
            None => (0u8, 0u8),
        };
        RelicDisplayStatusPayload {
            phys_width: st.record.phys_width,
            phys_height: st.record.phys_height,
            phys_density: st.record.phys_density,
            active_width: st.record.active_width,
            active_height: st.record.active_height,
            active_density: st.record.active_density,
            dirty: if st.record.dirty { 1 } else { 0 },
            pending_confirm: pending,
            remaining_sec: remaining,
            status_code: st.last_status_code,
        }
    }

    pub fn recover_dirty_on_startup(&self) -> bool {
        let mut recovered = false;
        if let Some(prev) = self.read_backup() {
            if prev.dirty {
                let _ = self.executor.run_wm(&["size", "reset"]);
                let _ = self.executor.run_wm(&["density", "reset"]);
                recovered = true;
            }
        }
        if let Ok(mut st) = self.inner.lock() {
            let _ = self.refresh_metrics_locked(&mut st);
            if recovered {
                st.record.dirty = false;
                st.record.active_width = st.record.phys_width;
                st.record.active_height = st.record.phys_height;
                st.record.active_density = st.record.phys_density;
                st.pending_deadline = None;
                st.last_status_code = STATUS_OK;
                self.write_backup(&st.record);
            }
        }
        recovered
    }

    pub fn query_status(&self) -> RelicDisplayStatusPayload {
        if let Ok(mut st) = self.inner.lock() {
            let _ = self.refresh_metrics_locked(&mut st);
            Self::build_status(&st)
        } else {
            RelicDisplayStatusPayload::default()
        }
    }

    pub fn apply_override(
        &self,
        req: RelicDisplayApplyPayload,
    ) -> (RelicDisplayStatusPayload, Option<(i32, i32)>) {
        let Ok(mut st) = self.inner.lock() else {
            return (
                RelicDisplayStatusPayload {
                    status_code: STATUS_EXEC_FAILED,
                    ..RelicDisplayStatusPayload::default()
                },
                None,
            );
        };
        if st.record.phys_width == 0 || st.record.phys_density == 0 {
            let _ = self.refresh_metrics_locked(&mut st);
        }
        let validated = validate_display_override(
            st.record.phys_width,
            st.record.phys_height,
            st.record.phys_density,
            req.width,
            req.height,
            req.density,
        );
        let (eff_w, eff_h, eff_dpi) = match validated {
            Ok(v) => v,
            Err(_) => {
                st.last_status_code = STATUS_VALIDATION_REJECTED;
                return (Self::build_status(&st), None);
            }
        };

        let is_reset_all = eff_w == st.record.phys_width
            && eff_h == st.record.phys_height
            && eff_dpi == st.record.phys_density;

        st.record.dirty = !is_reset_all;
        st.record.active_width = eff_w;
        st.record.active_height = eff_h;
        st.record.active_density = eff_dpi;
        self.write_backup(&st.record);

        let size_res = if req.width == 0 && req.height == 0 {
            self.executor.run_wm(&["size", "reset"])
        } else {
            let dim_arg = format!("{eff_w}x{eff_h}");
            self.executor.run_wm(&["size", &dim_arg])
        };
        if size_res.is_err() {
            let _ = self.executor.run_wm(&["size", "reset"]);
            let _ = self.executor.run_wm(&["density", "reset"]);
            st.record.dirty = false;
            st.record.active_width = st.record.phys_width;
            st.record.active_height = st.record.phys_height;
            st.record.active_density = st.record.phys_density;
            st.pending_deadline = None;
            st.last_status_code = STATUS_EXEC_FAILED;
            self.write_backup(&st.record);
            return (Self::build_status(&st), None);
        }

        let density_res = if req.density == 0 {
            self.executor.run_wm(&["density", "reset"])
        } else {
            let dpi_arg = eff_dpi.to_string();
            self.executor.run_wm(&["density", &dpi_arg])
        };
        if density_res.is_err() {
            let _ = self.executor.run_wm(&["size", "reset"]);
            let _ = self.executor.run_wm(&["density", "reset"]);
            st.record.dirty = false;
            st.record.active_width = st.record.phys_width;
            st.record.active_height = st.record.phys_height;
            st.record.active_density = st.record.phys_density;
            st.pending_deadline = None;
            st.last_status_code = STATUS_EXEC_FAILED;
            self.write_backup(&st.record);
            return (Self::build_status(&st), None);
        }

        if is_reset_all {
            st.pending_deadline = None;
        } else {
            let timeout = req.confirm_timeout_sec.clamp(1, 20);
            st.pending_deadline = Some(Instant::now() + Duration::from_secs(u64::from(timeout)));
        }
        st.last_status_code = STATUS_OK;
        self.write_backup(&st.record);
        (Self::build_status(&st), Some((eff_w as i32, eff_h as i32)))
    }

    pub fn confirm_override(&self) -> RelicDisplayStatusPayload {
        if let Ok(mut st) = self.inner.lock() {
            st.pending_deadline = None;
            st.last_status_code = STATUS_OK;
            self.write_backup(&st.record);
            Self::build_status(&st)
        } else {
            RelicDisplayStatusPayload::default()
        }
    }

    pub fn restore_original(&self) -> (RelicDisplayStatusPayload, Option<(i32, i32)>) {
        let Ok(mut st) = self.inner.lock() else {
            return (RelicDisplayStatusPayload::default(), None);
        };
        let r1 = self.executor.run_wm(&["size", "reset"]);
        let r2 = self.executor.run_wm(&["density", "reset"]);
        st.pending_deadline = None;
        if r1.is_ok() && r2.is_ok() {
            st.record.dirty = false;
            st.record.active_width = st.record.phys_width;
            st.record.active_height = st.record.phys_height;
            st.record.active_density = st.record.phys_density;
            st.last_status_code = STATUS_OK;
            self.write_backup(&st.record);
            let dims = if st.record.phys_width > 0 && st.record.phys_height > 0 {
                Some((st.record.phys_width as i32, st.record.phys_height as i32))
            } else {
                None
            };
            (Self::build_status(&st), dims)
        } else {
            st.last_status_code = STATUS_EXEC_FAILED;
            (Self::build_status(&st), None)
        }
    }

    pub fn poll_revert_if_expired(&self) -> Option<(i32, i32)> {
        let expired = if let Ok(st) = self.inner.lock() {
            st.pending_deadline.is_some_and(|d| Instant::now() >= d)
        } else {
            false
        };
        if !expired {
            return None;
        }
        let (_, dims) = self.restore_original();
        if let Ok(mut st) = self.inner.lock() {
            st.last_status_code = STATUS_REVERTED_TIMEOUT;
        }
        dims
    }

    pub fn restore_if_pending_confirm(&self) -> Option<(i32, i32)> {
        let pending = if let Ok(st) = self.inner.lock() {
            st.pending_deadline.is_some()
        } else {
            false
        };
        if !pending {
            return None;
        }
        let (_, dims) = self.restore_original();
        if let Ok(mut st) = self.inner.lock() {
            st.last_status_code = STATUS_REVERTED_TIMEOUT;
        }
        dims
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Mutex as StdMutex;
    use std::thread;

    #[derive(Default)]
    struct MockState {
        size: Option<(u32, u32)>,
        density: Option<u32>,
        commands: Vec<Vec<String>>,
    }

    struct MockWm {
        phys_w: u32,
        phys_h: u32,
        phys_dpi: u32,
        state: StdMutex<MockState>,
    }

    impl MockWm {
        fn new(w: u32, h: u32, dpi: u32) -> Self {
            Self {
                phys_w: w,
                phys_h: h,
                phys_dpi: dpi,
                state: StdMutex::new(MockState::default()),
            }
        }

        fn commands(&self) -> Vec<Vec<String>> {
            self.state.lock().expect("lock").commands.clone()
        }
    }

    impl WmExecutor for MockWm {
        fn run_wm(&self, args: &[&str]) -> Result<String, DaemonError> {
            let mut guard = self.state.lock().expect("lock");
            guard.commands.push(args.iter().map(|s| (*s).to_string()).collect());
            match args {
                ["size"] => {
                    let mut out = format!("Physical size: {}x{}\n", self.phys_w, self.phys_h);
                    if let Some((ow, oh)) = guard.size {
                        out.push_str(&format!("Override size: {ow}x{oh}\n"));
                    }
                    Ok(out)
                }
                ["density"] => {
                    let mut out = format!("Physical density: {}\n", self.phys_dpi);
                    if let Some(od) = guard.density {
                        out.push_str(&format!("Override density: {od}\n"));
                    }
                    Ok(out)
                }
                ["size", "reset"] => {
                    guard.size = None;
                    Ok(String::new())
                }
                ["density", "reset"] => {
                    guard.density = None;
                    Ok(String::new())
                }
                ["size", dim] => {
                    let parsed = parse_dimensions_token(dim).ok_or(DaemonError::InvalidLength(0))?;
                    guard.size = Some(parsed);
                    Ok(String::new())
                }
                ["density", dpi] => {
                    let val = dpi.parse::<u32>().map_err(|_| DaemonError::InvalidLength(0))?;
                    guard.density = Some(val);
                    Ok(String::new())
                }
                _ => Err(DaemonError::InvalidLength(0)),
            }
        }
    }

    #[test]
    fn parses_stock_and_oem_wm_outputs() {
        let s = parse_wm_size("Physical size: 1080x2400\nOverride size: 864x1920\n");
        assert_eq!(s.physical_width, 1080);
        assert_eq!(s.physical_height, 2400);
        assert_eq!(s.override_width, Some(864));
        assert_eq!(s.override_height, Some(1920));

        let d = parse_wm_density("Physical density: 440\nOverride density: 352 (override)\n");
        assert_eq!(d.physical_density, 440);
        assert_eq!(d.override_density, Some(352));
    }

    #[test]
    fn rejects_unsafe_320dp_and_bad_aspect_ratio() {
        assert!(validate_display_override(1080, 2400, 440, 864, 1920, 352).is_ok());
        assert_eq!(
            validate_display_override(1080, 2400, 440, 540, 1200, 440),
            Err("smallest_width_below_320dp")
        );
        assert_eq!(
            validate_display_override(1080, 2400, 440, 1080, 1080, 440),
            Err("aspect_ratio_drift")
        );
        assert_eq!(
            validate_display_override(1080, 2400, 440, 200, 400, 200),
            Err("dimension_too_small")
        );
    }

    #[test]
    fn dirty_backup_recovers_on_startup_and_unconfirmed_reverts_automatically() {
        let tmp = std::env::temp_dir().join(format!(
            "relic_disp_test_{}.json",
            std::process::id()
        ));
        let dirty = DisplayBackupRecord {
            dirty: true,
            phys_width: 1080,
            phys_height: 2400,
            phys_density: 440,
            active_width: 864,
            active_height: 1920,
            active_density: 352,
        };
        fs::write(&tmp, dirty.encode_json()).expect("write dirty backup");

        let mock = MockWm::new(1080, 2400, 440);
        let ctrl = DisplayController::with_executor(mock, tmp.clone());
        assert!(ctrl.recover_dirty_on_startup());

        let (applied, new_dims) = ctrl.apply_override(RelicDisplayApplyPayload {
            width: 864,
            height: 1920,
            density: 352,
            confirm_timeout_sec: 1,
        });
        assert_eq!(applied.status_code, STATUS_OK);
        assert_eq!(applied.dirty, 1);
        assert_eq!(applied.pending_confirm, 1);
        assert_eq!(new_dims, Some((864, 1920)));

        thread::sleep(Duration::from_millis(1150));
        let reverted = ctrl.poll_revert_if_expired();
        assert_eq!(reverted, Some((1080, 2400)));
        let st = ctrl.query_status();
        assert_eq!(st.dirty, 0);
        assert_eq!(st.pending_confirm, 0);
        assert_eq!(st.status_code, STATUS_REVERTED_TIMEOUT);
        assert!(ctrl.executor.commands().iter().any(|c| c == &["size", "reset"]));
        let _ = fs::remove_file(&tmp);
    }
}
