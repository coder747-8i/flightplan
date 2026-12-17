// The owner's own waypoints and landing strips, kept the same on the phone and the web: the
// server merges both sides by `updatedAt` (server/src/mobile.rs). The fields match the phone's
// UserPoint (android data/UserPoints.kt) exactly; keep them in step.

export type Runway = { lat: number; lon: number; headingDeg: number; lengthFt: number; widthFt?: number | null }

export type UserPoint = {
  id: string
  name: string
  kind: 'waypoint' | 'strip'
  lat: number
  lon: number
  elevFt?: number | null
  /** strip: true heading of the runway (the end you'd land toward) */
  headingDeg?: number | null
  lengthFt?: number | null
  widthFt?: number | null
  surface: string
  notes: string
  runways: Runway[]
  updatedAt: number
  deleted?: boolean
}

export const SURFACES = ['Grass', 'Dirt', 'Gravel', 'Sand', 'Asphalt', 'Snow']

/** The runways to draw: the list, or the single heading and length of an older strip, centered on the point. */
export function allRunways(p: UserPoint): Runway[] {
  if (p.kind !== 'strip') return []
  if (p.runways?.length) return p.runways
  return p.headingDeg != null && p.lengthFt != null ? [{ lat: p.lat, lon: p.lon, headingDeg: p.headingDeg, lengthFt: p.lengthFt, widthFt: p.widthFt }] : []
}

/** Painted numbers, lower first: heading 090 is "09/27", 180 or 360 is "18/36". */
export function designator(headingDeg: number) {
  const n = (((Math.round(headingDeg / 10) % 36) + 36) % 36) || 36
  const b = n > 18 ? n - 18 : n + 18
  const f = (x: number) => String(x).padStart(2, '0')
  return `${f(Math.min(n, b))}/${f(Math.max(n, b))}`
}

const FT_PER_DEG_LAT = 364_567 // feet in a degree of latitude

/** The runway as a rectangle, to scale. */
export function runwayPolygon(r: Runway): [number, number][] {
  const h = (r.headingDeg * Math.PI) / 180
  const half = r.lengthFt / 2
  const side = (r.widthFt ?? 50) / 2
  const cosLat = Math.max(0.05, Math.cos((r.lat * Math.PI) / 180))
  // east and north offsets in feet to degrees
  const at = (along: number, across: number): [number, number] => {
    const north = along * Math.cos(h) - across * Math.sin(h)
    const east = along * Math.sin(h) + across * Math.cos(h)
    return [r.lon + east / (FT_PER_DEG_LAT * cosLat), r.lat + north / FT_PER_DEG_LAT]
  }
  const ring = [at(-half, -side), at(half, -side), at(half, side), at(-half, side)]
  return [...ring, ring[0]]
}

/** The point's runway center line, for the outline that stays visible when zoomed out. */
export function runwayLine(r: Runway): [number, number][] {
  const p = runwayPolygon(r)
  return [
    [(p[0][0] + p[3][0]) / 2, (p[0][1] + p[3][1]) / 2],
    [(p[1][0] + p[2][0]) / 2, (p[1][1] + p[2][1]) / 2],
  ]
}

export const newId = () => `u-${Date.now()}`
