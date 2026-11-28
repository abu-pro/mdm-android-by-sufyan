//! mdm-bridge — a thin, panic-safe JNI layer between the Kotlin Android app
//! (`com.sufyan.mdmbridge.NativeBridge`) and `mdm-engine`.
//!
//! Design notes (see PHASE0-REPORT.md §3/§7 and hidden_files/phase1-bridge-result.md):
//!
//! - The engine is a *single-download* primitive, so this crate owns the
//!   registry the engine leaves to the app: `id -> Entry`, one global Tokio
//!   runtime, and each download's persisted metadata. The engine does not
//!   store request headers in its resume-state file, so the bridge persists
//!   URL + headers itself in `<dest>.mdmbridge.json`, beside the engine's
//!   `<dest>.mdm.json` state file and `<dest>.mdm.part` part file.
//! - There is no engine `pause()`: pause *is* `Download::cancel()` (the engine
//!   writes its resume state to disk), and resume is
//!   `Download::resume_or_start` with the persisted headers.
//! - `Download::wait(self)` consumes the handle, so `nativeWait` must NOT
//!   take the handle while the download runs (Fix Round 1: doing so made
//!   every in-flight `nativeSnapshot` answer "no active download for this
//!   id" — the app showed 0/0 for the whole transfer — and made
//!   `nativeCancel` a no-op against the engine). The handle stays in its
//!   entry, where snapshots read live progress from it; `wait_impl` only
//!   takes it once its state is terminal, when `wait()` returns at once.
//!   The entry keeps the outcome afterwards, and `nativeSnapshot`
//!   synthesises the final view from it.
//! - `Snapshot`/`Options`/`Request` have no serde impls, so snapshots and
//!   outcomes are mapped field-by-field into JSON by hand (via serde_json
//!   values built in this crate).
//! - Every native method runs inside jni 0.22's `EnvUnowned::with_env`, which
//!   wraps the body in `catch_unwind`: a Rust panic can never unwind across
//!   the JNI boundary. Expected failures (bad URL, unknown id, engine errors)
//!   are reported as return values — `0`/`false`, an `{"ok":false,...}` JSON
//!   string, and the `nativeLastError` channel — not as Java exceptions.

use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, MutexGuard, OnceLock};

use http::{HeaderMap, HeaderName, HeaderValue};
use jni::errors::Error as JniError;
use jni::objects::{JClass, JObject, JString};
use jni::sys::{jboolean, jlong};
use jni::{Env, EnvUnowned};
use mdm_engine::download::{ConnStatus, State};
use mdm_engine::{Destination, Download, Options, Request, Snapshot};
use tokio::runtime::Runtime;
use url::Url;

// ---------------------------------------------------------------------------
// Global state
// ---------------------------------------------------------------------------

/// One Tokio runtime for the whole process; every engine call that needs a
/// runtime context goes through it.
static RUNTIME: OnceLock<Runtime> = OnceLock::new();

fn runtime() -> &'static Runtime {
    RUNTIME.get_or_init(|| {
        tokio::runtime::Builder::new_multi_thread()
            .worker_threads(4)
            .enable_all()
            .build()
            .expect("mdm-bridge: failed to build the Tokio runtime")
    })
}

/// The final result of a download, kept after `nativeWait` consumed the
/// handle so `nativeSnapshot` can still answer for the id.
struct OutcomeData {
    ok: bool,
    path: String,
    size: u64,
    error: Option<String>,
    checksum_warning: Option<String>,
    /// The exact JSON `nativeWait` returned.
    json: String,
}

/// One known download: everything needed to control it now and to resume it
/// later (in this process, or after a restart via the persisted metadata).
struct Entry {
    /// The current request (URL + headers), behind a lock because a repeated
    /// `nativeStart` for the same destination refreshes it.
    req: Mutex<(String, Vec<(String, String)>)>,
    dest: PathBuf,
    handle: Mutex<Option<Download>>,
    outcome: Mutex<Option<OutcomeData>>,
    /// Last `downloaded` figure a snapshot reported; handed to
    /// `resume_or_start` as its `shown` so a resumed download doesn't flash 0.
    last_downloaded: Mutex<u64>,
    speed_limit: Mutex<Option<u64>>,
    /// Max simultaneous connections (`Options::max_connections`); None keeps
    /// the engine default (8). Remembered across resume, like the speed limit.
    connections: Mutex<Option<u32>>,
    /// Bumped every time a fresh handle is installed (start / resume). A
    /// `wait_impl` that was blocked on an older run notices the bump and
    /// adopts the current run instead of storing its stale outcome over it.
    run: AtomicU64,
}

static REGISTRY: OnceLock<Mutex<HashMap<u64, Arc<Entry>>>> = OnceLock::new();
static NEXT_ID: AtomicU64 = AtomicU64::new(1);
static LAST_ERROR: Mutex<String> = Mutex::new(String::new());

fn registry() -> &'static Mutex<HashMap<u64, Arc<Entry>>> {
    REGISTRY.get_or_init(|| Mutex::new(HashMap::new()))
}

/// Lock that survives poisoning: a panicking download must not wedge the
/// whole registry for every other download.
fn lock<T>(m: &Mutex<T>) -> MutexGuard<'_, T> {
    m.lock().unwrap_or_else(|e| e.into_inner())
}

fn set_last_error(msg: impl Into<String>) {
    *lock(&LAST_ERROR) = msg.into();
}

fn get_entry(id: jlong) -> Option<Arc<Entry>> {
    if id <= 0 {
        return None;
    }
    lock(registry()).get(&(id as u64)).cloned()
}

// ---------------------------------------------------------------------------
// Helpers: headers, metadata persistence, JSON mapping
// ---------------------------------------------------------------------------

/// Parse the Kotlin-side headers JSON: an object of `"name": "value"` pairs.
/// An empty/blank string means "no headers".
fn parse_headers_json(json: &str) -> Result<Vec<(String, String)>, String> {
    let t = json.trim();
    if t.is_empty() {
        return Ok(Vec::new());
    }
    let value: serde_json::Value =
        serde_json::from_str(t).map_err(|e| format!("headersJson is not valid JSON: {e}"))?;
    let obj = value
        .as_object()
        .ok_or("headersJson must be a JSON object of \"name\": \"value\" pairs")?;
    let mut out = Vec::with_capacity(obj.len());
    for (name, v) in obj {
        let v = v
            .as_str()
            .ok_or_else(|| format!("header {name:?}: value must be a string"))?;
        // Validate now so a bad header fails the start, not the first request.
        HeaderName::from_bytes(name.as_bytes())
            .map_err(|e| format!("bad header name {name:?}: {e}"))?;
        HeaderValue::from_str(v).map_err(|e| format!("bad header value for {name:?}: {e}"))?;
        out.push((name.clone(), v.to_string()));
    }
    Ok(out)
}

fn build_header_map(pairs: &[(String, String)]) -> HeaderMap {
    let mut map = HeaderMap::new();
    for (name, value) in pairs {
        if let (Ok(n), Ok(v)) = (
            HeaderName::from_bytes(name.as_bytes()),
            HeaderValue::from_str(value),
        ) {
            map.append(n, v);
        }
    }
    map
}

/// `<dest>.mdmbridge.json` — beside the engine's `<dest>.mdm.json` state file.
fn meta_path(dest: &Path) -> PathBuf {
    let mut s = dest.as_os_str().to_owned();
    s.push(".mdmbridge.json");
    PathBuf::from(s)
}

/// Persist URL + headers (the engine's state file holds neither the headers
/// nor — for a caller that lost its list — the request), so a later process
/// can resume this download. Best-effort: the in-memory registry still works
/// if the write fails.
fn persist_meta(entry: &Entry) {
    let (url, pairs) = lock(&entry.req).clone();
    let mut headers = serde_json::Map::new();
    for (name, value) in &pairs {
        headers.insert(name.clone(), serde_json::Value::String(value.clone()));
    }
    let meta = serde_json::json!({
        "url": url,
        "dest": entry.dest.to_string_lossy(),
        "headers": headers,
        "connections": *lock(&entry.connections),
        "speedLimit": *lock(&entry.speed_limit),
    });
    let _ = std::fs::write(meta_path(&entry.dest), meta.to_string());
}

fn state_name(state: State) -> &'static str {
    match state {
        State::Probing => "probing",
        State::Downloading => "downloading",
        State::Verifying => "verifying",
        State::Merging => "merging",
        State::Completing => "completing",
        State::Stopping => "stopping",
        State::Done => "done",
        State::Failed => "failed",
        State::Cancelled => "cancelled",
    }
}

fn is_active(state: State) -> bool {
    matches!(
        state,
        State::Probing
            | State::Downloading
            | State::Verifying
            | State::Merging
            | State::Completing
            | State::Stopping
    )
}

/// Map an engine `Snapshot` to the bridge's JSON DTO, field by field.
/// `max_connections` is the download's configured cap (null = engine
/// default), which the live `connections` list alone doesn't show.
fn snapshot_json(snap: &Snapshot, max_connections: Option<u32>) -> String {
    let speed: u64 = snap.connections.iter().map(|c| c.speed).sum();
    let connections: Vec<serde_json::Value> = snap
        .connections
        .iter()
        .map(|c| {
            let (status, error) = match &c.status {
                ConnStatus::Connecting => ("connecting", None),
                ConnStatus::Receiving => ("receiving", None),
                ConnStatus::Retrying(e) => ("retrying", Some(e.to_string())),
                ConnStatus::Finished => ("finished", None),
                ConnStatus::Failed(e) => ("failed", Some(e.to_string())),
                ConnStatus::Retired { .. } => ("retired", None),
            };
            serde_json::json!({
                "id": c.id,
                "downloaded": c.downloaded,
                "speed": c.speed,
                "status": status,
                "error": error,
            })
        })
        .collect();
    let segments: Vec<serde_json::Value> = snap
        .segments
        .iter()
        .map(|s| serde_json::json!({"start": s.start, "cursor": s.cursor, "end": s.end}))
        .collect();
    let events: Vec<serde_json::Value> = snap
        .events
        .iter()
        .rev()
        .take(10)
        .collect::<Vec<_>>()
        .into_iter()
        .rev()
        .map(|e| serde_json::json!({"seq": e.seq, "text": e.text}))
        .collect();
    let error = snap
        .error
        .clone()
        .or_else(|| snap.failure.as_ref().map(|e| e.to_string()));
    serde_json::json!({
        "ok": true,
        "state": state_name(snap.state),
        "url": snap.url.as_str(),
        "file": snap.file.as_ref().map(|p| p.to_string_lossy().into_owned()),
        "size": snap.size,
        "downloaded": snap.downloaded,
        "resumable": snap.resumable,
        "speed": speed,
        "maxConnections": max_connections,
        "connections": connections,
        "segments": segments,
        "events": events,
        "error": error,
        "finishing": snap.finishing,
        "checksumWarning": snap.checksum_warning.as_ref().map(|a| format!("{a:?}")),
        "endless": snap.endless(),
    })
    .to_string()
}

fn error_json(msg: &str) -> String {
    serde_json::json!({"ok": false, "error": msg}).to_string()
}

fn outcome_json(data: &OutcomeData) -> String {
    data.json.clone()
}

fn make_outcome(ok: bool, path: String, size: u64, error: Option<String>, warning: Option<String>) -> OutcomeData {
    let json = if ok {
        serde_json::json!({
            "ok": true,
            "status": "done",
            "path": path,
            "size": size,
            "checksumWarning": warning,
        })
    } else {
        serde_json::json!({
            "ok": false,
            "status": "error",
            "error": error.clone().unwrap_or_else(|| "download failed".to_string()),
        })
    }
    .to_string();
    OutcomeData {
        ok,
        path,
        size,
        error,
        checksum_warning: warning,
        json,
    }
}

/// Snapshot-shaped JSON for an id whose handle `nativeWait` already consumed.
fn final_snapshot_json(data: &OutcomeData) -> String {
    if data.ok {
        serde_json::json!({
            "ok": true,
            "state": "done",
            "file": data.path,
            "size": data.size,
            "downloaded": data.size,
            "resumable": null,
            "speed": 0,
            "connections": [],
            "segments": [],
            "events": [],
            "error": null,
            "finishing": null,
            "checksumWarning": data.checksum_warning,
            "endless": false,
        })
        .to_string()
    } else {
        serde_json::json!({
            "ok": true,
            "state": "failed",
            "file": null,
            "size": null,
            "downloaded": 0,
            "resumable": null,
            "speed": 0,
            "connections": [],
            "segments": [],
            "events": [],
            "error": data.error,
            "finishing": null,
            "checksumWarning": null,
            "endless": false,
        })
        .to_string()
    }
}

// ---------------------------------------------------------------------------
// Core operations (plain Rust; the JNI wrappers below only marshal strings)
// ---------------------------------------------------------------------------

fn start_impl(url_s: &str, dest_s: &str, headers_json: &str) -> jlong {
    start_impl_opts(url_s, dest_s, headers_json, None, None)
}

/// `connections`: `Options::max_connections` for this download (None = the
/// engine default, 8; the engine clamps what it is given to 1..=128).
/// `speed_limit`: bytes/s (None = unlimited), as in `nativeSetSpeedLimit`.
fn start_impl_opts(
    url_s: &str,
    dest_s: &str,
    headers_json: &str,
    connections: Option<u32>,
    speed_limit: Option<u64>,
) -> jlong {
    let url = match Url::parse(url_s) {
        Ok(u) => u,
        Err(e) => {
            set_last_error(format!("bad URL {url_s:?}: {e}"));
            return 0;
        }
    };
    if !mdm_engine::supported(&url) {
        set_last_error(format!(
            "unsupported URL scheme in {url_s:?} (http, https, ftp, ftps only)"
        ));
        return 0;
    }
    let headers = match parse_headers_json(headers_json) {
        Ok(h) => h,
        Err(e) => {
            set_last_error(e);
            return 0;
        }
    };
    let dest = PathBuf::from(dest_s);
    if dest.as_os_str().is_empty() {
        set_last_error("empty destination path");
        return 0;
    }

    // One entry per destination path: re-starting a known destination reuses
    // its id (and resumes it below) instead of racing two downloads at one file.
    let existing = {
        let reg = lock(registry());
        reg.values()
            .find(|e| e.dest == dest)
            .map(|e| (reg_id_of(&reg, e), Arc::clone(e)))
    };
    if let Some((id, entry)) = existing {
        // Explicit options refresh what the entry remembers (they take
        // effect on the next resume; a speed limit also applies live).
        if connections.is_some() {
            *lock(&entry.connections) = connections;
        }
        if speed_limit.is_some() {
            *lock(&entry.speed_limit) = speed_limit;
            if let Some(handle) = lock(&entry.handle).as_ref() {
                handle.set_speed_limit(speed_limit);
            }
        }
        if connections.is_some() || speed_limit.is_some() {
            persist_meta(&entry);
        }
        if let Some(handle) = lock(&entry.handle).as_ref() {
            if is_active(handle.snapshot().state) {
                return id as jlong;
            }
        }
        // Known but not running: refresh its request and resume it.
        drop(entry);
        return if resume_impl(id as jlong, Some((url_s.to_string(), headers))) {
            id as jlong
        } else {
            0
        };
    }

    let id = NEXT_ID.fetch_add(1, Ordering::Relaxed);
    let entry = Arc::new(Entry {
        req: Mutex::new((url_s.to_string(), headers)),
        dest: dest.clone(),
        handle: Mutex::new(None),
        outcome: Mutex::new(None),
        last_downloaded: Mutex::new(0),
        speed_limit: Mutex::new(speed_limit),
        connections: Mutex::new(connections),
        run: AtomicU64::new(0),
    });
    let pairs = lock(&entry.req).1.clone();
    let req = Request {
        url,
        headers: build_header_map(&pairs),
        dest: Destination::File(dest.clone()),
    };
    let mut opts = Options::default();
    if let Some(c) = connections {
        opts.max_connections = c;
    }
    opts.speed_limit = speed_limit;
    let state_file = mdm_engine::state::state_path(&dest);
    let dl = {
        let _guard = runtime().enter();
        // start_or_resume_own: if a previous (killed/crashed) run left resume
        // state for this same URL at this destination, continue it instead of
        // starting over; otherwise a fresh download.
        Download::start_or_resume_own(state_file, req, opts, None)
    };
    *lock(&entry.handle) = Some(dl);
    persist_meta(&entry);
    lock(registry()).insert(id, entry);
    id as jlong
}

fn reg_id_of(reg: &HashMap<u64, Arc<Entry>>, entry: &Arc<Entry>) -> u64 {
    reg.iter()
        .find(|(_, e)| Arc::ptr_eq(e, entry))
        .map(|(id, _)| *id)
        .unwrap_or(0)
}

/// Resume the entry under `id`. `refresh` carries a replacement request
/// (from a repeated `nativeStart` for the same destination).
fn resume_impl(id: jlong, refresh: Option<(String, Vec<(String, String)>)>) -> bool {
    let entry = match get_entry(id) {
        Some(e) => e,
        None => {
            set_last_error(format!("unknown download id {id}"));
            return false;
        }
    };
    if let Some(data) = lock(&entry.outcome).as_ref() {
        if data.ok {
            set_last_error("download already finished; nothing to resume");
            return false;
        }
    }
    // Retire any previous handle: if it is still running this resume is a
    // no-op; if it is stopped/finished, drop it so its place can be taken.
    {
        let mut slot = lock(&entry.handle);
        if let Some(handle) = slot.as_ref() {
            let state = handle.snapshot().state;
            if is_active(state) && state != State::Stopping {
                set_last_error("download is already running");
                return false;
            }
            handle.cancel();
        }
        *slot = None;
    }
    let (url_s, headers) = match refresh {
        Some((u, h)) => {
            *lock(&entry.req) = (u.clone(), h.clone());
            persist_meta(&entry);
            (u, h)
        }
        None => lock(&entry.req).clone(),
    };
    let url = match Url::parse(&url_s) {
        Ok(u) => u,
        Err(e) => {
            set_last_error(format!("bad URL {url_s:?}: {e}"));
            return false;
        }
    };
    let req = Request {
        url,
        headers: build_header_map(&headers),
        dest: Destination::File(entry.dest.clone()),
    };
    let mut opts = Options::default();
    opts.speed_limit = *lock(&entry.speed_limit);
    if let Some(c) = *lock(&entry.connections) {
        opts.max_connections = c;
    }
    let shown = *lock(&entry.last_downloaded);
    let state_file = mdm_engine::state::state_path(&entry.dest);
    let dl = {
        let _guard = runtime().enter();
        Download::resume_or_start(state_file, req, opts, None, shown)
    };
    *lock(&entry.handle) = Some(dl);
    *lock(&entry.outcome) = None;
    entry.run.fetch_add(1, Ordering::Relaxed);
    true
}

fn jb(b: bool) -> jboolean {
    // jni-sys (jni 0.22) defines jboolean as Rust bool.
    b
}

// ---------------------------------------------------------------------------
// JNI surface — Java package com.sufyan.mdmbridge, class NativeBridge
// ---------------------------------------------------------------------------

/// Start a download of `url` to the exact destination file path `destPath`
/// (a real filesystem path in app-writable storage — the engine writes a
/// `<dest>.mdm.part` part file and a `<dest>.mdm.json` resume-state file
/// beside it). `headersJson` is a JSON object of header name/value pairs, or
/// an empty string. Returns the download id (> 0), or 0 on error — read
/// `nativeLastError` for why. Calling again with a destination that is
/// already known returns that download's id (resuming it if it had stopped).
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_sufyan_mdmbridge_NativeBridge_nativeStart<'caller>(
    mut env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    url: JString<'caller>,
    dest_path: JString<'caller>,
    headers_json: JString<'caller>,
) -> jlong {
    env.with_env(|env| -> Result<jlong, JniError> {
        let url = url.try_to_string(env)?;
        let dest = dest_path.try_to_string(env)?;
        let headers = headers_json.try_to_string(env)?;
        Ok(start_impl(&url, &dest, &headers))
    })
    .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// Like `nativeStart`, with this download's engine options chosen up front:
/// `connections` is `Options::max_connections` (<= 0 keeps the engine
/// default, 8; the engine clamps to 1..=128) and `speedLimitBytesPerSec` is
/// the per-download rate limit (<= 0 = unlimited). Both are remembered by
/// the bridge and re-applied on every resume; calling again for a known
/// destination refreshes them (a speed limit also applies live; a
/// connections change takes effect on the next resume — the engine has no
/// live connections knob).
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_sufyan_mdmbridge_NativeBridge_nativeStartWithOptions<'caller>(
    mut env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    url: JString<'caller>,
    dest_path: JString<'caller>,
    headers_json: JString<'caller>,
    connections: jni::sys::jint,
    speed_limit: jlong,
) -> jlong {
    env.with_env(|env| -> Result<jlong, JniError> {
        let url = url.try_to_string(env)?;
        let dest = dest_path.try_to_string(env)?;
        let headers = headers_json.try_to_string(env)?;
        let connections = (connections > 0).then(|| (connections as u32).clamp(1, 128));
        let speed_limit = (speed_limit > 0).then(|| speed_limit as u64);
        Ok(start_impl_opts(&url, &dest, &headers, connections, speed_limit))
    })
    .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// The most recent bridge error (bad URL, unknown id, …), or "" if none.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_sufyan_mdmbridge_NativeBridge_nativeLastError<'caller>(
    mut env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
) -> JString<'caller> {
    env.with_env(|env| -> Result<JString<'caller>, JniError> {
        let msg = lock(&LAST_ERROR).clone();
        JString::from_str(env, msg)
    })
    .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// Core of `nativeSnapshot`, split from the JNI wrapper so host tests can
/// drive it. Live progress comes from the handle in the entry; once
/// `wait_impl` has consumed the handle, the stored outcome synthesises the
/// final view. Unknown id → `{"ok":false,"error":...}`.
fn snapshot_impl(id: jlong) -> String {
    match get_entry(id) {
        None => {
            let msg = format!("unknown download id {id}");
            set_last_error(msg.clone());
            error_json(&msg)
        }
        Some(entry) => {
            let handle = lock(&entry.handle);
            match handle.as_ref() {
                Some(dl) => {
                    let snap = dl.snapshot();
                    *lock(&entry.last_downloaded) = snap.downloaded;
                    let max_conn = *lock(&entry.connections);
                    snapshot_json(&snap, max_conn)
                }
                None => match lock(&entry.outcome).as_ref() {
                    Some(data) => final_snapshot_json(data),
                    None => error_json("no active download for this id"),
                },
            }
        }
    }
}

/// Progress of one download as a JSON string (see `snapshot_json` for the
/// fields). Unknown id → `{"ok":false,"error":...}`.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_sufyan_mdmbridge_NativeBridge_nativeSnapshot<'caller>(
    mut env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    id: jlong,
) -> JString<'caller> {
    env.with_env(|env| -> Result<JString<'caller>, JniError> {
        JString::from_str(env, snapshot_impl(id))
    })
    .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// Stop (pause) a download: the engine closes its connections and writes its
/// resume state to disk; `nativeResume` continues it later. Returns true if
/// the id is known.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_sufyan_mdmbridge_NativeBridge_nativeCancel<'caller>(
    mut env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    id: jlong,
) -> jboolean {
    env.with_env(|_env| -> Result<jboolean, JniError> {
        match get_entry(id) {
            None => {
                set_last_error(format!("unknown download id {id}"));
                Ok(jb(false))
            }
            Some(entry) => {
                if let Some(dl) = lock(&entry.handle).as_ref() {
                    dl.cancel();
                }
                Ok(jb(true))
            }
        }
    })
    .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// Resume a stopped/failed download from its on-disk state file plus the
/// headers the bridge persisted at start. Returns false (with
/// `nativeLastError` set) for an unknown id, a finished download, or one
/// that is already running.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_sufyan_mdmbridge_NativeBridge_nativeResume<'caller>(
    mut env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    id: jlong,
) -> jboolean {
    env.with_env(|_env| -> Result<jboolean, JniError> {
        Ok(jb(resume_impl(id, None)))
    })
    .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// Change a download's speed limit while it runs. `bytesPerSec <= 0` means
/// unlimited. The limit is remembered and re-applied on resume. Returns true
/// if the id is known.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_sufyan_mdmbridge_NativeBridge_nativeSetSpeedLimit<'caller>(
    mut env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    id: jlong,
    bytes_per_sec: jlong,
) -> jboolean {
    env.with_env(|_env| -> Result<jboolean, JniError> {
        match get_entry(id) {
            None => {
                set_last_error(format!("unknown download id {id}"));
                Ok(jb(false))
            }
            Some(entry) => {
                let rate = if bytes_per_sec <= 0 {
                    None
                } else {
                    Some(bytes_per_sec as u64)
                };
                *lock(&entry.speed_limit) = rate;
                if let Some(dl) = lock(&entry.handle).as_ref() {
                    dl.set_speed_limit(rate);
                }
                Ok(jb(true))
            }
        }
    })
    .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// Core of `nativeWait`, split from the JNI wrapper so host tests can drive
/// it. Blocks until the download under `id` finishes, then returns its
/// outcome as JSON.
///
/// The handle is NOT taken while the download runs (Fix Round 1 — see the
/// crate docs): it stays in the entry so `snapshot_impl` keeps reporting
/// live progress and `nativeCancel` can reach the download. This loop only
/// peeks at the handle's state; once the state is terminal it takes the
/// handle and calls `wait()`, which by then returns at once with the
/// authoritative outcome. The outcome is stored on the entry, so
/// `snapshot_impl` can synthesise the final view and a repeated
/// `nativeWait` replays the same JSON.
fn wait_impl(id: jlong) -> String {
    let entry = match get_entry(id) {
        Some(e) => e,
        None => {
            let msg = format!("unknown download id {id}");
            set_last_error(msg.clone());
            return error_json(&msg);
        }
    };
    // A previous wait already finished this download: replay its outcome.
    if let Some(data) = lock(&entry.outcome).as_ref() {
        return outcome_json(data);
    }
    let mut my_run = entry.run.load(Ordering::Relaxed);
    // How long the handle slot may stay empty (another waiter finalising, or
    // a resume mid-swap) before this wait gives up, as the old code did at
    // once for a handle-less id.
    let mut empty_since: Option<std::time::Instant> = None;
    loop {
        // A resume installed a newer run while we were blocked: its outcome
        // is the one that matters now. Adopt the current run and keep
        // waiting on it; never store the stale run's outcome over it.
        let current_run = entry.run.load(Ordering::Relaxed);
        if current_run != my_run {
            my_run = current_run;
            if let Some(data) = lock(&entry.outcome).as_ref() {
                return outcome_json(data);
            }
        }
        enum Peek {
            Running,
            Terminal,
            Empty,
        }
        let peek = {
            let slot = lock(&entry.handle);
            match slot.as_ref() {
                Some(dl) => match dl.snapshot().state {
                    State::Done | State::Failed | State::Cancelled => Peek::Terminal,
                    _ => Peek::Running,
                },
                None => Peek::Empty,
            }
        };
        match peek {
            Peek::Running => {
                empty_since = None;
                std::thread::sleep(std::time::Duration::from_millis(200));
            }
            Peek::Empty => {
                // Another waiter took the handle and is finalising, or a
                // resume is mid-swap: the stored outcome (or a fresh handle)
                // appears within moments. Only a long-empty entry is the
                // old "nothing to wait for" case.
                if let Some(data) = lock(&entry.outcome).as_ref() {
                    return outcome_json(data);
                }
                let since = empty_since.get_or_insert_with(std::time::Instant::now);
                if since.elapsed() > std::time::Duration::from_secs(15) {
                    return error_json("nothing to wait for: no active download for this id");
                }
                std::thread::sleep(std::time::Duration::from_millis(200));
            }
            Peek::Terminal => {
                let handle = lock(&entry.handle).take();
                let dl = match handle {
                    Some(dl) => dl,
                    None => continue, // another waiter took it; loop into Empty
                };
                // A resume may have swapped in a fresh handle between the
                // peek and the take: only consume a handle that is really
                // finished. A still-running one goes back into its slot —
                // or, if a newer handle already took the slot, it belongs
                // to a superseded run and is retired like `resume_impl`
                // retires handles (cancel, then drop).
                let state = dl.snapshot().state;
                if !matches!(state, State::Done | State::Failed | State::Cancelled) {
                    let mut slot = lock(&entry.handle);
                    if slot.is_none() {
                        *slot = Some(dl);
                    } else {
                        drop(slot);
                        dl.cancel();
                        drop(dl);
                    }
                    std::thread::sleep(std::time::Duration::from_millis(200));
                    continue;
                }
                let data = match runtime().block_on(dl.wait()) {
                    Ok(outcome) => make_outcome(
                        true,
                        outcome.path.to_string_lossy().into_owned(),
                        outcome.size,
                        None,
                        outcome
                            .checksum_warning
                            .as_ref()
                            .map(|a| format!("{a:?}")),
                    ),
                    Err(e) => make_outcome(false, String::new(), 0, Some(e.to_string()), None),
                };
                // Store only if this run is still the entry's current run;
                // a resume that raced us owns the entry now, and the loop
                // adopts its run instead of clobbering it.
                if entry.run.load(Ordering::Relaxed) == my_run {
                    let json = outcome_json(&data);
                    *lock(&entry.outcome) = Some(data);
                    return json;
                }
                my_run = entry.run.load(Ordering::Relaxed);
            }
        }
    }
}

/// Block until the download finishes, then return its outcome as JSON:
/// `{"ok":true,"status":"done","path":...,"size":...,"checksumWarning":...}`
/// or `{"ok":false,"status":"error","error":...}`. MUST be called on a
/// background thread — it blocks the calling thread for the whole download.
/// The engine handle stays in its registry entry while the download runs
/// (so snapshots stay live); it is consumed only once the download is
/// finished, after which `nativeSnapshot` answers from the stored outcome
/// and calling `nativeWait` again returns the same JSON.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_sufyan_mdmbridge_NativeBridge_nativeWait<'caller>(
    mut env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    id: jlong,
) -> JString<'caller> {
    env.with_env(|env| -> Result<JString<'caller>, JniError> {
        JString::from_str(env, wait_impl(id))
    })
    .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// A quick look at a URL before downloading ("Download File Info"):
/// `{"ok":true,"finalUrl":...,"size":...,"fileName":...,"webPage":...}`, or
/// `{"ok":false,"error":...}`. Blocks on network I/O — call it on a
/// background thread.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_sufyan_mdmbridge_NativeBridge_nativeProbe<'caller>(
    mut env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    url: JString<'caller>,
    headers_json: JString<'caller>,
) -> JString<'caller> {
    env.with_env(|env| -> Result<JString<'caller>, JniError> {
        let url_s = url.try_to_string(env)?;
        let headers_s = headers_json.try_to_string(env)?;
        let json = probe_impl(&url_s, &headers_s);
        JString::from_str(env, json)
    })
    .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

fn probe_impl(url_s: &str, headers_json: &str) -> String {
    let url = match Url::parse(url_s) {
        Ok(u) => u,
        Err(e) => {
            let msg = format!("bad URL {url_s:?}: {e}");
            set_last_error(msg.clone());
            return error_json(&msg);
        }
    };
    let pairs = match parse_headers_json(headers_json) {
        Ok(p) => p,
        Err(e) => {
            set_last_error(e.clone());
            return error_json(&e);
        }
    };
    let headers = build_header_map(&pairs);
    let opts = Options::default();
    match runtime().block_on(mdm_engine::probe(url, headers, &opts)) {
        Ok(info) => serde_json::json!({
            "ok": true,
            "finalUrl": info.final_url.as_str(),
            "size": info.size,
            "fileName": info.file_name,
            "webPage": info.web_page,
        })
        .to_string(),
        Err(e) => {
            set_last_error(e.to_string());
            error_json(&e.to_string())
        }
    }
}

/// Extra export beyond the core surface, for the app's startup: hand the
/// Android application `Context` to rustls-platform-verifier so HTTPS
/// certificates are checked against the *system* trust store (the engine
/// also trusts the bundled Mozilla roots, but the platform verifier must be
/// initialised before it can work at all). Call once, before the first
/// download, with `applicationContext` (not an Activity). Returns true on
/// success; on failure HTTPS verification falls back to the engine's other
/// roots and `nativeLastError` says why init failed.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_sufyan_mdmbridge_NativeBridge_nativeInitTls<'caller>(
    mut env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    context: JObject<'caller>,
) -> jboolean {
    env.with_env(|env| -> Result<jboolean, JniError> {
        Ok(jb(init_tls_impl(env, context)))
    })
    .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

#[cfg(target_os = "android")]
fn init_tls_impl(env: &mut Env, context: JObject) -> bool {
    match rustls_platform_verifier::android::init_with_env(env, context) {
        Ok(()) => true,
        Err(e) => {
            set_last_error(format!("TLS platform-verifier init failed: {e}"));
            false
        }
    }
}

// ---------------------------------------------------------------------------
// Torrents — mdm-torrent (upstream's own torrent crate over librqbit)
//
// How this differs from the HTTP engine above (mirrors mdm-torrent's API,
// not the engine's):
// - One shared session (`Torrents`) holds every torrent, keyed by info
//   hash; the bridge maps its own ids onto hashes. The session persists
//   itself (librqbit JSON persistence + fastresume in its state dir), so a
//   torrent survives the process without the bridge re-adding it: after a
//   restart the hash is already in the session and `nativeTorrentStart`
//   just re-registers and resumes it.
// - Pause is a REAL pause here (`Torrents::pause`): the torrent stops but
//   keeps its place in the session; `Torrents::resume` continues it. There
//   is no cancel-equals-pause trick and no state file to manage.
// - `nativeTorrentCancel` therefore maps to `pause` (the app's Pause
//   button), exactly the user-visible meaning it has for HTTP downloads.
//   Removing a torrent from the app's list does not delete its data: the
//   session keeps it (paused, once cancelled) and its files stay on disk.
// - The session runs with `require_authorization = false` — the sanctioned
//   simple path upstream's own CLI and examples use. The desktop app's
//   grant model protects a desktop user's existing files from other
//   programs; here the app writes only inside its own app-private storage.
//   UPnP is off (a phone doesn't port-forward its router); listening, DHT,
//   LSD and uTP keep `Config::new`'s defaults.
// - The session's state dir is fixed by the first start in the process:
//   `<parent of destDir>/torrent-session` (the app always passes the same
//   downloads dir, so this is stable across restarts).
// ---------------------------------------------------------------------------

struct TorrentEntry {
    hash: String,
    name: String,
    /// Total bytes of all files, from the metadata (a snapshot's own total
    /// is the fallback's fallback).
    total: u64,
    /// Where the torrent's files live (`Meta::folder_in` of the dest dir).
    folder: PathBuf,
    /// The source as given (magnet link or .torrent path), for dedup.
    source: String,
}

static TORRENT_REGISTRY: OnceLock<Mutex<HashMap<u64, Arc<TorrentEntry>>>> = OnceLock::new();
static TORRENT_SESSION: Mutex<Option<Arc<mdm_torrent::Torrents>>> = Mutex::new(None);
static TORRENT_INIT: OnceLock<tokio::sync::Mutex<()>> = OnceLock::new();

fn torrent_registry() -> &'static Mutex<HashMap<u64, Arc<TorrentEntry>>> {
    TORRENT_REGISTRY.get_or_init(|| Mutex::new(HashMap::new()))
}

fn get_torrent_entry(id: jlong) -> Option<Arc<TorrentEntry>> {
    if id <= 0 {
        return None;
    }
    lock(torrent_registry()).get(&(id as u64)).cloned()
}

fn torrent_session_dir(dest_dir: &Path) -> PathBuf {
    match dest_dir.parent() {
        Some(p) => p.join("torrent-session"),
        None => dest_dir.join(".torrent-session"),
    }
}

/// The one torrent session of the process, started on first use.
async fn torrent_session(dest_dir: &Path) -> Result<Arc<mdm_torrent::Torrents>, String> {
    if let Some(s) = lock(&TORRENT_SESSION).clone() {
        return Ok(s);
    }
    let init = TORRENT_INIT.get_or_init(|| tokio::sync::Mutex::new(()));
    let _guard = init.lock().await;
    if let Some(s) = lock(&TORRENT_SESSION).clone() {
        return Ok(s);
    }
    let mut cfg = mdm_torrent::Config::new(torrent_session_dir(dest_dir));
    cfg.require_authorization = false;
    cfg.upnp = false;
    let t = mdm_torrent::Torrents::start(cfg)
        .await
        .map_err(|e| format!("torrent session failed to start: {e}"))?;
    let arc = Arc::new(t);
    *lock(&TORRENT_SESSION) = Some(arc.clone());
    Ok(arc)
}

fn torrent_start_impl(source_s: &str, dest_dir_s: &str) -> jlong {
    let dest_dir = PathBuf::from(dest_dir_s);
    if dest_dir.as_os_str().is_empty() {
        set_last_error("empty destination dir for torrent");
        return 0;
    }
    let src = match mdm_torrent::Source::magnet(source_s) {
        Some(m) => m,
        None => {
            // Not a magnet: a real filesystem path to a .torrent file (the
            // app copies SAF picks into its own storage first).
            let path = Path::new(source_s.trim());
            match mdm_torrent::read_file(path) {
                Ok(bytes) => mdm_torrent::Source::File(bytes),
                Err(e) => {
                    set_last_error(format!(
                        "torrent source is neither a magnet link nor a readable .torrent file ({path:?}): {e}"
                    ));
                    return 0;
                }
            }
        }
    };
    // Same source already known in this process: re-registering is enough —
    // make sure it is running and hand back its id (no metadata wait).
    let known = {
        let reg = lock(torrent_registry());
        reg.iter()
            .find(|(_, e)| e.source == source_s)
            .map(|(id, e)| (*id, e.hash.clone()))
    };
    match runtime().block_on(torrent_start_async(src, &dest_dir, known, source_s.to_string())) {
        Ok(id) => id,
        Err(e) => {
            set_last_error(e);
            0
        }
    }
}

async fn torrent_start_async(
    src: mdm_torrent::Source,
    dest_dir: &Path,
    known: Option<(u64, String)>,
    source_label: String,
) -> Result<jlong, String> {
    let session = torrent_session(dest_dir).await?;
    if let Some((id, hash)) = &known {
        if session.has(hash) {
            session
                .resume(hash)
                .await
                .map_err(|e| format!("torrent resume failed: {e}"))?;
            return Ok(*id as jlong);
        }
    }
    // Metadata first: the name/file list for the UI, the .torrent bytes to
    // add with, and the info hash for dedup. A .torrent file answers at
    // once; a magnet asks the swarm (trackers + DHT), which can take a
    // while — hence the generous wait. This call blocks its thread either
    // way; the app calls it on a background thread.
    let wait = match &src {
        mdm_torrent::Source::File(_) => std::time::Duration::from_secs(30),
        mdm_torrent::Source::Magnet(_) => std::time::Duration::from_secs(120),
    };
    let meta = session
        .metadata(&src, wait, None)
        .await
        .map_err(|e| format!("torrent metadata failed: {e}"))?;
    let hash = meta.info_hash.clone();
    // The same torrent under another source (magnet vs file): reuse its id.
    let existing = {
        let reg = lock(torrent_registry());
        reg.iter()
            .find(|(_, e)| e.hash == hash)
            .map(|(id, _)| *id)
    };
    if let Some(id) = existing {
        if session.has(&hash) {
            session
                .resume(&hash)
                .await
                .map_err(|e| format!("torrent resume failed: {e}"))?;
        }
        return Ok(id as jlong);
    }
    let folder = meta.folder_in(dest_dir);
    if !session.has(&hash) {
        session
            .add(&meta.torrent, &folder, None, meta.peers.clone(), false)
            .await
            .map_err(|e| format!("torrent add failed: {e}"))?;
    } else {
        // Restored by the session's own persistence at start: run it.
        session
            .resume(&hash)
            .await
            .map_err(|e| format!("torrent resume failed: {e}"))?;
    }
    let id = NEXT_ID.fetch_add(1, Ordering::Relaxed);
    let entry = Arc::new(TorrentEntry {
        hash,
        name: meta.name.clone(),
        total: meta.total(),
        folder,
        source: source_label,
    });
    lock(torrent_registry()).insert(id, entry);
    Ok(id as jlong)
}

fn torrent_phase_name(phase: mdm_torrent::Phase) -> &'static str {
    match phase {
        mdm_torrent::Phase::Checking => "checking",
        mdm_torrent::Phase::Downloading => "downloading",
        mdm_torrent::Phase::Finished => "done",
        mdm_torrent::Phase::Paused => "paused",
        mdm_torrent::Phase::Error => "failed",
    }
}

fn torrent_snapshot_impl(id: jlong) -> String {
    let entry = match get_torrent_entry(id) {
        Some(e) => e,
        None => {
            let msg = format!("unknown torrent id {id}");
            set_last_error(msg.clone());
            return error_json(&msg);
        }
    };
    let session = match lock(&TORRENT_SESSION).clone() {
        Some(s) => s,
        None => return error_json("torrent session not started"),
    };
    // `seen` never waits (the watch thread's last reading); `stats` is the
    // fallback right after an add, before the first reading lands.
    let stats = session
        .seen(&entry.hash)
        .or_else(|| session.stats(&entry.hash).ok());
    match stats {
        Some(s) => serde_json::json!({
            "ok": true,
            "kind": "torrent",
            "state": torrent_phase_name(s.phase),
            "name": entry.name,
            "hash": entry.hash,
            "file": entry.folder.to_string_lossy(),
            "size": if s.total > 0 { s.total } else { entry.total },
            "downloaded": s.done,
            "uploaded": s.uploaded,
            "speed": s.down_speed as u64,
            "upSpeed": s.up_speed as u64,
            "peersLive": s.peers_live,
            "peersSeen": s.peers_seen,
            "checked": s.checked,
            "error": s.error,
        })
        .to_string(),
        None => error_json("torrent not in session"),
    }
}

fn torrent_pause_impl(id: jlong) -> bool {
    let entry = match get_torrent_entry(id) {
        Some(e) => e,
        None => {
            set_last_error(format!("unknown torrent id {id}"));
            return false;
        }
    };
    let session = match lock(&TORRENT_SESSION).clone() {
        Some(s) => s,
        None => {
            set_last_error("torrent session not started");
            return false;
        }
    };
    match runtime().block_on(session.pause(&entry.hash)) {
        Ok(()) => true,
        Err(e) => {
            set_last_error(format!("torrent pause failed: {e}"));
            false
        }
    }
}

fn torrent_resume_impl(id: jlong) -> bool {
    let entry = match get_torrent_entry(id) {
        Some(e) => e,
        None => {
            set_last_error(format!("unknown torrent id {id}"));
            return false;
        }
    };
    let session = match lock(&TORRENT_SESSION).clone() {
        Some(s) => s,
        None => {
            set_last_error("torrent session not started");
            return false;
        }
    };
    match runtime().block_on(session.resume(&entry.hash)) {
        Ok(()) => true,
        Err(e) => {
            set_last_error(format!("torrent resume failed: {e}"));
            false
        }
    }
}

/// Start (or re-register and resume) a torrent. `source` is a magnet link
/// or a real filesystem path to a `.torrent` file; `destDir` is the folder
/// downloads land in (a multi-file torrent gets its own subfolder there,
/// named after it). Returns the torrent's bridge id (> 0), or 0 on error —
/// read `nativeLastError` for why. BLOCKS: a magnet's metadata comes from
/// the swarm and can take up to ~2 minutes — call on a background thread.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_sufyan_mdmbridge_NativeBridge_nativeTorrentStart<'caller>(
    mut env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    source: JString<'caller>,
    dest_dir: JString<'caller>,
) -> jlong {
    env.with_env(|env| -> Result<jlong, JniError> {
        let source = source.try_to_string(env)?;
        let dest = dest_dir.try_to_string(env)?;
        Ok(torrent_start_impl(&source, &dest))
    })
    .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// A torrent's progress as JSON: `ok, kind:"torrent", state` (checking /
/// downloading / done / paused / failed), `name, hash, file` (its folder),
/// `size, downloaded, uploaded, speed` (down, bytes/s), `upSpeed`,
/// `peersLive, peersSeen, checked, error`. mdm-torrent exposes live/seen
/// peer counts but no separate seed count, so none is reported.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_sufyan_mdmbridge_NativeBridge_nativeTorrentSnapshot<'caller>(
    mut env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    id: jlong,
) -> JString<'caller> {
    env.with_env(|env| -> Result<JString<'caller>, JniError> {
        JString::from_str(env, torrent_snapshot_impl(id))
    })
    .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// Pause a torrent (mdm-torrent's real pause: it stops in the session, its
/// data and resume state kept; `nativeTorrentResume` continues it). Despite
/// the name — kept parallel to `nativeCancel` — nothing is thrown away.
/// Returns true if the id is known and the pause was accepted.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_sufyan_mdmbridge_NativeBridge_nativeTorrentCancel<'caller>(
    mut env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    id: jlong,
) -> jboolean {
    env.with_env(|_env| -> Result<jboolean, JniError> {
        Ok(jb(torrent_pause_impl(id)))
    })
    .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// Resume a paused torrent in the session. Returns false (with
/// `nativeLastError` set) for an unknown id or a torrent the session lost.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_sufyan_mdmbridge_NativeBridge_nativeTorrentResume<'caller>(
    mut env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    id: jlong,
) -> jboolean {
    env.with_env(|_env| -> Result<jboolean, JniError> {
        Ok(jb(torrent_resume_impl(id)))
    })
    .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

#[cfg(not(target_os = "android"))]
fn init_tls_impl(_env: &mut Env, _context: JObject) -> bool {
    set_last_error("TLS platform-verifier init is Android-only");
    false
}

// ---------------------------------------------------------------------------
// Host tests — `cargo test` (no Android target). These drive the same
// *_impl functions the JNI wrappers call, including the Fix Round 1
// regression: snapshots taken WHILE a wait is blocked on a live download
// must report real progress (they used to answer
// {"ok":false,"error":"no active download for this id"} for the whole
// transfer, because nativeWait had taken the handle out of its entry).
// ---------------------------------------------------------------------------

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::{Read, Write};
    use std::net::TcpListener;

    /// The keys the Kotlin poller reads (`DownloadManager.pollSnapshot`:
    /// `ok`, `downloaded`, `size`, `speed`, `state`, `error`, plus the
    /// `connections` array and `maxConnections`) must all be present with
    /// live values in a mid-download snapshot.
    #[test]
    fn snapshot_json_carries_the_pollers_keys() {
        let snap = Snapshot {
            state: State::Downloading,
            url: Url::parse("https://example.com/file.bin").unwrap(),
            file: Some(PathBuf::from("/tmp/file.bin")),
            size: Some(10_000_000),
            downloaded: 2_500_000,
            resumable: Some(true),
            segments: vec![mdm_engine::download::SegmentView {
                start: 0,
                cursor: 2_500_000,
                end: 10_000_000,
            }],
            connections: vec![
                mdm_engine::download::ConnView {
                    id: 0,
                    downloaded: 1_500_000,
                    status: ConnStatus::Receiving,
                    speed: 300_000,
                },
                mdm_engine::download::ConnView {
                    id: 1,
                    downloaded: 1_000_000,
                    status: ConnStatus::Receiving,
                    speed: 200_000,
                },
            ],
            error: None,
            failure: None,
            events: vec![],
            at_service: None,
            server: None,
            finishing: None,
            kept: None,
            checksum_warning: None,
        };
        let json = snapshot_json(&snap, Some(8));
        let v: serde_json::Value = serde_json::from_str(&json).unwrap();
        assert_eq!(v["ok"], serde_json::json!(true));
        assert_eq!(v["state"], "downloading");
        assert_eq!(v["downloaded"], 2_500_000);
        assert_eq!(v["size"], 10_000_000);
        // speed is the sum of the per-connection speeds.
        assert_eq!(v["speed"], 500_000);
        assert_eq!(v["maxConnections"], 8);
        let conns = v["connections"].as_array().unwrap();
        assert_eq!(conns.len(), 2);
        assert_eq!(conns[0]["downloaded"], 1_500_000);
        assert_eq!(conns[0]["speed"], 300_000);
        assert_eq!(conns[0]["status"], "receiving");
    }

    /// A throttled HTTP/1.1 server with Range support on 127.0.0.1, so a
    /// multi-megabyte download stays in flight long enough to poll.
    /// Each connection is throttled independently, like a real server.
    fn throttled_server(payload_len: usize, chunk: usize, pause: std::time::Duration) -> String {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let port = listener.local_addr().unwrap().port();
        let payload: Arc<Vec<u8>> =
            Arc::new((0..payload_len).map(|i| (i % 251) as u8).collect());
        std::thread::spawn(move || {
            for stream in listener.incoming() {
                let Ok(stream) = stream else { continue };
                let payload = Arc::clone(&payload);
                std::thread::spawn(move || serve_conn(stream, payload, chunk, pause));
            }
        });
        format!("http://127.0.0.1:{port}/file.bin")
    }

    fn serve_conn(
        mut stream: std::net::TcpStream,
        payload: Arc<Vec<u8>>,
        chunk: usize,
        pause: std::time::Duration,
    ) {
        let mut buf = Vec::new();
        let mut byte = [0u8; 1];
        while !buf.ends_with(b"\r\n\r\n") {
            match stream.read(&mut byte) {
                Ok(0) => return,
                Ok(_) => buf.push(byte[0]),
                Err(_) => return,
            }
            if buf.len() > 64 * 1024 {
                return;
            }
        }
        let req = String::from_utf8_lossy(&buf).into_owned();
        let total = payload.len() as u64;
        if req.starts_with("HEAD") {
            let head = format!(
                "HTTP/1.1 200 OK\r\nContent-Length: {total}\r\nAccept-Ranges: bytes\r\nConnection: close\r\n\r\n"
            );
            let _ = stream.write_all(head.as_bytes());
            return;
        }
        let mut start = 0u64;
        let mut end = total.saturating_sub(1);
        let mut status = "200 OK";
        let mut content_range = String::new();
        for line in req.lines() {
            if line.to_ascii_lowercase().starts_with("range:") {
                if let Some(spec) = line.split('=').nth(1) {
                    let mut parts = spec.trim().splitn(2, '-');
                    if let Ok(s) = parts.next().unwrap_or("").trim().parse::<u64>() {
                        start = s.min(total - 1);
                    }
                    if let Ok(e) = parts.next().unwrap_or("").trim().parse::<u64>() {
                        end = e.min(total - 1);
                    }
                    status = "206 Partial Content";
                    content_range =
                        format!("Content-Range: bytes {start}-{end}/{total}\r\n");
                }
            }
        }
        if end < start {
            end = start;
        }
        let len = end - start + 1;
        let head = format!(
            "HTTP/1.1 {status}\r\nContent-Length: {len}\r\nAccept-Ranges: bytes\r\n{content_range}Connection: close\r\n\r\n"
        );
        if stream.write_all(head.as_bytes()).is_err() {
            return;
        }
        let body = &payload[start as usize..=end as usize];
        for part in body.chunks(chunk) {
            if stream.write_all(part).is_err() {
                return;
            }
            let _ = stream.flush();
            std::thread::sleep(pause);
        }
    }

    /// The regression test for the 0/0 bug: start a real download through
    /// the bridge, block in `wait_impl` on another thread (exactly what
    /// the app does at start), and poll `snapshot_impl` meanwhile — the
    /// app polls it once a second. Mid-download snapshots must be
    /// `ok:true` with growing `downloaded` and the real `size`.
    #[test]
    fn progress_is_live_while_wait_is_blocked() {
        let dir = std::env::temp_dir().join(format!(
            "mdm-bridge-test-{}-{}",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_millis()
        ));
        std::fs::create_dir_all(&dir).unwrap();
        let dest = dir.join("file.bin");
        let payload_len = 12 * 1024 * 1024usize;
        // ~16 KiB every 40 ms per connection ≈ 400 KB/s per connection:
        // slow enough to poll mid-flight even with several connections.
        let url = throttled_server(payload_len, 16 * 1024, std::time::Duration::from_millis(40));
        let id = start_impl(&url, dest.to_str().unwrap(), "");
        assert!(id > 0, "start failed: {}", lock(&LAST_ERROR).clone());

        // The app calls nativeWait immediately; it must not starve snapshots.
        let wait_thread = std::thread::spawn(move || wait_impl(id));

        let mut saw_live_progress = false;
        let mut last_downloaded = 0u64;
        let mut sample_json = String::new();
        let deadline = std::time::Instant::now() + std::time::Duration::from_secs(90);
        while std::time::Instant::now() < deadline {
            let raw = snapshot_impl(id);
            let v: serde_json::Value = serde_json::from_str(&raw).unwrap();
            assert_eq!(
                v["ok"],
                serde_json::json!(true),
                "snapshot during download must be ok, got: {raw}"
            );
            let downloaded = v["downloaded"].as_u64().unwrap();
            if v["state"] == "downloading" && downloaded > 0 {
                assert_eq!(v["size"].as_u64(), Some(payload_len as u64));
                assert!(
                    downloaded >= last_downloaded,
                    "downloaded went backwards: {downloaded} < {last_downloaded}"
                );
                last_downloaded = downloaded;
                saw_live_progress = true;
                sample_json = raw;
            }
            if v["state"] == "done" {
                break;
            }
            std::thread::sleep(std::time::Duration::from_millis(150));
        }
        assert!(
            saw_live_progress,
            "never saw a live mid-download snapshot (the 0/0 bug)"
        );
        // Kept for the result write-up: a real mid-download snapshot.
        println!("MID-DOWNLOAD-SNAPSHOT: {sample_json}");

        let outcome = wait_thread.join().unwrap();
        let ov: serde_json::Value = serde_json::from_str(&outcome).unwrap();
        assert_eq!(ov["ok"], serde_json::json!(true), "wait outcome: {outcome}");
        assert_eq!(ov["status"], "done");
        assert_eq!(ov["size"].as_u64(), Some(payload_len as u64));

        // After the wait, snapshots synthesise the final view.
        let raw = snapshot_impl(id);
        let v: serde_json::Value = serde_json::from_str(&raw).unwrap();
        assert_eq!(v["state"], "done");
        assert_eq!(v["downloaded"].as_u64(), Some(payload_len as u64));
        assert_eq!(v["size"].as_u64(), Some(payload_len as u64));
        assert_eq!(
            std::fs::metadata(&dest).unwrap().len(),
            payload_len as u64,
            "the downloaded file must be complete on disk"
        );
        let _ = std::fs::remove_dir_all(&dir);
    }
}
