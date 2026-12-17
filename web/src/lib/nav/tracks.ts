// Breadcrumb tracks: reading GPX, KML (FltPlan Go, Google Earth), CSV, JSON position logs and plain text lists of coordinates, and replaying them.
// The phone app (android/.../data/Gpx.kt, Playback.kt) does the same; keep the two in step.
import { bearing, distanceNm } from './geo'

export interface Crumb {
  lat: number
  lon: number
  /** feet */
  alt?: number
  /** epoch ms, 0 when the file has none */
  t: number
  /** knots */
  gs?: number
}

export interface Track {
  name: string
  points: Crumb[]
}

export interface TrackMeta {
  id: string
  name: string
  startedAt: number
  points: number
  distanceNm: number
}

const FT = 0.3048
const KT = 0.514444

const num = (s: string | null | undefined) => {
  const v = s == null || s.trim() === '' ? NaN : Number(s)
  return Number.isFinite(v) ? v : undefined
}
const time = (s: string | null | undefined) => {
  const v = s ? Date.parse(s) : NaN
  return Number.isFinite(v) ? v : 0
}
const child = (el: Element, name: string) => el.getElementsByTagName(name)[0]?.textContent ?? null

function parseGpx(doc: Document): Track {
  const name = doc.querySelector('trk > name')?.textContent?.trim() || doc.querySelector('metadata > name')?.textContent?.trim() || 'Track'
  let els = Array.from(doc.getElementsByTagName('trkpt'))
  if (!els.length) els = Array.from(doc.getElementsByTagName('rtept'))
  const points: Crumb[] = []
  for (const e of els) {
    const lat = num(e.getAttribute('lat'))
    const lon = num(e.getAttribute('lon'))
    if (lat === undefined || lon === undefined) continue
    const ele = num(child(e, 'ele'))
    const sp = num(child(e, 'speed'))
    points.push({ lat, lon, alt: ele === undefined ? undefined : Math.round(ele / FT), t: time(child(e, 'time')), gs: sp === undefined ? undefined : sp / KT })
  }
  return { name, points }
}

function parseKml(doc: Document): Track {
  const name = doc.getElementsByTagName('name')[0]?.textContent?.trim() || 'Track'
  const points: Crumb[] = []
  const whens = Array.from(doc.getElementsByTagName('when')).map((w) => time(w.textContent))
  const coords = Array.from(doc.getElementsByTagName('gx:coord'))
  if (coords.length) {
    coords.forEach((c, i) => {
      const v = (c.textContent ?? '').trim().split(/\s+/).map(Number)
      if (v.length >= 2 && v.every(Number.isFinite)) points.push({ lon: v[0], lat: v[1], alt: v[2] === undefined ? undefined : Math.round(v[2] / FT), t: whens[i] ?? 0 })
    })
  } else {
    for (const c of Array.from(doc.getElementsByTagName('coordinates'))) {
      for (const tok of (c.textContent ?? '').trim().split(/\s+/)) {
        const v = tok.split(',').map(Number)
        if (v.length >= 2 && v.slice(0, 2).every(Number.isFinite)) points.push({ lon: v[0], lat: v[1], alt: v[2] ? Math.round(v[2] / FT) : undefined, t: 0 })
      }
    }
  }
  return { name, points }
}

function parseCsv(text: string): Track {
  const lines = text.split(/\r?\n/).filter((l) => l.trim())
  if (lines.length < 2) return { name: 'Track', points: [] }
  const sep = (lines[0].match(/;/g)?.length ?? 0) > (lines[0].match(/,/g)?.length ?? 0) ? ';' : ','
  const h = lines[0].split(sep).map((x) => x.trim().replace(/^"|"$/g, '').toLowerCase())
  const col = (...n: string[]) => h.findIndex((c) => n.some((p) => c === p || c.startsWith(p)))
  const la = col('lat'), lo = col('lon', 'lng'), al = col('alt', 'ele', 'height'), ti = col('time', 'date', 'utc'), sp = col('speed', 'gs', 'groundspeed')
  if (la < 0 || lo < 0) return { name: 'Track', points: [] }
  const points: Crumb[] = []
  for (const l of lines.slice(1)) {
    const f = l.split(sep).map((x) => x.trim().replace(/^"|"$/g, ''))
    const lat = num(f[la]), lon = num(f[lo])
    if (lat === undefined || lon === undefined) continue
    points.push({ lat, lon, alt: al >= 0 ? num(f[al]) : undefined, t: ti >= 0 ? time(f[ti]) : 0, gs: sp >= 0 ? num(f[sp]) : undefined })
  }
  return { name: 'Track', points }
}

/**
 * JSON position logs, as Android loggers write them: {"Name": "...", "Locations": [{"Latitude", "Longitude",
 * "Altitude" (metres), "Speed" (m/s), "Timestamp" (epoch ms), "Heading"}, ...]}. Key case doesn't matter, and a
 * bare array of such points reads too.
 */
function parseJson(text: string): Track {
  let d: unknown
  try { d = JSON.parse(text) } catch { return { name: 'Track', points: [] } }
  const get = (o: unknown, ...names: string[]): unknown => {
    if (!o || typeof o !== 'object') return undefined
    for (const [k, v] of Object.entries(o as Record<string, unknown>)) if (names.includes(k.toLowerCase())) return v
    return undefined
  }
  const list = Array.isArray(d) ? d : get(d, 'locations', 'points', 'track', 'trackpoints', 'positions')
  const n = (v: unknown) => {
    const x = typeof v === 'string' ? (v.trim() === '' ? NaN : Number(v)) : typeof v === 'number' ? v : NaN
    return Number.isFinite(x) ? x : undefined
  }
  const points: Crumb[] = []
  for (const p of Array.isArray(list) ? list : []) {
    const lat = n(get(p, 'latitude', 'lat')), lon = n(get(p, 'longitude', 'lon', 'lng'))
    if (lat === undefined || lon === undefined || Math.abs(lat) > 90 || Math.abs(lon) > 180) continue
    const alt = n(get(p, 'altitude', 'alt', 'ele', 'elevation')), sp = n(get(p, 'speed', 'gs'))
    const tv = get(p, 'timestamp', 'time', 't')
    const tn = n(tv)
    // seconds or milliseconds since 1970; an ISO string also reads
    const t = tn !== undefined ? (tn < 1e11 ? Math.round(tn * 1000) : tn) : typeof tv === 'string' ? time(tv) : 0
    points.push({ lat, lon, alt: alt === undefined ? undefined : Math.round(alt / FT), t, gs: sp === undefined ? undefined : sp / KT })
  }
  const nm = get(d, 'name')
  const name = typeof nm === 'string' ? nm.trim().replace(/^[\s-]+|[\s-]+$/g, '') : ''
  return { name: name || 'Track', points }
}

/**
 * Plain text: one position per line, latitude then longitude, split by commas, spaces, tabs or semicolons
 * ("32.5986, -114.6673", "32.5986 -114.6673 1200"). A third number is the altitude in feet, an ISO time on the line
 * is the time, and N/S/E/W letters work ("N32.5986 W114.6673"). Longitude first reads too when it can't be a latitude.
 * Lines with any other words (titles, dates written as text) are skipped.
 */
function parsePlain(text: string): Track {
  const iso = /\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?Z?/
  const points: Crumb[] = []
  for (const raw of text.split(/\r?\n/)) {
    let l = raw.trim()
    if (!l || l.startsWith('#') || l.startsWith('//')) continue
    const tm = l.match(iso)?.[0]
    if (tm) l = l.replace(tm, ' ')
    const nums: number[] = []
    const rest = l.replace(/(?:([NSEW])\s*(-?\d+(?:\.\d+)?)|(-?\d+(?:\.\d+)?)\s*°?\s*([NSEW])?)/gi, (_m, a, v1, v2, b) => {
      const h = `${a ?? ''}${b ?? ''}`.toUpperCase()
      const x = Number(v1 ?? v2)
      nums.push(/[SW]/.test(h) ? -Math.abs(x) : x)
      return ' '
    })
    // 12-16-2026 is a date, not a position: coordinates never run a digit straight into a minus and a digit
    if (nums.length < 2 || /[a-z]/i.test(rest) || /\d-\d/.test(l)) continue
    let [lat, lon] = nums
    if (Math.abs(lat) > 90 && Math.abs(lon) <= 90) [lat, lon] = [lon, lat]
    if (Math.abs(lat) > 90 || Math.abs(lon) > 180) continue
    points.push({ lat, lon, alt: nums[2], t: tm ? time(tm.replace(' ', 'T') + (/Z$/.test(tm) ? '' : 'Z')) : 0 })
  }
  return { name: 'Track', points }
}

/** GPX, KML, CSV, JSON or plain text, told apart by what the file holds. */
export function parseTrack(text: string, fileName = ''): Track {
  const fallback = fileName.replace(/\.[^.]+$/, '') || 'Imported track'
  let t: Track
  if (/<gpx[\s>]/i.test(text) || /<kml[\s>]/i.test(text)) {
    const doc = new DOMParser().parseFromString(text, 'application/xml')
    t = /<gpx[\s>]/i.test(text) ? parseGpx(doc) : parseKml(doc)
  } else if (/^\s*[[{]/.test(text)) t = parseJson(text)
  else {
    t = parseCsv(text)
    if (!t.points.length) t = parsePlain(text)
  }
  if (t.name === 'Track') t.name = fallback
  return t
}

const esc = (s: string) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;')

export function toGpx(t: Track): string {
  const pts = t.points
    .map((p) => `      <trkpt lat="${p.lat.toFixed(6)}" lon="${p.lon.toFixed(6)}">${p.alt === undefined ? '' : `<ele>${(p.alt * FT).toFixed(1)}</ele>`}${p.t ? `<time>${new Date(p.t).toISOString()}</time>` : ''}${p.gs === undefined ? '' : `<speed>${(p.gs * KT).toFixed(1)}</speed>`}</trkpt>`)
    .join('\n')
  return `<?xml version="1.0" encoding="UTF-8"?>\n<gpx version="1.1" creator="Flightplan" xmlns="http://www.topografix.com/GPX/1/1">\n  <trk>\n    <name>${esc(t.name)}</name>\n    <trkseg>\n${pts}\n    </trkseg>\n  </trk>\n</gpx>\n`
}

export function trackDistanceNm(p: Crumb[]): number {
  let d = 0
  for (let i = 1; i < p.length; i++) d += distanceNm(p[i - 1].lat, p[i - 1].lon, p[i].lat, p[i].lon)
  return d
}

export interface Fix {
  lat: number
  lon: number
  alt?: number
  gs?: number
  /** degrees true */
  track: number
  index: number
}

const DEFAULT_KT = 100

/** Position by time along a track. Without usable times the track is paced at its speeds, or 100 kt. */
export class TrackPlayer {
  readonly t: number[]
  readonly duration: number

  constructor(readonly points: Crumb[]) {
    const timed = points.length > 1 && points.every((p) => p.t > 0) && points[points.length - 1].t > points[0].t
    this.t = new Array(points.length).fill(0)
    if (timed) {
      let prev = 0
      for (let i = 0; i < points.length; i++) {
        prev = Math.max(prev, points[i].t - points[0].t)
        this.t[i] = prev
      }
    } else {
      let acc = 0
      for (let i = 1; i < points.length; i++) {
        const d = distanceNm(points[i - 1].lat, points[i - 1].lon, points[i].lat, points[i].lon)
        acc += (d / Math.max(30, points[i].gs ?? DEFAULT_KT)) * 3_600_000
        this.t[i] = Math.round(acc)
      }
    }
    this.duration = this.t[this.t.length - 1] ?? 0
  }

  private indexAt(ms: number) {
    let lo = 0
    let hi = this.t.length - 1
    while (lo < hi) {
      const mid = (lo + hi + 1) >> 1
      if (this.t[mid] <= ms) lo = mid
      else hi = mid - 1
    }
    return lo
  }

  at(ms: number): Fix | null {
    const p = this.points
    if (!p.length) return null
    const m = Math.min(Math.max(ms, 0), this.duration)
    const i = this.indexAt(m)
    const a = p[i]
    if (i >= p.length - 1) {
      const q = p[i - 1] ?? a
      return { lat: a.lat, lon: a.lon, alt: a.alt, gs: a.gs, track: q === a ? 0 : bearing(q.lat, q.lon, a.lat, a.lon), index: i }
    }
    const b = p[i + 1]
    const span = Math.max(1, this.t[i + 1] - this.t[i])
    const f = Math.min(1, Math.max(0, (m - this.t[i]) / span))
    const alt = a.alt !== undefined && b.alt !== undefined ? Math.round(a.alt + (b.alt - a.alt) * f) : a.alt
    const gs = a.gs ?? distanceNm(a.lat, a.lon, b.lat, b.lon) / (span / 3_600_000)
    return { lat: a.lat + (b.lat - a.lat) * f, lon: a.lon + (b.lon - a.lon) * f, alt, gs, track: bearing(a.lat, a.lon, b.lat, b.lon), index: i }
  }

  /** The line flown up to [ms], ending at the interpolated position. */
  upTo(ms: number): [number, number][] {
    const f = this.at(ms)
    if (!f) return []
    return [...this.points.slice(0, f.index + 1).map((p) => [p.lon, p.lat] as [number, number]), [f.lon, f.lat]]
  }
}
