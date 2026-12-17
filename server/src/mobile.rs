//! What the phone app downloads and pushes: the chart files it can keep on the phone, USGS
//! satellite tiles (cached here, so the phone can fetch a chosen area), and the breadcrumb
//! tracks (GPX) it saves to the server.

use crate::auth::{user_dir, CurrentUser};
use crate::{ApiError, ApiResult, AppState};
use axum::{
    extract::{DefaultBodyLimit, Path, State},
    http::{header, StatusCode},
    response::{IntoResponse, Response},
    routing::{get, put},
    Json, Router,
};
use serde_json::{json, Value};
use std::{sync::Arc, time::SystemTime};

/// The files that make up the chart map; the phone can keep a copy to use with no signal.
const CHART_FILES: &[(&str, &str)] =
    &[("aero.pmtiles", "Airports, navaids, airways"), ("airspace.pmtiles", "Airspace"), ("obstacles.pmtiles", "Obstacles")];

/// USGS National Map imagery: US government work, free to use and to keep a copy of
/// (Google's and Esri's imagery terms forbid saving tiles for offline use).
const SAT_URL: &str = "https://basemap.nationalmap.gov/arcgis/rest/services/USGSImageryOnly/MapServer/tile";
pub const SAT_MAX_ZOOM: u32 = 16;

pub fn routes() -> Router<Arc<AppState>> {
    Router::new()
        .route("/mobile/manifest", get(manifest))
        .route("/sat/{z}/{x}/{y}", get(sat_tile))
        .route("/points", get(list_points))
        .route("/points/sync", axum::routing::post(sync_points))
        .route("/mobile/sections", get(sections))
        .route("/mobile/section/{id}", get(section))
        .route("/mobile/dl-style", axum::routing::post(save_style))
        .route("/mobile/dl-style/{id}", get(get_style))
        .route("/tracks", get(list_tracks))
        .route("/tracks/{id}", put(save_track).get(get_track).delete(delete_track).layer(DefaultBodyLimit::max(32 * 1024 * 1024)))
}

fn mtime_ms(m: &std::fs::Metadata) -> u64 {
    m.modified().ok().and_then(|t| t.duration_since(SystemTime::UNIX_EPOCH).ok()).map(|d| d.as_millis() as u64).unwrap_or(0)
}

/// The chart files on this server: size and when they last changed, so the phone knows when its copy is old.
async fn manifest(State(s): State<Arc<AppState>>) -> Json<Value> {
    let mut files = Vec::new();
    for (name, label) in CHART_FILES {
        if let Ok(m) = std::fs::metadata(s.cfg.tiles_dir.join(name)) {
            files.push(json!({"name": name, "label": label, "size": m.len(), "modified": mtime_ms(&m), "url": format!("/tiles/{name}")}));
        }
    }
    let cycle = std::fs::read_to_string(s.cfg.build_dir.join("manifest.json")).ok().and_then(|t| serde_json::from_str::<Value>(&t).ok()).unwrap_or(Value::Null);
    Json(json!({"files": files, "data": cycle, "satMaxZoom": SAT_MAX_ZOOM}))
}

/// One satellite tile, from the disk cache or fetched from USGS and kept.
async fn sat_tile(State(s): State<Arc<AppState>>, Path((z, x, y)): Path<(u32, u32, String)>) -> ApiResult<Response> {
    let y: u32 = y.trim_end_matches(".jpg").trim_end_matches(".jpeg").parse().map_err(|_| ApiError::status(StatusCode::BAD_REQUEST, "bad tile"))?;
    if z > SAT_MAX_ZOOM || x >= (1 << z) || y >= (1 << z) {
        return Err(ApiError::status(StatusCode::NOT_FOUND, "no imagery at that zoom"));
    }
    let path = s.cfg.cache_dir.join("sat").join(z.to_string()).join(x.to_string()).join(format!("{y}.jpg"));
    let bytes = match tokio::fs::read(&path).await {
        Ok(b) => b,
        Err(_) => {
            let url = format!("{SAT_URL}/{z}/{y}/{x}");
            let r = s.cache.http().get(&url).send().await?.error_for_status()?;
            let b = r.bytes().await?.to_vec();
            // USGS answers a small placeholder image where it has no imagery; don't keep those
            if b.len() > 1200 {
                if let Some(d) = path.parent() {
                    let _ = tokio::fs::create_dir_all(d).await;
                }
                let _ = tokio::fs::write(&path, &b).await;
            }
            b
        }
    };
    Ok(([(header::CONTENT_TYPE, "image/jpeg"), (header::CACHE_CONTROL, "public, max-age=2592000")], bytes).into_response())
}

// ---- the owner's own waypoints and landing strips, kept the same on the phone and the web
// Each point is a JSON object with an `id`, an `updatedAt` (ms) and, once removed, `deleted: true`
// (kept for a while so a removal reaches the other devices). A sync sends what one device has and
// gets back the merge: for each id, whichever copy was changed last.

static POINTS_LOCK: tokio::sync::Mutex<()> = tokio::sync::Mutex::const_new(());
const TOMBSTONE_MS: i64 = 30 * 86_400_000;

fn points_file(s: &AppState, user: &str) -> std::path::PathBuf {
    user_dir(s, user).join("points.json")
}

fn read_points(s: &AppState, user: &str) -> Vec<Value> {
    std::fs::read(points_file(s, user)).ok().and_then(|b| serde_json::from_slice::<Vec<Value>>(&b).ok()).unwrap_or_default()
}

/// The merge of two lists of points, newest change per id, with old removals dropped.
fn merge_points(mine: Vec<Value>, theirs: Vec<Value>, now: i64) -> Vec<Value> {
    let mut by: std::collections::BTreeMap<String, Value> = Default::default();
    for p in mine.into_iter().chain(theirs) {
        let Some(id) = p["id"].as_str().filter(|i| valid_id(i)).map(str::to_string) else { continue };
        let at = |v: &Value| v["updatedAt"].as_i64().unwrap_or(0);
        if by.get(&id).map_or(true, |old| at(&p) > at(old)) {
            by.insert(id, p);
        }
    }
    by.into_values().filter(|p| !(p["deleted"].as_bool().unwrap_or(false) && now - p["updatedAt"].as_i64().unwrap_or(0) > TOMBSTONE_MS)).collect()
}

async fn list_points(State(s): State<Arc<AppState>>, CurrentUser(u): CurrentUser) -> Json<Value> {
    Json(Value::Array(read_points(&s, &u)))
}

async fn sync_points(State(s): State<Arc<AppState>>, CurrentUser(u): CurrentUser, Json(body): Json<Value>) -> ApiResult<Json<Value>> {
    let sent: Vec<Value> = body["points"].as_array().cloned().unwrap_or_default();
    if sent.len() > 5000 {
        return Err(ApiError::status(StatusCode::BAD_REQUEST, "too many points"));
    }
    let _g = POINTS_LOCK.lock().await;
    let now = std::time::SystemTime::now().duration_since(SystemTime::UNIX_EPOCH).map(|d| d.as_millis() as i64).unwrap_or(0);
    let merged = merge_points(read_points(&s, &u), sent, now);
    let f = points_file(&s, &u);
    if let Some(d) = f.parent() {
        tokio::fs::create_dir_all(d).await?;
    }
    let tmp = f.with_extension("json.tmp");
    tokio::fs::write(&tmp, serde_json::to_vec(&merged)?).await?;
    tokio::fs::rename(&tmp, &f).await?;
    Ok(Json(Value::Array(merged)))
}

// ---- sections: the US cut into boxes of 2 degrees of latitude by 4 of longitude (about 120 x 180 NM)
// A section is one download of everything for that box: the base map, and every airport's FAA
// diagram and procedures.

const SEC_LAT: f64 = 2.0;
const SEC_LON: f64 = 4.0;

fn sec_id(south: i32, west: i32) -> String {
    format!("{}{:02}{}{:03}", if south >= 0 { 'N' } else { 'S' }, south.abs(), if west >= 0 { 'E' } else { 'W' }, west.abs())
}

fn sec_parse(id: &str) -> Option<(i32, i32)> {
    let b = id.as_bytes();
    if b.len() != 7 || !id.is_ascii() {
        return None;
    }
    let sn = match b[0] { b'N' => 1, b'S' => -1, _ => return None };
    let ew = match b[3] { b'E' => 1, b'W' => -1, _ => return None };
    Some((sn * id[1..3].parse::<i32>().ok()?, ew * id[4..7].parse::<i32>().ok()?))
}

fn cell_of(lat: f64, lon: f64) -> (i32, i32) {
    (((lat / SEC_LAT).floor() * SEC_LAT) as i32, ((lon / SEC_LON).floor() * SEC_LON) as i32)
}

fn sec_box(id: &str, south: i32, west: i32, n: usize, name: &str) -> Value {
    json!({"id": id, "name": name, "south": south, "west": west, "north": south as f64 + SEC_LAT, "east": west as f64 + SEC_LON, "airports": n})
}

/// Every section that has an airport in it, named for its most important airport.
async fn sections(State(s): State<Arc<AppState>>) -> ApiResult<Json<Value>> {
    let rows = s.data()?.db.airports_compact()?;
    let mut by: std::collections::BTreeMap<(i32, i32), (usize, String)> = Default::default();
    for r in &rows {
        let (Some(la), Some(lo)) = (r[5].as_f64(), r[6].as_f64()) else { continue };
        let e = by.entry(cell_of(la, lo)).or_insert((0, format!("{}, {}", r[3].as_str().unwrap_or(""), r[4].as_str().unwrap_or(""))));
        e.0 += 1;
    }
    let list: Vec<Value> = by.into_iter().map(|((sl, wl), (n, name))| sec_box(&sec_id(sl, wl), sl, wl, n, &name)).collect();
    Ok(Json(json!({"sections": list})))
}

#[derive(serde::Deserialize)]
struct SecQ {
    #[serde(default)]
    iap: Option<u8>,
}

/// What one section holds: the edition and, for each airport, its procedures to download.
async fn section(State(s): State<Arc<AppState>>, Path(id): Path<String>, axum::extract::Query(q): axum::extract::Query<SecQ>) -> ApiResult<Json<Value>> {
    let (south, west) = sec_parse(&id).ok_or_else(|| ApiError::status(StatusCode::BAD_REQUEST, "bad section"))?;
    let rows = s.data()?.db.airports_compact()?;
    let ids: Vec<(String, String)> = rows
        .iter()
        .filter(|r| matches!((r[5].as_f64(), r[6].as_f64()), (Some(la), Some(lo)) if cell_of(la, lo) == (south, west)))
        .map(|r| (r[0].as_str().unwrap_or("").to_string(), r[1].as_str().unwrap_or("").to_string()))
        .collect();
    let (cycle, list) = crate::plates::for_airports(&s, &ids, q.iap.unwrap_or(1) != 0)
        .await
        .map_err(|e| ApiError::status(StatusCode::BAD_GATEWAY, &format!("plates: {e}")))?;
    let mut pdfs = std::collections::HashSet::new();
    for (_, l) in &list {
        for p in l {
            pdfs.insert(p.pdf.clone());
        }
    }
    let airports: Vec<Value> = list.into_iter().map(|(id, plates)| json!({"id": id, "plates": plates})).collect();
    let mut o = sec_box(&id, south, west, ids.len(), "");
    o["cycle"] = json!(cycle);
    o["files"] = json!(pdfs.len());
    o["list"] = json!(airports);
    o["ids"] = json!(ids.iter().map(|(shown, _)| shown).collect::<Vec<_>>());
    Ok(Json(o))
}

// ---- styles for area downloads ---------------------------------------------------------
// MapLibre's offline downloader only reads a style from a web address, so the phone parks the
// style it wants followed here and gets back the address.

fn style_dir(s: &AppState) -> std::path::PathBuf {
    s.cfg.cache_dir.join("dl-style")
}

fn style_id(b: &[u8]) -> String {
    let mut h: u64 = 0xcbf29ce484222325;
    for x in b {
        h = (h ^ *x as u64).wrapping_mul(0x100000001b3);
    }
    format!("{h:016x}")
}

async fn save_style(State(s): State<Arc<AppState>>, Json(style): Json<Value>) -> ApiResult<Json<Value>> {
    if !style["layers"].is_array() || !style["sources"].is_object() {
        return Err(ApiError::status(StatusCode::BAD_REQUEST, "that isn't a map style"));
    }
    let bytes = serde_json::to_vec(&style)?;
    let id = style_id(&bytes);
    let d = style_dir(&s);
    tokio::fs::create_dir_all(&d).await?;
    tokio::fs::write(d.join(format!("{id}.json")), &bytes).await?;
    Ok(Json(json!({"id": id, "path": format!("/api/mobile/dl-style/{id}")})))
}

async fn get_style(State(s): State<Arc<AppState>>, Path(id): Path<String>) -> ApiResult<Response> {
    let id = id.trim_end_matches(".json").to_string();
    if id.len() != 16 || !id.bytes().all(|b| b.is_ascii_hexdigit()) {
        return Err(ApiError::status(StatusCode::BAD_REQUEST, "bad id"));
    }
    let b = tokio::fs::read(style_dir(&s).join(format!("{id}.json"))).await.map_err(|_| ApiError::status(StatusCode::NOT_FOUND, "no such style"))?;
    Ok(([(header::CONTENT_TYPE, "application/json")], b).into_response())
}

// ---- breadcrumb tracks --------------------------------------------------------------

fn valid_id(id: &str) -> bool {
    !id.is_empty() && id.len() <= 64 && id.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
}

fn dir(s: &AppState, user: &str) -> std::path::PathBuf {
    user_dir(s, user).join("tracks")
}

/// Saved tracks, newest first: {id, name, startedAt, points, distanceNm, bytes}.
async fn list_tracks(State(s): State<Arc<AppState>>, CurrentUser(u): CurrentUser) -> Json<Value> {
    let mut out: Vec<Value> = Vec::new();
    if let Ok(rd) = std::fs::read_dir(dir(&s, &u)) {
        for e in rd.flatten() {
            let p = e.path();
            if p.extension().and_then(|x| x.to_str()) == Some("json") {
                if let Some(v) = std::fs::read(&p).ok().and_then(|b| serde_json::from_slice::<Value>(&b).ok()) {
                    out.push(v);
                }
            }
        }
    }
    out.sort_by_key(|v| std::cmp::Reverse(v["startedAt"].as_i64().unwrap_or(0)));
    Json(Value::Array(out))
}

/// Save a track the phone recorded: {id, name, startedAt, points, distanceNm, gpx}. The same id replaces it.
async fn save_track(State(s): State<Arc<AppState>>, CurrentUser(u): CurrentUser, Path(id): Path<String>, Json(t): Json<Value>) -> ApiResult<Json<Value>> {
    let gpx = t["gpx"].as_str().unwrap_or("");
    if !valid_id(&id) || t["id"].as_str() != Some(id.as_str()) {
        return Err(ApiError::status(StatusCode::BAD_REQUEST, "the track's id doesn't match"));
    }
    if !gpx.contains("<gpx") || !gpx.contains("<trkpt") {
        return Err(ApiError::status(StatusCode::BAD_REQUEST, "that isn't a GPX track"));
    }
    let name: String = t["name"].as_str().unwrap_or("Track").chars().take(120).collect();
    let meta = json!({
        "id": id, "name": name, "startedAt": t["startedAt"].as_i64().unwrap_or(0),
        "points": t["points"].as_i64().unwrap_or(0), "distanceNm": t["distanceNm"].as_f64().unwrap_or(0.0), "bytes": gpx.len(),
    });
    let d = dir(&s, &u);
    tokio::fs::create_dir_all(&d).await?;
    tokio::fs::write(d.join(format!("{id}.gpx.tmp")), gpx).await?;
    tokio::fs::rename(d.join(format!("{id}.gpx.tmp")), d.join(format!("{id}.gpx"))).await?;
    tokio::fs::write(d.join(format!("{id}.json")), serde_json::to_vec(&meta)?).await?;
    Ok(Json(json!({"ok": true})))
}

async fn get_track(State(s): State<Arc<AppState>>, CurrentUser(u): CurrentUser, Path(id): Path<String>) -> ApiResult<Response> {
    if !valid_id(&id) {
        return Err(ApiError::status(StatusCode::BAD_REQUEST, "bad id"));
    }
    let b = tokio::fs::read(dir(&s, &u).join(format!("{id}.gpx"))).await.map_err(|_| ApiError::status(StatusCode::NOT_FOUND, "no such track"))?;
    Ok(([(header::CONTENT_TYPE, "application/gpx+xml")], b).into_response())
}

async fn delete_track(State(s): State<Arc<AppState>>, CurrentUser(u): CurrentUser, Path(id): Path<String>) -> ApiResult<Json<Value>> {
    if !valid_id(&id) {
        return Err(ApiError::status(StatusCode::BAD_REQUEST, "bad id"));
    }
    let d = dir(&s, &u);
    let _ = tokio::fs::remove_file(d.join(format!("{id}.gpx"))).await;
    let _ = tokio::fs::remove_file(d.join(format!("{id}.json"))).await;
    Ok(Json(json!({"ok": true})))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn points_merge_by_newest_change() {
        let a = vec![json!({"id": "u-1", "name": "old", "updatedAt": 10}), json!({"id": "u-2", "updatedAt": 5})];
        let b = vec![json!({"id": "u-1", "name": "new", "updatedAt": 20}), json!({"id": "u-3", "updatedAt": 1, "deleted": true}), json!({"id": "../x", "updatedAt": 1})];
        let m = merge_points(a, b, 100);
        assert_eq!(m.len(), 3);
        assert_eq!(m.iter().find(|p| p["id"] == "u-1").unwrap()["name"], "new");
        // a removal older than the keep time is forgotten
        assert_eq!(merge_points(vec![json!({"id": "u-3", "updatedAt": 1, "deleted": true})], vec![], 40 * 86_400_000).len(), 0);
    }

    #[test]
    fn sections_round_trip() {
        assert_eq!(cell_of(32.65, -114.6), (32, -116));
        assert_eq!(sec_id(32, -116), "N32W116");
        assert_eq!(sec_parse("N32W116"), Some((32, -116)));
        assert_eq!(sec_parse("S05E010"), Some((-5, 10)));
        assert_eq!(sec_parse("../etc"), None);
    }

    #[test]
    fn track_ids_are_plain() {
        assert!(valid_id("t-1765800000000"));
        assert!(!valid_id("../x") && !valid_id("") && !valid_id("a/b"));
    }
}
