//! Terminal procedures (approach plates, airport diagrams, departures, arrivals) from the FAA
//! d-TPP, for the phone app. The current edition comes from the FAA's chart API, the list of
//! procedures from the cycle's metafile (cached on disk, read once per cycle), and each PDF is
//! fetched from aeronav.faa.gov the first time anyone asks for it and kept in the cache folder.

use crate::{ApiError, ApiResult, AppState};
use axum::{
    extract::{Path, State},
    http::{header, StatusCode},
    response::{IntoResponse, Response},
    routing::get,
    Json, Router,
};
use serde::Serialize;
use serde_json::{json, Value};
use std::{
    collections::HashMap,
    sync::{Arc, LazyLock},
    time::{Duration, Instant},
};
use tokio::sync::Mutex;

type S = State<Arc<AppState>>;

pub fn routes() -> Router<Arc<AppState>> {
    Router::new().route("/plates/{apt}", get(list)).route("/plates/{cycle}/{pdf}", get(pdf))
}

#[derive(Clone, Serialize)]
pub struct Plate {
    /// IAP, APD (airport diagram), DP, STAR, MIN, HOT, LAH, ODP
    pub code: String,
    pub name: String,
    pub pdf: String,
}

struct Index {
    cycle: String,
    /// by FAA id and by ICAO id
    by_apt: HashMap<String, Arc<Vec<Plate>>>,
}

static HTTP: LazyLock<reqwest::Client> = LazyLock::new(|| {
    reqwest::Client::builder().timeout(Duration::from_secs(120)).user_agent("flightplan-server").build().expect("http client")
});
/// The index and when the edition was last checked (twice a day).
static INDEX: LazyLock<Mutex<Option<(Instant, Arc<Index>)>>> = LazyLock::new(|| Mutex::new(None));

/// "2612": two-digit year and the edition number, from the FAA's chart info API.
async fn current_cycle() -> anyhow::Result<String> {
    let xml = HTTP.get("https://external-api.faa.gov/apra/dtpp/info?edition=current").send().await?.error_for_status()?.text().await?;
    let date = between(&xml, "<editionDate>", "</editionDate>").ok_or_else(|| anyhow::anyhow!("no edition date"))?;
    let num: u32 = between(&xml, "<editionNumber>", "</editionNumber>").ok_or_else(|| anyhow::anyhow!("no edition number"))?.trim().parse()?;
    let year = date.trim().rsplit('/').next().unwrap_or("").to_string();
    anyhow::ensure!(year.len() == 4, "odd edition date {date}");
    Ok(format!("{}{:02}", &year[2..], num))
}

fn between<'a>(s: &'a str, a: &str, b: &str) -> Option<&'a str> {
    let i = s.find(a)? + a.len();
    let j = s[i..].find(b)? + i;
    Some(&s[i..j])
}

fn attr<'a>(tag: &'a str, name: &str) -> Option<&'a str> {
    between(tag, &format!("{name}=\""), "\"")
}

/// The metafile is regular enough to read with plain string scanning: airport_name elements, each
/// with record elements holding chart_code, chart_name and pdf_name.
pub fn parse_metafile(xml: &str) -> HashMap<String, Arc<Vec<Plate>>> {
    let mut out = HashMap::new();
    let mut rest = xml;
    while let Some(i) = rest.find("<airport_name ") {
        rest = &rest[i..];
        let Some(tag_end) = rest.find('>') else { break };
        let tag = &rest[..tag_end];
        let end = rest.find("</airport_name>").unwrap_or(rest.len());
        let body = &rest[tag_end..end];
        let mut plates = Vec::new();
        for rec in body.split("<record>").skip(1) {
            let (Some(code), Some(name), Some(pdf)) = (between(rec, "<chart_code>", "</chart_code>"), between(rec, "<chart_name>", "</chart_name>"), between(rec, "<pdf_name>", "</pdf_name>")) else {
                continue;
            };
            // deleted procedures stay in the metafile for a cycle, marked D
            if between(rec, "<useraction>", "</useraction>") == Some("D") {
                continue;
            }
            plates.push(Plate { code: code.trim().into(), name: unescape(name.trim()), pdf: pdf.trim().into() });
        }
        let plates = Arc::new(plates);
        for key in [attr(tag, "apt_ident"), attr(tag, "icao_ident")].into_iter().flatten() {
            if !key.is_empty() {
                out.insert(key.to_ascii_uppercase(), plates.clone());
            }
        }
        rest = &rest[end.min(rest.len())..];
        if end == rest.len() {
            break;
        }
    }
    out
}

fn unescape(s: &str) -> String {
    s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
}

async fn index(s: &AppState) -> anyhow::Result<Arc<Index>> {
    let mut g = INDEX.lock().await;
    if let Some((at, idx)) = g.as_ref() {
        if at.elapsed() < Duration::from_secs(12 * 3600) {
            return Ok(idx.clone());
        }
    }
    let cycle = match current_cycle().await {
        Ok(c) => c,
        // offline: keep what we have
        Err(e) => match g.as_ref() {
            Some((_, idx)) => return Ok(idx.clone()),
            None => return Err(e),
        },
    };
    if let Some((_, idx)) = g.as_ref() {
        if idx.cycle == cycle {
            let idx = idx.clone();
            *g = Some((Instant::now(), idx.clone()));
            return Ok(idx);
        }
    }
    let dir = s.cfg.cache_dir.join("plates").join(&cycle);
    tokio::fs::create_dir_all(&dir).await?;
    let file = dir.join("metafile.xml");
    let xml = match tokio::fs::read_to_string(&file).await {
        Ok(x) => x,
        Err(_) => {
            let url = format!("https://aeronav.faa.gov/d-tpp/{cycle}/xml_data/d-tpp_Metafile.xml");
            let x = HTTP.get(&url).send().await?.error_for_status()?.text().await?;
            tokio::fs::write(&file, &x).await?;
            x
        }
    };
    let by_apt = tokio::task::spawn_blocking(move || parse_metafile(&xml)).await?;
    let idx = Arc::new(Index { cycle, by_apt });
    *g = Some((Instant::now(), idx.clone()));
    Ok(idx)
}

/// Procedures for a batch of airports (each as shown id, FAA id), for a section download:
/// the edition and, per airport that has any, its plates. Approaches (IAP) are left out when
/// `iap` is false (a plane with no GPS has no use for most of them, and they are the bulk).
pub async fn for_airports(s: &AppState, ids: &[(String, String)], iap: bool) -> anyhow::Result<(String, Vec<(String, Vec<Plate>)>)> {
    let idx = index(s).await?;
    let mut out = Vec::new();
    for (shown, faa) in ids {
        let found = idx.by_apt.get(&faa.to_ascii_uppercase()).or_else(|| idx.by_apt.get(&shown.to_ascii_uppercase()));
        if let Some(p) = found {
            let list: Vec<Plate> = p.iter().filter(|x| iap || x.code != "IAP").cloned().collect();
            if !list.is_empty() {
                out.push((shown.clone(), list));
            }
        }
    }
    Ok((idx.cycle.clone(), out))
}

async fn list(State(s): S, Path(apt): Path<String>) -> ApiResult<Json<Value>> {
    let idx = index(&s).await.map_err(|e| ApiError::status(StatusCode::BAD_GATEWAY, &format!("plates: {e}")))?;
    let plates = idx.by_apt.get(&apt.to_ascii_uppercase()).map(|p| p.as_ref().clone()).unwrap_or_default();
    Ok(Json(json!({ "cycle": idx.cycle, "plates": plates })))
}

fn valid_pdf(name: &str) -> bool {
    name.len() < 40 && name.to_ascii_uppercase().ends_with(".PDF") && name.chars().all(|c| c.is_ascii_alphanumeric() || matches!(c, '_' | '-' | '.'))
}

async fn pdf(State(s): S, Path((cycle, name)): Path<(String, String)>) -> ApiResult<Response> {
    if cycle.len() != 4 || !cycle.chars().all(|c| c.is_ascii_digit()) || !valid_pdf(&name) {
        return Err(ApiError::status(StatusCode::BAD_REQUEST, "bad plate name"));
    }
    let dir = s.cfg.cache_dir.join("plates").join(&cycle);
    let file = dir.join(name.to_ascii_uppercase());
    let body = match tokio::fs::read(&file).await {
        Ok(b) => b,
        Err(_) => {
            let url = format!("https://aeronav.faa.gov/d-tpp/{cycle}/{}", name.to_ascii_uppercase());
            let r = HTTP.get(&url).send().await.map_err(|e| ApiError::status(StatusCode::BAD_GATEWAY, &e.to_string()))?;
            if !r.status().is_success() {
                return Err(ApiError::status(StatusCode::NOT_FOUND, "no such plate this cycle"));
            }
            let b = r.bytes().await.map_err(|e| ApiError::status(StatusCode::BAD_GATEWAY, &e.to_string()))?.to_vec();
            if !b.starts_with(b"%PDF") {
                return Err(ApiError::status(StatusCode::BAD_GATEWAY, "the FAA sent something that is not a PDF"));
            }
            tokio::fs::create_dir_all(&dir).await?;
            tokio::fs::write(&file, &b).await?;
            b
        }
    };
    // a cycle's plate never changes: cache it for its whole life
    Ok(([(header::CONTENT_TYPE, "application/pdf"), (header::CACHE_CONTROL, "public, max-age=2419200, immutable")], body).into_response())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_the_metafile() {
        let xml = r#"<digital_tpp cycle="2612"><state_code ID="AZ"><city_name ID="SCOTTSDALE">
<airport_name ID="SCOTTSDALE" military="N" apt_ident="SDL" icao_ident="KSDL" alnum="5651">
<record><chart_code>APD</chart_code><chart_name>AIRPORT DIAGRAM</chart_name><useraction></useraction><pdf_name>00561AD.PDF</pdf_name></record>
<record><chart_code>IAP</chart_code><chart_name>RNAV (GPS) RWY 03</chart_name><useraction></useraction><pdf_name>00561R3.PDF</pdf_name></record>
<record><chart_code>IAP</chart_code><chart_name>OLD &amp; GONE</chart_name><useraction>D</useraction><pdf_name>00561X.PDF</pdf_name></record>
</airport_name>
<airport_name ID="PRESCOTT" military="N" apt_ident="PRC" icao_ident="" alnum="1">
<record><chart_code>APD</chart_code><chart_name>AIRPORT DIAGRAM</chart_name><useraction></useraction><pdf_name>00109AD.PDF</pdf_name></record>
</airport_name></city_name></state_code></digital_tpp>"#;
        let m = parse_metafile(xml);
        assert_eq!(m["KSDL"].len(), 2);
        assert_eq!(m["SDL"][1].name, "RNAV (GPS) RWY 03");
        assert_eq!(m["PRC"][0].pdf, "00109AD.PDF");
        assert!(!m.contains_key(""));
    }

    #[test]
    fn plate_names_are_checked() {
        assert!(valid_pdf("00561AD.PDF"));
        assert!(!valid_pdf("../etc/passwd"));
        assert!(!valid_pdf("x.pdf/../../a.PDF"));
    }
}
