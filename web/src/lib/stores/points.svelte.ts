// The owner's waypoints and strips (nav/points.ts). The server keeps the merged list; this
// sends what the web changed and takes back what the phone changed.
import { api } from '../api'
import type { UserPoint } from '../nav/points'
import { newId } from '../nav/points'

class Points {
  /** every point including removed ones (a removal is sent to the phone as `deleted`) */
  private store = $state.raw<UserPoint[]>([])
  /** the point being edited in the panel; null when none */
  draft = $state<UserPoint | null>(null)
  /** "click the map to place it" mode */
  placing = $state<null | 'waypoint' | 'strip'>(null)
  /** bumps to make the map fly to `flyTo` */
  flyRev = $state(0)
  flyTo = $state.raw<{ lat: number; lon: number } | null>(null)
  error = $state('')
  private busy = false
  private again = false

  get all(): UserPoint[] {
    return this.store.filter((p) => !p.deleted)
  }

  async sync() {
    if (this.busy) {
      this.again = true
      return
    }
    this.busy = true
    try {
      do {
        this.again = false
        this.store = await api.syncPoints(this.store)
        this.error = ''
      } while (this.again)
    } catch (e) {
      this.error = (e as Error).message
    }
    this.busy = false
  }

  blank(kind: 'waypoint' | 'strip', lat: number, lon: number): UserPoint {
    return {
      id: newId(), name: '', kind, lat, lon, elevFt: null, headingDeg: kind === 'strip' ? 0 : null, lengthFt: null, widthFt: null,
      surface: '', notes: '', runways: [], updatedAt: 0,
    }
  }

  save(p: UserPoint) {
    const saved = { ...p, updatedAt: Date.now(), deleted: false }
    this.store = [...this.store.filter((x) => x.id !== p.id), saved]
    this.sync()
  }

  remove(id: string) {
    const old = this.store.find((x) => x.id === id)
    if (!old) return
    this.store = [...this.store.filter((x) => x.id !== id), { ...old, updatedAt: Date.now(), deleted: true }]
    this.sync()
  }

  fly(lat: number, lon: number) {
    this.flyTo = { lat, lon }
    this.flyRev++
  }
}

export const points = new Points()
